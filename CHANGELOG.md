# OmniQuest 更新日志

## v2.0.1

OmniQuest 2.0.1 是一次聚焦 **引导激活流程重构、输入法显示修复、内置 Shizuku 授权修复、主屏幕性能优化与界面精简** 的稳定版更新。

### 一、首次引导流程重构与输入法修复

- **输入法方形裁切问题修复**：修复在引导页「你好，中文。」中通过 ADB 命令行启用/切换输入法时，Horizon OS 将输入法窗口错误锁定为 `360×355` 正方形导致右半边键盘被裁切的问题；改为统一经由系统「屏幕键盘」设置与系统输入法选择器完成启用和切换，同时在 `OmniQuestInputMethodService` 中补齐最小面板尺寸约束。
- **激活流程重新设计**：
  - 优先推荐通过电脑 **Omni 小帮手** 激活，并新增 **「打开设置」** 快捷按钮直达系统设置以开启开发者选项与 USB 调试，明确说明跳过不影响基础功能使用；
  - 头显内激活切换为与 OmniLink 一致的 **无线调试 6 位配对码** 流程：后台持续自动扫描本机配对服务，检测到后「立即连接」按钮自动亮起并弹出独立配对码窗口，不再依赖 `5555` 端口，规避无障碍服务或窗口遮挡导致系统 USB 调试弹窗无法点击的问题；
  - 精简按钮文案为单行排布并优化禁用态文字对比度。
- **首启弹窗时机治理**：修复首次进入播放片头视频动画期间提前弹出更新提示或连接检查弹窗的问题，严格等待片头动画完全播完后再放行；停止开机或回到前台时后台自动发起本地 ADB 连接，避免意外触发系统授权弹窗。

### 二、内置 Shizuku 授权与启动稳定性修复

- **修复第三方应用授权失败**：修复在内置 Shizuku 授权管理中给其他应用点击「始终允许」反复失败、第三方应用无法获取权限的问题（完善 `ShizukuConfigManager` 签名读取回退、修复多用户 `AppId` 校验、授权后主动补发 Binder，并补全 Release 版 R8 混淆规则）。
- **修复无线配对后连接旧端口报错**：无线调试配对完成后系统会即时更换连接端口，现支持自动排除失效的 mDNS 缓存端口并重试连接，同时兼容 `127.0.0.1` 与局域网 IP。
- **修复更新/重装后服务启动超时**：通过 `.pid` 与 `/proc/<pid>/fd` 精准识别并清理残留占用 `.lock` 文件的旧 `omniquest_shizuku` 实例，并将启动就绪等待时间放宽至 12 秒，避免热更新/重装后无法启动。

### 三、Omni 主屏幕性能优化（保留全部原有动画）

- **图标加载提速**：新增内存 + 磁盘无损二级图标缓存（`HomeIconDiskCache`，按应用更新时间与版本号自动校验失效）、6 并发协程池解码以及应用启动低优先级预热，大幅缩短每次打开主屏幕的图标加载等待时间。
- **翻页与编辑/拖动流畅度提升**：
  - 翻页期间按需挂载 Haze 离屏采样并去除双目立体层同帧双绘，显著降低翻页掉帧；
  - 消除编辑模式悬浮微摆与拖动图标时的全量 Compose 重组风暴，将邻居径向避让改为按帧积分的同参数弹簧驱动，完整保留原有微摆、径向让位、羽化与视差动画效果。

### 四、界面精简、移除性能悬浮栏与后台守护升级

- **全局移除性能悬浮栏 / 性能悬浮窗（HUD）**：彻底删除 `PerformanceHudBar` 与 `SpatialOverlayService`，同步清理设备状态、监控页、系统设置、QGO、控制中心及按键映射中的全部性能悬浮窗入口与模板，QGO 中保留「帧率复盘与建议」历史报告功能。
- **设置页重构与精简**：移除设置侧栏中的「功能矩阵」与「设备参数」，「后台与 ADB」更名为「启动与后台」；重写「ADB 与 Shizuku」页面，去除冗余的连接配置与命令日志，仅保留 **ADB / Shizuku 两项连接状态、对应连接按钮与「重新检测」**（Shizuku 已连接时 ADB 状态自动显示「已就绪」）。
- **后台守护（OmniGuard）架构升级**：重构后台守护核心与独立守护进程（`OmniGuardDaemonMain` / `EventLogParser`），增强后台应用压制与防护能力。

