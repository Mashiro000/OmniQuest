package com.omniquest.app.phonecast.protocol

import android.content.Context
import android.view.MotionEvent
import android.view.Surface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * OmniLink「协议互联」中枢调度器（单例托管于 [com.omniquest.app.OmniContainer]）。
 *
 * 职责：
 * 1. 管理 CarPlay / Android Auto / HiCar / CarLink / CarLife 五大协议适配器；
 * 2. 严格执行「单活互斥」，切换或启动协议前彻底停止上一个协议，避免端口/蓝牙/mDNS 冲突；
 * 3. 持久化各协议独立专属配置 [ProtocolHubConfig]；
 * 4. 转发空间窗口的 Surface 绑定、动态尺寸校准与触摸/快捷控制事件。
 */
class ProtocolHubManager(
    private val context: Context,
    adapterFactories: List<(Context) -> ProjectionProtocolAdapter>
) {
    companion object {
        private const val CONFIG_FILE = "omnilink_protocol_hub_config.json"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleMutex = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val adapters: Map<ProjectionProtocol, ProjectionProtocolAdapter> =
        adapterFactories.map { it(context) }.associateBy { it.protocol }

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<ProtocolHubConfig> = _config.asStateFlow()

    private val _runtime = MutableStateFlow(
        ProtocolRuntimeState(localIp = resolveLocalIpv4())
    )
    val runtime: StateFlow<ProtocolRuntimeState> = _runtime.asStateFlow()

    // The panel may leave composition while a projection is still connected.
    private val projectionOpened = java.util.concurrent.atomic.AtomicBoolean(false)

    fun claimProjectionLaunch(): Boolean =
        runtime.value.phase == ProtocolConnectionPhase.CONNECTED &&
            projectionOpened.compareAndSet(false, true)

    private var activeAdapter: ProjectionProtocolAdapter? = null
    private var collectorJob: Job? = null
    @Volatile private var lastCalibration: DynamicWindowCalibrationEngine.WindowCalibrationResult? = null

    private fun loadConfig(): ProtocolHubConfig {
        val file = File(context.filesDir, CONFIG_FILE)
        if (!file.exists()) return ProtocolHubConfig()
        return runCatching { json.decodeFromString<ProtocolHubConfig>(file.readText()) }
            .getOrElse { ProtocolHubConfig() }
    }

    private val saveMutex = Mutex()

    fun updateConfig(transform: (ProtocolHubConfig) -> ProtocolHubConfig) {
        val updated = transform(_config.value)
        _config.value = updated
        scope.launch {
            saveMutex.withLock {
                runCatching { File(context.filesDir, CONFIG_FILE).writeText(json.encodeToString(_config.value)) }
            }
        }
    }

    fun selectProtocol(protocol: ProjectionProtocol) {
        updateConfig { it.copy(selectedProtocol = protocol) }
    }

    fun startProtocol(protocol: ProjectionProtocol = _config.value.selectedProtocol) {
        scope.launch {
            lifecycleMutex.withLock {
                // 单活互斥：先彻底停止旧协议释放端口/mDNS/BLE
                stopLocked()
                updateConfig { it.copy(selectedProtocol = protocol) }
                val adapter = adapters[protocol]
                if (adapter == null) {
                    _runtime.update {
                        it.copy(
                            activeProtocol = null,
                            phase = ProtocolConnectionPhase.ERROR,
                            statusText = "${protocol.displayName} 适配器未注册",
                            lastError = "未找到 ${protocol.displayName} 模块"
                        )
                    }
                    return@withLock
                }
                activeAdapter = adapter
                val localIp = resolveLocalIpv4()
                collectorJob = scope.launch {
                    adapter.state.collect { st ->
                        _runtime.value = st.copy(
                            activeProtocol = protocol,
                            localIp = st.localIp.ifBlank { localIp }
                        )
                    }
                }
                runCatching {
                    adapter.start(_config.value)
                }.onFailure { err ->
                    _runtime.update {
                        it.copy(
                            activeProtocol = protocol,
                            phase = ProtocolConnectionPhase.ERROR,
                            statusText = "${protocol.shortName} 启动失败",
                            lastError = err.message ?: err.javaClass.simpleName
                        )
                    }
                }
            }
        }
    }

    fun stopActiveProtocol() {
        scope.launch {
            lifecycleMutex.withLock {
                stopLocked()
            }
        }
    }

    private suspend fun stopLocked() {
        collectorJob?.cancel()
        collectorJob = null
        activeAdapter?.let { adapter ->
            runCatching { adapter.stop() }
        }
        activeAdapter = null
        projectionOpened.set(false)
        lastCalibration = null
        _runtime.value = ProtocolRuntimeState(
            activeProtocol = null,
            phase = ProtocolConnectionPhase.STOPPED,
            statusText = "未启动协议接收服务",
            localIp = resolveLocalIpv4()
        )
    }

    private var boundSurface: Surface? = null

    fun attachSurface(surface: Surface, widthPx: Int, heightPx: Int) {
        boundSurface = surface
        activeAdapter?.attachSurface(surface, widthPx, heightPx)
    }

    fun detachSurface(surface: Surface) {
        if (boundSurface !== surface) return
        boundSurface = null
        activeAdapter?.detachSurface()
    }

    fun attachClusterSurface(surface: Surface, widthPx: Int, heightPx: Int) {
        activeAdapter?.attachClusterSurface(surface, widthPx, heightPx)
        _runtime.update { it.copy(clusterHudOpen = true) }
    }

    fun detachClusterSurface() {
        activeAdapter?.detachClusterSurface()
        _runtime.update { it.copy(clusterHudOpen = false) }
    }

    fun onWindowResized(windowWidthPx: Int, windowHeightPx: Int, density: Float) {
        val adapter = activeAdapter ?: return
        val cfg = _config.value
        val result = when (adapter.protocol) {
            ProjectionProtocol.CARPLAY -> DynamicWindowCalibrationEngine.calibrate(
                windowWidthPx = windowWidthPx,
                windowHeightPx = windowHeightPx,
                density = density,
                maxLongEdgePx = cfg.carPlay.maxLongEdgePx,
                uiDensity = cfg.carPlay.uiDensity,
                manualWidthOffsetMm = cfg.carPlay.manualWidthOffsetMm,
                allowViewAreaHotSwitch = cfg.carPlay.dynamicViewAreaHotSwitch,
                previous = lastCalibration
            )
            ProjectionProtocol.ANDROID_AUTO -> DynamicWindowCalibrationEngine.calibrate(
                windowWidthPx = windowWidthPx,
                windowHeightPx = windowHeightPx,
                density = density,
                maxLongEdgePx = cfg.androidAuto.maxLongEdgePx,
                uiDensity = cfg.androidAuto.uiDensity,
                customDpi = cfg.androidAuto.customDpi,
                allowViewAreaHotSwitch = false,
                previous = lastCalibration
            )
            ProjectionProtocol.HICAR -> DynamicWindowCalibrationEngine.calibrate(
                windowWidthPx = windowWidthPx,
                windowHeightPx = windowHeightPx,
                density = density,
                maxLongEdgePx = cfg.hiCar.maxLongEdgePx,
                uiDensity = cfg.hiCar.uiDensity,
                allowViewAreaHotSwitch = false,
                previous = lastCalibration
            )
            ProjectionProtocol.CARLINK -> DynamicWindowCalibrationEngine.calibrate(
                windowWidthPx = windowWidthPx,
                windowHeightPx = windowHeightPx,
                density = density,
                maxLongEdgePx = cfg.carLink.maxLongEdgePx,
                uiDensity = cfg.carLink.uiDensity,
                allowViewAreaHotSwitch = false,
                previous = lastCalibration
            )
            ProjectionProtocol.CARLIFE -> DynamicWindowCalibrationEngine.calibrate(
                windowWidthPx = windowWidthPx,
                windowHeightPx = windowHeightPx,
                density = density,
                maxLongEdgePx = cfg.carLife.maxLongEdgePx,
                uiDensity = ProtocolUiDensity.STANDARD,
                allowViewAreaHotSwitch = false,
                previous = lastCalibration
            )
        }
        lastCalibration = result
        if (adapter.protocol != ProjectionProtocol.CARPLAY) _runtime.update {
            it.copy(
                videoWidth = result.widthPx,
                videoHeight = result.heightPx,
                physicalWidthMm = result.physicalWidthMm,
                physicalHeightMm = result.physicalHeightMm,
                effectiveDpi = result.effectiveDpi
            )
        }
        adapter.onWindowCalibrated(result)
    }

    fun onTouchEvent(event: MotionEvent, viewWidth: Int, viewHeight: Int) {
        activeAdapter?.onTouchEvent(event, viewWidth, viewHeight)
    }

    fun onControlAction(action: ProtocolControlAction) {
        activeAdapter?.onControlAction(action)
    }

    fun setVolume(volume: Float, muted: Boolean) {
        val clamped = volume.coerceIn(0f, 1f)
        _runtime.update { it.copy(volume = clamped, muted = muted) }
        activeAdapter?.setVolume(clamped, muted)
    }

    private fun resolveLocalIpv4(): String = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress }
            ?.hostAddress
            .orEmpty()
    }.getOrDefault("")
}
