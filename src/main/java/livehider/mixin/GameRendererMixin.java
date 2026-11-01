package livehider.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.cursor.CursorType;
import java.util.Objects;
import livehider.LiveHider;
import livehider.LiveHiderConfig;
import livehider.mixin.accessor.GuiGraphicsAccessor;
import livehider.overlay.OverlayRenderer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.At.Shift;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Wraps the GUI render pass to draw the overlay, and fixes the cursor state.
 * Ported from obs-overlay (MIT, author zziger).
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Shadow @Final private Minecraft minecraft;
    @Inject(method = "render(Lnet/minecraft/client/DeltaTracker;Z)V", at = @At("RETURN"))
    private void presentPrivateWindow(DeltaTracker delta, boolean renderLevel, CallbackInfo ci) {
        // Compose the private window on the render thread before the main frame is presented.
        // This pass never writes into the game's present image.
        OverlayRenderer renderer = LiveHider.getRenderer();
        if (renderer != null) renderer.presentVulkanFrame();
    }
    @Inject(
        method = "render(Lnet/minecraft/client/DeltaTracker;Z)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;render()V", shift = Shift.BEFORE)
    )
    private void renderTestIcon(DeltaTracker deltaTracker, boolean renderLevel, CallbackInfo ci) {
        if (LiveHider.getIsInitialized()) {
            GuiGraphicsExtractor overlayGraphics = LiveHider.getAPI().getOverlayGuiGraphics();
            if (overlayGraphics != null && ((GuiGraphicsAccessor) overlayGraphics).getPendingCursor() != CursorType.DEFAULT) {
                overlayGraphics.applyCursor(this.minecraft.getWindow());
            }
        }
        if (LiveHiderConfig.get().showTestIcon && LiveHider.getIsInitialized()) {
            try {
                GuiGraphicsExtractor overlayGraphics = Objects.requireNonNull(LiveHider.getRenderer()).getGuiGraphics();
                Minecraft mc = this.minecraft;
                String lang = mc.getLanguageManager().getSelected();
                String label = (lang != null && lang.startsWith("zh")) ? "屏幕测试" : "Screen Test";
                overlayGraphics.text(mc.font, label, 2, 2, 0xFFFFFFFF, true);
                OverlayRenderer renderer = LiveHider.getRenderer();
                if (renderer != null) {
                    renderer.beginDraw();
                    renderer.endDraw();
                }
            } catch (Exception ignored) {
            }
        }
    }

    @WrapOperation(
        method = "render(Lnet/minecraft/client/DeltaTracker;Z)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;render()V")
    )
    private void wrapGuiRendering(GuiRenderer instance, Operation<Void> original) {
        // Preserve other mods' wrappers and invoke the normal GUI render chain exactly once.
        boolean shield = livehider.client.PrivacyShield.active();
        var privacyRoute = livehider.overlay.PrivacyCapturePolicy.route(shield, LiveHider.getIsInitialized(),
            livehider.client.PrivacyShield.safeDialogVisible());
        if (shield) {
            clearProtectedCapture();
            if (privacyRoute == livehider.overlay.PrivacyCapturePolicy.Route.PRIVATE_OVERLAY) {
                OverlayRenderer renderer = LiveHider.getRenderer();
                renderer.beginDraw();
                try {
                    original.call(instance);
                } catch (RuntimeException | LinkageError error) {
                    LiveHider.reportOverlayFailure("PRIVATE_GUI_FAILED");
                } finally {
                    renderer.endDraw();
                    clearProtectedCapture();
                }
            } else if (privacyRoute == livehider.overlay.PrivacyCapturePolicy.Route.SAFE_RECOVERY) {
                // Only a fixed, non-sensitive recovery dialog may draw to the capture target.
                original.call(instance);
            }
        } else {
            original.call(instance);
        }
        if (LiveHider.getIsInitialized()) {
            OverlayRenderer overlayRenderer = LiveHider.getRenderer();
            assert overlayRenderer != null;
            if (!overlayRenderer.shouldRenderGui()) return;
            try {
                GuiRenderer custom = overlayRenderer.getOverlayGuiRenderer(instance);
                overlayRenderer.beginDraw();
                try {
                    custom.render();
                } finally {
                    overlayRenderer.endDraw();
                }
            } catch (RuntimeException | LinkageError error) {
                LiveHider.reportOverlayFailure("GUI_RENDER_FAILED");
            }
        }
    }

    private void clearProtectedCapture() {
        var target = minecraft.gameRenderer.mainRenderTarget();
        if (target.getColorTexture() != null)
            com.mojang.blaze3d.systems.RenderSystem.getDevice().createCommandEncoder()
                .clearColorTexture(target.getColorTexture(), new org.joml.Vector4f(16 / 255f, 16 / 255f, 24 / 255f, 1));
    }

}
