package livehider.overlay;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import livehider.LiveHider;
import livehider.overlay.platform.CaptureExcludedWindow;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFWNativeWin32;

import java.util.Optional;
import java.util.function.BooleanSupplier;

/** Vulkan uses an owned Windows overlay, never an OpenGL hook or the game's present image. */
final class WindowOverlayPresenter implements AutoCloseable {
    private final CaptureExcludedWindow window;
    private RenderTarget composed;
    private GpuBuffer readback;
    private boolean pending, closed, hadHitboxes;
    private long generation, lastGuiRevision = -1, nextReadback;

    WindowOverlayPresenter() {
        window = new CaptureExcludedWindow(GLFWNativeWin32.glfwGetWin32Window(
            Minecraft.getInstance().getWindow().handle()));
    }

    void invalidate() {
        generation++;
        lastGuiRevision = -1;
        window.hide();
    }

    void present(RenderTarget gui, long revision, RenderTarget hitboxes, BooleanSupplier stillCurrent) {
        if (closed) return;
        if (gui == null && hitboxes == null) {
            invalidate();
            hadHitboxes = false;
            return;
        }
        if (!window.canDisplay()) {
            invalidate();
            return;
        }
        if (hadHitboxes && hitboxes == null) invalidate();
        hadHitboxes = hitboxes != null;
        if (pending || (hitboxes == null && revision == lastGuiRevision) || System.nanoTime() < nextReadback) return;
        var mc = Minecraft.getInstance();
        int width = mc.getWindow().getWidth(), height = mc.getWindow().getHeight();
        int size = OverlayPixels.byteSize(width, height);
        if (composed == null) {
            composed = new TextureTarget("StreamShield Vulkan private window", width, height, false, GpuFormat.RGBA8_UNORM);
        } else if (composed.width != width || composed.height != height) {
            composed.resize(width, height);
        }
        if (readback == null || readback.size() != size) {
            if (readback != null) readback.close();
            readback = RenderSystem.getDevice().createBuffer(() -> "StreamShield private readback",
                GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, size);
        }
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        encoder.clearColorTexture(composed.getColorTexture(), new org.joml.Vector4f(0));
        if (hitboxes != null) composite(hitboxes);
        if (gui != null) composite(gui);
        long ticket = generation;
        GpuBuffer buffer = readback;
        pending = true;
        // At most one asynchronous readback, capped at 60 Hz, without an explicit fence wait.
        nextReadback = System.nanoTime() + 16_666_667;
        encoder.copyTextureToBuffer(composed.getColorTexture(), buffer, 0, () -> {
            pending = false;
            if (closed || ticket != generation || !stillCurrent.getAsBoolean()
                    || width != mc.getWindow().getWidth() || height != mc.getWindow().getHeight()) return;
            try (var mapped = buffer.map(true, false)) {
                window.display(mapped.data(), width, height);
                lastGuiRevision = revision;
            } catch (RuntimeException | LinkageError error) {
                invalidate();
                LiveHider.reportOverlayFailure("PRIVATE_WINDOW_FAILED");
            }
        }, 0);
        encoder.submit();
    }

    private void composite(RenderTarget source) {
        try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "StreamShield private layer", composed.getColorTextureView(), Optional.empty())) {
            pass.setPipeline(OverlayPipelines.WINDOW_COMPOSITE);
            pass.bindTexture("InSampler", source.getColorTextureView(),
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
            if (readback != null) readback.close();
            if (composed != null) composed.destroyBuffers();
            readback = null;
            composed = null;
        }
    }
}
