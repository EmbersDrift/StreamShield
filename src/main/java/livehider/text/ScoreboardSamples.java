package livehider.text;

import java.util.*;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.FontDescription;

/** Bounded transient pre-rewrite samples for the rule assistant; never logged or persisted. */
public final class ScoreboardSamples {
    public record Sample(Component preview, String key) {}
    private static final int RECENT_RING_SIZE = 64;
    private static final LinkedHashMap<String, Sample> samples = new LinkedHashMap<>();
    /** Fast identity ring avoids synchronized locks, getString(), copy() and visit() on repeated frames. */
    private static final Component[] recentRefs = new Component[RECENT_RING_SIZE];
    private static final Set<Component> recentComponents = new HashSet<>(64);
    private static int recentCursor;

    private ScoreboardSamples() {}

    public static synchronized void clear() {
        samples.clear();
        Arrays.fill(recentRefs, null);
        recentComponents.clear();
        recentCursor = 0;
    }

    public static synchronized List<Sample> snapshot() { return List.copyOf(samples.values()); }

    public static void capture(Component original) {
        if (original == null) return;
        // Lock-free identity check on the render thread: scoreboard rows repeat identically hundreds of times/sec.
        for (int i = 0; i < RECENT_RING_SIZE; i++) {
            if (recentRefs[i] == original) return;
        }
        captureSlow(original);
    }

    private static synchronized void captureSlow(Component original) {
        if (recentComponents.contains(original)) {
            rememberRef(original);
            return;
        }
        String raw = original.getString();
        if (raw.length() > 2048) return;
        String visible = LegacyFormatCodes.strip(raw);
        if (!visible.isBlank()) add(new Sample(original.copy(), ScoreboardUnicodeKey.encode(visible)));
        int[] count = {0};
        original.visit((style, value) -> {
            if (++count[0] > 32) return Optional.of(true);
            String text = LegacyFormatCodes.strip(value);
            if (!text.isBlank() && text.length() <= 256 && style.getFont() instanceof FontDescription.Resource font) {
                add(new Sample(Component.literal(text).setStyle(style), ScoreboardUnicodeKey.encodeGlyph(font.id(), text)));
            }
            return Optional.empty();
        }, Boolean.TRUE, Style.EMPTY);
        if (recentComponents.size() >= 128) recentComponents.clear();
        recentComponents.add(original);
        rememberRef(original);
    }

    private static void rememberRef(Component original) {
        int idx = recentCursor;
        recentRefs[idx] = original;
        recentCursor = (idx + 1) & (RECENT_RING_SIZE - 1);
    }

    private static void add(Sample sample) {
        samples.put(sample.key(), sample);
        while (samples.size() > 32) samples.remove(samples.keySet().iterator().next());
    }
}
