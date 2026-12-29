package livehider;

import livehider.api.DirectOverlayPainter;
import livehider.api.IOverlayAPI;
import livehider.api.impl.DummyOverlayAPI;
import livehider.api.impl.NormalOverlayAPI;
import livehider.component.AllDefaultOverlayComponents;
import livehider.component.IOverlayComponent;
import livehider.component.OverlayComponentRegistry;
import livehider.overlay.OverlayHook;
import livehider.overlay.OverlayHookException;
import livehider.overlay.OverlayLifecycle;
import livehider.overlay.OverlayRenderer;
import livehider.overlay.OverlayUtils;
import livehider.overlay.WindowOverlayHooks;
import livehider.text.Redactor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/** Shared configuration and resource-driven overlay lifecycle for both loaders. */
public final class LiveHider {
    public static final String ID = "live_hider";
    public static final Logger LOGGER = LoggerFactory.getLogger(ID);
    private static final long ACTIVE_CACHE_INTERVAL_NANOS = 250_000_000L; // 4 Hz
    private static final OverlayLifecycle LIFECYCLE = new OverlayLifecycle();
    private static final ConcurrentHashMap<String, DirectOverlayPainter> DIRECT_PAINTERS = new ConcurrentHashMap<>();
    private static volatile DirectOverlayPainter[] directPainterSnapshot = new DirectOverlayPainter[0];
    private static OverlayRenderer renderer;
    private static IOverlayAPI api = new DummyOverlayAPI();

    // 4 Hz cached active-overlay probe + fullscreen hot-reapply tracker (wrap-safe nanoTime).
    private static volatile boolean cachedActiveOverlay;
    private static volatile boolean activeOverlayCacheValid;
    private static long activeOverlayCheckedAt;
    private static boolean fullscreenSyncInitialized;
    private static boolean lastFullscreenOverlayActive;
    private static long nextFullscreenSyncAt;

    private LiveHider() {}

    public static Identifier id(String path) { return Identifier.fromNamespaceAndPath(ID, path); }
    public static boolean getIsInitialized() { return LIFECYCLE.state() == OverlayLifecycle.State.READY; }
    public static String getOverlayStatus() { return LIFECYCLE.state().name(); }
    public static String getOverlayFailureCode() { return LIFECYCLE.failureCode(); }
    public static String getOverlayBackend() {
        var device = com.mojang.blaze3d.systems.RenderSystem.tryGetDevice();
        return device == null ? "WAITING" : livehider.overlay.OverlayBackend.select(device.getDeviceInfo().backendName()).name();
    }
    public static IOverlayAPI getAPI() { return api; }

    @Nullable
    public static OverlayRenderer getRenderer() { return getIsInitialized() ? renderer : null; }

    public static void invalidateActiveOverlayCache() {
        activeOverlayCacheValid = false;
    }

    /**
     * Returns true when any HUD component, screen redirect, configuration shield, test icon,
     * or direct-draw painter is active. Cached at 4 Hz to avoid per-frame map iteration.
     */
    public static boolean hasAnyActiveOverlay() {
        if (livehider.client.PrivacyShield.active() || directPainterSnapshot.length > 0) {
            return true;
        }
        long now = System.nanoTime();
        if (activeOverlayCacheValid && (now - activeOverlayCheckedAt) < ACTIVE_CACHE_INTERVAL_NANOS) {
            return cachedActiveOverlay;
        }
        boolean active = computeActiveOverlay();
        cachedActiveOverlay = active;
        activeOverlayCheckedAt = now;
        activeOverlayCacheValid = true;
        return active;
    }

    private static boolean computeActiveOverlay() {
        if (livehider.client.PrivacyShield.active() || directPainterSnapshot.length > 0) return true;
        for (int i = 0, n = OverlayComponentRegistry.components.size(); i < n; i++) {
            IOverlayComponent comp = OverlayComponentRegistry.components.get(i);
            if (comp != null && comp.isOverlayEnabled()) return true;
        }
        LiveHiderConfig config = LiveHiderConfig.get();
        if (config == null) return false;
        if (config.hideAllScreens || config.overlayHandledScreensEnabled
                || config.protectConfigUi || config.showTestIcon) {
            return true;
        }
        for (Boolean enabled : config.overlayComponents.values()) {
            if (Boolean.TRUE.equals(enabled)) return true;
        }
        for (Boolean enabled : config.overlayScreensList.values()) {
            if (Boolean.TRUE.equals(enabled)) return true;
        }
        return false;
    }

    public static void registerDirectOverlay(String id, DirectOverlayPainter painter) {
        if (id == null || id.isEmpty() || painter == null) return;
        DIRECT_PAINTERS.put(id, painter);
        refreshDirectPainterSnapshot();
    }

    public static void unregisterDirectOverlay(String id) {
        if (id == null || id.isEmpty()) return;
        if (DIRECT_PAINTERS.remove(id) != null) {
            refreshDirectPainterSnapshot();
        }
    }

    private static void refreshDirectPainterSnapshot() {
        directPainterSnapshot = DIRECT_PAINTERS.values().toArray(new DirectOverlayPainter[0]);
        invalidateActiveOverlayCache();
    }

    public static DirectOverlayPainter[] directOverlayPainters() {
        return directPainterSnapshot;
    }

