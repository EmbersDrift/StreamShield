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
     *
     * <p>For direct buffers (all live Vulkan readbacks and Win32 DIB sections), uses 64-bit SWAR
     * over raw memory addresses via {@link MemoryUtil} to skip transparent pairs in 2 instructions
     * and swap opaque R/B pairs branchlessly without bounds checks or buffer wrapper allocations.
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

            // Process 2 pixels (8 bytes) per iteration using 64-bit SWAR.
            for (int x = 0; x < pairsEnd; x += 2) {
                long off = (long) x << 2;
                long s = MemoryUtil.memGetLong(sRow + off);
                if (s == 0L) {
                    // 90%+ of an overlay bounding box is transparent black: skip 2 pixels at once.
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
                    // Both pixels are fully opaque: swap R <-> B in both lanes branchlessly.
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

            // Tail pixel for odd widths.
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
            // Positive-height Win32 DIBs store bottom row first (row 0 = window bottom y = height - 1).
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
