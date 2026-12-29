package livehider.overlay.platform;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;
import livehider.api.DirectOverlayCanvas;
import livehider.api.DirectOverlayPainter;
import livehider.overlay.OverlayHookException;
import livehider.overlay.OverlayPixels;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Owned, non-activating, click-through layered window with strict {@code WDA_EXCLUDEFROMCAPTURE}
 * Fail-Closed enforcement; never renders into the game's swapchain.
 */
public final class CaptureExcludedWindow implements AutoCloseable {
    public static final int EXCLUDED_FROM_CAPTURE = 0x11;
    private static final int ULW_ALPHA = 2;
    private static final int WM_MOVE = 0x0003;
    private static final int WM_SIZE = 0x0005;
    private static final int WM_ACTIVATE = 0x0006;
    private static final int WM_NCDESTROY = 0x0082;
    private static final int WM_ENTERSIZEMOVE = 0x0231;
    private static final int WM_EXITSIZEMOVE = 0x0232;
    private static final int SIZE_MINIMIZED = 1;
    private static final int SWP_NOSIZE_NOZORDER_NOACTIVATE = 1 | 4 | 16;
    private static final long WIN32_POLL_INTERVAL_NANOS = 50_000_000L; // 20 Hz when subclass is active
    private static final int PTR_SIZE = Native.POINTER_SIZE;
    private static final int ULW_INFO_SIZE = PTR_SIZE == 8 ? 80 : 40;
    private static final AtomicLong NEXT = new AtomicLong();

    private final Pointer owner;
    private final long instanceId = NEXT.incrementAndGet();
    private final Pointer subclassId = Pointer.createConstant(0x5353_4800L + instanceId);
    private final WString className = new WString("StreamShieldPrivate" + instanceId);
    private final WindowProc procedure = (hwnd, message, wParam, lParam) -> {
        if (message == 0x84) return Pointer.createConstant(-1); // HTTRANSPARENT
        if (message == 0x21) return Pointer.createConstant(3); // MA_NOACTIVATE
        return DirectUser32.DefWindowProcW(hwnd, message, wParam, lParam);
    };
    private final SubclassProc ownerSubclassProc = this::onOwnerMessage;
    private final WndClass definition = new WndClass();
    private Pointer window, memoryDc, bitmap, previousBitmap, pixels;
    private ByteBuffer dibPixels;

    // Single native scratch slab avoids JNA Structure reflection & heap churn on every Win32 syscall.
    // Layout: [0..7] origin POINT, [8..15] srcOrigin POINT, [16..23] size SIZE,
    //         [24..27] blend BLENDFUNCTION, [32..47] dirty RECT,
    //         [48..95] msg MSG, [96..175] ulwInfo UPDATELAYEREDWINDOWINFO
    private final Memory scratch = new Memory(192);
    private final Pointer originPtr = scratch.share(0, 8);
    private final Pointer srcOriginPtr = scratch.share(8, 8);
    private final Pointer sizePtr = scratch.share(16, 8);
    private final Pointer blendPtr = scratch.share(24, 4);
    private final Pointer dirtyRectPtr = scratch.share(32, 16);
    private final Pointer msgPtr = scratch.share(48, 48);
    private final Pointer ulwInfoPtr = scratch.share(96, ULW_INFO_SIZE);
    private final int[] dirtyRect = new int[4];

    // Previous multi-rect local coordinates [x, y, w, h] so only uncovered sub-rects are cleared.
    private int[] prevSubRects = new int[32];
    private int prevSubRectCount;

    // Lightweight direct-draw vector canvas state (only used when direct painters are active).
    private final DirectOverlayCanvas directCanvas = new DirectOverlayCanvas();
    private boolean hasPrevDirectDirty;
    private int prevDirectL, prevDirectT, prevDirectR, prevDirectB;

