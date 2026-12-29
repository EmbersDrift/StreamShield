package livehider.api;

/**
 * Callback registered with {@link IOverlayAPI#registerDirectOverlay(String, DirectOverlayPainter)}
 * to paint high-frequency vector primitives directly onto the capture-excluded Windows overlay DIB.
 */
@FunctionalInterface
public interface DirectOverlayPainter {
    void paint(DirectOverlayCanvas canvas, int width, int height);
}
