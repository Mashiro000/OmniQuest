package com.omniquest.app.phonecast.protocol.adapters

import android.content.Context
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import com.omniquest.app.phonecast.protocol.*
import com.shilapi.xcertplay.AirPlayPersistence
import com.shilapi.xcertplay.airplay.*
import com.shilapi.xcertplay.glance.CarPlayGlance
import com.shilapi.xcertplay.media.AndroidMediaSink
import com.shilapi.xcertplay.media.CarPlayTouchMapper
import com.shilapi.xcertplay.orchestration.*
import com.shilapi.xcertplay.transport.Iap2IdentificationConfig
import com.shilapi.xcertplay.transport.Iap2WirelessIdentification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Apple CarPlay 协议适配器（完整移植自 shihabal3amri/DiPlay，GPL-3.0）。
 *
 * 特性：
 * - 支持同局域网（EXISTING_WIFI）、Wi-Fi Direct（WIFI_P2P）与 USB-C 有线直连；
 * - 本地离线认证（MfiTarget.LOCAL），无需外接 Carlinkit 盒子；
 * - 建连时预先声明 4 组高频空间比例 ViewArea（16:9 / 4:3 / 21:9 / 9:16），支持零重连热切换；
 * - 任意自由比例与物理尺寸（widthPhysicalMm / heightPhysicalMm）动态重校准；
 * - 完整保留 CarPlay 副屏缩略地图流（stream type 111）与导航转向 HUD / 音乐封面数据。
 */
class OmniCarPlayAdapter(private val context: Context) : ProjectionProtocolAdapter {
    companion object {
        private const val TAG = "OmniCarPlayAdapter"
        private const val DEFAULT_BT_MAC = "02:11:22:33:44:55"
    }

    override val protocol: ProjectionProtocol = ProjectionProtocol.CARPLAY

    private val _state = MutableStateFlow(
        ProtocolRuntimeState(
            activeProtocol = ProjectionProtocol.CARPLAY,
            phase = ProtocolConnectionPhase.STOPPED,
            statusText = "CarPlay 接收服务未启动"
        )
    )
    override val state: StateFlow<ProtocolRuntimeState> = _state.asStateFlow()

    @Volatile private var scope: CoroutineScope? = null
    private var resizeJob: Job? = null
    private var glancePollJob: Job? = null
    @Volatile private var controller: CarPlayController? = null
    @Volatile private var mediaSink: AndroidMediaSink? = null
    @Volatile private var mainSurface: Surface? = null
    @Volatile private var clusterSurface: Surface? = null
    @Volatile private var latestConfig: ProtocolHubConfig = ProtocolHubConfig()
    @Volatile private var currentCalibration = DynamicWindowCalibrationEngine.WindowCalibrationResult(
        widthPx = 1920,
        heightPx = 1080,
        physicalWidthMm = 220,
        physicalHeightMm = 124,
        effectiveDpi = 200,
        matchedPresetArea = DynamicWindowCalibrationEngine.PresetViewArea.LANDSCAPE_16_9,
        requiresRenegotiation = false
    )
    @Volatile private var nightModeActive: Boolean = true

    override suspend fun start(config: ProtocolHubConfig) {
        stop()
        latestConfig = config
        nightModeActive = config.carPlay.nightMode != ProtocolNightMode.LIGHT
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = newScope

        val cp = config.carPlay
        currentCalibration = DynamicWindowCalibrationEngine.calibrate(
            windowWidthPx = cp.maxLongEdgePx,
            windowHeightPx = (cp.maxLongEdgePx * 9) / 16,
            density = context.resources.displayMetrics.density,
            maxLongEdgePx = cp.maxLongEdgePx,
            uiDensity = cp.uiDensity,
            manualWidthOffsetMm = cp.manualWidthOffsetMm,
            allowViewAreaHotSwitch = cp.dynamicViewAreaHotSwitch
        )
        launchController(cp, currentCalibration)
        startGlancePoller(newScope)
    }

