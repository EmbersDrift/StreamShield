package livehider.overlay;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.textures.FilterMode;
import livehider.LiveHider;
import livehider.api.DirectOverlayPainter;
import livehider.overlay.platform.CaptureExcludedWindow;
import net.minecraft.client.Minecraft;
import org.joml.Vector4f;
import org.lwjgl.sdl.SDLProperties;
import org.lwjgl.sdl.SDLVideo;

import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * Vulkan private-window presenter: uses an owned, click-through {@code WDA_EXCLUDEFROMCAPTURE}
 * layered window with multi-rect packed GPU readback (capped at 60 Hz) and an optional lazy
 * 240 Hz direct-draw vector window for zero-latency CPU primitives.
 */
final class WindowOverlayPresenter implements AutoCloseable {
    private static final long GUI_READBACK_INTERVAL_NANOS = 16_666_667L; // 60 Hz
    private static final long VISIBILITY_CHECK_INTERVAL_NANOS = 50_000_000L; // 20 Hz
    private static final long DIRECT_OVERLAY_INTERVAL_NANOS = 4_166_667L; // 240 Hz
    private static final Runnable NOOP = () -> {};
    private static final Vector4f ZERO_CLEAR = new Vector4f(0);

    private final long ownerHwnd;
    private final CaptureExcludedWindow window;
    private CaptureExcludedWindow directWindow;
    private RenderTarget composed;
    private GpuBuffer readback;
    private boolean pending, closed, ownerVisible;
    private long generation, lastGuiRevision = -1;

    // Wrap-safe System.nanoTime() deadlines with explicit boolean guards (no 0L sentinels).
    private boolean hasNextReadback, hasNextVisibilityCheck, hasNextDirectPresent;
    private long nextReadback, nextVisibilityCheck, nextDirectPresent;

    // Reused scratch arrays for multi-rect packing (zero per-frame heap allocations).
    private final int[] packedCoords = new int[OverlayRegion.MAX_RECTS * 4];
    private final int[] packedOffsets = new int[OverlayRegion.MAX_RECTS];

    // Inspected by the isolated runtime probe; never logged with private screen contents.
    private long completedReadbacks, readbackBytes;

    WindowOverlayPresenter() {
        long sdlWindow = Minecraft.getInstance().getWindow().handle();
        int props = SDLVideo.SDL_GetWindowProperties(sdlWindow);
        this.ownerHwnd = props != 0
            ? SDLProperties.SDL_GetPointerProperty(props, SDLVideo.SDL_PROP_WINDOW_WIN32_HWND_POINTER, 0L)
            : 0L;
        this.window = new CaptureExcludedWindow(ownerHwnd);
    }

    void invalidate() {
        refresh();
        window.hide();
        if (directWindow != null) directWindow.hide();
    }

    /**
     * Cancels in-flight readbacks, hides native windows, and releases GPU readback/composite
     * buffers safely (deferring in-flight GpuBuffer disposal to the completion callback).
     */
    void invalidateAndReleaseBuffers() {
        invalidate();
        if (composed != null) {
            composed.destroyBuffers();
            composed = null;
        }
        if (readback != null) {
            if (!pending && !readback.isClosed()) {
                readback.close();
            }
            // If pending, the completion callback owns closing the now-detached buffer.
            readback = null;
        }
    }

    void refresh() {
        generation++;
        lastGuiRevision = -1;
        hasNextVisibilityCheck = false;
    }

    boolean canAcceptGui(long now) {
        return !closed && !pending && (!hasNextReadback || (now - nextReadback) >= 0L);
    }

