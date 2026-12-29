package livehider.mixin;

import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.platform.WindowEventHandler;
import livehider.LiveHider;
import livehider.overlay.WindowOverlayHooks;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Prevents Windows Exclusive Fullscreen and DWM DirectFlip/MPO bypass while any StreamShield
 * privacy overlay is active, ensuring the capture-excluded layered window remains visible locally.
 */
@Mixin(Window.class)
public abstract class WindowMixin implements WindowOverlayHooks {
    @Shadow private boolean borderlessFullscreen;
    @Shadow private boolean fullscreen;
    @Shadow @Final private WindowEventHandler eventHandler;

    @Shadow private void setMode() {}
    @Shadow private boolean isWindowFullscreen() { return false; }
    @Shadow public abstract boolean isExclusiveFullscreen();

    @Inject(method = "useBorderlessFullscreenWindow()Z", at = @At("HEAD"), cancellable = true)
    private void forceBorderlessWhenOverlayActive(CallbackInfoReturnable<Boolean> cir) {
        if (Util.getPlatform() == Util.OS.WINDOWS && LiveHider.hasAnyActiveOverlay()) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "framebufferWidthPadding()I", at = @At("HEAD"), cancellable = true)
    private void padBorderlessAgainstDirectFlip(CallbackInfoReturnable<Integer> cir) {
        if (this.borderlessFullscreen && Util.getPlatform() == Util.OS.WINDOWS && LiveHider.hasAnyActiveOverlay()) {
            cir.setReturnValue(1);
        }
    }

    @Override
    public boolean liveHider$isAnyFullscreen() {
        return this.fullscreen || isWindowFullscreen() || isExclusiveFullscreen();
    }

    @Override
    public void liveHider$reapplyFullscreenMode() {
        if (liveHider$isAnyFullscreen()) {
            setMode();
            eventHandler.framebufferSizeChanged();
        }
    }
}
