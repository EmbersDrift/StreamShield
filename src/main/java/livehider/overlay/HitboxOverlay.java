package livehider.overlay;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.gizmos.DrawableGizmoPrimitives;
import net.minecraft.client.renderer.state.level.CameraRenderState;

/**
 * Owns only F3+B and custom-hitbox geometry. Never flushes Minecraft's buffer source or item queues.
 * The target is composited at native swap time, separately from the main world target.
 */
public final class HitboxOverlay implements AutoCloseable {
    private DrawableGizmoPrimitives pending = new DrawableGizmoPrimitives();
    private SubmitNodeStorage customSubmissions = new SubmitNodeStorage();
    private RenderTarget target;
    private RenderBuffers renderBuffers;
    private FeatureRenderDispatcher dispatcher;
    private boolean pendingEmpty = true;
    private boolean customEmpty = true;
    private boolean drawing;
    private boolean dirty;

    public DrawableGizmoPrimitives primitives() {
        pendingEmpty = false;
        return pending;
    }

    /** Isolated collector for third-party hitbox renderers (e.g. Custom Hitboxes / HitboxChanger). */
    public SubmitNodeCollector customCollector() {
        customEmpty = false;
        return customSubmissions;
    }

    public void beginFrame() {
        if (!pendingEmpty) {
            pending = new DrawableGizmoPrimitives();
            pendingEmpty = true;
        }
        if (!customEmpty) {
            customSubmissions = new SubmitNodeStorage();
            customEmpty = true;
        }
        dirty = false;
    }

    public void render(CameraRenderState camera) {
        if (drawing || (pendingEmpty && customEmpty)) return;
        boolean hasVanilla = !pendingEmpty;
        boolean hasCustom = !customEmpty;
        DrawableGizmoPrimitives geometry = pending;
        SubmitNodeStorage custom = customSubmissions;
        pending = new DrawableGizmoPrimitives();
        customSubmissions = new SubmitNodeStorage();
        pendingEmpty = true;
        customEmpty = true;
        Minecraft mc = Minecraft.getInstance();
        if (!canPresent(mc)) {
            dirty = false;
            return;
        }
        // Use the active world's depth, without writing back into the world's depth buffer.
        GpuTextureView depth = RenderSystem.outputDepthTextureOverride;
        if (depth == null) depth = mc.gameRenderer.mainRenderTarget().getDepthTextureView();
        // Without valid world depth, presenting hitboxes would expose entities behind walls.
        if (depth == null || depth.isClosed()) {
            dirty = false;
            return;
        }
        int width = depth.getWidth(0);
        int height = depth.getHeight(0);
        if (target == null) {
            target = new TextureTarget("StreamShield hitboxes", width, height, true, GpuFormat.RGBA8_UNORM);
        } else if (target.width != width || target.height != height) {
            target.resize(width, height);
        }
        RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(
            target.getColorTexture(), new org.joml.Vector4f(0), target.getDepthTexture(), 0.0);
        RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(depth.texture(), target.getDepthTexture(),
            depth.baseMipLevel(), 0, 0, 0, 0, width, height);
        if (dispatcher == null) {
            renderBuffers = new RenderBuffers(1);
            dispatcher = new FeatureRenderDispatcher(renderBuffers, mc.getModelManager(), mc.getAtlasManager(),
                mc.font, mc.gameRenderer.gameRenderState());
        }
        // Both storage and dispatcher are isolated. The world's PreparedFrame is in use here;
        // reusing its dispatcher would reset its staged buffers or throw "already in use".
        drawing = true;
        try (ScopedRenderState<TargetState> ignored = new ScopedRenderState<>(TargetState::current,
                TargetState::apply, new TargetState(target.getColorTextureView(), target.getDepthTextureView()))) {
            if (hasVanilla) {
                SubmitNodeStorage isolated = new SubmitNodeStorage();
                geometry.submit(isolated, camera, false);
                dispatcher.renderAllFeatures(isolated);
            }
            if (hasCustom) {
                dispatcher.renderAllFeatures(custom);
            }
            dirty = true;
        } finally {
            // 26.2 moved frame finalisation out of FeatureRenderDispatcher into RenderBuffers:
            // StagedVertexBuffer.upload() takes GpuBuffers from per-frame pools and only
            // RenderBuffers.endFrame() fences and recycles them. Without this call every frame
            // allocates fresh >=256 KB GPU buffers that are never freed (native leak).
            if (renderBuffers != null) {
                try {
                    renderBuffers.endFrame();
                } catch (RuntimeException ignored) {
                    // A failed recycle must never take the world pass down with it.
                }
            }
            drawing = false;
        }
    }

    public RenderTarget takeFrame() {
        // Screens may open after world extraction, before the native swap callback.
        // Discard this frame rather than replaying it when the screen closes.
        if (!canPresent(Minecraft.getInstance())) {
            beginFrame();
            return null;
        }
        if (!dirty) return null;
        dirty = false;
        return target;
    }

    private static boolean canPresent(Minecraft mc) {
        return HitboxVisibility.canDraw(mc.level != null, mc.gui.screen() != null, mc.gui.overlay() != null);
    }

    public void resize(int width, int height) {
        if (width > 0 && height > 0 && target != null) target.resize(width, height);
        beginFrame();
    }

    @Override public void close() {
        beginFrame();
        try {
            if (target != null) target.destroyBuffers();
        } finally {
            target = null;
            try {
                if (dispatcher != null) dispatcher.close();
            } finally {
                dispatcher = null;
                if (renderBuffers != null) renderBuffers.close();
                renderBuffers = null;
            }
        }
    }

    private record TargetState(GpuTextureView color, GpuTextureView depth) {
        static TargetState current() {
            return new TargetState(RenderSystem.outputColorTextureOverride, RenderSystem.outputDepthTextureOverride);
        }
        void apply() {
            RenderSystem.outputColorTextureOverride = color;
            RenderSystem.outputDepthTextureOverride = depth;
        }
    }
}
