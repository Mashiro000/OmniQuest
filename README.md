# OmniQuest

OmniQuest 是为 Meta Quest 和 Horizon OS 打造的原生工具箱与空间启动器。戴着头显就能安装和管理应用、调节游戏画质、给不同应用单独调音量，或把 Android 手机带进 Quest。工具首页集中展示常用功能，多项工具可以在独立的 Quest 2D 窗口中使用。

## Quest 3 实机截图

| 工具首页 | Omni 启动器 |
| --- | --- |
| ![Quest 3 上的 OmniQuest 工具首页](docs/screenshots/tools.jpg) | ![Quest 3 上的 Omni 启动器主屏幕](docs/screenshots/home.jpg) |

## 工具首页

| 工具 | 能做什么 |
| --- | --- |
| **Shizuku** | 内置针对 Quest 优化的 Shizuku 管理器与服务，支持头显内输入无线调试配对码、管理客户端授权、按条件尝试开机恢复，以及导出 Rish。可直接为 OmniQuest 的工具和兼容客户端提供服务。[集成说明](docs/SHIZUKU_INTEGRATION.md) |
| **InstallerX** | 在头显里打开本地安装包并查看应用信息，支持 APK 和分包安装，提供基于 Shizuku 的安装方式。 |
| **AppOpsNext 权限管理** | 按应用查看和调整 Android AppOps，集中检查应用操作的允许、忽略或默认状态。 |
| **OmniBoost** | 面向 Quest 的游戏性能配置工具，提供与 Quest Games Optimizer（QGO）同类的按游戏调校。可调渲染分辨率、刷新率、CPU／GPU 档位和注视点渲染，支持启动前应用配置、性能浮窗和单局复盘。 |
| **OmniLink** | 只需在 Quest 上安装 OmniQuest。Android 手机通过无线调试配对后，可以在 Quest 中镜像、操作手机及打开手机应用。Quest 画面也能投到同一局域网内的浏览器，观众用浏览器和邀请码加入。Quest 3 已验证整屏 3840 × 2160 输出，支持内部音频、截图和本地录制。系统窗口投屏的源分辨率由所选窗口决定。[实测记录](docs/QUEST_WEBCAST_VALIDATION.md) |
| **按键映射** | 把系统能交付给应用的机身按键、蓝牙手柄或键盘输入映射为快捷操作，可按规则区分短按、长按等触发方式。 |
| **应用音量** | 单独调节正在发声的应用，保留系统媒体音量。可以按应用和输出设备保存预设，并用场景和规则切换。 |
| **Omni 启动器** | 用 visionOS 风格的空间主屏幕浏览和分类启动 Quest 游戏、Android 应用和内置工具。连接手机后也能从启动器访问手机应用。 |

主应用还包含设备概览、已安装应用与文件管理、性能监控，以及 ADB 终端。Shizuku、AppOps、按键映射及游戏调校等功能取决于设备授权、系统版本和硬件支持。当前实机验证以 Quest 3 为主。

## 从源码构建

需要 JDK 21、Android SDK Platform 36、Android NDK r28c（`28.2.13676358`）和 Gradle Wrapper。OmniQuest 使用 [QuestUI](https://github.com/Mashiro000/visionos-ui-for-quest) 的 Compose 组件。以下命令在同一父目录下检出两份源码，并固定 QuestUI 到当前已验证版本。

```sh
git clone https://github.com/Mashiro000/OmniQuest.git
git clone https://github.com/Mashiro000/visionos-ui-for-quest.git
git -C visionos-ui-for-quest checkout 719af46d803f185f90feda733070d789dfa301ca
(cd visionos-ui-for-quest && ./scripts/prepare-quest-rime.sh)
cd OmniQuest
./gradlew :app:assembleDebug
```

QuestUI 的准备脚本会生成键盘所需的 Rime 和 Sherpa-ONNX 资源。执行 Gradle `clean` 后请重新运行该脚本。

如需指定其它 QuestUI 源码位置，传入 `-PquestUiDir=/path/to/quest-ui`。设置好 Android SDK 后，可在开启开发者模式和 USB 调试的头显上用 `./gradlew :app:installDebug` 安装调试版。

## 开源协议与致谢

OmniQuest 采用 [GNU GPL v3](LICENSE)。Shizuku、AppOpsNext、InstallerX-Revived、scrcpy 和 QuestUI 等上游项目保留各自的许可与署名。详见 [第三方源码与组件](THIRD_PARTY.md) 和应用内的开源许可页面。
