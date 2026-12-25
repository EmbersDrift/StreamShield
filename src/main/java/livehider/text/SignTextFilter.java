package livehider.text;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.UnaryOperator;
import livehider.LiveHiderConfig;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.SignText;

/** Creates display-only copies; never changes block-entity data or the editor's text cache. */
public final class SignTextFilter {
    private static final int CACHE_LIMIT = 256;
    private static final IdentityHashMap<SignText, SignText> unfilteredCache = new IdentityHashMap<>(64);
    private static final IdentityHashMap<SignText, SignText> filteredCache = new IdentityHashMap<>(64);
    private static long cacheStamp = Long.MIN_VALUE;

    private SignTextFilter() {}

    public static SignText forDisplay(SignText text, boolean filtered) {
        LiveHiderConfig config = LiveHiderConfig.get();
        if (config == null || text == null) return text;
        boolean blank = config.hideSignText;
        boolean filter = config.filterSignText && Redactor.isActive();
        if (!blank && !filter) return text;
        long stamp = (Redactor.cacheGeneration() << 2) | (blank ? 1L : 0L) | (filter ? 2L : 0L);
        if (stamp != cacheStamp) {
            unfilteredCache.clear();
            filteredCache.clear();
            cacheStamp = stamp;
        }
        // Returning the same cached SignText instance across frames lets Minecraft's internal
        // SignText.renderMessages cache hit instead of re-splitting text on every frame.
        IdentityHashMap<SignText, SignText> cache = filtered ? filteredCache : unfilteredCache;
        SignText cached = cache.get(text);
        if (cached != null) return cached;
        SignText result = rewrite(text, filtered, blank, filter,
            component -> SafeText.rewriteNode(component, Redactor::applyToText));
        if (cache.size() >= CACHE_LIMIT) cache.clear();
        cache.put(text, result);
        return result;
    }

    static SignText rewrite(SignText text, boolean filtered, boolean blank, boolean filter,
                            UnaryOperator<Component> rewrite) {
        if (!blank && !filter) return text;
        List<Component> sourceList = text.getMessages(filtered);
        List<Component> messages = null;
        for (int line = 0; line < SignText.LINES; line++) {
            Component source = sourceList.get(line);
            Component replacement = blank ? Component.empty() : rewrite.apply(source);
            if (!replacement.equals(source)) {
                if (messages == null) messages = new ArrayList<>(sourceList);
                // Update only the display copy. Both lists use the selected filtering variant.
                messages.set(line, replacement);
            }
        }
        if (messages == null) return text;
        List<Component> immutable = List.copyOf(messages);
        return new SignText(immutable, immutable, text.getColor(), text.hasGlowingText());
    }
}
