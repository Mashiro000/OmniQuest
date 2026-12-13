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
import java.util.concurrent.atomic.AtomicLong

enum class WebCastResolution(val id: String, val label: String, val longSide: Int, val suggestedMbps: Int) {
    HD_720("720p", "720p", 1280, 6),
    FHD_1080("1080p", "1080p", 1920, 12),
    QHD_1440("1440p", "1440p", 2560, 16),
    UHD_2160("2160p", "4K UHD", 3840, 24)
}

/**
 * 画幅模式。
 *
 * ADB 采集拿到的是**物理显示输出**（左右眼并排，4128×2208），含光学畸变；
 * 普通录屏拿到的是**系统合成器画面**。两者必须区分，不能混用同一套裁切语义。
 */
enum class WebCastCropMode(val id: String, val label: String) {
    AUTO("auto", "按采集方式选择"),
    FULL("full", "原始画面"),
    WIDE("wide", "16:9 中央裁切"),
    EYE_SQUARE("eye_square", "单眼 1:1"),
    EYE_WIDE("eye_wide", "单眼 16:9"),
    LEFT_EYE("left", "左眼 1:1"),
    RIGHT_EYE("right", "右眼 1:1"),
    LEFT_EYE_WIDE("left_wide", "左眼 16:9"),
    RIGHT_EYE_WIDE("right_wide", "右眼 16:9")
}

enum class WebCastFitMode(val id: String, val label: String) {
    CONTAIN("contain", "适应（留边）"),
    COVER("cover", "填充（铺满）")
}

enum class WebCastBgMode(val id: String, val label: String) {
    FROSTED("frosted", "深色毛玻璃"),
    AMBIENT("ambient", "动态氛围模糊"),
    CINEMA("cinema", "纯黑影院")
}

enum class WebCastSource(val label: String, val shortLabel: String) {
    PROJECTION("普通录屏（MediaProjection · 30 FPS 上限）", "普通录屏"),
    ADB("系统 Quest Cast 2.0（XRSP · 高帧率）", "Cast 2.0"),
    MAGIC_ISLAND("系统投屏服务（旧占位）", "系统投屏")
}

enum class WebCastTarget(val label: String) {
    DISPLAY("整个头显"), SYSTEM_WINDOW("系统窗口选择器")
}

internal val webCastFrameRates = listOf(30, 60, 72, 90, 120)

internal val webCastAdbRefreshRates = listOf(0, 72, 80, 90, 120)

internal val webCastBitrates = listOf(2, 4, 6, 8, 12, 16, 24, 32, 40)

internal val webCastRotations = listOf(0, 90, 180, 270)

/**
 * 采集后端的能力探测结果。
 *
 * 用来在界面上如实区分「目标档位」与「设备实际可达」，不承诺所有组合都能跑满。
 * [maxFps] 是采集端实测上限，不是编码器或网页的显示能力。
 */
data class WebCastCapabilities(
    val backend: WebCastSource,
    val supportedResolutions: List<WebCastResolution>,
    val supportedFps: List<Int>,
    /** 采集端实测可达帧率上限；未知时为 0，界面显示「未测」。 */
    val maxFps: Int = 0,
    val supportsSingleWindow: Boolean = false,
    val supportsAudio: Boolean = true,
    /** 是否能拿到系统合成器画面（区别于 ADB 的物理显示输出）。 */
    val capturesCompositor: Boolean = true,
    /** 后端当前是否可用。系统投屏服务未验证时为 false，界面必须禁用该选项。 */
    val available: Boolean = true,
    val note: String? = null
) {
    fun supports(resolution: WebCastResolution, fps: Int): Boolean =
        resolution in supportedResolutions && fps in supportedFps
}

