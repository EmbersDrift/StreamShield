package livehider.overlay;

import java.nio.ByteBuffer;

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
        int size = byteSize(width, height);
        if (source.remaining() < size || destination.remaining() < size) {
            throw new IllegalArgumentException("Incomplete overlay pixels");
        }
        int src = source.position(), dst = destination.position();
        for (int i = 0; i < size; i += 4) {
            int alpha = source.get(src + i + 3) & 255;
            // Fully transparent pixels must not carry stale RGB into the Windows compositor.
            destination.put(dst + i, (byte) Math.min(source.get(src + i + 2) & 255, alpha));
            destination.put(dst + i + 1, (byte) Math.min(source.get(src + i + 1) & 255, alpha));
            destination.put(dst + i + 2, (byte) Math.min(source.get(src + i) & 255, alpha));
            destination.put(dst + i + 3, (byte) alpha);
        }
    }
}
