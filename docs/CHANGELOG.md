# Changelog

## v1.1.5

### Changed

- Default all boolean privacy and overlay switches (including HUD component toggles and Auto-Hide) to off (`false`) on fresh installs so new users are never caught off guard before configuring StreamShield.

### Removed

- Removed private OBS hitbox overlay (`Hide hitboxes from OBS`) along with its world-pass mixins, capture target, and diagnostic entries; stale `live_hider:hitboxes` keys in existing configs are cleaned automatically on load.

### Performance

- Replaced single-bounding-box `OverlayRegion` cropping with multi-rect dirty-region splitting (up to 8 disjoint rects) and packed multi-rect Vulkan `copyTextureToBuffer` + sub-rect 64-bit SWAR RGBA-to-premultiplied-BGRA conversion, cutting GPU readback bandwidth by 80–95% when opposite-corner HUD elements are hidden simultaneously.
- Throttled Win32 owner focus/position queries in `CaptureExcludedWindow` to 20 Hz backed by event-driven `WM_MOVE` / `WM_ACTIVATE` / `WM_SIZE` subclass invalidation, selective previous-dirty-rect clearing, and an empty-frame zero-overhead fast path.
- Accelerated Vulkan private-window pixel conversion with 64-bit SWAR + `MemoryUtil` direct addressing (2-pixel transparent fast-skip and branchless opaque R/B swap) plus tight top-down dirty-rect tracking.
- Switched `CaptureExcludedWindow` Win32 calls to JNA Direct Mapping over a single native scratch slab and enabled `UpdateLayeredWindowIndirect` (`prcDirty`) partial DWM uploads.
- Added OpenGL `glScissor` bounding-box cropping, redundant GL state-change elision, and complete skip of OpenGL composite passes when the overlay target holds no visible pixels.
- Added zero-allocation Aho-Corasick DFA literal pre-filtering (`LiteralFastFilter`), 256-entry scoreboard & sign display caches, book-view cache, copy-on-write `SafeText`, lock-free `OverlayLifecycle`/`ScoreboardSamples`/`ScoreboardDiagnostics`, zero-alloc `OverlayHook`/`OverlayRenderer`, and cached local custom skin lookup.

### Added

- Public `livehider.text.PrivacyExemptions` (`setExempt`, `isExempt`, `getExempt`) API allowing downstream mods/party systems to exempt teammate UUIDs from both name anonymization (chat, TAB, nametags, scoreboards) and random skin replacement with immediate thread-safe cache refresh.
- Expanded `IOverlayAPI` with `hasAnyActiveOverlay()` (4 Hz cached check) and a lightweight 240 Hz CPU/vector direct-draw channel (`DirectOverlayCanvas`, `DirectOverlayPainter`, `registerDirectOverlay` / `unregisterDirectOverlay`) rendered into a dedicated `WDA_EXCLUDEFROMCAPTURE` layered window without Vulkan GPU readback latency.
- Minecraft 26.4 Fabric & NeoForge (`26.4.0.34-beta`) support (SDL3 windowing + RenderPearl OpenGL & Vulkan, `GuiPipeline`, `RenderPassLayouts`, `TextureResources` / `ExternalTextureProvider`) preserving all privacy, anonymization, redaction, scoreboard, sign, skin, and configuration-shield features.
- Native Minecraft 26.2 / 26.3 / 26.4 Vulkan overlay presentation on Windows through a separate owned, click-through, capture-excluded layered window (`WDA_EXCLUDEFROMCAPTURE`). Private GPU targets are composed and read back asynchronously using fenced readback tasks, with one in-flight readback and a 60 Hz update cap.
- Backend-aware pre-stream capture instructions and allowlisted backend diagnostics. OpenGL retains the low-latency swap path and requires OBS Game Capture's **Capture third-party overlays** option to be disabled.
- Separate production-jar smoke fixtures covering chat rebuilding, name priority, private render targets, dual-layer Vulkan compositing, configuration shielding, UI screens, and F3+T resource-reload recovery. Test mods are excluded from the distributed jar.

### Fixed

