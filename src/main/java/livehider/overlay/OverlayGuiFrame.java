package livehider.overlay;

/**
 * Separates a new GUI snapshot from display frames that reuse a host client's cached HUD.
 * A completed target remains presentable until a real update replaces it or its context changes.
 */
final class OverlayGuiFrame {
    static final long FAIL_OPEN_NANOS = 400_000_000L;
    /** Cap steady-state overlay FBO redraws at ~120 Hz while bypassing on context/panel changes. */
    static final long STEADY_REDRAW_INTERVAL_NANOS = 8_333_333L;

    private boolean invalidated = true;
    private boolean updateRequested;
    private boolean cleared;
    private boolean presentable;
    private boolean hadContent;
    private boolean refreshRequested;
    private long emptySince = -1;
    private long unpresentableSince = -1;
    private long lastRenderNanos = Long.MIN_VALUE;
    private long lastDrawNanos = Long.MIN_VALUE;
    private long lastSwapNanos = Long.MIN_VALUE;
    private long swapStalledSince = -1;

    void beginFrame(boolean contextChanged) {
        if (contextChanged) invalidate();
        updateRequested = invalidated || refreshRequested;
        cleared = false;
    }

    void extracted() {
        updateRequested = true;
    }

    boolean needsRender() {
        return updateRequested;
    }

    /** Cached clients can emit alternating empty extractions while a panel remains visible. */
    boolean shouldRender(boolean hasContent, long now) {
        if (hasContent) {
            hadContent = true;
            emptySince = -1;
            return true;
        }
        if (invalidated) { hadContent = false; return true; }
        if (!updateRequested || !hadContent) return false;
        if (emptySince < 0) emptySince = now;
        if (now - emptySince < 50_000_000L) return false;
        hadContent = false;
        return true;
    }

    /**
     * Steady-state variant of {@link #shouldRender(boolean, long)} that caps overlay FBO redraws
     * at ~120 Hz while letting context changes, resizes and panel toggles render immediately.
     */
    boolean shouldRenderSteady(boolean hasContent, long now) {
        if (!shouldRender(hasContent, now)) return false;
        if (hasContent && !invalidated && !refreshRequested && presentable
                && lastRenderNanos != Long.MIN_VALUE
                && now - lastRenderNanos < STEADY_REDRAW_INTERVAL_NANOS) {
            return false;
        }
        return true;
    }

    /** Request a replacement without blanking the completed display frame. */
    void requestUpdate() {
        refreshRequested = true;
        updateRequested = true;
        emptySince = -1;
        lastRenderNanos = Long.MIN_VALUE;
    }

    /** Returns true only for the first pass that needs to clear this frame's target. */
    boolean beginDraw() {
        return beginDraw(System.nanoTime());
    }

    boolean beginDraw(long now) {
        updateRequested = true;
        presentable = false;
        lastRenderNanos = now;
        boolean clear = !cleared;
        cleared = true;
        return clear;
    }

    void endDraw() {
        endDraw(System.nanoTime());
    }

    void endDraw(long now) {
        presentable = true;
        invalidated = false;
        refreshRequested = false;
        unpresentableSince = -1;
        lastDrawNanos = now;
    }

    void markPresented(long now) {
        lastSwapNanos = now;
        swapStalledSince = -1;
    }

    boolean isSwapStalled(long now) {
        return presentable
                && lastDrawNanos != Long.MIN_VALUE
                && (lastSwapNanos == Long.MIN_VALUE || lastSwapNanos < lastDrawNanos)
                && swapStalledSince >= 0
                && now - swapStalledSince >= FAIL_OPEN_NANOS;
    }

    boolean canPresent() {
        return presentable;
    }

    boolean canHostRedirectedHud(long now) {
        if (!presentable) {
            if (unpresentableSince < 0) {
                unpresentableSince = now;
                return true;
            }
            return now - unpresentableSince < FAIL_OPEN_NANOS;
        }
        unpresentableSince = -1;
        if (lastDrawNanos != Long.MIN_VALUE && (lastSwapNanos == Long.MIN_VALUE || lastSwapNanos < lastDrawNanos)) {
            if (swapStalledSince < 0) swapStalledSince = now;
            return now - swapStalledSince < FAIL_OPEN_NANOS;
        }
        swapStalledSince = -1;
        return true;
    }

    void invalidate() {
        invalidated = true;
        updateRequested = true;
        cleared = false;
        presentable = false;
        emptySince = -1;
        unpresentableSince = -1;
        swapStalledSince = -1;
        lastRenderNanos = Long.MIN_VALUE;
    }
}