    private fun launchController(
        cp: CarPlayProtocolSettings,
        cal: DynamicWindowCalibrationEngine.WindowCalibrationResult
    ) {
        runCatching { controller?.close() }
        runCatching { mediaSink?.close() }
        controller = null
        mediaSink = null

        val sink = AndroidMediaSink(
            surface = null,
            videoWidth = cal.widthPx,
            videoHeight = cal.heightPx,
            context = context.applicationContext,
            mediaBufferMillis = if (cp.transportMode == ProtocolTransportMode.USB_WIRED) 300 else 500,
            onScreenStreamActiveChanged = { streamType, active ->
                if (streamType == 111) {
                    _state.update { it.copy(clusterConnected = active) }
                }
            }
        )
        mediaSink = sink
        mainSurface?.takeIf { it.isValid }?.let { sink.setSurface(110, it) }
        clusterSurface?.let { sink.setSurface(111, it) }

        val mediaEngine = CarPlayMediaEngine(
            sink = sink,
            microphoneEnabled = cp.enableSiriMic
        )
        val identity = AirPlayPersistence.loadOrCreateIdentity(context.applicationContext)
        val pairings = AirPlayPersistence.loadPairings(context.applicationContext) { id, key ->
            AirPlayPersistence.savePairing(context.applicationContext, id, key)
        }

        val viewAreas = if (!cp.dynamicViewAreaHotSwitch) null else
            DynamicWindowCalibrationEngine.PresetViewArea.entries.map { preset ->
                val (w, h) = preset.fit(cal.widthPx, cal.heightPx)
                AirPlayViewArea(w, h)
            }

        val clusterUrl = when (cp.clusterMode) {
            CarPlayClusterMode.MAP, CarPlayClusterMode.MAP_WITH_HUD -> CarPlayClusterDisplay.MAP_URL
            CarPlayClusterMode.TURN_CARD -> CarPlayClusterDisplay.Content.TURN_CARD.url
            CarPlayClusterMode.INSTRUMENTS -> CarPlayClusterDisplay.Content.INSTRUMENTS.url
        }
        val clusterDisplay = if (cp.enableClusterHud) {
            AirPlayDisplayConfig(
                widthPixels = 960,
                heightPixels = 540,
                widthPhysicalMm = 140,
                heightPhysicalMm = 79,
                fps = 30,
                primaryInputDevice = 0,
                safeArea = CarPlayClusterDisplay.VIRTUAL_SAFE_AREA_PERCENT,
                initialUrl = clusterUrl
            )
        } else null

        val airPlayConfig = AirPlayConfig(
            deviceName = cp.deviceDisplayName.ifBlank { "OmniLink Quest" },
            deviceId = DEFAULT_BT_MAC,
            btMac = DEFAULT_BT_MAC,
            sourceVersion = "366.0",
            main = AirPlayDisplayConfig(
                widthPixels = cal.widthPx,
                heightPixels = cal.heightPx,
                widthPhysicalMm = cal.physicalWidthMm,
                heightPhysicalMm = cal.physicalHeightMm,
                fps = cp.targetFps.coerceIn(30, 60),
                viewAreas = viewAreas,
                initialViewArea = cal.matchedPresetArea?.ordinal ?: viewAreas?.lastIndex ?: 0,
                mainDisplayCornerMasks = true
            ),
            cluster = clusterDisplay,
            hevc = cp.preferHevc,
            microphone = cp.enableSiriMic,
            manufacturer = "OmniQuest",
            model = "OmniLink",
            oemLabel = "OmniQuest",
            mainBufferedAudio = true
        )

        val transport = when (cp.transportMode) {
            ProtocolTransportMode.USB_WIRED -> CarPlayTransport.WIRED
            ProtocolTransportMode.SAME_LAN, ProtocolTransportMode.WIFI_DIRECT -> CarPlayTransport.WIRELESS
        }
        val hotspotMode = when (cp.transportMode) {
            ProtocolTransportMode.SAME_LAN -> WirelessHotspotMode.EXISTING_WIFI
            else -> WirelessHotspotMode.WIFI_P2P
        }

        val resolvedSsid = cp.existingWifiSsid.trim().ifBlank { "OmniLinkLAN" }
        val resolvedPass = cp.existingWifiPassphrase.trim()
        val effectiveHotspotMode = if (hotspotMode == WirelessHotspotMode.EXISTING_WIFI && cp.existingWifiSsid.isBlank()) {
            WirelessHotspotMode.WIFI_P2P
        } else hotspotMode

        val ident = Iap2IdentificationConfig(
            name = cp.deviceDisplayName.ifBlank { "OmniLink Quest" },
            modelIdentifier = "OmniQuest-CP",
            manufacturer = "OmniQuest",
            serialNumber = "OQ-CARPLAY-01",
            firmwareVersion = "1.0.0",
            hardwareVersion = "1.0",
            carPlayUsbInterfaceNumber = 0,
            wireless = if (transport == CarPlayTransport.WIRELESS) {
                Iap2WirelessIdentification(ssid = resolvedSsid, bluetoothMac = DEFAULT_BT_MAC)
            } else null
        )

        val mfiTarget = when (cp.mfiMode) {
            CarPlayMfiMode.LOCAL_OFFLINE -> {
                CarPlayMfiIdentityStore.ensureFromAssetsIfPresent(context.applicationContext)
                val status = CarPlayMfiIdentityStore.inspect(context.applicationContext)
                if (!status.ready) {
                    val msg = "缺少 CarPlay MFi 凭证：${status.summary}"
                    Log.w(TAG, msg)
                    _state.update {
                        it.copy(
                            activeProtocol = ProjectionProtocol.CARPLAY,
                            phase = ProtocolConnectionPhase.ERROR,
                            statusText = "缺少 CarPlay MFi 认证凭证",
                            detailText = "请在下方导入 DiPlay 发行版 APK / 离线凭证（identity.pk8 + certificate.p7b），或改用远程 MFi 服务",
                            lastError = msg
                        )
                    }
                    return
                }
                MfiTarget.LOCAL
            }
            CarPlayMfiMode.REMOTE_SERVER -> {
                if (cp.remoteMfiServer.isBlank()) {
                    val msg = "未填写远程 MFi 认证服务器地址"
                    Log.w(TAG, msg)
                    _state.update {
                        it.copy(
                            activeProtocol = ProjectionProtocol.CARPLAY,
                            phase = ProtocolConnectionPhase.ERROR,
                            statusText = msg,
                            detailText = "请在下方填写远程 MFi 服务地址（如 host:port），或切换为本地离线凭证",
                            lastError = msg
                        )
                    }
                    return
                }
                MfiTarget.REMOTE
            }
        }

        val runtimeConfig = CarPlayRuntimeConfig(
            mfiTarget = mfiTarget,
            remoteMfiServer = if (mfiTarget == MfiTarget.REMOTE) cp.remoteMfiServer.trim() else null,
            remoteMfiToken = if (mfiTarget == MfiTarget.REMOTE) cp.remoteMfiToken.trim().ifBlank { null } else null,
            identification = ident,
            label = "OmniLink",
            hostName = "omnilink-quest",
            transport = transport,
            wirelessHotspotMode = effectiveHotspotMode,
            wirelessBluetoothDeviceAddress = cp.targetBluetoothAddress.trim().ifBlank { null },
            existingWifiSsid = if (effectiveHotspotMode == WirelessHotspotMode.EXISTING_WIFI) resolvedSsid else "",
            existingWifiPassphrase = if (effectiveHotspotMode == WirelessHotspotMode.EXISTING_WIFI) resolvedPass else ""
        )

        val retryPending = java.util.concurrent.atomic.AtomicBoolean(false)
        val listener = object : AirPlaySessionListener {
            override val wantsTrace: Boolean = false
            override fun onSessionActive(session: AirPlaySession) {
                if (mediaSink !== sink) return
                retryPending.set(false)
                currentCalibration = cal
                _state.update {
                    it.copy(
                        phase = ProtocolConnectionPhase.CONNECTED,
                        statusText = "Apple CarPlay 已连接",
                        detailText = "${cal.widthPx}×${cal.heightPx} · ${cal.physicalWidthMm}mm",
                        canvasWidth = cal.widthPx, canvasHeight = cal.heightPx,
                        videoWidth = cal.widthPx,
                        videoHeight = cal.heightPx,
                        physicalWidthMm = cal.physicalWidthMm,
                        physicalHeightMm = cal.physicalHeightMm,
                        lastError = null
                    )
                }
            }

            override fun onDeviceInfo(session: AirPlaySession, info: AirPlayDeviceInfo) {
                _state.update {
                    it.copy(connectedDeviceName = info.name.ifBlank { "iPhone" })
                }
            }

            override fun onSessionEnded(session: AirPlaySession) {
                if (mediaSink !== sink) return
                _state.update {
                    if (retryPending.get() || it.phase == ProtocolConnectionPhase.ERROR) return@update it
                    it.copy(
                        phase = ProtocolConnectionPhase.ERROR,
                        connectedDeviceName = "",
                        clusterConnected = false,
                        statusText = "CarPlay 连接已断开"
                    )
                }
            }

            override fun onTransportError(message: String) {
                Log.w(TAG, "CarPlay transport error: $message")
                _state.update { it.copy(lastError = message) }
            }
        }

        _state.update {
            it.copy(
                activeProtocol = ProjectionProtocol.CARPLAY,
                phase = ProtocolConnectionPhase.ADVERTISING,
                statusText = "CarPlay 接收服务运行中（${cp.transportMode.label}）",
                detailText = "分辨率 ${cal.widthPx}×${cal.heightPx} · 物理校准 ${cal.physicalWidthMm}×${cal.physicalHeightMm} mm",
                videoWidth = cal.widthPx,
                videoHeight = cal.heightPx,
                physicalWidthMm = cal.physicalWidthMm,
                physicalHeightMm = cal.physicalHeightMm,
                lastError = null
            )
        }

        var retriesLeft = if (transport == CarPlayTransport.WIRELESS) 2 else 0
        val ctrl = CarPlayController(
            context = context.applicationContext,
            config = runtimeConfig,
            airPlayConfig = airPlayConfig,
            identity = identity,
            pairings = pairings,
            listener = listener,
            media = mediaEngine,
            reportStatus = status@{ st ->
                if (mediaSink !== sink) return@status
                if (st is CarPlayStatus.Failed && retriesLeft > 0 &&
                    (st.message.contains("read failed", true) ||
                        st.message.contains("No AirPlay TCP", true) ||
                        st.message.contains("tunnel is closed", true))
                ) {
                    if (!retryPending.compareAndSet(false, true)) return@status
                    val retryDelay = if (retriesLeft-- == 2) 3000L else 6000L
                    val failed = controller
                    Log.w(TAG, "Wireless startup failed; retry in ${retryDelay}ms")
                    _state.update { it.copy(phase = ProtocolConnectionPhase.CONNECTING, statusText = "正在重新连接 iPhone…") }
                    scope?.launch {
                        delay(retryDelay)
                        if (retryPending.getAndSet(false) && controller === failed && mediaSink === sink &&
                            state.value.phase == ProtocolConnectionPhase.CONNECTING
                        ) failed?.reconnectIphone()
                    }
                    return@status
                }
                if (st == CarPlayStatus.WirelessActive || st == CarPlayStatus.WirelessActiveFallback) retriesLeft = 0
                Log.i(TAG, "CarPlayController status: ${st.javaClass.simpleName}")
                if (st == CarPlayStatus.WaitingForPairedIphone) context.openIphonePairing()
                _state.update { cur ->
                    val statusName = st.javaClass.simpleName
                    val (phase, humanText) = when (st) {
                        is CarPlayStatus.HotspotReady ->
                            ProtocolConnectionPhase.ADVERTISING to "无线通道已就绪 (${st.ssid} · ${st.band})，等待蓝牙握手…"
                        CarPlayStatus.WaitingForPairedIphone ->
                            ProtocolConnectionPhase.PAIRING to "请在 iPhone 打开「设置 → 蓝牙」，在头显中选择手机"
                        CarPlayStatus.ConnectingBluetooth ->
                            ProtocolConnectionPhase.CONNECTING to "正在通过蓝牙与 iPhone 建立 CarPlay 握手…"
                        CarPlayStatus.StartingHotspot ->
                            ProtocolConnectionPhase.ADVERTISING to "正在启动无线 CarPlay 通道…"
                        CarPlayStatus.MfiReady ->
                            ProtocolConnectionPhase.ADVERTISING to "MFi 认证已就绪，正在等待 iPhone…"
                        CarPlayStatus.RunningWireless ->
                            ProtocolConnectionPhase.CONNECTING to "正在协商无线 CarPlay 视频与音频流…"
                        CarPlayStatus.WirelessActive, CarPlayStatus.WirelessActiveFallback ->
                            ProtocolConnectionPhase.CONNECTED to "Apple CarPlay 已连接"
                        is CarPlayStatus.Failed -> {
                            Log.e(TAG, "CarPlayController failed: ${st.message} (cause=${st.knownCause}, startup=${st.startupFailure})")
                            val readable = when {
                                st.message.contains("Offline MFi directory", ignoreCase = true) ||
                                    st.message.contains("identity.pk8", ignoreCase = true) ||
                                    st.message.contains("certificate.p7b", ignoreCase = true) ->
                                    "本地认证不可用"
                                st.message.contains("tunnel is closed", true) -> "iPhone 已结束会话，请重试"
                                st.message.contains("read failed", true) -> "蓝牙连接超时，请确认 iPhone 蓝牙已开启"
                                st.message.contains("No AirPlay TCP", true) -> "无线连接超时，请检查 iPhone Wi-Fi"
                                st.knownCause?.name == "NO_PAIRED_IPHONE" -> "请先配对 iPhone"
                                st.knownCause?.name == "IPHONE_NOT_CHOSEN" -> "请选择一台 iPhone"
                                st.knownCause?.name == "CHOSEN_IPHONE_NOT_PAIRED" -> "请重新选择 iPhone"
                                else -> "请检查手机连接后重试"
                            }
                            ProtocolConnectionPhase.ERROR to "CarPlay 启动失败：$readable"
                        }
                        else -> when {
                            statusName.contains("Active", true) || statusName.contains("Connected", true) ->
                                ProtocolConnectionPhase.CONNECTED to "Apple CarPlay 已连接"
                            statusName.contains("Error", true) || statusName.contains("Fail", true) ->
                                ProtocolConnectionPhase.ERROR to "CarPlay 连接异常，请重试"
                            else -> ProtocolConnectionPhase.ADVERTISING to "CarPlay · $statusName"
                        }
                    }
                    cur.copy(
                        phase = phase,
                        statusText = humanText,
                        lastError = if (phase == ProtocolConnectionPhase.ERROR) humanText else null
                    )
                }
            },
            loadPairRecord = { pk -> AirPlayPersistence.loadLockdownRecord(context.applicationContext, pk) },
            loadNewestPairRecord = { AirPlayPersistence.loadNewestLockdownRecord(context.applicationContext) },
            savePairRecord = { rec -> AirPlayPersistence.saveLockdownRecord(context.applicationContext, rec) },
            clearPairRecord = { pk -> AirPlayPersistence.clearLockdownRecord(context.applicationContext, pk) }
        )
        controller = ctrl
        ctrl.start()
    }

