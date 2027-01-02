package com.omniquest.core.model

import kotlinx.serialization.Serializable

@Serializable
data class FileItem(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val isHidden: Boolean = false,
    val isSymlink: Boolean = false,
    val mimeType: String = "",
    val viaAdb: Boolean = false
)

@Serializable
enum class NetworkStorageProtocol { SMB, WEBDAV, FTP }

@Serializable
data class NetworkStorageBookmark(
    val id: String,
    val name: String,
    val protocol: NetworkStorageProtocol,
    val host: String,
    val port: Int,
    val shareOrPath: String = "",
    val username: String = "",
    val password: String = ""
)

@Serializable
enum class CaptureEyeMode(val propValue: Int, val label: String) {
    LEFT(0, "左眼 2D"),
    RIGHT(1, "右眼 2D"),
    BOTH_3D(2, "双眼 3D 立体")
}

@Serializable
enum class CaptureAspectRatio(val label: String, val width: Int, val height: Int) {
    LANDSCAPE_16_9("横屏 16:9 (1920×1080)", 1920, 1080),
    LANDSCAPE_HD("横屏高清 (1600×900)", 1600, 900),
    PORTRAIT_9_16("竖屏 9:16 (1080×1920)", 1080, 1920),
    SQUARE_1_1("方形 1:1 (1440×1440)", 1440, 1440),
    STEREO_3D("3D 立体 (3840×1920)", 3840, 1920)
}

@Serializable
data class CaptureConfig(
    val width: Int = 1920,
    val height: Int = 1080,
    val bitrateMbps: Int = 20,
    val fullRateCapture: Boolean = true,
    val eyeMode: CaptureEyeMode = CaptureEyeMode.RIGHT,
    val recordMic: Boolean = true,
    val recordSystemAudio: Boolean = true,
    val saveDirectory: String = "/sdcard/Oculus/VideoShots"
)

@Serializable
data class ConnectedRemoteDevice(
    val token: String,
    val deviceName: String,
    val ipAddress: String,
    val connectedAtMs: Long,
    val lastActiveMs: Long,
    val permissions: Set<String> = setOf("VIEW", "CONTROL", "FILES", "CAST")
)

@Serializable
data class AdbCommandLog(
    val id: String,
    val command: String,
    val output: String,
    val exitCode: Int,
    val durationMs: Long,
    val timestampMs: Long = System.currentTimeMillis(),
    val source: String = "MANUAL" // MANUAL, OPTIMIZER, AUTOMATION, AI, REMOTE
)

@Serializable
enum class AutomationTriggerType(val label: String) {
    APP_LAUNCH("应用启动"),
    APP_EXIT("应用退出"),
    BOOT_COMPLETED("设备开机"),
    SCREEN_OFF("进入休眠"),
    SCREEN_ON("设备唤醒"),
    BATTERY_BELOW("电量低于阈值"),
    CHARGING_START("开始充电"),
    CHARGING_STOP("停止充电"),
    TEMP_ABOVE("温度高于阈值"),
    WIFI_CONNECTED("连接指定 Wi-Fi"),
    SCHEDULED_TIME("指定时间"),
    DOWNLOAD_COMPLETED("下载完成"),
    INSTALL_COMPLETED("应用安装完成"),
    MANUAL("手动触发")
}

@Serializable
enum class AutomationActionType(val label: String) {
    LAUNCH_APP("启动应用"),
    STOP_APP("强制停止应用"),
    APPLY_PROFILE("应用画质优化配置"),
    RESTORE_DEFAULT_PROFILE("恢复默认性能配置"),
    SET_REFRESH_RATE("调整刷新率"),
    SET_VOLUME("调整系统音量"),
    RUN_ADB_COMMAND("执行 ADB 命令"),
    CLEAN_PATH("清理指定路径缓存"),
    BACKUP_APP("执行应用备份"),
    SEND_NOTIFICATION("发送通知提醒"),
    DELAY("延时等待")
}

@Serializable
data class AutomationActionStep(
    val type: AutomationActionType,
    val param1: String = "",
    val param2: String = ""
)

@Serializable
data class AutomationRule(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val triggerType: AutomationTriggerType,
    val triggerParam: String = "",
    val conditionExpr: String = "",
    val actions: List<AutomationActionStep> = emptyList(),
    val lastRunMs: Long? = null,
    val lastRunResult: String = ""
)

