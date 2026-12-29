package livehider.overlay;

import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OverlayPixelsTest {
    @Test void detectsDuplicateDibImagesRegardlessOfBufferByteOrder() {
        var source = ByteBuffer.allocateDirect(16).order(java.nio.ByteOrder.BIG_ENDIAN);
        source.put(new byte[] {1, 2, 3, -1, 50, 100, -1, 60, 99, 98, 97, 0, 7, 8, 9, -1}).flip();
        var destination = ByteBuffer.allocateDirect(16).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        assertTrue(OverlayPixels.rgbaToBgraIfChanged(source, destination, 2, 2));
        assertEquals(0xff010203, destination.getInt(0));
        assertEquals(0x3c323c3c, destination.getInt(4));
        assertEquals(0, destination.getInt(8));
        assertFalse(OverlayPixels.rgbaToBgraIfChanged(source, destination, 2, 2));
        source.put(0, (byte) 10);
        assertTrue(OverlayPixels.rgbaToBgraIfChanged(source, destination, 2, 2));
        assertEquals(0, source.position());
        assertEquals(0, destination.position());
    }
    @Test void preservesRowOrderAndPremultipliedTransparency() {
        var src = ByteBuffer.wrap(new byte[] {100, 50, 10, (byte) 128, 1, 2, 3, (byte) 255});
        var dst = ByteBuffer.allocate(8);
        OverlayPixels.rgbaToBgra(src, dst, 1, 2);
        assertArrayEquals(new byte[] {10, 50, 100, (byte) 128, 3, 2, 1, (byte) 255}, dst.array());
        assertEquals(0, src.position());
        assertEquals(0, dst.position());
    }

    @Test void clearsHiddenRgbAndHonorsBufferSlices() {
        var src = ByteBuffer.wrap(new byte[] {99, 25, 50, 75, 0});
        var dst = ByteBuffer.allocate(5);
        src.position(1); dst.position(1);
        OverlayPixels.rgbaToBgra(src, dst, 1, 1);
        assertArrayEquals(new byte[5], dst.array());
    }

    @Test void boundsReadbackMemoryAndRejectsTruncatedFrames() {
        assertThrows(IllegalArgumentException.class, () -> OverlayPixels.byteSize(0, 1));
        assertThrows(IllegalArgumentException.class, () -> OverlayPixels.byteSize(Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> OverlayPixels.rgbaToBgra(ByteBuffer.allocate(3), ByteBuffer.allocate(4), 1, 1));
        assertEquals(1920 * 1080 * 4, OverlayPixels.byteSize(1920, 1080));
    }

    @Test void computesTightTopDownDirtyRectForDirectAndOddWidthBuffers() {
        // 5x4 image (odd width tests both 64-bit SWAR pairs and scalar tail pixel).
        int w = 5, h = 4;
        var src = ByteBuffer.allocateDirect(w * h * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        var dst = ByteBuffer.allocateDirect(w * h * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int[] dirty = new int[4];
        // All-transparent initial frame -> nothing changed.
        assertFalse(OverlayPixels.rgbaToBgraDirtyRect(src, dst, w, h, dirty));

        // Write one pixel at bottom-up row=3 (top of window, winY=0), x=4 (odd tail pixel).
        int idxTopRight = (3 * w + 4) * 4;
        src.putInt(idxTopRight, 0xff112233);
        assertTrue(OverlayPixels.rgbaToBgraDirtyRect(src, dst, w, h, dirty));
        assertEquals(0xff332211, dst.getInt(idxTopRight));
        assertArrayEquals(new int[] {4, 0, 5, 1}, dirty);

        // Unchanged second pass returns false.
        assertFalse(OverlayPixels.rgbaToBgraDirtyRect(src, dst, w, h, dirty));

        // Modify a pixel in bottom-up row=1 (winY=2), x=1: RGBA (R=0x20, G=0x40, B=0xff, A=0x80) -> BGRA (B=0x80, G=0x40, R=0x20, A=0x80).
        int idxMid = (1 * w + 1) * 4;
        src.putInt(idxMid, 0x80ff4020);
        assertTrue(OverlayPixels.rgbaToBgraDirtyRect(src, dst, w, h, dirty));
        assertEquals(0x80204080, dst.getInt(idxMid));
        assertTrue(dirty[0] <= 1 && dirty[2] >= 2 && dirty[1] == 2 && dirty[3] == 3);
    }

    @Test void convertsSubRectIntoLargerBottomUpDibAndClearsSubRectOnly() {
        int dstW = 8, dstH = 6;
        var dib = ByteBuffer.allocateDirect(dstW * dstH * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int subW = 3, subH = 2; // odd width tests SWAR + tail
        var sub = ByteBuffer.allocateDirect(subW * subH * 4 + 16).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int srcOffset = 16;
        // Fill sub-rect with opaque RGBA (R=0x11, G=0x22, B=0x33, A=0xff -> int 0xff332211)
        for (int i = 0; i < subW * subH; i++) {
            sub.putInt(srcOffset + i * 4, 0xff332211);
        }
        int[] dirty = new int[] { dstW, dstH, 0, 0 };
        // Place at top-down (subX=4, subY=1) inside 8x6 DIB.
        assertTrue(OverlayPixels.rgbaToBgraSubRect(sub, srcOffset, dib, dstW, dstH, 4, 1, subW, subH, dirty));
        assertArrayEquals(new int[] { 4, 1, 7, 3 }, dirty);
        // Bottom-up row for top-down y=1 is dstH - 1 - 1 = 4; BGRA int should be 0xff112233.
        assertEquals(0xff112233, dib.getInt((4 * dstW + 4) * 4));
        assertEquals(0xff112233, dib.getInt((3 * dstW + 6) * 4));
        assertEquals(0, dib.getInt((5 * dstW + 0) * 4)); // untouched corner

        // Second identical write reports unchanged.
        dirty = new int[] { dstW, dstH, 0, 0 };
        assertFalse(OverlayPixels.rgbaToBgraSubRect(sub, srcOffset, dib, dstW, dstH, 4, 1, subW, subH, dirty));

        // Clear only the sub-rect and verify pixels are zeroed.
        OverlayPixels.clearSubRect(dib, dstW, dstH, 4, 1, subW, subH);
        assertEquals(0, dib.getInt((4 * dstW + 4) * 4));
        assertEquals(0, dib.getInt((3 * dstW + 6) * 4));
    }
}
