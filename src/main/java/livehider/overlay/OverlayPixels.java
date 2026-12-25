package livehider.overlay;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** GPU readback and a positive-height Win32 DIB both store the bottom row first. */
public final class OverlayPixels {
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
        int size = byteSize(width, height);
        if (source.remaining() < size || destination.remaining() < size) {
            throw new IllegalArgumentException("Incomplete overlay pixels");
        }
        // Explicit byte order also supports mapped native buffers and unaligned slices.
        var input = source.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        var output = destination.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        int src = source.position(), dst = destination.position();
        boolean changed = false;
        for (int i = 0; i < size; i += 4) {
            int pixel = input.getInt(src + i);
            int alpha = pixel >>> 24;
            int bgra;
            if (alpha == 0) bgra = 0;
            else if (alpha == 255) {
                bgra = (pixel & 0xff00ff00) | ((pixel & 255) << 16) | ((pixel >>> 16) & 255);
            } else {
                bgra = (alpha << 24) | (Math.min(pixel & 255, alpha) << 16)
                    | (Math.min((pixel >>> 8) & 255, alpha) << 8) | Math.min((pixel >>> 16) & 255, alpha);
            }
            if (output.getInt(dst + i) != bgra) {
                output.putInt(dst + i, bgra);
                changed = true;
            }
        }
        return changed;
    }
}
