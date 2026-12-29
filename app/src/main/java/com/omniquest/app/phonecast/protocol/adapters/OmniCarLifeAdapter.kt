package com.omniquest.app.phonecast.protocol.adapters

import android.content.Context
import android.view.MotionEvent
import android.view.Surface
import com.omniquest.app.phonecast.protocol.*
import com.taksssss.carone.CarlifeChannel
import com.taksssss.carone.CarlifeFrame
import com.taksssss.carone.CarlifePlusLink
import com.taksssss.carone.CarlifeTouch
import com.taksssss.carone.H264Decoder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 百度 CarLife / CarLife+ 协议适配器（基于 taksssss/carone 完整协议栈移植，GPL-3.0）。
 */
class OmniCarLifeAdapter(private val context: Context) : ProjectionProtocolAdapter {
    override val protocol: ProjectionProtocol = ProjectionProtocol.CARLIFE

    private val _state = MutableStateFlow(
        ProtocolRuntimeState(
            activeProtocol = ProjectionProtocol.CARLIFE,
            phase = ProtocolConnectionPhase.STOPPED,
            statusText = "百度 CarLife 接收服务未启动"
        )
    )
    override val state: StateFlow<ProtocolRuntimeState> = _state.asStateFlow()

    @Volatile private var link: CarlifePlusLink? = null
    @Volatile private var decoder: H264Decoder? = null
    @Volatile private var renderSurface: Surface? = null
    @Volatile private var widthPx: Int = 1920
    @Volatile private var heightPx: Int = 1080

    override suspend fun start(config: ProtocolHubConfig) {
        stop()
        val cf = config.carLife
        val cal = DynamicWindowCalibrationEngine.calibrate(
            windowWidthPx = cf.maxLongEdgePx,
            windowHeightPx = (cf.maxLongEdgePx * 9) / 16,
            density = context.resources.displayMetrics.density,
            maxLongEdgePx = cf.maxLongEdgePx,
            uiDensity = ProtocolUiDensity.STANDARD,
            allowViewAreaHotSwitch = false
        )
        widthPx = cal.widthPx
        heightPx = cal.heightPx

        val dec = H264Decoder(object : H264Decoder.Listener {
            override fun onVideoSize(w: Int, h: Int) {
                widthPx = w
                heightPx = h
                _state.update { it.copy(videoWidth = w, videoHeight = h) }
            }

            override fun onFirstFrame() {
                _state.update { it.copy(phase = ProtocolConnectionPhase.CONNECTED) }
            }

            override fun onError(why: String) {
                _state.update { it.copy(lastError = why) }
            }
        }).also { d ->
            renderSurface?.let { d.start(it) }
        }
        decoder = dec

        val newLink = CarlifePlusLink()
        link = newLink
        _state.value = ProtocolRuntimeState(
            activeProtocol = ProjectionProtocol.CARLIFE,
            phase = ProtocolConnectionPhase.ADVERTISING,
            statusText = "百度 CarLife 等待连接（TCP:${cf.controlPort}/${cf.videoPort}/${cf.audioPort}）…",
            detailText = "${cal.widthPx}×${cal.heightPx} · ${cf.targetFps}fps",
            videoWidth = cal.widthPx,
            videoHeight = cal.heightPx
        )

        newLink.setListener(object : CarlifePlusLink.Listener {
            override fun onFrame(frame: CarlifeFrame) {
                if (frame.channel == CarlifeChannel.VIDEO) {
                    dec.feed(frame.body)
                }
            }

            override fun onState(text: String, connected: Int, total: Int) {
                _state.update {
                    it.copy(
                        phase = if (connected > 0) ProtocolConnectionPhase.CONNECTED else ProtocolConnectionPhase.ADVERTISING,
                        statusText = text.ifBlank { it.statusText },
                        detailText = "通道 $connected/$total · ${widthPx}×${heightPx}"
                    )
                }
            }

            override fun onRoundEnd(round: Int, why: String) {
                dec.resetSession()
            }
        })
        newLink.start()
    }

    override suspend fun stop() {
        runCatching { link?.stop() }
        runCatching { decoder?.stop() }
        link = null
        decoder = null
        _state.value = ProtocolRuntimeState(
            activeProtocol = ProjectionProtocol.CARLIFE,
            phase = ProtocolConnectionPhase.STOPPED,
            statusText = "百度 CarLife 接收服务已停止"
        )
    }

    override fun attachSurface(surface: Surface, widthPx: Int, heightPx: Int) {
        renderSurface = surface
        decoder?.start(surface)
    }

    override fun detachSurface() {
        renderSurface = null
        decoder?.stop()
    }

    override fun onWindowCalibrated(calibration: DynamicWindowCalibrationEngine.WindowCalibrationResult) {
        widthPx = calibration.widthPx
        heightPx = calibration.heightPx
        _state.update {
            it.copy(
                videoWidth = calibration.widthPx,
                videoHeight = calibration.heightPx,
                detailText = "已校准 ${calibration.widthPx}×${calibration.heightPx}"
            )
        }
    }

    override fun onTouchEvent(event: MotionEvent, viewWidth: Int, viewHeight: Int) {
        val (cx, cy) = DynamicWindowCalibrationEngine.mapTouchToCanvas(
            event.x, event.y, viewWidth, viewHeight, widthPx, heightPx
        )
        val body = CarlifeTouch.actionBody(event.actionMasked, cx, cy)
        link?.sendTouch(CarlifeTouch.MSG_ACTION, body)
    }

    override fun onControlAction(action: ProtocolControlAction) = Unit

    override fun setVolume(volume: Float, muted: Boolean) {
        _state.update { it.copy(volume = volume, muted = muted) }
    }
}
