package livehider.overlay;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import java.util.Optional;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.resources.Identifier;

/**
 * RenderPipeline used by the Vulkan private-window compositor to blend multiple private layers
 * (hitboxes + GUI) into a single premultiplied-alpha RGBA8 target before GPU readback.
 */
public final class OverlayPipelines {
    public static final RenderPipeline WINDOW_COMPOSITE =
        RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("live_hider", "pipeline/window_composite"))
            .withVertexShader("core/screentriangle")
            .withFragmentShader("core/blit_screen")
            .withBindGroupLayout(BindGroupLayouts.GLOBALS)
            .withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
            .withColorTargetState(new ColorTargetState(
                Optional.of(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA),
                ColorTargetState.WRITE_ALL))
            .withCull(false)
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            .build();

    private OverlayPipelines() {}
}
