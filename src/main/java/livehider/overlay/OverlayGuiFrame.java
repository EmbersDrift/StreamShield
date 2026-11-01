package livehider.overlay;

/**
 * Separates a new GUI snapshot from display frames that reuse a host client's cached HUD.
 * A completed target remains presentable until a real update replaces it or its context changes.
 */
final class OverlayGuiFrame {
    private boolean invalidated = true;
    private boolean updateRequested;
    private boolean cleared;
    private boolean presentable;
    private long revision;
    private boolean hadContent;
    private boolean refreshRequested;
    private long emptySince = -1;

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

    /** A panel toggle requests a replacement without blanking a completed display frame. */
    void requestUpdate() {
        refreshRequested = true;
        updateRequested = true;
        emptySince = -1;
    }

    /** Returns true only for the first pass that needs to clear this frame's target. */
    boolean beginDraw() {
        updateRequested = true;
        presentable = false;
        boolean clear = !cleared;
        cleared = true;
        return clear;
    }

    void endDraw() {
        presentable = true;
        invalidated = false;
        refreshRequested = false;
        revision++;
    }

    long revision() { return revision; }

    boolean canPresent() {
        return presentable;
    }

    void invalidate() {
        invalidated = true;
        updateRequested = true;
        cleared = false;
        presentable = false;
        emptySince = -1;
    }
}
