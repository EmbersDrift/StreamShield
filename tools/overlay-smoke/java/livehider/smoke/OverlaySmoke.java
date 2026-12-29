package livehider.smoke;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import dev.architectury.platform.Platform;
import livehider.LiveHider;
import livehider.LiveHiderConfig;
import livehider.ScoreboardRule;
import livehider.client.PrivacyShield;
import livehider.component.AllDefaultOverlayComponents;
import livehider.overlay.OverlayHook;
import livehider.overlay.platform.CaptureExcludedWindow;
import livehider.text.NameAnonymizer;
import livehider.text.Redactor;
import livehider.text.SafeText;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.joml.Vector4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.sdl.SDLProperties;
import org.lwjgl.sdl.SDLVideo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** Synthetic-only runtime probe: real render targets, chat history, shield transitions, and OpenGL + Vulkan overlays. */
public final class OverlaySmoke {
    private final JsonObject result = new JsonObject();
    private final Path directory = Platform.getGameFolder();
    private int phase, ticks;
    private boolean localGl, screenshotPending, reloadStarted, reloadFinished;
    private long started = System.nanoTime();
    private static int controlTick;
    private static OverlaySmoke active;
    private long flickerChecks, flickerBlankFrames;
    private RenderTarget syntheticSecondaryLayer;

    public static void recordFrame() {
        if (active != null) active.checkStablePrivateFrame();
    }

    public static boolean activate() {
        if (!Boolean.getBoolean("streamshield.smoke")) return false;
        active = new OverlaySmoke();
        return true;
    }

    public static void onClientTick(Minecraft mc) {
        OverlaySmoke smoke = active;
        if (smoke == null) return;
        try { smoke.tick(mc); }
        catch (Throwable error) {
            smoke.result.addProperty("failure", error.toString());
            smoke.finish(mc);
        }
    }

