# StreamShield

[English](README.md) | [简体中文](README.zh.md)

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.11%20%7C%2026.1.2%20%7C%2026.2%20%7C%2026.3%20%7C%2026.4-brightgreen.svg)](https://github.com/EmbersDrift/StreamShield/releases)
[![Loaders](https://img.shields.io/badge/Loaders-Fabric%20%7C%20NeoForge-orange.svg)](https://github.com/EmbersDrift/StreamShield/releases)

**StreamShield**（模组 ID：`live_hider`）是一款面向主播与视频创作者的 Minecraft 纯客户端隐私保护模组。它结合了 Windows **OBS 不可见防录屏叠加层**（同时支持 **OpenGL** 与 **原生 Vulkan**）以及高性能的**文本、计分板与皮肤脱敏管线**——让你自己看得清清楚楚，同时直播画面干净无泄露。

> **新手友好（默认全关）：** 新安装时，**所有隐私开关与遮罩默认均为关闭（`false`）**，不会一进游戏就黑屏或找不到界面。进入游戏后按 **`F8`** 即可按需开启。

---

## 支持版本与图形后端

全部 5 个活跃分支均已提供 **Fabric** 与 **NeoForge** 双端支持：

| Minecraft 版本 | 分支 | Java 要求 | 支持加载器 | OBS 防录屏叠加层后端（Windows） |
| :--- | :--- | :--- | :--- | :--- |
| **1.21.11** | `main` | Java 21+ | Fabric、NeoForge | OpenGL |
| **26.1.2** | `mc/26.1` | Java 25+ | Fabric、NeoForge | OpenGL |
| **26.2** | `mc/26.2` | Java 25+ | Fabric、NeoForge | OpenGL + **原生 Vulkan** |
| **26.3** | `mc/26.3` | Java 25+ | Fabric、NeoForge | OpenGL + **原生 Vulkan** |
| **26.4** | `mc/26.4` | Java 25+ | Fabric、NeoForge | OpenGL + **原生 Vulkan** |

> **跨平台说明：** OBS 防录屏叠加层依赖 Windows 原生防捕获接口，仅在 **Windows** 上生效；所有文本、聊天、计分板、告示牌、书本、物品与皮肤脱敏功能在 **Windows、macOS 和 Linux** 上均可正常使用。

---

## OpenGL 与原生 Vulkan 双后端架构

StreamShield 会自动识别当前游戏使用的图形后端，并启用对应的防录屏叠加管线：

### 1. OpenGL 后端（`1.21.11` – `26.4`）
- 将选定的 HUD（F3 调试信息、聊天记录、聊天输入栏、Tab 玩家列表、计分板等）重定向到独立离屏帧缓冲，并在 OBS 游戏捕获截取 `wglSwapBuffers` 之后再合成显示给主播。
- 内置空帧零 GL 调用跳过、`glScissor` 局部裁剪、`0×0` 最小化/全屏自愈以及换帧看门狗（防止 HUD 静默消失）。
- **OBS 设置要点：** 请使用 **游戏捕获（Game Capture）**，并在属性中**取消勾选「采集第三方叠加层（Capture third-party overlays）」**。

### 2. 原生 Vulkan 后端（`26.2` – `26.4`，完全原创自研）
- 基于 Windows `SetWindowDisplayAffinity(WDA_EXCLUDEFROMCAPTURE)` 创建独立分层透明顶层窗口——主播屏幕正常可见，OBS 游戏捕获/窗口捕获/显示器捕获均完全不可见。
- 采用异步围栏 GPU 回读、64 位 SWAR 像素转换、`UpdateLayeredWindowIndirect` 局部脏矩形上传，并通过 `SetWindowSubclass` 实现窗口拖拽/缩放/最小化瞬间隐藏、松手后自动按新坐标恢复。
- **使用注意：**
  - 请在 **窗口化** 或 **无边框全屏** 模式下运行游戏，以确保独立叠加窗正常覆盖在游戏画面之上。
  - **NeoForge（`26.2` – `26.4`）+ Vulkan：** 由于 NeoForge 默认的早期加载窗口使用 OpenGL 上下文，运行 Vulkan 时请在 `config/fml.toml` 中将 `earlyWindowControl` 设为 `false`。

---

## 核心功能

### 文本、计分板与皮肤脱敏
- **玩家名匿名化：** 支持对自己和其他玩家的名称进行隐藏、自定义或随机别名替换，覆盖聊天、Tab 列表、头顶名牌与聊天输入框。
- **敏感词、正则与服务器 IP 屏蔽：** 内置词库、严格词库与自定义正则/词表，支持自动抓取并遮蔽当前服务器地址。
- **计分板链式规则与助手：** 支持多条有序规则、跨样式全量匹配、资源包字形（`unicode:` / `glyph:`）匹配与实时字形预览，内置一键**「从当前计分板抓取样本」**助手。
- **世界与界面文字净化：** 可选开启物品名归一化、物品提示框过滤、容器标题过滤、告示牌过滤/全部留白以及书本阅读净化。
- **多源皮肤替换：** 支持将自己或他人皮肤替换为史蒂夫、固定自定义皮肤，或从 **Mojang / LittleSkin / 自定义网址模板 / 本地文件夹** 随机池抽取。
- **防窥护盾（`F9`）与多服务器方案：** 按 `F9` 一键触发防窥护盾保护私密界面，支持按服务器地址自动切换隐私方案及 JSON 导入/导出。

### 全新 6 标签页原版风格配置界面（按 `F8` 打开）
与 Minecraft 原版菜单视觉无缝统一，按任务清晰分区：
1. **直播遮罩：** 顶部 1 行状态灯（显示 OpenGL/Vulkan 与就绪状态），常用 HUD 默认展开，更多 HUD 与进阶自动隐藏默认折叠。
2. **文字与世界：** 整合屏蔽词与服务器 IP、物品与容器、告示牌与书本。
3. **玩家与皮肤：** 按「自己」「其他玩家」「自定义皮肤来源与皮肤池」分组，全部枚举项中文化循环切换。
4. **计分板规则：** 顶部直达计分板规则助手，折叠标题直接显示红绿状态与 `原词 → 替换词` 摘要，展开自带暗槽字形预览。
5. **护盾与方案：** 集中管理 `F9` 防窥护盾与多服务器方案导入/导出。
6. **检测与调试：** 收口开播前状态摘要、脱敏效果实时预览、安全诊断报告导出及开发者排障工具。

### 无损极致性能
- **文本热路径：** 零分配 Aho-Corasick DFA 预过滤器（`LiteralFastFilter`）、256 项版本戳计分板组件缓存、无锁采样环、写时复制 `SafeText`，以及本地皮肤路径 5 秒缓存（彻底消除渲染线程磁盘 I/O）。
- **图形热路径：** 无锁生命周期读取、OpenGL 空帧零调用、Vulkan 64 位 SWAR + `MemoryUtil` 直址像素转换与紧致脏矩形局部提交。

---

## 安装方式

1. 为目标 Minecraft 版本安装 **Fabric Loader** 或 **NeoForge**。
2. 前往 [GitHub Releases](https://github.com/EmbersDrift/StreamShield/releases) 下载对应版本的 `StreamShield` JAR 文件。
3. 安装前置依赖：
   - **Fabric：** Fabric API、Cloth Config、Architectury API（可选 Mod Menu）
   - **NeoForge：** Cloth Config、Architectury API
4. 启动游戏后按 **`F8`** 打开设置界面（按 **`F9`** 切换防窥护盾）。

---

## 从源码构建

```bash
# Fabric
./gradlew test build

# NeoForge
./gradlew -p neoforge test build
```

构建产物分别位于 `build/libs/`（Fabric）和 `neoforge/build/libs/`（NeoForge）。

---

## 开源许可与致谢

StreamShield 采用 **MIT 许可证** 开源（详见 [LICENSE](LICENSE)）。

- **上游署名（MIT）：** 早期 OpenGL HUD 重定向与 `wglSwapBuffers` 钩子的基础思路移植自 **zziger** 的 [obs-overlay](https://github.com/zziger/obs-overlay)（MIT 许可）。
- **StreamShield 原创自研：** 其余全部核心架构与功能均为 StreamShield 原创实现，包括：
  - **Minecraft 1.21.11、26.1.2、26.2、26.3、26.4** 全系列架构迁移（含 `GuiGraphicsExtractor`、SDL3、RenderPearl、`GuiPipeline`）与 **Fabric + NeoForge** 双端完整适配；
  - 面向 MC 26.2–26.4 的 **原生 Vulkan 防录屏独立叠加窗口体系**（Win32 `WDA_EXCLUDEFROMCAPTURE` 分层透明窗、异步围栏 GPU 回读、64 位 SWAR + `UpdateLayeredWindowIndirect` 局部脏区提交、拖拽/缩放即时隐藏与恢复）；
  - 全套 **文本、计分板、告示牌、物品、书本与多源皮肤脱敏管线**、Aho-Corasick 性能优化引擎、`F9` 防窥护盾、多服务器方案系统及全新 **6 标签页原版风格 UI**。