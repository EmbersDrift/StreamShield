package livehider.text;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.minecraft.network.chat.Component;

/**
 * Immutable name snapshot. A single matcher only visits the original input, so an alias that
 * happens to contain another known player's name is never anonymized a second time.
 */
final class NameReplacementTable {
    private final Map<String, String> replacements;
    private final Pattern allNames;
    private final Pattern selfName;
    private final Pattern otherNames;
    private final LiteralFastFilter allFilter;
    private final LiteralFastFilter selfFilter;
    private final LiteralFastFilter otherFilter;
    private final String ownName;

    NameReplacementTable(Map<String, String> replacements, String ownName) {
        Map<String, String> normalized = new HashMap<>();
        replacements.forEach((name, replacement) -> {
            if (name != null && !name.isEmpty() && replacement != null) {
                normalized.put(name.toLowerCase(Locale.ROOT), replacement);
            }
        });
        this.replacements = Map.copyOf(normalized);
        this.ownName = ownName == null ? null : ownName.toLowerCase(Locale.ROOT);
        ArrayList<String> names = new ArrayList<>(normalized.keySet());
        names.sort(Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder()));
        this.allNames = names.isEmpty() ? null : compileNames(names.stream().map(Pattern::quote).toList());
        this.allFilter = names.isEmpty() ? LiteralFastFilter.EMPTY : LiteralFastFilter.compile(names, false);
        boolean hasSelf = this.ownName != null && normalized.containsKey(this.ownName);
        this.selfName = hasSelf ? compileNames(java.util.List.of(Pattern.quote(this.ownName))) : null;
        this.selfFilter = hasSelf ? LiteralFastFilter.compile(java.util.List.of(this.ownName), false) : LiteralFastFilter.EMPTY;
        var others = names.stream().filter(name -> !name.equals(this.ownName)).toList();
        this.otherNames = others.isEmpty() ? null : compileNames(others.stream().map(Pattern::quote).toList());
        this.otherFilter = others.isEmpty() ? LiteralFastFilter.EMPTY : LiteralFastFilter.compile(others, false);
    }

    private static Pattern compileNames(java.util.List<String> quotedNames) {
        // Names are treated as literal substrings, including inside decorated server text.
        return Pattern.compile("((?:\u00a7[0-9a-fk-or])*)(" + String.join("|", quotedNames) + ")",
            Pattern.CASE_INSENSITIVE);
    }

    Pattern activePattern(boolean includeOtherPlayers, boolean includeSelf) {
        if (includeOtherPlayers) return includeSelf ? allNames : otherNames;
        return includeSelf ? selfName : null;
    }

    LiteralFastFilter activeFilter(boolean includeOtherPlayers, boolean includeSelf) {
        if (includeOtherPlayers) return includeSelf ? allFilter : otherFilter;
        return includeSelf ? selfFilter : LiteralFastFilter.EMPTY;
    }

    Component replaceComponent(Component source, boolean includeOtherPlayers, boolean includeSelf) {
        Pattern pattern = activePattern(includeOtherPlayers, includeSelf);
        if (source == null || pattern == null) return source;
        StyledScoreboardText styled = new StyledScoreboardText(source);
        if (!activeFilter(includeOtherPlayers, includeSelf).mightMatch(styled.plainView())) return source;
        return styled.replace(pattern, match ->
            match.group(1) + replacements.get(match.group(2).toLowerCase(Locale.ROOT)));
    }

    String replace(String text, boolean includeOtherPlayers) {
        return replace(text, includeOtherPlayers, true);
    }

    String replace(String text, boolean includeOtherPlayers, boolean includeSelf) {
        Pattern pattern = activePattern(includeOtherPlayers, includeSelf);
        if (text == null || text.isEmpty() || pattern == null) {
            return text;
        }
        if (!activeFilter(includeOtherPlayers, includeSelf).mightMatch(text)) {
            return text;
        }
        return pattern.matcher(text).replaceAll(match -> {
            String key = match.group(2).toLowerCase(Locale.ROOT);
            return Matcher.quoteReplacement(match.group(1) + replacements.get(key));
        });
    }

    String replaceExact(String text, boolean includeOtherPlayers) {
        return replaceExact(text, includeOtherPlayers, true);
    }

    String replaceExact(String text, boolean includeOtherPlayers, boolean includeSelf) {
        if (text == null) {
            return null;
        }
        String key = text.toLowerCase(Locale.ROOT);
        if (!includeSelf && key.equals(ownName)) return text;
        if (!includeOtherPlayers && !key.equals(ownName)) {
            return text;
        }
        return replacements.getOrDefault(key, text);
    }
}