---

## v2.0.0

OmniQuest 2.0 是一次跨设备互联与空间体验的大版本更新：新增 **任意 2D 应用窗口实时 AI 3D 立体化（MiDaS GPU 景深）**，全面打通 **Mac / Windows 电脑桌面串流、跨屏键鼠协同（UHID）、头显麦克风回传、Android 手机双向文件传输与应用/数据导入**，新增独立 **Omni 控制中心**、**15 种比例自适应无线投屏接收窗口** 与 **OmniBoost 单游戏多套配置**，同时重构主界面导航与多项工具整合。

> **重要提醒（尚未完成的功能）**
> 本版本「设备 → 优化与清理」下的 **智能优化、垃圾清理、清理工具、空间透镜** 仍处于开发阶段，可能出现扫描耗时过长、重复扫描或清理异常，**当前请暂勿用于日常清理**。首次进入各模块时会弹出风险提示，需等待 3 秒后方可确认继续。

### 一、主界面重构、视觉升级与工具合并

- **一级导航重排**：主导航调整为 **「设备」「工具」「设置」**，默认进入「设备」页；移除旧版独立仪表盘（`DashboardScreen`）。
- **多项工具深度整合**：
  - **后台与服务三合一**：原工具台独立的 **智域守护 (OmniGuard)**、**无障碍管理** 与新增的 **自启动管理** 合并入「设备 → 系统与性能」，支持页内标签切换并完整保留各模块能力。
  - **游戏调校归入系统与性能**：原工具台的 **OmniBoost** 合并入「设备 → 系统与性能」。
  - **手机文件管理合并入 OmniFiles**：配对 Android 手机后，可直接在 OmniFiles 设备列表中浏览手机存储并进行双向文件传输。
  - **权限管理统一整合**：在「设备 → 设备与应用」新增独立 **权限管理** 页面，集中管理存储、悬浮窗、通知、麦克风、相机、定位及 AppOps 权限。
  - **应用管理升级**：改为左右分栏详情布局，并集成 **自启动管理**（系统无法验证限制效果时自动降级为只读查看）。
- **工具箱精简与新增**：新增独立的 **「控制中心」**、**「输入法 (OmniQuest 键盘)」** 与 **「Shizuku」**（沿用原版双层图标）工具窗口入口。
- **空间视觉与材质引擎**：新增液态玻璃图标（Liquid Glass Shader）、预渲染轻量化玻璃着色器、有机流光网格背景与水波畸变过渡动效，统一优化系统窗口高斯模糊。

### 二、OmniLink 跨设备互联（电脑、手机与多协议投屏）

- **Mac & Windows 电脑桌面串流到 Quest**：
  - 支持在头显内低延迟串流 **Mac 与 Windows** 桌面及单窗口（HEVC / H.264 视频 + 48kHz 立体声 PCM 音频），支持局域网自动发现、6 位配对码与免密重连、多显示器与虚拟显示器切换、音频路由控制及远控键鼠输入。
  - 新增 **OmniLink 设备画廊**、独立 **桌面键盘窗口** 及带按键音效的 **桌面虚拟键盘工作室（DesktopKeyboardStudio）**。
- **「电脑输入」跨屏键鼠协同（UHID）**：
  - 新增基于 Shizuku `/dev/uhid` 的虚拟 USB HID 键鼠服务（`QuestUhidDaemon` / `QuestCrossScreenInputController`），Horizon OS 将其识别为真实物理硬件鼠键并原生渲染 3D 空间指针，可直接用电脑键鼠跨屏操作 Quest 任意窗口。
- **头显麦克风低延迟回传电脑**：
  - 新增 `QuestMicStreamer`（48kHz 16-bit PCM，支持硬件回声消除 AEC 与降噪 NS）与 Windows 端虚拟麦克风接收（可路由至 VB-Cable / VoiceMeeter），让 Quest 麦克风直接作为电脑麦克风使用。
