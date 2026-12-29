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

    @Test void splitsOppositeCornerHudElementsIntoDisjointSubRegions() {
        var bounds = new OverlayRegion.Bounds();
        // Top-left coords (60x20 GUI -> 180x60 px at scale 3) and bottom-right FPS (50x15 GUI -> 150x45 px).
        bounds.include(4, 4, 64, 24);
        bounds.include(580, 340, 630, 355);
        OverlayRegion[] regions = bounds.regions(1920, 1080, 3);
        assertEquals(2, regions.length, "Opposite corners must stay separate instead of inflating to full screen");
        long totalArea = regions[0].area() + regions[1].area();
        long fullArea = 1920L * 1080L;
        assertTrue(totalArea * 20L < fullArea, "Disjoint area should be <5% of 1080p, was " + totalArea);
        // Verify pairwise disjointness.
        OverlayRegion a = regions[0], b = regions[1];
        assertFalse(a.x() < b.x() + b.width() && a.x() + a.width() > b.x()
            && a.y() < b.y() + b.height() && a.y() + a.height() > b.y());
    }

    @Test void capsMultiRegionsAtMaxRectsAndCollapsesDenseCoverage() {
        var bounds = new OverlayRegion.Bounds();
        // 12 widely spaced small rects across 1920x1080 -> must cap at MAX_RECTS (8).
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 4; col++) {
                double x = col * 150 + 10;
                double y = row * 110 + 10;
                bounds.include(x, y, x + 20, y + 15);
            }
        }
        OverlayRegion[] capped = bounds.regions(1920, 1080, 3);
        assertTrue(capped.length >= 2 && capped.length <= OverlayRegion.MAX_RECTS);

        // Dense coverage (>=70% of outer box) collapses cleanly to 1 region.
        bounds.reset();
        bounds.include(0, 0, 300, 180);
        bounds.include(310, 0, 640, 180);
        bounds.include(0, 190, 640, 360);
        OverlayRegion[] dense = bounds.regions(1920, 1080, 3);
        assertEquals(1, dense.length);
    }
}
