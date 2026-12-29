package com.omniquest.app.phonecast.protocol

import androidx.compose.ui.graphics.Color
import kotlinx.serialization.Serializable

@Serializable
enum class ProjectionProtocol(
    val id: String,
    val displayName: String,
    val shortName: String,
    val ecosystemLabel: String,
    val summary: String,
    val upstreamName: String,
    val licenseBadge: String,
    val accentHex: Long,
    val supportsClusterHud: Boolean = false,
    val supportsPhysicalMmCalibration: Boolean = false,
    val supportsPinPairing: Boolean = false
) {
    CARPLAY(
        id = "carplay",
        displayName = "Apple CarPlay",
        shortName = "CarPlay",
        ecosystemLabel = "iPhone · iOS 12+",
        summary = "基于 DiPlay 移植 · 支持 Wi-Fi Direct / 同局域网 / USB、动态物理尺寸校准与独立副屏地图 HUD",
        upstreamName = "DiPlay",
        licenseBadge = "GPL-3.0",
        accentHex = 0xFF38BDF8,
        supportsClusterHud = true,
        supportsPhysicalMmCalibration = true
    ),
    ANDROID_AUTO(
        id = "android_auto",
        displayName = "Android Auto",
        shortName = "Android Auto",
        ecosystemLabel = "Android · GMS",
        summary = "基于 CarLink (DiAuto) 移植 · 支持无线 Wi-Fi / USB AAP 协议与实时窗口 DPI 适配",
        upstreamName = "CarLink",
        licenseBadge = "AGPL-3.0",
        accentHex = 0xFF34D399
    ),
    HICAR(
        id = "hicar",
        displayName = "华为 HiCar",
        shortName = "HiCar",
        ecosystemLabel = "华为 / 荣耀 · HarmonyOS",
        summary = "基于 OpenHC 移植 · 支持 BLE 0xFDEE 发现、6 位连接码配对、5GHz Wi-Fi 与多路音频",
        upstreamName = "OpenHC",
        licenseBadge = "GPL-3.0",
        accentHex = 0xFF60A5FA,
        supportsPinPairing = true
    ),
    CARLINK(
        id = "carlink",
        displayName = "ICCOA CarLink",
        shortName = "CarLink",
        ecosystemLabel = "小米 CarWith · OPPO Car+ · vivo Jovi",
        summary = "基于 MiAuto 移植 · 支持国产手机无线发现、P-256 鉴权、RTSP/H.264 与 UIBC 多点触控",
        upstreamName = "MiAuto",
        licenseBadge = "AGPL-3.0",
        accentHex = 0xFFF59E0B
    ),
    CARLIFE(
        id = "carlife",
        displayName = "百度 CarLife",
        shortName = "CarLife",
        ecosystemLabel = "CarLife+ · 多品牌兼容",
        summary = "基于 carone 移植 · 支持 USB AOA / 无线多通道 TCP、Protobuf 协议与自由比例窗口",
        upstreamName = "carone",
        licenseBadge = "GPL-3.0",
        accentHex = 0xFFA78BFA
    );

    val accentColor: Color get() = Color(accentHex)
}

@Serializable
enum class ProtocolUiDensity(val label: String, val scaleFactor: Float, val defaultDpi: Int) {
    LARGE("舒适大图标", 0.80f, 160),
    STANDARD("标准均衡", 1.00f, 200),
    COMPACT("高密度多栏", 1.24f, 240)
}

@Serializable
enum class ProtocolTransportMode(val label: String) {
    WIFI_DIRECT("Wi-Fi Direct 直连（推荐）"),
    SAME_LAN("同局域网 Wi-Fi"),
    USB_WIRED("USB-C 有线直连")
}

@Serializable
enum class ProtocolNightMode(val label: String) {
    AUTO("跟随系统"),
    LIGHT("浅色白天"),
    DARK("深色夜间")
}

@Serializable
enum class CarPlayClusterMode(val label: String) {
    MAP("实时缩略地图"),
    TURN_CARD("极简转向卡片"),
    MAP_WITH_HUD("地图 + 悬浮转向与音乐"),
    INSTRUMENTS("完整仪表视图")
}

@Serializable
enum class ProtocolOrientationPolicy(val label: String, val miAutoCode: Int) {
    AUTO("跟随窗口方向", 0),
    LANDSCAPE("强制横屏", 2),
    PORTRAIT("强制竖屏", 4)
}

@Serializable
enum class CarPlayMfiMode(val label: String) {
    LOCAL_OFFLINE("本地离线凭证（免外设）"),
    REMOTE_SERVER("远程 MFi 认证服务")
}

@Serializable
data class CarPlayProtocolSettings(
    val transportMode: ProtocolTransportMode = ProtocolTransportMode.WIFI_DIRECT,
    val mfiMode: CarPlayMfiMode = CarPlayMfiMode.LOCAL_OFFLINE,
    val remoteMfiServer: String = "",
    val remoteMfiToken: String = "",
    val deviceDisplayName: String = "OmniLink Quest",
    val targetBluetoothAddress: String = "",
    val existingWifiSsid: String = "",
    val existingWifiPassphrase: String = "",
    val targetFps: Int = 60,
    val maxLongEdgePx: Int = 1920,
    val preferHevc: Boolean = true,
    val uiDensity: ProtocolUiDensity = ProtocolUiDensity.STANDARD,
    val manualWidthOffsetMm: Int = 0,
    val dynamicViewAreaHotSwitch: Boolean = true,
    val nightMode: ProtocolNightMode = ProtocolNightMode.DARK,
    val enableClusterHud: Boolean = true,
    val clusterMode: CarPlayClusterMode = CarPlayClusterMode.MAP_WITH_HUD,
    val enableSiriMic: Boolean = true,
    val enableEchoCancellation: Boolean = true,
    val mediaBufferMs: Int = 180
)

