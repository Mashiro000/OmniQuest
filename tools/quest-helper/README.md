# OmniQuest 小帮手（OmniQuest Companion）

[查看 2.2.0 更新日志](CHANGELOG.md)

OmniQuest 小帮手是面向 Meta Quest 用户的原生桌面端配套工具，各平台均严格采用官方原生界面框架与系统设计规范开发：

- **macOS 版**：采用 Apple 官方 **SwiftUI + AppKit** 原生构建，遵循 macOS「系统设置（System Settings）」官方视觉与交互设计（原生 `NavigationSplitView` 侧边栏、分组表单、统一工具栏与系统浅色 / 深色模式自适应）。
- **Windows 版**：采用 Microsoft 官方 **WinUI 3（Windows App SDK / .NET 8）** 原生构建，遵循 Windows 11「设置」与 Fluent Design 规范（原生 `MicaBackdrop` 云母背景、`NavigationView`、系统设置卡片与 Windows 浅色 / 深色主题自适应）。

两个平台的压缩包均已内置官方 ADB 与校验组件，无需安装 Android Studio、.NET、Node.js 或命令行工具。下载 → 解压 → 双击打开 → 插入 USB 数据线即可使用。请从本仓库下载并核对 [SHA-256](downloads/SHA256SUMS)。

## 功能板块

| 板块 | 说明 | 是否需要联网 |
| --- | --- | --- |
| **设备概览** | 自动识别已连接 Quest 的型号、系统版本、序列号、电池电量、存储空间及 OmniQuest 状态；支持一键激活 ADB 权限与内置 Shizuku 服务、连接自动激活、强制停止（保留数据）与紧急暂停按键映射。 | 离线可用 |
| **应用** | 从 [GitHub 正式版](https://github.com/Mashiro000/OmniQuest/releases) 下载、校验 SHA-256 并安全安装 / 更新 OmniQuest，支持安装本地 `.apk`（含拖拽安装），以及查看、启动、停止、导出 APK 与卸载头显内应用。 | 本地操作离线可用，在线下载需联网 |
| **文件与媒体** | 快速访问头显 `Download`、截图、录屏及内部存储目录，支持文件搜索、新建文件夹、导出到电脑以及拖拽文件上传。 | 离线可用 |
| **连接电脑** | 开启局域网服务广播（`_omniquest-pc._tcp`），供同一 Wi-Fi 下的头显直接发现电脑，并提供电脑剪贴板文本一键快传至头显。 | 局域网可用 |
| **工具与诊断** | 支持局域网无线 ADB 直连、一键离线连接诊断、复制诊断报告、重启内置 ADB 服务及查看第三方开源组件许可（NOTICE）。 | 离线可用 |

所有 ADB 与系统报错（如未授权、签名冲突、版本过低、存储空间不足等）均自动转换为清晰的中文说明与处理建议，并支持查看原始技术详情。

## 使用步骤

1. 完整解压 ZIP 压缩包到普通文件夹，双击打开「OmniQuest 小帮手」。
2. 在手机 Meta Horizon App 中开启 Quest 开发者模式，用支持数据传输的 USB 线连接电脑。
3. 首次连接请戴上头显，在弹窗中勾选「一律允许使用这台计算机进行调试」并点击「允许」。
4. 界面显示头显型号与已连接状态后，即可一键激活 ADB 服务或管理应用与文件。

## 构建与打包

### macOS 原生通用包构建（Apple Silicon + Intel）

环境要求：macOS 13+、Xcode Command Line Tools（Swift 5.9+）、Python 3 + Pillow。

在 `tools/quest-helper` 目录下运行：

```sh
bash build.sh
```

脚本会自动准备通用 `adb` 与 `NOTICE.txt`、生成 macOS `.icns` 图标、编译 `arm64 + x86_64` Universal 原生 `.app`、完成签名校验并打包至 `downloads/OmniQuest-Companion-macOS.zip`。

### Windows 原生 WinUI 3 构建与 CI

环境要求：Windows 10/11、.NET 8 SDK（含 Windows App SDK 构建组件）、Python 3 + Pillow。

仓库工作流 [`.github/workflows/build-companion.yml`](../../.github/workflows/build-companion.yml) 在 GitHub Actions 中同时自动构建：
- **macOS Universal 原生版**（`macos/` SwiftUI 工程）
- **Windows x64 原生绿色便携版**（`windows/OmniQuestCompanion.csproj` WinUI 3 自包含工程，内置 `adb.exe`、`AdbWinApi.dll`、`AdbWinUsbApi.dll`、`QuestVerifier.dex` 与 `NOTICE.txt`）

## 开源许可与第三方声明

本工具自有代码遵循仓库根目录 [LICENSE](../../LICENSE)。内置的 Android SDK Platform-Tools (`adb`) 保留 Google 官方 `NOTICE.txt`，随分发包一同提供，亦可在应用「工具与诊断 → 查看 NOTICE」中直接阅读。