    private fun startGlancePoller(scope: CoroutineScope) {
        glancePollJob?.cancel()
        glancePollJob = scope.launch {
            while (isActive) {
                delay(500L)
                val ctrl = controller ?: continue
                val snap = runCatching { CarPlayGlance.snapshot() }.getOrNull()
                _state.update { cur ->
                    cur.copy(
                        music = if (snap != null && !snap.song.isNullOrBlank()) {
                            ClusterMusicOverlayState(
                                active = true,
                                title = snap.song.orEmpty(),
                                artist = "",
                                album = "",
                                playing = snap.playing
                            )
                        } else cur.music.copy(active = false),
                        guidance = if (snap != null && snap.maneuverType != null) {
                            val dist = if (snap.distanceMeters >= 1000) {
                                "${"%.1f".format(snap.distanceMeters / 1000f)} km"
                            } else "${snap.distanceMeters} m"
                            ClusterGuidanceState(
                                active = true,
                                maneuverCode = snap.maneuverType ?: 0,
                                maneuverLabel = "",
                                distanceText = dist,
                                roadName = snap.road,
                                etaText = snap.remainingSeconds?.let { "${(it / 60).coerceAtLeast(1)} 分钟" }.orEmpty()
                            )
                        } else cur.guidance.copy(active = false)
                    )
                }
            }
        }
    }

