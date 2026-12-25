package livehider.mixin.components;

import java.util.IdentityHashMap;
import livehider.LiveHiderConfig;
import livehider.text.NameAnonymizer;
import livehider.text.Redactor;
import livehider.text.SafeText;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Render-only hooks. No mutations to menus, book items, signing or editing inputs. */
@Mixin(GuiGraphicsExtractor.class)
public class PrivateScreenTextMixin {
    @Unique private static final IdentityHashMap<FormattedCharSequence, FormattedCharSequence> liveHider$bookCache = new IdentityHashMap<>(64);
    @Unique private static long liveHider$bookCacheStamp = Long.MIN_VALUE;

    @ModifyVariable(method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIIZ)V",
        at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private Component privateContainerTitle(Component text) {
        var config = LiveHiderConfig.get();
        if (config == null || !config.redactContainerTitles) return text;
        var screen = Minecraft.getInstance().gui.screen();
        return screen instanceof AbstractContainerScreen<?> && text == screen.getTitle() ? SafeText.rewrite(text) : text;
    }

    @ModifyVariable(method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)V",
        at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private FormattedCharSequence privateBookText(FormattedCharSequence text) {
        var config = LiveHiderConfig.get();
        if (config == null || !config.redactBooks || text == null
                || !(Minecraft.getInstance().gui.screen() instanceof BookViewScreen)
                || (!NameAnonymizer.isActive() && !Redactor.isActive())) {
            return text;
        }
        long stamp = Redactor.cacheGeneration();
        if (stamp != liveHider$bookCacheStamp) {
            liveHider$bookCache.clear();
            liveHider$bookCacheStamp = stamp;
        } else {
            FormattedCharSequence cached = liveHider$bookCache.get(text);
            if (cached != null) return cached;
        }
        var root = Component.empty();
        Style[] previous = {null};
        StringBuilder run = new StringBuilder();
        text.accept((index, style, cp) -> {
            if (previous[0] != null && !previous[0].equals(style)) {
                root.append(Component.literal(run.toString()).setStyle(previous[0])); run.setLength(0);
            }
            previous[0] = style; run.appendCodePoint(cp); return true;
        });
        if (previous[0] != null) root.append(Component.literal(run.toString()).setStyle(previous[0]));
        Component rewritten = SafeText.rewrite(root);
        FormattedCharSequence result = rewritten == root ? text : rewritten.getVisualOrderText();
        if (liveHider$bookCache.size() >= 128) liveHider$bookCache.clear();
        liveHider$bookCache.put(text, result);
        return result;
    }
}
