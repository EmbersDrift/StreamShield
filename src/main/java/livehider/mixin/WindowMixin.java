package livehider.mixin;

import com.mojang.blaze3d.platform.Monitor;
import com.mojang.blaze3d.platform.MonitorManager;
import com.mojang.blaze3d.platform.VideoMode;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.platform.WindowEventHandler;
import livehider.LiveHider;
import livehider.overlay.WindowOverlayHooks;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;

/**
 * Prevents Windows GLFW Exclusive Fullscreen / DirectFlip from bypassing DWM composition and
 * covering StreamShield's {@code WDA_EXCLUDEFROMCAPTURE} layered window while any privacy overlay
 * is active, using a 1px-padded undecorated borderless fullscreen window instead.
 */
@Mixin(Window.class)
public abstract class WindowMixin implements WindowOverlayHooks {
    @Shadow @Final private WindowEventHandler eventHandler;
    @Shadow @Final private MonitorManager monitorManager;
    @Shadow @Final private long handle;
    @Shadow private int windowedX;
    @Shadow private int windowedY;
    @Shadow private int windowedWidth;
    @Shadow private int windowedHeight;
    @Shadow private Optional<VideoMode> preferredFullscreenVideoMode;
    @Shadow private boolean fullscreen;
    @Shadow private int x;
    @Shadow private int y;
    @Shadow private int width;
    @Shadow private int height;

    @Shadow protected abstract void setMode();
    @Shadow protected abstract void refreshFramebufferSize();

    @Unique private boolean liveHider$borderlessActive;

    @Inject(method = "setMode", at = @At("HEAD"), cancellable = true)
    private void liveHider$useBorderlessWhenOverlayActive(CallbackInfo ci) {
        if (Util.getPlatform() != Util.OS.WINDOWS) return;
        boolean wantBorderless = this.fullscreen && LiveHider.hasAnyActiveOverlay();
        if (wantBorderless) {
            Monitor monitor = this.monitorManager.findBestMonitor((Window) (Object) this);
            if (monitor == null) return;
            boolean currentlyExclusive = GLFW.glfwGetWindowMonitor(this.handle) != 0L;
            if (!currentlyExclusive && !this.liveHider$borderlessActive) {
                this.windowedX = this.x;
                this.windowedY = this.y;
                this.windowedWidth = Math.max(1, this.width);
                this.windowedHeight = Math.max(1, this.height);
            }
            VideoMode mode = monitor.getPreferredVidMode(this.preferredFullscreenVideoMode);
            this.x = monitor.x();
            this.y = monitor.y();
            // 1px width padding prevents Windows DWM / driver DirectFlip / FSO promotion over the overlay window.
            this.width = Math.max(1, mode.getWidth()) + 1;
            this.height = Math.max(1, mode.getHeight());
            GLFW.glfwSetWindowAttrib(this.handle, GLFW.GLFW_DECORATED, GLFW.GLFW_FALSE);
            GLFW.glfwSetWindowMonitor(this.handle, 0L, this.x, this.y, this.width, this.height, GLFW.GLFW_DONT_CARE);
            this.liveHider$borderlessActive = true;
            ci.cancel();
            return;
        }
        if (this.liveHider$borderlessActive) {
            this.liveHider$borderlessActive = false;
            GLFW.glfwSetWindowAttrib(this.handle, GLFW.GLFW_DECORATED, GLFW.GLFW_TRUE);
            if (this.fullscreen) {
                // Restore real windowed geometry before vanilla setMode() snapshots x/y/width/height.
                this.x = this.windowedX;
                this.y = this.windowedY;
                this.width = this.windowedWidth;
                this.height = this.windowedHeight;
            }
        }
    }

    @Override
    public boolean liveHider$isAnyFullscreen() {
        return this.fullscreen;
    }

    @Override
    public boolean liveHider$isExclusiveFullscreen() {
        return this.fullscreen && GLFW.glfwGetWindowMonitor(this.handle) != 0L;
    }

    @Override
    public void liveHider$reapplyFullscreenMode() {
        this.setMode();
        this.refreshFramebufferSize();
        if (this.eventHandler != null) {
            this.eventHandler.framebufferSizeChanged();
        }
    }
}
