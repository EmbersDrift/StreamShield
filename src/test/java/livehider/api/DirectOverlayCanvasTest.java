package livehider.api;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

class DirectOverlayCanvasTest {
    @Test void premultipliesArgbWithoutDivision() {
        assertEquals(0, DirectOverlayCanvas.premultiplyArgb(0x00abcdef));
        assertEquals(0xff123456, DirectOverlayCanvas.premultiplyArgb(0xff123456));
        int half = DirectOverlayCanvas.premultiplyArgb(0x80ff8040);
        assertEquals(0x80, (half >>> 24) & 0xff);
        assertEquals(0x80, (half >>> 16) & 0xff);
        assertEquals(0x40, (half >>> 8) & 0xff);
        assertEquals(0x20, half & 0xff);
    }

    @Test void drawsLinesRectsAndTracksTightDirtyBoundsInBottomUpDib() {
        int w = 16, h = 12;
        ByteBuffer dib = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.LITTLE_ENDIAN);
        var canvas = new DirectOverlayCanvas();
        canvas.bind(MemoryUtil.memAddress(dib), w, h);

        canvas.fillRect(2, 1, 6, 4, 0xff112233);
        canvas.drawLine(10, 8, 12, 10, 0xffff0000);
        assertTrue(canvas.isDirty());
        assertEquals(2, canvas.dirtyLeft());
        assertEquals(1, canvas.dirtyTop());
        assertEquals(13, canvas.dirtyRight());
        assertEquals(11, canvas.dirtyBottom());

        // Top-down (2, 1) -> bottom-up row h - 1 - 1 = 10.
        assertEquals(0xff112233, dib.getInt((10 * w + 2) * 4));
        // Top-down (10, 8) -> bottom-up row h - 1 - 8 = 3.
        assertEquals(0xffff0000, dib.getInt((3 * w + 10) * 4));

        // Clear only the dirty area and confirm full zeroing.
        canvas.clearRect(canvas.dirtyLeft(), canvas.dirtyTop(), canvas.dirtyRight(), canvas.dirtyBottom());
        for (int i = 0; i < w * h; i++) {
            assertEquals(0, dib.getInt(i * 4));
        }
    }
}
