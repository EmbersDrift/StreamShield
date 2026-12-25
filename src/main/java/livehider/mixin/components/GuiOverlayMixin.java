package livehider.mixin.components;

import livehider.LiveHider;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.client.gui.screens.Overlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Gui.class)
public class GuiOverlayMixin {
    @Inject(method = "setOverlay", at = @At("HEAD"))
    private void resourcesLoading(Overlay overlay, CallbackInfo ci) {
        if (overlay instanceof LoadingOverlay) LiveHider.resourcesLoading();
    }
}
