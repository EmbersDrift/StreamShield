**[English](README.md) | [简体中文](README.zh.md)**

# StreamShield

A **Minecraft (Fabric, 26.2) client mod** that keeps your stream safe. It anonymizes player names, normalizes item names, rewrites scoreboard/keyword content, obfuscates skins, and provides an OBS overlay layer for sensitive HUD information.

This directory is the internal Fabric 26.2 port used by Embers Client, maintained on `mc/26.2`. It includes the v1.1.4.1 text-privacy fixes and separate OpenGL and native Vulkan overlay paths. Configuration UI protection defaults to off. See [the compatibility report](docs/26.2_COMPATIBILITY.md) for the tested capture settings and remaining manual checks.

On **OpenGL**, disable **Capture third-party overlays** in OBS Game Capture properties. The existing swap hook is retained for low latency; enabling that OBS option can record its private layer.

On **native Vulkan**, Windows shows the private layer in a separate, click-through, capture-excluded overlay window. GPU readback is asynchronous, bounded to one in-flight frame and at most 60 updates per second. Windowed and borderless operation should be checked on the target computer; exclusive fullscreen and every shader/client combination are not certified.

## Features

- **Name anonymization** — real player names become `[Player]+#0000` (your own name can be `HIDE` / `CUSTOM` / `RANDOM`).
- **Item name normalization** — renamed items display their localized Minecraft name, including resource-pack translations.
- **Content redaction** — keyword/regex matching + auto-grab of the server's IP & name.
- **Scoreboard mapping** — chain keyword → replacement rules.
- **Skin obfuscation** — force Steve.
- **OBS overlay** — hide/redirect HUD elements to a dedicated overlay target.

## Screenshots

| Original | Name anonymization |
| --- | --- |
| ![Original](docs/default.jpg) | ![Hide player names](docs/name-hiding.jpg) |

| Skin obfuscation (Steve) | Custom scoreboard |
| --- | --- |
| ![Skin obfuscation](docs/skin-hiding.jpg) | ![Custom scoreboard](docs/scoreboard.jpg) |

| Item name normalization | OBS overlay (full) |
| --- | --- |
| ![Item name normalization](docs/item-normalize.jpg) | ![OBS overlay](docs/overlay.jpg) |

## Requirements

- Minecraft **26.2** (Fabric loader) + Java **25**
- Fabric API, Architectury, Cloth Config (see [`fabric.mod.json`](src/main/resources/fabric.mod.json))

## Build

Requires JDK 25+ (Java 26 works).

```powershell
gradlew.bat build
```

The jar is output to `build/libs/[26.2]StreamShield-1.1.4+26.2-fabric.jar`.

## CI / Releases

This is an internal Fabric branch. Its workflow builds Fabric only; the inherited `neoforge/` directory still targets 26.1.2 and is not a 26.2 port. Public release publishing is not part of the local compatibility work.

## Publishing to Modrinth

License is **MIT**  on Modrinth.

## License / Attribution

This project is released under the **MIT License**. See [`LICENSE`](LICENSE).

It contains code ported from [OBS Overlay](https://github.com/zziger/obs-overlay) by **zziger (Artem Dzhemesiuk)**, also under the **MIT License**. In accordance with its terms, the original copyright notice and permission notice are reproduced in [`NOTICE.txt`](src/main/resources/NOTICE.txt) and [`licenses/OBS_OVERLAY_LICENSE.txt`](licenses/OBS_OVERLAY_LICENSE.txt), and are bundled inside the jar.
