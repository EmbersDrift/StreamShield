package livehider.mixin.accessor;

import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.Mutable;
import net.minecraft.client.renderer.state.gui.GuiRenderState;

/**
 * Accessors for private fields of {@link GuiRenderer} needed to build the overlay renderer.
 * Ported from obs-overlay (MIT, author zziger).
 */
@Mixin(GuiRenderer.class)
public interface GuiRendererAccessor {
    @Accessor("featureRenderDispatcher")
    FeatureRenderDispatcher getFeatureRenderDispatcher();

    /** Only used on StreamShield's own renderer when consuming the latest queued snapshot. */
    @Mutable
    @Accessor("renderState")
    void liveHider$setRenderState(GuiRenderState state);

}