- **Android 手机双向文件传输与应用导入**：
  - 随包内置手机端轻量化文件服务（`phone-file-daemon.dex`），可在 **OmniFiles** 中浏览已配对手机存储，实现手机与头显双向复制/移动（直连不可用时自动尝试回退 ADB）。
  - 手机应用菜单支持「导入到 Quest」，弹窗按 `quest-ui` 组件库重构并补齐 Horizon OS 系统窗口模糊，通过 InstallerX 安装 APK 与分包；启用内置 Shizuku 后还可一并导入可读的 OBB、`Android/data` 与 `Android/media`（修复运行中文件微变误中断与 FUSE 目录合并问题，自动跳过缓存），同时新增兼容应用的 ADB 备份（`bu backup` / `restore`）与双端 Root `/data/data` 自动探测通道，并明确提示账号/登录状态受系统限制无法导入；重复导入同应用时会提示确认。
  - **手机互联发现、配对与视觉体验优化**：进入「手机互联」主页面自动扫描局域网，手机开启「使用配对码配对设备」后页面顶部直接展示待配对卡片，点击即可输入 6 位配对码（无需手动找 IP）；点击「局域网自动发现」中的未配对设备会自动拉起配对弹窗；无线配对与连接改为局域网直连（绕过系统代理）并支持配对后旧 mDNS 端口自动重扫与 `5555` 回退；手机/电脑卡片「更多（`···`）」菜单复刻 OmniFiles 锚定实时 Haze 模糊样式，并恢复 OmniLink 窗口级系统背景模糊。
  - 新增 **「OmniLink 手机镜像（横屏）」** 专用独立窗口，并重构独立手机应用窗口的文字输入桥接。
- **无线镜像接收与多协议车机互联（实验性）**：
  - 新增 **AirPlay** 与 **Miracast (Wi-Fi Direct)** 屏幕镜像接收，内置 **15 种按源比例自动匹配的独立空间窗口**（手机竖屏、平板、方屏、16:9 横屏、超宽带鱼屏、影院比例等）。
  - 新增 **CarPlay（含独立空间副屏 HUD 窗口，支持本地构建可选注入离线 MFi 凭证）、Android Auto、HiCar、CarLink、CarLife** 实验性接收模块与动态窗口校准引擎（兼容性仍在持续验证）。

**传输须知**　手机直连使用未加密的局域网 HTTP，请仅在可信 Wi-Fi 下使用。退出应用后无法续传；取消导入不会卸载已安装应用，也不会撤回已合并的文件。

### 三、Omni 启动器、独立控制中心与空间窗口

- **全新独立「Omni 控制中心」**：集中提供截图、录屏、投屏、Wi-Fi、蓝牙、亮度、应用音量、性能监控、媒体播放控制与系统通知（新增 `ControlCenterNotificationService` 通知监听服务），支持自定义快捷磁贴与布局。
- **Omni 启动器增强**：
  - 支持在头显和电脑间传送剪贴板文本，并可固定常用电脑应用。Windows 串流需要 FFmpeg，虚拟屏和麦克风回传需要相应驱动。
  - 新增 **「电脑应用」面板**（`HomeMacAppsPane`），可在头显主屏幕直接查看和打开已连接电脑的应用。
  - 长按主屏幕应用图标支持打开完整快捷操作菜单；优化文件夹编辑、拖拽排序与空间桥接服务。
- **任意 2D 应用窗口实时 3D 立体化（虚拟屏视差窗口）**：
  - 在 Omni 启动器中可为任意 2D Android 应用开启「虚拟屏视差窗口」，通过实时 GPU 渲染管线（`VirtualAppWindowActivity` / `OffscreenStereoPipeline` / `VirtualStereoGlView`）把普通 2D 应用、视频与网页实时转换为带双目景深的 3D 立体画面。
  - **MiDaS v2.1 Small FP16 实时深度估计**：支持模型 SHA-256 校验，Quest 3 优先启用 **TensorFlow Lite GPU 硬件加速**，不可用时自动平滑回退 4 线程 CPU 推理。
  - **深度稳像与防抖算法**：采用 `2%–98%` 稳健分位数深度拉伸（避免字幕与黑边压平景深）、深度范围时序平滑及**运动自适应 EMA 滤波**（静止画面稳像不闪烁、运动画面低延迟跟手）。
  - **交互与调节**：配备与 OmniLink 一致的顶部悬停自动展开无边框胶囊控制栏，支持一键切换 2D / 3D 立体模式、**弱 / 中 / 强三档视差强度**，并实时显示推理后端与耗时。
- **输入法优化**：工具箱新增独立「输入法」管理与预览窗口，优化内置雾凇全拼等输入法在多窗口及投屏场景下的输入体验。

### 四、游戏调校、后台守护、按键映射与文件管理

