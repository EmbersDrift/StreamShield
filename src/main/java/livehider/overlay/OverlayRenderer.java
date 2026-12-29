package livehider.overlay;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.textures.GpuTexture;
import java.io.Closeable;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import livehider.LiveHider;
import livehider.LiveHiderConfig;
import livehider.component.IOverlayComponent;
import livehider.component.OverlayComponentRegistry;
import livehider.component.type.HUDOverlayComponent;
import livehider.mixin.accessor.FabricGuiRendererAccessor;
import livehider.mixin.accessor.GlTextureAccessor;
import livehider.mixin.accessor.GuiRendererAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.gui.ScreenArea;
import org.jetbrains.annotations.NotNull;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.sdl.SDLVideo;

/**
 * The 26.4 overlay renderer: extracts redirected HUD components into an off-screen target,
 * then composites it onto the screen at swap time (OpenGL) or presents disjoint dirty rectangles
 * via an owned, capture-excluded Windows layered window (Vulkan).
 */
public class OverlayRenderer implements Closeable {
    private static final boolean NEOFORGE = detectNeoForge();
    private static final Vector4f ZERO_CLEAR = new Vector4f(0);
    private final OverlayHook.Handler swapHandler = this::renderFrame;
    private boolean closed;
    private boolean framebufferOverridden = false;
    private OverlayFramebuffer overlayFramebuffer;
    private final OverlayGuiFrame guiFrame = new OverlayGuiFrame();

    // Inline GuiContext fields eliminate record allocations per frame.
    private boolean ctxInitialized;
    private Object ctxLevel, ctxScreen, ctxOverlay;
    private boolean ctxHideGui, ctxPlayerList, ctxDebug, ctxShield, ctxHudSuppressed;
    private long ctxVersion;

    private OverlayRegion guiRegion, nextGuiRegion;
    private OverlayRegion[] guiRegions = OverlayRegion.EMPTY;
    private OverlayRegion[] nextGuiRegions = OverlayRegion.EMPTY;
    private GuiRenderState overlayGuiState = new GuiRenderState();
    private GuiRenderState queuedGuiState = new GuiRenderState();
    private boolean queuedGui;
    private boolean hasNextGuiDraw;
    private long queuedAt, completedGuiDraws, nextGuiDraw;
    private boolean lastShouldRenderGui;
    private int guiScale;
    private GuiGraphicsExtractor overlayGuiGraphics;
    private GuiRenderer overlayGuiRenderer;
    private int compositeProgram;
    private int compositeVao;
    private int compositeSampler;
    private final OverlayBackend backend;
    private WindowOverlayPresenter windowPresenter;
    // Reused scratch objects: zero per-frame allocations on the swap/render hot path.
    private final java.nio.ByteBuffer colorMaskScratch = org.lwjgl.BufferUtils.createByteBuffer(4);
    private final int[] viewportScratch = new int[4];
    private final int[] scissorScratch = new int[4];
    private final OverlayRegion.Bounds boundsScratch = new OverlayRegion.Bounds();
    private final Consumer<ScreenArea> boundsCollector = area -> {
        var rectangle = area.bounds();
        if (rectangle == null) boundsScratch.unknown();
        else boundsScratch.include(rectangle.left(), rectangle.top(), rectangle.right(), rectangle.bottom());
    };
    private final Consumer<Object> unknownBoundsCollector = ignored -> boundsScratch.unknown();
    private boolean contentProbeFlag;
    private final Consumer<Object> contentProbe = ignored -> contentProbeFlag = true;
    private boolean fallbackLogged;