- Fixed Windows Exclusive Fullscreen / DWM DirectFlip bypassing `CaptureExcludedWindow`: `WindowMixin` automatically forces DWM-composited borderless fullscreen with 1px width padding while any privacy overlay is active, hot-reapplying window mode without restart and restoring vanilla fullscreen when all overlays are disabled.
- Fixed private HUD overlays floating over or flickering across non-chat screens (settings, inventory, pause, third-party mod UIs): un-overlayed non-chat screens now pause pure HUD overlays and synchronously invalidate in-flight readbacks and hide the private window via generation counters.
- Converted all `System.nanoTime()` deadline comparisons across the overlay, presenter, window, and skin subsystems to wrap-safe `(now - deadline) >= 0L` arithmetic with explicit boolean flags, and hardened minimize/unfocus/resize/shutdown buffer and Win32 resource cleanup (`ClientLifecycleEvents.CLIENT_STOPPING` + deterministic JNA scratch release).
- Hide the Vulkan private overlay window immediately during modal Win32 window drag/resize (`WM_ENTERSIZEMOVE`) and restore it at the new window coordinates on release (`WM_EXITSIZEMOVE`) so it never floats behind at the old position.
- Override Minecraft 26.4's `GuiPipeline` draw methods in `DummyGuiGraphics` so Auto-Hide components never leak into `GuiRenderState`.
- Prevent false-positive Vulkan `swapStalled` watchdog fallbacks after empty private frames (when `guiRegion` clears to `null`), keeping redirected HUD off the main capture target.
- Inspect the queued Vulkan GUI render state in `beginDraw` rather than the swapped state, preventing a 1-frame empty check after cached HUD swaps.
- Defer closing the in-flight Vulkan GPU readback buffer into the fenced completion callback during resource reloads (`F3+T`) or shutdown, and guard zero-size window / empty region / null HWND edge cases.
- Synchronize the v1.1.4.1 privacy changes: literal substring matching, embedded scoreboard names, name priority over custom rules, and resource-pack font preservation.
- Refresh existing 26.2 chat lines immediately when privacy settings change using the HUD chat component.
- Default configuration protection consistently to off, arm immediately when an enabled setting is saved, preserve active sessions when the preference is disabled, and disable Resume when no session is active.
- Restore formatted previews in name-privacy input fields without changing scoreboard rule editors.
- Preserve additional OpenGL sampler, blend-equation, culling and color-write state around overlay compositing.
- Render redirected hitboxes during the world draw pass with current scene depth, preventing through-wall outlines in the 26.2 port, including Lunar custom hitbox styles. Keep hitbox feature buffers separate from world and held-item rendering.
- Keep redirected HUD overlays visible between cached HUD updates, preventing TAB and unfocused chat from flashing in clients that skip HUD extraction on some frames.
- Replace TAB snapshots without hiding the private window between updates. Brief empty HUD extractions retain the completed snapshot; sustained empty updates expire after a 50 ms grace period. Screen/world changes, F1, resizing and configuration-protection changes still invalidate immediately.
- Reduce Vulkan overlay overhead: queue the latest CPU HUD snapshot and draw/read back at most 60 times per second; retain one-shot cached extractions until consumed; reuse the game's normal GPU submission instead of adding a submission per private update.
- Read a single private layer directly, crop known GUI bounds before GPU readback, reuse readback/DIB capacity, and skip unchanged Windows compositor uploads. Unknown/custom bounds, item/PiP rendering and hitbox layers retain conservative full-frame handling.
- Preserve alpha and resource-pack text geometry while cropping, avoid repeated native show/hide/move calls, and remove an unnecessary test-icon framebuffer clear.
- Retry cached Vulkan HUD snapshots after focus changes during GPU readback instead of acknowledging an image that was never displayed.
- Keep cached HUD targets when fullscreen focus/minimize notifications report unchanged framebuffer dimensions and GUI scale.
- Do not treat obtaining an unused redirect context (such as a closed F3 overlay) as an empty HUD extraction that erases other cached HUD elements. Track F3 visibility transitions explicitly.

## v1.1.3 (Unreleased — OBS acceptance testing required)

### Added

- Windows Game Capture configuration protection: a latched solid capture shield keeps the private GUI in the local overlay. Includes child dialogs, explicit resume confirmation, protected transition frames, and a non-sensitive fallback when the overlay is unavailable.
- Configurable emergency shield key (F9 by default, in-game).
- A scoreboard rule assistant with bounded in-memory pre-rewrite samples, editable replacements, and font-qualified glyph previews.
- Opt-in server-address privacy presets for text and HUD options, with separate global defaults and hashed profile filenames.
- Privacy coverage examples and a link to the pre-stream readiness checks.
- Confirmed preset export/import with a field allowlist, import size limit, unique export filenames, and pre-import backups. Credentials, local skin paths, diagnostic opt-ins and configuration protection are excluded.
- Separate opt-in display filters for item tooltips, container titles and book-view text. Editing and server data are unchanged.

### Fixed

- Rebuild configuration widgets after importing so stale controls cannot overwrite the imported values.
- Complete pending preset switches before releasing the capture shield; switch failures retain protection and can be retried.
- Preserve the capture shield briefly after closing private UI to cover deferred GUI frames.

### Validation

- See `V1.1.3_ACCEPTANCE.md` for mandatory OBS recording, transition-frame, resource-pack and compatibility checks. Build/unit/startup checks do not certify capture privacy.

## v1.1.2

### Fixed