    private int width, height;
    private int offsetX, offsetY, windowX = Integer.MIN_VALUE, windowY = Integer.MIN_VALUE;
    private int clientOriginX, clientOriginY;
    private int originX, originY;
    private boolean registered, closed, shown, subclassInstalled, restoreAfterMove;
    private volatile boolean ownerMovingOrSizing;
    private volatile boolean ownerBoundsDirty = true;
    private volatile boolean ownerFocusDirty = true;
    private boolean cachedForeground;
    private boolean hasLastFocusPoll;
    private long lastFocusPollNanos;
    private boolean hasLastLocatePoll;
    private long lastLocatePollNanos;

    public CaptureExcludedWindow(long ownerHandle) {
        if (ownerHandle == 0L) fail();
        owner = Pointer.createConstant(ownerHandle);
        scratch.clear();
        // BLENDFUNCTION: BlendOp=0, BlendFlags=0, SourceConstantAlpha=255, AlphaFormat=1 (AC_SRC_ALPHA)
        blendPtr.setByte(0, (byte) 0);
        blendPtr.setByte(1, (byte) 0);
        blendPtr.setByte(2, (byte) 255);
        blendPtr.setByte(3, (byte) 1);
        initUlwInfo();

        definition.cbSize = definition.size();
        definition.lpfnWndProc = procedure;
        definition.hInstance = Kernel.INSTANCE.GetModuleHandleW(null);
        definition.lpszClassName = className;
        try {
            IntByReference composition = new IntByReference();
            if (Dwm.INSTANCE.DwmIsCompositionEnabled(composition) != 0 || composition.getValue() == 0) fail();
            if (User32.INSTANCE.RegisterClassExW(definition) == 0) fail();
            registered = true;
            window = User32.INSTANCE.CreateWindowExW(0x80000 | 0x20 | 0x08000000 | 0x80,
                className, new WString("StreamShield private overlay"), 0x80000000,
                0, 0, 1, 1, owner, null, definition.hInstance, null);
            if (window == null || !DirectUser32.SetWindowDisplayAffinity(window, EXCLUDED_FROM_CAPTURE)
                    || captureAffinity() != EXCLUDED_FROM_CAPTURE) fail();
            installOwnerSubclass();
        } catch (RuntimeException | LinkageError error) {
            close();
            throw error;
        }
    }

    private void installOwnerSubclass() {
        try {
            subclassInstalled = Comctl32.INSTANCE.SetWindowSubclass(owner, ownerSubclassProc, subclassId, null);
        } catch (RuntimeException | LinkageError ignored) {
            subclassInstalled = false;
        }
    }

    private void removeOwnerSubclass() {
        if (!subclassInstalled) return;
        subclassInstalled = false;
        try {
            Comctl32.INSTANCE.RemoveWindowSubclass(owner, ownerSubclassProc, subclassId);
        } catch (RuntimeException | LinkageError ignored) {
        }
    }

