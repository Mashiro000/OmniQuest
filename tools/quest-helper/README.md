# OmniQuest 安装卸载助手

**[下载 Windows 版](https://github.com/Mashiro000/OmniQuest/raw/refs/heads/main/tools/quest-helper/downloads/OmniQuest-Helper-Windows.zip)　·　[下载 macOS 版](https://github.com/Mashiro000/OmniQuest/raw/refs/heads/main/tools/quest-helper/downloads/OmniQuest-Helper-macOS.zip)**

两个压缩包都内置 ADB。Windows 10/11 使用 .NET Framework 4.8，macOS 13 或更新系统支持 Intel 和 Apple 芯片。请从本仓库下载并核对 [SHA-256](downloads/SHA256SUMS)。Windows 程序未签名，Mac 应用为本地签名，未经 Apple 公证，系统可能显示安全提示。

## 使用

1. 解压 ZIP，打开「OmniQuest 安装卸载助手」。
2. 开启 Quest 开发者模式，用支持数据传输的 USB 线连接电脑。首次连接请戴上头显，允许这台电脑进行 USB 调试。只给信任的电脑授权。
3. 看到头显型号后选择操作。以后连接同一台已获授权的电脑，助手会自动识别，无需无线配对或填写 IP。

| 操作 | 效果 |
| --- | --- |
| 强制停止 | 立即停止头显上的 OmniQuest，保留应用数据。点击失灵时建议先试这个。 |
| 卸载 OmniQuest | 确认后停止并卸载正式版，清除该应用数据。 |
| 安装 / 更新至最新版 | 联网获取 [GitHub 最新正式版](https://github.com/Mashiro000/OmniQuest/releases/latest)，比对 APK 大小和 SHA-256，通过后覆盖安装。签名冲突时不会自动卸载旧版。 |

停止和卸载可离线使用。只操作正式版 `com.mashiro.omniquest`，不操作调试版或 OmniSpace。不会自动启动安装好的应用。

**如果头显已经无法点击**，请优先使用曾经获准进行 USB 调试的电脑。若显示“未授权”，当前电脑无法代替头显确认授权。助手无法绕过这个系统限制。若没有检测到设备，请确认只连接了一台 Android 设备，更换数据线或 USB 口，Windows 用户还需检查 Meta Quest ADB 驱动。下载失败时请确认电脑可以访问 GitHub 及其发布附件。

## 构建与测试

在装有 Xcode、Python 3、Pillow 和 Mono 的 Mac 上运行 `bash build.sh`。如使用 Unity 自带的 Mono，将 `MONO_ROOT` 设为其 MonoBleedingEdge 目录。脚本从 Google 获取平台工具并验证哈希，Windows 最新版变化时需先核对新版本及校验值。也可以通过 `MAC_TOOLS`、`WIN_TOOLS` 传入对应 ZIP。下载包保留了平台工具的 NOTICE，Mac 位于应用内的 Contents/Resources，Windows 与 EXE 同目录。

连接一台授权的 Quest 后可以在此目录运行以下测试。需要 Android SDK 35、Build Tools 36.0.0、JDK 和 Android 调试签名。测试包没有可执行代码，包名为 `com.mashiro.omniquest.helpertest`。

```sh
bash tests/prepare.sh
build/check
build/test build/fixture.apk
curl -fsSL https://api.github.com/repos/Mashiro000/OmniQuest/releases/latest -o build/release.json
mcs -define:HELPER_TEST -r:System.Web.Extensions -out:build/test.exe windows/Bridge.cs tests/Smoke.cs
mono build/test.exe build/release.json build/fixture.apk
```

`build/check` 仅读取设备状态。另加 `--update` 会实际下载并安装正式版。两个 fixture 测试只会操作独立测试包，Windows 后端在 Mac 下测试时使用 Mac 版 ADB。
