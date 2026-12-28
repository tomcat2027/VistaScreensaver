# 极境屏保 · Vista Screensaver

[![License](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-green.svg)](https://developer.android.com/)
[![Release](https://img.shields.io/github/v/release/tomcat2027/VistaScreensaver)](https://github.com/tomcat2027/VistaScreensaver/releases)

开源 **4K HDR 航拍风光 Android TV 屏保**（`cn.hometv.vista`，Apache-2.0 协议）。可**完全独立运行**，也可作为同签名官方扩展与 [HomeTV 桌面](https://github.com/tomcat2027/HomeTV) 无缝联动。

Open-source **4K HDR aerial screensaver for Android TV** (`cn.hometv.vista`, Apache-2.0). Runs cleanly standalone **and** integrates seamlessly with [HomeTV](https://github.com/tomcat2027/HomeTV) via a strict same-signature bridge.

> **下载官方签名 APK / Download:** [Releases](https://github.com/tomcat2027/VistaScreensaver/releases/latest)

---

## 界面预览 · Screenshots

| 影院舞台首页（默认地球极光） | 底部五境卡片焦点联动（海洋） |
|---|---|
| ![Cinema Stage Hero](docs/screenshots/stage-hero.png) | ![Cinema Stage Ocean](docs/screenshots/stage-ocean.png) |

| 右侧三页签偏好抽屉（实时预览） | 实机播放（无边框地标字幕与时钟） |
|---|---|
| ![Display Drawer Preview](docs/screenshots/drawer-display.png) | ![Live Playback Overlay](docs/screenshots/player-live.png) |

---

## 核心特性 · Features

- **60 支精选苹果 4K HDR 片单（开箱即用）**：覆盖 **城市（15）、地球（12）、海洋（10）、风光（13）、海底（10）**，含昼夜属性标记（`30 day / 20 night / 10 any`）与 60 套时间轴中文地标解说，支持 `中文 / English / 关闭`。
- **昼夜智能匹配与非驱逐静默预热**：默认优先播放与当前昼夜相符且已缓存的影片；首帧渲染后静默预热最多 2 个后续镜头，预热预算严格受 `min(缓存上限 85%, 剩余可用空间)` 限制，**绝不驱逐**用户手动下载的离线片单。
- **硬件 `SurfaceView` HDR10 / HLG / Dolby Vision 管线**：基于 AndroidX Media3 `1.4.1`，始终使用 `SurfaceView`（而非 `TextureView`），静音且不抢占音频焦点（`handleAudioFocus = false`），不影响背景音乐播放。
- **开箱即用 `1080p SDR` 默认画质与自动兜底**：默认起播 `1080p SDR`（不支持 10-bit HEVC 的设备直落 8-bit H.264，规避假 HDR 偏色与慢启动；4K 旗舰电视可在偏好设置随时切换至 `自动` / `4K HDR·DV` / `4K SDR`），10 s 首帧超时自动降档（`4K HDR → 4K SDR → 1080p SDR → 1080p AVC`），HTTPS 逐跳重定向校验（最多 5 跳），本地 `SimpleCache` LRU 缓存（`512 MB / 1 GB / 2 GB / 4 GB`）、离线仅播模式与按分类下载/取消队列。
- **影院舞台首页与三页签抽屉**：5 张原创风景 WebP 背景（合计仅 272 KB），焦点切换 `360 ms` 平滑交叉淡入；右侧不透明三页签设置抽屉（`播放` / `显示` / `缓存与系统`），内置 16:9 实时叠加预览卡，全面优化遥控器 D-pad 焦点与 `Back` 拦截。
- **OLED 防烧屏保护与双入口支持**：三种无边框浮动叠加预设（`纯净画面` / `极简实景` / `氛围时钟`），字形贴合光晕保证对比度且不压暗画面，整像素步进漂移（≤ 12 dp）防止 `SurfaceView` 叠层裁切；同时提供标准系统屏保（`DreamService`）与前台播放器入口（兼容隐藏系统屏保设置的电视固件）。
- **零追踪与最小权限**：仅申请 `INTERNET`、`ACCESS_NETWORK_STATE` 两项权限，无统计上报、无设备标识外发、无 `CATEGORY_HOME` / 无障碍 / 悬浮窗权限。

### 遥控器快捷键 · Remote Controls

| 按键 | 主舞台首页 | 播放屏保时 |
|---|---|---|
| `← / →` | 浏览五境并实时切换背景 | 切换上一支 / 下一支航拍 |
| `↑ / ↓` | 在 Hero 按钮与五境卡片间切换 | 切换叠加样式（纯净 / 极简 / 氛围） |
| `OK / 确认` | 启动播放或启停当前分类 | 退出屏保 |
| `Menu / 菜单` | 打开/关闭右侧偏好设置抽屉 | — |
| `Back / 返回` | 关闭抽屉或退出应用 | 退出屏保 |

---

## 本地构建与测试 · Build & Test

环境要求：JDK 17 或 21（编译目标 Java 8 字节码）、Android SDK 36（`minSdk 26`，`targetSdk 34`）。

```sh
# 运行单元测试、Lint 与构建 Debug APK
./gradlew :vistaapp:testDebugUnitTest :vistaapp:lintDebug :vistaapp:assembleDebug

# 如需自行签名构建 Release APK（R8 + 资源压缩）
export ANDROID_KEYSTORE=/path/to/your.jks
export ANDROID_KEY_ALIAS=your_alias
export ANDROID_STORE_PASSWORD=***
export ANDROID_KEY_PASSWORD=***
./gradlew :vistaapp:testReleaseUnitTest :vistaapp:lintRelease :vistaapp:assembleRelease
```

Debug 包名为 `cn.hometv.vista.debug`，可与正式版共存；正式版包名为 `cn.hometv.vista`。

---

## 代码结构 · Architecture

```text
vistaapp/src/main/java/cn/hometv/vista/
├── data/      # 纯 Java 片单模型、HTTPS 白名单、偏好设置与数据源接口
├── poi/       # 纯 Java 地标词典与时间轴解析器
├── calendar/  # 轻量离线农历与节气读取（氛围时钟副行）
├── playback/  # Media3 SurfaceView 引擎、逐跳 HTTPS DataSource、SharedVistaCache、降级与预热策略
├── ui/        # 影院舞台、风景交叉淡入背景、海报卡片、三页签设置抽屉、播放页与 DreamService
└── bridge/    # 可选同签名 HomeTV 联动策略（SIGNATURE_MATCH）、一次性启动令牌与 VistaBridgeProvider
```

---

## 网络安全与隐私 · Security & Privacy

- 全局禁用明文流量（`cleartextTrafficPermitted="false"`）；仅针对 `sylvan.apple.com` 在系统根证书基础上额外信任 `@raw/apple_root_ca`（`Apple Root CA`）。
- 零 `TrustAll`、零主机名校验绕过。
- 严格最小权限：`INTERNET`、`ACCESS_NETWORK_STATE`。

---

## 开源协议与声明 · License & Attribution

- **源代码**：基于 [Apache License 2.0](LICENSE) 开源（含 AndroidX Media3 Apache-2.0 组件），详见 [NOTICE](NOTICE)。
- **净室实现**：本项目未复制任何 GPL-3.0 项目（如 AerialViews）的代码、文案或图标。
- **视频版权声明**：应用直接从 Apple 公开 HTTPS 地址（`sylvan.apple.com`）拉流播放，本项目及仓库**不托管、不代理、不分发**任何受版权保护的视频文件，相关视频版权归原权利人所有。

## 已知未测边界 · Known Untested Hardware Matrix

- 实体电视 4K 10-bit HDR10 / HLG / Dolby Vision 实屏输出与 AFR 切换闪屏
- 不同国内宽带运营商直连苹果 CDN 的首帧速度与码率稳定性
- 部分厂商定制 ROM 对系统 `DreamService` 设置入口的暴露情况