    void present(RenderTarget gui, OverlayRegion[] guiRegions, long revision, BooleanSupplier stillCurrent) {
        if (closed) return;
        if (gui == null || guiRegions == null || guiRegions.length == 0) {
            invalidate();
            return;
        }
        long now = System.nanoTime();
        if (!hasNextVisibilityCheck || (now - nextVisibilityCheck) >= 0L) {
            nextVisibilityCheck = now + VISIBILITY_CHECK_INTERVAL_NANOS;
            hasNextVisibilityCheck = true;
            ownerVisible = window.canDisplay();
            if (!ownerVisible) {
                refresh();
                window.hide();
                if (directWindow != null) directWindow.hide();
                return;
            }
        }
        if (!ownerVisible) return;
        if (pending || revision == lastGuiRevision || (hasNextReadback && (now - nextReadback) < 0L)) return;

        var mc = Minecraft.getInstance();
        int width = mc.getWindow().getWidth(), height = mc.getWindow().getHeight();
        if (width <= 0 || height <= 0) {
            invalidateAndReleaseBuffers();
            return;
        }

        // Compute tight packed readback layout across all disjoint sub-regions.
        int count = Math.min(guiRegions.length, OverlayRegion.MAX_RECTS);
        int totalSize = 0;
        int outerX0 = Integer.MAX_VALUE, outerY0 = Integer.MAX_VALUE;
        int outerX1 = Integer.MIN_VALUE, outerY1 = Integer.MIN_VALUE;
        int validCount = 0;
        for (int i = 0; i < count; i++) {
            OverlayRegion r = guiRegions[i];
            if (r == null || r.width() <= 0 || r.height() <= 0) continue;
            int subBytes = OverlayPixels.byteSize(r.width(), r.height());
            packedOffsets[validCount] = totalSize;
            int b = validCount << 2;
            packedCoords[b] = r.x();
            packedCoords[b + 1] = r.y();
            packedCoords[b + 2] = r.width();
            packedCoords[b + 3] = r.height();
            totalSize += subBytes;
            if (r.x() < outerX0) outerX0 = r.x();
            if (r.y() < outerY0) outerY0 = r.y();
            if (r.x() + r.width() > outerX1) outerX1 = r.x() + r.width();
            if (r.y() + r.height() > outerY1) outerY1 = r.y() + r.height();
            validCount++;
        }
        if (validCount == 0 || totalSize <= 0) {
            invalidate();
            return;
        }

        RenderTarget source = gui;
        if (source.width != width || source.height != height) {
            if (composed == null) {
                composed = new TextureTarget("StreamShield Vulkan private window", width, height, GpuFormat.RGBA8_UNORM, null);
            } else if (composed.width != width || composed.height != height) {
                composed.resize(width, height);
            }
            RenderSystem.getDevice().createCommandEncoder().clearColorTexture(composed.getColorTexture(), ZERO_CLEAR);
            composite(gui);
            source = composed;
        }

        // Retain capacity across size fluctuations rather than reallocating a GpuBuffer each toggle.
        if (readback == null || readback.isClosed() || readback.size() < totalSize) {
            if (readback != null && !readback.isClosed()) readback.close();
            readback = RenderSystem.getDevice().createBuffer(() -> "StreamShield private readback",
                GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, totalSize);
        }

        var encoder = RenderSystem.getDevice().createCommandEncoder();
        long ticket = generation;
        GpuBuffer buffer = readback;
        pending = true;
        nextReadback = now + GUI_READBACK_INTERVAL_NANOS;
        hasNextReadback = true;
        readbackBytes += totalSize;

        // Snapshot sub-rect layout for the async completion callback.
        final int regionCount = validCount;
        final int outX = outerX0, outY = outerY0, outW = outerX1 - outerX0, outH = outerY1 - outerY0;
        final int[] coordsCopy = regionCount > 1 ? java.util.Arrays.copyOf(packedCoords, regionCount << 2) : null;
        final int[] offsetsCopy = regionCount > 1 ? java.util.Arrays.copyOf(packedOffsets, regionCount) : null;

        Runnable onComplete = () -> {
            pending = false;
            boolean detached = (buffer != readback);
            if (closed || detached) {
                if (!buffer.isClosed()) buffer.close();
                return;
            }
            if (buffer.isClosed() || ticket != generation || !stillCurrent.getAsBoolean()
                    || width != mc.getWindow().getWidth() || height != mc.getWindow().getHeight()) {
                return;
            }
            try (var mapped = buffer.map(true, false)) {
                boolean shownOk = regionCount == 1
                    ? window.display(mapped.data(), outW, outH, outX, outY)
                    : window.displaySubRects(mapped.data(), outX, outY, outW, outH, coordsCopy, offsetsCopy, regionCount);
                if (shownOk) {
                    completedReadbacks++;
                    lastGuiRevision = revision;
                } else {
                    ownerVisible = false;
                    refresh();
                }
            } catch (RuntimeException | LinkageError error) {
                invalidate();
                LiveHider.reportOverlayFailure("PRIVATE_WINDOW_FAILED");
            }
        };

        for (int i = 0; i < regionCount; i++) {
            int b = i << 2;
            int rx = packedCoords[b], ry = packedCoords[b + 1], rw = packedCoords[b + 2], rh = packedCoords[b + 3];
            Runnable cb = (i == regionCount - 1) ? onComplete : NOOP;
            encoder.copyTextureToBuffer(source.getColorTexture(), buffer, packedOffsets[i], cb, 0,
                rx, height - ry - rh, rw, rh);
        }
    }

    /**
     * Runs optional 240 Hz direct CPU/vector painters on a lazily created second
     * {@code WDA_EXCLUDEFROMCAPTURE} window, bypassing Vulkan GPU readback completely.
     */
    void presentDirect(DirectOverlayPainter[] painters, boolean suppressed) {
        if (closed) return;
        if (painters == null || painters.length == 0 || suppressed) {
            if (directWindow != null) directWindow.hide();
            return;
        }
        long now = System.nanoTime();
        if (hasNextDirectPresent && (now - nextDirectPresent) < 0L) return;
        var mc = Minecraft.getInstance();
        int width = mc.getWindow().getWidth(), height = mc.getWindow().getHeight();
        if (width <= 0 || height <= 0) {
            if (directWindow != null) directWindow.hide();
            return;
        }
        if (directWindow == null) {
            directWindow = new CaptureExcludedWindow(ownerHwnd);
        }
        nextDirectPresent = now + DIRECT_OVERLAY_INTERVAL_NANOS;
        hasNextDirectPresent = true;
        directWindow.displayDirect(painters, width, height);
    }

    private void composite(RenderTarget source) {
        try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "StreamShield private layer",
                composed.getColorTextureView(),
                Optional.empty())) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(OverlayPipelines.WINDOW_COMPOSITE));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("InSampler", source.getColorTextureView(),
                RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
            pass.draw(3, 1, 0, 0);
        }
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        invalidate();
        try {
            window.close();
        } finally {
            try {
                if (directWindow != null) {
                    directWindow.close();
                    directWindow = null;
                }
            } finally {
                if (!pending && readback != null && !readback.isClosed()) readback.close();
                if (composed != null) composed.destroyBuffers();
                readback = null;
                composed = null;
            }
        }
    }
}
