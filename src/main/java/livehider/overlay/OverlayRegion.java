package livehider.overlay;

import java.util.Arrays;

/** A conservative pixel rectangle, with its origin at the top-left of the game client area. */
record OverlayRegion(int x, int y, int width, int height) {
    static final OverlayRegion[] EMPTY = new OverlayRegion[0];
    static final int MAX_RECTS = 8;
    private static final int MERGE_GAP_PX = 16;
    private static final long SMALL_WASTE_AREA_PX = 4096L;

    static OverlayRegion full(int width, int height) { return new OverlayRegion(0, 0, width, height); }

    int textureY(int targetHeight) { return targetHeight - y - height; }

    long area() { return (long) width * height; }

    static OverlayRegion boundingBox(OverlayRegion[] regions) {
        if (regions == null || regions.length == 0) return null;
        if (regions.length == 1) return regions[0];
        int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE;
        int x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE;
        for (OverlayRegion r : regions) {
            if (r.x < x0) x0 = r.x;
            if (r.y < y0) y0 = r.y;
            int rx1 = r.x + r.width, ry1 = r.y + r.height;
            if (rx1 > x1) x1 = rx1;
            if (ry1 > y1) y1 = ry1;
        }
        return x1 > x0 && y1 > y0 ? new OverlayRegion(x0, y0, x1 - x0, y1 - y0) : null;
    }

    static final class Bounds {
        private double left = Double.POSITIVE_INFINITY, top = Double.POSITIVE_INFINITY;
        private double right = Double.NEGATIVE_INFINITY, bottom = Double.NEGATIVE_INFINITY;
        private boolean unknown;

        // Reused flat buffer of raw GUI-space rectangles [x0, y0, x1, y1, ...] (zero per-frame alloc).
        private double[] rawCoords = new double[64 * 4];
        private int rawCount;

        // Reused working buffers for pixel-space multi-rect merging (capacity MAX_RECTS + 1).
        private final int[] rx0 = new int[MAX_RECTS + 1];
        private final int[] ry0 = new int[MAX_RECTS + 1];
        private final int[] rx1 = new int[MAX_RECTS + 1];
        private final int[] ry1 = new int[MAX_RECTS + 1];

        void reset() {
            left = Double.POSITIVE_INFINITY;
            top = Double.POSITIVE_INFINITY;
            right = Double.NEGATIVE_INFINITY;
            bottom = Double.NEGATIVE_INFINITY;
            unknown = false;
            rawCount = 0;
        }

