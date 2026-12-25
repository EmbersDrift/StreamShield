package livehider.overlay;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OverlayBackendTest {
    @Test void recognizesOpenGlAndMarksVulkanOrUnknownAsUnsupported() {
        assertEquals(OverlayBackend.OPENGL_SWAP, OverlayBackend.select("OpenGL"));
        assertTrue(OverlayBackend.OPENGL_SWAP.isOverlaySupported());
        assertEquals(OverlayBackend.VULKAN_UNSUPPORTED, OverlayBackend.select("Vulkan"));
        assertFalse(OverlayBackend.VULKAN_UNSUPPORTED.isOverlaySupported());
        assertEquals(OverlayBackend.UNSUPPORTED, OverlayBackend.select(null));
        assertEquals(OverlayBackend.UNSUPPORTED, OverlayBackend.select("Metal"));
        assertEquals(OverlayBackend.UNSUPPORTED, OverlayBackend.select("SomeOpenGLWrapper"));
    }
}
