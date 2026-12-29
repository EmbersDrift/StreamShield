package livehider.api;

import org.lwjgl.system.MemoryUtil;

/**
 * Lightweight, zero-allocation CPU/vector drawing surface writing directly into a
 * {@code WDA_EXCLUDEFROMCAPTURE} Win32 DIB (bottom-up premultiplied BGRA8) with dirty-rect tracking.
 *
 * <p>Intended for high-frequency, low-coverage elements (e.g. vector guides or custom markers) that need
 * sub-frame latency without Vulkan GPU readback overhead.
 */
public final class DirectOverlayCanvas {
    private long dibAddr;
    private int width;
    private int height;
    private int minX, minY, maxX, maxY;
    private boolean dirty;

    public void bind(long dibAddress, int width, int height) {
        this.dibAddr = dibAddress;
        this.width = width;
        this.height = height;
        resetDirty();
    }

    public void resetDirty() {
        this.minX = width;
        this.minY = height;
        this.maxX = -1;
        this.maxY = -1;
        this.dirty = false;
    }

    public int width() { return width; }
    public int height() { return height; }
    public boolean isDirty() { return dirty; }
    public int dirtyLeft() { return minX; }
    public int dirtyTop() { return minY; }
    public int dirtyRight() { return maxX + 1; }
    public int dirtyBottom() { return maxY + 1; }

    /** Premultiplies ARGB8888 to Win32 little-endian BGRA8 without integer division. */
    public static int premultiplyArgb(int argb) {
        int a = argb >>> 24;
        if (a == 0) return 0;
        if (a == 255) return argb;
        // Exact round(c * a / 255) using 16-bit fixed-point reciprocal (* 257 >>> 16).
        int r = ((((argb >>> 16) & 0xFF) * a + 128) * 257) >>> 16;
        int g = ((((argb >>> 8) & 0xFF) * a + 128) * 257) >>> 16;
        int b = (((argb & 0xFF) * a + 128) * 257) >>> 16;
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** Clears only the given top-down inclusive-exclusive rectangle in the bound DIB. */
    public void clearRect(int x0, int y0, int x1, int y1) {
        if (dibAddr == 0L || width <= 0 || height <= 0) return;
        int cx0 = Math.max(0, x0);
        int cy0 = Math.max(0, y0);
        int cx1 = Math.min(width, x1);
        int cy1 = Math.min(height, y1);
        if (cx0 >= cx1 || cy0 >= cy1) return;
        long rowBytes = (long) width << 2;
        long spanBytes = (long) (cx1 - cx0) << 2;
        long xByteOff = (long) cx0 << 2;
        for (int y = cy0; y < cy1; y++) {
            int dibRow = height - 1 - y;
            MemoryUtil.memSet(dibAddr + (long) dibRow * rowBytes + xByteOff, 0, spanBytes);
        }
    }

    public void putPixel(int x, int y, int argb) {
        if (dibAddr == 0L || x < 0 || y < 0 || x >= width || y >= height) return;
        int pm = premultiplyArgb(argb);
        if (pm == 0) return;
        int dibRow = height - 1 - y;
        long off = ((long) dibRow * width + x) << 2;
        MemoryUtil.memPutInt(dibAddr + off, pm);
        markDirty(x, y, x, y);
    }

    public void fillRect(int x0, int y0, int x1, int y1, int argb) {
        if (dibAddr == 0L) return;
        int pm = premultiplyArgb(argb);
        if (pm == 0) return;
        int cx0 = Math.max(0, x0);
        int cy0 = Math.max(0, y0);
        int cx1 = Math.min(width, x1);
        int cy1 = Math.min(height, y1);
        if (cx0 >= cx1 || cy0 >= cy1) return;
        long pair = (pm & 0xFFFFFFFFL) | (((long) pm) << 32);
        long rowBytes = (long) width << 2;
        int span = cx1 - cx0;
        int pairsEnd = cx0 + (span & ~1);
        for (int y = cy0; y < cy1; y++) {
            long rowBase = dibAddr + (long) (height - 1 - y) * rowBytes;
            for (int x = cx0; x < pairsEnd; x += 2) {
                MemoryUtil.memPutLong(rowBase + ((long) x << 2), pair);
            }
            if (pairsEnd < cx1) {
                MemoryUtil.memPutInt(rowBase + ((long) pairsEnd << 2), pm);
            }
        }
        markDirty(cx0, cy0, cx1 - 1, cy1 - 1);
    }

    public void drawRectOutline(int x0, int y0, int x1, int y1, int argb) {
        if (x1 <= x0 || y1 <= y0) return;
        fillRect(x0, y0, x1, y0 + 1, argb);
        fillRect(x0, y1 - 1, x1, y1, argb);
        fillRect(x0, y0, x0 + 1, y1, argb);
        fillRect(x1 - 1, y0, x1, y1, argb);
    }

    /** Integer Bresenham line rasterizer with zero allocations and zero division. */
    public void drawLine(int x0, int y0, int x1, int y1, int argb) {
        if (dibAddr == 0L || width <= 0 || height <= 0) return;
        int pm = premultiplyArgb(argb);
        if (pm == 0) return;
        int dx = Math.abs(x1 - x0);
        int dy = -Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1;
        int sy = y0 < y1 ? 1 : -1;
        int err = dx + dy;
        int x = x0, y = y0;
        int bMinX = width, bMinY = height, bMaxX = -1, bMaxY = -1;
        boolean drew = false;
        long rowBytes = (long) width << 2;
        while (true) {
            if (x >= 0 && y >= 0 && x < width && y < height) {
                MemoryUtil.memPutInt(dibAddr + (long) (height - 1 - y) * rowBytes + ((long) x << 2), pm);
                if (x < bMinX) bMinX = x;
                if (x > bMaxX) bMaxX = x;
                if (y < bMinY) bMinY = y;
                if (y > bMaxY) bMaxY = y;
                drew = true;
            }
            if (x == x1 && y == y1) break;
            int e2 = err << 1;
            if (e2 >= dy) {
                err += dy;
                x += sx;
            }
            if (e2 <= dx) {
                err += dx;
                y += sy;
            }
        }
        if (drew) {
            markDirty(bMinX, bMinY, bMaxX, bMaxY);
        }
    }

    private void markDirty(int x0, int y0, int x1, int y1) {
        if (x0 < minX) minX = x0;
        if (y0 < minY) minY = y0;
        if (x1 > maxX) maxX = x1;
        if (y1 > maxY) maxY = y1;
        dirty = true;
    }
}
