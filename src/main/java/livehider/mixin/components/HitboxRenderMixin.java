package livehider.mixin.components;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import livehider.LiveHider;
import livehider.overlay.OverlayRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LevelRenderer.class)
public abstract class HitboxRenderMixin {
    @WrapOperation(method = "lambda$addMainPass$0", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;executeTranslucent()V"))
    private void liveHider$draw(FeatureRenderDispatcher.PreparedFrame frame, Operation<Void> original,
                                @Local(argsOnly = true) LevelRenderState state) {
        // Submission happens before terrain draws in 26.2. Wait for the main world pass,
        // while world depth and projection are still active (before the always-on-top clear).
        original.call(frame);
        OverlayRenderer renderer = LiveHider.getRenderer();
        if (renderer == null) return;
        try {
            renderer.getHitboxOverlay().render(state.cameraRenderState);
        } catch (RuntimeException | LinkageError error) {
            LiveHider.reportOverlayFailure("HITBOX_RENDER_FAILED");
        }
    }
}
