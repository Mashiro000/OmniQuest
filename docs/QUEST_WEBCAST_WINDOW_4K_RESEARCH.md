# Quest 网页投屏的单应用与 4K 能力

核对日期为 2026-12-04。

## Meta 官方投屏

- Meta VR Developer Hub（MVDH，原 MQDH）的 Cast 2.0 正式发布时列出 Full-Res、Widescreen 16:9 和 Cinematic 4K。现行文档将 Cinematic 16:9 描述为通过扩大渲染水平视场约 30° 得到的宽屏画面，并将 Maximum Resolution 定义为串流分辨率上限。[Cast 2.0 发布说明](https://developers.meta.com/vr/blog/quest-developer-updates-mqdh-47-preview-pdp-changes/) · [MVDH 调试工具](https://developers.meta.com/vr/documentation/spatial-sdk/ts-mqdh-media/)
- Horizon OS v76 起，MVDH 的 **View 2D apps** 能列出活跃的 2D 应用，并切换到其中一个进行投屏。开启后，画幅和眼睛选择控件禁用。录制进行中无法切换该功能。官方文档未给出此模式的 4K 输出保证，也未给出可从普通 APK 或网页调用的 Cast 2.0 / View 2D apps 接口。[MVDH 调试工具](https://developers.meta.com/vr/documentation/spatial-sdk/ts-mqdh-media/)

## Android 公开采集接口

- Android 14（API 34）起，标准 MediaProjection 授权界面支持由用户选择整屏或单应用。单应用共享排除状态栏、导航栏和其他系统界面。公开的 `createConfigForUserChoice()` 将选择交给用户，未提供按包名或 task ID 指定窗口的入口。每次会话需要重新获取用户授权。[Android MediaProjection 指南](https://developer.android.com/media/grow/media-projection) · [MediaProjectionConfig API](https://developer.android.com/reference/android/media/projection/MediaProjectionConfig)
- Meta 公开支持普通 Quest 应用在用户同意后通过 MediaProjection 做投屏、直播和屏幕共享。Horizon OS 的 XrRuntime 合成器直接向应用提供的 Surface 写帧并负责缩放，VirtualDisplay.resize 和留黑行为可能与原生 Android 不同。Meta 文档未确认 Quest 授权界面提供单应用选择，也未保证采集源的原生 4K。标准 Android 行为和 MVDH 的产品能力均无法代替这两项头显实测。[Meta Quest MediaProjection](https://developers.meta.com/vr/documentation/native/native-media-projection/)

## AOSP screenrecord 与 Quest 3 实测

- AOSP 主干的 `screenrecord` 镜像物理显示器。`--display-id` 接受物理显示 ID，命令没有应用窗口或 task 选择项。`--size` 配置视频尺寸，能否使用指定尺寸取决于编码器，尺寸也无法证明源画面有对应的细节。主干默认录制 180 秒并允许 `--time-limit 0`，较旧版本可能把 180 秒同时作为上限，应以设备实现为准。[AOSP 主干源码](https://android.googlesource.com/platform/frameworks/av/+/refs/heads/main/cmds/screenrecord/screenrecord.cpp) · [AOSP Android 11 分支源码](https://android.googlesource.com/platform/frameworks/av/+/refs/heads/android11-mainline-extservices-release/cmds/screenrecord/screenrecord.cpp)
- 本地 Quest 3（API 34）执行 `screenrecord --output-format=h264 --size 3840x2160 --bit-rate 16000000 --time-limit 2 -` 返回退出码 0，输出含 IDR 帧，SPS 解析为 3840×2160、AVC High（profile_idc 100）、Level 6.0。设备的 `screenrecord --help` 提供物理 `--display-id`，未提供应用或 task 选择项。此次实测确认了短时编码输出的像素尺寸，原生画面细节、持续推流和浏览器播放仍需验证。测试未保留画面。

对 OmniQuest 而言，整屏 4K 已有设备端短时编码证据。真正的单应用网页投屏仍需确认 Quest 上的 MediaProjection 选择器与实际帧内容；若系统未提供单应用选择，公开的 `screenrecord` 参数无法补足该能力。
