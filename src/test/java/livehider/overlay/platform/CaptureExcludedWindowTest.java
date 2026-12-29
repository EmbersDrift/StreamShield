package livehider.overlay.platform;

import com.sun.jna.Native;
import com.sun.jna.WString;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.WINDOWS)
class CaptureExcludedWindowTest {
    @Test void nativeStructLayoutsMatchWin32Abi() {
        assertEquals(40, new CaptureExcludedWindow.BitmapHeader().size());
        assertEquals(4, new CaptureExcludedWindow.Blend().size());
        assertEquals(8, new CaptureExcludedWindow.Point().size());
        assertEquals(Native.POINTER_SIZE == 8 ? 80 : 48, new CaptureExcludedWindow.WndClass().size());
        assertEquals(Native.POINTER_SIZE == 8 ? 48 : 32, new CaptureExcludedWindow.Message().size());
    }

    @Test void createsExcludedWindowUploadsAndResizesWithoutShowingOrTakingFocus() {
        var user = CaptureExcludedWindow.User32.INSTANCE;
        var before = user.GetForegroundWindow();
        var owner = user.CreateWindowExW(0, new WString("STATIC"), new WString("StreamShield hidden test owner"),
            0x80000000, 0, 0, 64, 64, null, null, CaptureExcludedWindow.Kernel.INSTANCE.GetModuleHandleW(null), null);
        assertNotNull(owner);
        try (var window = new CaptureExcludedWindow(com.sun.jna.Pointer.nativeValue(owner))) {
            assertEquals(CaptureExcludedWindow.EXCLUDED_FROM_CAPTURE, window.captureAffinity());
            assertFalse(window.canDisplay());
            assertFalse(window.display(ByteBuffer.allocate(16), 2, 2, 0, 0),
                "An invisible owner must not acknowledge a frame that the presenter would stop retrying");
            window.upload(ByteBuffer.allocate(16), 2, 2);
            window.upload(ByteBuffer.allocate(32), 4, 2);
            window.hide();
            assertEquals(before, user.GetForegroundWindow());
        } finally {
            user.DestroyWindow(owner);
        }
    }

    @Test void hidesImmediatelyOnOwnerEnterSizeMoveAndClearsOnExitSizeMove() {
        var user = CaptureExcludedWindow.User32.INSTANCE;
        var owner = user.CreateWindowExW(0, new WString("STATIC"), new WString("StreamShield drag test owner"),
            0x80000000, 0, 0, 64, 64, null, null, CaptureExcludedWindow.Kernel.INSTANCE.GetModuleHandleW(null), null);
        assertNotNull(owner);
        try (var window = new CaptureExcludedWindow(com.sun.jna.Pointer.nativeValue(owner))) {
            assertFalse(window.isOwnerMovingOrSizing());
            MsgUser32.INSTANCE.SendMessageW(owner, 0x0231, null, null); // WM_ENTERSIZEMOVE
            assertTrue(window.isOwnerMovingOrSizing());
            assertFalse(window.canDisplay());
            MsgUser32.INSTANCE.SendMessageW(owner, 0x0232, null, null); // WM_EXITSIZEMOVE
            assertFalse(window.isOwnerMovingOrSizing());
            MsgUser32.INSTANCE.SendMessageW(owner, 0x0006, null, null); // WM_ACTIVATE (WA_INACTIVE)
            assertFalse(window.canDisplay());
        } finally {
            user.DestroyWindow(owner);
        }
    }

    interface MsgUser32 extends com.sun.jna.win32.StdCallLibrary {
        MsgUser32 INSTANCE = Native.load("user32", MsgUser32.class);
        com.sun.jna.Pointer SendMessageW(com.sun.jna.Pointer hwnd, int msg, com.sun.jna.Pointer wParam, com.sun.jna.Pointer lParam);
    }
}
