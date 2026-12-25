package livehider.overlay.platform;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;
import livehider.overlay.OverlayHookException;
import livehider.overlay.OverlayPixels;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicLong;

/** Owned, non-activating, click-through layered window; never renders into the game's swapchain. */
public final class CaptureExcludedWindow implements AutoCloseable {
    public static final int EXCLUDED_FROM_CAPTURE = 0x11;
    private static final AtomicLong NEXT = new AtomicLong();
    private final Pointer owner;
    private final WString className = new WString("StreamShieldPrivate" + NEXT.incrementAndGet());
    private final WindowProc procedure = (hwnd, message, wParam, lParam) -> {
        if (message == 0x84) return Pointer.createConstant(-1); // HTTRANSPARENT
        if (message == 0x21) return Pointer.createConstant(3); // MA_NOACTIVATE
        return User32.INSTANCE.DefWindowProcW(hwnd, message, wParam, lParam);
    };
    private final WndClass definition = new WndClass();
    private Pointer window, memoryDc, bitmap, previousBitmap, pixels;
    private ByteBuffer dibPixels;
    private final Message message = new Message();
    private final Point origin = new Point(), sourceOrigin = new Point();
    private final Size dimensions = new Size();
    private final Blend blend = new Blend();
    private int width, height;
    private int offsetX, offsetY, windowX = Integer.MIN_VALUE, windowY = Integer.MIN_VALUE;
    private boolean registered, closed, shown;

    public CaptureExcludedWindow(long ownerHandle) {
        if (ownerHandle == 0L) fail();
        owner = Pointer.createConstant(ownerHandle);
        blend.SourceConstantAlpha = (byte) 255;
        blend.AlphaFormat = 1; // AC_SRC_ALPHA: RGB is already premultiplied.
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
            if (window == null || !User32.INSTANCE.SetWindowDisplayAffinity(window, EXCLUDED_FROM_CAPTURE)
                    || captureAffinity() != EXCLUDED_FROM_CAPTURE) fail();
        } catch (RuntimeException | LinkageError error) {
            close();
            throw error;
        }
    }

    private static void fail() { throw new OverlayHookException("PRIVATE_WINDOW_FAILED"); }

    public int captureAffinity() {
        IntByReference value = new IntByReference();
        return window != null && User32.INSTANCE.GetWindowDisplayAffinity(window, value) ? value.getValue() : 0;
    }

    public boolean canDisplay() {
        pump();
        boolean visible = !closed && User32.INSTANCE.IsWindowVisible(owner)
            && !User32.INSTANCE.IsIconic(owner) && owner.equals(User32.INSTANCE.GetForegroundWindow());
        if (!visible) hide();
        else if (window != null && shown) {
            locate();
            if (origin.x != windowX || origin.y != windowY) {
                if (!User32.INSTANCE.SetWindowPos(window, null, origin.x, origin.y, 0, 0, 1 | 4 | 16)) fail();
                windowX = origin.x; windowY = origin.y;
            }
        }
        return visible;
    }

    public void hide() {
        if (window != null && shown) User32.INSTANCE.ShowWindow(window, 0);
        shown = false;
    }

    public void display(ByteBuffer rgba, int imageWidth, int imageHeight) {
        display(rgba, imageWidth, imageHeight, 0, 0);
    }

    public boolean display(ByteBuffer rgba, int imageWidth, int imageHeight, int x, int y) {
        if (!canDisplay()) return false;
        offsetX = x; offsetY = y;
        upload(rgba, imageWidth, imageHeight);
        if (!shown) {
            User32.INSTANCE.ShowWindow(window, 4); // SW_SHOWNOACTIVATE, once per visibility transition.
            shown = true;
        }
        return true;
    }

    /** Updates the DIB while hidden too, allowing native regression checks without visible windows. */
    void upload(ByteBuffer rgba, int imageWidth, int imageHeight) {
        if (closed) throw new IllegalStateException("Private window is closed");
        int size = OverlayPixels.byteSize(imageWidth, imageHeight);
        boolean resized = width != imageWidth || height != imageHeight;
        if (resized) {
            releaseBitmap();
            BitmapInfo info = new BitmapInfo();
            info.header.biSize = info.header.size();
            info.header.biWidth = imageWidth;
            info.header.biHeight = imageHeight;
            info.header.biPlanes = 1;
            info.header.biBitCount = 32;
            info.header.biSizeImage = size;
            Pointer screen = User32.INSTANCE.GetDC(null);
            try {
                memoryDc = Gdi.INSTANCE.CreateCompatibleDC(screen);
                PointerByReference address = new PointerByReference();
                bitmap = Gdi.INSTANCE.CreateDIBSection(screen, info, 0, address, null, 0);
                pixels = address.getValue();
                if (memoryDc == null || bitmap == null || pixels == null) fail();
                previousBitmap = Gdi.INSTANCE.SelectObject(memoryDc, bitmap);
                width = imageWidth;
                height = imageHeight;
                dibPixels = pixels.getByteBuffer(0, size);
            } finally {
                User32.INSTANCE.ReleaseDC(null, screen);
            }
        }
        boolean changed = OverlayPixels.rgbaToBgraIfChanged(rgba, dibPixels, width, height);
        locate();
        if (!resized && !changed && origin.x == windowX && origin.y == windowY) return;
        dimensions.cx = width; dimensions.cy = height;
        if (!User32.INSTANCE.UpdateLayeredWindow(window, null, origin, dimensions,
                memoryDc, sourceOrigin, 0, blend, 2)) fail();
        windowX = origin.x; windowY = origin.y;
    }

    private void locate() {
        origin.x = origin.y = 0;
        if (!User32.INSTANCE.ClientToScreen(owner, origin)) fail();
        origin.x += offsetX; origin.y += offsetY;
    }

    private void pump() {
        if (window == null) return;
        while (User32.INSTANCE.PeekMessageW(message, window, 0, 0, 1)) {
            User32.INSTANCE.TranslateMessage(message);
            User32.INSTANCE.DispatchMessageW(message);
        }
    }

    private void releaseBitmap() {
        if (memoryDc != null && previousBitmap != null) Gdi.INSTANCE.SelectObject(memoryDc, previousBitmap);
        if (bitmap != null) Gdi.INSTANCE.DeleteObject(bitmap);
        if (memoryDc != null) Gdi.INSTANCE.DeleteDC(memoryDc);
        memoryDc = bitmap = previousBitmap = pixels = null;
        dibPixels = null;
        width = height = 0;
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        hide();
        releaseBitmap();
        if (window != null) User32.INSTANCE.DestroyWindow(window);
        window = null;
        if (registered) User32.INSTANCE.UnregisterClassW(className, definition.hInstance);
        registered = false;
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