- **OmniBoost 游戏调校**：每款游戏最多可保存 **4 套命名配置方案**，支持按游戏类型选用推荐方案、启动前自动应用，以及结束后结合掉帧、温度与功耗查看调校建议。
- **OmniGuard 后台守护**：扩充至 **四档后台限制**（从待机到冻结/暂停应用），支持「启动受管应用时自动解冻、退出后再冻结」，可查看规则、实时状态与执行日志，强化对 VPN、输入法、无障碍服务与可见窗口的保护。
- **OmniKey 按键映射**：
  - 新增 **三步创建规则向导**（录制单按/双击/多击/长按/组合键 → 自动发现应用动作或选择 OmniQuest 内置功能 → 确认保存）。
  - 新增硬件安全组合键：**同时按住头显音量+与音量- 5 秒**即可紧急暂停全部按键映射（保留规则与场景）。
- **OmniFiles 文件管理 & 无障碍管理**：OmniFiles 新增独立文件分享窗口、手机设备直连浏览与跨设备拖放校验；无障碍管理新增窗口兼容性检测并优化保活巡检；优化应用音量独立弹窗交互。

### 五、首次启动、激活修复与配套电脑小帮手

- **全新首次启动与激活体验**：新增棱镜开场动画、基于 Three.js 与 Touch Plus 手柄模型的 3D 交互式欢迎引导页，以及无线 / USB 双通道激活引导与启动连接检查；激活页新增「跳过」按钮，头显内激活改为先请求 ADB 授权并在连接后自动激活内置 Shizuku。
- **修复与细节改进**：
  - 修复重新安装后冷启动短暂闪过其他页面的问题（启动前先核查内置 Shizuku 恢复状态）；修复电脑小帮手激活成功后头显侧边栏仍显示未激活的问题；新增 `LOCKED_BOOT_COMPLETED` 开机恢复支持；检测到悬浮窗可能遮挡授权弹窗时主动提示先关闭。
  - 未完成功能（优化与清理各模块）风险提示弹窗升级为全屏遮罩并将等待确认倒计时缩短为 3 秒。
  - 改进 GitHub 更新检查，API 受限时自动回退至发布页解析最新版本。
  - 首次启动弹窗与「关于」页 QQ 交流群更新为 **2156083222**；开源许可页补充 CarLink、DiPlay、MiAuto、OpenHC、carone 等上游项目协议声明。
- **配套电脑端「[OmniQuest 小帮手 2.0.0](tools/quest-helper/CHANGELOG.md)」（macOS & Windows）**：
  - 统一原生界面（macOS SwiftUI + AppKit / Windows WinUI 3），支持真实应用名称、真实图标与离线封面、网格/列表切换、多选批量安装（支持 APK / APKS / XAPK / APKM 分包与 OBB）、批量导出与卸载、多设备去重识别、无线 ADB 配对、脱敏日志导出、受限本机终端、一键激活 Shizuku、强制停止（保留数据）与紧急暂停按键映射。
  - **双端同步修复与增强（macOS + Windows）**：新增 USB 插拔实时自动检测（`adb track-devices`）与独立「立即激活 ADB」按钮；去除旧版 `1.1.2` 激活限制，激活前自动清理残留 `omniquest_shizuku` 进程；文件与媒体默认进入设备根目录 `/sdcard/` 并修复根目录读取为空问题；版本列表禁用缓存，点击刷新或连接设备时自动无感拉取最新版，并在下载旁新增「复制网盘链接」备用通道；修复 macOS 侧边栏上移及分段按钮左右留白异常。
  - Windows 版补齐与 macOS 的全阶段功能对等，修复应用图标，新增 Inno Setup 单文件安装程序与原生轻量启动器（根目录仅保留主程序与 `data/`，清理旧版 `OmniQuest-Helper` 归档包）；仍在开发与验证中的扩展模块（文件与媒体、投屏与互联、存储分析、备份与迁移、性能调节）均提供非阻塞「未完成 / 测试中」提示条。

### English Release Notes

OmniQuest 2.0 introduces **real-time AI 3D depth conversion for any 2D app window (MiDaS GPU)**, full **Mac & Windows desktop streaming, cross-screen PC-to-Quest UHID keyboard/mouse input, low-latency Quest microphone streaming to PC, two-way Android file transfers, app & data import, a standalone Control Center, 15 aspect-ratio adaptive wireless mirroring windows, and multi-profile game tuning**.

