package livehider.mixin.accessor;

import com.mojang.blaze3d.opengl.DirectStateAccess;
import com.mojang.blaze3d.opengl.FrameBufferAttachment;
import com.mojang.blaze3d.opengl.FrameBufferCache;
import livehider.overlay.OverlayScreenTextureView;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Route the synthetic screen attachment to OpenGL's default framebuffer. */
@Mixin(FrameBufferCache.class)
public class FrameBufferCacheMixin {
    @Inject(method = "getFbo", at = @At("HEAD"), cancellable = true)
    private void liveHider$screenFbo(DirectStateAccess dsa, List<FrameBufferAttachment> colors,
                                     FrameBufferAttachment depth, CallbackInfoReturnable<Integer> cir) {
        if (colors.size() == 1 && colors.getFirst() instanceof OverlayScreenTextureView && depth == null) {
            cir.setReturnValue(0);
        }
    }
}
