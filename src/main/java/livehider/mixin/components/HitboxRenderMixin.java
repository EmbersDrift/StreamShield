package livehider.mixin.components;

import com.mojang.blaze3d.pipeline.RenderTarget;
import livehider.LiveHider;
import livehider.overlay.OverlayRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class HitboxRenderMixin {
    @Shadow @Final private LevelRenderState levelRenderState;
    @Shadow @Final private LevelTargetBundle targets;

    @Inject(method = "lambda$addMainPass$0", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/LevelRenderer;executeOutline(Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;)V"))
    private void liveHider$draw(CallbackInfo ci) {
        // After both classic transparency and OIT finish writing world depth, and before
        // always-on-top clears depth, render redirected hitboxes into the private overlay target.
        OverlayRenderer renderer = LiveHider.getRenderer();
        if (renderer == null) return;
        try {
            RenderTarget mainTarget = this.targets.main != null ? this.targets.main.get() : null;
            renderer.getHitboxOverlay().render(this.levelRenderState.cameraRenderState, mainTarget);
        } catch (RuntimeException | LinkageError error) {
            LiveHider.reportOverlayFailure("HITBOX_RENDER_FAILED");
        }
    }
}
