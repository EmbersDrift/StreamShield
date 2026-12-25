package livehider.client;

import livehider.LiveHiderConfig;
import livehider.ScoreboardRule;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import me.shedaniel.clothconfig2.api.ConfigScreen;
import me.shedaniel.clothconfig2.impl.builders.SubCategoryBuilder;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * In-game configuration screen built with Cloth Config. All labels use {@code translatable} keys so the
 * UI follows the game language (zh_cn / en_us). Scoreboard rules render as collapsible sub-categories;
 * rules chain in list order. Overlay components are listed from the registry; skin mode sits in General.
 */
public final class LiveHiderConfigScreen {
    private static Screen parentScreen;
    private static ConfigScreen activeConfigScreen;

    private LiveHiderConfigScreen() {
    }

    private static Component t(String key) {
        return Component.translatable(key);
    }

    private static Component t(String key, Object... args) {
        return Component.translatable(key, args);
    }

    /** Recreate the config screen immediately (used after add/delete rule so ordering refreshes). */
    private static void reopen() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc != null) {
            mc.gui.setScreen(create(parentScreen));
        }
    }

    /**
     * Rule structure changes require recreating the Cloth Config page. Flush every visible entry
     * first so edits in other categories are preserved rather than silently discarded.
     */
    private static void applyRuleAction(Runnable action) {
        if (activeConfigScreen != null) {
            // saveAll also invokes the saving runnable. Temporarily suppress that disk write; the
            // structural action below is followed by one complete save of the resulting config.
            activeConfigScreen.setSavingRunnable(() -> {});
            try {
                activeConfigScreen.saveAll(false);
            } finally {
                activeConfigScreen.setSavingRunnable(LiveHiderConfig::save);
            }
        }
        action.run();
        LiveHiderConfig.save();
        reopen();
    }

    /** True only for the live StreamShield Cloth Config page, not another mod's text field. */
    public static boolean isActiveConfigScreen(Screen screen) {
        return activeConfigScreen == screen;
    }

    private static void openPreflight() {
        // Apply the visible values first so the report describes the settings the user just chose.
        if (activeConfigScreen != null) {
            activeConfigScreen.saveAll(false);
        }
        net.minecraft.client.Minecraft.getInstance()
            .gui.setScreen(LiveHiderPreflightScreen.create(create(parentScreen)));
    }

    private static void openPrivacyTools() {
        if (activeConfigScreen != null) activeConfigScreen.saveAll(false);
        net.minecraft.client.Minecraft.getInstance().gui.setScreen(PrivacyToolsScreen.create(create(parentScreen)));
    }

    /** Extract the last path segment (after the final '.') from a component id, e.g. "live_hider.live_hider.debug_menu" -> "debug_menu". */
    private static String lastSegment(String id) {
        int dot = id.lastIndexOf('.');
        return dot >= 0 ? id.substring(dot + 1) : id;
    }

    public static Screen create(Screen parent) {
        PrivacyShield.protectConfiguration();
        parentScreen = parent;
        LiveHiderConfig config = LiveHiderConfig.get();
        ConfigBuilder builder = ConfigBuilder.create()
            .setParentScreen(parent)
            .setTitle(t("live_hider.title"));
        builder.setSavingRunnable(LiveHiderConfig::save);
        builder.setAfterInitConsumer(screen -> {
            if (screen instanceof ConfigScreen configScreen) {
                activeConfigScreen = configScreen;
            }
        });

        ConfigEntryBuilder e = builder.entryBuilder();

        // ---- General / redaction + skin mode ----
        ConfigCategory general = builder.getOrCreateCategory(t("live_hider.category.general"));
        general.addEntry(e.startBooleanToggle(t("live_hider.shield.enabled"), config.protectConfigUi)
            .setDefaultValue(false).setTooltip(t("live_hider.shield.hint"))
            .setSaveConsumer(v -> {
                config.protectConfigUi = v;
                if (v) PrivacyShield.protectConfiguration();
                // Disabling the preference does not release an already latched session.
            }).build());
        general.addEntry(new ActionButtonEntry(t("live_hider.shield.resume"), t("live_hider.shield.resume"), () -> {
            if (activeConfigScreen != null) activeConfigScreen.saveAll(false);
            PrivacyShield.confirmResume();
        }, PrivacyShield::active));
        general.addEntry(e.startBooleanToggle(t("live_hider.tools.server_profiles"), config.serverProfiles)
            .setDefaultValue(false).setTooltip(t("live_hider.tools.server_profiles_hint"))
            .setSaveConsumer(v -> config.serverProfiles = v).build());
        general.addEntry(new ActionButtonEntry(t("live_hider.tools.title"), t("live_hider.tools.title"), LiveHiderConfigScreen::openPrivacyTools));
        general.addEntry(e.startBooleanToggle(t("live_hider.tools.tooltips"), config.redactItemTooltips)
            .setDefaultValue(false).setSaveConsumer(v -> config.redactItemTooltips = v).build());
        general.addEntry(e.startBooleanToggle(t("live_hider.tools.container_titles"), config.redactContainerTitles)
            .setDefaultValue(false).setSaveConsumer(v -> config.redactContainerTitles = v).build());
        general.addEntry(e.startBooleanToggle(t("live_hider.tools.books"), config.redactBooks)
            .setDefaultValue(false).setSaveConsumer(v -> config.redactBooks = v).build());
        general.addEntry(e.startBooleanToggle(t("live_hider.sign_filter"), config.filterSignText)
            .setDefaultValue(false).setTooltip(t("live_hider.sign_filter.tooltip"))
            .setSaveConsumer(v -> config.filterSignText = v).build());
        general.addEntry(e.startBooleanToggle(t("live_hider.sign_blank"), config.hideSignText)
            .setDefaultValue(false).setTooltip(t("live_hider.sign_blank.tooltip"))
            .setSaveConsumer(v -> config.hideSignText = v).build());
        general.addEntry(e.startBooleanToggle(t("live_hider.redact_enabled"), config.redactEnabled)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.redact_enabled.tooltip"))
            .setSaveConsumer(v -> config.redactEnabled = v)
            .build());
        general.addEntry(e.startTextField(t("live_hider.redact_replacement"), config.redactReplacement)
            .setDefaultValue("***")
            .setTooltip(t("live_hider.redact_replacement.tooltip"))
            .setSaveConsumer(v -> config.redactReplacement = v)
            .build());
        general.addEntry(e.startBooleanToggle(t("live_hider.auto_grab_server"), config.autoGrabServer)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.auto_grab_server.tooltip"))
            .setSaveConsumer(v -> config.autoGrabServer = v)
            .build());
        general.addEntry(e.startBooleanToggle(t("live_hider.redact_preset"), config.redactPresetEnabled)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.redact_preset.tooltip"))
            .setSaveConsumer(v -> config.redactPresetEnabled = v)
            .build());
        general.addEntry(e.startBooleanToggle(t("live_hider.redact_strict_preset"), config.redactStrictPresetEnabled)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.redact_strict_preset.tooltip"))
            .setSaveConsumer(v -> config.redactStrictPresetEnabled = v)
            .build());
        // The string-list works by clicking "Add" then typing into the box below; make that explicit.
        general.addEntry(e.startTextDescription(t("live_hider.redact_words.hint")).build());
        general.addEntry(e.startStrList(t("live_hider.redact_words"), config.redactPatterns)
            .setDefaultValue(new java.util.ArrayList<>())
            .setTooltip(t("live_hider.redact_words.tooltip"))
            .setSaveConsumer(v -> {
                config.redactPatterns = new java.util.ArrayList<>(v);
                livehider.text.Redactor.setup();
            })
            .build());
        general.addEntry(e.startBooleanToggle(t("live_hider.debug_log"), config.debugLog)
            .setDefaultValue(false)
            .setSaveConsumer(v -> config.debugLog = v)
            .build());

        // ---- Names ----
        ConfigCategory names = builder.getOrCreateCategory(t("live_hider.category.names"));
        names.addEntry(e.startBooleanToggle(t("live_hider.anonymize_names"), config.anonymizeNames)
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
                editBox.addFormatter((visible, offset) -> NameInputFormatter.format(
                    editBox.getValue(), visible, offset));
            }
        }
        names.addEntry(nameTemplateEntry);
        names.addEntry(e.startIntField(t("live_hider.name_digits"), config.nameDigits)
            .setDefaultValue(4)
            .setTooltip(t("live_hider.name_digits.tooltip"))
            .setSaveConsumer(v -> config.nameDigits = v)
            .build());
        names.addEntry(e.startBooleanToggle(t("live_hider.anonymize_self_name"), config.anonymizeSelfName)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.anonymize_self_name.tooltip"))
            .setSaveConsumer(v -> config.anonymizeSelfName = v)
            .build());
        names.addEntry(e.startStringDropdownMenu(t("live_hider.self_name_mode"), config.selfNameMode)
            .setDefaultValue("HIDE")
            .setSelections(java.util.List.of("HIDE", "CUSTOM", "OWN", "RANDOM"))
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
                editBox.addFormatter((visible, offset) -> NameInputFormatter.format(
                    editBox.getValue(), visible, offset));
            }
        }
        names.addEntry(selfNameEntry);
        names.addEntry(e.startBooleanToggle(t("live_hider.sanitize_chat"), config.sanitizeChatInput)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.sanitize_chat.tooltip"))
            .setSaveConsumer(v -> config.sanitizeChatInput = v)
            .build());
        // ---- Skin obfuscation ----
        ConfigCategory skins = builder.getOrCreateCategory(t("live_hider.category.skins"));
        skins.addEntry(e.startTextDescription(t("live_hider.skin.desc")).build());
        skins.addEntry(e.startStringDropdownMenu(t("live_hider.skin_other_mode"), config.skinOtherMode)
            .setDefaultValue("ORIGINAL")
            .setSelections(java.util.List.of("ORIGINAL", "STEVE", "CUSTOM", "RANDOM"))
            .setTooltip(t("live_hider.skin_other_mode.tooltip"))
            .setSaveConsumer(v -> config.skinOtherMode = v)
            .build());
        skins.addEntry(e.startStringDropdownMenu(t("live_hider.skin_self_mode"), config.skinSelfMode)
            .setDefaultValue("ORIGINAL")
            .setSelections(java.util.List.of("ORIGINAL", "STEVE", "CUSTOM", "RANDOM"))
            .setTooltip(t("live_hider.skin_self_mode.tooltip"))
            .setSaveConsumer(v -> config.skinSelfMode = v)
            .build());
        skins.addEntry(e.startStringDropdownMenu(t("live_hider.skin_source"), config.skinSource)
            .setDefaultValue("MOJANG")
            .setSelections(java.util.List.of("MOJANG", "LITTLESKIN", "ELYBY", "URL_TEMPLATE", "LOCAL_FOLDER"))
            .setTooltip(t("live_hider.skin_source.tooltip"))
            .setSaveConsumer(v -> config.skinSource = v)
            .build());
        skins.addEntry(new ActionButtonEntry(t("live_hider.skin.refresh"), t("live_hider.skin.refresh.tooltip"),
            () -> applyRuleAction(() -> {})));
        skins.addEntry(e.startTextField(t("live_hider.skin_custom"), config.skinCustomSkin)
            .setDefaultValue("")
            .setTooltip(t("live_hider.skin_custom.tooltip"))
            .setSaveConsumer(v -> config.skinCustomSkin = v)
            .build());
        if ("URL_TEMPLATE".equalsIgnoreCase(config.skinSource)) {
            skins.addEntry(e.startTextField(t("live_hider.skin_url_template"), config.skinUrlTemplate)
                .setDefaultValue("")
                .setTooltip(t("live_hider.skin_url_template.tooltip"))
                .setSaveConsumer(v -> config.skinUrlTemplate = v)
                .build());
        } else if ("LOCAL_FOLDER".equalsIgnoreCase(config.skinSource)) {
            skins.addEntry(e.startTextField(t("live_hider.skin_local_folder"), config.skinLocalFolder)
                .setDefaultValue("")
                .setTooltip(t("live_hider.skin_local_folder.tooltip"))
                .setSaveConsumer(v -> config.skinLocalFolder = v)
                .build());
            int localSkinCount = livehider.skin.LocalSkinLookup.listPngFiles(config.skinLocalFolder).size();
            skins.addEntry(e.startTextDescription(t("live_hider.skin.local_status", localSkinCount)).build());
        } else {
            skins.addEntry(e.startTextDescription(t("live_hider.skin_pool.hint")).build());
            skins.addEntry(e.startStrList(t("live_hider.skin_pool"), config.skinRandomPool)
                .setDefaultValue(new java.util.ArrayList<>())
                .setTooltip(t("live_hider.skin_pool.tooltip"))
                .setSaveConsumer(v -> config.skinRandomPool = new java.util.ArrayList<>(v))
                .build());
            skins.addEntry(e.startTextDescription(t("live_hider.skin.pool_status", config.skinRandomPool.size())).build());
        }

        // ---- Items ----
        ConfigCategory items = builder.getOrCreateCategory(t("live_hider.category.items"));
        items.addEntry(e.startBooleanToggle(t("live_hider.normalize_items"), config.normalizeItemNames)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.normalize_items.tooltip"))
            .setSaveConsumer(v -> config.normalizeItemNames = v)
            .build());

        // ---- Scoreboard chain rules ----
        ConfigCategory scoreboard = builder.getOrCreateCategory(t("live_hider.category.scoreboard"));
        scoreboard.addEntry(e.startBooleanToggle(t("live_hider.scoreboard.enabled_group"), config.scoreboardEnabled)
            .setDefaultValue(false)
            .setSaveConsumer(v -> config.scoreboardEnabled = v)
            .setTooltip(t("live_hider.scoreboard.enabled_group.tooltip"))
            .build());
        scoreboard.addEntry(e.startTextDescription(t("live_hider.scoreboard.desc")).build());
        scoreboard.addEntry(e.startBooleanToggle(t("live_hider.scoreboard.diagnostics"), config.scoreboardDiagnostics)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.scoreboard.diagnostics.tooltip"))
            .setSaveConsumer(v -> config.scoreboardDiagnostics = v)
            .build());
        scoreboard.addEntry(e.startTextDescription(t("live_hider.scoreboard.actions_hint")).build());
        scoreboard.addEntry(e.startTextDescription(t("live_hider.scoreboard.disclaimer")).build());
        for (int i = 0; i < config.scoreboardRules.size(); i++) {
            ScoreboardRule rule = config.scoreboardRules.get(i);
            final int idx = i;
            SubCategoryBuilder sub = e.startSubCategory(t("live_hider.scoreboard.rule", i + 1));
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
                if (child instanceof net.minecraft.client.gui.components.EditBox editBox)
                    editBox.setMaxLength(Math.max(32768, rule.key.length()));
            }
            keyEntry.setValue(rule.key);
            sub.add(keyEntry);
            sub.add(new ScoreboardPreviewEntry(keyEntry::getValue));
            sub.add(e.startTextDescription(t("live_hider.scoreboard.preview.hint")).build());
            sub.add(e.startTextField(t("live_hider.scoreboard.replacement"), rule.replacement)
                .setDefaultValue("")
                .setTooltip(t("live_hider.scoreboard.replacement.tooltip"))
                .setSaveConsumer(v -> config.scoreboardRules.get(idx).replacement = v)
                .build());
            sub.add(new ActionButtonEntry(
                t("live_hider.scoreboard.move_up"),
                t("live_hider.scoreboard.move_up"),
                () -> applyRuleAction(() -> {
                    if (idx > 0 && idx < config.scoreboardRules.size()) {
                        java.util.Collections.swap(config.scoreboardRules, idx, idx - 1);
                    }
                })));
            sub.add(new ActionButtonEntry(
                t("live_hider.scoreboard.move_down"),
                t("live_hider.scoreboard.move_down"),
                () -> applyRuleAction(() -> {
                    if (idx >= 0 && idx < config.scoreboardRules.size() - 1) {
                        java.util.Collections.swap(config.scoreboardRules, idx, idx + 1);
                    }
                })));
            // Delete button for this rule.
            sub.add(new ActionButtonEntry(
                t("live_hider.scoreboard.delete_rule"),
                t("live_hider.scoreboard.delete_rule"),
                () -> applyRuleAction(() -> {
                    if (idx < config.scoreboardRules.size()) {
                        config.scoreboardRules.remove(idx);
                    }
                })));
            scoreboard.addEntry(sub.build());
        }
        // Add rule button (as an entry row, not a sub-category).
        scoreboard.addEntry(new ActionButtonEntry(
            t("live_hider.scoreboard.add_rule"),
            t("live_hider.scoreboard.add_rule"),
            () -> applyRuleAction(() -> {
                config.scoreboardRules.add(new ScoreboardRule(true, "", ""));
            })));

        // ---- Overlay (obs-overlay HUD concealer) ----
        ConfigCategory overlayCat = builder.getOrCreateCategory(t("live_hider.category.overlay"));
        overlayCat.addEntry(e.startTextDescription(t("live_hider.overlay.desc")).build());
        overlayCat.addEntry(new LiveStatusEntry(t("live_hider.preflight.title"),
            LiveHiderPreflightScreen::overlayStatusText));
        overlayCat.addEntry(e.startTextDescription(t("live_hider.preflight.open_hint")).build());
        overlayCat.addEntry(new ActionButtonEntry(t("live_hider.preflight.title"),
            t("live_hider.preflight.title"), LiveHiderConfigScreen::openPreflight));
        overlayCat.addEntry(e.startBooleanToggle(t("live_hider.overlay.hide_on_failure"),
                config.hideHudWhenOverlayUnavailable)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.overlay.hide_on_failure.tooltip"))
            .setSaveConsumer(v -> config.hideHudWhenOverlayUnavailable = v)
            .build());
        overlayCat.addEntry(e.startBooleanToggle(t("live_hider.overlay.hide_all_screens"), config.hideAllScreens)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.overlay.hide_all_screens.tooltip"))
            .setSaveConsumer(v -> config.hideAllScreens = v)
            .build());
        for (livehider.component.IOverlayComponent comp : livehider.component.OverlayComponentRegistry.components) {
            String labelKey = "live_hider.overlay." + lastSegment(comp.getId());
            overlayCat.addEntry(e.startBooleanToggle(Component.translatable(labelKey), comp.isOverlayEnabled())
                .setDefaultValue(comp.isOverlayEnabledDefault())
                .setTooltip(Component.translatable(labelKey + ".tooltip"))
                .setSaveConsumer(comp::setOverlayEnabled)
                .build());
            if (comp.canAutoHide()) {
                overlayCat.addEntry(e.startBooleanToggle(
                        Component.translatable(labelKey + ".autohide"), comp.isAutoHideEnabled())
                    .setDefaultValue(false)
                    .setTooltip(Component.translatable(labelKey + ".autohide.tooltip"))
                    .setSaveConsumer(comp::setAutoHideEnabled)
                    .build());
            }
        }
        overlayCat.addEntry(e.startBooleanToggle(t("live_hider.overlay.show_test_icon"), config.showTestIcon)
            .setDefaultValue(false)
            .setTooltip(t("live_hider.overlay.show_test_icon.tooltip"))
            .setSaveConsumer(v -> config.showTestIcon = v)
            .build());

        return builder.build();
    }
}