    private Pointer onOwnerMessage(Pointer hwnd, int message, Pointer wParam, Pointer lParam,
                                   Pointer idSubclass, Pointer refData) {
        if (message == WM_MOVE) {
            ownerBoundsDirty = true;
        } else if (message == WM_ACTIVATE) {
            int state = (int) (Pointer.nativeValue(wParam) & 0xFFFFL);
            ownerFocusDirty = true;
            if (state == 0) { // WA_INACTIVE
                cachedForeground = false;
                restoreAfterMove = false;
                hide();
            } else {
                ownerBoundsDirty = true;
            }
        } else if (message == WM_ENTERSIZEMOVE) {
            restoreAfterMove = shown;
            ownerMovingOrSizing = true;
            ownerBoundsDirty = true;
            hide();
        } else if (message == WM_SIZE) {
            ownerBoundsDirty = true;
            long type = Pointer.nativeValue(wParam);
            if (type == SIZE_MINIMIZED) {
                cachedForeground = false;
                ownerFocusDirty = true;
                restoreAfterMove = false;
                hide();
            } else if (ownerMovingOrSizing) {
                restoreAfterMove = false;
            }
        } else if (message == WM_EXITSIZEMOVE) {
            ownerMovingOrSizing = false;
            ownerBoundsDirty = true;
            ownerFocusDirty = true;
            windowX = Integer.MIN_VALUE;
            windowY = Integer.MIN_VALUE;
            boolean shouldRestore = restoreAfterMove;
            restoreAfterMove = false;
            if (shouldRestore && !closed && window != null && width > 0 && height > 0
                    && DirectUser32.IsWindowVisible(owner) && !DirectUser32.IsIconic(owner)
                    && owner.equals(DirectUser32.GetForegroundWindow())) {
                try {
                    locateNow();
                    if (DirectUser32.SetWindowPos(window, null, originX, originY, 0, 0, SWP_NOSIZE_NOZORDER_NOACTIVATE)) {
                        windowX = originX;
                        windowY = originY;
                        DirectUser32.ShowWindow(window, 4); // SW_SHOWNOACTIVATE
                        shown = true;
                    }
                } catch (RuntimeException | LinkageError ignored) {
                    hide();
                }
            }
        } else if (message == WM_NCDESTROY) {
            ownerMovingOrSizing = false;
            restoreAfterMove = false;
            cachedForeground = false;
            removeOwnerSubclass();
        }
        return DirectComctl32.DefSubclassProc(hwnd, message, wParam, lParam);
    }

    boolean isOwnerMovingOrSizing() {
        return ownerMovingOrSizing;
    }

    private void initUlwInfo() {
        ulwInfoPtr.clear(ULW_INFO_SIZE);
        if (PTR_SIZE == 8) {
            ulwInfoPtr.setInt(0, ULW_INFO_SIZE);
            ulwInfoPtr.setPointer(16, originPtr);
            ulwInfoPtr.setPointer(24, sizePtr);
            ulwInfoPtr.setPointer(40, srcOriginPtr);
            ulwInfoPtr.setPointer(56, blendPtr);
            ulwInfoPtr.setInt(64, ULW_ALPHA);
            ulwInfoPtr.setPointer(72, dirtyRectPtr);
        } else {
            ulwInfoPtr.setInt(0, ULW_INFO_SIZE);
            ulwInfoPtr.setPointer(8, originPtr);
            ulwInfoPtr.setPointer(12, sizePtr);
            ulwInfoPtr.setPointer(20, srcOriginPtr);
            ulwInfoPtr.setPointer(28, blendPtr);
            ulwInfoPtr.setInt(32, ULW_ALPHA);
            ulwInfoPtr.setPointer(36, dirtyRectPtr);
        }
    }

    private static void fail() { throw new OverlayHookException("PRIVATE_WINDOW_FAILED"); }

    public int captureAffinity() {
        IntByReference value = new IntByReference();
        return window != null && User32.INSTANCE.GetWindowDisplayAffinity(window, value) ? value.getValue() : 0;
    }

    /** Authoritative live visibility check (used by presenter visibility refresh and unit tests). */
    public boolean canDisplay() {
        pump();
        boolean visible = !closed && !ownerMovingOrSizing && DirectUser32.IsWindowVisible(owner)
            && !DirectUser32.IsIconic(owner) && owner.equals(DirectUser32.GetForegroundWindow());
        cachedForeground = visible;
        ownerFocusDirty = false;
        long now = System.nanoTime();
        lastFocusPollNanos = now;
        hasLastFocusPoll = true;
        if (!visible) {
            hide();
        } else if (window != null && shown) {
            locateIfNeeded(now, true);
            if (originX != windowX || originY != windowY) {
                if (!DirectUser32.SetWindowPos(window, null, originX, originY, 0, 0, SWP_NOSIZE_NOZORDER_NOACTIVATE)) fail();
                windowX = originX; windowY = originY;
            }
        }
        return visible;
    }

