<div align="center">

<img src="Icon.png" alt="StreamShield Icon" width="128" />

# StreamShield

**Client-side stream privacy & OBS overlay mod for Minecraft**

**[English](README.md) | [简体中文](README_CN.md)**

[![Version](https://img.shields.io/badge/version-1.1.5-2ea44f?style=flat-square)](docs/CHANGELOG.md)
[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.11%20%7C%2026.1.2-3b82f6?style=flat-square)](https://github.com/EmbersDrift/StreamShield/releases)
[![Loaders](https://img.shields.io/badge/Loader-Fabric%20%7C%20NeoForge-f59e0b?style=flat-square)](#requirements--compatibility)
[![License](https://img.shields.io/badge/License-MIT-6366f1?style=flat-square)](LICENSE)
[![Build](https://github.com/EmbersDrift/StreamShield/actions/workflows/build.yml/badge.svg)](https://github.com/EmbersDrift/StreamShield/actions/workflows/build.yml)

</div>

---

**StreamShield** (`live_hider`) is a **pure client-side** Minecraft mod built to keep your livestreams and recordings safe from accidental leaks. It combines two complementary layers:

1. **Client Display Rewriting** — locally anonymizes player names, rewrites scoreboards, redacts sensitive words and server addresses, normalizes renamed items, filters signs/books/containers, and obfuscates skins without touching server data.
2. **OBS Overlay & Capture Shield (Windows)** — redirects selected HUD elements and private config screens to an independent overlay target so **you still see them in-game, while OBS Game Capture does not**.

> [!NOTE]
> Starting in **v1.1.5**, all privacy and overlay switches default to **OFF** on fresh installs so nothing changes unexpectedly before you configure StreamShield. Press **`F8`** in-game (or open **Mod Menu**) to enable the protections you need, and check the built-in **Pre-Stream Check** before going live.

---

## In-Game Visual Comparisons

### 1. OBS Overlay — Streamer View vs. OBS Capture

Keep HUD elements (scoreboard, hotbar, health/hunger/XP, subtitles, chat, TAB, titles, effects, F3 debug, etc.) visible on your monitor while excluding them cleanly from OBS Game Capture.

| Streamer View (Original HUD) | OBS Capture View (Overlay Active) |
| :---: | :---: |
| ![Original HUD](docs/default.jpg) | ![OBS Overlay Active](docs/overlay.jpg) |
| Full in-game HUD visible locally (scoreboard, main HUD, hotbar, subtitles) | Redirected HUD components completely excluded from the captured frame |

### 2. Scoreboard Chain Rewriting & Server Address Masking

Rewrite server branding, lobby IDs, gradient/split-style text, and resource-pack Unicode glyphs in order without breaking unrelated stats or formatting.

| Before (Original Scoreboard) | After (Rewritten Scoreboard) |
| :---: | :---: |
| ![Original Scoreboard](docs/default.jpg) | ![Rewritten Scoreboard](docs/scoreboard.jpg) |
| Shows `HOPLITE ROYALE` title and `ip: hoplite.gg` | Rewritten to `UHC` and `ip:custom`; stats stay intact and nearby players show `[Player]#...` |

### 3. Skin Obfuscation & Self Name Hiding

Hide your own nametag and replace player skins with Steve, a fixed substitute skin, or a random pool (Mojang, LittleSkin, Ely.by, custom URL template, or local PNG folder).

| Original Skin (Self Name Hidden) | Skin Obfuscation (Steve) |
| :---: | :---: |
| ![Original Skin with Self Name Hidden](docs/name-hiding.jpg) | ![Steve Skin Obfuscation](docs/skin-hiding.jpg) |
| Custom player skin shown locally with self nametag hidden | Replaced with Steve on the client (independent controls for self & other players) |

### 4. Item Name Normalization

Display custom-renamed server or anvil items using their native localized name on the client only—without altering item NBT, anvil input, or server behavior.

<div align="center">

![Item Name Normalization](docs/item-normalize.jpg)

*Server-renamed lobby compass displayed as its normalized name (`compass`) while preserving tooltip lore and server data.*

</div>

---

## Features

- **Player Name Anonymization**
  - Stable per-session aliases (`[Player]#0000` by default) across nametags, TAB, chat, and scoreboards.
  - Independent master switches for **self** and **other players**.
  - Self-name modes: `HIDE`, `CUSTOM` (supports `§` and `&` formatting codes with live input preview; `&&` for literal `&`), or `RANDOM`.
  - Optional chat-input sanitization that masks names while typing without changing the message sent to the server; hold **`Left Alt`** to peek at the real input.
- **Content Redaction & Surface Filters**
  - Keyword/regex redaction accelerated by a zero-allocation Aho-Corasick pre-filter, plus automatic current server name/IP detection.
  - Built-in narrow privacy preset and optional strict chat-filter preset.
  - Separate opt-in display filters for **world signs** (redact or hide), **item tooltips**, **container titles**, and **book-view text**.
- **Scoreboard Rule Chain & Assistant**
  - Ordered `match → replacement` rules supporting cross-component styled/gradient text, `unicode:U+...` sequences, and font-qualified `glyph:namespace:font|U+...` rules (see [docs/SCOREBOARD_UNICODE.md](docs/SCOREBOARD_UNICODE.md)).
  - Built-in Scoreboard Rule Assistant with live glyph previews and opt-in pre-rewrite diagnostics.
- **Localized Item Name Normalization**
  - Resolves items via their native translation key and active resource packs for client display only.
- **Skin Obfuscation**
  - Separate `ORIGINAL` / `STEVE` / `CUSTOM` / `RANDOM` modes for yourself and other players.
  - Multiple skin sources: `MOJANG`, `LITTLESKIN`, `ELYBY`, `URL_TEMPLATE`, and `LOCAL_FOLDER`.
- **OBS Overlay & Capture Shield (Windows)**
  - Redirects 10 HUD components (`debug_menu`, `chat`, `chat_bar`, `player_list`, `subtitles`, `scoreboards`, `actionbar`, `title_subtitle`, `effects`, `main_hud`) and selected screens away from OBS Game Capture.
  - **Config Capture Protection**: latched solid capture shield keeps private StreamShield menus in the local overlay with explicit confirmation before resuming capture.
  - **Emergency Shield (`F9`)**: instantly engage/toggle capture protection in-game.
  - Cached-HUD frame retention (prevents flicker on clients that reuse HUD frames), 0×0 window self-healing, and zero-overhead skip when nothing is drawn to the overlay.
- **Server Presets, Export/Import & Pre-Stream Check**
  - Optional per-server privacy presets, safe allowlisted preset export/import with pre-import backups, and an in-game pre-stream readiness screen.

---

## Default Keybindings

| Key | Action |
| --- | --- |
| `F8` | Open StreamShield configuration screen (when no screen is open) |
| `F9` | Toggle Emergency Capture Shield (in-game) |
| `Left Alt` (hold) | Temporarily reveal real names inside the chat input box |

All keys can be rebound in Minecraft's **Controls → Key Binds** menu.

---

## Requirements & Compatibility

Choose the release jar matching both your **Minecraft version** and **mod loader**.

| Branch | Minecraft | Java | Fabric | NeoForge |
| --- | --- | --- | :---: | :---: |
| `main` | `1.21.11` | `21+` | ✅ | ✅ |
| `mc/26.1` *(this branch)* | `26.1.2` | `25+` | ✅ | ✅ |

| Loader | Required Dependencies | Optional |
| --- | --- | --- |
| **Fabric** | Fabric Loader `>=0.19.3`, Fabric API, Architectury API `>=20.0.12`, Cloth Config `>=26.1.154` | Mod Menu |
| **NeoForge** | NeoForge `26.1.2.x`, Architectury API (NeoForge), Cloth Config (NeoForge) | — |

> [!IMPORTANT]
> The **OBS Overlay** and **Capture Shield** rely on Windows OpenGL hooks and are designed for **OBS Game Capture**. Display/Window Capture is not guaranteed to exclude the overlay. Always verify your OBS preview (see [docs/V1.1.3_ACCEPTANCE.md](docs/V1.1.3_ACCEPTANCE.md)) before going live.

---

## Building from Source

Requires **JDK 25+** (Java 26 also works) on the `mc/26.1` branch.

```powershell
# Build & test Fabric
.\gradlew.bat build

# Build & test NeoForge
.\gradlew.bat -p neoforge build
```

Output jars:
- Fabric: `build/libs/[26.1.2]StreamShield-1.1.5-fabric.jar`
- NeoForge: `neoforge/build/libs/[26.1.2]StreamShield-1.1.5-neoforge.jar`

---

## CI / Releases

GitHub Actions (see [`.github/workflows/build.yml`](.github/workflows/build.yml)) builds and tests both **Fabric** and **NeoForge** on every push/PR to `main` and `mc/26.1`. Pushing a version tag (`v*`) verifies `mod_version`, extracts release notes from [`docs/CHANGELOG.md`](docs/CHANGELOG.md), and publishes a **GitHub Release** with both jars attached.

---

## License & Attribution

This project is licensed under the **MIT License** — see [`LICENSE`](LICENSE).

StreamShield includes code ported from [obs-overlay](https://github.com/zziger/obs-overlay) by **zziger (Artem Dzhemesiuk)**, also licensed under the **MIT License**. Original copyright and license notices are preserved in [`NOTICE.txt`](src/main/resources/NOTICE.txt) and [`licenses/OBS_OVERLAY_LICENSE.txt`](licenses/OBS_OVERLAY_LICENSE.txt), and are bundled inside every release jar.
