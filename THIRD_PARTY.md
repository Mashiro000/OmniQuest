# 第三方源码与组件

| 项目 | OmniQuest 中的用途 | 来源 |
| --- | --- | --- |
| AppOpsNext | `core/appops` 中的 Quest 移植 | [AppOpsNext · GPL-3.0](https://github.com/1zumiii/AppOpsNext) |
| InstallerX-Revived | 安装器与隐藏 API 适配 | [InstallerX-Revived · GPL-3.0](https://github.com/wxxsfxyzm/InstallerX-Revived) |
| Shizuku | 服务端移植、无线 ADB 与 Rish | [Shizuku · Apache-2.0](https://github.com/RikkaApps/Shizuku) · [集成与二进制来源](docs/SHIZUKU_INTEGRATION.md) |
| Shizuku API | 客户端 API 与 Provider | [Shizuku-API · MIT](https://github.com/RikkaApps/Shizuku-API) |
| scrcpy | OmniLink 内置的 Android 手机端服务 | [scrcpy v5.0.1 · Apache-2.0](https://github.com/Genymobile/scrcpy/tree/v5.0.1) |
| QuestUI | Compose 空间控件与玻璃界面 | [QuestUI · GPL-3.0](https://github.com/Mashiro000/visionos-ui-for-quest) |
| Phosphor Icons | 权限管理图标 | [Phosphor Icons · MIT](https://github.com/phosphor-icons/core) |

内置许可文本见 [应用 assets](app/src/main/assets/licenses)。项目发行源码使用应用图标作为启动器回退显示。Meta Horizon Store 商品封面另有权利人。

| cast2-protocol | 系统 Quest Cast 的 XRSP／MGIK 协议参考 | [myers/quest-dev · MIT（包声明）](https://github.com/myers/quest-dev/tree/main/packages/cast2-protocol) |
| AccessibilityManager | 工具内置的无障碍服务管理、保活、局部关闭与崩溃恢复参考 | [luqijun9/AccessibilityManager](https://github.com/luqijun9/AccessibilityManager) |
| DiPlay | OmniLink 协议互联 `:core:carplay` 核心协议栈、副屏地图与空间导航 HUD 移植 | [shihabal3amri/DiPlay · GPL-3.0](https://github.com/shihabal3amri/DiPlay) |
| CarPlay for Android | 动态窗口物理尺寸（`widthPhysicalMm`）与图标密度校准参考 | [Marshmellow31/CarPlay-for-Android · GPL-3.0](https://github.com/Marshmellow31/CarPlay-for-Android) |
| CarLink / DiAuto | OmniLink 协议互联 `:core:androidauto` (AAP) 接收端参考 | [F-e-n-y-x/CarLink · AGPL-3.0](https://github.com/F-e-n-y-x/CarLink) |
| OpenHC | OmniLink 协议互联 `:core:hicar` 华为 HiCar 协议核心与平台层移植 | [GGBondLab/OpenHC · GPL-3.0](https://github.com/GGBondLab/OpenHC) |
| MiAuto | OmniLink 协议互联 `:core:carlink` ICCOA CarLink 窗口方向与适配参考 | [PiggyBackBayonet/MiAuto · AGPL-3.0](https://github.com/PiggyBackBayonet/MiAuto) |
| carone | OmniLink 协议互联 `:core:carlife` 百度 CarLife 协议与音视频引擎移植 | [taksssss/carone · GPL-3.0](https://github.com/taksssss/carone) |
| JmDNS | 协议互联局域网 mDNS 服务发现与广播 | [jmdns/jmdns · Apache-2.0](https://github.com/jmdns/jmdns) |
| SpeexDSP | CarPlay 语音与通话回声消除（`arm64-v8a`） | [xiph/speexdsp · BSD-3-Clause](https://gitlab.xiph.org/xiph/speexdsp) |

### Android TV AirPlay Receiver
[exgota/android-tv-airplay-receiver](https://github.com/exgota/android-tv-airplay-receiver/tree/9fccd794e39c2b2caef2659c52df578949cccc82) (GPL-3.0, see LICENSE).
Protocol library (with connection error handling), bundled Java resources in app/src/main/resources, network selection, receiver settings and Android audio/video renderers in app/src/main/java/io/github/airplayreceiver. Upstream notices retained. Used for ordinary screen mirroring, without support for protected content.
