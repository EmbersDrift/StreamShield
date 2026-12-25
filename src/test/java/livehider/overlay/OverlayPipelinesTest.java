package livehider.overlay;

import com.mojang.renderpearl.api.pipeline.BlendFunction;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OverlayPipelinesTest {
    @Test void windowCompositePreservesPremultipliedAlphaWithoutDepthAttachment() {
        assertNull(OverlayPipelines.WINDOW_COMPOSITE.getDepthStencilState());
        var colorState = OverlayPipelines.WINDOW_COMPOSITE.getColorTargetStates().getFirst();
        assertTrue(colorState.writeAlpha());
        assertEquals(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA,
            colorState.blendFunction().orElseThrow());
    }
}