    /**
     * Monitors transitions of {@link #hasAnyActiveOverlay()} at 4 Hz on Windows and hot-reapplies
     * the fullscreen window mode so Exclusive Fullscreen / DirectFlip never covers the private layer.
     */
    public static void syncFullscreenMode() {
        if (Util.getPlatform() != Util.OS.WINDOWS) return;
        long now = System.nanoTime();
        if (fullscreenSyncInitialized && (now - nextFullscreenSyncAt) < 0L) return;
        nextFullscreenSyncAt = now + ACTIVE_CACHE_INTERVAL_NANOS;

        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getWindow() == null) return;
        boolean active = hasAnyActiveOverlay();
        var window = mc.getWindow();
        if (!((Object) window instanceof WindowOverlayHooks hooks)) return;
        boolean inFullscreen = hooks.liveHider$isAnyFullscreen();
        boolean changed = fullscreenSyncInitialized && active != lastFullscreenOverlayActive;
        boolean stuckExclusive = active && window.isExclusiveFullscreen();
        fullscreenSyncInitialized = true;
        lastFullscreenOverlayActive = active;

        if ((changed && inFullscreen) || stuckExclusive) {
            hooks.liveHider$reapplyFullscreenMode();
        }
    }

    public static void init() {
        LiveHiderConfig.init();
        AllDefaultOverlayComponents.init();
        LiveHiderConfig.ensureFile();
        Redactor.setup();
        invalidateActiveOverlayCache();
        Properties build = new Properties();
        try (InputStream stream = LiveHider.class.getResourceAsStream("/live_hider-build.properties")) {
            if (stream != null) build.load(stream);
        } catch (Exception ignored) {
            // Build identity is diagnostic only; missing metadata must not prevent startup.
        }
        LOGGER.info("StreamShield version={} minecraft={} loader={} commit={}",
            build.getProperty("version", "unknown"), build.getProperty("minecraft", "unknown"),
            build.getProperty("loader", "unknown"), build.getProperty("commit", "unknown"));
    }

    /** Called by Minecraft's successful resource-load callback, including reloads. */
    public static void resourcesLoaded() {
        LIFECYCLE.resourcesLoaded();
    }

    public static void resourcesLoading() {
        LIFECYCLE.resourcesLoading();
        api = new DummyOverlayAPI();
        // Dispose at the next frame boundary, never in the middle of a GUI render/reload callback.
    }

    /** Called on the render thread before GUI extraction each frame. */
    public static void beginOverlayFrame() {
        syncFullscreenMode();
        // Lock-free fast-path during steady gameplay (99.99% of frames).
        if (getIsInitialized()) {
            try {
                renderer.beginFrame();
            } catch (RuntimeException | LinkageError error) {
                reportOverlayFailure("FRAME_PREPARE_FAILED");
            }
            return;
        }
        disposeRenderer();
        Minecraft minecraft = Minecraft.getInstance();
        boolean windowReady = minecraft.getWindow().getWidth() > 0 && minecraft.getWindow().getHeight() > 0;
        if (windowReady && LIFECYCLE.beginAttempt(OverlayHook.isPlatformSupported(),
                minecraft.gui.overlay() instanceof LoadingOverlay)) {
            initRender();
        }
        if (getIsInitialized()) {
            try {
                renderer.beginFrame();
            } catch (RuntimeException | LinkageError error) {
                reportOverlayFailure("FRAME_PREPARE_FAILED");
            }
        }
    }

    private static void initRender() {
        try {
            renderer = new OverlayRenderer();
            api = new NormalOverlayAPI(renderer);
            LIFECYCLE.initialized();
            LOGGER.info("StreamShield overlay initialized; verify the OBS preview before streaming.");
        } catch (Throwable error) {
            String code = error instanceof OverlayHookException hookError
                ? hookError.getCode() : "INITIALIZATION_FAILED";
            if ("UNSUPPORTED_BACKEND".equals(code)) {
                reportOverlayUnsupported(code);
            } else {
                reportOverlayFailure(code);
            }
            disposeRenderer();
        }
    }

    /** Safe at the native callback boundary: report once and defer GPU disposal until next frame. */
    public static void reportOverlayFailure(String code) {
        if (LIFECYCLE.fail(code)) {
            api = new DummyOverlayAPI();
            LOGGER.error("StreamShield overlay unavailable: {}", code);
            OverlayUtils.showToast(Component.literal("StreamShield overlay unavailable"),
                Component.literal(code + " - open the pre-stream check."));
        }
    }

    public static void reportOverlayUnsupported(String code) {
        if (LIFECYCLE.unsupported(code)) {
            api = new DummyOverlayAPI();
            LOGGER.warn("StreamShield OBS overlay disabled on unsupported graphics backend: {}; text/skin privacy remains active.", code);
            OverlayUtils.showToast(
                Component.translatable("live_hider.toast.overlay_unsupported.title"),
                Component.translatable("live_hider.toast.overlay_unsupported.other")
            );
        }
    }

    public static void retryOverlayInitialization() {
        LIFECYCLE.retry();
    }

    private static void disposeRenderer() {
        OverlayRenderer previous = renderer;
        renderer = null;
        api = new DummyOverlayAPI();
        if (previous != null) {
            try {
                previous.close();
            } catch (RuntimeException | LinkageError error) {
                LOGGER.warn("StreamShield overlay cleanup failed (details omitted).");
            }
        }
    }

    public static void closeRender() {
        LIFECYCLE.close();
        disposeRenderer();
        OverlayHook.close();
    }
}