    /** Event-driven fast check throttled to 20 Hz when owner subclass is installed and clean. */
    private boolean checkForegroundVisibleFast() {
        if (closed || ownerMovingOrSizing) {
            hide();
            return false;
        }
        long now = System.nanoTime();
        if (subclassInstalled && !ownerFocusDirty && hasLastFocusPoll
                && (now - lastFocusPollNanos) < WIN32_POLL_INTERVAL_NANOS) {
            if (!cachedForeground) hide();
            return cachedForeground;
        }
        pump();
        boolean visible = !closed && !ownerMovingOrSizing && DirectUser32.IsWindowVisible(owner)
            && !DirectUser32.IsIconic(owner) && owner.equals(DirectUser32.GetForegroundWindow());
        cachedForeground = visible;
        ownerFocusDirty = false;
        lastFocusPollNanos = now;
        hasLastFocusPoll = true;
        if (!visible) hide();
        return visible;
    }

    public void hide() {
        if (window != null && shown) DirectUser32.ShowWindow(window, 0);
        shown = false;
    }

    public void display(ByteBuffer rgba, int imageWidth, int imageHeight) {
        display(rgba, imageWidth, imageHeight, 0, 0);
    }

    public boolean display(ByteBuffer rgba, int imageWidth, int imageHeight, int x, int y) {
        if (!checkForegroundVisibleFast()) return false;
        offsetX = x; offsetY = y;
        upload(rgba, imageWidth, imageHeight);
        if (!shown) {
            DirectUser32.ShowWindow(window, 4); // SW_SHOWNOACTIVATE, once per visibility transition.
            shown = true;
        }
        return true;
    }

    /**
     * Presents multiple disjoint sub-rectangles packed sequentially into {@code packedRgba}.
     * Only clears previous sub-rects whose geometry changed and only uploads the tight dirty rect.
     */
    public boolean displaySubRects(ByteBuffer packedRgba, int outerX, int outerY, int outerWidth, int outerHeight,
                                   int[] subCoords, int[] byteOffsets, int count) {
        if (!checkForegroundVisibleFast()) return false;
        if (count <= 0) {
            hide();
            return true;
        }
        if (count == 1) {
            int sx = subCoords[0], sy = subCoords[1], sw = subCoords[2], sh = subCoords[3];
            return display(packedRgba, sw, sh, sx, sy);
        }
        if (closed) throw new IllegalStateException("Private window is closed");
        offsetX = outerX;
        offsetY = outerY;
        boolean resized = ensureDib(outerWidth, outerHeight);

        dirtyRect[0] = outerWidth;
        dirtyRect[1] = outerHeight;
        dirtyRect[2] = 0;
        dirtyRect[3] = 0;
        boolean changed = resized;

        // Clear only previous sub-rects that are not exactly replaced by a new sub-rect at the same local coords.
        if (!resized && prevSubRectCount > 0) {
            for (int p = 0; p < prevSubRectCount; p++) {
                int pb = p << 2;
                int px = prevSubRects[pb], py = prevSubRects[pb + 1], pw = prevSubRects[pb + 2], ph = prevSubRects[pb + 3];
                boolean matched = false;
                for (int n = 0; n < count; n++) {
                    int nb = n << 2;
                    if (subCoords[nb] - outerX == px && subCoords[nb + 1] - outerY == py
                            && subCoords[nb + 2] == pw && subCoords[nb + 3] == ph) {
                        matched = true;
                        break;
                    }
                }
                if (!matched) {
                    OverlayPixels.clearSubRect(dibPixels, width, height, px, py, pw, ph);
                    changed = true;
                    if (px < dirtyRect[0]) dirtyRect[0] = px;
                    if (py < dirtyRect[1]) dirtyRect[1] = py;
                    if (px + pw > dirtyRect[2]) dirtyRect[2] = px + pw;
                    if (py + ph > dirtyRect[3]) dirtyRect[3] = py + ph;
                }
            }
        }

        if (prevSubRects.length < (count << 2)) {
            prevSubRects = new int[count << 2];
        }
        for (int i = 0; i < count; i++) {
            int b = i << 2;
            int lx = subCoords[b] - outerX;
            int ly = subCoords[b + 1] - outerY;
            int sw = subCoords[b + 2];
            int sh = subCoords[b + 3];
            prevSubRects[b] = lx;
            prevSubRects[b + 1] = ly;
            prevSubRects[b + 2] = sw;
            prevSubRects[b + 3] = sh;
            if (OverlayPixels.rgbaToBgraSubRect(packedRgba, byteOffsets[i], dibPixels, width, height,
                    lx, ly, sw, sh, dirtyRect)) {
                changed = true;
            }
        }
        prevSubRectCount = count;

        submitLayered(resized, changed);
        if (!shown) {
            DirectUser32.ShowWindow(window, 4);
            shown = true;
        }
        return true;
    }

