package livehider.mixin.accessor;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * {@code com.mojang.renderpearl.backend.opengl.GlTexture} is package-private in 26.4,
 * while {@link #liveHider$glId()} invokes its public {@code glId()} method.
 */
@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlTexture", remap = false)
public interface GlTextureAccessor {
    @Invoker("glId")
    int liveHider$glId();
}
