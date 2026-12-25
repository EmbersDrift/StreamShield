package livehider.smoke.mixin;

import net.minecraft.client.Minecraft;
import org.lwjgl.sdl.SDLVideo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep OBS bound to the synthetic client even when Minecraft refreshes its window title. */
@Mixin(Minecraft.class)
abstract class ProbeTitleMixin {
    @Inject(method = "updateTitle()V", at = @At("RETURN"))
    private void keepSyntheticTitle(CallbackInfo ci) {
        if (Boolean.getBoolean("streamshield.smoke")) {
            SDLVideo.SDL_SetWindowTitle(((Minecraft) (Object) this).getWindow().handle(),
                "StreamShield Synthetic Probe - Minecraft 26.3");
        }
    }
}
