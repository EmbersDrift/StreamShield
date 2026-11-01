package livehider.smoke.mixin;

import com.mojang.blaze3d.platform.FramerateLimitTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The menu normally caps at 60 FPS, which would make this isolated workload comparison meaningless. */
@Mixin(FramerateLimitTracker.class)
abstract class BenchmarkLimitMixin {
    @Inject(method = "getFramerateLimit()I", at = @At("HEAD"), cancellable = true)
    private void uncapOnlySyntheticBenchmark(CallbackInfoReturnable<Integer> ci) {
        if (Boolean.getBoolean("streamshield.smoke.benchmark")) ci.setReturnValue(260);
    }
}
