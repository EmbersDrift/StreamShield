package livehider.client;

import livehider.LiveHider;
import livehider.LiveHiderConfig;
import livehider.ScoreboardRule;
import livehider.component.IOverlayComponent;
import livehider.component.OverlayComponentRegistry;
import livehider.text.NameAnonymizer;
import livehider.text.Redactor;
import livehider.text.SafeText;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import me.shedaniel.clothconfig2.api.ConfigScreen;
import me.shedaniel.clothconfig2.impl.builders.SubCategoryBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * In-game configuration screen built with Cloth Config in native Minecraft vanilla style.
 * Organized into 6 task-oriented tabs with common options expanded and advanced/debug tools collapsed.
 */
public final class LiveHiderConfigScreen {
    private static final String[] SELF_NAME_MODES = {"HIDE", "CUSTOM", "OWN", "RANDOM"};
    private static final String[] SKIN_MODES = {"ORIGINAL", "STEVE", "CUSTOM", "RANDOM"};
    private static final String[] SKIN_SOURCES = {"MOJANG", "LITTLESKIN", "ELYBY", "URL_TEMPLATE", "LOCAL_FOLDER"};
    private static final Set<String> PRIMARY_OVERLAY_IDS = Set.of(
        "debug_menu", "chat", "chat_bar", "player_list", "scoreboards"
    );

    private static Screen parentScreen;
    private static ConfigScreen activeConfigScreen;
    private static String preferredCategory = "overlay";

    private LiveHiderConfigScreen() {
    }

    private static Component t(String key) {
        return Component.translatable(key);
    }

    private static Component t(String key, Object... args) {
        return Component.translatable(key, args);
    }

