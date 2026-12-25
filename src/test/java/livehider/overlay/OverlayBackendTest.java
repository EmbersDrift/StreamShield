package livehider.overlay;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OverlayBackendTest {
    @Test void recognizesNativeBackendsWithoutGuessingForUnknownDevices() {
        assertEquals(OverlayBackend.OPENGL_SWAP, OverlayBackend.select("OpenGL"));
        assertTrue(OverlayBackend.OPENGL_SWAP.isOverlaySupported());
        assertEquals(OverlayBackend.VULKAN_WINDOW, OverlayBackend.select("Vulkan"));
        assertTrue(OverlayBackend.VULKAN_WINDOW.isOverlaySupported());
        assertEquals(OverlayBackend.UNSUPPORTED, OverlayBackend.select(null));
        assertFalse(OverlayBackend.UNSUPPORTED.isOverlaySupported());
        assertEquals(OverlayBackend.UNSUPPORTED, OverlayBackend.select("Metal"));
        assertEquals(OverlayBackend.UNSUPPORTED, OverlayBackend.select("SomeOpenGLWrapper"));
    }
}