> **Please avoid Smart Optimization, Junk Cleaner, Cleaner Tools and Space Lens for now.** These unfinished tools may scan slowly, repeat scans or fail during cleanup. Each shows a warning with a 3-second countdown before you can proceed.

- **Navigation & Tool Consolidation** — Top-level navigation is reorganized into **Device, Tools, and Settings**. OmniGuard, Accessibility Manager, Startup Manager, and OmniBoost are consolidated under **Device → System & Performance**; paired Android phone browsing is merged into **OmniFiles**; Permissions and AppOps are unified in a dedicated **Permissions Manager**. Added Liquid Glass shaders, pre-rendered glass effects, and unified system window blur.
- **Real-Time 3D for Any 2D App Window** — Launch any 2D Android app in a Virtual Stereo Window powered by **MiDaS v2.1 Small FP16** (TFLite GPU delegate with 4-thread CPU fallback, 2%–98% robust depth percentile stretch, temporal range smoothing, and motion-adaptive EMA stabilization), with a borderless auto-expanding top control pill for 2D/3D mode toggle, Low/Medium/High disparity levels, and live inference latency readout.
- **Mac & Windows Desktop Streaming, Cross-Screen UHID & Mic Return** — Stream Mac or Windows desktops/windows to Quest (HEVC/H.264 + 48kHz stereo PCM audio, virtual displays, remote input). Control any Quest window directly from your PC keyboard/mouse via Shizuku `/dev/uhid` virtual HID with native 3D spatial cursor, and stream Quest's mic (48kHz PCM with hardware AEC/NS) back to PC. Added OmniLink Device Gallery, Desktop Keyboard Studio, and a Mac/PC Apps pane in Omni Launcher.
- **Android Phone Transfers, Mirroring & Multi-Protocol Receivers** — Browse paired Android phones in OmniFiles with two-way copy/move and import apps (APK/splits + accessible OBB, `Android/data` and `Android/media`, skipping caches, plus optional ADB backup for compatible apps and Root `/data/data` when both devices are rooted) via a redesigned `quest-ui` glass import window with full Horizon OS blur. Improved LAN pairing discovery (top spotlight card for pairing-ready phones, auto-launch pairing prompt when tapping unpaired LAN devices, proxy-bypass direct sockets, stale mDNS port retry + `5555` fallback), OmniFiles-style live-blurred `···` card menus, landscape phone mirror window, improved phone window IME, AirPlay & Miracast receivers with 15 aspect-ratio adaptive windows, and experimental CarPlay (with spatial Cluster HUD), Android Auto, HiCar, CarLink, and CarLife receivers.
- **Launcher & Control Center** — Added a customizable standalone **Control Center** with notification listener and media controls, long-press launcher icon menus, standalone Keyboard tool window, and standalone **Shizuku** tool entry with its original icon.
- **Gaming, Background Guard & Key Mapping** — Save up to 4 named **OmniBoost** profiles per game with post-session tuning advice; **OmniGuard** adds 4 background restriction tiers with thaw-on-launch and re-freeze-on-exit; **OmniKey** adds a 3-step rule wizard and a 5-second Volume Up + Volume Down emergency pause chord.
- **Onboarding, Fixes & Companion Apps** — Added 3D Touch Plus onboarding with a Skip option, unified ADB-first activation (auto-activating embedded Shizuku), synced sidebar status after Companion activation, full-screen 3-second unfinished-feature gate, prism intro animation, fixed reinstall flash, added `LOCKED_BOOT_COMPLETED` recovery and GitHub Release page fallback. Updated QQ group to **2156083222**. Redesigned native macOS (SwiftUI/AppKit) and Windows (WinUI 3, with Inno Setup installer, fixed icon & native launcher) Companion 2.0.0 apps with feature parity, real app names/icons, batch split-APK/OBB management, `/sdcard/` root browsing, instant USB hotplug detection (`adb track-devices`), dedicated "Activate ADB Now" button, stale Shizuku cleanup, uncached auto-refreshing release list with mirror link copy, and macOS sidebar/segmented-picker layout fixes.

## v1.1.1

这版修复 v1.1.0 的启动闪退和 Quest 性能浮窗问题，改进中文输入法与 GitHub 更新流程。

### 启动与无障碍管理

- 修复应用音量在冷启动时过早读取前台应用状态，导致 OmniQuest 打开后立即崩溃的问题。
- 修复无障碍服务启用、停用或重新排序后，列表可能显示其他应用图标的问题。服务状态与应用图标会随对应服务更新。
- 正式版移除投屏自动化测试入口，调试版仅允许具备调试权限的调用方使用。

