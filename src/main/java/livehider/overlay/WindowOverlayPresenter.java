package livehider.overlay;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.textures.FilterMode;
import livehider.LiveHider;
import livehider.overlay.platform.CaptureExcludedWindow;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPassLayouts;
import org.lwjgl.sdl.SDLProperties;
import org.lwjgl.sdl.SDLVideo;

import java.util.Optional;
import java.util.function.BooleanSupplier;

/** Vulkan uses an owned Windows overlay, never an OpenGL hook or the game's present image. */
final class WindowOverlayPresenter implements AutoCloseable {
    private final CaptureExcludedWindow window;
    private RenderTarget composed;
    private GpuBuffer readback;
    private boolean pending, closed, hadHitboxes, ownerVisible;
    private long generation, lastGuiRevision = -1, nextReadback;
    private long nextVisibilityCheck;
    // Inspected by the isolated runtime probe; never logged with private screen contents.
    private long completedReadbacks, readbackBytes;

    WindowOverlayPresenter() {
        long sdlWindow = Minecraft.getInstance().getWindow().handle();
        int props = SDLVideo.SDL_GetWindowProperties(sdlWindow);
        long hwnd = props != 0
            ? SDLProperties.SDL_GetPointerProperty(props, SDLVideo.SDL_PROP_WINDOW_WIN32_HWND_POINTER, 0L)
            : 0L;
        window = new CaptureExcludedWindow(hwnd);
    }

    void invalidate() {
        refresh();
        window.hide();
    }

    void refresh() {
        generation++;
        lastGuiRevision = -1;
    }

    boolean canAcceptGui(long now) {
        return !closed && !pending && now >= nextReadback;
    }

    void present(RenderTarget gui, OverlayRegion guiRegion, long revision, RenderTarget hitboxes, BooleanSupplier stillCurrent) {
        if (closed) return;
        if (gui == null && hitboxes == null) {
            invalidate();
            hadHitboxes = false;
            return;
        }
        long now = System.nanoTime();
        if (now >= nextVisibilityCheck) {
            nextVisibilityCheck = now + 16_666_667;
            ownerVisible = window.canDisplay();
            if (!ownerVisible) invalidate();
        }
        if (!ownerVisible) return;
        if (hadHitboxes && hitboxes == null) refresh();
        hadHitboxes = hitboxes != null;
        if (pending || (hitboxes == null && revision == lastGuiRevision) || now < nextReadback) return;
        var mc = Minecraft.getInstance();
        int width = mc.getWindow().getWidth(), height = mc.getWindow().getHeight();
        if (width <= 0 || height <= 0) {
            invalidate();
            return;
        }
        // Most frames contain only a GUI layer: read that target directly, without another full-screen pass.
        RenderTarget source = gui != null ? gui : hitboxes;
        OverlayRegion region = hitboxes == null ? guiRegion : OverlayRegion.full(width, height);
        if (region == null || region.width() <= 0 || region.height() <= 0) {
            invalidate();
            return;
        }
        if ((gui != null && hitboxes != null) || source.width != width || source.height != height) {
            if (composed == null) {
                composed = new TextureTarget("StreamShield Vulkan private window", width, height, GpuFormat.RGBA8_UNORM, null);
            } else if (composed.width != width || composed.height != height) {
                composed.resize(width, height);
            }
            RenderSystem.getDevice().createCommandEncoder().clearColorTexture(composed.getColorTexture(), new org.joml.Vector4f(0));
            if (hitboxes != null) composite(hitboxes);
            if (gui != null) composite(gui);
            source = composed;
        }
        int size = OverlayPixels.byteSize(region.width(), region.height());
        // Retain capacity across TAB size changes rather than allocate a new GPU buffer each toggle.
        if (readback == null || readback.size() < size) {
            if (readback != null) readback.close();
            readback = RenderSystem.getDevice().createBuffer(() -> "StreamShield private readback",
                GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, size);
        }
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        long ticket = generation;
        GpuBuffer buffer = readback;
        pending = true;
        // At most one asynchronous readback, capped at 60 Hz, without an explicit fence wait.
        nextReadback = now + 16_666_667;
        readbackBytes += size;
        encoder.copyTextureToBuffer(source.getColorTexture(), buffer, 0L, 0,
            region.x(), region.textureY(height), region.width(), region.height());
        // The normal game presentation submits this work and retires the fenced task.
        // An extra submit here rotates Vulkan's command pools and can wait for older submissions.
        RenderSystem.queueFencedTask(() -> {
            pending = false;
            if (closed) {
                if (!buffer.isClosed()) buffer.close();
                return;
            }
            if (buffer.isClosed() || ticket != generation || !stillCurrent.getAsBoolean()
                    || width != mc.getWindow().getWidth() || height != mc.getWindow().getHeight()) return;
            try (var mapped = buffer.map(true, false)) {
                if (window.display(mapped.data(), region.width(), region.height(), region.x(), region.y())) {
                    completedReadbacks++;
                    lastGuiRevision = revision;
                } else {
                    // Focus may change between scheduling the copy and retiring its callback.
                    // A cached/one-shot HUD must be retried when the owner becomes visible again.
                    ownerVisible = false;
                    refresh();
                }
            } catch (RuntimeException | LinkageError error) {
                invalidate();
                LiveHider.reportOverlayFailure("PRIVATE_WINDOW_FAILED");
            }
        });
    }

    private void composite(RenderTarget source) {
        try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "StreamShield private layer",
                RenderPassLayouts.COLOR_ONLY,
                composed.getColorTextureView(),
                Optional.empty())) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(OverlayPipelines.WINDOW_COMPOSITE, pass.activeSubpass()));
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
            if (!pending && readback != null && !readback.isClosed()) readback.close();
            if (composed != null) composed.destroyBuffers();
            readback = null;
            composed = null;
        }
    }
}