    private void tick(Minecraft mc) throws Exception {
        if (phase == 99) return;
        if (System.nanoTime() - started > 150_000_000_000L) throw new IllegalStateException("Smoke timeout");
        if (!LiveHider.getIsInitialized()) {
            String status = LiveHider.getOverlayStatus();
            if ("FAILED".equals(status) || "UNSUPPORTED".equals(status)) {
                throw new IllegalStateException(status + ":" + LiveHider.getOverlayFailureCode());
            }
            if (phase == 9) reloadStarted = true;
            return;
        }
        if (phase == 0) {
            livehider.component.OverlayComponentRegistry.addIgnoredScreen(ProbeScreen.class);
            livehider.component.OverlayComponentRegistry.addIgnoredScreen(OneShotScreen.class);
            configureWindow(mc);
            result.addProperty("backend", RenderSystem.getDevice().getDeviceInfo().backendName());
            result.addProperty("overlayStatus", LiveHider.getOverlayStatus());
            result.addProperty("guiWidth", mc.getWindow().getGuiScaledWidth());
            result.addProperty("guiHeight", mc.getWindow().getGuiScaledHeight());
            verifyTextPrivacy(mc);
            AllDefaultOverlayComponents.chat.setOverlayEnabled(true);
            AllDefaultOverlayComponents.chat.setAutoHideEnabled(false);
            require(LiveHider.getAPI().hasAnyActiveOverlay(), "apiReportsActiveOverlay");
            mc.gui.setScreen(new ProbeScreen());
            focusProbe(mc);
            if ("OpenGL".equalsIgnoreCase(result.get("backend").getAsString())) {
                OverlayHook.subscribe(this::readLocalGl);
            }
            phase = 1; ticks = 0;
            return;
        }
        ticks++;
        controlTick++;
        if (phase == 1 && ticks == 10) focusProbe(mc);
        if (phase == 6 && ticks == 5) focusProbe(mc);
        if (phase == 7 && ticks == 5) focusProbe(mc);
        if (phase == 1) mc.options.keyPlayerList.setDown((ticks / 10) % 2 == 0);
        if (phase == 1 && ticks == 30) {
            capture(mc, false, "hudMainTargetExcludesPrivateLayer");
            var framebuffer = (livehider.overlay.OverlayFramebuffer) field(LiveHider.getRenderer(), "overlayFramebuffer");
            Screenshot.takeScreenshot(framebuffer.object, image -> {
                try (image) {
                    int rgb = image.getPixel(image.getWidth() / 2, image.getHeight() / 2) & 0xffffff;
                    result.addProperty("privateGuiTargetRgb", Integer.toHexString(rgb));
                    require(rgb == 0xff00ff, "privateGuiTargetContainsOverlayPixels");
                } catch (Throwable error) {
                    result.addProperty("failure", error.toString());
                    finish(mc);
                }
            });
        }
        if (phase == 1 && ticks >= 45 && !screenshotPending) {
            if (Boolean.getBoolean("streamshield.smoke.hold") && !Files.exists(directory.resolve("continue"))) {
                write("ready.json");
                return;
            }
            if ("OpenGL".equalsIgnoreCase(result.get("backend").getAsString())) {
                require(localGl, "localGlFramebufferContainsPrivateLayer");
            } else {
                Object presenter = field(LiveHider.getRenderer(), "windowPresenter");
                Object nativeWindow = field(presenter, "window");
                boolean focused = ((CaptureExcludedWindow) nativeWindow).canDisplay();
                result.addProperty("vulkanFocusAtInspection", focused ? "foreground" : "background");
                if (!focused) require(!CaptureExcludedWindow.User32.INSTANCE.IsWindowVisible(
                    (com.sun.jna.Pointer) field(nativeWindow, "window")), "vulkanOverlayHidesWhenUnfocused");
                var pixels = (com.sun.jna.Pointer) field(nativeWindow, "pixels");
                require(pixels != null, "vulkanReadbackReachesPrivateWindow");
                int color = nativePixel(nativeWindow, mc.getWindow().getWidth() / 2, mc.getWindow().getHeight() / 2) & 0xffffff;
                result.addProperty("vulkanPrivateCenterRgb", Integer.toHexString(color));
                require(color == 0xff00ff, "vulkanPrivateWindowContainsOverlayPixels");
                int translucent = nativePixel(nativeWindow, mc.getWindow().getWidth() * 13 / 16, mc.getWindow().getHeight() / 2);
                result.addProperty("vulkanTranslucentBgra", Integer.toHexString(translucent));
                require(Math.abs((translucent >>> 24) - 128) <= 1
                    && Math.abs(((translucent >>> 16) & 255) - 128) <= 1
                    && (translucent & 0xff00) == 0 && Math.abs((translucent & 255) - 128) <= 1,
                    "vulkanPrivateWindowPreservesPremultipliedAlpha");
                int scale = mc.getWindow().getGuiScale();
                require((nativePixel(nativeWindow, (mc.getWindow().getGuiScaledWidth() / 3 + 3) * scale,
                    (mc.getWindow().getGuiScaledHeight() / 3 + 3) * scale) & 0xffffff) == 0xff2200
                    && (nativePixel(nativeWindow, (mc.getWindow().getGuiScaledWidth() / 3 + 3) * scale,
                    (mc.getWindow().getGuiScaledHeight() * 2 / 3 - 3) * scale) & 0xffffff) == 0x0022ff,
                    "croppedWindowRetainsVerticalOrientationAndPosition");
                result.addProperty("stablePrivateFrameChecks", flickerChecks);
                result.addProperty("stablePrivateFrameBlanks", flickerBlankFrames);
                require(flickerChecks > 0 && flickerBlankFrames == 0, "cachedExtractionAndTabTogglesDoNotBlankPrivateWindow");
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
            if ("Vulkan".equalsIgnoreCase(result.get("backend").getAsString())) {
                mc.options.keyPlayerList.setDown(false);
                mc.gui.setScreen(new OneShotScreen());
                focusProbe(mc);
                phase = 4; ticks = 0;
            } else {
                phase = 8; ticks = 0;
            }
        } else if (phase == 4 && ticks >= 20) {
            Object nativeWindow = field(field(LiveHider.getRenderer(), "windowPresenter"), "window");
            int color = nativePixel(nativeWindow, mc.getWindow().getWidth() / 2, mc.getWindow().getHeight() / 2) & 0xffffff;
            result.addProperty("queuedOneShotRgb", Integer.toHexString(color));
            result.addProperty("queuedOneShotScreenExtractions", ((OneShotScreen) mc.gui.screen()).extractions);
            require(color == 0x2244ff, "queuedOneShotHudSurvivesFramesWithoutExtraction");
            SDLVideo.SDL_MinimizeWindow(mc.getWindow().handle());
            phase = 5; ticks = 0;
        } else if (phase == 5 && ticks >= 10) {
            Object nativeWindow = field(field(LiveHider.getRenderer(), "windowPresenter"), "window");
            require(!CaptureExcludedWindow.User32.INSTANCE.IsWindowVisible(
                (com.sun.jna.Pointer) field(nativeWindow, "window")), "privateWindowHidesWhenGameIsMinimized");
            SDLVideo.SDL_RestoreWindow(mc.getWindow().handle());
            focusProbe(mc);
            phase = 6; ticks = 0;
        } else if (phase == 6 && ticks == 5) {
            focusProbe(mc);
        } else if (phase == 6 && ticks >= 20) {
            Object nativeWindow = field(field(LiveHider.getRenderer(), "windowPresenter"), "window");
            result.addProperty("restoredOwnerForeground", ((CaptureExcludedWindow) nativeWindow).canDisplay());
            result.addProperty("restoredPrivateTargetPresentable", (boolean) field(field(LiveHider.getRenderer(), "guiFrame"), "presentable"));
            require(CaptureExcludedWindow.User32.INSTANCE.IsWindowVisible(
                    (com.sun.jna.Pointer) field(nativeWindow, "window"))
                && (nativePixel(nativeWindow, mc.getWindow().getWidth() / 2, mc.getWindow().getHeight() / 2) & 0xffffff) == 0x2244ff,
                "cachedHudReappearsAfterFocusReturnsWithoutNewExtraction");
            // Verify modal drag/resize (WM_ENTERSIZEMOVE -> WM_EXITSIZEMOVE) hides immediately and restores cleanly.
            var ownerHwnd = (com.sun.jna.Pointer) field(nativeWindow, "owner");
            var overlayHwnd = (com.sun.jna.Pointer) field(nativeWindow, "window");
            Focus.INSTANCE.SendMessageW(ownerHwnd, 0x0231, null, null);
            boolean hiddenDuringDrag = !CaptureExcludedWindow.User32.INSTANCE.IsWindowVisible(overlayHwnd);
            Focus.INSTANCE.SendMessageW(ownerHwnd, 0x0232, null, null);
            boolean restoredAfterDrag = CaptureExcludedWindow.User32.INSTANCE.IsWindowVisible(overlayHwnd)
                && (nativePixel(nativeWindow, mc.getWindow().getWidth() / 2, mc.getWindow().getHeight() / 2) & 0xffffff) == 0x2244ff;
            require(hiddenDuringDrag && restoredAfterDrag, "privateWindowHidesDuringDragAndRestoresOnRelease");
            // Phase 7: exercise WINDOW_COMPOSITE pipeline directly on Vulkan GPU (scaling/layer pass).
            int w = mc.getWindow().getWidth(), h = mc.getWindow().getHeight();
            syntheticSecondaryLayer = new TextureTarget("Smoke synthetic layer", w, h, GpuFormat.RGBA8_UNORM, null);
            RenderSystem.getDevice().createCommandEncoder().clearColorTexture(
                syntheticSecondaryLayer.getColorTexture(), new Vector4f(0.0f, 1.0f, 0.0f, 1.0f));
            Object presenter = field(LiveHider.getRenderer(), "windowPresenter");
            var fb = (livehider.overlay.OverlayFramebuffer) field(LiveHider.getRenderer(), "overlayFramebuffer");
            var composedField = presenter.getClass().getDeclaredField("composed");
            composedField.setAccessible(true);
            RenderTarget composed = (RenderTarget) composedField.get(presenter);
            if (composed == null) {
                composed = new TextureTarget("StreamShield Vulkan smoke composite", w, h, GpuFormat.RGBA8_UNORM, null);
                composedField.set(presenter, composed);
            } else if (composed.width != w || composed.height != h) {
                composed.resize(w, h);
            }
            RenderSystem.getDevice().createCommandEncoder().clearColorTexture(
                composed.getColorTexture(), new Vector4f(0));
            var compositeMethod = presenter.getClass().getDeclaredMethod("composite", RenderTarget.class);
            compositeMethod.setAccessible(true);
            compositeMethod.invoke(presenter, syntheticSecondaryLayer);
            compositeMethod.invoke(presenter, fb.object);
            screenshotPending = true;
            Screenshot.takeScreenshot(composed, image -> {
                try (image) {
                    int corner = image.getPixel(4, 4) & 0xffffff;
                    int center = image.getPixel(image.getWidth() / 2, image.getHeight() / 2) & 0xffffff;
                    result.addProperty("vulkanCompositeCornerRgb", Integer.toHexString(corner));
                    result.addProperty("vulkanCompositeCenterRgb", Integer.toHexString(center));
                    require(corner == 0x00ff00 && center == 0x2244ff, "vulkanWindowCompositeBlendsOverlayTarget");
                } catch (Throwable error) {
                    result.addProperty("failure", error.toString());
                    finish(mc);
                } finally {
                    screenshotPending = false;
                }
            });
            phase = 7; ticks = 0;
        } else if (phase == 7 && !screenshotPending) {
            if (syntheticSecondaryLayer != null) {
                syntheticSecondaryLayer.destroyBuffers();
                syntheticSecondaryLayer = null;
            }
            phase = 8; ticks = 0;
        } else if (phase == 8) {
            if (ticks == 1) {
                String reportText = livehider.client.LiveHiderDiagnostics.report();
                JsonObject report = com.google.gson.JsonParser.parseString(reportText).getAsJsonObject();
                String expectedBackend = "Vulkan".equalsIgnoreCase(result.get("backend").getAsString())
                    ? "VULKAN_WINDOW" : "OPENGL_SWAP";
                require("READY".equals(report.getAsJsonObject("overlay").get("status").getAsString())
                    && expectedBackend.equals(report.getAsJsonObject("overlay").get("backend").getAsString()),
                    "diagnosticsReportMatchesLiveBackendAndReadyState");
                livehider.overlay.DummyGuiGraphics.INSTANCE.fill(0, 0, 16, 16, 0xffffffff);
                livehider.overlay.DummyGuiGraphics.INSTANCE.text(mc.font, "auto-hide", 0, 0, 0xffffffff, true);
                livehider.overlay.DummyGuiGraphics.INSTANCE.nextStratum();
                require(true, "dummyGuiGraphicsNoOpDrawsCleanly");
                LiveHiderConfig.get().protectConfigUi = false;
                mc.gui.setScreen(livehider.client.LiveHiderConfigScreen.create(null));
            } else if (ticks == 10) {
                require(livehider.client.LiveHiderConfigScreen.isActiveConfigScreen(mc.gui.screen()),
                    "configScreenOpensAndRenders");
                if ("Vulkan".equalsIgnoreCase(result.get("backend").getAsString())) {
                    Object nativeWindow = field(field(LiveHider.getRenderer(), "windowPresenter"), "window");
                    require(!CaptureExcludedWindow.User32.INSTANCE.IsWindowVisible(
                        (com.sun.jna.Pointer) field(nativeWindow, "window")),
                        "nonChatScreenSuppressesPrivateHudOverlay");
                }
                mc.gui.setScreen(livehider.client.LiveHiderPreflightScreen.create(null));
            } else if (ticks == 20) {
                require(livehider.client.LiveHiderPreflightScreen.isPreflightScreen(mc.gui.screen()),
                    "preflightScreenOpensAndRenders");
                mc.gui.setScreen(livehider.client.PrivacyToolsScreen.create(null));
            } else if (ticks == 30) {
                require(mc.gui.screen() != null, "privacyToolsScreenOpensAndRenders");
                mc.gui.setScreen(null);
                reloadStarted = false;
                reloadFinished = false;
                mc.reloadResourcePacks().whenComplete((v, err) -> {
                    if (err != null) result.addProperty("failure", "reloadFailed: " + err);
                    reloadFinished = true;
                });
                phase = 9; ticks = 0;
            }
        } else if (phase == 9) {
            if (reloadFinished && LiveHider.getIsInitialized()) {
                if (mc.gui.screen() == null) {
                    mc.gui.setScreen(new ProbeScreen());
                    ticks = 0;
                } else if (ticks >= 15) {
                    require(reloadStarted && LiveHider.getIsInitialized(), "overlayRecoversAfterResourceReload");
                    finish(mc);
                }
            }
        }
    }

    private void verifyTextPrivacy(Minecraft mc) throws Exception {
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
        require(!sidebar.contains("Vlyen") && !sidebar.contains("RULE_SHOULD_NOT_WIN") && sidebar.contains("MASK"),
            "scoreboardNamesTakePriorityAndSubstringsMatch");
    }

    private void configureWindow(Minecraft mc) {
        SDLVideo.SDL_SetWindowTitle(mc.getWindow().handle(), "StreamShield Synthetic Probe - Minecraft 26.4");
        mc.options.enableVsync().set(false);
        mc.options.framerateLimit().set(260);
    }

    private void checkStablePrivateFrame() {
        if (phase != 1 || ticks < 15 || !"Vulkan".equalsIgnoreCase(result.has("backend") ? result.get("backend").getAsString() : "")) return;
        try {
            Object window = field(field(LiveHider.getRenderer(), "windowPresenter"), "window");
            if (!((CaptureExcludedWindow) window).canDisplay()) return;
            flickerChecks++;
            if (!CaptureExcludedWindow.User32.INSTANCE.IsWindowVisible(
                    (com.sun.jna.Pointer) field(window, "window"))) flickerBlankFrames++;
            else if ((nativePixel(window, Minecraft.getInstance().getWindow().getWidth() / 2,
                    Minecraft.getInstance().getWindow().getHeight() / 2) & 0xffffff) != 0xff00ff) flickerBlankFrames++;
        } catch (Exception error) { result.addProperty("failure", error.toString()); }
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

    private static Object field(Object instance, String name) throws Exception {
        var field = instance.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(instance);
    }

    private static int nativePixel(Object window, int x, int y) throws Exception {
        int w = (int) field(window, "width"), h = (int) field(window, "height");
        int offsetX = 0, offsetY = 0;
        try { offsetX = (int) field(window, "offsetX"); offsetY = (int) field(window, "offsetY"); }
        catch (NoSuchFieldException ignored) { }
        var pixels = (com.sun.jna.Pointer) field(window, "pixels");
        return pixels.getInt(((long) (h - 1 - (y - offsetY)) * w + x - offsetX) * 4);
    }

    private static void focusProbe(Minecraft mc) {
        long sdlWindow = mc.getWindow().handle();
        SDLVideo.SDL_RaiseWindow(sdlWindow);
        int props = SDLVideo.SDL_GetWindowProperties(sdlWindow);
        long hwndLong = props != 0 ? SDLProperties.SDL_GetPointerProperty(props, SDLVideo.SDL_PROP_WINDOW_WIN32_HWND_POINTER, 0L) : 0L;
        if (hwndLong == 0L) return;
        var user = Focus.INSTANCE;
        var hwnd = com.sun.jna.Pointer.createConstant(hwndLong);
        int foreground = user.GetWindowThreadProcessId(user.GetForegroundWindow(), null);
        int own = ThreadId.INSTANCE.GetCurrentThreadId();
        boolean attached = foreground != 0 && foreground != own && user.AttachThreadInput(own, foreground, true);
        try {
            if (CaptureExcludedWindow.User32.INSTANCE.IsIconic(hwnd)) {
                CaptureExcludedWindow.User32.INSTANCE.ShowWindow(hwnd, 9); // SW_RESTORE
            }
            user.SwitchToThisWindow(hwnd, true);
            user.SetForegroundWindow(hwnd);
            user.BringWindowToTop(hwnd);
        } finally { if (attached) user.AttachThreadInput(own, foreground, false); }
    }

    public interface Focus extends com.sun.jna.win32.StdCallLibrary {
        Focus INSTANCE = com.sun.jna.Native.load("user32", Focus.class);
        com.sun.jna.Pointer GetForegroundWindow();
        int GetWindowThreadProcessId(com.sun.jna.Pointer window, com.sun.jna.ptr.IntByReference process);
        boolean AttachThreadInput(int first, int second, boolean attach);
        boolean SetForegroundWindow(com.sun.jna.Pointer window);
        boolean BringWindowToTop(com.sun.jna.Pointer window);
        void SwitchToThisWindow(com.sun.jna.Pointer window, boolean fAltTab);
        com.sun.jna.Pointer SendMessageW(com.sun.jna.Pointer window, int msg, com.sun.jna.Pointer wParam, com.sun.jna.Pointer lParam);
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
        private int extractions;
        ProbeScreen() { super(Component.literal("StreamShield synthetic overlay probe")); }
        @Override public void extractRenderState(GuiGraphicsExtractor graphics) {
            graphics.fill(0, 0, width, height, 0xff106020);
            graphics.fill(2, 2, 12, 12, (controlTick / 10) % 2 == 0 ? 0xffff0000 : 0xff0000ff);
            // Reproduce hosts that cache HUDs and emit empty private extractions on alternate frames.
            LiveHider.getRenderer().markGuiExtraction();
            if ((++extractions & 1) == 0) return;
            var privateGraphics = LiveHider.getAPI().getGuiGraphics(AllDefaultOverlayComponents.chat, graphics);
            privateGraphics.fill(width / 3, height / 3, width * 2 / 3, height * 2 / 3, 0xffff00ff);
            privateGraphics.fill(width * 3 / 4, height / 3, width * 7 / 8, height * 2 / 3, 0x80ff00ff);
            privateGraphics.fill(width / 3, height / 3, width / 3 + 6, height / 3 + 6, 0xffff2200);
            privateGraphics.fill(width / 3, height * 2 / 3 - 6, width / 3 + 6, height * 2 / 3, 0xff0022ff);
        }
    }

    private static final class OneShotScreen extends Screen {
        private int extractions;
        OneShotScreen() { super(Component.literal("StreamShield cached one-shot probe")); }
        @Override public void extractRenderState(GuiGraphicsExtractor graphics) {
            graphics.fill(0, 0, width, height, 0xff106020);
            if (++extractions > 2) return;
            var privateGraphics = LiveHider.getAPI().getGuiGraphics(AllDefaultOverlayComponents.chat, graphics);
            privateGraphics.fill(width / 3, height / 3, width * 2 / 3, height * 2 / 3,
                extractions == 1 ? 0xffff00ff : 0xff2244ff);
        }
    }
}