### Quest 性能监控

- 性能监控固定在 OmniQuest 主窗口顶部，避免旧的 Android 覆盖层干扰 Horizon OS 的其他应用窗口。
- 监控栏提供「关闭监控」，也可从「设置 → 后台与 ADB」或「设备 → 实时性能监控」关闭。OmniBoost 和 OmniKey 的监控操作使用同一个开关。

### 输入法

- 默认使用**雾凇全拼**。已选用 OmniQuest 输入法时，应用会提前准备 Rime 词库。语言菜单会显示随包提供的拼音、双拼、注音、仓颉和五笔等方案，准备中会显示状态。
- 独立键盘预览改为调用当前系统输入法，可以直接验证雾凇全拼。

### 设置、更新与社区

- 「检查更新」和「自动检查更新」移到「设置 → 关于」。手动检查结果直接显示在该页。
- 自动检查发现新版时，可在弹窗选择「下载 APK」或「打开浏览器」。附件交给 Android 系统下载管理器，保存到头显的 `Download` 文件夹。
- 「关于」新增 GitHub 仓库主页和 QQ 群 **2156083222**。点击「复制并打开」会复制群号，优先尝试打开 OmniLink 已连接手机上的 QQ，失败时尝试通过头显上的 QQ 打开群资料。

### 实机截图

- 更新中英文 README 的 Quest 3 截图，覆盖工具台、12 个内置及配套工具、设备概览、应用管理、性能监控和设置。

### English release notes

This release fixes the startup crash and performance HUD issues from v1.1.0 and improves Chinese input and GitHub updates.

#### Startup and accessibility

- Fixed a startup crash caused by Per-app Volume reading the foreground app before its state was initialized.
- Fixed incorrect app icons after enabling, disabling, or reordering accessibility services. The icon and status now stay with the correct service.
- Removed casting automation test entry points from release builds. In debug builds, these entry points require debugging permission.

#### Quest performance HUD

- The performance HUD stays at the top of the OmniQuest main window, avoiding interference from the old Android overlay with other Horizon OS windows.
- Close it from the HUD itself, **Settings → Background & ADB**, or **Device → Live Performance Monitor**. OmniBoost and OmniKey use the same control.

#### Keyboard

- Rime Ice Full Pinyin is the default. When the OmniQuest keyboard is selected, it prepares the Rime dictionaries in advance. The language picker shows the bundled layouts and their loading status.
- The standalone keyboard preview uses the selected system input method, so you can test Rime Ice Full Pinyin directly.

#### Settings, updates, and community

- **Check for Updates** and **Automatically Check for Updates** are under **Settings → About**. Manual check results appear on the same page.
- The automatic update prompt offers **Download APK** and **Open in Browser**. Android Download Manager saves the APK to the headset's `Download` folder.
- **About** links to the GitHub repository and lists QQ group **2156083222**. **Copy and Open** copies the group number, then tries QQ on the phone connected via OmniLink before falling back to QQ on the headset.

#### Quest 3 screenshots

- Updated the Chinese and English READMEs with Quest 3 screenshots of the tool hub, all 12 built-in and companion tools, device overview, app management, performance monitoring, and settings.

## v1.1.0