    override suspend fun stop() {
        glancePollJob?.cancel()
        glancePollJob = null
        val oldScope = scope
        scope = null
        oldScope?.coroutineContext?.get(Job)?.cancelAndJoin()
        resizeJob = null
        runCatching { controller?.close() }
        runCatching { mediaSink?.close() }
        controller = null
        mediaSink = null
        _state.value = ProtocolRuntimeState(
            activeProtocol = ProjectionProtocol.CARPLAY,
            phase = ProtocolConnectionPhase.STOPPED,
            statusText = "CarPlay 接收服务已停止"
        )
    }

    override fun attachSurface(surface: Surface, widthPx: Int, heightPx: Int) {
        mainSurface = surface
        mediaSink?.setSurface(110, surface)
    }

    override fun detachSurface() {
        val old = mainSurface
        mainSurface = null
        if (old != null) mediaSink?.beginSurfaceDetach(old, parkMain = false)?.await()
    }

    override fun attachClusterSurface(surface: Surface, widthPx: Int, heightPx: Int) {
        clusterSurface = surface
        mediaSink?.setSurface(111, surface)
        controller?.setDashboardMapOutputVisible(true)
        _state.update { it.copy(clusterHudOpen = true) }
    }

    override fun detachClusterSurface() {
        val old = clusterSurface
        clusterSurface = null
        if (old != null) mediaSink?.clearSurface(111, old)
        controller?.setDashboardMapOutputVisible(false)
        _state.update { it.copy(clusterHudOpen = false) }
    }

