# StreamShield

[English](README.md) | [简体中文](README.zh.md)

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.11%20%7C%2026.1.2%20%7C%2026.2%20%7C%2026.3%20%7C%2026.4-brightgreen.svg)](https://github.com/EmbersDrift/StreamShield/releases)
[![Loaders](https://img.shields.io/badge/Loaders-Fabric%20%7C%20NeoForge-orange.svg)](https://github.com/EmbersDrift/StreamShield/releases)

**StreamShield** (mod ID: `live_hider`) is a client-side Minecraft privacy mod built for streamers and content creators. It combines a Windows **OBS-invisible overlay** (supporting both **OpenGL** and **native Vulkan**) with a high-performance **text, scoreboard, and skin sanitization pipeline**—so you can see what you need while your stream stays clean.

> **Safe by Default:** On a fresh install, **all privacy toggles and overlays start disabled (`false`)**. You will never get a surprise black screen or hidden HUD on first launch—press **`F8`** in-game to enable only what you need.

---

## Supported Versions & Backends

All 5 active branches support both **Fabric** and **NeoForge**.

| Minecraft | Branch | Java | Loaders | OBS Overlay Backends (Windows) |
| :--- | :--- | :--- | :--- | :--- |
| **1.21.11** | `main` | Java 21+ | Fabric, NeoForge | OpenGL |
| **26.1.2** | `mc/26.1` | Java 25+ | Fabric, NeoForge | OpenGL |
| **26.2** | `mc/26.2` | Java 25+ | Fabric, NeoForge | OpenGL + **Native Vulkan** |
| **26.3** | `mc/26.3` | Java 25+ | Fabric, NeoForge | OpenGL + **Native Vulkan** |
| **26.4** | `mc/26.4` | Java 25+ | Fabric, NeoForge | OpenGL + **Native Vulkan** |

> **Cross-platform note:** The OBS-invisible overlay layer requires **Windows** (using native Win32/OpenGL/Vulkan capture-exclusion APIs). All text, chat, scoreboard, sign, book, item, and skin privacy features work on **Windows, macOS, and Linux**.

---

## OpenGL & Native Vulkan Dual-Backend Architecture

StreamShield automatically detects your active Minecraft graphics backend and selects the matching privacy overlay pipeline:

### 1. OpenGL Backend (`1.21.11` – `26.4`)
- Redirects selected HUD elements (F3 debug screen, chat, chat input, Tab list, scoreboard, etc.) to an offscreen framebuffer composited after OBS Game Capture hooks `wglSwapBuffers`.
- Includes zero-draw empty-frame skipping, `glScissor` dirty-region clipping, `0×0` minimize/fullscreen self-healing, and a swap-present watchdog to prevent silent HUD disappearance.
- **OBS Setup:** Use **Game Capture** and **uncheck** *"Capture third-party overlays (such as steam)"* in the Game Capture properties.

### 2. Native Vulkan Backend (`26.2` – `26.4`, Original Implementation)
- Uses a dedicated layered Win32 top-level window protected with `SetWindowDisplayAffinity(WDA_EXCLUDEFROMCAPTURE)`—visible to you, completely invisible to OBS Game/Window/Display Capture.
- Powered by asynchronous fenced GPU readback, 64-bit SWAR pixel conversion, `UpdateLayeredWindowIndirect` dirty-rectangle uploads, and `SetWindowSubclass` instant hide-on-drag/resize with automatic restore on release.
- **Usage Notes:**
  - Run Minecraft in **Windowed** or **Borderless Fullscreen** mode for the layered overlay window to appear above the game.
  - **NeoForge (`26.2` – `26.4`) + Vulkan:** Because NeoForge's default early loading window uses an OpenGL context, set `earlyWindowControl = false` in `config/fml.toml` when running Vulkan.

---

## Key Features

### Privacy & Redaction Pipeline
- **Player Name Anonymization:** Hide, customize, or randomize your own name and other players' names across chat, Tab list, nametags, and chat input.
- **Keyword, Regex & Server IP Redaction:** Built-in, strict, and custom word/regex lists with automatic current server address detection and replacement.
- **Scoreboard Rule Chain & Helper:** Ordered rewrite rules with cross-style matching, `unicode:` / `glyph:` resource-pack character matching, live glyph preview, and a one-click **Scoreboard Sample Helper** to capture live scoreboard lines.
- **World & UI Text Sanitization:** Optional item name normalization, item tooltip filtering, container title filtering, sign text filtering/blanking, and book text sanitization.
- **Multi-Source Skin Privacy:** Override your own or other players' skins with Steve, a fixed custom skin, or a randomized pool from **Mojang**, **LittleSkin**, a **custom URL template**, or a **local folder**.
- **Capture Shield (`F9`) & Server Profiles:** Emergency capture shield hotkey to mask sensitive screens/config UIs from OBS, plus per-server privacy profiles with JSON import/export.

### Vanilla-Style 6-Tab Config UI (`F8`)
Redesigned to blend seamlessly with Minecraft's native menu aesthetic:
1. **Live Overlay:** Live status card (OpenGL/Vulkan readiness), common HUD toggles upfront, advanced HUDs & auto-hide neatly folded.
2. **Text & World:** Redaction & server IP, items & containers, signs & books.
3. **Players & Skins:** Organized by *Yourself*, *Other Players*, and *Skin Sources & Pool* with localized cycle buttons.
4. **Scoreboard Rules:** Direct access to the Scoreboard Helper, rule summaries directly in collapsed headers, and live glyph preview slots.
5. **Shield & Profiles:** `F9` Capture Shield controls and per-server profile management / import & export.
6. **Checks & Debug:** Pre-stream status summary, live redaction preview, safe diagnostic report export, and developer troubleshooting tools.

### Zero-Compromise Performance
- **Text Hot Path:** Zero-allocation Aho-Corasick DFA pre-filter (`LiteralFastFilter`), version-stamped 256-entry scoreboard component cache, lock-free sampling ring, copy-on-write `SafeText`, and 5-second local skin path caching (zero render-thread disk I/O).
- **Graphics Hot Path:** Lock-free lifecycle reads, zero-GL empty frames on OpenGL, 64-bit SWAR + direct `MemoryUtil` pixel conversion and tight dirty-rect DWM uploads on Vulkan.

---

## Installation

1. Install **Fabric Loader** or **NeoForge** for your target Minecraft version.
2. Download the matching `StreamShield` JAR from [GitHub Releases](https://github.com/EmbersDrift/StreamShield/releases).
3. Install required dependencies:
   - **Fabric:** Fabric API, Cloth Config, Architectury API *(Mod Menu optional)*
   - **NeoForge:** Cloth Config, Architectury API
4. Launch the game and press **`F8`** to open StreamShield settings (`F9` toggles the Capture Shield).

---

## Building from Source

```bash
# Fabric
./gradlew test build

# NeoForge
./gradlew -p neoforge test build
```

Artifacts are output to `build/libs/` (Fabric) and `neoforge/build/libs/` (NeoForge).

---

## License & Attribution

StreamShield is licensed under the **MIT License** (see [LICENSE](LICENSE)).

- **Upstream Attribution (MIT):** The early OpenGL HUD redirection concept and initial `wglSwapBuffers` hook foundation were ported from [obs-overlay](https://github.com/zziger/obs-overlay) by **zziger** under the MIT License.
- **Original StreamShield Work:** All subsequent architecture and features are original implementations by the StreamShield authors, including:
  - Full port and maintenance across **Minecraft 1.21.11, 26.1.2, 26.2, 26.3, and 26.4** (`GuiGraphicsExtractor`, SDL3, RenderPearl, `GuiPipeline`) for both **Fabric and NeoForge**;
  - The **native Vulkan capture-excluded overlay system** for MC 26.2–26.4 (Win32 `WDA_EXCLUDEFROMCAPTURE` layered window, async fenced GPU readback, 64-bit SWAR + `UpdateLayeredWindowIndirect` dirty-rect submission, drag/resize hide-and-restore);
  - The entire **text, scoreboard, sign, item, book, and multi-source skin privacy pipeline**, Aho-Corasick performance engine, `F9` Capture Shield, per-server profiles, and the redesigned **6-tab vanilla-style UI**.