    /**
     * Paints lightweight CPU/vector callbacks directly into this window's DIB, clearing only
     * the previous frame's dirty bounds and submitting only the union dirty rect via DWM.
     */
    public boolean displayDirect(DirectOverlayPainter[] painters, int clientWidth, int clientHeight) {
        if (!checkForegroundVisibleFast()) return false;
        if (painters == null || painters.length == 0 || clientWidth <= 0 || clientHeight <= 0) {
            hide();
            return true;
        }
        if (closed) throw new IllegalStateException("Private window is closed");
        offsetX = 0;
        offsetY = 0;
        boolean resized = ensureDib(clientWidth, clientHeight);
        if (resized) {
            hasPrevDirectDirty = false;
        }
        directCanvas.bind(Pointer.nativeValue(pixels), width, height);

        int unionL = width, unionT = height, unionR = 0, unionB = 0;
        boolean hadPrev = hasPrevDirectDirty;
        if (hadPrev) {
            directCanvas.clearRect(prevDirectL, prevDirectT, prevDirectR, prevDirectB);
            unionL = prevDirectL;
            unionT = prevDirectT;
            unionR = prevDirectR;
            unionB = prevDirectB;
        }

        for (DirectOverlayPainter painter : painters) {
            if (painter != null) {
                painter.paint(directCanvas, width, height);
            }
        }

        boolean drewNow = directCanvas.isDirty();
        if (!drewNow && !hadPrev) {
            hide();
            return true;
        }
        if (drewNow) {
            prevDirectL = directCanvas.dirtyLeft();
            prevDirectT = directCanvas.dirtyTop();
            prevDirectR = directCanvas.dirtyRight();
            prevDirectB = directCanvas.dirtyBottom();
            hasPrevDirectDirty = true;
            if (prevDirectL < unionL) unionL = prevDirectL;
            if (prevDirectT < unionT) unionT = prevDirectT;
            if (prevDirectR > unionR) unionR = prevDirectR;
            if (prevDirectB > unionB) unionB = prevDirectB;
        } else {
            hasPrevDirectDirty = false;
        }

        dirtyRect[0] = Math.max(0, unionL);
        dirtyRect[1] = Math.max(0, unionT);
        dirtyRect[2] = Math.min(width, unionR);
        dirtyRect[3] = Math.min(height, unionB);

        if (!drewNow) {
            // Cleared the last visible pixels -> hide instead of uploading an empty frame.
            hide();
            return true;
        }

        submitLayered(resized, true);
        if (!shown) {
            DirectUser32.ShowWindow(window, 4);
            shown = true;
        }
        return true;
    }

    /** Updates the DIB while hidden too, allowing native regression checks without visible windows. */
    void upload(ByteBuffer rgba, int imageWidth, int imageHeight) {
        if (closed) throw new IllegalStateException("Private window is closed");
        boolean resized = ensureDib(imageWidth, imageHeight);
        prevSubRectCount = 0;
        boolean changed = OverlayPixels.rgbaToBgraDirtyRect(rgba, dibPixels, width, height, dirtyRect);
        submitLayered(resized, changed);
    }

