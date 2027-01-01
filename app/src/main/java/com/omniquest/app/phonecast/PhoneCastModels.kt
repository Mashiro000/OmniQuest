package com.omniquest.app.phonecast

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class PhoneQualityPreset(
    val label: String,
    val summary: String,
    val maxSize: Int,
    val maxFps: Int,
    val bitrateMbps: Int
) {
    FLUENT("流畅省电", "720p · 60fps · 6 Mbps", 1280, 60, 6),
    BALANCED("均衡清晰", "1080p · 60fps · 12 Mbps", 1920, 60, 12),
    ULTRA_HD("超清高刷", "1440p · 90fps · 20 Mbps", 2560, 90, 20),
    NATIVE("极速原画", "原生 · 120fps · 32 Mbps", 0, 120, 32),
    CUSTOM("自定义", "手动精细调节分辨率、帧率与码率", 1920, 60, 12)
}

@Serializable
enum class PhoneVideoCodec(val scrcpyValue: String, val label: String, val mimeType: String) {
    H264("h264", "H.264（兼容性最佳）", "video/avc"),
    H265("h265", "H.265 / HEVC（推荐）", "video/hevc"),
    AV1("av1", "AV1（高压缩率）", "video/av01")
}

@Serializable
enum class PhoneAudioCodec(val scrcpyValue: String, val label: String) {
    OPUS("opus", "Opus（低延迟推荐）"),
    AAC("aac", "AAC（通用）"),
    RAW("raw", "PCM 原始无损")
}

@Serializable
enum class PhoneAspectMode(
    val label: String,
    val shortLabel: String,
    val defaultWidth: Int,
    val defaultHeight: Int,
    val defaultDpi: Int
) {
    LANDSCAPE_16_9("横屏 16:9（默认）", "16:9", 1280, 720, 200),
    PORTRAIT_9_16("竖屏 9:16（手机）", "9:16", 720, 1280, 200),
    TABLET_4_3("平板 4:3（双栏）", "4:3", 1280, 960, 200),
    FLEX_WINDOW("自由跟随窗口", "自由", 1280, 720, 200)
}

@Serializable
enum class PhoneSessionMode {
    SINGLE_APP,
    FULL_MIRROR,
    CAMERA_PIP
}

@Serializable
data class PhoneDeviceRecord(
    val id: String = UUID.randomUUID().toString(),
    val serial: String = "",
    val model: String = "Android 手机",
    val androidVersion: String = "",
    val sdkInt: Int = 34,
    val host: String,
    val port: Int = 5555,
    val mDnsServiceName: String = "",
    val pairedTcpIdentity: Boolean = false,
    val pinnedTcpIp5555: Boolean = false,
    val autoConnect: Boolean = true,
    val lastConnectedMs: Long = System.currentTimeMillis()
)

@Serializable
data class DiscoveredPhoneDevice(
    val serviceName: String,
    val host: String,
    val port: Int,
    val isPairingService: Boolean = false,
    val displayName: String = ""
)

@Serializable
data class PhoneAppInfo(
    val packageName: String,
    val label: String,
    val isSystem: Boolean = false,
    val pinned: Boolean = false,
    val versionCode: Long = 0L,
    val iconPath: String = "",
    val iconBgPath: String = "",
    val iconFgPath: String = ""
)

@Serializable
data class PhoneAppWindowProfile(
    val packageName: String,
    val aspectMode: PhoneAspectMode = PhoneAspectMode.FLEX_WINDOW,
    val customDpi: Int = 0, // 0 = auto
    val qualityPreset: PhoneQualityPreset? = null, // null = inherit global
    val muted: Boolean = false,
    val lastWidth: Int = 0,
    val lastHeight: Int = 0
)

@Serializable
data class ClipboardHistoryEntry(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val source: String, // "手机" or "Quest"
    val timestampMs: Long = System.currentTimeMillis()
)

