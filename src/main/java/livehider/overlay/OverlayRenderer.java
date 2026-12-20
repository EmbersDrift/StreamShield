package livehider.overlay;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import java.io.Closeable;
import java.lang.reflect.Constructor;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import livehider.component.IOverlayComponent;
import livehider.LiveHider;
import livehider.LiveHiderConfig;
import livehider.mixin.accessor.GuiRendererAccessor;
import livehider.mixin.accessor.FabricGuiRendererAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.state.GuiRenderState;
import net.minecraft.client.renderer.RenderPipelines;
import org.jetbrains.annotations.NotNull;

/**
 * The 1.21.11 overlay renderer: draws redirected HUD components into an off-screen
 * target, then composited onto the screen at swap time so the player sees it but OBS
 * (which grabs the main target) does not. Ported from obs-overlay (MIT, author zziger).
 */
public class OverlayRenderer implements Closeable {
    private static final boolean NEOFORGE = detectNeoForge();
    private final OverlayHook.Handler swapHandler = this::renderFrame;
    private boolean closed;
    private boolean framebufferOverridden = false;
    private OverlayFramebuffer overlayFramebuffer;
    private final OverlayGuiFrame guiFrame = new OverlayGuiFrame();
    private GuiContext guiContext;
    private double guiScale;
    private final GuiRenderState overlayGuiState = new GuiRenderState();
    private GuiGraphics overlayGuiGraphics;
    private GuiRenderer overlayGuiRenderer;
    private final HitboxOverlay hitboxOverlay = new HitboxOverlay();
    private boolean fallbackLogged;

    public HitboxOverlay getHitboxOverlay() { return this.hitboxOverlay; }

    public OverlayRenderer() {
        OverlayHook.init();
        try {
            this.initializeFramebuffers();
            this.resetGuiExtraction();
            OverlayHook.subscribe(this.swapHandler);
        } catch (RuntimeException | LinkageError error) {
            close();
            throw error;
        }
    }

    @Override
    public void close() {
        if (this.closed) return;
        this.closed = true;
        OverlayHook.unsubscribe(this.swapHandler);
        this.framebufferOverridden = false;
        try {
            if (this.overlayGuiRenderer != null) {
                // Fabric borrows vanilla's PiP renderers. Never close those shared instances.
                if (!NEOFORGE) {
                    ((FabricGuiRendererAccessor) this.overlayGuiRenderer).setPictureInPictureRenderers(Map.of());
                }
                this.overlayGuiRenderer.close();
                this.overlayGuiRenderer = null;
            }
        } finally {
            try {
                this.hitboxOverlay.close();
            } finally {
                if (this.overlayFramebuffer != null) {
                    this.overlayFramebuffer.object.destroyBuffers();
                    this.overlayFramebuffer = null;
                }
            }
        }
    }

    private void initializeFramebuffers() {
        Minecraft client = Minecraft.getInstance();
        RenderTarget simpleFramebuffer = new TextureTarget("Overlay Target", client.getWindow().getWidth(), client.getWindow().getHeight(), true);
        this.overlayFramebuffer = new OverlayFramebuffer(simpleFramebuffer);
        this.guiScale = client.getWindow().getGuiScale();
        clearFramebuffer(simpleFramebuffer);
    }

    /** Called only when the host actually extracts HUD commands, including an empty HUD. */
    public void markGuiExtraction() {
        this.guiFrame.extracted();
    }

    private static void clearFramebuffer(RenderTarget target) {
        GpuTexture colorTexture = target.getColorTexture();
        if (colorTexture != null) {
            CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
            if (target.useDepth && target.getDepthTexture() != null) {
                encoder.clearColorAndDepthTextures(colorTexture, 0, target.getDepthTexture(), 1.0);
            } else {
                encoder.clearColorTexture(colorTexture, 0);
            }
        }
    }

    @NotNull
    public GuiRenderer getOverlayGuiRenderer(GuiRenderer copyFrom) {
        if (this.overlayGuiRenderer != null) {
            return this.overlayGuiRenderer;
        }
        try {
            GuiRendererAccessor access = (GuiRendererAccessor) copyFrom;
            List<?> pipRenderers = NEOFORGE
                ? List.of()
                : ((FabricGuiRendererAccessor) copyFrom).getPictureInPictureRenderers().values().stream().toList();
            Constructor<GuiRenderer> constructor = GuiRenderer.class.getConstructor(
                GuiRenderState.class,
                net.minecraft.client.renderer.MultiBufferSource.BufferSource.class,
                net.minecraft.client.renderer.SubmitNodeCollector.class,
                net.minecraft.client.renderer.feature.FeatureRenderDispatcher.class,
                List.class
            );
            this.overlayGuiRenderer = constructor.newInstance(
                this.overlayGuiState,
                access.getBufferSource(),
                access.getSubmitNodeCollector(),
                access.getFeatureRenderDispatcher(),
                pipRenderers
            );
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Unable to create StreamShield overlay GUI renderer", e);
        }
        return this.overlayGuiRenderer;
    }

