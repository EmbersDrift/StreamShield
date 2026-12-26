package livehider.client;

import livehider.text.ScoreboardKeyPreview;
import me.shedaniel.clothconfig2.api.AbstractConfigListEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import java.util.List;
import java.util.Optional;
import java.util.Objects;
import java.util.function.Supplier;

/** Fixed-size clipped preview inside a vanilla slot-styled frame: resource packs may define huge glyphs. */
final class ScoreboardPreviewEntry extends AbstractConfigListEntry<Void> {
    private final Supplier<String> key;
    private String lastKey;
    private Component preview;

    ScoreboardPreviewEntry(Supplier<String> key) {
        super(Component.translatable("live_hider.scoreboard.preview"), false);
        this.key = key;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int index, int top, int left,
            int width, int itemHeight, int mouseX, int mouseY, boolean hovered, float partialTicks) {
        String value = key.get();
        if (preview == null || !Objects.equals(value, lastKey)) {
            lastKey = value;
            preview = ScoreboardKeyPreview.create(value);
        }
        var font = Minecraft.getInstance().font;
        int right = left + Math.max(0, width);
        graphics.enableScissor(left, top, right, top + getItemHeight());
        try {
            graphics.text(font, getFieldName(), left + 2, top + 3, 0xFFAAAAAA);
            int boxLeft = left + 2;
            int boxTop = top + 16;
            int boxRight = Math.max(boxLeft + 4, right - 2);
            int boxBottom = top + 68;
            graphics.fill(boxLeft, boxTop, boxRight, boxBottom, 0x77000000);
            graphics.fill(boxLeft, boxTop, boxRight, boxTop + 1, 0xFF555555);
            graphics.fill(boxLeft, boxBottom - 1, boxRight, boxBottom, 0xFF555555);
            graphics.fill(boxLeft, boxTop, boxLeft + 1, boxBottom, 0xFF555555);
            graphics.fill(boxRight - 1, boxTop, boxRight, boxBottom, 0xFF555555);
            graphics.enableScissor(boxLeft + 2, boxTop + 2, boxRight - 2, boxBottom - 2);
            try {
                graphics.text(font, preview, boxLeft + 6, top + 37, 0xFFFFFFFF);
            } finally {
                graphics.disableScissor();
            }
        } finally {
            graphics.disableScissor();
        }
    }

    @Override public int getItemHeight() { return 72; }
    @Override public Void getValue() { return null; }
    @Override public Optional<Void> getDefaultValue() { return Optional.empty(); }
    @Override public List<? extends net.minecraft.client.gui.components.events.GuiEventListener> children() { return List.of(); }
    @Override public List<? extends net.minecraft.client.gui.narration.NarratableEntry> narratables() { return List.of(); }
}