- Expanded scoreboard match-field capacity for diagnostic-generated Unicode keys, and prevented diagnostic truncation from splitting supplementary Unicode characters into invalid surrogate keys.
- Scoreboard rules now match across separately styled characters, fixing gradient server addresses and titles that could evade replacement. Unmatched text retains its colors and resource-pack icon fonts.
- Hidden hitbox overlays no longer draw over inventory, pause, chat or other screens, or resource-loading overlays. Pending frames are discarded while a screen is open; normal world visibility resumes after closing it.

- Self-name and other-player anonymization now have independent master switches. Disabled identities are not assigned aliases, and chat-input sanitization cannot override either master switch.
- Clearing/changing name settings invalidates cached aliases and display names. Player identity uses profile names, including during early connection setup.
- Chat history retains its original text and rebuilds visible lines when settings change, so disabling anonymization restores names in existing messages. Chat logging still uses the current redaction policy.
- Item-name normalization now resolves the item's native translation key through the current language and resource packs, rather than trusting stack-supplied CUSTOM_NAME or ITEM_NAME. Tooltips and selected-item labels use the same resolver without modifying item data.

### Added

- Live scoreboard match-key previews use the selected resource font and current resource packs, update without saving, and show invalid-key feedback. Preview rendering is bounded and clipped to protect nearby controls from oversized glyphs.
- Font-qualified scoreboard glyph rules (`glyph:namespace:font|U+E001`) distinguish identical code points in different resource fonts. Diagnostics include `fontId` and copyable `glyphMatchKey` values; inherited fonts and cross-component sequences are supported.
- Advanced scoreboard rules accept `unicode:U+E001` or multi-code-point sequences to remove resource-pack glyphs. Sensitive diagnostics include copyable `unicodeMatchKey` values alongside font metadata. Advanced matching is exact and has no word boundaries; ordinary rules keep their existing behavior.
- Added a separate, default-off sensitive scoreboard diagnostic option. Captures bounded pre-rewrite text segments, colors and fonts (up to 32 distinct samples) to investigate split-text matching; logs may contain player names and server addresses.

- Added an optional Windows OBS-overlay setting for F3+B entity hitboxes: keep them visible in-game while excluding them from OBS Game Capture. Disabled by default; Streamproof is not required.
- Hitbox rendering uses a dedicated buffer and render target instead of flushing shared entity/item buffers, avoiding the shared-buffer path that can hide other players' held items. Previous render targets are restored even if drawing fails.

- World sign text can use the existing redaction rules or be hidden completely while retaining the sign model. Covers both faces of all vanilla standing, wall, hanging and wall-hanging signs, including dyed and glowing text. Editing and server data remain unchanged.
- Added a configurable key binding to open StreamShield settings (F8 by default, while no screen is open).


## v1.1.1

### Added

- Added an optional strict chat-filter preset for the former broad safetext word list.
- Added CUSTOM skin obfuscation: assign substitute skins from a configurable Mojang-account ID pool, with repeated assignments allowed.
- Added independent chat-input sanitization, so known player names can be hidden while typing without enabling global name anonymization.
- Custom self names now support Minecraft `§` formatting codes and `&` aliases; use `&&` for a literal ampersand.
- Added localized, client-display-only normalization for renamed item names.
- Added score-rule move up/down controls and clearer configuration tooltips.
- Added Modrinth and CurseForge release descriptions.
- Added NeoForge builds for Minecraft 1.21.11 and 26.1.x.

### Changed

- Replaced the default broad safetext list with a narrow privacy-focused preset to reduce false positives in normal chat.
- Self-name mode now takes priority over global player-name anonymization across name tags, TAB, chat, scoreboards, and chat-input display.
- Item-name normalization now changes only client rendering. It no longer affects anvil input, server item data, or rename experience costs.
- Player name-tag and TAB rewriting is cached per player, avoiding repeated full text/regex rewriting during rendering.
- Scoreboard rules are compiled when settings change instead of during scoreboard rendering.
- Scoreboard format-code stripping no longer compiles a regular expression for every rendered row.
- Rule add, delete, and move operations retain other unsaved edits before reopening the configuration page.
- Formatting-code input handling is restricted to the StreamShield configuration screen and no longer affects unrelated text fields.
- Updated the OBS overlay renderer for NeoForge's layered GUI pipeline and its vanilla full-screen compositor.
- NeoForge now delays OBS-overlay initialization until after the initial resource-loading period.

### Fixed

- Fixed name replacement maps remaining stale after changing the self-name mode until a player-list update occurred.
- Fixed custom self-name formatting being displayed literally in chat and other rich-text surfaces.
- Avoided applying player-name processing to non-player entity name tags, improving busy-area performance.
- Fixed scoreboards anonymizing other players when global name anonymization was disabled but a self-name mode was active.
- Made malformed or partially edited configuration files resilient to null values and empty rule entries.
- Fixed NeoForge HUD routing so health, armor, hunger, air, vehicle health, hotbar, and experience are excluded from OBS captures.
- Fixed NeoForge startup failures caused by version-specific GUI mixin signatures and early configuration initialization.