    private static boolean detectNeoForge() {
        try {
            Class.forName("net.neoforged.neoforge.common.NeoForge");
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        }
    }

    public RenderTarget getGuiRenderTarget() {
        return this.framebufferOverridden && this.overlayFramebuffer != null
            ? this.overlayFramebuffer.object
            : Minecraft.getInstance().getMainRenderTarget();
    }

    public GuiGraphics getGuiGraphics() {
        return this.overlayGuiGraphics;
    }

    @NotNull
    public GuiGraphics getGuiGraphics(IOverlayComponent component, GuiGraphics original) {
        if (!component.isOverlayEnabled()) {
            return original;
        }
        // Obtaining a context (including a closed F3 overlay) is not an empty HUD update.
        // The actual HUD extraction tail signals those updates explicitly.
        if (component.isHidden()) {
            return DummyGuiGraphics.INSTANCE;
        }
        if (canHostRedirectedHud()) {
            return this.overlayGuiGraphics;
        }
        reportFallback();
        return LiveHiderConfig.get().hideHudWhenOverlayUnavailable ? DummyGuiGraphics.INSTANCE : original;
    }

    private boolean canHostRedirectedHud() {
        if (this.closed || !LiveHider.getIsInitialized() || this.overlayFramebuffer == null || this.overlayGuiGraphics == null) {
            return false;
        }
        if (this.guiFrame.canHostRedirectedHud(System.nanoTime())) {
            this.fallbackLogged = false;
            return true;
        }
        return false;
    }

    private void reportFallback() {
        if (this.fallbackLogged) return;
        this.fallbackLogged = true;
        long now = System.nanoTime();
        var window = Minecraft.getInstance().getWindow();
        var fbo = this.overlayFramebuffer == null ? null : this.overlayFramebuffer.object;
        LiveHider.LOGGER.warn(
            "StreamShield overlay cannot present (presentable={}, swapStalled={}, win={}x{}, fbo={}x{}); redirected HUD draws on the host target",
            this.guiFrame.canPresent(), this.guiFrame.isSwapStalled(now),
            window.getWidth(), window.getHeight(),
            fbo == null ? 0 : fbo.width, fbo == null ? 0 : fbo.height);
    }

    public void beginDraw() {
        if (this.overlayFramebuffer != null) {
            if (this.guiFrame.beginDraw()) clearFramebuffer(this.overlayFramebuffer.object);
            this.framebufferOverridden = true;
        }
    }

    public void endDraw() {
        if (this.overlayFramebuffer != null) {
            this.framebufferOverridden = false;
            this.guiFrame.endDraw();
        }
    }

    public void onResolutionChanged(Minecraft client) {
        int width = client.getWindow().getWidth(), height = client.getWindow().getHeight();
        double scale = client.getWindow().getGuiScale();
        if (this.overlayFramebuffer != null) {
            if (width <= 0 || height <= 0) {
                this.guiFrame.invalidate();
                return;
            }
            var target = this.overlayFramebuffer.object;
            boolean resized = target.width != width || target.height != height;
            // Fullscreen focus transitions can notify the same size. Keep the cached HUD intact.
            if (!resized && scale == guiScale) return;
            guiScale = scale;
            if (resized) {
                this.hitboxOverlay.resize(width, height);
                target.resize(width, height);
            }
            this.guiFrame.invalidate();
        }
    }