@Serializable
data class AndroidAutoProtocolSettings(
    val transportMode: ProtocolTransportMode = ProtocolTransportMode.SAME_LAN,
    val tcpPort: Int = 5277,
    val maxLongEdgePx: Int = 1920,
    val targetFps: Int = 60,
    val uiDensity: ProtocolUiDensity = ProtocolUiDensity.STANDARD,
    val customDpi: Int = 0,
    val nightMode: ProtocolNightMode = ProtocolNightMode.DARK,
    val enableMediaAudio: Boolean = true,
    val enableGuidanceAudio: Boolean = true,
    val enableVoiceMic: Boolean = true,
    val autoReconnect: Boolean = true
)

@Serializable
data class HiCarProtocolSettings(
    val transportMode: ProtocolTransportMode = ProtocolTransportMode.SAME_LAN,
    val enableBleBroadcast: Boolean = true,
    val maxLongEdgePx: Int = 1920,
    val targetFps: Int = 60,
    val uiDensity: ProtocolUiDensity = ProtocolUiDensity.STANDARD,
    val nightMode: ProtocolNightMode = ProtocolNightMode.DARK,
    val mediaVolume: Float = 1.0f,
    val navVolume: Float = 1.0f,
    val callVolume: Float = 1.0f,
    val enableVoiceMic: Boolean = true,
    val autoReconnect: Boolean = true
)

@Serializable
data class CarLinkProtocolSettings(
    val transportMode: ProtocolTransportMode = ProtocolTransportMode.SAME_LAN,
    val orientationPolicy: ProtocolOrientationPolicy = ProtocolOrientationPolicy.AUTO,
    val maxLongEdgePx: Int = 1920,
    val targetFps: Int = 60,
    val bitrateMbps: Int = 12,
    val uiDensity: ProtocolUiDensity = ProtocolUiDensity.STANDARD,
    val enableUibcMultiTouch: Boolean = true,
    val enableAudioFocus: Boolean = true,
    val autoReconnect: Boolean = true,
    val brandHint: String = "自动适配（小米 / OPPO / vivo）"
)

@Serializable
data class CarLifeProtocolSettings(
    val transportMode: ProtocolTransportMode = ProtocolTransportMode.SAME_LAN,
    val controlPort: Int = 7240,
    val videoPort: Int = 8240,
    val audioPort: Int = 9240,
    val maxLongEdgePx: Int = 1920,
    val targetFps: Int = 60,
    val forceLandscape: Boolean = false,
    val enableTtsAudio: Boolean = true,
    val duckMusicOnNav: Boolean = true,
    val enableVoiceMic: Boolean = true,
    val showVirtualNavBar: Boolean = false
)

@Serializable
data class ProtocolHubConfig(
    val selectedProtocol: ProjectionProtocol = ProjectionProtocol.CARPLAY,
    val carPlay: CarPlayProtocolSettings = CarPlayProtocolSettings(),
    val androidAuto: AndroidAutoProtocolSettings = AndroidAutoProtocolSettings(),
    val hiCar: HiCarProtocolSettings = HiCarProtocolSettings(),
    val carLink: CarLinkProtocolSettings = CarLinkProtocolSettings(),
    val carLife: CarLifeProtocolSettings = CarLifeProtocolSettings()
)

enum class ProtocolConnectionPhase {
    STOPPED,
    ADVERTISING,
    PAIRING,
    CONNECTING,
    CONNECTED,
    ERROR
}

data class ClusterGuidanceState(
    val active: Boolean = false,
    val maneuverCode: Int = 0,
    val maneuverLabel: String = "",
    val distanceText: String = "",
    val roadName: String = "",
    val etaText: String = ""
)

data class ClusterMusicOverlayState(
    val active: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val playing: Boolean = false
)

data class ProtocolRuntimeState(
    val activeProtocol: ProjectionProtocol? = null,
    val phase: ProtocolConnectionPhase = ProtocolConnectionPhase.STOPPED,
    val connectedDeviceName: String = "",
    val statusText: String = "未启动协议接收服务",
    val detailText: String = "",
    val pairingPin: String? = null,
    val localIp: String = "",
    val canvasWidth: Int = 0,
    val canvasHeight: Int = 0,
    val videoWidth: Int = 1920,
    val videoHeight: Int = 1080,
    val physicalWidthMm: Int = 220,
    val physicalHeightMm: Int = 124,
    val effectiveDpi: Int = 200,
    val fps: Float = 0f,
    val muted: Boolean = false,
    val volume: Float = 1.0f,
    val clusterHudOpen: Boolean = false,
    val clusterConnected: Boolean = false,
    val guidance: ClusterGuidanceState = ClusterGuidanceState(),
    val music: ClusterMusicOverlayState = ClusterMusicOverlayState(),
    val lastError: String? = null
)

enum class ProtocolControlAction {
    HOME,
    BACK,
    VOICE_ASSISTANT,
    TOGGLE_NIGHT_MODE,
    TOGGLE_MUTE,
    OPEN_CLUSTER_HUD,
    RECALIBRATE_DISPLAY
}
