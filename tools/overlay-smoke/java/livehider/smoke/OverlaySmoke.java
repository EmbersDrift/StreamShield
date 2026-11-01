package livehider.smoke;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import livehider.LiveHider;
import livehider.LiveHiderConfig;
import livehider.ScoreboardRule;
import livehider.client.PrivacyShield;
import livehider.component.AllDefaultOverlayComponents;
import livehider.overlay.OverlayHook;
import livehider.text.NameAnonymizer;
import livehider.text.Redactor;
import livehider.text.SafeText;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.BufferUtils;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL33C;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** Synthetic-only runtime probe: real render targets, chat history and shield transitions. */
public final class OverlaySmoke implements ClientModInitializer {
    private final JsonObject result = new JsonObject();
    private final Path directory = FabricLoader.getInstance().getGameDir();
    private int phase, ticks;
    private boolean localGl, screenshotPending;
    private long started = System.nanoTime();
    private static int controlTick;

    @Override public void onInitializeClient() {
        if (!Boolean.getBoolean("streamshield.smoke")) return;
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            try { tick(mc); }
            catch (Throwable error) {
                result.addProperty("failure", error.toString());
                finish(mc);
            }
        });
    }

    private void tick(Minecraft mc) throws Exception {
        if (phase == 99) return;
        if (System.nanoTime() - started > 150_000_000_000L) throw new IllegalStateException("Smoke timeout");
        if (!LiveHider.getIsInitialized()) {
            if ("FAILED".equals(LiveHider.getOverlayStatus())) throw new IllegalStateException(LiveHider.getOverlayFailureCode());
            return;
        }
        if (phase == 0) {
            result.addProperty("backend", com.mojang.blaze3d.systems.RenderSystem.getDevice().getDeviceInfo().backendName());
            var config = LiveHiderConfig.get();
            require(!config.protectConfigUi, "configurationProtectionDefaultsOff");
            PrivacyShield.confirmResume();
            require(!PrivacyShield.active(), "inactiveResumeDoesNotArmShield");
            config.redactEnabled = false;
            config.anonymizeNames = false;
            config.anonymizeSelfName = false;
            mc.gui.hud.getChat().addClientSystemMessage(Component.literal("prefix_secret_suffix"));
            config.redactPatterns.clear(); config.redactPatterns.add("secret");
            config.redactReplacement = "MASK";
            config.redactPresetEnabled = false; config.autoGrabServer = false;
            config.redactEnabled = true;
            Redactor.setup();
            NameAnonymizer.refreshChatDisplay();
            var field = mc.gui.hud.getChat().getClass().getDeclaredField("trimmedMessages");
            field.setAccessible(true);
            StringBuilder history = new StringBuilder();
            for (Object line : (java.util.List<?>) field.get(mc.gui.hud.getChat())) {
                var text = (net.minecraft.util.FormattedCharSequence) line.getClass().getMethod("content").invoke(line);
                text.accept((index, style, codepoint) -> { history.appendCodePoint(codepoint); return true; });
            }
            require(history.toString().contains("prefix_MASK_suffix"), "existingChatRefreshesAfterEnablingRedaction");
            config.anonymizeNames = true;
            NameAnonymizer.resetSession();
            NameAnonymizer.register("Vlyen", UUID.fromString("00000000-0000-0000-0000-000000000001"));
            config.scoreboardEnabled = true;
            config.scoreboardRules.clear();
            var rule = new ScoreboardRule(); rule.key = "Vlyen"; rule.replacement = "RULE_SHOULD_NOT_WIN";
            config.scoreboardRules.add(rule);
            Redactor.setup();
            String sidebar = SafeText.rewriteScoreboard(Component.literal("Rank_Vlyen_secret")).getString();
            require(!sidebar.contains("Vlyen") && !sidebar.contains("RULE_SHOULD_NOT_WIN") && sidebar.contains("MASK"), "scoreboardNamesTakePriorityAndSubstringsMatch");
            AllDefaultOverlayComponents.chat.setOverlayEnabled(true);
            AllDefaultOverlayComponents.chat.setAutoHideEnabled(false);
            mc.gui.setScreen(new ProbeScreen());
            GLFW.glfwFocusWindow(mc.getWindow().handle());
            focusProbe(mc);
            if (result.get("backend").getAsString().equals("OpenGL")) OverlayHook.subscribe(this::readLocalGl);
            phase = 1; ticks = 0;
            return;
        }
        ticks++;
        controlTick++;
        if (phase == 1 && ticks == 30) {
            capture(mc, false, "hudMainTargetExcludesPrivateLayer");
            var framebuffer = (livehider.overlay.OverlayFramebuffer) field(LiveHider.getRenderer(), "overlayFramebuffer");
            captureRaw(framebuffer.object, "privateGuiRgba");
            Screenshot.takeScreenshot(framebuffer.object, image -> {
                try (image) {
                    int rgb = image.getPixel(image.getWidth() / 2, image.getHeight() / 2) & 0xffffff;
                    result.addProperty("privateGuiTargetRgb", Integer.toHexString(rgb));
                }
            });
            if (result.get("backend").getAsString().equals("Vulkan")) {
                var target = (com.mojang.blaze3d.pipeline.RenderTarget) field(field(LiveHider.getRenderer(), "windowPresenter"), "composed");
                if (target != null) captureRaw(target, "composedRgba");
                if (target != null) Screenshot.takeScreenshot(target, image -> {
                    try (image) { result.addProperty("composedRgb", Integer.toHexString(image.getPixel(image.getWidth() / 2, image.getHeight() / 2) & 0xffffff)); }
                });
            }
        }
        if (phase == 1 && ticks >= 45 && !screenshotPending) {
            if (Boolean.getBoolean("streamshield.smoke.hold") && !Files.exists(directory.resolve("continue"))) {
                write("ready.json");
                return;
            }
            if (result.get("backend").getAsString().equals("OpenGL")) require(localGl, "localGlFramebufferContainsPrivateLayer");
            else {
                Object presenter = field(LiveHider.getRenderer(), "windowPresenter");
                Object nativeWindow = field(presenter, "window");
                boolean focused = ((livehider.overlay.platform.CaptureExcludedWindow) nativeWindow).canDisplay();
                result.addProperty("vulkanFocusAtInspection", focused ? "foreground" : "background");
                if (!focused) require(!livehider.overlay.platform.CaptureExcludedWindow.User32.INSTANCE.IsWindowVisible(
                    (com.sun.jna.Pointer) field(nativeWindow, "window")), "vulkanOverlayHidesWhenUnfocused");
                var pixels = (com.sun.jna.Pointer) field(nativeWindow, "pixels");
                require(pixels != null, "vulkanReadbackReachesPrivateWindow");
                int w = (int) field(nativeWindow, "width"), h = (int) field(nativeWindow, "height");
                int color = pixels.getInt(((long) (h / 2) * w + w / 2) * 4) & 0xffffff;
                result.addProperty("vulkanPrivateCenterRgb", Integer.toHexString(color));
                require(color == 0xff00ff, "vulkanPrivateWindowContainsOverlayPixels");
                int translucent = pixels.getInt(((long) (h / 2) * w + w * 13 / 16) * 4);
                require(Math.abs((translucent >>> 24) - 128) <= 1
                    && Math.abs(((translucent >>> 16) & 255) - 128) <= 1
                    && (translucent & 0xff00) == 0 && Math.abs((translucent & 255) - 128) <= 1,
                    "vulkanPrivateWindowPreservesPremultipliedAlpha");
            }
            LiveHiderConfig.get().protectConfigUi = true;
            PrivacyShield.protectConfiguration();
            require(PrivacyShield.active(), "enablingProtectionArmsShield");
            mc.gui.setScreen(new ProbeScreen());
            phase = 2; ticks = 0;
        } else if (phase == 2 && ticks == 25) {
            require(PrivacyShield.active(), "childScreenRetainsProtection");
            capture(mc, true, "protectedScreenMainTargetIsShieldColor");
        } else if (phase == 2 && ticks >= 40 && !screenshotPending) {
            if (Boolean.getBoolean("streamshield.smoke.hold") && !Files.exists(directory.resolve("continue-private"))) {
                write("protected-ready.json");
                return;
            }
            PrivacyShield.confirmResume();
            var confirm = mc.gui.screen();
            var callback = java.util.Arrays.stream(confirm.getClass().getDeclaredFields())
                .filter(f -> f.getType().getName().contains("BooleanConsumer")).findFirst().orElseThrow();
            callback.setAccessible(true);
            Object consumer = callback.get(confirm);
            callback.getType().getMethod("accept", boolean.class).invoke(consumer, true);
            phase = 3; ticks = 0;
        } else if (phase == 3 && ticks >= 20) {
            require(!PrivacyShield.active(), "confirmedResumeReleasesAfterTransitionFrames");
            finish(mc);
        }
    }

    private void capture(Minecraft mc, boolean shield, String key) {
        screenshotPending = true;
        Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), image -> {
            try (image) {
                int color = image.getPixel(image.getWidth() / 2, image.getHeight() / 2) & 0xffffff;
                require(color == (shield ? 0x101018 : 0x106020), key);
            } catch (Throwable error) { result.addProperty("failure", error.toString()); finish(mc); }
            finally { screenshotPending = false; }
        });
    }

    private void readLocalGl() {
        if (phase != 1 || localGl) return;
        var pixel = BufferUtils.createByteBuffer(4);
        var window = Minecraft.getInstance().getWindow();
        int previous = GL33C.glGetInteger(GL33C.GL_READ_FRAMEBUFFER_BINDING);
        GL33C.glBindFramebuffer(GL33C.GL_READ_FRAMEBUFFER, 0);
        GL33C.glReadPixels(window.getWidth() / 2, window.getHeight() / 2, 1, 1,
            GL33C.GL_RGBA, GL33C.GL_UNSIGNED_BYTE, pixel);
        GL33C.glBindFramebuffer(GL33C.GL_READ_FRAMEBUFFER, previous);
        localGl = (pixel.get(0) & 255) > 240 && (pixel.get(1) & 255) < 20 && (pixel.get(2) & 255) > 240;
    }

    private void captureRaw(com.mojang.blaze3d.pipeline.RenderTarget target, String key) {
        var device = com.mojang.blaze3d.systems.RenderSystem.getDevice();
        var buffer = device.createBuffer(() -> "Smoke pixel probe", 9, 4);
        device.createCommandEncoder().copyTextureToBuffer(target.getColorTexture(), buffer, 0, () -> {
            try (var mapped = buffer.map(true, false)) {
                byte[] rgba = new byte[4]; mapped.data().get(rgba);
                result.addProperty(key, java.util.HexFormat.of().formatHex(rgba));
            } finally { buffer.close(); }
        }, 0, target.width / 2, target.height / 2, 1, 1);
    }

    private static Object field(Object instance, String name) throws Exception {
        var field = instance.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(instance);
    }

    private static void focusProbe(Minecraft mc) {
        var user = Focus.INSTANCE;
        var hwnd = com.sun.jna.Pointer.createConstant(org.lwjgl.glfw.GLFWNativeWin32.glfwGetWin32Window(mc.getWindow().handle()));
        int foreground = user.GetWindowThreadProcessId(user.GetForegroundWindow(), null);
        int own = ThreadId.INSTANCE.GetCurrentThreadId();
        boolean attached = foreground != 0 && foreground != own && user.AttachThreadInput(own, foreground, true);
        try { user.SetForegroundWindow(hwnd); user.BringWindowToTop(hwnd); }
        finally { if (attached) user.AttachThreadInput(own, foreground, false); }
    }
    public interface Focus extends com.sun.jna.win32.StdCallLibrary {
        Focus INSTANCE = com.sun.jna.Native.load("user32", Focus.class);
        com.sun.jna.Pointer GetForegroundWindow();
        int GetWindowThreadProcessId(com.sun.jna.Pointer window, com.sun.jna.ptr.IntByReference process);
        boolean AttachThreadInput(int first, int second, boolean attach);
        boolean SetForegroundWindow(com.sun.jna.Pointer window);
        boolean BringWindowToTop(com.sun.jna.Pointer window);
    }
    public interface ThreadId extends com.sun.jna.win32.StdCallLibrary {
        ThreadId INSTANCE = com.sun.jna.Native.load("kernel32", ThreadId.class);
        int GetCurrentThreadId();
    }

    private void require(boolean condition, String key) {
        result.addProperty(key, condition);
        if (!condition) throw new AssertionError(key);
    }
    private void write(String name) throws Exception {
        Files.writeString(directory.resolve(name), new GsonBuilder().setPrettyPrinting().create().toJson(result));
    }
    private void finish(Minecraft mc) {
        phase = 99;
        try { write("result.json"); } catch (Exception ignored) {}
        mc.stop();
    }
    private static final class ProbeScreen extends Screen {
        ProbeScreen() { super(Component.literal("StreamShield synthetic overlay probe")); }
        @Override public void extractRenderState(GuiGraphicsExtractor graphics, int x, int y, float delta) {
            graphics.fill(0, 0, width, height, 0xff106020);
            graphics.fill(2, 2, 12, 12, (controlTick / 10) % 2 == 0 ? 0xffff0000 : 0xff0000ff);
            var privateGraphics = LiveHider.getAPI().getGuiGraphics(AllDefaultOverlayComponents.chat, graphics);
            privateGraphics.fill(width / 3, height / 3, width * 2 / 3, height * 2 / 3, 0xffff00ff);
            privateGraphics.fill(width * 3 / 4, height / 3, width * 7 / 8, height * 2 / 3, 0x80ff00ff);
        }
    }
}
