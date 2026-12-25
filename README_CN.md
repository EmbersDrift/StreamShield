<div align="center">

<img src="Icon.png" alt="StreamShield Icon" width="128" />

# StreamShield

**面向 Minecraft 直播安全的纯客户端隐私保护与 OBS 遮罩模组**

**[English](README.md) | [简体中文](README_CN.md)**

[![Version](https://img.shields.io/badge/version-1.1.5-2ea44f?style=flat-square)](docs/CHANGELOG.md)
[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.11%20%7C%2026.1.2-3b82f6?style=flat-square)](https://github.com/EmbersDrift/StreamShield/releases)
[![Loaders](https://img.shields.io/badge/Loader-Fabric%20%7C%20NeoForge-f59e0b?style=flat-square)](#运行要求与兼容性)
[![License](https://img.shields.io/badge/License-MIT-6366f1?style=flat-square)](LICENSE)
[![Build](https://github.com/EmbersDrift/StreamShield/actions/workflows/build.yml/badge.svg)](https://github.com/EmbersDrift/StreamShield/actions/workflows/build.yml)

</div>

---

**StreamShield**（模组 ID：`live_hider`）是一款**纯客户端** Minecraft 模组，旨在防止直播或录屏过程中意外泄露敏感信息。它由两层互补能力组成：

1. **客户端显示内容重写** — 仅在本地匿名化玩家名、重写计分板、遮蔽敏感词与服务器地址、归一化改名物品、过滤告示牌/书本/容器文本并遮蔽皮肤，不修改任何服务端数据。
2. **OBS 独立遮罩与捕获防护（Windows）** — 将指定 HUD 元素与私密配置界面重定向到独立遮罩层，做到**主播本地正常可见，OBS 游戏捕获画面不可见**。

> [!NOTE]
> 从 **v1.1.5** 开始，全新安装时所有隐私与遮罩开关**默认关闭**，避免未配置前意外改变界面。游戏内按 **`F8`**（或通过 **Mod Menu**）打开配置页按需启用，开播前建议先使用内置的**播前检查**确认 OBS 预览效果。

---

## 实机画面对比

### 1. OBS 遮罩 — 主播视角 vs. OBS 捕获画面

将计分板、主 HUD（血条/饥饿值/经验条/快捷栏）、字幕、聊天、TAB、标题、药水效果、F3 调试信息等敏感 HUD 留在主播本地视野中，同时从 OBS 游戏捕获画面中彻底剔除。

| 主播视角（原始 HUD） | OBS 捕获画面（开启遮罩） |
| :---: | :---: |
| ![原始 HUD](docs/default.jpg) | ![OBS 遮罩生效](docs/overlay.jpg) |
| 主播端完整可见（右侧计分板、底部主 HUD/快捷栏、右下角字幕） | 已重定向的 HUD 组件在直播捕获画面中完全隐藏 |

### 2. 计分板链式重写与服务器地址替换

按顺序执行计分板替换规则，支持跨颜色/渐变分段文本与资源包自定义 Unicode 图标，不破坏其余统计信息与原有格式。

| 处理前（原始计分板） | 处理后（重写计分板） |
| :---: | :---: |
| ![原始计分板](docs/default.jpg) | ![自定义计分板](docs/scoreboard.jpg) |
| 显示原始标题 `HOPLITE ROYALE` 与底部地址 `ip: hoplite.gg` | 标题重写为 `UHC`，底部 IP 替换为 `ip:custom`，场内玩家名同步匿名化为 `[Player]#...` |

### 3. 皮肤遮蔽与自身昵称隐藏

支持隐藏自身头顶名称，并将玩家皮肤替换为史蒂夫、指定替代皮肤或随机皮肤池（支持 Mojang、LittleSkin、Ely.by、URL 模板及本地 PNG 皮肤目录）。

| 原始皮肤（隐藏自身名称） | 皮肤遮蔽生效（Steve） |
| :---: | :---: |
| ![隐藏自身名称与原始皮肤](docs/name-hiding.jpg) | ![Steve 皮肤遮蔽](docs/skin-hiding.jpg) |
| 本地保留原始皮肤，隐藏自身头顶 ID | 客户端强制替换为 Steve 皮肤（支持自己与他人独立配置） |

### 4. 物品名归一化

对服务器或铁砧改过名的物品仅在客户端按原生本地化名称显示，不改动服务端物品 NBT、铁砧输入或改名消耗。

<div align="center">

![物品名归一化](docs/item-normalize.jpg)

*服务器自定义命名的罗盘在本地归一化显示为 `compass`，同时保留 Lore 提示与原始物品数据；背景中计分板重写与玩家名匿名化同步生效。*

</div>

---

## 核心功能

- **玩家名匿名化**
  - 为其他玩家分配局内稳定的匿名代号（默认 `[Player]#0000`），覆盖头顶名牌、TAB 列表、聊天栏与计分板。
  - **自身**与**其他玩家**各自拥有独立总开关。
  - 自身名称支持 `HIDE`（隐藏）、`CUSTOM`（自定义，支持 `§` 与 `&` 颜色格式代码及输入框实时预览，`&&` 表示字面量 `&`）、`RANDOM`（随机）模式。
  - 可选**聊天输入框脱敏**：打字时隐藏已知玩家名但不改变实际发送内容，按住 **`Left Alt`** 可临时查看真实输入。
- **内容遮蔽与多界面过滤**
  - 关键词/正则匹配（配备零分配 Aho-Corasick 预过滤加速），支持自动抓取并遮蔽当前服务器名与 IP。
  - 内置精简隐私预设与可选严格聊天过滤预设。
  - 独立可选的客户端显示过滤：**告示牌文本**（脱敏或完全隐藏）、**物品提示（Tooltip）**、**容器标题**与**书本阅读界面**。
- **计分板链式规则与规则助手**
  - 支持可排序的链式 `匹配词 → 替换词` 规则，兼容渐变色拆分文本、`unicode:U+...` 码点序列及带字体限定的 `glyph:namespace:font|U+...` 规则（详见 [docs/SCOREBOARD_UNICODE.md](docs/SCOREBOARD_UNICODE.md)）。
  - 内置计分板规则助手，提供实时字形预览与可选的重写前诊断采样。
- **物品名本地化归一化**
  - 通过物品原生翻译键与当前资源包解析显示名称，仅影响客户端渲染。
- **皮肤遮蔽**
  - 自己与他人均可独立选择 `ORIGINAL` / `STEVE` / `CUSTOM` / `RANDOM` 模式。
  - 支持 `MOJANG`、`LITTLESKIN`、`ELYBY`、`URL_TEMPLATE` 与 `LOCAL_FOLDER` 多种皮肤来源。
- **OBS 遮罩与捕获防护（Windows）**
  - 支持将 10 类 HUD 组件（`debug_menu`、`chat`、`chat_bar`、`player_list`、`subtitles`、`scoreboards`、`actionbar`、`title_subtitle`、`effects`、`main_hud`）及指定界面从 OBS 游戏捕获中剥离。
  - **配置界面捕获防护**：打开 StreamShield 配置页时自动启用锁定遮罩，确保私密设置停留在本地覆盖层，需显式确认后才恢复捕获。
  - **紧急遮罩（`F9`）**：游戏内一键开启/切换紧急捕获防护。
  - 针对缓存 HUD 帧（如部分第三方客户端）提供画面保持与防闪烁处理，支持 0×0 最小化自愈，且空遮罩帧自动跳过 OpenGL 合成以降低开销。
- **服务器独立预设、导入导出与播前检查**
  - 支持按服务器地址切换独立隐私预设、基于白名单的安全配置导入导出（导入前自动备份）以及内置播前自检页面。

---

## 默认快捷键

| 按键 | 功能 |
| --- | --- |
| `F8` | 打开 StreamShield 配置界面（无其他界面打开时） |
| `F9` | 切换紧急捕获防护遮罩（游戏内） |
| `Left Alt`（按住） | 临时在聊天输入框中显示真实玩家名 |

所有按键均可在 Minecraft 的 **控制 → 按键绑定** 中自由修改。

---

## 运行要求与兼容性

请下载与你当前 **Minecraft 版本**及**模组加载器**对应的 JAR 文件。

| 分支 | Minecraft | Java | Fabric | NeoForge |
| --- | --- | --- | :---: | :---: |
| `main` | `1.21.11` | `21+` | ✅ | ✅ |
| `mc/26.1` *（当前分支）* | `26.1.2` | `25+` | ✅ | ✅ |

| 加载器 | 必需依赖 | 可选 |
| --- | --- | --- |
| **Fabric** | Fabric Loader `>=0.19.3`、Fabric API、Architectury API `>=20.0.12`、Cloth Config `>=26.1.154` | Mod Menu |
| **NeoForge** | NeoForge `26.1.2.x`、Architectury API (NeoForge)、Cloth Config (NeoForge) | — |

> [!IMPORTANT]
> **OBS 遮罩**与**捕获防护**依赖 Windows 端 OpenGL 钩子，仅针对 **OBS 游戏捕获（Game Capture）** 设计；显示器捕获或窗口捕获无法保证排除遮罩层。正式开播前请务必在 OBS 预览中实测确认（参考 [docs/V1.1.3_ACCEPTANCE.md](docs/V1.1.3_ACCEPTANCE.md)）。

---

## 从源码构建

`mc/26.1` 分支需要 **JDK 25+**（Java 26 亦可）。

```powershell
# 构建并测试 Fabric 版本
.\gradlew.bat build

# 构建并测试 NeoForge 版本
.\gradlew.bat -p neoforge build
```

构建产物位置：
- Fabric：`build/libs/[26.1.2]StreamShield-1.1.5-fabric.jar`
- NeoForge：`neoforge/build/libs/[26.1.2]StreamShield-1.1.5-neoforge.jar`

---

## CI / 发布

GitHub Actions（见 [`.github/workflows/build.yml`](.github/workflows/build.yml)）会在 `main` 与 `mc/26.1` 的每次推送或 PR 时自动构建并测试 **Fabric** 与 **NeoForge** 双端产物；推送 `v*` 标签时会校验 `mod_version`、从 [`docs/CHANGELOG.md`](docs/CHANGELOG.md) 提取版本更新日志，并自动发布包含双端 JAR 的 **GitHub Release**。

---

## 许可与第三方声明

本项目基于 **MIT 许可**发布，详见 [`LICENSE`](LICENSE)。

本项目包含移植自 [obs-overlay](https://github.com/zziger/obs-overlay)（作者 **zziger / Artem Dzhemesiuk**，同样为 **MIT 许可**）的代码。遵循其许可条款，原始版权声明与许可文本已保留在 [`NOTICE.txt`](src/main/resources/NOTICE.txt) 与 [`licenses/OBS_OVERLAY_LICENSE.txt`](licenses/OBS_OVERLAY_LICENSE.txt) 中，并随发行 JAR 一同打包。
