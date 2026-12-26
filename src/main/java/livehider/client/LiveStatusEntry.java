package livehider.client;

import me.shedaniel.clothconfig2.api.AbstractConfigListEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;
import java.util.Optional;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** Read-only, wrapped status card styled in native Minecraft slate tones, refreshed every frame. */
final class LiveStatusEntry extends AbstractConfigListEntry<Void> {
    static final int ACCENT_INFO = 0xFF7FA6C9;
    static final int ACCENT_OK = 0xFF55FF55;
    static final int ACCENT_WARN = 0xFFFFFF55;
    static final int ACCENT_ERROR = 0xFFFF5555;

    private final Supplier<Component> text;
    private final IntSupplier accentColor;
    private Component lastText;
    private int lastWidth = 240;
    private List<FormattedCharSequence> lines = List.of();

    LiveStatusEntry(Component label, Supplier<Component> text) {
        this(label, text, () -> ACCENT_INFO);
    }

    LiveStatusEntry(Component label, Supplier<Component> text, IntSupplier accentColor) {
        super(label, false);
        this.text = text;
        this.accentColor = accentColor;
    }

    private void refresh(int width) {
        Component current = text.get();
        int wrapWidth = Math.max(40, width - 16);
        if (!current.equals(lastText) || wrapWidth != lastWidth) {
            lastText = current;
            lastWidth = wrapWidth;
            lines = Minecraft.getInstance().font.split(current, wrapWidth);
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int index, int top, int left,
            int width, int itemHeight, int mouseX, int mouseY, boolean hovered, float partialTicks) {
        refresh(width);
        if (lines.isEmpty()) {
            return;
        }
        int boxTop = top + 2;
        int boxBottom = top + itemHeight - 2;
        int boxRight = left + width;
        // Subtle vanilla-styled dark slate card with 1px border and left status stripe.
        graphics.fill(left, boxTop, boxRight, boxBottom, 0x55000000);
        graphics.fill(left, boxTop, boxRight, boxTop + 1, 0x44FFFFFF);
        graphics.fill(left, boxBottom - 1, boxRight, boxBottom, 0x44FFFFFF);
        graphics.fill(boxRight - 1, boxTop, boxRight, boxBottom, 0x44FFFFFF);
        graphics.fill(left, boxTop, left + 2, boxBottom, accentColor.getAsInt());

        int y = boxTop + 5;
        var font = Minecraft.getInstance().font;
        for (FormattedCharSequence line : lines) {
            graphics.text(font, line, left + 8, y, 0xFFFFFFFF);
            y += 12;
        }
    }

    @Override
    public int getItemHeight() {
        refresh(lastWidth + 16);
        if (lines.isEmpty()) {
            return 8;
        }
        return Math.max(24, lines.size() * 12 + 12);
    }

    @Override
    public Void getValue() { return null; }

    @Override
    public Optional<Void> getDefaultValue() { return Optional.empty(); }

    @Override
    public List<? extends net.minecraft.client.gui.components.events.GuiEventListener> children() {
        return List.of();
    }

    @Override
    public List<? extends net.minecraft.client.gui.narration.NarratableEntry> narratables() {
        return List.of();
    }
}