@Serializable
enum class SpatialWidgetType(val label: String) {
    CLOCK("空间时钟"),
    CALENDAR("日历日程"),
    WEATHER("天气卡片"),
    BATTERY("头显与手柄电量"),
    CPU_GPU("CPU / GPU 监控"),
    FPS("实时 FPS"),
    MEMORY("内存监控"),
    NETWORK("网络测速"),
    DOWNLOADS("下载进度"),
    TIMER("倒计时 / 计时器"),
    MEDIA("音乐播放控制"),
    QUICK_LAUNCH("快捷应用启动")
}

@Serializable
data class SpatialWidgetConfig(
    val id: String,
    val type: SpatialWidgetType,
    val enabled: Boolean = false,
    val opacity: Float = 0.82f,
    val widthDp: Int = 260,
    val heightDp: Int = 130,
    val pinned: Boolean = true
)

@Serializable
data class AiPendingConfirmation(
    val id: String,
    val toolName: String,
    val description: String,
    val argumentsJson: String,
    val riskLevel: String = "HIGH"
)

@Serializable
data class AiChatMessage(
    val id: String,
    val role: String, // "user", "assistant", "tool"
    val content: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val pendingConfirmation: AiPendingConfirmation? = null
)

@Serializable
enum class BootLaunchMode(val code: String, val label: String, val description: String) {
    OFF("OFF", "关闭", "开机时不自动启动 OmniQuest"),
    OPEN_MAIN_WINDOW("OPEN_MAIN_WINDOW", "开机打开主窗口", "开机后自动启动守护服务并打开 OmniQuest 主窗口"),
    BACKGROUND_WAKE("BACKGROUND_WAKE", "后台唤醒", "静默启动守护与按键映射，开机不弹窗，按映射快捷键即可唤醒主屏幕或清理后台");

    companion object {
        fun fromCode(code: String?): BootLaunchMode =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: OFF
    }
}

@Serializable
enum class StartupLandingPage(val code: String, val label: String) {
    OVERVIEW_DEVICE("overview_device", "智能总览"),
    TOOLS_HOME("tools_home", "工具"),
    CLEANER("overview_cleaner", "空间清理"),
    GUARD("tools_omniguard", "后台管理"),
    GAME_TUNING("tools_qgo", "游戏调校"),
    REMEMBER_LAST("remember_last", "记住上次页面");

    companion object {
        fun fromCode(code: String?): StartupLandingPage =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: OVERVIEW_DEVICE
    }
}

@Serializable
data class AppSettingsState(
    val themeMode: String = "DARK", // DARK, LIGHT, SYSTEM
    val glassOpacity: Float = 0.50f,
    val sidebarOpacity: Float = 0.24f,
    val matchAmbientColor: Boolean = false,
    val ambientMeshEnabled: Boolean = true,
    val ambientMeshBrightness: Float = 0.68f,
    val blurStrength: Float = 1.0f,
    val mainWindowFrosted: Boolean = true,
    val uiScale: Float = 1.0f,
    val defaultWindowAspect: String = "16:9",
    val liteGlassIcons: Boolean = false,
    val animationsEnabled: Boolean = true,
    val lowOverheadMode: Boolean = false,
    val language: String = "zh-CN",
    val autoStartDaemon: Boolean = true,
    val bootAutoStart: Boolean = false,
    val bootLaunchMode: String = "",
    val startupLandingPage: String = StartupLandingPage.OVERVIEW_DEVICE.code,
    val lastVisitedCategory: String = "overview",
    val lastVisitedSubSection: String = "device",
    val autoConnectAdb: Boolean = false,
    val adbHost: String = "127.0.0.1",
    val adbPort: Int = 5555,
    val telemetryIntervalMs: Long = 1500L,
    val autoApplyGameProfiles: Boolean = true,
    /** 规则 2：贴附子窗口（导航栏/侧栏/工具栏）是否绘制高光与描边，默认关闭。 */
    val glassSpecularHighlight: Boolean = false,
    /** 设置页当前选中的左侧分类 id（规则 1 的 268dp 分栏）。 */
    val settingsCategory: String = "appearance",
    val aiBaseUrl: String = "https://api.openai.com/v1",
    val aiModel: String = "gpt-4o-mini",
    val aiApiKey: String = "",
    val remoteServerPort: Int = 8765,
    val remotePinCode: String = "",
    val customDeviceName: String = "",
    val deviceNavigationOnTop: Boolean = false
) {
    fun effectiveBootLaunchMode(): BootLaunchMode = when {
        bootLaunchMode.isNotBlank() -> BootLaunchMode.fromCode(bootLaunchMode)
        bootAutoStart -> BootLaunchMode.BACKGROUND_WAKE
        else -> BootLaunchMode.OFF
    }

    fun effectiveStartupLandingPage(): StartupLandingPage =
        StartupLandingPage.fromCode(startupLandingPage)
}
