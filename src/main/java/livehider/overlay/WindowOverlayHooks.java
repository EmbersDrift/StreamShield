package livehider.overlay;

/** Internal hook implemented by {@code WindowMixin} to hot-reapply fullscreen mode without restart. */
public interface WindowOverlayHooks {
    boolean liveHider$isAnyFullscreen();
    boolean liveHider$isExclusiveFullscreen();
    void liveHider$reapplyFullscreenMode();
}
