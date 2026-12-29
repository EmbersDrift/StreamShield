package livehider.smoke;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import dev.architectury.platform.Platform;
import livehider.LiveHider;
import livehider.LiveHiderConfig;
import livehider.ScoreboardRule;
import livehider.client.PrivacyShield;
import livehider.component.AllDefaultOverlayComponents;
import livehider.overlay.OverlayHook;
import livehider.text.NameAnonymizer;
import livehider.text.Redactor;
import livehider.text.SafeText;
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
public final class OverlaySmoke {
    private final JsonObject result = new JsonObject();
    private final Path directory = Platform.getGameFolder();
    private int phase, ticks;
    private boolean localGl, screenshotPending, reloadStarted, reloadFinished;
    private long started = System.nanoTime();
    private static int controlTick;
    private static OverlaySmoke active;
    private long flickerChecks, flickerBlankFrames;
    private com.mojang.blaze3d.pipeline.RenderTarget syntheticSecondaryLayer;
    private static final java.util.List<Long> frameIntervals = new java.util.ArrayList<>();
    private static long previousFrame;
    private long benchmarkStageStarted;
    private int benchmarkStage;
    private int benchmarkTicks, benchmarkForegroundTicks;
    private boolean benchmarkForeground;

    public static void recordFrame() {
        if (!Boolean.getBoolean("streamshield.smoke.benchmark")) {
            if (active != null) active.checkStablePrivateFrame();
            return;
        }
        if (active == null || !active.benchmarkForeground) { previousFrame = 0; return; }
        long now = System.nanoTime();
        if (previousFrame != 0) frameIntervals.add(now - previousFrame);
        previousFrame = now;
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
            if ("FAILED".equals(LiveHider.getOverlayStatus())) throw new IllegalStateException(LiveHider.getOverlayFailureCode());
            if (phase == 9) reloadStarted = true;
            return;
        }
        if (Boolean.getBoolean("streamshield.smoke.benchmark")) {
            benchmark(mc);
            return;
        }
        if (phase == 0) {
            livehider.component.OverlayComponentRegistry.addIgnoredScreen(ProbeScreen.class);
            livehider.component.OverlayComponentRegistry.addIgnoredScreen(OneShotScreen.class);
            configureWindow(mc);
            result.addProperty("backend", com.mojang.blaze3d.systems.RenderSystem.getDevice().getDeviceInfo().backendName());
            result.addProperty("guiWidth", mc.getWindow().getGuiScaledWidth());
            result.addProperty("guiHeight", mc.getWindow().getGuiScaledHeight());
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
            require(LiveHider.getAPI().hasAnyActiveOverlay(), "apiReportsActiveOverlay");
            mc.gui.setScreen(new ProbeScreen());
            GLFW.glfwFocusWindow(mc.getWindow().handle());
            focusProbe(mc);
            if (result.get("backend").getAsString().equals("OpenGL")) OverlayHook.subscribe(this::readLocalGl);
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
                int color = nativePixel(nativeWindow, mc.getWindow().getWidth() / 2, mc.getWindow().getHeight() / 2) & 0xffffff;
                result.addProperty("vulkanPrivateCenterRgb", Integer.toHexString(color));
                require(color == 0xff00ff, "vulkanPrivateWindowContainsOverlayPixels");
                int translucent = nativePixel(nativeWindow, mc.getWindow().getWidth() * 13 / 16, mc.getWindow().getHeight() / 2);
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
            if (result.get("backend").getAsString().equals("Vulkan")) {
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
            GLFW.glfwIconifyWindow(mc.getWindow().handle());
            phase = 5; ticks = 0;
        } else if (phase == 5 && ticks >= 5) {
            Object nativeWindow = field(field(LiveHider.getRenderer(), "windowPresenter"), "window");
            require(!livehider.overlay.platform.CaptureExcludedWindow.User32.INSTANCE.IsWindowVisible(
                (com.sun.jna.Pointer) field(nativeWindow, "window")), "privateWindowHidesWhenGameIsMinimized");
            GLFW.glfwRestoreWindow(mc.getWindow().handle());
            focusProbe(mc);
            phase = 6; ticks = 0;
        } else if (phase == 6 && ticks >= 15) {
            Object nativeWindow = field(field(LiveHider.getRenderer(), "windowPresenter"), "window");
            result.addProperty("restoredOwnerForeground", ((livehider.overlay.platform.CaptureExcludedWindow) nativeWindow).canDisplay());
            result.addProperty("restoredPrivateTargetPresentable", (boolean) field(field(LiveHider.getRenderer(), "guiFrame"), "presentable"));
            result.addProperty("restoredGuiRegion", String.valueOf(field(LiveHider.getRenderer(), "guiRegion")));
            require(livehider.overlay.platform.CaptureExcludedWindow.User32.INSTANCE.IsWindowVisible(
                    (com.sun.jna.Pointer) field(nativeWindow, "window"))
                && (nativePixel(nativeWindow, mc.getWindow().getWidth() / 2, mc.getWindow().getHeight() / 2) & 0xffffff) == 0x2244ff,
                "cachedHudReappearsAfterFocusReturnsWithoutNewExtraction");
            var ownerHwnd = (com.sun.jna.Pointer) field(nativeWindow, "owner");
            var overlayHwnd = (com.sun.jna.Pointer) field(nativeWindow, "window");
            Focus.INSTANCE.SendMessageW(ownerHwnd, 0x0231, null, null);
            boolean hiddenDuringDrag = !livehider.overlay.platform.CaptureExcludedWindow.User32.INSTANCE.IsWindowVisible(overlayHwnd);
            Focus.INSTANCE.SendMessageW(ownerHwnd, 0x0232, null, null);
            boolean restoredAfterDrag = livehider.overlay.platform.CaptureExcludedWindow.User32.INSTANCE.IsWindowVisible(overlayHwnd)
                && (nativePixel(nativeWindow, mc.getWindow().getWidth() / 2, mc.getWindow().getHeight() / 2) & 0xffffff) == 0x2244ff;
            require(hiddenDuringDrag && restoredAfterDrag, "privateWindowHidesDuringDragAndRestoresOnRelease");
            int w = mc.getWindow().getWidth(), h = mc.getWindow().getHeight();
            syntheticSecondaryLayer = new com.mojang.blaze3d.pipeline.TextureTarget(
                "Smoke synthetic layer", w, h, false, com.mojang.blaze3d.GpuFormat.RGBA8_UNORM);
            com.mojang.blaze3d.systems.RenderSystem.getDevice().createCommandEncoder().clearColorTexture(
                syntheticSecondaryLayer.getColorTexture(), new org.joml.Vector4f(0.0f, 1.0f, 0.0f, 1.0f));
            Object presenter = field(LiveHider.getRenderer(), "windowPresenter");
            var fb = (livehider.overlay.OverlayFramebuffer) field(LiveHider.getRenderer(), "overlayFramebuffer");
            var composedField = presenter.getClass().getDeclaredField("composed");
            composedField.setAccessible(true);
            var composed = (com.mojang.blaze3d.pipeline.RenderTarget) composedField.get(presenter);
            if (composed == null) {
                composed = new com.mojang.blaze3d.pipeline.TextureTarget(
                    "StreamShield Vulkan smoke composite", w, h, false, com.mojang.blaze3d.GpuFormat.RGBA8_UNORM);
                composedField.set(presenter, composed);
            } else if (composed.width != w || composed.height != h) {
                composed.resize(w, h);
            }
            com.mojang.blaze3d.systems.RenderSystem.getDevice().createCommandEncoder().clearColorTexture(
                composed.getColorTexture(), new org.joml.Vector4f(0));
            var compositeMethod = presenter.getClass().getDeclaredMethod("composite", com.mojang.blaze3d.pipeline.RenderTarget.class);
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
                    require(!livehider.overlay.platform.CaptureExcludedWindow.User32.INSTANCE.IsWindowVisible(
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

    private void configureWindow(Minecraft mc) {
        GLFW.glfwSetWindowTitle(mc.getWindow().handle(), "StreamShield Synthetic Probe - Minecraft 26.2");
        mc.options.enableVsync().set(false);
        mc.options.framerateLimit().set(260);
    }

    private void checkStablePrivateFrame() {
        if (phase != 1 || ticks < 15 || !"Vulkan".equals(result.has("backend") ? result.get("backend").getAsString() : "")) return;
        try {
            Object window = field(field(LiveHider.getRenderer(), "windowPresenter"), "window");
            if (!((livehider.overlay.platform.CaptureExcludedWindow) window).canDisplay()) return;
            flickerChecks++;
            if (!livehider.overlay.platform.CaptureExcludedWindow.User32.INSTANCE.IsWindowVisible(
                    (com.sun.jna.Pointer) field(window, "window"))) flickerBlankFrames++;
            else if ((nativePixel(window, Minecraft.getInstance().getWindow().getWidth() / 2,
                    Minecraft.getInstance().getWindow().getHeight() / 2) & 0xffffff) != 0xff00ff) flickerBlankFrames++;
        } catch (Exception error) { result.addProperty("failure", error.toString()); }
    }

    private void benchmark(Minecraft mc) throws Exception {
        if (benchmarkStageStarted == 0) {
            result.addProperty("backend", com.mojang.blaze3d.systems.RenderSystem.getDevice().getDeviceInfo().backendName());
            configureWindow(mc);
            mc.gui.setScreen(new BenchmarkScreen());
            focusProbe(mc);
            AllDefaultOverlayComponents.chat.setOverlayEnabled(false);
            AllDefaultOverlayComponents.chat.setAutoHideEnabled(false);
            benchmarkStageStarted = System.nanoTime();
        }
        // First-run title/onboarding callbacks may replace a synthetic menu after startup.
        if (!(mc.gui.screen() instanceof BenchmarkScreen)) mc.gui.setScreen(new BenchmarkScreen());
        Object visibilityPresenter = field(LiveHider.getRenderer(), "windowPresenter");
        benchmarkForeground = visibilityPresenter == null ? mc.isWindowActive()
            : ((livehider.overlay.platform.CaptureExcludedWindow) field(visibilityPresenter, "window")).canDisplay();
        if (benchmarkStage >= 2) {
            benchmarkTicks++;
            if (benchmarkForeground) benchmarkForegroundTicks++;
        }
        long now = System.nanoTime();
        // Warm up each case, then measure identical GUI work on the same backend.
        if (now - benchmarkStageStarted < (benchmarkStage % 2 == 0 ? 4L : 8L) * 1_000_000_000L) return;
        if (benchmarkStage % 2 == 1) {
            String key = benchmarkStage == 1 ? "overlayOff" : "overlayOn";
            require(frameIntervals.size() >= 200, key + "HasEnoughForegroundSamples");
            var times = frameIntervals.stream().mapToLong(Long::longValue).sorted().toArray();
            double seconds = java.util.Arrays.stream(times).sum() / 1e9;
            result.addProperty(key + "Fps", times.length / seconds);
            result.addProperty(key + "MedianMs", times[times.length / 2] / 1e6);
            result.addProperty(key + "P95Ms", times[(int) (times.length * .95)] / 1e6);
        }
        frameIntervals.clear(); previousFrame = 0;
        benchmarkStageStarted = now;
        benchmarkStage++;
        if (benchmarkStage == 2) {
            AllDefaultOverlayComponents.chat.setOverlayEnabled(true);
            focusProbe(mc);
        }
        if (benchmarkStage == 4) {
            result.addProperty("foregroundSampleFraction", benchmarkForegroundTicks / (double) Math.max(1, benchmarkTicks));
            result.addProperty("sampledOnlyForegroundFrames", true);
            result.addProperty("benchmarkScreen", mc.gui.screen().getClass().getSimpleName());
            result.addProperty("benchmarkChatEnabled", AllDefaultOverlayComponents.chat.isOverlayEnabled());
            result.addProperty("width", mc.getWindow().getWidth());
            result.addProperty("height", mc.getWindow().getHeight());
            result.addProperty("fullscreenRequested", Boolean.toString(Boolean.getBoolean("streamshield.smoke.fullscreen")));
            Object presenter = field(LiveHider.getRenderer(), "windowPresenter");
            if (presenter != null) {
                Object nativeWindow = field(presenter, "window");
                require(field(nativeWindow, "pixels") != null, "benchmarkPrivatePixelsWereUploaded");
                int scale = mc.getWindow().getGuiScale();
                int panelPixel = nativePixel(nativeWindow, (mc.getWindow().getGuiScaledWidth() / 4 + 1) * scale,
                    (mc.getWindow().getGuiScaledHeight() / 6 + 1) * scale);
                result.addProperty("benchmarkPanelBgra", Integer.toHexString(panelPixel));
                require(panelPixel == 0x90121212, "benchmarkPrivatePanelReachedTheNativeWindow");
                result.addProperty("benchmarkNativeWidth", (int) field(nativeWindow, "width"));
                result.addProperty("benchmarkNativeHeight", (int) field(nativeWindow, "height"));
                for (String name : new String[] {"completedReadbacks", "readbackBytes"}) {
                    try { result.addProperty(name, (long) field(presenter, name)); }
                    catch (NoSuchFieldException ignored) { /* Baseline artifact predates these counters. */ }
                }
                try { result.addProperty("guiDraws", (long) field(LiveHider.getRenderer(), "completedGuiDraws")); }
                catch (NoSuchFieldException ignored) { }
            }
            finish(mc);
        }
    }

    private static final class BenchmarkScreen extends Screen {
        BenchmarkScreen() { super(Component.literal("StreamShield synthetic TAB workload")); }
        @Override public void extractRenderState(GuiGraphicsExtractor graphics, int x, int y, float delta) {
            graphics.fill(0, 0, width, height, 0xff106020);
            var panel = LiveHider.getAPI().getGuiGraphics(AllDefaultOverlayComponents.chat, graphics);
            int left = width / 4, top = height / 6;
            panel.fill(left, top, width * 3 / 4, height * 5 / 6, 0x90202020);
            for (int i = 0; i < 24; i++) {
                panel.text(Minecraft.getInstance().font, "Player_" + i + "  20 HP  " + (controlTick % 80) + " ms",
                    left + 4, top + 3 + i * 9, 0xffffffff, true);
            }
            controlTick++;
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

    private static int nativePixel(Object window, int x, int y) throws Exception {
        int w = (int) field(window, "width"), h = (int) field(window, "height");
        int offsetX = 0, offsetY = 0;
        try { offsetX = (int) field(window, "offsetX"); offsetY = (int) field(window, "offsetY"); }
        catch (NoSuchFieldException ignored) { }
        var pixels = (com.sun.jna.Pointer) field(window, "pixels");
        return pixels.getInt(((long) (h - 1 - (y - offsetY)) * w + x - offsetX) * 4);
    }

    private static void focusProbe(Minecraft mc) {
        var user = Focus.INSTANCE;
        var hwnd = com.sun.jna.Pointer.createConstant(org.lwjgl.glfw.GLFWNativeWin32.glfwGetWin32Window(mc.getWindow().handle()));
        int foreground = user.GetWindowThreadProcessId(user.GetForegroundWindow(), null);
        int own = ThreadId.INSTANCE.GetCurrentThreadId();
        boolean attached = foreground != 0 && foreground != own && user.AttachThreadInput(own, foreground, true);
        try {
            if (livehider.overlay.platform.CaptureExcludedWindow.User32.INSTANCE.IsIconic(hwnd)) {
                livehider.overlay.platform.CaptureExcludedWindow.User32.INSTANCE.ShowWindow(hwnd, 9);
            }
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
        @Override public void extractRenderState(GuiGraphicsExtractor graphics, int x, int y, float delta) {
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
        @Override public void extractRenderState(GuiGraphicsExtractor graphics, int x, int y, float delta) {
            graphics.fill(0, 0, width, height, 0xff106020);
            if (++extractions > 2) return;
            var privateGraphics = LiveHider.getAPI().getGuiGraphics(AllDefaultOverlayComponents.chat, graphics);
            privateGraphics.fill(width / 3, height / 3, width * 2 / 3, height * 2 / 3,
                extractions == 1 ? 0xffff00ff : 0xff2244ff);
        }
    }
}