@Serializable
data class PhoneNotificationItem(
    val id: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val otpCode: String? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

@Serializable
data class ActivePhoneSessionSummary(
    val sessionId: String,
    val packageName: String,
    val appLabel: String,
    val mode: PhoneSessionMode,
    val aspectMode: PhoneAspectMode,
    val width: Int = 0,
    val height: Int = 0,
    val currentFps: Float = 0f,
    val muted: Boolean = false,
    val screenOff: Boolean = false,
    val throttledByOmniBoost: Boolean = false
)

@Serializable
data class PhoneCastConfig(
    // 自动连接与主屏联动
    val autoConnectOnLaunch: Boolean = true,
    val autoReconnectOnDrop: Boolean = true,
    val autoJumpHomeOnConnect: Boolean = true,
    val pinTcpIp5555OnConnect: Boolean = false,
    val maxConcurrentAppWindows: Int = 3,

    // 视频与画质
    val qualityPreset: PhoneQualityPreset = PhoneQualityPreset.FLUENT,
    val videoCodec: PhoneVideoCodec = PhoneVideoCodec.H264,
    val maxSize: Int = 1280, // 720p 默认流畅 60fps
    val maxFps: Int = 60,
    val bitrateMbps: Int = 6,
    val defaultDpi: Int = 200, // 与 Meta Quest 原生面板 200 DPI 一致
    val defaultAspectMode: PhoneAspectMode = PhoneAspectMode.FLEX_WINDOW,
    val lowLatencyMode: Boolean = true,
    val showLiveStatsBadge: Boolean = false,
    val adaptiveBitrateOnWeakWifi: Boolean = true,

    // 音频转发
    val audioEnabled: Boolean = true,
    val audioCodec: PhoneAudioCodec = PhoneAudioCodec.OPUS,
    val audioDup: Boolean = false, // false = mute phone, true = both play
    val audioBufferMs: Int = 50,
    val masterVolume: Float = 1.0f,

    // 互联增强
    val clipboardSyncEnabled: Boolean = true,
    val notificationForwardEnabled: Boolean = true,
    val otpAutoExtractEnabled: Boolean = true,
    val keepContentOnWindowClose: Boolean = true, // vd_destroy_content=false
    val turnScreenOffOnConnect: Boolean = true,
    val turnScreenOffOnMirror: Boolean = true,
    val mutePhoneOnMirrorClose: Boolean = false,
    val stayAwakeWhileConnected: Boolean = true,
    val lockPhoneOnDisconnect: Boolean = false,
    val linkOmniBoostAutoThrottle: Boolean = true,
    val cameraFacing: String = "back", // "back" or "front"
    val savedUnlockPassword: String = "",

    // 持久化数据
    val pendingPairedHost: String? = null,
    val savedDevices: List<PhoneDeviceRecord> = emptyList(),
    val pinnedAppPackages: Set<String> = emptySet(),
    val appProfiles: Map<String, PhoneAppWindowProfile> = emptyMap(),
    val clipboardHistory: List<ClipboardHistoryEntry> = emptyList()
)

data class PhoneCastRuntimeState(
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val statusText: String = "未连接手机",
    val lastError: String? = null,
    val activeDevice: PhoneDeviceRecord? = null,
    val phoneScreenWidth: Int = 1080,
    val phoneScreenHeight: Int = 2400,
    val batteryPercent: Int? = null,
    val wifiSsid: String = "",
    val discoveredDevices: List<DiscoveredPhoneDevice> = emptyList(),
    val isScanningMdns: Boolean = false,
    val remoteApps: List<PhoneAppInfo> = emptyList(),
    val loadingApps: Boolean = false,
    val activeSessions: List<ActivePhoneSessionSummary> = emptyList(),
    val recentNotifications: List<PhoneNotificationItem> = emptyList(),
    val latestOtpBanner: PhoneNotificationItem? = null,
    val lastToast: String? = null,
    val needsPairHost: String? = null,
    val needsPairKnownConnectPort: Int? = null,
    val serverVersion: String = "5.0.1"
)
