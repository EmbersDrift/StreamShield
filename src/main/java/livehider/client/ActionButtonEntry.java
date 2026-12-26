package livehider.client;

import me.shedaniel.clothconfig2.api.AbstractConfigListEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * A Cloth Config list entry styled to match vanilla two-column option rows:
 * label on the left, crisp vanilla {@link Button} aligned on the right.
 */
public class ActionButtonEntry extends AbstractConfigListEntry<Void> {
    private final Component buttonText;
    private final Runnable onClick;
    private final BooleanSupplier enabled;
    private Button button;
    private int lastLeft;
    private int lastTop;
    private int lastWidth;
    private int lastItemHeight;

    public ActionButtonEntry(Component fieldName, Component buttonText, Runnable onClick) {
        this(fieldName, buttonText, onClick, () -> true);
    }

    public ActionButtonEntry(Component fieldName, Component buttonText, Runnable onClick, BooleanSupplier enabled) {
        super(fieldName, false);
        this.buttonText = buttonText;
        this.onClick = onClick;
        this.enabled = enabled;
    }

    @Override
    public boolean isRequiresRestart() {
        return false;
    }

    @Override
    public void setRequiresRestart(boolean value) {
    }

    @Override
    public Component getFieldName() {
        return super.getFieldName();
    }

    @Override
    public Optional<Void> getDefaultValue() {
        return Optional.empty();
    }

    @Override
    public Void getValue() {
        return null;
    }

    private void syncButton(int left, int top, int width, int itemHeight) {
        int btnW = Math.min(150, Math.max(90, width / 2 - 6));
        int x = left + width - btnW;
        int y = top + (itemHeight - 20) / 2;
        if (button == null) {
            button = Button.builder(buttonText, b -> onClick.run()).bounds(x, y, btnW, 20).build();
        } else {
            button.setX(x);
            button.setY(y);
            button.setWidth(btnW);
        }
        button.active = enabled.getAsBoolean();
    }

    @Override
    public List<? extends net.minecraft.client.gui.components.events.GuiEventListener> children() {
        syncButton(lastLeft, lastTop, Math.max(180, lastWidth), Math.max(24, lastItemHeight));
        return java.util.Collections.singletonList(button);
    }

    @Override
    public List<? extends net.minecraft.client.gui.narration.NarratableEntry> narratables() {
        if (button == null) {
            children();
        }
        return java.util.Collections.singletonList(button);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int index, int top, int left, int width, int itemHeight, int mouseX, int mouseY, boolean hovered, float partialTicks) {
        lastLeft = left;
        lastTop = top;
        lastWidth = width;
        lastItemHeight = itemHeight;
        syncButton(left, top, width, itemHeight);

        var font = Minecraft.getInstance().font;
        int labelMaxW = Math.max(40, button.getX() - left - 8);
        int labelColor = button.active ? 0xFFFFFFFF : 0xFFA0A0A0;
        graphics.enableScissor(left, top, left + labelMaxW, top + itemHeight);
        try {
            graphics.text(font, getFieldName(), left, top + (itemHeight - 8) / 2, labelColor);
        } finally {
            graphics.disableScissor();
        }
        button.extractRenderState(graphics, mouseX, mouseY, partialTicks);
    }

    @Override
    public int getItemHeight() {
        return 24;
    }
}
