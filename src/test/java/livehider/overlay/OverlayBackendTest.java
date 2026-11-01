package livehider.overlay;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OverlayBackendTest {
    @Test void recognizesNativeBackendsWithoutGuessingForUnknownDevices() {
        assertEquals(OverlayBackend.OPENGL_SWAP, OverlayBackend.select("OpenGL"));
        assertEquals(OverlayBackend.VULKAN_WINDOW, OverlayBackend.select("Vulkan"));
        assertEquals(OverlayBackend.UNSUPPORTED, OverlayBackend.select(null));
        assertEquals(OverlayBackend.UNSUPPORTED, OverlayBackend.select("Metal"));
        assertEquals(OverlayBackend.UNSUPPORTED, OverlayBackend.select("SomeOpenGLWrapper"));
    }
}
