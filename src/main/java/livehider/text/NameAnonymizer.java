package livehider.text;

import livehider.LiveHider;
import livehider.LiveHiderConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Maps real player names to anonymized {@code [Player]#nnn} names for a single session.
 * Names are stable within a session (keyed by UUID + session salt) and change each time the
 * world/server is joined. Used by {@link SafeText} to rewrite rendered text (stream safety).
 */
public final class NameAnonymizer {
    private static final Map<String, String> map = new HashMap<>();
    // Name tags and the TAB overlay request the same display component every render frame. Keep
    // their rewritten form per player instead of running the full text/regex pipeline every time.
    private static final Map<UUID, DisplayNameCacheEntry> displayNameCache = new HashMap<>();
    private static NameReplacementTable replacements = new NameReplacementTable(Map.of(), null);
    private static String ownName;
    private static long salt;
    private static boolean active;
    private static boolean revealInput;
    private static volatile long tableGeneration = 1L;

    private NameAnonymizer() {
    }

    static long cacheGeneration() {
        return tableGeneration;
    }

    public static void resetSession() {
        salt = new Random().nextLong();
        map.clear();
        displayNameCache.clear();
        replacements = new NameReplacementTable(Map.of(), null);
        ownName = null;
        active = true;
        revealInput = false;
        tableGeneration++;
    }

    /** Drop render-path display-name results after a configuration reload/save. */
    public static void invalidateDisplayNameCache() {
        displayNameCache.clear();
        map.clear();
        rebuildReplacements();
    }

    private static boolean isPolicyEnabled(LiveHiderConfig config, boolean isSelf) {
        return isSelf ? config.anonymizeSelfName : config.anonymizeNames;
    }

    /** Rebuild visible chat from original history after saving/reloading privacy settings. */
    public static void refreshChatDisplay() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) mc.execute(() -> {
            if (mc.gui != null) mc.gui.hud.getChat().rescaleChat();
        });
    }

    /** Register a player's real name so it can be anonymized everywhere it is rendered. */
    public static void register(String realName, UUID id) {
        LiveHiderConfig config = LiveHiderConfig.get();
        if (!active || realName == null || config == null) {
            return;
        }
        // Strip Minecraft § format codes so the key is the readable name; skip pure-format strings.
        String clean = LegacyFormatCodes.strip(realName);
        if (clean.isEmpty()) {
            return;
        }
        // Self-name mode has priority over global player anonymization on every text surface.
        // Keep its replacement in the same map used by chat, scoreboards and input fields, while
        // name tags/TAB additionally use applySelfMode for their null/display-component behavior.
        if (isOwnRealName(clean)) {
            ownName = clean;
            String replacement = config.anonymizeSelfName ? selfNameReplacement(config, clean, id) : null;
            String previous = replacement == null ? map.remove(clean) : map.put(clean, replacement);
            if (!Objects.equals(previous, replacement)) {
                displayNameCache.clear();
                rebuildReplacements();
            }
            return;
        }
        // Recompute on configuration refresh too; the salt keeps aliases stable within this session.
        String replacement = config.anonymizeNames ? anonymousReplacement(config, clean, id) : null;
        String previous = replacement == null ? map.remove(clean) : map.put(clean, replacement);
        if (!Objects.equals(previous, replacement)) {
            // A newly known player can appear inside another player's decorated nickname.
            displayNameCache.clear();
            rebuildReplacements();
        }
    }

    /** True when {@code name} is the local player's own real (profile) name. */
    private static boolean isOwnRealName(String name) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return false;
        }
        String own = mc.player != null ? mc.player.getGameProfile().name() : mc.getUser().getName();
        return own != null && own.equalsIgnoreCase(name);
    }

    /** Null means keep the real name; an empty string means hide it in text-only surfaces. */
    private static String selfNameReplacement(LiveHiderConfig config, String realName, UUID id) {
        if ("OWN".equalsIgnoreCase(config.selfNameMode)) {
            return null;
        }
        if ("HIDE".equalsIgnoreCase(config.selfNameMode)) {
            return "";
        }
        if ("CUSTOM".equalsIgnoreCase(config.selfNameMode)) {
            return config.selfCustomName != null ? config.selfCustomName : "";
        }
        return "RANDOM".equalsIgnoreCase(config.selfNameMode) ? anonymousReplacement(config, realName, id) : null;
    }

    private static String anonymousReplacement(LiveHiderConfig config, String name, UUID id) {
        int digits = Math.min(9, Math.max(1, config.nameDigits));
        long h = (id != null ? id.getLeastSignificantBits() : name.hashCode()) ^ salt;
        int modulo = (int) Math.pow(10, digits);
        long n = Math.floorMod(h, (long) modulo);
        String num = String.format("%0" + digits + "d", n);
        return config.nameTemplate + num;
    }

    private static void rebuildReplacements() {
        replacements = new NameReplacementTable(map, ownName);
        tableGeneration++;
    }

    public static boolean isActive() {
        LiveHiderConfig config = LiveHiderConfig.get();
        return active
            && config != null
            && !map.isEmpty()
            && (config.anonymizeNames || (config.anonymizeSelfName && hasSelfReplacement()));
    }

    public static void setRevealInput(boolean value) {
        revealInput = value;
    }

    public static boolean isRevealInput() {
        return revealInput;
    }

    /** Replace every known player name in a plain string (longest names first, word boundaries). */
    public static String applyToText(String text) {
        LiveHiderConfig config = LiveHiderConfig.get();
        return applyNames(text, config != null && config.anonymizeNames);
    }

    /**
     * Sanitizes chat input only for identities whose master switch is enabled.
     * This deliberately affects known player names only; generic redaction is not applied to text
     * that the player is about to send.
     */
    public static String applyToChatInput(String text) {
        LiveHiderConfig config = LiveHiderConfig.get();
        if (config == null || !config.sanitizeChatInput || !(config.anonymizeSelfName || config.anonymizeNames) || revealInput) return text;
        return applyNames(text, config.anonymizeNames);
    }

    private static boolean hasSelfReplacement() {
        return ownName != null && map.containsKey(ownName);
    }

    /** @param includeAllNames false restricts rewriting to the local player's configured replacement. */
    private static String applyNames(String text, boolean includeAllNames) {
        if (text == null || !active || map.isEmpty() || (!includeAllNames && !hasSelfReplacement())) {
            return text;
        }
        LiveHiderConfig config = LiveHiderConfig.get();
        if (config == null) return text;
        String result = replacements.replace(text, includeAllNames && config.anonymizeNames, config.anonymizeSelfName);
        if (config != null && config.debugLog && !result.equals(text)) {
            LiveHider.LOGGER.info("[LiveHider][name] Rewrote rendered text (content omitted)");
        }
        return result;
    }

    /**
     * Replace a string only when it <em>exactly</em> equals a known player name (whole line).
     * Retained for callers that explicitly need an exact match. Scoreboard rendering now
     * uses {@link #applyScoreboardToComponent(Component)} for embedded names as well.
     */
    public static String applyExact(String text) {
        if (text == null || !isActive()) {
            return text;
        }
        LiveHiderConfig config = LiveHiderConfig.get();
        // A self-name replacement keeps the anonymizer active even when global anonymization is
        // disabled. In that mode, exact scoreboard rows may rewrite the local player only.
        return config == null ? text : replacements.replaceExact(text, config.anonymizeNames, config.anonymizeSelfName);
    }

    /** Match every known name in the assembled scoreboard text, including across styled leaves. */
    public static Component applyScoreboardToComponent(Component source) {
        if (source == null || !isActive()) return source;
        LiveHiderConfig config = LiveHiderConfig.get();
        return replacements.replaceComponent(source, config.anonymizeNames, config.anonymizeSelfName);
    }

    static Pattern scoreboardProtectedNames() {
        if (!isActive()) return null;
        LiveHiderConfig config = LiveHiderConfig.get();
        return replacements.activePattern(config.anonymizeNames, config.anonymizeSelfName);
    }

    /**
     * Like {@link #applyExact(String)} but tolerant of Minecraft {@code §} format codes in the input:
     * we compare the format-stripped text against known names, but if it exactly matches we return
     * the anonymized name (dropping the colour codes). Used for whole-sidebar-row lines that carry
     * leading colour/style codes around the player name.
     */
    public static String applyExactStrip(String text) {
        if (text == null || !isActive()) {
            return text;
        }
        String stripped = LegacyFormatCodes.strip(text);
        LiveHiderConfig config = LiveHiderConfig.get();
        String result = config == null ? stripped : replacements.replaceExact(stripped, config.anonymizeNames, config.anonymizeSelfName);
        return result.equals(stripped) ? text : result;
    }

    /** (Re)populate the name map from the connection's online players and the world's player entities. */
    public static void refreshFromConnection() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            return;
        }
        register(mc.player.getGameProfile().name(), mc.player.getUUID());
        if (mc.player.connection != null) {
            Collection<PlayerInfo> players = mc.player.connection.getOnlinePlayers();
            for (PlayerInfo info : players) {
                register(info.getProfile().name(), info.getProfile().id());
            }
        }
        if (mc.level != null) {
            for (net.minecraft.world.entity.player.Player entity : mc.level.players()) {
                register(entity.getGameProfile().name(), entity.getUUID());
            }
        }
    }

    /**
     * Apply the self-name mode (HIDE / CUSTOM / RANDOM) to a nametag, or anonymize other
     * players' nametags. Returns null to hide the nametag entirely.
     */
    public static Component applySelfMode(Component name, boolean isSelf) {
        LiveHiderConfig config = LiveHiderConfig.get();
        if (config == null || !isPolicyEnabled(config, isSelf)) return name;
        if (!isSelf) {
            return SafeText.rewrite(name);
        }
        if ("HIDE".equalsIgnoreCase(config.selfNameMode)) {
            return null;
        }
        if ("CUSTOM".equalsIgnoreCase(config.selfNameMode)) {
            // Supports both § codes and & aliases while keeping ordinary Unicode/special
            // characters literal. Parsing happens once per display-name cache entry.
            return SafeText.parseLegacyFormatting(config.selfCustomName == null ? "" : config.selfCustomName);
        }
        if ("OWN".equalsIgnoreCase(config.selfNameMode)) {
            // Show the player's own real name unchanged (escape hatch to get back to normal).
            return name;
        }
        return SafeText.rewrite(name);
    }

    /**
     * Render-path variant for player name tags and TAB entries. The source display component is
     * normally stable between network updates, so caching here prevents a per-frame scan of every
     * known player name and the associated regex/string allocations.
     */
    public static Component applyPlayerDisplayName(Component name, UUID playerId, boolean isSelf) {
        if (name == null || playerId == null) {
            return name;
        }
        LiveHiderConfig config = LiveHiderConfig.get();
        if (config == null || !isPolicyEnabled(config, isSelf)) return name;
        DisplayNameCacheEntry cached = displayNameCache.get(playerId);
        if (cached != null && cached.isSelf == isSelf && (cached.source == name || cached.source.equals(name))) {
            return cached.result;
        }
        Component result = applySelfMode(name, isSelf);
        displayNameCache.put(playerId, new DisplayNameCacheEntry(name, isSelf, result));
        return result;
    }

    private record DisplayNameCacheEntry(Component source, boolean isSelf, Component result) {
    }

}
