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
}
