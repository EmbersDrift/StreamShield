package livehider.client;

import livehider.LiveHider;
import livehider.LiveHiderConfig;
import livehider.component.IOverlayComponent;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import me.shedaniel.clothconfig2.impl.builders.SubCategoryBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

/** Local readiness checks organized into clean collapsible cards; cannot inspect OBS pixels. */
public final class LiveHiderPreflightScreen {
    private static Screen activeScreen;

    private LiveHiderPreflightScreen() {}

    private static Component t(String key, Object... args) {
        return Component.translatable("live_hider.preflight." + key, args);
    }

    private static Component toggle(boolean enabled) {
        return Component.translatable(enabled ? "options.on" : "options.off")
            .withStyle(enabled ? ChatFormatting.GREEN : ChatFormatting.GRAY);
    }

    public static boolean isPreflightScreen(Screen screen) {
        return screen != null && screen == activeScreen;
    }

    public static int statusAccentColor() {
        return switch (LiveHiderDiagnostics.status()) {
            case "READY" -> LiveStatusEntry.ACCENT_OK;
            case "FAILED", "UNSUPPORTED", "UNKNOWN" -> LiveStatusEntry.ACCENT_ERROR;
            default -> LiveStatusEntry.ACCENT_WARN;
        };
    }

    public static Component overlayStatusText() {
        String status = LiveHiderDiagnostics.status();
        ChatFormatting color = switch (status) {
            case "READY" -> ChatFormatting.GREEN;
            case "FAILED", "UNSUPPORTED", "UNKNOWN" -> ChatFormatting.RED;
            default -> ChatFormatting.YELLOW;
        };
        return t("status", t("status." + status.toLowerCase(Locale.ROOT)))
            .copy().withStyle(color);
    }

    public static Component compactStatusText() {
        String backend = "VULKAN_WINDOW".equals(LiveHider.getOverlayBackend()) ? "Vulkan" : "OpenGL";
        return overlayStatusText().copy()
            .append(Component.literal("  [" + backend + "]").withStyle(ChatFormatting.AQUA));
    }

    public static Screen create(Screen parent) {
        PrivacyShield.protectConfiguration();
        ConfigBuilder builder = ConfigBuilder.create()
            .setParentScreen(parent)
            .setTitle(t("title"))
            .setDoesConfirmSave(false)
            .transparentBackground();
        ConfigEntryBuilder entries = builder.entryBuilder();
        ConfigCategory category = builder.getOrCreateCategory(t("title"));

        // ---- 1. Core status (expanded) ----
        SubCategoryBuilder core = entries.startSubCategory(Component.translatable("live_hider.group.preflight_core"));
        core.setExpanded(true);
        core.add(new LiveStatusEntry(t("title"), LiveHiderPreflightScreen::compactStatusText,
            LiveHiderPreflightScreen::statusAccentColor));
        core.add(new LiveStatusEntry(t("capture_mode"), () ->
            t("VULKAN_WINDOW".equals(LiveHider.getOverlayBackend()) ? "capture_vulkan" : "capture_opengl")));
        core.add(new LiveStatusEntry(t("failure_code"),
            () -> {
                String code = LiveHiderDiagnostics.failureCode();
                return t("failure_code", code).copy().withStyle(
                    "NONE".equals(code) ? ChatFormatting.GREEN : ChatFormatting.RED);
            },
            () -> "NONE".equals(LiveHiderDiagnostics.failureCode())
                ? LiveStatusEntry.ACCENT_OK : LiveStatusEntry.ACCENT_ERROR));
        core.add(new ActionButtonEntry(t("retry"), Component.translatable("live_hider.action.retry"),
            LiveHider::retryOverlayInitialization, () -> "FAILED".equals(LiveHiderDiagnostics.status())));
        core.add(entries.startTextDescription(t("manual_check").copy().withStyle(ChatFormatting.GRAY)).build());
        category.addEntry(core.build());

        // ---- 2. Enabled protection overview (collapsed by default) ----
        SubCategoryBuilder overview = entries.startSubCategory(Component.translatable("live_hider.group.preflight_overview"));
        overview.setExpanded(false);
        overview.add(new LiveStatusEntry(t("privacy"),
            () -> t("privacy", toggle(LiveHiderConfig.get().anonymizeNames),
                toggle(LiveHiderConfig.get().sanitizeChatInput), toggle(LiveHiderConfig.get().redactEnabled))));
        overview.add(new LiveStatusEntry(t("screens"),
            () -> t("screens", toggle(LiveHiderConfig.get().hideAllScreens))));
        overview.add(new LiveStatusEntry(t("fallback"),
            () -> t("fallback", toggle(LiveHiderConfig.get().hideHudWhenOverlayUnavailable))));
        for (LiveHiderDiagnostics.HudComponent hud : LiveHiderDiagnostics.HudComponent.values()) {
            Component label = Component.translatable("live_hider.overlay." + hud.key());
            overview.add(new LiveStatusEntry(label, () -> {
                IOverlayComponent component = hud.component();
                return t("component", label, toggle(component.isOverlayEnabled()),
                    component.canAutoHide() ? toggle(component.isAutoHideEnabled()) : t("not_applicable"));
            }));
        }
        category.addEntry(overview.build());

        // ---- 3. Build info & safe diagnostic export (collapsed by default) ----
        SubCategoryBuilder diag = entries.startSubCategory(Component.translatable("live_hider.group.preflight_diag"));
        diag.setExpanded(false);
        diag.add(new LiveStatusEntry(t("title"), () -> t("build",
            LiveHiderDiagnostics.buildValue("version"), LiveHiderDiagnostics.buildValue("minecraft"),
            LiveHiderDiagnostics.buildValue("loader"), LiveHiderDiagnostics.buildValue("commit"))));
        diag.add(entries.startTextDescription(t("diagnostic_hint").copy().withStyle(ChatFormatting.GRAY)).build());
        AtomicReference<Component> result = new AtomicReference<>(Component.empty());
        diag.add(new ActionButtonEntry(t("copy"), Component.translatable("live_hider.action.copy"), () -> {
            try {
                Minecraft.getInstance().keyboardHandler.setClipboard(LiveHiderDiagnostics.report());
                result.set(t("copied"));
            } catch (RuntimeException ignored) {
                result.set(t("copy_failed"));
            }
        }));
        diag.add(new ActionButtonEntry(t("export"), Component.translatable("live_hider.action.export"), () -> {
            try {
                result.set(t("exported", LiveHiderDiagnostics.export()));
            } catch (IOException | RuntimeException ignored) {
                result.set(t("export_failed"));
            }
        }));
        diag.add(new LiveStatusEntry(t("diagnostic_result"), result::get));
        category.addEntry(diag.build());

        activeScreen = builder.build();
        return activeScreen;
    }
}
