package com.omniquest.app.webcast

import android.content.Context
import android.content.Intent
import android.os.Build
import com.omniquest.app.service.QuestWebCastService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.Inet4Address
import java.net.NetworkInterface

enum class WebCastResolution(val id: String, val label: String, val longSide: Int) {
    HD_720("720p", "720p", 1280),
    FHD_1080("1080p", "1080p", 1920),
    QHD_1440("1440p", "1440p", 2560),
    UHD_2160("2160p", "4K UHD", 3840)
}

enum class WebCastCropMode(val id: String, val label: String) {
    AUTO("auto", "按采集方式选择"),
    FULL("full", "原始比例"),
    WIDE("wide", "中央 16:9"),
    ADB_EYE_WIDE("adb_eye_wide", "ADB 单眼宽屏"),
    LEFT_EYE("left", "左眼裁切"),
    RIGHT_EYE("right", "右眼裁切")
}

enum class WebCastSource(val label: String) {
    PROJECTION("普通录屏"), ADB("ADB 录屏")
}

enum class WebCastTarget(val label: String) {
    DISPLAY("整个头显"), SYSTEM_WINDOW("系统窗口选择器")
}

internal val webCastBitrates = listOf(2, 4, 8, 12, 16, 24, 32)

data class WebCastConfig(
    val target: WebCastTarget = WebCastTarget.DISPLAY,
    val source: WebCastSource = WebCastSource.PROJECTION,
    val resolution: WebCastResolution = WebCastResolution.HD_720,
    val fps: Int = 30,
    val bitrateMbps: Int = 4,
    val captureAudio: Boolean = true,
    val adaptiveBitrate: Boolean = false,
    val accessCodeEnabled: Boolean = false,
    val defaultCrop: WebCastCropMode = WebCastCropMode.AUTO,
    val preferredPort: Int = 8766
)

data class WebCastViewer(val id: Long, val ip: String, val mode: String, val connectedAt: Long)

data class WebCastState(
    val source: WebCastSource = WebCastSource.PROJECTION,
    val target: WebCastTarget = WebCastTarget.DISPLAY,
    val sourceWidth: Int = 0,
    val sourceHeight: Int = 0,
    val targetFps: Int = 0,
    val codec: String? = null,
    val videoKbps: Int = 0,
    val recordingStartedMs: Long = 0,
    val recordingPath: String? = null,
    val recordingNotice: String? = null,
    val screenshotStatus: String? = null,
    val running: Boolean = false,
    val starting: Boolean = false,
    val ip: String? = null,
    val port: Int = 0,
    val accessCode: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int = 0,
    val bitrateMbps: Int = 0,
    val audioActive: Boolean = false,
    val viewers: List<WebCastViewer> = emptyList(),
    val notice: String? = null,
    val error: String? = null
) {
    val baseUrl: String? get() = ip?.let { "http://$it:$port" }
    /** 二维码 / 复制用：开启访问码时把码放进 URL，扫码免输入。 */
    val shareUrl: String? get() = baseUrl?.let { u -> accessCode?.let { "$u/?k=$it" } ?: u }
}

/**
 * Quest → 浏览器投屏的进程级状态中心：UI 读取 [state] / [config]，[QuestWebCastService] 写入运行态。
 */
object QuestWebCast {
    private const val PREFS = "omnilink_webcast"

    private val _config = MutableStateFlow(WebCastConfig())
    val config: StateFlow<WebCastConfig> = _config.asStateFlow()

    private val _state = MutableStateFlow(WebCastState())
    val state: StateFlow<WebCastState> = _state.asStateFlow()

    @Volatile private var loaded = false

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            _config.value = WebCastConfig(
                target = WebCastTarget.entries.firstOrNull { it.name == p.getString("target", null) } ?: WebCastTarget.DISPLAY,
                source = WebCastSource.entries.firstOrNull { it.name == p.getString("source", null) } ?: WebCastSource.PROJECTION,
                resolution = WebCastResolution.entries.firstOrNull { it.id == p.getString("res", null) } ?: WebCastResolution.HD_720,
                fps = p.getInt("fps", 30).takeIf { it == 30 || it == 60 } ?: 30,
                bitrateMbps = p.getInt("bitrate", 4).takeIf { it in webCastBitrates } ?: 4,
                captureAudio = p.getBoolean("audio", true),
                adaptiveBitrate = p.getBoolean("adaptive_bitrate", false),
                accessCodeEnabled = p.getBoolean("code", false),
                defaultCrop = WebCastCropMode.entries.firstOrNull { it.id == p.getString("crop", null) } ?: WebCastCropMode.AUTO
            )
            loaded = true
        }
    }

    fun updateConfig(context: Context, transform: (WebCastConfig) -> WebCastConfig) {
        ensureLoaded(context)
        val c = transform(_config.value)
        _config.value = c
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("target", c.target.name)
            .putString("source", c.source.name)
            .putString("res", c.resolution.id)
            .putInt("fps", c.fps)
            .putInt("bitrate", c.bitrateMbps)
            .putBoolean("audio", c.captureAudio)
            .putBoolean("adaptive_bitrate", c.adaptiveBitrate)
            .putBoolean("code", c.accessCodeEnabled)
            .putString("crop", c.defaultCrop.id)
            .apply()
    }

    internal fun updateState(transform: (WebCastState) -> WebCastState) = _state.update(transform)

    fun markStarting(): Boolean {
        while (true) {
            val current = _state.value
            if (current.running || current.starting) return false
            if (_state.compareAndSet(current, current.copy(starting = true, error = null, notice = null))) return true
        }
    }

    fun reportError(msg: String) = _state.update { it.copy(starting = false, error = msg) }

    fun start(context: Context, resultCode: Int, data: Intent, target: WebCastTarget, adb: Boolean = false) {
        ensureLoaded(context)
        val intent = Intent(context, QuestWebCastService::class.java).apply {
            putExtra(QuestWebCastService.EXTRA_TARGET, target.name)
            if (adb) action = QuestWebCastService.ACTION_ADB
            putExtra(QuestWebCastService.EXTRA_RESULT_CODE, resultCode)
            putExtra(QuestWebCastService.EXTRA_DATA, data)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
        else context.startService(intent)
    }

    fun startAdb(context: Context) {
        val intent = Intent(context, QuestWebCastService::class.java).setAction(QuestWebCastService.ACTION_ADB)
        context.startForegroundService(intent)
    }

    fun sessionAction(context: Context, action: String, viewerId: Long = 0) {
        val intent = Intent(context, QuestWebCastService::class.java).setAction(action)
            .putExtra(QuestWebCastService.EXTRA_VIEWER, viewerId)
        runCatching { context.startService(intent) }
    }

    fun stop(context: Context) {
        val intent = Intent(context, QuestWebCastService::class.java).setAction(QuestWebCastService.ACTION_STOP)
        runCatching { context.startService(intent) }
    }

    /** 优先 wlan 接口的局域网 IPv4。 */
    fun findLanIpv4(): String? = runCatching {
        val candidates = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { nif -> nif.inetAddresses.toList().filterIsInstance<Inet4Address>().map { nif.name to it } }
            .filter { (_, a) -> !a.isLoopbackAddress && !a.isLinkLocalAddress }
        (candidates.firstOrNull { it.first.startsWith("wlan") } ?: candidates.firstOrNull { it.second.isSiteLocalAddress }
            ?: candidates.firstOrNull())?.second?.hostAddress
    }.getOrNull()
}
