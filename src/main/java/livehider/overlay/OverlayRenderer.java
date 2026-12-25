package livehider.overlay;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import java.io.Closeable;
import java.util.List;
import java.util.Map;
import livehider.component.IOverlayComponent;
import livehider.LiveHider;
import livehider.LiveHiderConfig;
import livehider.mixin.accessor.GuiRendererAccessor;
import livehider.mixin.accessor.FabricGuiRendererAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.render.GuiRenderer;
import com.mojang.blaze3d.opengl.GlTexture;
import org.lwjgl.opengl.GL33C;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.jetbrains.annotations.NotNull;

/**
 * The 26.1 overlay renderer: extracts redirected HUD components into an off-screen
 * target, then composites it onto the screen at swap time so the player sees it but OBS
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
    private OverlayRegion guiRegion, nextGuiRegion;
    private GuiRenderState overlayGuiState = new GuiRenderState();
    private GuiRenderState queuedGuiState = new GuiRenderState();
    private boolean queuedGui;
    private long queuedAt, completedGuiDraws, nextGuiDraw;
    private int guiScale;
    private GuiGraphicsExtractor overlayGuiGraphics;
    private GuiRenderer overlayGuiRenderer;
    private final HitboxOverlay hitboxOverlay = new HitboxOverlay();
    private int compositeProgram;
    private int compositeVao;
    private int compositeSampler;
    private final OverlayBackend backend;
    private WindowOverlayPresenter windowPresenter;
    // Reused per swap: allocating scratch buffers on every frame is avoidable churn.
    private final java.nio.ByteBuffer colorMaskScratch = org.lwjgl.BufferUtils.createByteBuffer(4);
    private final int[] viewportScratch = new int[4];
    private boolean fallbackLogged;

    public HitboxOverlay getHitboxOverlay() { return this.hitboxOverlay; }

    public OverlayRenderer() {
        backend = OverlayBackend.select(RenderSystem.getDevice().getDeviceInfo().backendName());
        if (backend == OverlayBackend.UNSUPPORTED) throw new OverlayHookException("UNSUPPORTED_BACKEND");
        try {
            if (backend == OverlayBackend.OPENGL_SWAP) OverlayHook.init();
            else this.windowPresenter = new WindowOverlayPresenter();
            this.initializeFramebuffers();
            this.resetGuiExtraction();
            if (backend == OverlayBackend.OPENGL_SWAP) OverlayHook.subscribe(this.swapHandler);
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
                if (this.compositeProgram != 0) GL33C.glDeleteProgram(this.compositeProgram);
                if (this.compositeVao != 0) GL33C.glDeleteVertexArrays(this.compositeVao);
                if (this.compositeSampler != 0) GL33C.glDeleteSamplers(this.compositeSampler);
                if (this.windowPresenter != null) this.windowPresenter.close();
            }
        }
    }

    private void initializeFramebuffers() {
        Minecraft client = Minecraft.getInstance();
        RenderTarget simpleFramebuffer = new TextureTarget("Overlay Target", client.getWindow().getWidth(), client.getWindow().getHeight(), true, GpuFormat.RGBA8_UNORM);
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
                encoder.clearColorAndDepthTextures(colorTexture, new org.joml.Vector4f(0), target.getDepthTexture(), 1.0);
            } else {
                encoder.clearColorTexture(colorTexture, new org.joml.Vector4f(0));
            }
        }
    }

    @NotNull
    public GuiRenderer getOverlayGuiRenderer(GuiRenderer copyFrom) {
        if (this.overlayGuiRenderer != null) {
            ((GuiRendererAccessor) this.overlayGuiRenderer).liveHider$setRenderState(
                backend == OverlayBackend.VULKAN_WINDOW ? queuedGuiState : overlayGuiState);
            return this.overlayGuiRenderer;
        }
        try {
            // NeoForge 26.1 replaces vanilla's renderer list parameter with its own registration
            // records. Construct reflectively so the shared overlay code remains binary-compatible
            // with Fabric; PiP renderers are intentionally omitted on NeoForge because they are
            // unrelated to the HUD components StreamShield redirects.
            GuiRendererAccessor access = (GuiRendererAccessor) copyFrom;
            List<?> pipRenderers = NEOFORGE
                ? List.of()
                : ((FabricGuiRendererAccessor) copyFrom).getPictureInPictureRenderers().values().stream().toList();
            this.overlayGuiRenderer = new GuiRenderer(backend == OverlayBackend.VULKAN_WINDOW ? queuedGuiState : overlayGuiState,
                access.getFeatureRenderDispatcher(), (List) pipRenderers);
        } catch (RuntimeException e) {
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
            : Minecraft.getInstance().gameRenderer.mainRenderTarget();
    }

    public GuiGraphicsExtractor getGuiGraphics() {
        return this.overlayGuiGraphics;
    }

    public boolean hasOverlayContent() {
        return hasStateContent(this.overlayGuiState);
    }

    private static boolean hasStateContent(GuiRenderState state) {
        boolean[] present = {false};
        state.forEachElement(element -> present[0] = true, GuiRenderState.TraverseRange.ALL);
        state.forEachText(text -> present[0] = true);
        state.forEachItem(item -> present[0] = true);
        state.forEachPictureInPicture(picture -> present[0] = true);
        return present[0];
    }

    @NotNull
    public GuiGraphicsExtractor getGuiGraphics(IOverlayComponent component, GuiGraphicsExtractor original) {
        if (!component.isOverlayEnabled()) {
            return original;
        }
        // Merely requesting a context (e.g. the always-called, closed F3 overlay) is not
        // an empty HUD update. The actual HUD extraction tail signals those explicitly.
        if (component.isHidden()) {
            return DummyGuiGraphics.INSTANCE;
        }
        if (canHostRedirectedHud()) {
            return this.overlayGuiGraphics;
        }
        // Fail visible, never silent: a module drawn only into the private target disappears
        // completely when that target stops being composited.
        reportFallback();
        return LiveHiderConfig.get().hideHudWhenOverlayUnavailable ? DummyGuiGraphics.INSTANCE : original;
    }

    /**
     * True while drawing into the private target actually reaches the screen. The target is only
     * composited after a draw completes, so an overlay that has not finished a frame for a while
     * (resize, lost context, failed render, wedged frame state) must not swallow HUD elements.
     */
    private boolean canHostRedirectedHud() {
        if (closed || !LiveHider.getIsInitialized() || this.overlayFramebuffer == null || this.overlayGuiGraphics == null) {
            return false;
        }
        if (this.guiFrame.canHostRedirectedHud(System.nanoTime())) {
            fallbackLogged = false;
            return true;
        }
        return false;
    }

    private void reportFallback() {
        if (fallbackLogged) return;
        fallbackLogged = true;
        long now = System.nanoTime();
        var window = Minecraft.getInstance().getWindow();
        var fbo = this.overlayFramebuffer == null ? null : this.overlayFramebuffer.object;
        LiveHider.LOGGER.warn(
            "StreamShield overlay cannot present (backend={}, presentable={}, swapStalled={}, win={}x{}, fbo={}x{}); redirected HUD draws on the host target",
            this.backend, this.guiFrame.canPresent(), this.guiFrame.isSwapStalled(now),
            window.getWidth(), window.getHeight(),
            fbo == null ? 0 : fbo.width, fbo == null ? 0 : fbo.height);
    }

    public void beginDraw() {
        beginDraw(false);
    }

    public void beginDraw(boolean fullScreen) {
        if (this.overlayFramebuffer != null) {
            if (!fullScreen) completedGuiDraws++;
            boolean activeContent = fullScreen || hasStateContent(
                backend == OverlayBackend.VULKAN_WINDOW ? queuedGuiState : overlayGuiState);
            // An empty extraction must not wipe a frame that still holds real HUD content.
            boolean clear = this.guiFrame.beginDraw(activeContent, System.nanoTime());
            if (clear) {
                clearFramebuffer(this.overlayFramebuffer.object);
                guiRegion = nextGuiRegion;
            }
            if (fullScreen) guiRegion = OverlayRegion.full(overlayFramebuffer.object.width, overlayFramebuffer.object.height);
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
        int scale = client.getWindow().getGuiScale();
        if (this.overlayFramebuffer != null) {
            // Minimizing or Alt+Tabbing out of fullscreen reports 0x0; resizing a TextureTarget
            // to 0x0 throws RESIZE_FAILED or clamps it to 1x1. Defer until non-zero dimensions return.
            if (width <= 0 || height <= 0) {
                this.guiFrame.invalidate();
                queuedGuiState.reset(); queuedGui = false;
                if (this.windowPresenter != null) this.windowPresenter.invalidate();
                return;
            }
            var target = this.overlayFramebuffer.object;
            boolean resized = target.width != width || target.height != height;
            // Fullscreen focus/minimize transitions can notify an unchanged framebuffer size.
            // Reallocating here discards a cached HUD even though no new extraction is required.
            if (!resized && scale == guiScale) return;
            guiScale = scale;
            if (resized) {
                this.hitboxOverlay.resize(width, height);
                target.resize(width, height);
            }
            this.guiFrame.invalidate();
            queuedGuiState.reset(); queuedGui = false;
            if (this.windowPresenter != null) this.windowPresenter.invalidate();
        }
    }

    /** Composites up to two overlay targets in a single GL state save/restore block. */
    private void renderQuads(RenderTarget first, RenderTarget second) {
        GlTexture firstTex = first != null && first.getColorTexture() instanceof GlTexture t ? t : null;
        GlTexture secondTex = second != null && second.getColorTexture() instanceof GlTexture t ? t : null;
        if (firstTex == null && secondTex == null) return;
        var window = Minecraft.getInstance().getWindow();
        int winW = window.getWidth(), winH = window.getHeight();
        if (winW <= 0 || winH <= 0) return;
        int program = GL33C.glGetInteger(GL33C.GL_CURRENT_PROGRAM);
        ensureCompositeProgram();
        int vao = GL33C.glGetInteger(GL33C.GL_VERTEX_ARRAY_BINDING);
        int activeTexture = GL33C.glGetInteger(GL33C.GL_ACTIVE_TEXTURE);
        GL33C.glActiveTexture(GL33C.GL_TEXTURE0);
        int boundTexture = GL33C.glGetInteger(GL33C.GL_TEXTURE_BINDING_2D);
        int framebufferBinding = GL33C.glGetInteger(GL33C.GL_DRAW_FRAMEBUFFER_BINDING);
        int[] viewport = this.viewportScratch;
        GL33C.glGetIntegerv(GL33C.GL_VIEWPORT, viewport);
        boolean blend = GL33C.glIsEnabled(GL33C.GL_BLEND);
        boolean depth = GL33C.glIsEnabled(GL33C.GL_DEPTH_TEST);
        boolean scissor = GL33C.glIsEnabled(GL33C.GL_SCISSOR_TEST);
        boolean stencil = GL33C.glIsEnabled(GL33C.GL_STENCIL_TEST);
        int srcRgb = GL33C.glGetInteger(GL33C.GL_BLEND_SRC_RGB);
        int dstRgb = GL33C.glGetInteger(GL33C.GL_BLEND_DST_RGB);
        int srcAlpha = GL33C.glGetInteger(GL33C.GL_BLEND_SRC_ALPHA);
        int dstAlpha = GL33C.glGetInteger(GL33C.GL_BLEND_DST_ALPHA);
        int rgbEquation = GL33C.glGetInteger(GL33C.GL_BLEND_EQUATION_RGB);
        int alphaEquation = GL33C.glGetInteger(GL33C.GL_BLEND_EQUATION_ALPHA);
        int sampler = GL33C.glGetInteger(GL33C.GL_SAMPLER_BINDING);
        boolean cull = GL33C.glIsEnabled(GL33C.GL_CULL_FACE);
        boolean logicOp = GL33C.glIsEnabled(GL33C.GL_COLOR_LOGIC_OP);
        boolean rasterDiscard = GL33C.glIsEnabled(GL33C.GL_RASTERIZER_DISCARD);
        java.nio.ByteBuffer colorMask = this.colorMaskScratch;
        GL33C.glGetBooleanv(GL33C.GL_COLOR_WRITEMASK, colorMask);
        try {
            GL33C.glBindFramebuffer(GL33C.GL_DRAW_FRAMEBUFFER, 0);
            GL33C.glViewport(0, 0, winW, winH);
            GL33C.glDisable(GL33C.GL_DEPTH_TEST);
            GL33C.glDisable(GL33C.GL_SCISSOR_TEST);
            GL33C.glDisable(GL33C.GL_STENCIL_TEST);
            GL33C.glDisable(GL33C.GL_CULL_FACE);
            GL33C.glDisable(GL33C.GL_COLOR_LOGIC_OP);
            GL33C.glDisable(GL33C.GL_RASTERIZER_DISCARD);
            GL33C.glColorMask(true, true, true, true);
            GL33C.glBindSampler(0, this.compositeSampler);
            GL33C.glEnable(GL33C.GL_BLEND);
            GL33C.glBlendEquationSeparate(GL33C.GL_FUNC_ADD, GL33C.GL_FUNC_ADD);
            GL33C.glBlendFuncSeparate(GL33C.GL_SRC_ALPHA, GL33C.GL_ONE_MINUS_SRC_ALPHA,
                    GL33C.GL_ONE, GL33C.GL_ONE_MINUS_SRC_ALPHA);
            GL33C.glUseProgram(this.compositeProgram);
            GL33C.glBindVertexArray(this.compositeVao);
            if (firstTex != null) {
                GL33C.glBindTexture(GL33C.GL_TEXTURE_2D, firstTex.glId());
                GL33C.glDrawArrays(GL33C.GL_TRIANGLES, 0, 3);
            }
            if (secondTex != null) {
                GL33C.glBindTexture(GL33C.GL_TEXTURE_2D, secondTex.glId());
                GL33C.glDrawArrays(GL33C.GL_TRIANGLES, 0, 3);
            }
        } finally {
            GL33C.glBindTexture(GL33C.GL_TEXTURE_2D, boundTexture);
            GL33C.glBindSampler(0, sampler);
            GL33C.glActiveTexture(activeTexture);
            GL33C.glBindVertexArray(vao);
            GL33C.glUseProgram(program);
            GL33C.glBlendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha);
            GL33C.glBlendEquationSeparate(rgbEquation, alphaEquation);
            GL33C.glColorMask(colorMask.get(0) != 0, colorMask.get(1) != 0, colorMask.get(2) != 0, colorMask.get(3) != 0);
            if (cull) GL33C.glEnable(GL33C.GL_CULL_FACE);
            if (logicOp) GL33C.glEnable(GL33C.GL_COLOR_LOGIC_OP);
            if (rasterDiscard) GL33C.glEnable(GL33C.GL_RASTERIZER_DISCARD);
            if (!blend) GL33C.glDisable(GL33C.GL_BLEND);
            if (depth) GL33C.glEnable(GL33C.GL_DEPTH_TEST);
            if (scissor) GL33C.glEnable(GL33C.GL_SCISSOR_TEST);
            if (stencil) GL33C.glEnable(GL33C.GL_STENCIL_TEST);
            GL33C.glBindFramebuffer(GL33C.GL_DRAW_FRAMEBUFFER, framebufferBinding);
            GL33C.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        }
    }

    private void ensureCompositeProgram() {
        if (this.compositeProgram != 0) return;
        int vertex = compile(GL33C.GL_VERTEX_SHADER, "#version 330 core\n"
                + "out vec2 uv;\n"
                + "void main() { vec2 p=vec2((gl_VertexID<<1)&2,gl_VertexID&2); uv=p; gl_Position=vec4(p*2.0-1.0,0.0,1.0); }");
        int fragment = compile(GL33C.GL_FRAGMENT_SHADER, "#version 330 core\n"
                + "in vec2 uv; out vec4 color; uniform sampler2D tex;\n"
                + "void main() { color=texture(tex,uv); }");
        int linked = GL33C.glCreateProgram();
        GL33C.glAttachShader(linked, vertex);
        GL33C.glAttachShader(linked, fragment);
        GL33C.glLinkProgram(linked);
        GL33C.glDeleteShader(vertex);
        GL33C.glDeleteShader(fragment);
        if (GL33C.glGetProgrami(linked, GL33C.GL_LINK_STATUS) == 0) {
            String log = GL33C.glGetProgramInfoLog(linked);
            GL33C.glDeleteProgram(linked);
            throw new IllegalStateException("Overlay composite shader failed: " + log);
        }
        this.compositeProgram = linked;
        this.compositeVao = GL33C.glGenVertexArrays();
        this.compositeSampler = GL33C.glGenSamplers();
        GL33C.glSamplerParameteri(this.compositeSampler, GL33C.GL_TEXTURE_MIN_FILTER, GL33C.GL_NEAREST);
        GL33C.glSamplerParameteri(this.compositeSampler, GL33C.GL_TEXTURE_MAG_FILTER, GL33C.GL_NEAREST);
        GL33C.glSamplerParameteri(this.compositeSampler, GL33C.GL_TEXTURE_WRAP_S, GL33C.GL_CLAMP_TO_EDGE);
        GL33C.glSamplerParameteri(this.compositeSampler, GL33C.GL_TEXTURE_WRAP_T, GL33C.GL_CLAMP_TO_EDGE);
        GL33C.glUseProgram(linked);
        GL33C.glUniform1i(GL33C.glGetUniformLocation(linked, "tex"), 0);
        GL33C.glUseProgram(0);
    }

    private static int compile(int kind, String source) {
        int shader = GL33C.glCreateShader(kind);
        GL33C.glShaderSource(shader, source);
        GL33C.glCompileShader(shader);
        if (GL33C.glGetShaderi(shader, GL33C.GL_COMPILE_STATUS) == 0) {
            String log = GL33C.glGetShaderInfoLog(shader);
            GL33C.glDeleteShader(shader);
            throw new IllegalStateException("Overlay shader failed: " + log);
        }
        return shader;
    }

    public void beginFrame() {
        this.hitboxOverlay.beginFrame();
        if (this.overlayFramebuffer != null) {
            // Self-heal if a fullscreen/windowed toggle or minimize restore skipped resizeGui().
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
        boolean content = this.hasOverlayContent();
        long now = System.nanoTime();
        if (backend == OverlayBackend.OPENGL_SWAP) {
            return this.guiFrame.shouldRenderSteady(content, now);
        }
        boolean render = this.guiFrame.shouldRender(content, now);
        if (content) {
            // Keep only the newest complete CPU snapshot. A cached one-shot extraction must
            // survive intervening empty frames until the 60 Hz presenter can consume it.
            var spare = queuedGuiState;
            queuedGuiState = overlayGuiState;
            overlayGuiState = spare;
            queuedGui = true;
            queuedAt = now;
        } else if (render && (!queuedGui || now - queuedAt >= 50_000_000L)) {
            queuedGuiState.reset();
            queuedGui = true;
        }
        if (!queuedGui || now < nextGuiDraw || !windowPresenter.canAcceptGui(now)) return false;
        nextGuiRegion = guiBounds(queuedGuiState);
        queuedGui = false;
        nextGuiDraw = now + 16_666_667;
        return true;
    }

    private void updateGuiContext(GuiContext context) {
        if (context.equals(guiContext)) return;
        queuedGuiState.reset(); queuedGui = false;
        if (context.sameSurface(guiContext)) {
            // Keep the complete old TAB/chat snapshot until its replacement reaches Windows.
            guiFrame.requestUpdate();
            if (windowPresenter != null) windowPresenter.refresh();
        } else {
            guiFrame.invalidate();
            if (windowPresenter != null) windowPresenter.invalidate();
        }
        guiContext = context;
    }

    private OverlayRegion guiBounds(GuiRenderState state) {
        var bounds = new OverlayRegion.Bounds();
        java.util.function.Consumer<net.minecraft.client.renderer.state.gui.ScreenArea> include = area -> {
            var rectangle = area.bounds();
            if (rectangle == null) bounds.unknown();
            else bounds.include(rectangle.left(), rectangle.top(), rectangle.right(), rectangle.bottom());
        };
        state.forEachElement(include::accept, GuiRenderState.TraverseRange.ALL);
        state.forEachText(include::accept);
        // Item/PiP renderers can draw outside their nominal icon area. Preserve them conservatively.
        state.forEachItem(item -> bounds.unknown());
        state.forEachPictureInPicture(picture -> bounds.unknown());
        var window = Minecraft.getInstance().getWindow();
        return bounds.pixels(window.getWidth(), window.getHeight(), window.getGuiScale());
    }

    private GuiContext currentGuiContext() {
        Minecraft minecraft = Minecraft.getInstance();
        return new GuiContext(minecraft.level, minecraft.gui.screen(), minecraft.gui.overlay(),
            minecraft.gui.hud.isHidden(), minecraft.options.keyPlayerList.isDown(),
            minecraft.getDebugOverlay().showDebugScreen(),
            livehider.client.PrivacyShield.active());
    }

    private void resetGuiExtraction() {
        Minecraft minecraft = Minecraft.getInstance();
        int mouseX = (int) minecraft.mouseHandler.getScaledXPos(minecraft.getWindow());
        int mouseY = (int) minecraft.mouseHandler.getScaledYPos(minecraft.getWindow());
        this.overlayGuiState.reset();
        this.overlayGuiGraphics = new GuiGraphicsExtractor(minecraft, this.overlayGuiState, mouseX, mouseY);
    }

    public void renderFrame() {
        // Other windows/contexts can swap too (for example a client's embedded browser).
        if (this.closed || !LiveHider.getIsInitialized() || !RenderSystem.isOnRenderThread()) return;
        if (backend == OverlayBackend.OPENGL_SWAP
                && org.lwjgl.glfw.GLFW.glfwGetCurrentContext() != Minecraft.getInstance().getWindow().handle()) return;
        updateGuiContext(this.currentGuiContext());
        RenderTarget hitboxes = this.hitboxOverlay.takeFrame();
        if (backend == OverlayBackend.VULKAN_WINDOW) {
            GuiContext snapshot = this.currentGuiContext();
            boolean presentable = this.overlayFramebuffer != null && guiFrame.canPresent();
            boolean presentGui = presentable && guiRegion != null;
            windowPresenter.present(presentGui ? this.overlayFramebuffer.object : null, guiRegion, guiFrame.revision(), hitboxes,
                () -> !this.closed && LiveHider.getIsInitialized() && snapshot.equals(this.currentGuiContext()));
            if (presentable) this.guiFrame.markPresented(System.nanoTime());
            return;
        }
        RenderTarget guiTarget = this.overlayFramebuffer != null && this.guiFrame.canPresent()
                ? this.overlayFramebuffer.object : null;
        if (hitboxes != null || guiTarget != null) {
            renderQuads(hitboxes, guiTarget);
            if (guiTarget != null) this.guiFrame.markPresented(System.nanoTime());
        }
    }

    public void presentVulkanFrame() {
        if (backend != OverlayBackend.VULKAN_WINDOW) return;
        try {
            renderFrame();
        } catch (RuntimeException | LinkageError error) {
            if (windowPresenter != null) windowPresenter.invalidate();
            LiveHider.reportOverlayFailure("PRIVATE_WINDOW_FAILED");
        }
    }

    private record GuiContext(Object level, Object screen, Object overlay, boolean hideGui, boolean playerList, boolean debug, boolean shield) {
        boolean sameSurface(GuiContext other) {
            return other != null && level == other.level && screen == other.screen && overlay == other.overlay
                && hideGui == other.hideGui && shield == other.shield;
        }
    }
}