    override fun onWindowCalibrated(calibration: DynamicWindowCalibrationEngine.WindowCalibrationResult) {
        resizeJob?.cancel()
        resizeJob = scope?.launch {
            val ready = kotlinx.coroutines.withTimeoutOrNull(8000L) {
                state.first { it.phase == ProtocolConnectionPhase.CONNECTED || it.phase == ProtocolConnectionPhase.ERROR }
            } ?: return@launch
            if (ready.phase == ProtocolConnectionPhase.CONNECTED && isActive) applyWindowSize(calibration)
        }
    }

    private fun applyWindowSize(calibration: DynamicWindowCalibrationEngine.WindowCalibrationResult, force: Boolean = false) {
        val ctrl = controller ?: return
        val runtime = state.value
        if (runtime.canvasWidth <= 0 || !latestConfig.carPlay.dynamicViewAreaHotSwitch) return
        val preset = calibration.matchedPresetArea ?: DynamicWindowCalibrationEngine.nearestPreset(
            calibration.widthPx, calibration.heightPx)
        if (!force && currentCalibration.matchedPresetArea == preset) return
        if (!ctrl.showViewArea(preset.ordinal)) {
            _state.update { it.copy(detailText = "手机未接受显示区域切换，已保留原画面") }
            return
        }
        val (w, h) = preset.fit(runtime.canvasWidth, runtime.canvasHeight)
        currentCalibration = calibration.copy(widthPx = w, heightPx = h, matchedPresetArea = preset)
        _state.update { it.copy(videoWidth = w, videoHeight = h, detailText = "显示区域 ${preset.id} · ${w}×$h") }
    }