    /** Recreate the config screen immediately while staying on the same tab. */
    private static void reopen(String categoryKey) {
        preferredCategory = categoryKey;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            mc.gui.setScreen(create(parentScreen));
        }
    }

    /**
     * Structural changes (rule add/delete/reorder, skin source switch) require rebuilding the screen.
     * Flush visible entries first so edits in other tabs are never lost.
     */
    private static void applyStructuralAction(String categoryKey, Runnable action) {
        if (activeConfigScreen != null) {
            activeConfigScreen.setSavingRunnable(() -> {});
            try {
                activeConfigScreen.saveAll(false);
            } finally {
                activeConfigScreen.setSavingRunnable(LiveHiderConfig::save);
            }
        }
        action.run();
        LiveHiderConfig.save();
        reopen(categoryKey);
    }

    /** True only for the live StreamShield Cloth Config page, not another mod's text field. */
    public static boolean isActiveConfigScreen(Screen screen) {
        return activeConfigScreen == screen;
    }

    private static void openPreflight() {
        if (activeConfigScreen != null) {
            activeConfigScreen.saveAll(false);
        }
        Minecraft.getInstance().gui.setScreen(LiveHiderPreflightScreen.create(create(parentScreen)));
    }

    private static void openPrivacyTools(String categoryKey) {
        preferredCategory = categoryKey;
        if (activeConfigScreen != null) {
            activeConfigScreen.saveAll(false);
        }
        Minecraft.getInstance().gui.setScreen(PrivacyToolsScreen.create(create(parentScreen)));
    }

    private static void confirmPresetTransfer(boolean export, AtomicReference<Component> status) {
        if (activeConfigScreen != null) {
            activeConfigScreen.saveAll(false);
        }
        Minecraft mc = Minecraft.getInstance();
        Screen returnTo = mc.gui.screen();
        mc.gui.setScreen(new ConfirmScreen(yes -> {
            if (yes) {
                try {
                    if (export) {
                        PrivacyPresets.exportPreset();
                    } else {
                        PrivacyPresets.importPreset();
                    }
                    status.set(t("live_hider.tools.transfer_ok"));
                    if (!export) {
                        preferredCategory = "shield";
                        mc.gui.setScreen(create(parentScreen));
                        return;
                    }
                } catch (Exception error) {
                    status.set(t("live_hider.tools.transfer_failed"));
                }
            }
            mc.gui.setScreen(returnTo);
        }, t(export ? "live_hider.tools.export" : "live_hider.tools.import"), t("live_hider.tools.transfer_warning")));
    }

    private static String lastSegment(String id) {
        int dot = id.lastIndexOf('.');
        return dot >= 0 ? id.substring(dot + 1) : id;
    }

    private static String normalizeChoice(String value, String[] choices, String fallback) {
        if (value != null) {
            for (String choice : choices) {
                if (choice.equalsIgnoreCase(value)) {
                    return choice;
                }
            }
        }
        return fallback;
    }

    private static Component enumLabel(String group, String value) {
        String key = "live_hider.enum." + group + "." + (value == null ? "" : value.toLowerCase(Locale.ROOT));
        return Component.translatable(key);
    }

    private static String truncate(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) return text == null ? "" : text;
        return text.substring(0, Math.max(1, maxLen - 1)) + "…";
    }

    private static Component ruleHeader(int oneBasedIndex, ScoreboardRule rule) {
        MutableComponent dot = Component.literal(rule.enabled ? "● " : "○ ")
            .withStyle(rule.enabled ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY);
        MutableComponent base = Component.translatable("live_hider.scoreboard.rule", oneBasedIndex)
            .withStyle(rule.enabled ? ChatFormatting.WHITE : ChatFormatting.GRAY);
        String key = rule.key == null ? "" : rule.key.trim();
        if (key.isEmpty()) {
            return dot.append(base).append(Component.literal(" "))
                .append(t("live_hider.scoreboard.rule_empty").copy().withStyle(ChatFormatting.YELLOW));
        }
        String rep = rule.replacement == null ? "" : rule.replacement;
        Component repPart = rep.isEmpty()
            ? t("live_hider.scoreboard.rule_hide").copy().withStyle(ChatFormatting.GRAY)
            : Component.literal(truncate(rep, 18)).withStyle(ChatFormatting.AQUA);
        return dot.append(base)
            .append(Component.literal("  ").withStyle(ChatFormatting.DARK_GRAY))
            .append(Component.literal(truncate(key, 22)).withStyle(ChatFormatting.GRAY))
            .append(Component.literal(" → ").withStyle(ChatFormatting.DARK_GRAY))
            .append(repPart);
    }

    public static Screen create(Screen parent) {
        PrivacyShield.protectConfiguration();
        parentScreen = parent;
        LiveHiderConfig config = LiveHiderConfig.get();
        ConfigBuilder builder = ConfigBuilder.create()
            .setParentScreen(parent)
            .setTitle(t("live_hider.title"))
            .transparentBackground();
        builder.setSavingRunnable(LiveHiderConfig::save);
        builder.setAfterInitConsumer(screen -> {
            if (screen instanceof ConfigScreen configScreen) {
                activeConfigScreen = configScreen;
            }
        });

        ConfigEntryBuilder e = builder.entryBuilder();

        // =========================================================================
        // Tab 1: OBS Overlay (signature feature, common switches expanded first)
        // =========================================================================
        ConfigCategory overlayCat = builder.getOrCreateCategory(t("live_hider.category.overlay"));
        overlayCat.addEntry(new LiveStatusEntry(
            t("live_hider.preflight.title"),
            LiveHiderPreflightScreen::compactStatusText,
            LiveHiderPreflightScreen::statusAccentColor));
        overlayCat.addEntry(e.startTextDescription(
            t("live_hider.overlay.short_desc").copy().withStyle(ChatFormatting.GRAY)).build());

        SubCategoryBuilder primaryHud = e.startSubCategory(t("live_hider.group.overlay_common"));
        primaryHud.setExpanded(true);
        SubCategoryBuilder moreHud = e.startSubCategory(t("live_hider.group.overlay_more"));
        moreHud.setExpanded(false);
        SubCategoryBuilder autoHideGroup = e.startSubCategory(t("live_hider.group.overlay_autohide"));
        autoHideGroup.setExpanded(false);

        for (IOverlayComponent comp : OverlayComponentRegistry.components) {
            String seg = lastSegment(comp.getId());
            String labelKey = "live_hider.overlay." + seg;
            var toggle = e.startBooleanToggle(t(labelKey), comp.isOverlayEnabled())
                .setDefaultValue(comp.isOverlayEnabledDefault())
                .setTooltip(t(labelKey + ".tooltip"))
                .setSaveConsumer(comp::setOverlayEnabled)
                .build();
            if (PRIMARY_OVERLAY_IDS.contains(seg)) {
                primaryHud.add(toggle);
            } else {
                moreHud.add(toggle);
            }
            if (comp.canAutoHide()) {
                autoHideGroup.add(e.startBooleanToggle(t(labelKey + ".autohide"), comp.isAutoHideEnabled())
                    .setDefaultValue(false)
                    .setTooltip(t(labelKey + ".autohide.tooltip"))
                    .setSaveConsumer(comp::setAutoHideEnabled)
                    .build());
            }
        }
        overlayCat.addEntry(primaryHud.build());
        overlayCat.addEntry(moreHud.build());

        SubCategoryBuilder overlayAdvanced = e.startSubCategory(t("live_hider.group.overlay_advanced"));
        overlayAdvanced.setExpanded(false);
        overlayAdvanced.add(e.startBooleanToggle(t("live_hider.overlay.hide_all_screens"), config.hideAllScreens)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.overlay.hide_all_screens.tooltip"))
            .setSaveConsumer(v -> config.hideAllScreens = v)
            .build());
        overlayAdvanced.add(e.startBooleanToggle(t("live_hider.overlay.hide_on_failure"), config.hideHudWhenOverlayUnavailable)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.overlay.hide_on_failure.tooltip"))
            .setSaveConsumer(v -> config.hideHudWhenOverlayUnavailable = v)
            .build());
        overlayAdvanced.add(autoHideGroup.build());
        overlayCat.addEntry(overlayAdvanced.build());

        // =========================================================================
        // Tab 2: Text & World (word redaction + items/containers + signs/books)
        // =========================================================================
        ConfigCategory textCat = builder.getOrCreateCategory(t("live_hider.category.text"));

        SubCategoryBuilder redactGroup = e.startSubCategory(t("live_hider.group.redact"));
        redactGroup.setExpanded(true);
        redactGroup.add(e.startBooleanToggle(t("live_hider.redact_enabled"), config.redactEnabled)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.redact_enabled.tooltip"))
            .setSaveConsumer(v -> config.redactEnabled = v)
            .build());
        redactGroup.add(e.startTextField(t("live_hider.redact_replacement"), config.redactReplacement)
            .setDefaultValue("***")
            .setTooltip(t("live_hider.redact_replacement.tooltip"))
            .setSaveConsumer(v -> config.redactReplacement = v)
            .build());
        redactGroup.add(e.startBooleanToggle(t("live_hider.auto_grab_server"), config.autoGrabServer)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.auto_grab_server.tooltip"))
            .setSaveConsumer(v -> config.autoGrabServer = v)
            .build());
        redactGroup.add(e.startBooleanToggle(t("live_hider.redact_preset"), config.redactPresetEnabled)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.redact_preset.tooltip"))
            .setSaveConsumer(v -> config.redactPresetEnabled = v)
            .build());
        redactGroup.add(e.startBooleanToggle(t("live_hider.redact_strict_preset"), config.redactStrictPresetEnabled)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.redact_strict_preset.tooltip"))
            .setSaveConsumer(v -> config.redactStrictPresetEnabled = v)
            .build());
        redactGroup.add(e.startStrList(t("live_hider.redact_words"), config.redactPatterns)
            .setDefaultValue(new ArrayList<>())
            .setTooltip(t("live_hider.redact_words.hint"))
            .setSaveConsumer(v -> {
                config.redactPatterns = new ArrayList<>(v);
                Redactor.setup();
            })
            .build());
        textCat.addEntry(redactGroup.build());

        SubCategoryBuilder itemsGroup = e.startSubCategory(t("live_hider.group.items_containers"));
        itemsGroup.setExpanded(false);
        itemsGroup.add(e.startBooleanToggle(t("live_hider.normalize_items"), config.normalizeItemNames)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.normalize_items.tooltip"))
            .setSaveConsumer(v -> config.normalizeItemNames = v)
            .build());
        itemsGroup.add(e.startBooleanToggle(t("live_hider.tools.tooltips"), config.redactItemTooltips)
            .setDefaultValue(false)
            .setSaveConsumer(v -> config.redactItemTooltips = v)
            .build());
        itemsGroup.add(e.startBooleanToggle(t("live_hider.tools.container_titles"), config.redactContainerTitles)
            .setDefaultValue(false)
            .setSaveConsumer(v -> config.redactContainerTitles = v)
            .build());
        textCat.addEntry(itemsGroup.build());

        SubCategoryBuilder worldGroup = e.startSubCategory(t("live_hider.group.signs_books"));
        worldGroup.setExpanded(false);
        worldGroup.add(e.startBooleanToggle(t("live_hider.sign_filter"), config.filterSignText)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.sign_filter.tooltip"))
            .setSaveConsumer(v -> config.filterSignText = v)
            .build());
        worldGroup.add(e.startBooleanToggle(t("live_hider.sign_blank"), config.hideSignText)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.sign_blank.tooltip"))
            .setSaveConsumer(v -> config.hideSignText = v)
            .build());
        worldGroup.add(e.startBooleanToggle(t("live_hider.tools.books"), config.redactBooks)
            .setDefaultValue(false)
            .setSaveConsumer(v -> config.redactBooks = v)
            .build());
        textCat.addEntry(worldGroup.build());

        // =========================================================================
        // Tab 3: Players & Skins (grouped cleanly into Self / Others / Skin Source)
        // =========================================================================
        ConfigCategory playersCat = builder.getOrCreateCategory(t("live_hider.category.players"));

        SubCategoryBuilder selfGroup = e.startSubCategory(t("live_hider.group.player_self"));
        selfGroup.setExpanded(true);
        selfGroup.add(e.startBooleanToggle(t("live_hider.anonymize_self_name"), config.anonymizeSelfName)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.anonymize_self_name.tooltip"))
            .setSaveConsumer(v -> config.anonymizeSelfName = v)
            .build());
        selfGroup.add(e.startSelector(t("live_hider.self_name_mode"), SELF_NAME_MODES,
                normalizeChoice(config.selfNameMode, SELF_NAME_MODES, "HIDE"))
            .setDefaultValue("HIDE")
            .setNameProvider(v -> enumLabel("self_name", v))
            .setTooltip(t("live_hider.self_name_mode.tooltip"))
            .setSaveConsumer(v -> config.selfNameMode = v)
            .build());
        var selfNameEntry = e.startTextField(t("live_hider.self_custom_name"), config.selfCustomName)
            .setDefaultValue("")
            .setTooltip(t("live_hider.self_custom_name.tooltip"))
            .setSaveConsumer(v -> config.selfCustomName = v)
            .build();
        for (var child : selfNameEntry.children()) {
            if (child instanceof EditBox editBox) {
                editBox.addFormatter((visible, offset) -> NameInputFormatter.format(editBox.getValue(), visible, offset));
            }
        }
        selfGroup.add(selfNameEntry);
        selfGroup.add(e.startSelector(t("live_hider.skin_self_mode"), SKIN_MODES,
                normalizeChoice(config.skinSelfMode, SKIN_MODES, "ORIGINAL"))
            .setDefaultValue("ORIGINAL")
            .setNameProvider(v -> enumLabel("skin_mode", v))
            .setTooltip(t("live_hider.skin_self_mode.tooltip"))
            .setSaveConsumer(v -> config.skinSelfMode = v)
            .build());
        playersCat.addEntry(selfGroup.build());

        SubCategoryBuilder othersGroup = e.startSubCategory(t("live_hider.group.player_others"));
        othersGroup.setExpanded(true);
        othersGroup.add(e.startBooleanToggle(t("live_hider.anonymize_names"), config.anonymizeNames)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.anonymize_names.tooltip"))
            .setSaveConsumer(v -> config.anonymizeNames = v)
            .build());
        var nameTemplateEntry = e.startTextField(t("live_hider.name_template"), config.nameTemplate)
            .setDefaultValue("[Player]#")
            .setTooltip(t("live_hider.name_template.tooltip"))
            .setSaveConsumer(v -> config.nameTemplate = v)
            .build();
        for (var child : nameTemplateEntry.children()) {
            if (child instanceof EditBox editBox) {
                editBox.addFormatter((visible, offset) -> NameInputFormatter.format(editBox.getValue(), visible, offset));
            }
        }
        othersGroup.add(nameTemplateEntry);
        othersGroup.add(e.startIntField(t("live_hider.name_digits"), config.nameDigits)
            .setDefaultValue(4)
            .setTooltip(t("live_hider.name_digits.tooltip"))
            .setSaveConsumer(v -> config.nameDigits = v)
            .build());
        othersGroup.add(e.startBooleanToggle(t("live_hider.sanitize_chat"), config.sanitizeChatInput)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.sanitize_chat.tooltip"))
            .setSaveConsumer(v -> config.sanitizeChatInput = v)
            .build());
        othersGroup.add(e.startSelector(t("live_hider.skin_other_mode"), SKIN_MODES,
                normalizeChoice(config.skinOtherMode, SKIN_MODES, "ORIGINAL"))
            .setDefaultValue("ORIGINAL")
            .setNameProvider(v -> enumLabel("skin_mode", v))
            .setTooltip(t("live_hider.skin_other_mode.tooltip"))
            .setSaveConsumer(v -> config.skinOtherMode = v)
            .build());
        playersCat.addEntry(othersGroup.build());

        SubCategoryBuilder skinSourceGroup = e.startSubCategory(t("live_hider.group.skin_source"));
        skinSourceGroup.setExpanded(false);
        String activeSource = normalizeChoice(config.skinSource, SKIN_SOURCES, "MOJANG");
        skinSourceGroup.add(e.startSelector(t("live_hider.skin_source"), SKIN_SOURCES, activeSource)
            .setDefaultValue("MOJANG")
            .setNameProvider(v -> enumLabel("skin_source", v))
            .setTooltip(t("live_hider.skin_source.tooltip"))
            .setSaveConsumer(v -> config.skinSource = v)
            .build());
        skinSourceGroup.add(new ActionButtonEntry(t("live_hider.skin.refresh"), t("live_hider.action.apply_refresh"),
            () -> applyStructuralAction("players", () -> {})));
        skinSourceGroup.add(e.startTextField(t("live_hider.skin_custom"), config.skinCustomSkin)
            .setDefaultValue("")
            .setTooltip(t("live_hider.skin_custom.tooltip"))
            .setSaveConsumer(v -> config.skinCustomSkin = v)
            .build());
        if ("URL_TEMPLATE".equalsIgnoreCase(activeSource)) {
            skinSourceGroup.add(e.startTextField(t("live_hider.skin_url_template"), config.skinUrlTemplate)
                .setDefaultValue("")
                .setTooltip(t("live_hider.skin_url_template.tooltip"))
                .setSaveConsumer(v -> config.skinUrlTemplate = v)
                .build());
        } else if ("LOCAL_FOLDER".equalsIgnoreCase(activeSource)) {
            skinSourceGroup.add(e.startTextField(t("live_hider.skin_local_folder"), config.skinLocalFolder)
                .setDefaultValue("")
                .setTooltip(t("live_hider.skin_local_folder.tooltip"))
                .setSaveConsumer(v -> config.skinLocalFolder = v)
                .build());
            int localSkinCount = livehider.skin.LocalSkinLookup.listPngFiles(config.skinLocalFolder).size();
            skinSourceGroup.add(new LiveStatusEntry(t("live_hider.skin_local_folder"),
                () -> t("live_hider.skin.local_status", localSkinCount),
                () -> localSkinCount > 0 ? LiveStatusEntry.ACCENT_OK : LiveStatusEntry.ACCENT_WARN));
        } else {
            skinSourceGroup.add(e.startStrList(t("live_hider.skin_pool"), config.skinRandomPool)
                .setDefaultValue(new ArrayList<>())
                .setTooltip(t("live_hider.skin_pool.tooltip"))
                .setSaveConsumer(v -> config.skinRandomPool = new ArrayList<>(v))
                .build());
            skinSourceGroup.add(new LiveStatusEntry(t("live_hider.skin_pool"),
                () -> t("live_hider.skin.pool_status", config.skinRandomPool.size())));
        }
        playersCat.addEntry(skinSourceGroup.build());

        // =========================================================================
        // Tab 4: Scoreboard Rules (closed loop: toggle + sample assistant + rules)
        // =========================================================================
        ConfigCategory scoreboard = builder.getOrCreateCategory(t("live_hider.category.scoreboard"));
        scoreboard.addEntry(e.startBooleanToggle(t("live_hider.scoreboard.enabled_group"), config.scoreboardEnabled)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.scoreboard.enabled_group.tooltip"))
            .setSaveConsumer(v -> config.scoreboardEnabled = v)
            .build());
        scoreboard.addEntry(new ActionButtonEntry(
            t("live_hider.tools.assistant"),
            t("live_hider.action.open"),
            () -> openPrivacyTools("scoreboard")));
        scoreboard.addEntry(e.startTextDescription(
            t("live_hider.scoreboard.short_desc").copy().withStyle(ChatFormatting.GRAY)).build());

        for (int i = 0; i < config.scoreboardRules.size(); i++) {
            ScoreboardRule rule = config.scoreboardRules.get(i);
            final int idx = i;
            SubCategoryBuilder sub = e.startSubCategory(ruleHeader(i + 1, rule));
            sub.setExpanded(false);
            sub.add(e.startBooleanToggle(t("live_hider.scoreboard.enabled"), rule.enabled)
                .setDefaultValue(true)
                .setTooltip(t("live_hider.scoreboard.enabled.tooltip"))
                .setSaveConsumer(v -> config.scoreboardRules.get(idx).enabled = v)
                .build());
            var keyEntry = e.startTextField(t("live_hider.scoreboard.key"), rule.key)
                .setDefaultValue("")
                .setTooltip(t("live_hider.scoreboard.key.tooltip"))
                .setSaveConsumer(v -> config.scoreboardRules.get(idx).key = v)
                .build();
            for (var child : keyEntry.children()) {
                if (child instanceof EditBox editBox) {
                    editBox.setMaxLength(Math.max(32768, rule.key.length()));
                }
            }
            keyEntry.setValue(rule.key);
            sub.add(keyEntry);
            sub.add(new ScoreboardPreviewEntry(keyEntry::getValue));
            sub.add(e.startTextField(t("live_hider.scoreboard.replacement"), rule.replacement)
                .setDefaultValue("")
                .setTooltip(t("live_hider.scoreboard.replacement.tooltip"))
                .setSaveConsumer(v -> config.scoreboardRules.get(idx).replacement = v)
                .build());
            sub.add(new ActionButtonEntry(
                t("live_hider.scoreboard.move_up"),
                t("live_hider.scoreboard.move_up"),
                () -> applyStructuralAction("scoreboard", () -> {
                    if (idx > 0 && idx < config.scoreboardRules.size()) {
                        Collections.swap(config.scoreboardRules, idx, idx - 1);
                    }
                }),
                () -> idx > 0));
            sub.add(new ActionButtonEntry(
                t("live_hider.scoreboard.move_down"),
                t("live_hider.scoreboard.move_down"),
                () -> applyStructuralAction("scoreboard", () -> {
                    if (idx >= 0 && idx < config.scoreboardRules.size() - 1) {
                        Collections.swap(config.scoreboardRules, idx, idx + 1);
                    }
                }),
                () -> idx < config.scoreboardRules.size() - 1));
            sub.add(new ActionButtonEntry(
                t("live_hider.scoreboard.delete_rule"),
                t("live_hider.scoreboard.delete_rule"),
                () -> applyStructuralAction("scoreboard", () -> {
                    if (idx < config.scoreboardRules.size()) {
                        config.scoreboardRules.remove(idx);
                    }
                })));
            scoreboard.addEntry(sub.build());
        }
        scoreboard.addEntry(new ActionButtonEntry(
            t("live_hider.scoreboard.add_rule"),
            t("live_hider.action.add"),
            () -> applyStructuralAction("scoreboard", () -> config.scoreboardRules.add(new ScoreboardRule(true, "", "")))));

        // =========================================================================
        // Tab 5: Shield & Presets (session shield + per-server profiles + transfer)
        // =========================================================================
        ConfigCategory shieldCat = builder.getOrCreateCategory(t("live_hider.category.shield"));

        SubCategoryBuilder shieldGroup = e.startSubCategory(t("live_hider.group.shield"));
        shieldGroup.setExpanded(true);
        shieldGroup.add(e.startBooleanToggle(t("live_hider.shield.enabled"), config.protectConfigUi)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.shield.hint"))
            .setSaveConsumer(v -> {
                config.protectConfigUi = v;
                if (v) PrivacyShield.protectConfiguration();
            })
            .build());
        shieldGroup.add(new ActionButtonEntry(
            t("live_hider.shield.resume"),
            t("live_hider.action.resume"),
            () -> {
                if (activeConfigScreen != null) activeConfigScreen.saveAll(false);
                PrivacyShield.confirmResume();
            },
            PrivacyShield::active));
        shieldCat.addEntry(shieldGroup.build());

        SubCategoryBuilder presetsGroup = e.startSubCategory(t("live_hider.group.presets"));
        presetsGroup.setExpanded(true);
        presetsGroup.add(e.startBooleanToggle(t("live_hider.tools.server_profiles"), config.serverProfiles)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.tools.server_profiles_hint"))
            .setSaveConsumer(v -> config.serverProfiles = v)
            .build());
        presetsGroup.add(new LiveStatusEntry(
            t("live_hider.tools.profile_status"),
            () -> t(PrivacyPresets.hasFailure()
                ? "live_hider.tools.profile_failed"
                : PrivacyPresets.isServerActive() ? "live_hider.tools.profile_active" : "live_hider.tools.profile_global"),
            () -> PrivacyPresets.hasFailure()
                ? LiveStatusEntry.ACCENT_ERROR
                : PrivacyPresets.isServerActive() ? LiveStatusEntry.ACCENT_OK : LiveStatusEntry.ACCENT_INFO));
        presetsGroup.add(new ActionButtonEntry(
            t("live_hider.tools.profile_retry"),
            t("live_hider.action.retry"),
            PrivacyPresets::retrySwitch,
            PrivacyPresets::hasFailure));
        AtomicReference<Component> transferStatus = new AtomicReference<>(Component.empty());
        presetsGroup.add(new ActionButtonEntry(
            t("live_hider.tools.export"),
            t("live_hider.action.export"),
            () -> confirmPresetTransfer(true, transferStatus)));
        presetsGroup.add(new ActionButtonEntry(
            t("live_hider.tools.import"),
            t("live_hider.action.import"),
            () -> confirmPresetTransfer(false, transferStatus)));
        presetsGroup.add(new LiveStatusEntry(t("live_hider.tools.status"), transferStatus::get));
        shieldCat.addEntry(presetsGroup.build());

        // =========================================================================
        // Tab 6: Checks & Debug (all diagnostics & developer switches consolidated)
        // =========================================================================
        ConfigCategory debugCat = builder.getOrCreateCategory(t("live_hider.category.debug"));

        SubCategoryBuilder statusGroup = e.startSubCategory(t("live_hider.group.debug_status"));
        statusGroup.setExpanded(true);
        statusGroup.add(new LiveStatusEntry(
            t("live_hider.preflight.title"),
            LiveHiderPreflightScreen::compactStatusText,
            LiveHiderPreflightScreen::statusAccentColor));
        statusGroup.add(new LiveStatusEntry(
            t("live_hider.preflight.capture_mode"),
            () -> t("VULKAN_WINDOW".equals(LiveHider.getOverlayBackend())
                ? "live_hider.preflight.capture_vulkan" : "live_hider.preflight.capture_opengl")));
        statusGroup.add(new ActionButtonEntry(
            t("live_hider.preflight.retry"),
            t("live_hider.action.retry"),
            LiveHider::retryOverlayInitialization,
            () -> "FAILED".equals(LiveHiderDiagnostics.status())));
        statusGroup.add(new ActionButtonEntry(
            t("live_hider.preflight.title"),
            t("live_hider.action.open"),
            LiveHiderConfigScreen::openPreflight));
        debugCat.addEntry(statusGroup.build());

        SubCategoryBuilder previewGroup = e.startSubCategory(t("live_hider.tools.checks"));
        previewGroup.setExpanded(false);
        String sampleWord = config.redactPatterns.stream()
            .filter(s -> s != null && !s.isEmpty()).findFirst().orElse("example.private");
        Component sampleText = Component.literal("Example: " + sampleWord);
        previewGroup.add(new LiveStatusEntry(t("live_hider.tools.original"),
            () -> t("live_hider.tools.original", sampleText)));
        previewGroup.add(new LiveStatusEntry(t("live_hider.tools.general"),
            () -> t("live_hider.tools.general", SafeText.rewrite(sampleText))));
        previewGroup.add(new LiveStatusEntry(t("live_hider.tools.scoreboard"),
            () -> t("live_hider.tools.scoreboard", Redactor.applyScoreboardToComponent(sampleText))));
        previewGroup.add(new LiveStatusEntry(t("live_hider.tools.name"),
            () -> t("live_hider.tools.name", NameAnonymizer.applyToText(Minecraft.getInstance().getUser().getName()))));
        debugCat.addEntry(previewGroup.build());

        SubCategoryBuilder devGroup = e.startSubCategory(t("live_hider.group.debug_dev"));
        devGroup.setExpanded(false);
        devGroup.add(e.startBooleanToggle(t("live_hider.overlay.show_test_icon"), config.showTestIcon)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.overlay.show_test_icon.tooltip"))
            .setSaveConsumer(v -> config.showTestIcon = v)
            .build());
        devGroup.add(e.startBooleanToggle(t("live_hider.scoreboard.diagnostics"), config.scoreboardDiagnostics)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.scoreboard.diagnostics.tooltip"))
            .setSaveConsumer(v -> config.scoreboardDiagnostics = v)
            .build());
        devGroup.add(e.startBooleanToggle(t("live_hider.debug_log"), config.debugLog)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.debug_log.tooltip"))
            .setSaveConsumer(v -> config.debugLog = v)
            .build());
        AtomicReference<Component> diagResult = new AtomicReference<>(Component.empty());
        devGroup.add(new ActionButtonEntry(t("live_hider.preflight.copy"), t("live_hider.action.copy"), () -> {
            try {
                Minecraft.getInstance().keyboardHandler.setClipboard(LiveHiderDiagnostics.report());
                diagResult.set(t("live_hider.preflight.copied"));
            } catch (RuntimeException ignored) {
                diagResult.set(t("live_hider.preflight.copy_failed"));
            }
        }));
        devGroup.add(new ActionButtonEntry(t("live_hider.preflight.export"), t("live_hider.action.export"), () -> {
            try {
                diagResult.set(t("live_hider.preflight.exported", LiveHiderDiagnostics.export()));
            } catch (IOException | RuntimeException ignored) {
                diagResult.set(t("live_hider.preflight.export_failed"));
            }
        }));
        devGroup.add(new LiveStatusEntry(t("live_hider.preflight.diagnostic_result"), diagResult::get));
        debugCat.addEntry(devGroup.build());

        // Restore the tab the user was working in after structural refreshes.
        ConfigCategory fallback = switch (preferredCategory) {
            case "text" -> textCat;
            case "players" -> playersCat;
            case "scoreboard" -> scoreboard;
            case "shield" -> shieldCat;
            case "debug" -> debugCat;
            default -> overlayCat;
        };
        builder.setFallbackCategory(fallback);

        return builder.build();
    }
}