data class WebCastConfig(
    val target: WebCastTarget = WebCastTarget.DISPLAY,
    val source: WebCastSource = WebCastSource.PROJECTION,
    val resolution: WebCastResolution = WebCastResolution.HD_720,
    val fps: Int = 60,
    val bitrateMbps: Int = 6,
    val adbRefreshRate: Int = 0,
    val transcodeCompat: Boolean = true,
    val captureAudio: Boolean = true,
    val adaptiveBitrate: Boolean = false,
    val accessCodeEnabled: Boolean = false,
    val defaultCrop: WebCastCropMode = WebCastCropMode.AUTO,
    val fitMode: WebCastFitMode = WebCastFitMode.CONTAIN,
    val rotation: Int = 0,
    val mirrored: Boolean = false,
    val bgMode: WebCastBgMode = WebCastBgMode.FROSTED,
    val preferredPort: Int = 8766
) {
    /**
     * 解析下发给网页端的画幅标识：
     * - 合成器源（Cast 2.0 / 普通录屏）仅使用整幅画幅（full / wide）；
     * - 物理双目源才允许单眼画幅。
     */
    fun resolvedViewerCrop(capturesCompositor: Boolean = true): String {
        return when (defaultCrop) {
            WebCastCropMode.AUTO -> if (source == WebCastSource.ADB && !capturesCompositor) WebCastCropMode.EYE_WIDE.id else WebCastCropMode.FULL.id
            WebCastCropMode.FULL -> WebCastCropMode.FULL.id
            WebCastCropMode.WIDE -> WebCastCropMode.WIDE.id
            WebCastCropMode.EYE_SQUARE -> if (!capturesCompositor) WebCastCropMode.EYE_SQUARE.id else "square"
            WebCastCropMode.LEFT_EYE, WebCastCropMode.RIGHT_EYE ->
                if (!capturesCompositor) defaultCrop.id else "square"
            WebCastCropMode.EYE_WIDE, WebCastCropMode.LEFT_EYE_WIDE, WebCastCropMode.RIGHT_EYE_WIDE ->
                if (!capturesCompositor) defaultCrop.id else WebCastCropMode.WIDE.id
        }
    }

    /**
     * 更新目标帧率；在 Cast 2.0（ADB）模式下，选择 90/120 FPS 时自动联动请求不低于目标帧率的头显刷新率。
     */
    fun withTargetFps(newFps: Int): WebCastConfig {
        val coerced = newFps.takeIf { it in webCastFrameRates } ?: fps
        val linkedRefresh = if (source == WebCastSource.ADB && coerced >= 90 && adbRefreshRate < coerced) {
            coerced
        } else {
            adbRefreshRate
        }
        return copy(fps = coerced, adbRefreshRate = linkedRefresh)
    }

    /**
     * 更新头显刷新率请求；在 Cast 2.0（ADB）模式下，选择 72/90/120 Hz 时自动联动目标帧率，
     * 避免出现「刷新率请求 120 Hz 但目标帧率仍锁在 60 FPS」的割裂。
     */
    fun withAdbRefreshRate(newRefresh: Int): WebCastConfig {
        val coerced = newRefresh.takeIf { it in webCastAdbRefreshRates } ?: adbRefreshRate
        val linkedFps = if (source == WebCastSource.ADB && coerced in webCastFrameRates && fps < coerced) {
            coerced
        } else {
            fps
        }
        return copy(adbRefreshRate = coerced, fps = linkedFps)
    }

    /**
     * 切换录屏来源；切到 Cast 2.0 时双向对齐高帧率与刷新率。
     */
    fun withSource(newSource: WebCastSource): WebCastConfig {
        if (newSource != WebCastSource.ADB) return copy(source = newSource)
        val linkedRefresh = if (fps >= 90 && adbRefreshRate < fps) fps else adbRefreshRate
        val linkedFps = if (linkedRefresh in webCastFrameRates && fps < linkedRefresh) linkedRefresh else fps
        return copy(source = newSource, fps = linkedFps, adbRefreshRate = linkedRefresh)
    }

    /** 应用网页端 `/api/config` 传来的全量可调参数更新（自动白名单校验与 120Hz/120fps 双向联动）。 */
    fun applyRemotePatch(
        resolutionId: String? = null,
        targetFps: Int? = null,
        targetBitrateMbps: Int? = null,
        targetRefreshRate: Int? = null,
        cropId: String? = null,
        fitId: String? = null,
        targetRotation: Int? = null,
        targetMirrored: Boolean? = null,
        bgId: String? = null
    ): WebCastConfig {
        var next = this
        resolutionId?.let { id ->
            WebCastResolution.entries.firstOrNull { it.id == id }?.let { res ->
                if (res != next.resolution) {
                    next = next.copy(resolution = res)
                    if (targetBitrateMbps == null) {
                        next = next.copy(bitrateMbps = res.suggestedMbps)
                    }
                }
            }
        }
        targetRefreshRate?.takeIf { it in webCastAdbRefreshRates }?.let { hz ->
            next = next.withAdbRefreshRate(hz)
        }
        targetFps?.takeIf { it in webCastFrameRates }?.let { f ->
            next = next.withTargetFps(f)
        }
        targetBitrateMbps?.takeIf { it in webCastBitrates }?.let { mbps ->
            next = next.copy(bitrateMbps = mbps)
        }
        cropId?.let { id ->
            val mapped = when (id) {
                "square" -> WebCastCropMode.EYE_SQUARE
                else -> WebCastCropMode.entries.firstOrNull { it.id == id }
            }
            if (mapped != null) next = next.copy(defaultCrop = mapped)
        }
        fitId?.let { id ->
            WebCastFitMode.entries.firstOrNull { it.id == id }?.let { fit ->
                next = next.copy(fitMode = fit)
            }
        }
        targetRotation?.takeIf { it in webCastRotations }?.let { rot ->
            next = next.copy(rotation = rot)
        }
        targetMirrored?.let { m ->
            next = next.copy(mirrored = m)
        }
        bgId?.let { id ->
            WebCastBgMode.entries.firstOrNull { it.id == id }?.let { bg ->
                next = next.copy(bgMode = bg)
            }
        }
        return next
    }

    /** 构造双端同步用的配置快照 JSON 对象字符串。 */
    fun toSyncJson(capturesCompositor: Boolean = true): String {
        val viewerCrop = resolvedViewerCrop(capturesCompositor)
        return """{"res":"${resolution.id}","fps":$fps,"bitrate":$bitrateMbps,"refreshRate":$adbRefreshRate,"crop":"$viewerCrop","defaultCrop":"${defaultCrop.id}","fit":"${fitMode.id}","rotation":$rotation,"mirrored":$mirrored,"bg":"${bgMode.id}"}"""
    }
}