    override fun onTouchEvent(event: MotionEvent, viewWidth: Int, viewHeight: Int) {
        val ctrl = controller ?: return
        if (viewWidth <= 0 || viewHeight <= 0) return
        // AirPlaySession scales normalized contacts to the negotiated display.
        ctrl.sendTouch(CarPlayTouchMapper.contacts(event, viewWidth, viewHeight))
    }

    override fun onControlAction(action: ProtocolControlAction) {
        val ctrl = controller ?: return
        when (action) {
            ProtocolControlAction.VOICE_ASSISTANT -> ctrl.requestSiri()
            ProtocolControlAction.HOME -> ctrl.sendKnob(AirPlayKnobState(home = true), momentary = true)
            ProtocolControlAction.BACK -> ctrl.sendKnob(AirPlayKnobState(back = true), momentary = true)
            ProtocolControlAction.TOGGLE_NIGHT_MODE -> {
                nightModeActive = !nightModeActive
                ctrl.activeAirPlaySession()?.setNightMode(nightModeActive)
            }
            ProtocolControlAction.RECALIBRATE_DISPLAY -> {
                scope?.launch { applyWindowSize(currentCalibration, force = true) }
            }
            else -> Unit
        }
    }

    override fun setVolume(volume: Float, muted: Boolean) {
        _state.update { it.copy(volume = volume, muted = muted) }
    }
}
