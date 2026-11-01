package livehider.overlay;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OverlayGuiFrameTest {
    @Test void alternatingEmptyCachedExtractionsDoNotEraseAVisiblePanel() {
        var frame = completedFrame();
        for (int i = 0; i < 30; i++) {
            frame.beginFrame(false);
            frame.extracted();
            if (i % 2 == 0) {
                assertTrue(frame.shouldRender(true, i * 10_000_000L));
                frame.beginDraw(); frame.endDraw();
            } else {
                assertFalse(frame.shouldRender(false, i * 10_000_000L));
                assertTrue(frame.canPresent());
            }
        }
    }

    @Test void sustainedEmptyExtractionClearsOnceAndPanelTogglesKeepACompletedFrameAvailable() {
        var frame = completedFrame();
        frame.shouldRender(true, 0);
        frame.beginFrame(false); frame.extracted();
        assertFalse(frame.shouldRender(false, 10_000_000));
        assertTrue(frame.shouldRender(false, 60_000_000));
        frame.beginDraw(); frame.endDraw();
        frame.beginFrame(false); frame.extracted();
        assertFalse(frame.shouldRender(false, 70_000_000));
        frame.requestUpdate();
        assertTrue(frame.canPresent());
        frame.beginFrame(false);
        assertTrue(frame.needsRender());
        frame.invalidate();
        assertFalse(frame.canPresent());
        assertTrue(frame.shouldRender(false, 70_000_000));
    }

    @Test void panelCloseStillExpiresIfTheHostStopsExtractingTheHudEntirely() {
        var frame = completedFrame();
        frame.shouldRender(true, 0);
        frame.requestUpdate();
        frame.beginFrame(false);
        assertFalse(frame.shouldRender(false, 10_000_000));
        assertTrue(frame.canPresent());
        frame.beginFrame(false);
        assertTrue(frame.shouldRender(false, 70_000_000));
        frame.beginDraw(); frame.endDraw();
        frame.beginFrame(false);
        assertFalse(frame.needsRender());
    }

    @Test
    void cachedHudFramesKeepTheCompletedTargetAvailableForEverySwap() {
        var frame = new OverlayGuiFrame();
        frame.beginFrame(true);
        assertTrue(frame.needsRender());
        assertTrue(frame.beginDraw());
        frame.endDraw();

        for (int i = 0; i < 10; i++) {
            frame.beginFrame(false);
            assertFalse(frame.needsRender());
            assertTrue(frame.canPresent());
            assertTrue(frame.canPresent());
        }
    }

    @Test
    void aRealEmptyHudUpdateStillClearsThePreviousSnapshot() {
        var frame = completedFrame();
        frame.beginFrame(false);
        frame.extracted();
        assertTrue(frame.needsRender());
        assertTrue(frame.beginDraw());
        assertFalse(frame.canPresent());
        frame.endDraw();
        assertTrue(frame.canPresent());
    }

    @Test
    void screenWorldAndHudVisibilityChangesInvalidateOldPixels() {
        var frame = completedFrame();
        frame.beginFrame(true);
        assertFalse(frame.canPresent());
        assertTrue(frame.needsRender());
        frame.beginFrame(false);
        assertFalse(frame.canPresent());
        assertTrue(frame.needsRender());
    }

    @Test
    void privateGuiAndRedirectedHudShareOneClearWithinAFrame() {
        var frame = new OverlayGuiFrame();
        frame.beginFrame(true);
        assertTrue(frame.beginDraw());
        frame.endDraw();
        assertFalse(frame.beginDraw());
        frame.endDraw();
        assertTrue(frame.canPresent());
    }

    @Test
    void resizingRequiresANewCompletedTarget() {
        var frame = completedFrame();
        frame.invalidate();
        assertFalse(frame.canPresent());
        frame.beginFrame(false);
        assertTrue(frame.needsRender());
        assertTrue(frame.beginDraw());
        frame.endDraw();
        assertTrue(frame.canPresent());
    }

    private static OverlayGuiFrame completedFrame() {
        var frame = new OverlayGuiFrame();
        frame.beginFrame(true);
        frame.beginDraw();
        frame.endDraw();
        return frame;
    }
}
