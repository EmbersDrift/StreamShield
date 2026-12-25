package livehider.overlay;

/** A conservative pixel rectangle, with its origin at the top-left of the game client area. */
record OverlayRegion(int x, int y, int width, int height) {
    static OverlayRegion full(int width, int height) { return new OverlayRegion(0, 0, width, height); }

    int textureY(int targetHeight) { return targetHeight - y - height; }

    static final class Bounds {
        private double left = Double.POSITIVE_INFINITY, top = Double.POSITIVE_INFINITY;
        private double right = Double.NEGATIVE_INFINITY, bottom = Double.NEGATIVE_INFINITY;
        private boolean unknown;

        void reset() {
            left = Double.POSITIVE_INFINITY;
            top = Double.POSITIVE_INFINITY;
            right = Double.NEGATIVE_INFINITY;
            bottom = Double.NEGATIVE_INFINITY;
            unknown = false;
        }

        void include(double x0, double y0, double x1, double y1) {
            if (!Double.isFinite(x0 + y0 + x1 + y1)) { unknown = true; return; }
            if (x1 <= x0 || y1 <= y0) return;
            left = Math.min(left, x0); top = Math.min(top, y0);
            right = Math.max(right, x1); bottom = Math.max(bottom, y1);
        }

        void unknown() { unknown = true; }

        OverlayRegion pixels(int width, int height, double guiScale) {
            if (unknown) return full(width, height);
            if (left == Double.POSITIVE_INFINITY) return null;
            // Round outwards and retain a small fringe for shadows/filtering at GUI edges.
            int x0 = (int) Math.clamp(Math.floor(left * guiScale) - 2, 0, width);
            int y0 = (int) Math.clamp(Math.floor(top * guiScale) - 2, 0, height);
            int x1 = (int) Math.clamp(Math.ceil(right * guiScale) + 2, 0, width);
            int y1 = (int) Math.clamp(Math.ceil(bottom * guiScale) + 2, 0, height);
            return x1 > x0 && y1 > y0 ? new OverlayRegion(x0, y0, x1 - x0, y1 - y0) : null;
        }
    }
}
