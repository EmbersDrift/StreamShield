package livehider.overlay;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OverlayPipelinesTest {
    @Test void windowCompositeDoesNotRequestMissingDepthAttachment() {
        // VulkanRenderPipeline only builds its withoutDepth variant for null depth state.
        assertNull(OverlayPipelines.WINDOW_COMPOSITE.getDepthStencilState());
        assertTrue(OverlayPipelines.WINDOW_COMPOSITE.getColorTargetState().writeAlpha());
        assertEquals(com.mojang.blaze3d.pipeline.BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA,
            OverlayPipelines.WINDOW_COMPOSITE.getColorTargetState().blendFunction().orElseThrow());
    }
}