这次更新把主导航从六个入口精简到三个，并将 OmniLink 的旧 ADB 录屏改为系统 Quest Cast 2.0。Omni 启动器和文件管理器也重新设计，新增后台应用管理和无障碍管理。以下变更以上一版 [OmniQuest v1.0.0](https://github.com/Mashiro000/OmniQuest/releases/tag/v1.0.0) 为基准。

### 主界面精简

- 一级导航从「概览、应用、性能、文件、工具、设置」六项精简为「工具、设备、设置」三项。打开 OmniQuest 默认进入工具台。
- 原「概览」整合为「设备」。设备状态和快捷操作、应用管理与使用统计、实时性能监控和性能报告都从这里进入。
- 原「文件」入口改为「工具 → 文件管理」。游戏调优进入「工具 → OmniBoost」，手机互联和 Quest 网页投屏统一从「工具 → OmniLink」进入。设置统一从「设置中心」打开。

### Omni 启动器
- Omni 启动器新增主屏幕编辑、应用拖动排序和文件夹，自定义布局可以保存。应用图标可按名称、使用情况或文件夹优先排列。更新了手机应用页和主屏幕设置。
- 更新玻璃菜单、下拉选择和工具窗口的交互，并更换应用图标。

### OmniLink 网页投屏改用 Quest Cast 2.0

- 上一版的「ADB 录屏」通过 Android 录屏命令读取物理显示画面，这版改为从 Horizon OS 的 **Quest Cast 2.0** 服务采集系统合成画面，用于整个头显的高帧率投屏。启动系统采集使用已授权的 Shizuku 或头显本机 ADB。
- **普通录屏**仍是默认采集方式，通过系统录屏授权开始。需要投单个应用时，走系统窗口选择器，单窗口是否可选取决于 Horizon OS。检测到疑似黑屏时，面板会显示提示，并提供切换到普通录屏的入口。
- Cast 2.0 整屏投屏可选择**周期关键帧稳流**或**原始码流直通**。稳流模式会在头显上做硬件转码、周期性生成关键帧，帮助浏览器新加入或重连时恢复画面，并支持截图与 MJPEG。关闭稳流则直接转发系统视频码流，减少头显处理负载。
- 新增采集、送编和实际输出帧率，以及头显请求刷新率与实际刷新率的显示。Cast 2.0 可以配置最高 120 FPS 的目标档位，并联动请求头显刷新率。画质设置扩充了码率档位，投屏中的裁切、缩放、旋转与水平镜像可在头显和网页之间双向同步。
- Quest 3 测试中，普通录屏采集约 30 FPS。系统采集的短测里，1440p／60 FPS 在浏览器呈现约 59 FPS，4K／60 FPS 约为 29 FPS。这些数据来自特定短测，最新稳流路径的长时间播放和持续高帧率仍待实机验证。[Quest 3 投屏验证记录](docs/QUEST_WEBCAST_VALIDATION.md)

### OmniLink 手机互联

- 手机应用窗口增加 4:3 平板布局，可在受支持的会话中切换虚拟屏 DPI。投屏配置新增原生分辨率、跟随源帧率和更多缓冲选项。
- 手机应用窗口可分别关闭投屏窗口或停止手机端应用。

### 文件管理与后台管理

- **OmniFiles 文件管理**接替原来的文件分类入口。支持图标、列表和分栏视图，可搜索、多选、收藏常用目录和跨目录拖放。拖动文件时，悬停在文件夹上可进入该目录。文件详情和图片预览可在独立窗口打开。
- **OmniGuard 智域守护**新增后台应用管理。可按应用设置后台限制、配置新装应用自动纳管、查看执行结果和内存变化，也可以一键还原限制。提供对 VPN、输入法、无障碍服务和可见应用面板的保护。执行后台限制需要连接 Shizuku。
- 新增独立的**无障碍管理**工具，可集中查看和开关服务，给选定服务设置保活和定时巡检，查看恢复记录与诊断日志。

### 按键映射与应用音量

- **OmniKey**扩充蓝牙手柄输入支持和快捷动作。可用按键打开 OmniQuest 页面、工具或应用快捷方式，也可切换场景、启停性能浮窗或停止投屏。
- 增加快捷键冲突提示和恢复窗口。需要排查误触时，可以暂停全部映射并保留规则与场景。系统保留键仍取决于 Horizon OS 是否向应用交付按键事件。
- **应用音量**新增可用全局快捷键打开的独立弹窗，方便在主窗口之外调整应用和系统媒体音量。

### 游戏调优、安装与授权

- **OmniBoost**更新游戏库，支持搜索及列表／宫格切换。增加 CAS 锐化、超采样等调校选项，并支持在冷启动游戏前写入配置，让需要重启的参数在游戏初始化时生效。
- **InstallerX**新增 Quest 系统风格的独立安装弹窗，可按偏好选择安装界面。
- **Shizuku**调整本机无线调试的端口发现、配对和启动流程。配对后可尝试直接启动内置服务，也可在本机 ADB 就绪时自动启动，并提示授权或连接端口相关的失败原因。

### 软件更新

- 默认在打开 OmniQuest 时自动检查 GitHub Release，发现新版本会弹窗提示。可在「设置 → 关于」关闭自动检查，也可手动检查并在设置页查看结果。

### 实验功能

- 新增独立的 **OmniSpace HUD** 原型模块，探索沉浸式空间主屏幕、跟随式面板和手机窗口。模块仍处于原型阶段。