data class WebCastViewer(val id: Long, val ip: String, val mode: String, val connectedAt: Long)

data class WebCastState(
    val source: WebCastSource = WebCastSource.PROJECTION,
    val target: WebCastTarget = WebCastTarget.DISPLAY,
    /** 采集源原始尺寸。ADB 为物理显示输出尺寸，普通录屏为合成器回调尺寸。 */
    val sourceWidth: Int = 0,
    val sourceHeight: Int = 0,
    val targetFps: Int = 0,
    val adbRefreshRate: Int = 0,
    val displayRefreshHz: Int = 0,
    val passthrough: Boolean = false,
    val captureFps: Int = 0,
    val submittedFps: Int = 0,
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
    val error: String? = null,
    val capabilities: WebCastCapabilities? = null,
    /**
     * 采集端启发式判定画面疑似全黑。
     *
     * 全黑画面的 P 帧几乎不含残差，字节数远低于正常帧。连续多个极小帧说明源被系统
     * 屏蔽、头显未被佩戴或已休眠。该标志必须如实下发到状态接口与观看页，否则观看端
     * 会把「编码器照常输出 60 FPS 的黑帧」误判为投屏正常。
     */
    val blackSuspected: Boolean = false
) {
    val baseUrl: String? get() = ip?.let { "http://$it:$port" }
    /** 二维码 / 复制用：开启访问码时把码放进 URL，扫码免输入。 */
    val shareUrl: String? get() = baseUrl?.let { u -> accessCode?.let { "$u/?k=$it" } ?: u }

    /**
     * 编码尺寸是否大于采集源尺寸。
     *
     * 只在源尺寸已知时判定。ADB 模式下编码尺寸是 screenrecord 的输出尺寸，
     * 与物理显示尺寸无关，因此必须如实标为「放大输出」，不能当作原生分辨率。
     */
    val upscaled: Boolean
        get() = sourceWidth > 0 && sourceHeight > 0 &&
            (width > sourceWidth || height > sourceHeight)

    /** 采集端实测是否达到目标帧率的 90%。 */
    val meetsTargetFps: Boolean
        get() = targetFps > 0 && fps >= (targetFps * 9) / 10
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

    private val versionCounter = AtomicLong(1L)
    val configVersion: Long get() = versionCounter.get()

    @Volatile private var loaded = false

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val loadedSource = WebCastSource.entries.firstOrNull { it.name == p.getString("source", null) }
                ?.takeIf { it != WebCastSource.MAGIC_ISLAND } ?: WebCastSource.PROJECTION
            _config.value = WebCastConfig(
                target = WebCastTarget.entries.firstOrNull { it.name == p.getString("target", null) } ?: WebCastTarget.DISPLAY,
                source = loadedSource,
                resolution = WebCastResolution.entries.firstOrNull { it.id == p.getString("res", null) } ?: WebCastResolution.HD_720,
                fps = p.getInt("fps", 60).takeIf { it in webCastFrameRates } ?: 60,
                bitrateMbps = p.getInt("bitrate", 6).takeIf { it in webCastBitrates } ?: 6,
                adbRefreshRate = p.getInt("adb_refresh_rate", 0).takeIf { it in webCastAdbRefreshRates } ?: 0,
                transcodeCompat = if (p.contains("transcode_compat_v2")) {
                    p.getBoolean("transcode_compat_v2", true)
                } else {
                    true
                },
                captureAudio = p.getBoolean("audio", true),
                adaptiveBitrate = p.getBoolean("adaptive_bitrate", false),
                accessCodeEnabled = p.getBoolean("code", false),
                defaultCrop = WebCastCropMode.entries.firstOrNull { it.id == p.getString("crop", null) } ?: WebCastCropMode.AUTO,
                fitMode = WebCastFitMode.entries.firstOrNull { it.id == p.getString("fit", null) } ?: WebCastFitMode.CONTAIN,
                rotation = p.getInt("rotation", 0).takeIf { it in webCastRotations } ?: 0,
                mirrored = p.getBoolean("mirrored", false),
                bgMode = WebCastBgMode.entries.firstOrNull { it.id == p.getString("bg", null) } ?: WebCastBgMode.FROSTED
            )
            loaded = true
        }
    }

    /**
     * 更新并持久化配置；若配置实际发生变化，单调递增 [configVersion]。
     * @return 最新版本号与更新后的配置
     */
    fun updateConfig(context: Context, transform: (WebCastConfig) -> WebCastConfig): Pair<Long, WebCastConfig> {
        ensureLoaded(context)
        var ver = versionCounter.get()
        lateinit var updated: WebCastConfig
        synchronized(this) {
            val prev = _config.value
            val c = transform(prev)
            updated = c
            if (c != prev) {
                _config.value = c
                ver = versionCounter.incrementAndGet()
                context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString("target", c.target.name)
                    .putString("source", c.source.name)
                    .putString("res", c.resolution.id)
                    .putInt("fps", c.fps)
                    .putInt("bitrate", c.bitrateMbps)
                    .putInt("adb_refresh_rate", c.adbRefreshRate)
                    .putBoolean("transcode_compat", c.transcodeCompat)
                    .putBoolean("transcode_compat_v2", c.transcodeCompat)
                    .putBoolean("audio", c.captureAudio)
                    .putBoolean("adaptive_bitrate", c.adaptiveBitrate)
                    .putBoolean("code", c.accessCodeEnabled)
                    .putString("crop", c.defaultCrop.id)
                    .putString("fit", c.fitMode.id)
                    .putInt("rotation", c.rotation)
                    .putBoolean("mirrored", c.mirrored)
                    .putString("bg", c.bgMode.id)
                    .apply()
            }
        }
        return ver to updated
    }

    /**
     * OmniLink 面板调用：更新配置，且若当前正在投屏，立即通知 [QuestWebCastService] 热更新并同步给所有网页端。
     */
    fun updateConfigAndApply(context: Context, transform: (WebCastConfig) -> WebCastConfig) {
        val prev = _config.value
        val (_, updated) = updateConfig(context, transform)
        if (updated != prev && _state.value.running) {
            sessionAction(context, QuestWebCastService.ACTION_APPLY_CONFIG)
        }
    }

    internal fun updateState(transform: (WebCastState) -> WebCastState) = _state.update(transform)

    fun markStarting(): Boolean {
        while (true) {
            val current = _state.value
            if (current.running || current.starting) return false
            if (_state.compareAndSet(current, current.copy(
                    starting = true, error = null, notice = null, blackSuspected = false
                ))
            ) return true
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

    fun stop(context: Context): Result<android.content.ComponentName?> {
        val intent = Intent(context, QuestWebCastService::class.java).setAction(QuestWebCastService.ACTION_STOP)
        return runCatching { context.startService(intent) }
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

    /**
     * 采集后端能力。
     *
     * ADB 与普通录屏的数值来自 Quest 3（Horizon OS，API 34）真机实测：
     * - ADB（screenrecord 物理显示）：720p 65 FPS、1080p 64 FPS、1440p 63 FPS、4K 61 FPS；
     *   随刷新率扩展，90 Hz 约 80 FPS、120 Hz 约 100 FPS；不支持单窗口选择。
     * - 普通 MediaProjection：采集端稳定 30 FPS（重复帧为 0），
     *   `debug.oculus.fullRateCapture=1` 在启动前设置并重新授权后仍为 30 FPS。
     *
     * 系统投屏服务（XRSP）目前**未验证**：[available] 为 false，界面禁用该选项。
     * 已确认的是第三方 APK 能与 `com.oculus.magicislandcastingservice` 通信并通过
     * `SetProperty` 设置 `debug.oculus.magic.maxFps` / `debug.oculus.magic.bitrate`，
     * 但握手细节与二进制帧格式尚未还原，因此不承诺可用。
     */
    fun capabilitiesFor(source: WebCastSource): WebCastCapabilities = when (source) {
        WebCastSource.ADB -> WebCastCapabilities(
            backend = source,
            supportedResolutions = WebCastResolution.entries.toList(),
            supportedFps = webCastFrameRates,
            maxFps = 120,
            supportsSingleWindow = false,
            supportsAudio = true,
            capturesCompositor = true,
            note = "Meta Quest Cast 2.0（XRSP 系统合成器）。默认零转码直通（最低头显占用，支持真 120 FPS），新观众加入自动快速重握手获取关键帧。"
        )
        WebCastSource.PROJECTION -> WebCastCapabilities(
            backend = source,
            supportedResolutions = WebCastResolution.entries.toList(),
            supportedFps = webCastFrameRates,
            maxFps = 30,
            supportsSingleWindow = true,
            supportsAudio = true,
            capturesCompositor = true,
            note = "系统合成器画面，采集端实测上限 30 FPS（重复帧 0）。fullRateCapture 启动前设置亦无效。"
        )
        WebCastSource.MAGIC_ISLAND -> WebCastCapabilities(
            backend = source,
            supportedResolutions = emptyList(),
            supportedFps = emptyList(),
            maxFps = 0,
            supportsSingleWindow = false,
            supportsAudio = true,
            capturesCompositor = true,
            available = false,
            note = "尚未验证。需还原 XRSP 握手与帧格式后才能启用。"
        )
    }
}
