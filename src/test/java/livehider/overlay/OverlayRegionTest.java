package livehider.overlay;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OverlayRegionTest {
    @Test void scalesRoundsOutwardsAndClampsToTheFramebuffer() {
        var bounds = new OverlayRegion.Bounds();
        bounds.include(-20, 10.25, 200, 100);
        bounds.include(100, 100, 260, 110);
        assertEquals(new OverlayRegion(0, 28, 782, 304), bounds.pixels(1920, 1080, 3));
    }

    @Test void cropCoordinatesRetainBottomUpReadbackOrder() {
        var region = new OverlayRegion(100, 200, 500, 300);
        assertEquals(580, region.textureY(1080));
        assertEquals(0, OverlayRegion.full(1920, 1080).textureY(1080));
    }

    @Test void emptyAndOffscreenCommandsNeedNoTransferButUnknownBoundsUseTheWholeTarget() {
        var bounds = new OverlayRegion.Bounds();
        assertNull(bounds.pixels(1920, 1080, 3));
        bounds.include(-100, -100, -50, -50);
        assertNull(bounds.pixels(1920, 1080, 3));
        bounds.unknown();
        assertEquals(OverlayRegion.full(1920, 1080), bounds.pixels(1920, 1080, 3));
    }
}
