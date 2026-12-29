package livehider.overlay;

import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** GPU readback and a positive-height Win32 DIB both store the bottom row first. */
public final class OverlayPixels {
    private static final long ALPHA_MASK_2 = 0xff000000_ff000000L;
    private static final long AG_MASK_2    = 0xff00ff00_ff00ff00L;
    private static final long R_MASK_2     = 0x000000ff_000000ffL;

    private OverlayPixels() {}

    public static int byteSize(int width, int height) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("Invalid overlay dimensions");
        long pixels = (long) width * height;
        if (pixels > 32L * 1024 * 1024) throw new IllegalArgumentException("Overlay exceeds readback limit");
        return (int) (pixels * 4);
    }

    /** Input is premultiplied RGBA8; preserve alpha and row order, exchanging red and blue only. */
    public static void rgbaToBgra(ByteBuffer source, ByteBuffer destination, int width, int height) {
        rgbaToBgraIfChanged(source, destination, width, height);
    }

    /** Converts pixels and reports whether the existing DIB needs a compositor upload. */
    public static boolean rgbaToBgraIfChanged(ByteBuffer source, ByteBuffer destination, int width, int height) {
        return rgbaToBgraDirtyRect(source, destination, width, height, null);
    }

    /**
     * Converts premultiplied RGBA8 pixels to Win32 BGRA8 in-place into {@code destination},
     * skipping unchanged pixels and optionally writing the tight top-down Win32 dirty rectangle
     * {@code [left, top, right, bottom]} into {@code dirtyOut} (length >= 4).
     */
    public static boolean rgbaToBgraDirtyRect(ByteBuffer source, ByteBuffer destination,
                                              int width, int height, int[] dirtyOut) {
        int size = byteSize(width, height);
        if (source.remaining() < size || destination.remaining() < size) {
            throw new IllegalArgumentException("Incomplete overlay pixels");
        }
        if (source.isDirect() && destination.isDirect()) {
            long srcAddr = MemoryUtil.memAddress(source);
            long dstAddr = MemoryUtil.memAddress(destination);
            return convertDirect(srcAddr, dstAddr, width, height, dirtyOut);
        }
        return convertHeap(source, destination, width, height, dirtyOut);
    }

    /**
     * Converts a tightly-packed {@code subWidth x subHeight} bottom-up RGBA8 slice starting at
     * {@code srcOffsetBytes} into a larger bottom-up Win32 BGRA8 DIB ({@code dstWidth x dstHeight})
     * at top-down local offset {@code (subX, subY)}. Accumulates any changed pixels into
     * {@code dirtyAccum} ({@code [minX, minY, maxX, maxY]}, initialized to {@code [dstWidth, dstHeight, 0, 0]}).
     */
    public static boolean rgbaToBgraSubRect(ByteBuffer source, int srcOffsetBytes,
                                            ByteBuffer destination, int dstWidth, int dstHeight,
                                            int subX, int subY, int subWidth, int subHeight,
                                            int[] dirtyAccum) {
        int subSize = byteSize(subWidth, subHeight);
        int dstSize = byteSize(dstWidth, dstHeight);
        if (subX < 0 || subY < 0 || subX + subWidth > dstWidth || subY + subHeight > dstHeight) {
            throw new IllegalArgumentException("Sub-rect out of destination bounds");
        }
        if (srcOffsetBytes < 0 || source.remaining() < srcOffsetBytes + subSize || destination.remaining() < dstSize) {
            throw new IllegalArgumentException("Incomplete sub-rect overlay pixels");
        }
        int dstBottomRow = dstHeight - subY - subHeight;
        if (source.isDirect() && destination.isDirect()) {
            long srcBase = MemoryUtil.memAddress(source) + srcOffsetBytes;
            long dstBase = MemoryUtil.memAddress(destination);
            return convertSubRectDirect(srcBase, dstBase, dstWidth, dstHeight,
                subX, dstBottomRow, subWidth, subHeight, dirtyAccum);
        }
        var input = source.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        var output = destination.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        int srcPos = source.position() + srcOffsetBytes;
        int dstPos = destination.position();
        boolean changed = false;
        for (int row = 0; row < subHeight; row++) {
            int sRowOff = srcPos + row * subWidth * 4;
            int dRow = dstBottomRow + row;
            int dRowOff = dstPos + (dRow * dstWidth + subX) * 4;
            int topY = dstHeight - 1 - dRow;
            for (int x = 0; x < subWidth; x++) {
                int bgra = convertPixel(input.getInt(sRowOff + (x << 2)));
                int dIdx = dRowOff + (x << 2);
                if (output.getInt(dIdx) != bgra) {
                    output.putInt(dIdx, bgra);
                    changed = true;
                    if (dirtyAccum != null) {
                        int gx = subX + x;
                        if (gx < dirtyAccum[0]) dirtyAccum[0] = gx;
                        if (topY < dirtyAccum[1]) dirtyAccum[1] = topY;
                        if (gx + 1 > dirtyAccum[2]) dirtyAccum[2] = gx + 1;
                        if (topY + 1 > dirtyAccum[3]) dirtyAccum[3] = topY + 1;
                    }
                }
            }
        }
        return changed;
    }

    /** Zeroes only the specified top-down rectangle inside a bottom-up Win32 BGRA8 DIB. */
    public static void clearSubRect(ByteBuffer destination, int dstWidth, int dstHeight,
                                    int subX, int subY, int subWidth, int subHeight) {
        if (subWidth <= 0 || subHeight <= 0 || dstWidth <= 0 || dstHeight <= 0) return;
        int cx0 = Math.max(0, subX);
        int cy0 = Math.max(0, subY);
        int cx1 = Math.min(dstWidth, subX + subWidth);
        int cy1 = Math.min(dstHeight, subY + subHeight);
        if (cx0 >= cx1 || cy0 >= cy1) return;
        int spanBytes = (cx1 - cx0) << 2;
        if (destination.isDirect()) {
            long dstBase = MemoryUtil.memAddress(destination);
            long rowBytes = (long) dstWidth << 2;
            long xByteOff = (long) cx0 << 2;
            for (int y = cy0; y < cy1; y++) {
                int dibRow = dstHeight - 1 - y;
                MemoryUtil.memSet(dstBase + (long) dibRow * rowBytes + xByteOff, 0, spanBytes);
            }
            return;
        }
        int base = destination.position();
        for (int y = cy0; y < cy1; y++) {
            int dibRow = dstHeight - 1 - y;
            int off = base + ((dibRow * dstWidth + cx0) << 2);
            for (int b = 0; b < spanBytes; b++) destination.put(off + b, (byte) 0);
        }
    }

    private static boolean convertSubRectDirect(long srcBase, long dstBase, int dstWidth, int dstHeight,
                                                int subX, int dstBottomRow, int subWidth, int subHeight,
                                                int[] dirtyAccum) {
        boolean trackDirty = dirtyAccum != null;
        boolean changed = false;
        long srcRowBytes = (long) subWidth << 2;
        long dstRowBytes = (long) dstWidth << 2;
        long dstXOff = (long) subX << 2;
        int pairsEnd = subWidth & ~1;
        int minX = dstWidth, maxX = -1, minRow = dstHeight, maxRow = -1;

        for (int row = 0; row < subHeight; row++) {
            long sRow = srcBase + (long) row * srcRowBytes;
            int dRowIdx = dstBottomRow + row;
            long dRow = dstBase + (long) dRowIdx * dstRowBytes + dstXOff;
            boolean rowChanged = false;
            int rowMinX = subWidth, rowMaxX = -1;

            for (int x = 0; x < pairsEnd; x += 2) {
                long off = (long) x << 2;
                long s = MemoryUtil.memGetLong(sRow + off);
                if (s == 0L) {
                    if (MemoryUtil.memGetLong(dRow + off) != 0L) {
                        MemoryUtil.memPutLong(dRow + off, 0L);
                        rowChanged = true;
                        if (trackDirty) {
                            if (x < rowMinX) rowMinX = x;
                            rowMaxX = x + 1;
                        }
                    }
                    continue;
                }
                long bgra2;
                if ((s & ALPHA_MASK_2) == ALPHA_MASK_2) {
                    bgra2 = (s & AG_MASK_2) | ((s & R_MASK_2) << 16) | ((s >>> 16) & R_MASK_2);
                } else {
                    int p0 = convertPixel((int) s);
                    int p1 = convertPixel((int) (s >>> 32));
                    bgra2 = (p0 & 0xffffffffL) | (((long) p1) << 32);
                }
                if (MemoryUtil.memGetLong(dRow + off) != bgra2) {
                    MemoryUtil.memPutLong(dRow + off, bgra2);
                    rowChanged = true;
                    if (trackDirty) {
                        if (x < rowMinX) rowMinX = x;
                        rowMaxX = x + 1;
                    }
                }
            }

            if (pairsEnd < subWidth) {
                long off = (long) pairsEnd << 2;
                int bgra = convertPixel(MemoryUtil.memGetInt(sRow + off));
                if (MemoryUtil.memGetInt(dRow + off) != bgra) {
                    MemoryUtil.memPutInt(dRow + off, bgra);
                    rowChanged = true;
                    if (trackDirty) {
                        if (pairsEnd < rowMinX) rowMinX = pairsEnd;
                        rowMaxX = pairsEnd;
                    }
                }
            }

            if (rowChanged) {
                changed = true;
                if (trackDirty) {
                    if (dRowIdx < minRow) minRow = dRowIdx;
                    if (dRowIdx > maxRow) maxRow = dRowIdx;
                    int gx0 = subX + rowMinX;
                    int gx1 = subX + rowMaxX;
                    if (gx0 < minX) minX = gx0;
                    if (gx1 > maxX) maxX = gx1;
                }
            }
        }

        if (changed && trackDirty) {
            int top = dstHeight - 1 - maxRow;
            int bottom = dstHeight - minRow;
            if (minX < dirtyAccum[0]) dirtyAccum[0] = minX;
            if (top < dirtyAccum[1]) dirtyAccum[1] = top;
            if (maxX + 1 > dirtyAccum[2]) dirtyAccum[2] = maxX + 1;
            if (bottom > dirtyAccum[3]) dirtyAccum[3] = bottom;
        }
        return changed;
    }

    private static boolean convertDirect(long srcBase, long dstBase, int width, int height, int[] dirtyOut) {
        boolean trackDirty = dirtyOut != null;
        int minX = width, maxX = -1, minRow = height, maxRow = -1;
        boolean changed = false;
        int rowBytes = width << 2;
        int pairsEnd = width & ~1;

        for (int row = 0; row < height; row++) {
            long rowOff = (long) row * rowBytes;
            long sRow = srcBase + rowOff;
            long dRow = dstBase + rowOff;
            boolean rowChanged = false;
            int rowMinX = width, rowMaxX = -1;

            for (int x = 0; x < pairsEnd; x += 2) {
                long off = (long) x << 2;
                long s = MemoryUtil.memGetLong(sRow + off);
                if (s == 0L) {
                    if (MemoryUtil.memGetLong(dRow + off) != 0L) {
                        MemoryUtil.memPutLong(dRow + off, 0L);
                        rowChanged = true;
                        if (trackDirty) {
                            if (x < rowMinX) rowMinX = x;
                            rowMaxX = x + 1;
                        }
                    }
                    continue;
                }
                long bgra2;
                if ((s & ALPHA_MASK_2) == ALPHA_MASK_2) {
                    bgra2 = (s & AG_MASK_2) | ((s & R_MASK_2) << 16) | ((s >>> 16) & R_MASK_2);
                } else {
                    int p0 = convertPixel((int) s);
                    int p1 = convertPixel((int) (s >>> 32));
                    bgra2 = (p0 & 0xffffffffL) | (((long) p1) << 32);
                }
                if (MemoryUtil.memGetLong(dRow + off) != bgra2) {
                    MemoryUtil.memPutLong(dRow + off, bgra2);
                    rowChanged = true;
                    if (trackDirty) {
                        if (x < rowMinX) rowMinX = x;
                        rowMaxX = x + 1;
                    }
                }
            }

            if (pairsEnd < width) {
                long off = (long) pairsEnd << 2;
                int bgra = convertPixel(MemoryUtil.memGetInt(sRow + off));
                if (MemoryUtil.memGetInt(dRow + off) != bgra) {
                    MemoryUtil.memPutInt(dRow + off, bgra);
                    rowChanged = true;
                    if (trackDirty) {
                        if (pairsEnd < rowMinX) rowMinX = pairsEnd;
                        rowMaxX = pairsEnd;
                    }
                }
            }

            if (rowChanged) {
                changed = true;
                if (trackDirty) {
                    if (row < minRow) minRow = row;
                    maxRow = row;
                    if (rowMinX < minX) minX = rowMinX;
                    if (rowMaxX > maxX) maxX = rowMaxX;
                }
            }
        }

        if (changed && trackDirty) {
            dirtyOut[0] = minX;
            dirtyOut[1] = height - 1 - maxRow;
            dirtyOut[2] = maxX + 1;
            dirtyOut[3] = height - minRow;
        }
        return changed;
    }

    private static boolean convertHeap(ByteBuffer source, ByteBuffer destination, int width, int height, int[] dirtyOut) {
        var input = source.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        var output = destination.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        int src = source.position(), dst = destination.position();
        boolean trackDirty = dirtyOut != null;
        int minX = width, maxX = -1, minRow = height, maxRow = -1;
        boolean changed = false;
        int idx = 0;
        for (int row = 0; row < height; row++) {
            for (int x = 0; x < width; x++) {
                int bgra = convertPixel(input.getInt(src + idx));
                if (output.getInt(dst + idx) != bgra) {
                    output.putInt(dst + idx, bgra);
                    changed = true;
                    if (trackDirty) {
                        if (row < minRow) minRow = row;
                        maxRow = row;
                        if (x < minX) minX = x;
                        if (x > maxX) maxX = x;
                    }
                }
                idx += 4;
            }
        }
        if (changed && trackDirty) {
            dirtyOut[0] = minX;
            dirtyOut[1] = height - 1 - maxRow;
            dirtyOut[2] = maxX + 1;
            dirtyOut[3] = height - minRow;
        }
        return changed;
    }

    private static int convertPixel(int pixel) {
        int alpha = pixel >>> 24;
        if (alpha == 0) return 0;
        if (alpha == 255) {
            return (pixel & 0xff00ff00) | ((pixel & 255) << 16) | ((pixel >>> 16) & 255);
        }
        return (alpha << 24)
            | (Math.min(pixel & 255, alpha) << 16)
            | (Math.min((pixel >>> 8) & 255, alpha) << 8)
            | Math.min((pixel >>> 16) & 255, alpha);
    }
}