    private boolean ensureDib(int imageWidth, int imageHeight) {
        int size = OverlayPixels.byteSize(imageWidth, imageHeight);
        if (width == imageWidth && height == imageHeight && dibPixels != null) {
            return false;
        }
        releaseBitmap();
        BitmapInfo info = new BitmapInfo();
        info.header.biSize = info.header.size();
        info.header.biWidth = imageWidth;
        info.header.biHeight = imageHeight;
        info.header.biPlanes = 1;
        info.header.biBitCount = 32;
        info.header.biSizeImage = size;
        Pointer screen = DirectUser32.GetDC(null);
        try {
            memoryDc = DirectGdi.CreateCompatibleDC(screen);
            PointerByReference address = new PointerByReference();
            bitmap = Gdi.INSTANCE.CreateDIBSection(screen, info, 0, address, null, 0);
            pixels = address.getValue();
            if (memoryDc == null || bitmap == null || pixels == null) fail();
            previousBitmap = DirectGdi.SelectObject(memoryDc, bitmap);
            width = imageWidth;
            height = imageHeight;
            dibPixels = pixels.getByteBuffer(0, size);
            ulwInfoPtr.setPointer(PTR_SIZE == 8 ? 32 : 16, memoryDc);
        } finally {
            DirectUser32.ReleaseDC(null, screen);
        }
        return true;
    }

    private void submitLayered(boolean resized, boolean changed) {
        locateIfNeeded(System.nanoTime(), resized);
        boolean moved = originX != windowX || originY != windowY;
        if (!resized && !changed && !moved) return;
        sizePtr.setInt(0, width);
        sizePtr.setInt(4, height);
        if (!resized && shown && !moved && changed && dirtyRect[2] > dirtyRect[0] && dirtyRect[3] > dirtyRect[1]) {
            dirtyRectPtr.setInt(0, dirtyRect[0]);
            dirtyRectPtr.setInt(4, dirtyRect[1]);
            dirtyRectPtr.setInt(8, dirtyRect[2]);
            dirtyRectPtr.setInt(12, dirtyRect[3]);
            if (DirectUser32.UpdateLayeredWindowIndirect(window, ulwInfoPtr)) {
                return;
            }
        }
        if (!DirectUser32.UpdateLayeredWindow(window, null, originPtr, sizePtr,
                memoryDc, srcOriginPtr, 0, blendPtr, ULW_ALPHA)) fail();
        windowX = originX; windowY = originY;
    }

    private void locateIfNeeded(long now, boolean force) {
        if (force || !subclassInstalled || ownerBoundsDirty || !hasLastLocatePoll
                || (now - lastLocatePollNanos) >= WIN32_POLL_INTERVAL_NANOS) {
            locateNow();
            lastLocatePollNanos = now;
            hasLastLocatePoll = true;
            return;
        }
        originX = clientOriginX + offsetX;
        originY = clientOriginY + offsetY;
        originPtr.setInt(0, originX);
        originPtr.setInt(4, originY);
    }

    private void locateNow() {
        originPtr.setInt(0, 0);
        originPtr.setInt(4, 0);
        if (!DirectUser32.ClientToScreen(owner, originPtr)) fail();
        clientOriginX = originPtr.getInt(0);
        clientOriginY = originPtr.getInt(4);
        ownerBoundsDirty = false;
        originX = clientOriginX + offsetX;
        originY = clientOriginY + offsetY;
        originPtr.setInt(0, originX);
        originPtr.setInt(4, originY);
    }

    private void pump() {
        if (window == null) return;
        while (DirectUser32.PeekMessageW(msgPtr, window, 0, 0, 1)) {
            DirectUser32.TranslateMessage(msgPtr);
            DirectUser32.DispatchMessageW(msgPtr);
        }
    }

