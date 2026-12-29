package livehider.overlay;

/**
 * Separates a new GUI snapshot from display frames that reuse a host client's cached HUD.
 * All {@code System.nanoTime()} timing uses wrap-safe signed differences and explicit boolean flags
 * so negative or wrap-around monotonic clocks never misbehave.
 */
final class OverlayGuiFrame {
    private static final long EMPTY_HOLD_NANOS = 250_000_000L;
    static final long FAIL_OPEN_NANOS = 400_000_000L;
    static final long STEADY_REDRAW_INTERVAL_NANOS = 8_333_333L;

    private boolean invalidated = true;
    private boolean updateRequested;
    private boolean cleared;
    private boolean presentable;
    private long revision;
    private boolean hasContent;
    private boolean refreshRequested;

    private boolean hasEmptySince;
    private long emptySince;
    private boolean hasUnpresentableSince;
    private long unpresentableSince;
    private boolean hasLastRender;
    private long lastRenderNanos;
    private boolean hasLastDraw;
    private long lastDrawNanos;
    private boolean hasLastSwap;
    private long lastSwapNanos;
    private boolean hasSwapStalledSince;
    private long swapStalledSince;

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
    boolean shouldRender(boolean content, long now) {
        if (content) {
            hasContent = true;
            hasEmptySince = false;
            return true;
        }
        if (invalidated) return true;
        if (!updateRequested || !hasContent) return false;
        if (!hasEmptySince) {
            emptySince = now;
            hasEmptySince = true;
        }
        return (now - emptySince) >= EMPTY_HOLD_NANOS;
    }

    /** OpenGL-swap variant capping steady-state HUD FBO redraws at ~120 Hz. */
    boolean shouldRenderSteady(boolean content, long now) {
        if (!shouldRender(content, now)) return false;
        if (content && !invalidated && !refreshRequested && presentable
                && hasLastRender && (now - lastRenderNanos) < STEADY_REDRAW_INTERVAL_NANOS) {
            return false;
        }
        return true;
    }

    void requestUpdate() {
        refreshRequested = true;
        updateRequested = true;
        hasEmptySince = false;
        hasLastRender = false;
    }

    boolean beginDraw(boolean content, long now) {
        updateRequested = true;
        presentable = false;
        lastRenderNanos = now;
        hasLastRender = true;
        boolean firstPass = !cleared;
        cleared = true;
        if (!firstPass) return false;
        if (content) {
            hasContent = true;
            hasEmptySince = false;
            return true;
        }
        if (!hasContent) return true;
        if (!hasEmptySince) {
            emptySince = now;
            hasEmptySince = true;
        }
        if ((now - emptySince) < EMPTY_HOLD_NANOS) return false;
        hasContent = false;
        hasEmptySince = false;
        return true;
    }

    void endDraw() {
        endDraw(System.nanoTime());
    }

    void endDraw(long now) {
        presentable = true;
        invalidated = false;
        refreshRequested = false;
        hasUnpresentableSince = false;
        lastDrawNanos = now;
        hasLastDraw = true;
        revision++;
    }

    void markPresented(long now) {
        lastSwapNanos = now;
        hasLastSwap = true;
        hasSwapStalledSince = false;
    }

    private boolean isAwaitingSwap() {
        return hasLastDraw && (!hasLastSwap || (lastSwapNanos - lastDrawNanos) < 0L);
    }

    boolean isSwapStalled(long now) {
        return presentable
                && isAwaitingSwap()
                && hasSwapStalledSince
                && (now - swapStalledSince) >= FAIL_OPEN_NANOS;
    }

    long revision() { return revision; }

    boolean canPresent() {
        return presentable;
    }

    boolean canHostRedirectedHud(long now) {
        if (!presentable) {
            if (!hasUnpresentableSince) {
                unpresentableSince = now;
                hasUnpresentableSince = true;
                return true;
            }
            return (now - unpresentableSince) < FAIL_OPEN_NANOS;
        }
        hasUnpresentableSince = false;
        if (isAwaitingSwap()) {
            if (!hasSwapStalledSince) {
                swapStalledSince = now;
                hasSwapStalledSince = true;
            }
            return (now - swapStalledSince) < FAIL_OPEN_NANOS;
        }
        hasSwapStalledSince = false;
        return true;
    }

    boolean holdsContent() {
        return hasContent;
    }

    void invalidate() {
        invalidated = true;
        updateRequested = true;
        cleared = false;
        presentable = false;
        hasContent = false;
        hasEmptySince = false;
        hasUnpresentableSince = false;
        hasSwapStalledSince = false;
        hasLastRender = false;
    }
}
