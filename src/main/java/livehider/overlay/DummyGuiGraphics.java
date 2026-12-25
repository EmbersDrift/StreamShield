package livehider.overlay;

import java.util.List;
import livehider.mixin.accessor.GuiGraphicsAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.model.Model.Simple;
import net.minecraft.client.model.object.banner.BannerFlagModel;
import net.minecraft.client.model.object.book.BookModel;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.MapRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.profiling.ResultField;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.entity.BannerPatternLayers;
import org.joml.Quaternionfc;
import org.joml.Vector3fc;

/**
 * A no-op GuiGraphicsExtractor used when a hidden component should draw nothing at all.
 * Ported from obs-overlay (MIT, author zziger).
 */
public class DummyGuiGraphics extends GuiGraphicsExtractor {
    public static final DummyGuiGraphics INSTANCE = new DummyGuiGraphics();

    private DummyGuiGraphics() {
        super(Minecraft.getInstance(), new GuiRenderState(), 0, 0);
    }

    @Override
    public void nextStratum() {
        ((GuiGraphicsAccessor) this).getGuiRenderState().reset();
    }

    @Override
    public void blurBeforeThisStratum() {
    }

    @Override
    public void fill(GuiPipeline pipeline, int minX, int minY, int maxX, int maxY, int color) {
    }

    @Override
    public void fillGradient(int minX, int minY, int maxX, int maxY, int colorFrom, int colorTo) {
    }

    @Override
    public void fill(GuiPipeline pipeline, TextureSetup textureSetup, int minX, int minY, int maxX, int maxY) {
    }

    @Override
    public void blitSprite(GuiPipeline pipeline, Identifier sprite, int x, int y, int width, int height, int color) {
    }

    @Override
    public void blitSprite(
        GuiPipeline pipeline, Identifier sprite, int textureWidth, int textureHeight, int u, int v, int x, int y, int width, int height, int color
    ) {
    }

    @Override
    public void blitSprite(GuiPipeline pipeline, TextureAtlasSprite sprite, int x, int y, int width, int height, int color) {
    }

    @Override
    public void blit(
        GuiPipeline pipeline,
        Identifier atlas,
        int x,
        int y,
        float u,
        float v,
        int width,
        int height,
        int uWidth,
        int vHeight,
        int textureWidth,
        int textureHeight,
        int color
    ) {
    }

    @Override
    public void text(Font font, FormattedCharSequence text, int x, int y, int color, boolean drawShadow) {
    }

    @Override
    public void map(MapRenderState renderState) {
    }

    @Override
    public void entity(
        EntityRenderState renderState, float scale, Vector3fc translation, Quaternionfc rotation, Quaternionfc overrideCameraAngle, int x0, int y0, int x1, int y1
    ) {
    }

    @Override
    public void skin(
        Simple playerModel, Identifier texture, float rotationX, float rotationY, float pivotY, float x0, int y0, int x1, int y1, int scale
    ) {
    }

    @Override
    public void book(BookModel bookModel, Identifier texture, float open, float flip, float x0, int y0, int x1, int y1, int scale) {
    }

    @Override
    public void bannerPattern(
        BannerFlagModel flag, DyeColor baseColor, BannerPatternLayers resultBannerPatterns, int x0, int y0, int x1, int y1
    ) {
    }

    @Override
    public void profilerChart(List<ResultField> chartData, int x0, int y0, int x1, int y1) {
    }
}
