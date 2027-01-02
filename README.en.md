# OmniQuest

> [!IMPORTANT]
> ## 🖥️ OmniQuest Companion (PC One-Click Activation & Installer · Latest v2.0.0)
>
> **The Companion app does not update with every headset APK release — download it directly here (compatible with all OmniQuest 2.x builds):**
>
> | Platform | Download | Notes |
> | --- | --- | --- |
> | **Windows Installer (Recommended)** | [OmniQuest-Helper-Windows-2.0.0-Setup.exe](https://github.com/Mashiro000/OmniQuest/releases/download/v2.0.0/OmniQuest-Helper-Windows-2.0.0-Setup.exe) | Single-file installer |
> | **Windows Portable** | [OmniQuest-Helper-Windows-2.0.0-Portable.zip](https://github.com/Mashiro000/OmniQuest/releases/download/v2.0.0/OmniQuest-Helper-Windows-2.0.0-Portable.zip) | Extract and run |
> | **macOS Universal** | [OmniQuest-Helper-macOS-2.0.0.zip](https://github.com/Mashiro000/OmniQuest/releases/download/v2.0.0/OmniQuest-Helper-macOS-2.0.0.zip) | Apple Silicon + Intel native |
>
> - **What it does**: Connect Quest over USB for **one-click ADB & built-in Shizuku activation**, APK install/update, file management, and offline diagnostics.
> - **Quest clicks stopped working?** Connect over USB, open **OmniQuest Companion (OmniQuest 小帮手)**, and choose **强制停止** to stop OmniQuest without deleting data. All packages bundle ADB and require Developer Mode + USB debugging authorization.
> - [Companion 2.0.0 release notes (中文)](tools/quest-helper/CHANGELOG.md)　·　[Guide (中文)](tools/quest-helper/README.md)　·　[v2.0.0 Release Page](https://github.com/Mashiro000/OmniQuest/releases/tag/v2.0.0)

English · [简体中文](README.md)

OmniQuest is a headset management app and spatial launcher for **Meta Quest and Horizon OS**. Check device status, manage games and apps, organize files and downloads, and monitor performance from one interface. Quest-specific tools also let you use an Android phone from inside the headset or cast your Quest view to a browser.

[Download the latest OmniQuest APK](https://github.com/Mashiro000/OmniQuest/releases/latest)

## Quest 3 screenshots

![OmniQuest 2.0 Smart Optimization hero banner](docs/screenshots/hero-v2.jpg)

| App management | Omni Control Center | Game tuning (OmniBoost) |
| --- | --- | --- |
| ![OmniQuest app management](docs/screenshots/apps-v2.jpg) | ![Omni Control Center](docs/screenshots/control-center-v2.jpg) | ![OmniBoost game tuning](docs/screenshots/omniboost-v2.jpg) |

These screenshots were captured on Quest 3. Network details are redacted in the OmniLink screenshot.

## Main interface and core features

| Area | What you can do |
| --- | --- |
| **Device** | Smart Optimization, Device Status, Permissions Manager, App & Startup Management, plus consolidated Background Guard (OmniGuard), Accessibility Manager, and Game Tuning (OmniBoost). |
| **Apps** | Search and launch games and apps, filter by VR, MR, 2D, favorites, or recent use, inspect details in a split pane, force-stop, uninstall, extract APKs, and review startup entries. |
| **Game tuning** | Save up to four named OmniBoost profiles per game for rendering resolution, refresh rate, CPU/GPU levels, and foveated rendering, with launch-time apply and post-session advice. |
| **Files** | Browse local and paired Android phone storage in OmniFiles with two-way copy/move, renaming, archive extraction, package backup/restore, and sharing. |
| **Tools** | Open Omni Launcher (with real-time 3D parallax window for 2D apps), OmniLink (Mac/Windows streaming, cross-screen UHID input, phone mirror, web cast), Omni Control Center, OmniKey, Per-app Volume, Keyboard, InstallerX, and Shizuku. |
| **Settings** | Adjust themes, Liquid Glass effects, animations, Control Center tiles, keyboard, permissions, background behavior, and ADB settings. |

Quest 3 is the primary device used for hardware testing. Available metrics and privileged actions depend on the headset model, Horizon OS version, and granted permissions.

## Tools

![Front-on view of the OmniQuest Tools page](docs/screenshots/tools.jpg)

| Tool | What you can do |
| --- | --- |
| **Shizuku** | Use the built-in Quest-adapted Shizuku service and manager. Pair wireless debugging from the headset, manage client authorization, export Rish, and optionally attempt to restart the service after boot. [Integration notes in Chinese](docs/SHIZUKU_INTEGRATION.md) |
| **InstallerX** | Inspect and install local APK, APKS, XAPK, and APKM packages on the headset. Shizuku-based installation is available. |
| **AppOpsNext** | Review and manage Android AppOps per app, including whether an operation is allowed, ignored, or left at its default. |
| **OmniBoost** | Tune individual games with controls similar to Quest Games Optimizer (QGO). Set rendering resolution, refresh rate, CPU and GPU levels, and foveated rendering. Apply profiles before launching a game and use the performance overlay and session reports. |
| **OmniLink** | Install OmniQuest on the headset, then pair an Android phone through wireless debugging to mirror and control it or open its apps in Quest. Viewers on the same local network can watch the Quest cast in a browser using an invite code. Full-screen 3840 × 2160 output was verified on Quest 3. Internal audio, screenshots, and local recording are available. Window casting uses the source resolution of the selected window. [Casting tests in Chinese](docs/QUEST_WEBCAST_VALIDATION.md) |
| **Key mapping** | Bind supported headset buttons, Bluetooth controller buttons, or keyboard keys to shortcuts, with rules for triggers such as short and long presses. |
| **Per-app volume** | Adjust the volume of individual apps while keeping system media volume independent. Save presets by app and output device and switch them with scenes and rules. |
| **Omni Launcher** | Browse and launch Quest games, Android apps, and built-in tools from a visionOS-style home screen. When a phone is paired, the launcher can also open its apps. |

### Quest 3 tool screenshots

| [Shizuku](https://github.com/RikkaApps/Shizuku) | [InstallerX](https://github.com/wxxsfxyzm/InstallerX-Revived) | [AppOpsNext](https://github.com/1zumiii/AppOpsNext) |
| --- | --- | --- |
| ![Shizuku](docs/screenshots/shizuku.jpg) | ![InstallerX](docs/screenshots/installerx.jpg) | ![AppOpsNext](docs/screenshots/appopsnext.jpg) |
| **[Accessibility Manager](https://github.com/luqijun9/AccessibilityManager)** | **Settings** | **OmniLink** |
| ![Accessibility Manager](docs/screenshots/accessibility.jpg) | ![Settings](docs/screenshots/settings.jpg) | ![OmniLink](docs/screenshots/omnilink.jpg) |
| **OmniFiles** | **Per-app Volume** | **OmniKey** |
| ![OmniFiles](docs/screenshots/files.jpg) | ![Per-app Volume](docs/screenshots/app-volume.jpg) | ![OmniKey](docs/screenshots/omnikey.jpg) |
| **OmniGuard** | **Omni Launcher** | **OmniSpace HUD** |
| ![OmniGuard](docs/screenshots/omniguard.jpg) | ![Omni Launcher](docs/screenshots/home.jpg) | ![OmniSpace HUD](docs/screenshots/omnispace.jpg) |

OmniSpace HUD is a separate prototype. Passthrough was disabled for its screenshot.

## Omni Launcher home screen

![Front-on view of the Omni Launcher home screen](docs/screenshots/home.jpg)

Open Quest games, Android apps, and built-in tools from a separate spatial window.

## Built with QuestUI

OmniQuest uses **[QuestUI (visionos-ui-for-quest)](https://github.com/Mashiro000/visionos-ui-for-quest)**, a Kotlin and Jetpack Compose library for Horizon OS 2D apps. It provides the visionOS-style glass surfaces, spatial controls, navigation, dialogs, and input components used in OmniQuest.

## Build from source

You need JDK 21, Android SDK Platform 36, Android NDK r28c (`28.2.13676358`), and the included Gradle Wrapper. Clone both repositories under the same parent directory and check out the tested QuestUI revision.

```sh
git clone https://github.com/Mashiro000/OmniQuest.git
git clone https://github.com/Mashiro000/visionos-ui-for-quest.git
git -C visionos-ui-for-quest checkout ffe907bb0a4961eb58dab881582dc013c03ab8df
(cd visionos-ui-for-quest && ./scripts/prepare-quest-rime.sh)
cd OmniQuest
./gradlew :app:assembleDebug
```

The QuestUI preparation script generates the Rime and Sherpa-ONNX keyboard resources. Run it again after Gradle `clean`. To use a different QuestUI source directory, pass `-PquestUiDir=/path/to/quest-ui`.

With the Android SDK configured and Developer Mode and USB debugging enabled on the headset, run `./gradlew :app:installDebug` to install the debug build.

## License and credits

OmniQuest is licensed under the [GNU GPL v3](LICENSE). Shizuku, AppOpsNext, InstallerX-Revived, scrcpy, QuestUI, and other upstream projects retain their respective licenses and attribution. See [third-party components](THIRD_PARTY.md) and the in-app open-source licenses screen.
