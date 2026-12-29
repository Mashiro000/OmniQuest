package com.omniquest.app.phonecast.protocol.adapters

import android.content.Context
import android.view.MotionEvent
import android.view.Surface
import com.omniquest.app.phonecast.protocol.*
import com.omniquest.core.androidauto.AndroidAutoReceiverEngine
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
 * Android Auto (AAP) 协议适配器（基于 F-e-n-y-x/CarLink 架构参考，AGPL-3.0）。
 */
class OmniAndroidAutoAdapter(private val context: Context) : ProjectionProtocolAdapter {
    override val protocol: ProjectionProtocol = ProjectionProtocol.ANDROID_AUTO

    private val engine = AndroidAutoReceiverEngine(context.applicationContext)
    private val _state = MutableStateFlow(
        ProtocolRuntimeState(
            activeProtocol = ProjectionProtocol.ANDROID_AUTO,
            phase = ProtocolConnectionPhase.STOPPED,
            statusText = "Android Auto 接收服务未启动"
        )
    )
    override val state: StateFlow<ProtocolRuntimeState> = _state.asStateFlow()

    private var scope: CoroutineScope? = null
    private var stateJob: Job? = null

    override suspend fun start(config: ProtocolHubConfig) {
        stop()
        val aa = config.androidAuto
        val cal = DynamicWindowCalibrationEngine.calibrate(
            windowWidthPx = aa.maxLongEdgePx,
            windowHeightPx = (aa.maxLongEdgePx * 9) / 16,
            density = context.resources.displayMetrics.density,
            maxLongEdgePx = aa.maxLongEdgePx,
            uiDensity = aa.uiDensity,
            customDpi = aa.customDpi,
            allowViewAreaHotSwitch = false
        )
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = newScope
        stateJob = newScope.launch {
            engine.state.collect { st ->
                _state.value = ProtocolRuntimeState(
                    activeProtocol = ProjectionProtocol.ANDROID_AUTO,
                    phase = when {
                        st.connected -> ProtocolConnectionPhase.CONNECTED
                        st.error != null -> ProtocolConnectionPhase.ERROR
                        st.running -> ProtocolConnectionPhase.ADVERTISING
                        else -> ProtocolConnectionPhase.STOPPED
                    },
                    connectedDeviceName = st.peerAddress,
                    statusText = st.statusText,
                    detailText = "${st.videoWidth}×${st.videoHeight} · ${st.dpi} DPI",
                    videoWidth = st.videoWidth,
                    videoHeight = st.videoHeight,
                    effectiveDpi = st.dpi,
                    fps = st.fps,
                    lastError = st.error
                )
            }
        }
        engine.start(
            AndroidAutoReceiverEngine.Config(
                widthPx = cal.widthPx,
                heightPx = cal.heightPx,
                dpi = cal.effectiveDpi,
                fps = aa.targetFps,
                nightMode = aa.nightMode != ProtocolNightMode.LIGHT,
                enableMediaAudio = aa.enableMediaAudio,
                enableGuidanceAudio = aa.enableGuidanceAudio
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
            activeProtocol = ProjectionProtocol.ANDROID_AUTO,
            phase = ProtocolConnectionPhase.STOPPED,
            statusText = "Android Auto 接收服务已停止"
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
        engine.sendTouch(event.actionMasked, event.getPointerId(0), cx, cy)
    }

    override fun onControlAction(action: ProtocolControlAction) {
        when (action) {
            ProtocolControlAction.HOME -> engine.sendKey(android.view.KeyEvent.KEYCODE_HOME)
            ProtocolControlAction.BACK -> engine.sendKey(android.view.KeyEvent.KEYCODE_BACK)
            ProtocolControlAction.VOICE_ASSISTANT -> engine.sendKey(android.view.KeyEvent.KEYCODE_VOICE_ASSIST)
            else -> Unit
        }
    }

    override fun setVolume(volume: Float, muted: Boolean) {
        engine.setVolume(volume, muted)
    }
}