    private void releaseBitmap() {
        if (memoryDc != null && previousBitmap != null) DirectGdi.SelectObject(memoryDc, previousBitmap);
        if (bitmap != null) DirectGdi.DeleteObject(bitmap);
        if (memoryDc != null) DirectGdi.DeleteDC(memoryDc);
        memoryDc = bitmap = previousBitmap = pixels = null;
        dibPixels = null;
        width = height = 0;
        prevSubRectCount = 0;
        hasPrevDirectDirty = false;
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        ownerMovingOrSizing = false;
        restoreAfterMove = false;
        cachedForeground = false;
        removeOwnerSubclass();
        hide();
        releaseBitmap();
        if (window != null) DirectUser32.DestroyWindow(window);
        window = null;
        if (registered) User32.INSTANCE.UnregisterClassW(className, definition.hInstance);
        registered = false;
        scratch.close();
    }

    /** Direct-mapped Win32 calls eliminate JNA proxy invocation & reflection struct marshalling. */
    static final class DirectUser32 {
        static { Native.register("user32"); }
        static native Pointer DefWindowProcW(Pointer window, int message, Pointer wParam, Pointer lParam);
        static native boolean DestroyWindow(Pointer window);
        static native boolean ShowWindow(Pointer window, int command);
        static native boolean SetWindowPos(Pointer window, Pointer after, int x, int y, int width, int height, int flags);
        static native boolean IsWindowVisible(Pointer window);
        static native boolean IsIconic(Pointer window);
        static native Pointer GetForegroundWindow();
        static native boolean SetWindowDisplayAffinity(Pointer window, int affinity);
        static native boolean ClientToScreen(Pointer window, Pointer point);
        static native Pointer GetDC(Pointer window);
        static native int ReleaseDC(Pointer window, Pointer dc);
        static native boolean UpdateLayeredWindow(Pointer window, Pointer destinationDc, Pointer destination,
            Pointer size, Pointer sourceDc, Pointer source, int colorKey, Pointer blend, int flags);
        static native boolean UpdateLayeredWindowIndirect(Pointer window, Pointer info);
        static native boolean PeekMessageW(Pointer message, Pointer window, int min, int max, int flags);
        static native boolean TranslateMessage(Pointer message);
        static native Pointer DispatchMessageW(Pointer message);
    }

    static final class DirectGdi {
        static { Native.register("gdi32"); }
        static native Pointer CreateCompatibleDC(Pointer dc);
        static native Pointer SelectObject(Pointer dc, Pointer object);
        static native boolean DeleteObject(Pointer object);
        static native boolean DeleteDC(Pointer dc);
    }

    static final class DirectComctl32 {
        static { Native.register("comctl32"); }
        static native Pointer DefSubclassProc(Pointer window, int message, Pointer wParam, Pointer lParam);
    }

    public interface SubclassProc extends StdCallLibrary.StdCallCallback {
        Pointer invoke(Pointer hwnd, int message, Pointer wParam, Pointer lParam, Pointer idSubclass, Pointer refData);
    }

    public interface Comctl32 extends StdCallLibrary {
        Comctl32 INSTANCE = Native.load("comctl32", Comctl32.class);
        boolean SetWindowSubclass(Pointer window, SubclassProc proc, Pointer idSubclass, Pointer refData);
        boolean RemoveWindowSubclass(Pointer window, SubclassProc proc, Pointer idSubclass);
    }

