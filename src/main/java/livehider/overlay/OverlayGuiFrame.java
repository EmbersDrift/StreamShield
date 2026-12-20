package livehider.overlay;

/**
 * Separates a new GUI snapshot from display frames that reuse a host client's cached HUD.
 * A completed target remains presentable until a real update replaces it or its context changes.
 */
final class OverlayGuiFrame {
    /**
     * How long a completed frame survives an empty extraction before the HUD is allowed to blank.
     * Cached hosts emit empty extractions while a panel stays visible, and clearing on the first
     * empty frame is what makes redirected HUD modules vanish until the next real extraction.
     */
    private static final long EMPTY_HOLD_NANOS = 250_000_000L;
    /**
     * Grace window after startup or invalidation before redirected HUD falls back to the host
     * target. Measured from the first unpresentable HUD query (not the last draw) so startup and
     * post-minimize resumes always route into the overlay and let endDraw() complete.
     */
    static final long FAIL_OPEN_NANOS = 400_000_000L;
    /**
     * Cap steady-state OpenGL overlay FBO redraws at ~120 Hz so 500–2000 FPS gameplay reuses the
     * completed overlay texture instead of rerunning GuiRenderer + FBO clear every frame.
     * Context changes, resizes and panel toggles bypass this throttle immediately.
     */
    static final long STEADY_REDRAW_INTERVAL_NANOS = 8_333_333L;

    private boolean invalidated = true;
    private boolean updateRequested;
    private boolean cleared;
    private boolean presentable;
    private long revision;
    /** The target currently holds real HUD content, so it is worth keeping visible. */
    private boolean hasContent;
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
    boolean shouldRender(boolean content, long now) {
        if (content) {
            hasContent = true;
            emptySince = -1;
            return true;
        }
        // A required redraw must land even without content, so the target can be cleared.
        if (invalidated) return true;
        if (!updateRequested || !hasContent) return false;
        if (emptySince < 0) emptySince = now;
        if (now - emptySince < EMPTY_HOLD_NANOS) return false;
        return true;
    }

    /**
     * OpenGL-swap variant of {@link #shouldRender(boolean, long)} that caps steady-state HUD FBO
     * redraws at ~120 Hz while letting context changes, resizes and panel toggles render immediately.
     */
    boolean shouldRenderSteady(boolean content, long now) {
        if (!shouldRender(content, now)) return false;
        if (content && !invalidated && !refreshRequested && presentable
                && lastRenderNanos != Long.MIN_VALUE
                && now - lastRenderNanos < STEADY_REDRAW_INTERVAL_NANOS) {
            return false;
        }
        return true;
    }

    /** A panel toggle requests a replacement without blanking a completed display frame. */
    void requestUpdate() {
        refreshRequested = true;
        updateRequested = true;
        emptySince = -1;
        lastRenderNanos = Long.MIN_VALUE;
    }

    /**
     * Returns true only when this frame's draw must clear the target first. An empty extraction
     * keeps the last good frame for {@link #EMPTY_HOLD_NANOS} instead of wiping it.
     */
    boolean beginDraw(boolean content, long now) {
        updateRequested = true;
        presentable = false;
        lastRenderNanos = now;
        boolean firstPass = !cleared;
        cleared = true;
        if (!firstPass) return false;
        if (content) {
            hasContent = true;
            emptySince = -1;
            return true;
        }
        if (!hasContent) return true;
        if (emptySince < 0) emptySince = now;
        if (now - emptySince < EMPTY_HOLD_NANOS) return false;
        hasContent = false;
        emptySince = -1;
        return true;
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
        revision++;
    }

    /** Called by the swap/composite hook when the completed overlay target is actually presented. */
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

    long revision() { return revision; }

    boolean canPresent() {
        return presentable;
    }

    /**
     * True while redirected HUD draws should be routed into the private overlay target.
     * Allows a bounded grace window after startup/invalidation AND verifies that the swap hook
     * is actually presenting completed frames, failing open if compositing stalls.
     */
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

    /** True while the target still shows a frame worth compositing. */
    boolean holdsContent() {
        return hasContent;
    }

    void invalidate() {
        invalidated = true;
        updateRequested = true;
        cleared = false;
        presentable = false;
        // The replacement frame must start from a cleared target after a context/size change.
        hasContent = false;
        emptySince = -1;
        unpresentableSince = -1;
        swapStalledSince = -1;
        lastRenderNanos = Long.MIN_VALUE;
    }
}