        void include(double x0, double y0, double x1, double y1) {
            if (!Double.isFinite(x0 + y0 + x1 + y1)) { unknown = true; return; }
            if (x1 <= x0 || y1 <= y0) return;
            left = Math.min(left, x0); top = Math.min(top, y0);
            right = Math.max(right, x1); bottom = Math.max(bottom, y1);
            if (!unknown) {
                int base = rawCount << 2;
                if (base + 4 > rawCoords.length) {
                    rawCoords = Arrays.copyOf(rawCoords, rawCoords.length << 1);
                }
                rawCoords[base] = x0;
                rawCoords[base + 1] = y0;
                rawCoords[base + 2] = x1;
                rawCoords[base + 3] = y1;
                rawCount++;
            }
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

        /**
         * Decomposes collected GUI bounds into up to {@link #MAX_RECTS} pairwise-disjoint pixel
         * rectangles so opposite-corner HUD elements never inflate into a full-screen GPU readback.
         */
        OverlayRegion[] regions(int width, int height, double guiScale) {
            if (width <= 0 || height <= 0) return EMPTY;
            if (unknown) return new OverlayRegion[] { full(width, height) };
            if (rawCount == 0 || left == Double.POSITIVE_INFINITY) return EMPTY;

            int count = 0;
            for (int r = 0; r < rawCount; r++) {
                int base = r << 2;
                int x0 = (int) Math.clamp(Math.floor(rawCoords[base] * guiScale) - 2, 0, width);
                int y0 = (int) Math.clamp(Math.floor(rawCoords[base + 1] * guiScale) - 2, 0, height);
                int x1 = (int) Math.clamp(Math.ceil(rawCoords[base + 2] * guiScale) + 2, 0, width);
                int y1 = (int) Math.clamp(Math.ceil(rawCoords[base + 3] * guiScale) + 2, 0, height);
                if (x1 <= x0 || y1 <= y0) continue;

                // Merge with any existing rect that overlaps or is within MERGE_GAP_PX.
                int curX0 = x0, curY0 = y0, curX1 = x1, curY1 = y1;
                boolean mergedAny;
                do {
                    mergedAny = false;
                    for (int i = 0; i < count; i++) {
                        if (curX0 <= rx1[i] + MERGE_GAP_PX && curX1 + MERGE_GAP_PX >= rx0[i]
                                && curY0 <= ry1[i] + MERGE_GAP_PX && curY1 + MERGE_GAP_PX >= ry0[i]) {
                            curX0 = Math.min(curX0, rx0[i]);
                            curY0 = Math.min(curY0, ry0[i]);
                            curX1 = Math.max(curX1, rx1[i]);
                            curY1 = Math.max(curY1, ry1[i]);
                            // Remove i by swapping with tail.
                            count--;
                            rx0[i] = rx0[count]; ry0[i] = ry0[count];
                            rx1[i] = rx1[count]; ry1[i] = ry1[count];
                            mergedAny = true;
                            break;
                        }
                    }
                } while (mergedAny);

                rx0[count] = curX0; ry0[count] = curY0;
                rx1[count] = curX1; ry1[count] = curY1;
                count++;

                if (count > MAX_RECTS) {
                    count = mergeBestPair(count);
                }
            }

            if (count == 0) return EMPTY;

            // Coalesce pairs whose union wastes negligible area, keeping disjointness.
            boolean coalesced = true;
            while (coalesced && count > 1) {
                coalesced = false;
                for (int i = 0; i < count && !coalesced; i++) {
                    long areaI = (long) (rx1[i] - rx0[i]) * (ry1[i] - ry0[i]);
                    for (int j = i + 1; j < count; j++) {
                        long areaJ = (long) (rx1[j] - rx0[j]) * (ry1[j] - ry0[j]);
                        int ux0 = Math.min(rx0[i], rx0[j]), uy0 = Math.min(ry0[i], ry0[j]);
                        int ux1 = Math.max(rx1[i], rx1[j]), uy1 = Math.max(ry1[i], ry1[j]);
                        long unionArea = (long) (ux1 - ux0) * (uy1 - uy0);
                        long waste = unionArea - areaI - areaJ;
                        if (waste <= SMALL_WASTE_AREA_PX || waste * 4L <= (areaI + areaJ)) {
                            rx0[i] = ux0; ry0[i] = uy0; rx1[i] = ux1; ry1[i] = uy1;
                            count--;
                            rx0[j] = rx0[count]; ry0[j] = ry0[count];
                            rx1[j] = rx1[count]; ry1[j] = ry1[count];
                            count = mergeOverlapping(count);
                            coalesced = true;
                            break;
                        }
                    }
                }
            }

            // If multi-rects already cover >= 70% of their outer box, prefer a single readback copy.
            OverlayRegion outer = pixels(width, height, guiScale);
            if (outer == null) return EMPTY;
            if (count == 1) {
                return new OverlayRegion[] { new OverlayRegion(rx0[0], ry0[0], rx1[0] - rx0[0], ry1[0] - ry0[0]) };
            }
            long sumArea = 0;
            for (int i = 0; i < count; i++) {
                sumArea += (long) (rx1[i] - rx0[i]) * (ry1[i] - ry0[i]);
            }
            if (sumArea * 10L >= outer.area() * 7L) {
                return new OverlayRegion[] { outer };
            }

            OverlayRegion[] result = new OverlayRegion[count];
            for (int i = 0; i < count; i++) {
                result[i] = new OverlayRegion(rx0[i], ry0[i], rx1[i] - rx0[i], ry1[i] - ry0[i]);
            }
            return result;
        }

        private int mergeBestPair(int count) {
            int bestI = 0, bestJ = 1;
            long bestWaste = Long.MAX_VALUE;
            for (int i = 0; i < count; i++) {
                long areaI = (long) (rx1[i] - rx0[i]) * (ry1[i] - ry0[i]);
                for (int j = i + 1; j < count; j++) {
                    long areaJ = (long) (rx1[j] - rx0[j]) * (ry1[j] - ry0[j]);
                    long unionArea = (long) (Math.max(rx1[i], rx1[j]) - Math.min(rx0[i], rx0[j]))
                        * (Math.max(ry1[i], ry1[j]) - Math.min(ry0[i], ry0[j]));
                    long waste = unionArea - areaI - areaJ;
                    if (waste < bestWaste) {
                        bestWaste = waste;
                        bestI = i;
                        bestJ = j;
                    }
                }
            }
            rx0[bestI] = Math.min(rx0[bestI], rx0[bestJ]);
            ry0[bestI] = Math.min(ry0[bestI], ry0[bestJ]);
            rx1[bestI] = Math.max(rx1[bestI], rx1[bestJ]);
            ry1[bestI] = Math.max(ry1[bestI], ry1[bestJ]);
            count--;
            rx0[bestJ] = rx0[count]; ry0[bestJ] = ry0[count];
            rx1[bestJ] = rx1[count]; ry1[bestJ] = ry1[count];
            return mergeOverlapping(count);
        }

        private int mergeOverlapping(int count) {
            boolean merged = true;
            while (merged) {
                merged = false;
                for (int i = 0; i < count && !merged; i++) {
                    for (int j = i + 1; j < count; j++) {
                        if (rx0[i] < rx1[j] && rx1[i] > rx0[j] && ry0[i] < ry1[j] && ry1[i] > ry0[j]) {
                            rx0[i] = Math.min(rx0[i], rx0[j]);
                            ry0[i] = Math.min(ry0[i], ry0[j]);
                            rx1[i] = Math.max(rx1[i], rx1[j]);
                            ry1[i] = Math.max(ry1[i], ry1[j]);
                            count--;
                            rx0[j] = rx0[count]; ry0[j] = ry0[count];
                            rx1[j] = rx1[count]; ry1[j] = ry1[count];
                            merged = true;
                            break;
                        }
                    }
                }
            }
            return count;
        }
    }
}