    public OverlayRenderer() {
        backend = OverlayBackend.select(RenderSystem.getDevice().getDeviceInfo().backendName());
        if (!backend.isOverlaySupported()) {
            throw new OverlayHookException("UNSUPPORTED_BACKEND");
        }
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

    private void initializeFramebuffers() {
        Minecraft client = Minecraft.getInstance();
        GpuTexture mainDepth = client.gameRenderer.mainRenderTarget().getDepthTexture();
        GpuFormat depthFormat = mainDepth != null ? mainDepth.getFormat() : null;
        RenderTarget simpleFramebuffer = new TextureTarget(
            "Overlay Target",
            client.getWindow().getWidth(),
            client.getWindow().getHeight(),
            GpuFormat.RGBA8_UNORM,
            depthFormat
        );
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
            if (target.hasDepth() && target.getDepthTexture() != null) {
                encoder.clearColorAndDepthTextures(colorTexture, ZERO_CLEAR, target.getDepthTexture(), 1.0);
            } else {
                encoder.clearColorTexture(colorTexture, ZERO_CLEAR);
            }
        }
    }

    @NotNull
    public GuiRenderer getOverlayGuiRenderer(GuiRenderer copyFrom) {
        GuiRenderState activeState = backend == OverlayBackend.VULKAN_WINDOW ? queuedGuiState : overlayGuiState;
        if (this.overlayGuiRenderer != null) {
            ((GuiRendererAccessor) this.overlayGuiRenderer).liveHider$setRenderState(activeState);
            return this.overlayGuiRenderer;
        }
        try {
            GuiRendererAccessor access = (GuiRendererAccessor) copyFrom;
            List<?> pipRenderers = NEOFORGE
                ? List.of()
                : ((FabricGuiRendererAccessor) copyFrom).getPictureInPictureRenderers().values().stream().toList();
            this.overlayGuiRenderer = new GuiRenderer(
                activeState,
                access.getFeatureRenderDispatcher(),
                (List) pipRenderers
            );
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

    /**
     * Returns true when a non-chat GUI screen (settings, inventory, pause, third-party mod UI)
     * is open AND is not itself managed by StreamShield's screen overlay or capture shield.
     * In this state pure HUD overlay components must pause so the OS-topmost private window
     * never obscures interactive UI controls or flickers over them.
     */
    static boolean isHudSuppressedByScreen(Screen screen, boolean shieldActive) {
        if (screen == null || shieldActive) return false;
        if (screen instanceof ChatScreen) return false;
        if (OverlayComponentRegistry.ignoredScreens.contains(screen.getClass())) return false;
        return !LiveHiderConfig.isScreenOverlayed(screen);
    }

    private static boolean isHudSuppressedByScreen(Minecraft mc) {
        return isHudSuppressedByScreen(mc.gui.screen(), livehider.client.PrivacyShield.active());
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

    private boolean hasStateContent(GuiRenderState state) {
        contentProbeFlag = false;
        state.forEachElement(contentProbe::accept, GuiRenderState.TraverseRange.ALL);
        if (contentProbeFlag) return true;
        state.forEachText(contentProbe::accept);
        if (contentProbeFlag) return true;
        state.forEachItem(contentProbe::accept);
        if (contentProbeFlag) return true;
        state.forEachPictureInPicture(contentProbe::accept);
        return contentProbeFlag;
    }

    @NotNull
    public GuiGraphicsExtractor getGuiGraphics(IOverlayComponent component, GuiGraphicsExtractor original) {
        if (!component.isOverlayEnabled()) {
            return original;
        }
        if (component.isHidden()) {
            return DummyGuiGraphics.INSTANCE;
        }
        // Fail-closed Z-order guard: when a non-chat, un-overlayed GUI screen is open, pause pure HUD
        // overlay submission so HUD elements neither leak to OBS nor float above interactive UI controls.
        if (component instanceof HUDOverlayComponent && isHudSuppressedByScreen(Minecraft.getInstance())) {
            return DummyGuiGraphics.INSTANCE;
        }
        if (canHostRedirectedHud()) {
            return this.overlayGuiGraphics;
        }
        reportFallback();
        return LiveHiderConfig.get().hideHudWhenOverlayUnavailable ? DummyGuiGraphics.INSTANCE : original;
    }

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
            boolean clear = this.guiFrame.beginDraw(activeContent, System.nanoTime());
            if (clear) {
                clearFramebuffer(this.overlayFramebuffer.object);
                guiRegion = nextGuiRegion;
                guiRegions = nextGuiRegions;
            }
            if (fullScreen) {
                guiRegion = OverlayRegion.full(overlayFramebuffer.object.width, overlayFramebuffer.object.height);
                guiRegions = new OverlayRegion[] { guiRegion };
            }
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
            if (width <= 0 || height <= 0) {
                this.guiFrame.invalidate();
                queuedGuiState.reset(); queuedGui = false;
                guiRegion = null; nextGuiRegion = null;
                guiRegions = OverlayRegion.EMPTY; nextGuiRegions = OverlayRegion.EMPTY;
                if (this.windowPresenter != null) this.windowPresenter.invalidateAndReleaseBuffers();
                return;
            }
            var target = this.overlayFramebuffer.object;
            boolean resized = target.width != width || target.height != height;
            if (!resized && scale == guiScale) return;
            guiScale = scale;
            if (resized) {
                target.resize(width, height);
            }
            this.guiFrame.invalidate();
            queuedGuiState.reset(); queuedGui = false;
            guiRegion = null; nextGuiRegion = null;
            guiRegions = OverlayRegion.EMPTY; nextGuiRegions = OverlayRegion.EMPTY;
            if (this.windowPresenter != null) this.windowPresenter.invalidateAndReleaseBuffers();
        }
    }

    /** Composites the private GUI overlay onto the screen with minimal GL state changes and scissor cropping. */
    private void renderQuad(RenderTarget target, OverlayRegion region) {
        if (!(target.getColorTexture() instanceof GlTextureAccessor tex)) return;
        var window = Minecraft.getInstance().getWindow();
        int winW = window.getWidth(), winH = window.getHeight();
        if (winW <= 0 || winH <= 0) return;

        int program = GL33C.glGetInteger(GL33C.GL_CURRENT_PROGRAM);
        ensureCompositeProgram();
        int vao = GL33C.glGetInteger(GL33C.GL_VERTEX_ARRAY_BINDING);
        int activeTexture = GL33C.glGetInteger(GL33C.GL_ACTIVE_TEXTURE);
        if (activeTexture != GL33C.GL_TEXTURE0) GL33C.glActiveTexture(GL33C.GL_TEXTURE0);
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

        boolean cropScissor = region != null && (region.x() > 0 || region.y() > 0
            || region.width() < winW || region.height() < winH);
        int[] savedScissor = null;
        if (cropScissor) {
            savedScissor = this.scissorScratch;
            GL33C.glGetIntegerv(GL33C.GL_SCISSOR_BOX, savedScissor);
        }

        boolean viewportChanged = viewport[0] != 0 || viewport[1] != 0 || viewport[2] != winW || viewport[3] != winH;
        boolean maskChanged = colorMask.get(0) == 0 || colorMask.get(1) == 0 || colorMask.get(2) == 0 || colorMask.get(3) == 0;
        boolean eqChanged = rgbEquation != GL33C.GL_FUNC_ADD || alphaEquation != GL33C.GL_FUNC_ADD;
        boolean funcChanged = srcRgb != GL33C.GL_SRC_ALPHA || dstRgb != GL33C.GL_ONE_MINUS_SRC_ALPHA
            || srcAlpha != GL33C.GL_ONE || dstAlpha != GL33C.GL_ONE_MINUS_SRC_ALPHA;

        try {
            if (framebufferBinding != 0) GL33C.glBindFramebuffer(GL33C.GL_DRAW_FRAMEBUFFER, 0);
            if (viewportChanged) GL33C.glViewport(0, 0, winW, winH);
            if (depth) GL33C.glDisable(GL33C.GL_DEPTH_TEST);
            if (cropScissor) {
                if (!scissor) GL33C.glEnable(GL33C.GL_SCISSOR_TEST);
                GL33C.glScissor(region.x(), winH - region.y() - region.height(), region.width(), region.height());
            } else if (scissor) {
                GL33C.glDisable(GL33C.GL_SCISSOR_TEST);
            }
            if (stencil) GL33C.glDisable(GL33C.GL_STENCIL_TEST);
            if (cull) GL33C.glDisable(GL33C.GL_CULL_FACE);
            if (logicOp) GL33C.glDisable(GL33C.GL_COLOR_LOGIC_OP);
            if (rasterDiscard) GL33C.glDisable(GL33C.GL_RASTERIZER_DISCARD);
            if (maskChanged) GL33C.glColorMask(true, true, true, true);
            if (sampler != this.compositeSampler) GL33C.glBindSampler(0, this.compositeSampler);
            if (!blend) GL33C.glEnable(GL33C.GL_BLEND);
            if (eqChanged) GL33C.glBlendEquationSeparate(GL33C.GL_FUNC_ADD, GL33C.GL_FUNC_ADD);
            if (funcChanged) GL33C.glBlendFuncSeparate(GL33C.GL_SRC_ALPHA, GL33C.GL_ONE_MINUS_SRC_ALPHA,
                    GL33C.GL_ONE, GL33C.GL_ONE_MINUS_SRC_ALPHA);
            if (program != this.compositeProgram) GL33C.glUseProgram(this.compositeProgram);
            if (vao != this.compositeVao) GL33C.glBindVertexArray(this.compositeVao);
            int glId = tex.liveHider$glId();
            if (boundTexture != glId) GL33C.glBindTexture(GL33C.GL_TEXTURE_2D, glId);
            GL33C.glDrawArrays(GL33C.GL_TRIANGLES, 0, 3);
        } finally {
            if (boundTexture != tex.liveHider$glId()) GL33C.glBindTexture(GL33C.GL_TEXTURE_2D, boundTexture);
            if (sampler != this.compositeSampler) GL33C.glBindSampler(0, sampler);
            if (activeTexture != GL33C.GL_TEXTURE0) GL33C.glActiveTexture(activeTexture);
            if (vao != this.compositeVao) GL33C.glBindVertexArray(vao);
            if (program != this.compositeProgram) GL33C.glUseProgram(program);
            if (funcChanged) GL33C.glBlendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha);
            if (eqChanged) GL33C.glBlendEquationSeparate(rgbEquation, alphaEquation);
            if (maskChanged) GL33C.glColorMask(colorMask.get(0) != 0, colorMask.get(1) != 0, colorMask.get(2) != 0, colorMask.get(3) != 0);
            if (cull) GL33C.glEnable(GL33C.GL_CULL_FACE);
            if (logicOp) GL33C.glEnable(GL33C.GL_COLOR_LOGIC_OP);
            if (rasterDiscard) GL33C.glEnable(GL33C.GL_RASTERIZER_DISCARD);
            if (!blend) GL33C.glDisable(GL33C.GL_BLEND);
            if (depth) GL33C.glEnable(GL33C.GL_DEPTH_TEST);
            if (cropScissor) {
                GL33C.glScissor(savedScissor[0], savedScissor[1], savedScissor[2], savedScissor[3]);
                if (!scissor) GL33C.glDisable(GL33C.GL_SCISSOR_TEST);
            } else if (scissor) {
                GL33C.glEnable(GL33C.GL_SCISSOR_TEST);
            }
            if (stencil) GL33C.glEnable(GL33C.GL_STENCIL_TEST);
            if (framebufferBinding != 0) GL33C.glBindFramebuffer(GL33C.GL_DRAW_FRAMEBUFFER, framebufferBinding);
            if (viewportChanged) GL33C.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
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
        if (this.overlayFramebuffer != null) {
            Minecraft mc = Minecraft.getInstance();
            int w = mc.getWindow().getWidth(), h = mc.getWindow().getHeight();
            var target = this.overlayFramebuffer.object;
            if (w > 0 && h > 0 && (target.width != w || target.height != h
                    || mc.getWindow().getGuiScale() != this.guiScale)) {
                onResolutionChanged(mc);
            }
            this.guiFrame.beginFrame(false);
            updateGuiContext(mc);
            this.resetGuiExtraction();
        }
    }

    /** Cached HUD frames must reuse the last completed target rather than draw an empty one. */
    public boolean shouldRenderGui() {
        Minecraft mc = Minecraft.getInstance();
        updateGuiContext(mc);
        if (ctxHudSuppressed) {
            if (lastShouldRenderGui || queuedGui || guiRegion != null) {
                queuedGuiState.reset();
                queuedGui = false;
                guiRegion = null;
                nextGuiRegion = null;
                guiRegions = OverlayRegion.EMPTY;
                nextGuiRegions = OverlayRegion.EMPTY;
                if (windowPresenter != null) windowPresenter.invalidate();
            }
            lastShouldRenderGui = false;
            return false;
        }

        boolean content = this.hasOverlayContent();
        long now = System.nanoTime();
        if (backend == OverlayBackend.OPENGL_SWAP) {
            if (!content && !this.guiFrame.holdsContent()) {
                // Empty-frame zero-overhead fast path: skip FBO clear and GuiRenderer draw completely.
                lastShouldRenderGui = false;
                return false;
            }
            if (!this.guiFrame.shouldRenderSteady(content, now)) {
                lastShouldRenderGui = false;
                return false;
            }
            nextGuiRegions = content ? guiMultiBounds(overlayGuiState) : OverlayRegion.EMPTY;
            nextGuiRegion = OverlayRegion.boundingBox(nextGuiRegions);
            lastShouldRenderGui = true;
            return true;
        }

        boolean render = this.guiFrame.shouldRender(content, now);
        if (content) {
            var spare = queuedGuiState;
            queuedGuiState = overlayGuiState;
            overlayGuiState = spare;
            queuedGui = true;
            queuedAt = now;
        } else if (render && (!queuedGui || (now - queuedAt) >= 50_000_000L)) {
            if (!this.guiFrame.holdsContent() && !queuedGui) {
                // Already empty & hidden: skip GPU clear, GuiRenderer draw, and readback completely.
                if (lastShouldRenderGui && windowPresenter != null) windowPresenter.invalidate();
                guiRegion = null;
                guiRegions = OverlayRegion.EMPTY;
                lastShouldRenderGui = false;
                return false;
            }
            queuedGuiState.reset();
            queuedGui = true;
        }
        if (!queuedGui || (hasNextGuiDraw && (now - nextGuiDraw) < 0L) || !windowPresenter.canAcceptGui(now)) {
            return false;
        }
        nextGuiRegions = guiMultiBounds(queuedGuiState);
        nextGuiRegion = OverlayRegion.boundingBox(nextGuiRegions);
        queuedGui = false;
        nextGuiDraw = now + 16_666_667L;
        hasNextGuiDraw = true;
        if (nextGuiRegions.length == 0) {
            // Transitioning from content -> empty: hide window without scheduling a wasted GPU readback.
            guiRegion = null;
            guiRegions = OverlayRegion.EMPTY;
            if (windowPresenter != null) windowPresenter.invalidate();
            this.guiFrame.invalidate();
            lastShouldRenderGui = false;
            return false;
        }
        lastShouldRenderGui = true;
        return true;
    }

    private void updateGuiContext(Minecraft minecraft) {
        Object level = minecraft.level;
        Screen screen = minecraft.gui.screen();
        Object overlay = minecraft.gui.overlay();
        boolean hideGui = minecraft.gui.hud.isHidden();
        boolean playerList = minecraft.options.keyPlayerList.isDown();
        boolean debug = minecraft.getDebugOverlay().showDebugScreen();
        boolean shield = livehider.client.PrivacyShield.active();
        boolean hudSuppressed = isHudSuppressedByScreen(screen, shield);
        if (ctxInitialized && level == ctxLevel && screen == ctxScreen && overlay == ctxOverlay
                && hideGui == ctxHideGui && playerList == ctxPlayerList && debug == ctxDebug
                && shield == ctxShield && hudSuppressed == ctxHudSuppressed) {
            return;
        }
        boolean sameSurface = ctxInitialized && level == ctxLevel && screen == ctxScreen
            && overlay == ctxOverlay && hideGui == ctxHideGui && shield == ctxShield
            && hudSuppressed == ctxHudSuppressed;
        ctxInitialized = true;
        ctxLevel = level;
        ctxScreen = screen;
        ctxOverlay = overlay;
        ctxHideGui = hideGui;
        ctxPlayerList = playerList;
        ctxDebug = debug;
        ctxShield = shield;
        ctxHudSuppressed = hudSuppressed;
        ctxVersion++;
        queuedGuiState.reset();
        queuedGui = false;
        if (sameSurface) {
            // Keep the complete old TAB/chat snapshot until its replacement reaches Windows.
            guiFrame.requestUpdate();
            if (windowPresenter != null) windowPresenter.refresh();
        } else {
            guiRegion = null;
            nextGuiRegion = null;
            guiRegions = OverlayRegion.EMPTY;
            nextGuiRegions = OverlayRegion.EMPTY;
            lastShouldRenderGui = false;
            guiFrame.invalidate();
            if (windowPresenter != null) windowPresenter.invalidate();
        }
    }

    private boolean matchesCurrentContext(long expectedVersion) {
        updateGuiContext(Minecraft.getInstance());
        return ctxVersion == expectedVersion && !ctxHudSuppressed;
    }

    private OverlayRegion[] guiMultiBounds(GuiRenderState state) {
        boundsScratch.reset();
        state.forEachElement(boundsCollector::accept, GuiRenderState.TraverseRange.ALL);
        state.forEachText(boundsCollector::accept);
        // Item/PiP renderers can draw outside their nominal icon area. Preserve them conservatively.
        state.forEachItem(unknownBoundsCollector::accept);
        state.forEachPictureInPicture(unknownBoundsCollector::accept);
        var window = Minecraft.getInstance().getWindow();
        return boundsScratch.regions(window.getWidth(), window.getHeight(), window.getGuiScale());
    }

    private void resetGuiExtraction() {
        Minecraft minecraft = Minecraft.getInstance();
        int mouseX = (int) minecraft.mouseHandler.getScaledXPos(minecraft.getWindow());
        int mouseY = (int) minecraft.mouseHandler.getScaledYPos(minecraft.getWindow());
        this.overlayGuiState.reset();
        this.overlayGuiGraphics = new GuiGraphicsExtractor(minecraft, this.overlayGuiState, mouseX, mouseY);
    }

    public void renderFrame() {
        if (this.closed || !LiveHider.getIsInitialized() || !RenderSystem.isOnRenderThread()) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (backend == OverlayBackend.OPENGL_SWAP
                && SDLVideo.SDL_GL_GetCurrentWindow() != minecraft.getWindow().handle()) return;
        updateGuiContext(minecraft);
        if (backend == OverlayBackend.VULKAN_WINDOW) {
            long snapshotVersion = ctxVersion;
            boolean presentable = !ctxHudSuppressed && this.overlayFramebuffer != null && guiFrame.canPresent();
            boolean presentGui = presentable && guiRegions.length > 0;
            windowPresenter.present(presentGui ? this.overlayFramebuffer.object : null, guiRegions, guiFrame.revision(),
                () -> !this.closed && LiveHider.getIsInitialized() && matchesCurrentContext(snapshotVersion));
            windowPresenter.presentDirect(LiveHider.directOverlayPainters(), ctxHudSuppressed);
            if (presentable) this.guiFrame.markPresented(System.nanoTime());
            return;
        }
        if (this.overlayFramebuffer != null && this.guiFrame.canPresent()) {
            if (!ctxHudSuppressed && this.guiFrame.holdsContent() && this.guiRegion != null) {
                renderQuad(this.overlayFramebuffer.object, this.guiRegion);
            }
            this.guiFrame.markPresented(System.nanoTime());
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
}
