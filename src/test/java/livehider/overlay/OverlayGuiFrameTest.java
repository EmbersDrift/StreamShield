package livehider.overlay;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OverlayGuiFrameTest {
    private static final long HOLD = 250_000_000L;

    @Test void alternatingEmptyCachedExtractionsDoNotEraseAVisiblePanel() {
        var frame = completedFrame();
        for (int i = 0; i < 30; i++) {
            frame.beginFrame(false);
            frame.extracted();
            if (i % 2 == 0) {
                assertTrue(frame.shouldRender(true, i * 10_000_000L));
                assertTrue(frame.beginDraw(true, i * 10_000_000L));
                frame.endDraw();
                assertTrue(frame.canPresent());
            } else {
                assertFalse(frame.shouldRender(false, i * 10_000_000L));
                assertTrue(frame.canPresent());
            }
        }
    }

    @Test void emptyExtractionHoldsTheCompletedFrameInsteadOfBlankingIt() {
        var frame = completedFrame();
        frame.beginFrame(false);
        frame.extracted();
        assertTrue(frame.needsRender());
        assertFalse(frame.beginDraw(false, 10_000_000L));
        frame.endDraw();
        assertTrue(frame.canPresent());
    }

    @Test void sustainedEmptyExtractionClearsOnceAndPanelTogglesKeepACompletedFrameAvailable() {
        var frame = completedFrame();
        frame.shouldRender(true, 0);
        frame.beginFrame(false); frame.extracted();
        assertFalse(frame.shouldRender(false, 10_000_000));
        assertTrue(frame.shouldRender(false, HOLD + 10_000_000));
        assertTrue(frame.beginDraw(false, HOLD + 10_000_000));
        frame.endDraw();
        frame.beginFrame(false); frame.extracted();
        assertFalse(frame.shouldRender(false, HOLD + 20_000_000));
        frame.requestUpdate();
        assertTrue(frame.canPresent());
        frame.beginFrame(false);
        assertTrue(frame.needsRender());
        frame.invalidate();
        assertFalse(frame.canPresent());
        assertTrue(frame.shouldRender(false, HOLD + 20_000_000));
    }

    @Test void panelCloseStillExpiresIfTheHostStopsExtractingTheHudEntirely() {
        var frame = completedFrame();
        frame.shouldRender(true, 0);
        frame.requestUpdate();
        frame.beginFrame(false);
        assertFalse(frame.shouldRender(false, 10_000_000));
        assertTrue(frame.canPresent());
        frame.beginFrame(false);
        assertTrue(frame.shouldRender(false, HOLD + 10_000_000));
        frame.beginDraw(false, HOLD + 10_000_000);
        frame.endDraw();
        frame.beginFrame(false);
        assertFalse(frame.needsRender());
    }

    @Test
    void cachedHudFramesKeepTheCompletedTargetAvailableForEverySwap() {
        var frame = new OverlayGuiFrame();
        frame.beginFrame(true);
        assertTrue(frame.needsRender());
        assertTrue(frame.beginDraw(true, 0));
        frame.endDraw();

        for (int i = 0; i < 10; i++) {
            frame.beginFrame(false);
            assertFalse(frame.needsRender());
            assertTrue(frame.canPresent());
            assertTrue(frame.canPresent());
        }
    }

    @Test
    void aRealEmptyHudUpdateStillClearsThePreviousSnapshotOnceTheHoldExpires() {
        var frame = completedFrame();
        frame.beginFrame(false);
        frame.extracted();
        assertFalse(frame.beginDraw(false, 10_000_000L));
        frame.endDraw();
        assertTrue(frame.canPresent());

        frame.beginFrame(false);
        frame.extracted();
        assertTrue(frame.beginDraw(false, HOLD + 20_000_000L));
        assertFalse(frame.canPresent());
        frame.endDraw();
        assertTrue(frame.canPresent());
    }

    @Test
    void contextChangesStillInvalidateOldPixels() {
        var frame = completedFrame();
        frame.beginFrame(true);
        assertFalse(frame.canPresent());
        assertTrue(frame.needsRender());
        // A replacement frame after a context change starts from a cleared target.
        assertTrue(frame.beginDraw(false, 0));
        frame.endDraw();
        assertTrue(frame.canPresent());
        frame.beginFrame(true);
        assertFalse(frame.canPresent());
        assertTrue(frame.needsRender());
    }

    @Test
    void privateGuiAndRedirectedHudShareOneClearWithinAFrame() {
        var frame = new OverlayGuiFrame();
        frame.beginFrame(true);
        assertTrue(frame.beginDraw(true, 0));
        frame.endDraw();
        assertFalse(frame.beginDraw(true, 0));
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
        assertTrue(frame.beginDraw(true, 0));
        frame.endDraw();
        assertTrue(frame.canPresent());
    }

    @Test
    void startupAndPostIdleInvalidateAllowHostingUntilWedged() {
        var frame = new OverlayGuiFrame();
        // Initial startup frame must route into the overlay so endDraw() can run (no deadlock).
        assertTrue(frame.canHostRedirectedHud(1_000_000L));
        assertTrue(frame.canHostRedirectedHud(1_000_000L + OverlayGuiFrame.FAIL_OPEN_NANOS - 1));
        // If endDraw() never completes past the grace window, fail open.
        assertFalse(frame.canHostRedirectedHud(1_000_000L + OverlayGuiFrame.FAIL_OPEN_NANOS));

        // Completing a draw restores hosting immediately.
        frame.beginFrame(false);
        frame.beginDraw(true, 2_000_000_000L);
        frame.endDraw();
        assertTrue(frame.canHostRedirectedHud(2_000_000_000L));

        // After a long minimize/resize invalidation, a fresh grace window begins on the next query.
        frame.invalidate();
        long afterMinimize = 60_000_000_000L;
        assertTrue(frame.canHostRedirectedHud(afterMinimize));
        assertTrue(frame.canHostRedirectedHud(afterMinimize + OverlayGuiFrame.FAIL_OPEN_NANOS - 1));
        assertFalse(frame.canHostRedirectedHud(afterMinimize + OverlayGuiFrame.FAIL_OPEN_NANOS));
    }

    @Test
    void steadyHudRedrawsAreThrottledWhilePanelTogglesRenderImmediately() {
        var frame = new OverlayGuiFrame();
        frame.beginFrame(true);
        assertTrue(frame.shouldRenderSteady(true, 1_000_000L));
        frame.beginDraw(true, 1_000_000L);
        frame.endDraw();

        // High-FPS frames inside the 120 Hz steady interval reuse the completed overlay FBO.
        frame.beginFrame(false);
        assertFalse(frame.shouldRenderSteady(true, 1_000_000L + 1_000_000L));
        assertTrue(frame.canPresent());

        // Once the interval elapses, steady redraw resumes normally.
        frame.beginFrame(false);
        assertTrue(frame.shouldRenderSteady(true, 1_000_000L + OverlayGuiFrame.STEADY_REDRAW_INTERVAL_NANOS));
        frame.beginDraw(true, 1_000_000L + OverlayGuiFrame.STEADY_REDRAW_INTERVAL_NANOS);
        frame.endDraw();

        // Panel toggles (TAB/chat/F3) bypass the throttle with 0ms latency.
        frame.requestUpdate();
        frame.beginFrame(false);
        assertTrue(frame.shouldRenderSteady(true, 1_000_000L + OverlayGuiFrame.STEADY_REDRAW_INTERVAL_NANOS + 500_000L));
    }

    @Test
    void stalledSwapCompositeFailsOpenAndRecoversWhenSwapResumes() {
        var frame = new OverlayGuiFrame();
        frame.beginFrame(true);
        frame.beginDraw(true, 1_000_000L);
        frame.endDraw(1_000_000L);

        // Within the grace window, waiting for swap still hosts on the overlay.
        assertTrue(frame.canHostRedirectedHud(1_000_000L));
        assertTrue(frame.canHostRedirectedHud(1_000_000L + OverlayGuiFrame.FAIL_OPEN_NANOS - 1));
        assertFalse(frame.isSwapStalled(1_000_000L + OverlayGuiFrame.FAIL_OPEN_NANOS - 1));

        // If wglSwapBuffers stops presenting past FAIL_OPEN_NANOS, fail open so HUD never vanishes.
        long stalledAt = 1_000_000L + OverlayGuiFrame.FAIL_OPEN_NANOS;
        assertFalse(frame.canHostRedirectedHud(stalledAt));
        assertTrue(frame.isSwapStalled(stalledAt));

        // Once swap compositing resumes, hosting is restored immediately.
        frame.markPresented(stalledAt + 10_000_000L);
        assertTrue(frame.canHostRedirectedHud(stalledAt + 10_000_000L));
        assertFalse(frame.isSwapStalled(stalledAt + 10_000_000L));
    }

    @Test
    void emptyFrameMarkPresentedPreventsSwapStallFalsePositive() {
        var frame = new OverlayGuiFrame();
        frame.beginFrame(true);
        frame.beginDraw(true, 1_000_000L);
        frame.endDraw(1_000_000L);
        frame.markPresented(1_000_000L);

        // Simulate empty private frames (e.g. Vulkan guiRegion == null) over > FAIL_OPEN_NANOS
        // where renderFrame() still confirms presentation liveness via markPresented().
        long t = 1_000_000L;
        for (int i = 0; i < 10; i++) {
            t += 100_000_000L;
            frame.beginFrame(false);
            if (frame.beginDraw(false, t)) {
                frame.endDraw(t);
            }
            if (frame.canPresent()) {
                frame.markPresented(t);
            }
            assertTrue(frame.canHostRedirectedHud(t));
            assertFalse(frame.isSwapStalled(t));
        }
    }

    @Test
    void handlesNegativeAndZeroCrossingNanoTimeSafely() {
        var frame = new OverlayGuiFrame();
        long negStart = -500_000_000L;
        frame.beginFrame(true);
        assertTrue(frame.beginDraw(true, negStart));
        frame.endDraw(negStart);
        frame.markPresented(negStart);

        // Crosses zero from negative to positive nanoTime cleanly.
        long nearZero = -100_000_000L;
        frame.beginFrame(false);
        frame.extracted();
        assertFalse(frame.shouldRender(false, nearZero));
        assertFalse(frame.shouldRender(false, 100_000_000L)); // 200ms elapsed (<250ms)
        assertTrue(frame.shouldRender(false, 200_000_000L));  // 300ms elapsed (>=250ms)
        assertTrue(frame.canHostRedirectedHud(200_000_000L));
    }

    private static OverlayGuiFrame completedFrame() {
        var frame = new OverlayGuiFrame();
        frame.beginFrame(true);
        frame.beginDraw(true, 0);
        frame.endDraw();
        return frame;
    }
}