    private static void renderQuad(RenderTarget framebuffer) {
        if (framebuffer.getColorTexture() != null) {
            Minecraft minecraft = Minecraft.getInstance();
            int width = minecraft.getWindow().getWidth();
            int height = minecraft.getWindow().getHeight();
            if (width <= 0 || height <= 0) return;
            RenderPass renderPass = RenderSystem.getDevice()
                .createCommandEncoder()
                .createRenderPass(() -> "Overlay Screen", new OverlayScreenTextureView(width, height), OptionalInt.empty());
            try {
                // NeoForge's resource reload can omit a mod-added full-screen shader from its
                // initial compilation cache. Its built-in outline blit has the same screenquad /
                // InSampler contract and alpha compositing semantics, so use that stable path.
                renderPass.setPipeline(NEOFORGE
                    ? RenderPipelines.ENTITY_OUTLINE_BLIT
                    : OverlayPipelines.OVERLAY_COMPOSITE);
                RenderSystem.bindDefaultUniforms(renderPass);
                renderPass.bindTexture("InSampler", framebuffer.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
                renderPass.draw(0, 3);
            } catch (Throwable t) {
                if (renderPass != null) {
                    try {
                        renderPass.close();
                    } catch (Throwable close) {
                        t.addSuppressed(close);
                    }
                }
                throw t;
            }
            if (renderPass != null) {
                renderPass.close();
            }
        }
    }

    public void beginFrame() {
        this.hitboxOverlay.beginFrame();
        if (this.overlayFramebuffer != null) {
            Minecraft mc = Minecraft.getInstance();
            int w = mc.getWindow().getWidth(), h = mc.getWindow().getHeight();
            var target = this.overlayFramebuffer.object;
            if (w > 0 && h > 0 && (target.width != w || target.height != h
                    || mc.getWindow().getGuiScale() != this.guiScale)) {
                onResolutionChanged(mc);
            }
            GuiContext context = this.currentGuiContext();
            this.guiFrame.beginFrame(false);
            updateGuiContext(context);
            this.resetGuiExtraction();
        }
    }

    /** Cached HUD frames must reuse the last completed target rather than draw an empty one. */
    public boolean shouldRenderGui() {
        GuiContext context = this.currentGuiContext();
        updateGuiContext(context);
        return this.guiFrame.shouldRenderSteady(this.hasOverlayContent(), System.nanoTime());
    }

    private void updateGuiContext(GuiContext context) {
        if (context.equals(guiContext)) return;
        if (context.sameSurface(guiContext)) guiFrame.requestUpdate();
        else guiFrame.invalidate();
        guiContext = context;
    }

    private GuiContext currentGuiContext() {
        Minecraft minecraft = Minecraft.getInstance();
        return new GuiContext(minecraft.level, minecraft.screen, minecraft.getOverlay(),
            minecraft.options.hideGui, minecraft.options.keyPlayerList.isDown(),
            minecraft.getDebugOverlay().showDebugScreen(),
            livehider.client.PrivacyShield.active());
    }

    private boolean hasOverlayContent() {
        boolean[] present = {false};
        this.overlayGuiState.forEachElement(element -> present[0] = true, GuiRenderState.TraverseRange.ALL);
        this.overlayGuiState.forEachText(text -> present[0] = true);
        this.overlayGuiState.forEachItem(item -> present[0] = true);
        this.overlayGuiState.forEachPictureInPicture(picture -> present[0] = true);
        return present[0];
    }

    private void resetGuiExtraction() {
        Minecraft minecraft = Minecraft.getInstance();
        int mouseX = (int) minecraft.mouseHandler.getScaledXPos(minecraft.getWindow());
        int mouseY = (int) minecraft.mouseHandler.getScaledYPos(minecraft.getWindow());
        this.overlayGuiState.reset();
        this.overlayGuiGraphics = new GuiGraphics(minecraft, this.overlayGuiState, mouseX, mouseY);
    }

    public void renderFrame() {
        // Other windows/contexts can swap too (for example a client's embedded browser).
        if (this.closed || !LiveHider.getIsInitialized() || !RenderSystem.isOnRenderThread()
                || org.lwjgl.glfw.GLFW.glfwGetCurrentContext() != Minecraft.getInstance().getWindow().handle()) return;
        updateGuiContext(this.currentGuiContext());
        RenderTarget hitboxes = this.hitboxOverlay.takeFrame();
        if (hitboxes != null) renderQuad(hitboxes);
        if (this.overlayFramebuffer != null && this.guiFrame.canPresent()) {
            renderQuad(this.overlayFramebuffer.object);
            this.guiFrame.markPresented(System.nanoTime());
        }
    }

    private record GuiContext(Object level, Object screen, Object overlay, boolean hideGui, boolean playerList, boolean debug, boolean shield) {
        boolean sameSurface(GuiContext other) {
            return other != null && level == other.level && screen == other.screen && overlay == other.overlay
                && hideGui == other.hideGui && shield == other.shield;
        }
    }
}
