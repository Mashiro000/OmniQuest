# OmniQuest

> [!IMPORTANT]
> ## 🖥️ OmniQuest 小帮手（电脑端一键激活与安装工具 · 当前最新 v2.0.0）
>
> **小帮手不会随每个头显 APK 版本同步更新，请直接在此处下载使用（适配所有 OmniQuest 2.x 版本）：**
>
> | 平台 | 下载包 | 说明 |
> | --- | --- | --- |
> | **Windows 安装版（推荐）** | [OmniQuest-Helper-Windows-2.0.0-Setup.exe](https://github.com/Mashiro000/OmniQuest/releases/download/v2.0.0/OmniQuest-Helper-Windows-2.0.0-Setup.exe) | 双击安装，开箱即用 |
> | **Windows 绿色便携版** | [OmniQuest-Helper-Windows-2.0.0-Portable.zip](https://github.com/Mashiro000/OmniQuest/releases/download/v2.0.0/OmniQuest-Helper-Windows-2.0.0-Portable.zip) | 解压即用，免安装 |
> | **macOS 通用版** | [OmniQuest-Helper-macOS-2.0.0.zip](https://github.com/Mashiro000/OmniQuest/releases/download/v2.0.0/OmniQuest-Helper-macOS-2.0.0.zip) | Apple Silicon + Intel 原生通用 |
>
> - **核心用途**：USB 连接头显后可**一键激活 ADB 权限与内置 Shizuku 服务**、安装/更新 OmniQuest APK、管理应用与文件、离线诊断。
> - **头显点不动？** 用数据线连接电脑，打开「OmniQuest 小帮手」，先点「强制停止」即可保留数据恢复。所有版本均内置 ADB，无需额外配置环境，全部报错提供中文引导。首次连接需开启开发者模式并在头显内允许 USB 调试。
> - [小帮手 2.0.0 更新日志](tools/quest-helper/CHANGELOG.md)　·　[使用说明与连接排查](tools/quest-helper/README.md)　·　[查看 v2.0.0 发布页](https://github.com/Mashiro000/OmniQuest/releases/tag/v2.0.0)

[English](README.en.md) · 简体中文

OmniQuest 是为 **Meta Quest / Horizon OS** 打造的头显管理应用和空间启动器。在一个界面里查看设备状态、管理游戏与应用、整理文件和下载、监控性能，也能打开专门为 Quest 适配的工具，把 Android 手机带进头显，或把 Quest 画面投到浏览器。

[下载最新版 OmniQuest APK](https://github.com/Mashiro000/OmniQuest/releases/latest)

## Quest 3 实机截图

![OmniQuest 2.0 智能优化主视觉大图](docs/screenshots/hero-v2.jpg)

| 应用管理 | Omni 控制中心 | 游戏调优（OmniBoost） |
| --- | --- | --- |
| ![OmniQuest 应用管理](docs/screenshots/apps-v2.jpg) | ![Omni 控制中心](docs/screenshots/control-center-v2.jpg) | ![OmniBoost 游戏调优](docs/screenshots/omniboost-v2.jpg) |

截图来自运行于 Quest 3 的应用窗口。OmniLink 中的网络信息已遮盖。

## 主界面与核心功能

| 模块 | 能做什么 |
| --- | --- |
| **设备** | 包含智能优化、设备状态、权限管理、应用管理与自启动管理；后台守护（OmniGuard）、无障碍管理与游戏调校（OmniBoost）统一整合在此。 |
| **应用** | 浏览、搜索和启动游戏与应用，按 VR、MR、2D、收藏和最近使用筛选；支持左右分栏查看详情、强制停止、卸载、APK 提取与自启动检查。 |
| **游戏调优** | 通过 OmniBoost 按游戏保存多套配置，调节渲染分辨率、刷新率、CPU／GPU 档位和注视点渲染，支持启动前自动应用与单局复盘建议。 |
| **文件** | 通过 OmniFiles 浏览本地与已配对 Android 手机文件，支持复制、移动、重命名、双向传输、解压、安装包备份恢复与独立分享。 |
| **工具** | 集中提供 Omni 启动器、OmniLink（电脑桌面串流、跨屏 UHID 键鼠、手机互联与网页投屏）、Omni 控制中心、OmniKey、应用音量、输入法、InstallerX 与 Shizuku。 |
| **设置** | 调整主题、液态玻璃与动效，管理输入法、权限、后台、控制中心磁贴与 ADB 等选项。 |

当前以 Quest 3 为主要实机验证设备。可读指标和需要系统授权的操作取决于头显型号、Horizon OS 版本及授权状态。

## 工具首页

![OmniQuest 工具首页正视图](docs/screenshots/tools.jpg)

| 工具 | 能做什么 |
| --- | --- |
| **Shizuku** | 内置针对 Quest 优化的 Shizuku 管理器与服务，支持头显内输入无线调试配对码、管理客户端授权、按条件尝试开机恢复，以及导出 Rish。可直接为 OmniQuest 的工具和兼容客户端提供服务。[集成说明](docs/SHIZUKU_INTEGRATION.md) |
| **InstallerX** | 在头显里打开本地安装包并查看应用信息，支持 APK、APKS、XAPK、APKM 等安装包，提供基于 Shizuku 的安装方式。 |
| **AppOpsNext 权限管理** | 按应用查看和调整 Android AppOps，集中检查应用操作的允许、忽略或默认状态。 |
| **OmniBoost** | 面向 Quest 的游戏性能配置工具，提供与 Quest Games Optimizer（QGO）同类的按游戏调校。可调渲染分辨率、刷新率、CPU／GPU 档位和注视点渲染，支持启动前应用配置、性能浮窗和单局复盘。 |
| **OmniLink** | 只需在 Quest 上安装 OmniQuest。Android 手机通过无线调试配对后，可以在 Quest 中镜像、操作手机及打开手机应用。Quest 画面也能投到同一局域网内的浏览器，观众用浏览器和邀请码加入。Quest 3 已验证整屏 3840 × 2160 输出，支持内部音频、截图和本地录制。系统窗口投屏的源分辨率由所选窗口决定。[实测记录](docs/QUEST_WEBCAST_VALIDATION.md) |
| **按键映射** | 把系统能交付给应用的机身按键、蓝牙手柄或键盘输入映射为快捷操作，可按规则区分短按、长按等触发方式。 |
| **应用音量** | 单独调节正在发声的应用，保留系统媒体音量。可以按应用和输出设备保存预设，并用场景和规则切换。 |
| **Omni 启动器** | 用 visionOS 风格的空间主屏幕浏览和分类启动 Quest 游戏、Android 应用和内置工具。连接手机后也能从启动器访问手机应用。 |

### 工具实机截图

| [Shizuku](https://github.com/RikkaApps/Shizuku) | [InstallerX](https://github.com/wxxsfxyzm/InstallerX-Revived) | [AppOpsNext](https://github.com/1zumiii/AppOpsNext) |
| --- | --- | --- |
| ![Shizuku](docs/screenshots/shizuku.jpg) | ![InstallerX](docs/screenshots/installerx.jpg) | ![AppOpsNext](docs/screenshots/appopsnext.jpg) |
| **[无障碍管理](https://github.com/luqijun9/AccessibilityManager)** | **设置中心** | **OmniLink** |
| ![无障碍管理](docs/screenshots/accessibility.jpg) | ![设置中心](docs/screenshots/settings.jpg) | ![OmniLink](docs/screenshots/omnilink.jpg) |
| **OmniFiles 文件管理** | **应用音量** | **OmniKey** |
| ![OmniFiles 文件管理](docs/screenshots/files.jpg) | ![应用音量](docs/screenshots/app-volume.jpg) | ![OmniKey](docs/screenshots/omnikey.jpg) |
| **OmniGuard 智域守护** | **Omni 启动器** | **OmniSpace HUD** |
| ![OmniGuard 智域守护](docs/screenshots/omniguard.jpg) | ![Omni 启动器](docs/screenshots/home.jpg) | ![OmniSpace HUD](docs/screenshots/omnispace.jpg) |

OmniSpace HUD 为独立的实验模块。截图时关闭了透视背景。

## Omni 启动器主屏幕

![Omni 启动器主屏幕正视图](docs/screenshots/home.jpg)

从独立的空间主屏幕访问 Quest 游戏、Android 应用和内置工具。与 Android 手机配对后，还能从这里启动手机应用。

## 使用的组件库

**OmniQuest 使用了 [QuestUI（visionos-ui-for-quest）](https://github.com/Mashiro000/visionos-ui-for-quest)**。QuestUI 是面向 Horizon OS 2D 应用的 Kotlin／Jetpack Compose 组件库。OmniQuest 用它实现 visionOS 风格的玻璃材质、空间控件、导航、弹窗与输入组件。

## 从源码构建

需要 JDK 21、Android SDK Platform 36、Android NDK r28c（`28.2.13676358`）和 Gradle Wrapper。以下命令在同一父目录下检出两份源码，并固定 QuestUI 到当前已验证版本。

```sh
git clone https://github.com/Mashiro000/OmniQuest.git
git clone https://github.com/Mashiro000/visionos-ui-for-quest.git
git -C visionos-ui-for-quest checkout ffe907bb0a4961eb58dab881582dc013c03ab8df
(cd visionos-ui-for-quest && ./scripts/prepare-quest-rime.sh)
cd OmniQuest
./gradlew :app:assembleDebug
```

QuestUI 的准备脚本会生成键盘所需的 Rime 和 Sherpa-ONNX 资源。执行 Gradle `clean` 后请重新运行该脚本。

如需指定其它 QuestUI 源码位置，传入 `-PquestUiDir=/path/to/quest-ui`。设置好 Android SDK 后，可在开启开发者模式和 USB 调试的头显上用 `./gradlew :app:installDebug` 安装调试版。

## 开源协议与致谢

OmniQuest 采用 [GNU GPL v3](LICENSE)。Shizuku、AppOpsNext、InstallerX-Revived、scrcpy 和 QuestUI 等上游项目保留各自的许可与署名。详见 [第三方源码与组件](THIRD_PARTY.md) 和应用内的开源许可页面。