    public interface WindowProc extends StdCallLibrary.StdCallCallback {
        Pointer invoke(Pointer hwnd, int message, Pointer wParam, Pointer lParam);
    }
    public interface User32 extends StdCallLibrary {
        User32 INSTANCE = Native.load("user32", User32.class);
        short RegisterClassExW(WndClass definition);
        boolean UnregisterClassW(WString name, Pointer instance);
        Pointer CreateWindowExW(int extended, WString name, WString title, int style, int x, int y,
            int width, int height, Pointer parent, Pointer menu, Pointer instance, Pointer parameter);
        Pointer DefWindowProcW(Pointer window, int message, Pointer wParam, Pointer lParam);
        boolean DestroyWindow(Pointer window);
        boolean ShowWindow(Pointer window, int command);
        boolean SetWindowPos(Pointer window, Pointer after, int x, int y, int width, int height, int flags);
        boolean IsWindowVisible(Pointer window);
        boolean IsIconic(Pointer window);
        Pointer GetForegroundWindow();
        boolean SetWindowDisplayAffinity(Pointer window, int affinity);
        boolean GetWindowDisplayAffinity(Pointer window, IntByReference affinity);
        boolean ClientToScreen(Pointer window, Point point);
        Pointer GetDC(Pointer window);
        int ReleaseDC(Pointer window, Pointer dc);
        boolean UpdateLayeredWindow(Pointer window, Pointer destinationDc, Point destination, Size size,
            Pointer sourceDc, Point source, int colorKey, Blend blend, int flags);
        boolean PeekMessageW(Message message, Pointer window, int min, int max, int flags);
        boolean TranslateMessage(Message message);
        Pointer DispatchMessageW(Message message);
    }
    public interface Gdi extends StdCallLibrary {
        Gdi INSTANCE = Native.load("gdi32", Gdi.class);
        Pointer CreateCompatibleDC(Pointer dc);
        Pointer CreateDIBSection(Pointer dc, BitmapInfo info, int usage, PointerByReference bits, Pointer section, int offset);
        Pointer SelectObject(Pointer dc, Pointer object);
        boolean DeleteObject(Pointer object);
        boolean DeleteDC(Pointer dc);
    }
    public interface Kernel extends StdCallLibrary {
        Kernel INSTANCE = Native.load("kernel32", Kernel.class);
        Pointer GetModuleHandleW(WString name);
    }
    public interface Dwm extends StdCallLibrary {
        Dwm INSTANCE = Native.load("dwmapi", Dwm.class);
        int DwmIsCompositionEnabled(IntByReference enabled);
    }
    @Structure.FieldOrder({"x", "y"})
    public static class Point extends Structure { public int x, y; }
    @Structure.FieldOrder({"cx", "cy"})
    public static class Size extends Structure { public int cx, cy; }
    @Structure.FieldOrder({"BlendOp", "BlendFlags", "SourceConstantAlpha", "AlphaFormat"})
    public static class Blend extends Structure { public byte BlendOp, BlendFlags, SourceConstantAlpha, AlphaFormat; }
    @Structure.FieldOrder({"cbSize", "style", "lpfnWndProc", "cbClsExtra", "cbWndExtra", "hInstance", "hIcon", "hCursor", "hbrBackground", "lpszMenuName", "lpszClassName", "hIconSm"})
    public static class WndClass extends Structure {
        public int cbSize, style;
        public WindowProc lpfnWndProc;
        public int cbClsExtra, cbWndExtra;
        public Pointer hInstance, hIcon, hCursor, hbrBackground;
        public WString lpszMenuName, lpszClassName;
        public Pointer hIconSm;
    }
    @Structure.FieldOrder({"biSize", "biWidth", "biHeight", "biPlanes", "biBitCount", "biCompression", "biSizeImage", "biXPelsPerMeter", "biYPelsPerMeter", "biClrUsed", "biClrImportant"})
    public static class BitmapHeader extends Structure {
        public int biSize, biWidth, biHeight;
        public short biPlanes, biBitCount;
        public int biCompression, biSizeImage, biXPelsPerMeter, biYPelsPerMeter, biClrUsed, biClrImportant;
    }
    @Structure.FieldOrder({"header", "color"})
    public static class BitmapInfo extends Structure { public BitmapHeader header = new BitmapHeader(); public int color; }
    @Structure.FieldOrder({"hwnd", "message", "wParam", "lParam", "time", "point", "privateValue"})
    public static class Message extends Structure {
        public Pointer hwnd;
        public int message;
        public Pointer wParam, lParam;
        public int time;
        public Point point = new Point();
        public int privateValue;
    }
}
