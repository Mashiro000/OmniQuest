package com.omniquest.app.phonecast.protocol.adapters

import android.content.Context
import android.view.MotionEvent
import android.view.Surface
import com.omniquest.app.phonecast.protocol.*
import com.omniquest.core.carlink.IccoaCarLinkReceiverEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * ICCOA CarLink（小米 CarWith / OPPO Car+ / vivo Jovi InCar）协议适配器
 * （基于 PiggyBackBayonet/MiAuto 移植，AGPL-3.0）。
 */
class OmniCarLinkAdapter(private val context: Context) : ProjectionProtocolAdapter {
    override val protocol: ProjectionProtocol = ProjectionProtocol.CARLINK

    private val engine = IccoaCarLinkReceiverEngine(context.applicationContext)
    private val _state = MutableStateFlow(
        ProtocolRuntimeState(
            activeProtocol = ProjectionProtocol.CARLINK,
            phase = ProtocolConnectionPhase.STOPPED,
            statusText = "ICCOA CarLink 接收服务未启动"
        )
    )
    override val state: StateFlow<ProtocolRuntimeState> = _state.asStateFlow()

    private var scope: CoroutineScope? = null
    private var stateJob: Job? = null

    override suspend fun start(config: ProtocolHubConfig) {
        stop()
        val cl = config.carLink
        val cal = DynamicWindowCalibrationEngine.calibrate(
            windowWidthPx = cl.maxLongEdgePx,
            windowHeightPx = (cl.maxLongEdgePx * 9) / 16,
            density = context.resources.displayMetrics.density,
            maxLongEdgePx = cl.maxLongEdgePx,
            uiDensity = cl.uiDensity,
            allowViewAreaHotSwitch = false
        )
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = newScope
        stateJob = newScope.launch {
            engine.state.collect { st ->
                _state.value = ProtocolRuntimeState(
                    activeProtocol = ProjectionProtocol.CARLINK,
                    phase = when {
                        st.connected -> ProtocolConnectionPhase.CONNECTED
                        st.error != null -> ProtocolConnectionPhase.ERROR
                        st.running -> ProtocolConnectionPhase.ADVERTISING
                        else -> ProtocolConnectionPhase.STOPPED
                    },
                    connectedDeviceName = st.peerName,
                    statusText = st.statusText,
                    detailText = "${st.videoWidth}×${st.videoHeight} · ${st.dpi} DPI · ${cl.bitrateMbps} Mbps",
                    videoWidth = st.videoWidth,
                    videoHeight = st.videoHeight,
                    effectiveDpi = st.dpi,
                    lastError = st.error
                )
            }
        }
        engine.start(
            IccoaCarLinkReceiverEngine.Config(
                widthPx = cal.widthPx,
                heightPx = cal.heightPx,
                dpi = cal.effectiveDpi,
                fps = cl.targetFps,
                bitrateMbps = cl.bitrateMbps,
                enableUibcMultiTouch = cl.enableUibcMultiTouch
            )
        )
    }

    override suspend fun stop() {
        stateJob?.cancel()
        stateJob = null
        scope?.cancel()
        scope = null
        engine.stop()
        _state.value = ProtocolRuntimeState(
            activeProtocol = ProjectionProtocol.CARLINK,
            phase = ProtocolConnectionPhase.STOPPED,
            statusText = "ICCOA CarLink 接收服务已停止"
        )
    }

    override fun attachSurface(surface: Surface, widthPx: Int, heightPx: Int) {
        engine.attachSurface(surface)
    }

    override fun detachSurface() {
        engine.detachSurface()
    }

    override fun onWindowCalibrated(calibration: DynamicWindowCalibrationEngine.WindowCalibrationResult) {
        engine.updateDisplayConfig(calibration.widthPx, calibration.heightPx, calibration.effectiveDpi)
    }

    override fun onTouchEvent(event: MotionEvent, viewWidth: Int, viewHeight: Int) {
        val st = engine.state.value
        val (cx, cy) = DynamicWindowCalibrationEngine.mapTouchToCanvas(
            event.x, event.y, viewWidth, viewHeight, st.videoWidth, st.videoHeight
        )
        engine.sendUibcTouch(event.actionMasked, event.getPointerId(0), cx, cy)
    }

    override fun onControlAction(action: ProtocolControlAction) = Unit

    override fun setVolume(volume: Float, muted: Boolean) = Unit
}
