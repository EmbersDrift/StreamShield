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
    private final GuiRenderState overlayGuiState = new GuiRenderState();
    private GuiGraphicsExtractor overlayGuiGraphics;
    private GuiRenderer overlayGuiRenderer;
    private final HitboxOverlay hitboxOverlay = new HitboxOverlay();
    private int compositeProgram;
    private int compositeVao;
    private final OverlayBackend backend;
    private WindowOverlayPresenter windowPresenter;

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
                if (this.windowPresenter != null) this.windowPresenter.close();
            }
        }
    }

    private void initializeFramebuffers() {
        Minecraft client = Minecraft.getInstance();
        RenderTarget simpleFramebuffer = new TextureTarget("Overlay Target", client.getWindow().getWidth(), client.getWindow().getHeight(), true, GpuFormat.RGBA8_UNORM);
        this.overlayFramebuffer = new OverlayFramebuffer(simpleFramebuffer);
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
            this.overlayGuiRenderer = new GuiRenderer(this.overlayGuiState,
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
        boolean[] present = {false};
        this.overlayGuiState.forEachElement(element -> present[0] = true, GuiRenderState.TraverseRange.ALL);
        this.overlayGuiState.forEachText(text -> present[0] = true);
        this.overlayGuiState.forEachItem(item -> present[0] = true);
        this.overlayGuiState.forEachPictureInPicture(picture -> present[0] = true);
        return present[0];
    }

    @NotNull
    public GuiGraphicsExtractor getGuiGraphics(IOverlayComponent component, GuiGraphicsExtractor original) {
        if (!component.isOverlayEnabled()) {
            return original;
        }
        this.markGuiExtraction();
        if (component.isHidden()) {
            return DummyGuiGraphics.INSTANCE;
        }
        GuiGraphicsExtractor guiGraphics = this.getGuiGraphics();
        return guiGraphics != null ? guiGraphics
            : LiveHiderConfig.get().hideHudWhenOverlayUnavailable ? DummyGuiGraphics.INSTANCE : original;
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
        this.hitboxOverlay.resize(client.getWindow().getWidth(), client.getWindow().getHeight());
        if (this.overlayFramebuffer != null) {
            this.overlayFramebuffer.object.resize(client.getWindow().getWidth(), client.getWindow().getHeight());
            this.guiFrame.invalidate();
            if (this.windowPresenter != null) this.windowPresenter.invalidate();
        }
    }

    private void renderQuad(RenderTarget framebuffer) {
        if (!(framebuffer.getColorTexture() instanceof GlTexture texture)) return;
        int program = GL33C.glGetInteger(GL33C.GL_CURRENT_PROGRAM);
        ensureCompositeProgram();
        int vao = GL33C.glGetInteger(GL33C.GL_VERTEX_ARRAY_BINDING);
        int activeTexture = GL33C.glGetInteger(GL33C.GL_ACTIVE_TEXTURE);
        GL33C.glActiveTexture(GL33C.GL_TEXTURE0);
        int boundTexture = GL33C.glGetInteger(GL33C.GL_TEXTURE_BINDING_2D);
        int framebufferBinding = GL33C.glGetInteger(GL33C.GL_DRAW_FRAMEBUFFER_BINDING);
        int[] viewport = new int[4];
        GL33C.glGetIntegerv(GL33C.GL_VIEWPORT, viewport);
        boolean blend = GL33C.glIsEnabled(GL33C.GL_BLEND);
        boolean depth = GL33C.glIsEnabled(GL33C.GL_DEPTH_TEST);
        boolean scissor = GL33C.glIsEnabled(GL33C.GL_SCISSOR_TEST);
        int srcRgb = GL33C.glGetInteger(GL33C.GL_BLEND_SRC_RGB);
        int dstRgb = GL33C.glGetInteger(GL33C.GL_BLEND_DST_RGB);
        int srcAlpha = GL33C.glGetInteger(GL33C.GL_BLEND_SRC_ALPHA);
        int dstAlpha = GL33C.glGetInteger(GL33C.GL_BLEND_DST_ALPHA);
        int rgbEquation = GL33C.glGetInteger(GL33C.GL_BLEND_EQUATION_RGB);
        int alphaEquation = GL33C.glGetInteger(GL33C.GL_BLEND_EQUATION_ALPHA);
        int sampler = GL33C.glGetInteger(GL33C.GL_SAMPLER_BINDING);
        boolean cull = GL33C.glIsEnabled(GL33C.GL_CULL_FACE);
        java.nio.ByteBuffer colorMask = org.lwjgl.BufferUtils.createByteBuffer(4);
        GL33C.glGetBooleanv(GL33C.GL_COLOR_WRITEMASK, colorMask);
        try {
            GL33C.glBindFramebuffer(GL33C.GL_DRAW_FRAMEBUFFER, 0);
            GL33C.glViewport(0, 0, Minecraft.getInstance().getWindow().getWidth(),
                    Minecraft.getInstance().getWindow().getHeight());
            GL33C.glDisable(GL33C.GL_DEPTH_TEST);
            GL33C.glDisable(GL33C.GL_SCISSOR_TEST);
            GL33C.glDisable(GL33C.GL_CULL_FACE);
            GL33C.glColorMask(true, true, true, true);
            GL33C.glBindSampler(0, 0);
            GL33C.glEnable(GL33C.GL_BLEND);
            GL33C.glBlendEquationSeparate(GL33C.GL_FUNC_ADD, GL33C.GL_FUNC_ADD);
            GL33C.glBlendFuncSeparate(GL33C.GL_SRC_ALPHA, GL33C.GL_ONE_MINUS_SRC_ALPHA,
                    GL33C.GL_ONE, GL33C.GL_ONE_MINUS_SRC_ALPHA);
            GL33C.glUseProgram(this.compositeProgram);
            GL33C.glBindVertexArray(this.compositeVao);
            GL33C.glBindTexture(GL33C.GL_TEXTURE_2D, texture.glId());
            GL33C.glDrawArrays(GL33C.GL_TRIANGLES, 0, 3);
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
            if (!blend) GL33C.glDisable(GL33C.GL_BLEND);
            if (depth) GL33C.glEnable(GL33C.GL_DEPTH_TEST);
            if (scissor) GL33C.glEnable(GL33C.GL_SCISSOR_TEST);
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
            GuiContext context = this.currentGuiContext();
            this.guiFrame.beginFrame(!context.equals(this.guiContext));
            if (!context.equals(this.guiContext) && this.windowPresenter != null) this.windowPresenter.invalidate();
            this.guiContext = context;
            this.resetGuiExtraction();
        }
    }

    /** Cached HUD frames must reuse the last completed target rather than draw an empty one. */
    public boolean shouldRenderGui() {
        GuiContext context = this.currentGuiContext();
        if (!context.equals(this.guiContext)) {
            this.guiFrame.invalidate();
            this.guiContext = context;
        }
        return this.guiFrame.needsRender() || this.hasOverlayContent();
    }

    private GuiContext currentGuiContext() {
        Minecraft minecraft = Minecraft.getInstance();
        return new GuiContext(minecraft.level, minecraft.gui.screen(), minecraft.gui.overlay(),
            minecraft.gui.hud.isHidden(), minecraft.options.keyPlayerList.isDown(),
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
        if (!this.currentGuiContext().equals(this.guiContext)) this.guiFrame.invalidate();
        RenderTarget hitboxes = this.hitboxOverlay.takeFrame();
        if (backend == OverlayBackend.VULKAN_WINDOW) {
            GuiContext snapshot = this.currentGuiContext();
            windowPresenter.present(this.overlayFramebuffer != null && guiFrame.canPresent()
                    ? this.overlayFramebuffer.object : null, guiFrame.revision(), hitboxes,
                () -> !this.closed && LiveHider.getIsInitialized() && snapshot.equals(this.currentGuiContext()));
            return;
        }
        if (hitboxes != null) renderQuad(hitboxes);
        if (this.overlayFramebuffer != null && this.guiFrame.canPresent()) {
            renderQuad(this.overlayFramebuffer.object);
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

    private record GuiContext(Object level, Object screen, Object overlay, boolean hideGui, boolean playerList, boolean shield) {
    }
}
