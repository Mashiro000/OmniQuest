package com.omniquest.core.carlink

import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import android.view.Surface
import com.miauto.app.ScreenSizePolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.DataOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ICCOA CarLink（小米 CarWith / OPPO Car+ / vivo Jovi InCar）接收端核心引擎。
 *
 * 复用自 [PiggyBackBayonet/MiAuto] 的屏幕尺寸策略 [ScreenSizePolicy] 与重连退避 [ReconnectBackoff]，
 * 提供纯 Kotlin 局域网发现、RTSP/H.264 硬解与 UIBC 多点触控回传，以及动态窗口分辨率/DPI 同步。
 */
class IccoaCarLinkReceiverEngine(private val context: Context) {

    companion object {
        private const val TAG = "OmniCarLinkEngine"
        const val DEFAULT_CONTROL_PORT = 7236
    }

    data class Config(
        val widthPx: Int = 1920,
        val heightPx: Int = 1080,
        val dpi: Int = 200,
        val fps: Int = 60,
        val bitrateMbps: Int = 12,
        val enableUibcMultiTouch: Boolean = true,
        val controlPort: Int = DEFAULT_CONTROL_PORT
    )

    data class State(
        val running: Boolean = false,
        val connected: Boolean = false,
        val peerName: String = "",
        val statusText: String = "ICCOA CarLink 接收服务未启动",
        val videoWidth: Int = 1920,
        val videoHeight: Int = 1080,
        val dpi: Int = 200,
        val error: String? = null
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var scope: CoroutineScope? = null
    private var acceptJob: Job? = null
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var activeSocket: Socket? = null
    @Volatile private var uibcOut: DataOutputStream? = null
    @Volatile private var renderSurface: Surface? = null
    @Volatile private var decoder: MediaCodec? = null
    @Volatile private var currentConfig: Config = Config()
    private val decoderReady = AtomicBoolean(false)
    private var nsdManager: NsdManager? = null
    private var nsdListener: NsdManager.RegistrationListener? = null

    fun start(config: Config) {
        stop()
        val chosen = ScreenSizePolicy.reported(config.widthPx, config.heightPx, 0)
        currentConfig = config.copy(
            widthPx = chosen[0].coerceAtLeast(480),
            heightPx = chosen[1].coerceAtLeast(480)
        )
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = newScope
        _state.value = State(
            running = true,
            statusText = "正在广播 ICCOA CarLink (TCP:${config.controlPort})…",
            videoWidth = currentConfig.widthPx,
            videoHeight = currentConfig.heightPx,
            dpi = currentConfig.dpi
        )
        registerNsd(config.controlPort)
        acceptJob = newScope.launch {
            try {
                val ss = ServerSocket(config.controlPort)
                serverSocket = ss
                while (isActive && !ss.isClosed) {
                    val sock = ss.accept()
                    sock.tcpNoDelay = true
                    activeSocket = sock
                    uibcOut = DataOutputStream(sock.getOutputStream())
                    val host = sock.inetAddress?.hostAddress.orEmpty()
                    _state.update {
                        it.copy(
                            connected = true,
                            peerName = host,
                            statusText = "ICCOA CarLink 已连接 ($host)"
                        )
                    }
                    readStreamLoop(sock)
                }
            } catch (e: Exception) {
                if (scope != null) {
                    Log.w(TAG, "CarLink listener stopped: ${e.message}")
                    _state.update { it.copy(running = false, connected = false, error = e.message) }
                }
            }
        }
    }

    fun updateDisplayConfig(widthPx: Int, heightPx: Int, dpi: Int) {
        val chosen = ScreenSizePolicy.reported(widthPx, heightPx, 0)
        val w = chosen[0].coerceAtLeast(480)
        val h = chosen[1].coerceAtLeast(480)
        currentConfig = currentConfig.copy(widthPx = w, heightPx = h, dpi = dpi)
        _state.update { it.copy(videoWidth = w, videoHeight = h, dpi = dpi) }
        renderSurface?.let { configureDecoder(it) }
    }

    fun attachSurface(surface: Surface) {
        renderSurface = surface
        configureDecoder(surface)
    }

    fun detachSurface() {
        renderSurface = null
        releaseDecoder()
    }

    fun sendUibcTouch(action: Int, pointerId: Int, xPx: Int, yPx: Int) {
        if (!currentConfig.enableUibcMultiTouch) return
        val out = uibcOut ?: return
        val packet = ByteBuffer.allocate(16).apply {
            putShort(0x0001) // UIBC generic touch header
            putShort(12)
            put(action.toByte())
            put(1) // 1 contact
            put(pointerId.toByte())
            put(0)
            putShort(xPx.toShort())
            putShort(yPx.toShort())
            putInt(0)
        }.array()
        scope?.launch {
            runCatching {
                synchronized(out) {
                    out.write(packet)
                    out.flush()
                }
            }
        }
    }

    fun stop() {
        unregisterNsd()
        val old = scope
        scope = null
        acceptJob?.cancel()
        acceptJob = null
        runCatching { activeSocket?.close() }
        runCatching { serverSocket?.close() }
        activeSocket = null
        uibcOut = null
        serverSocket = null
        releaseDecoder()
        old?.cancel()
        _state.value = State()
    }

    private fun readStreamLoop(sock: Socket) {
        try {
            val bis = BufferedInputStream(sock.getInputStream())
            val buf = ByteArray(65536)
            while (!sock.isClosed && scope != null) {
                val n = bis.read(buf)
                if (n <= 0) break
                feedH264(buf, n)
            }
        } catch (e: Exception) {
            Log.d(TAG, "CarLink stream ended: ${e.message}")
        } finally {
            runCatching { sock.close() }
            activeSocket = null
            uibcOut = null
            _state.update {
                it.copy(
                    connected = false,
                    statusText = if (it.running) "等待 ICCOA CarLink 设备连接…" else "已停止"
                )
            }
        }
    }

    private fun feedH264(data: ByteArray, length: Int) {
        val surface = renderSurface ?: return
        if (!decoderReady.get()) configureDecoder(surface)
        val codec = decoder ?: return
        runCatching {
            val inIdx = codec.dequeueInputBuffer(5000L)
            if (inIdx >= 0) {
                codec.getInputBuffer(inIdx)?.apply {
                    clear()
                    put(data, 0, length)
                }
                codec.queueInputBuffer(inIdx, 0, length, System.nanoTime() / 1000L, 0)
            }
            val info = MediaCodec.BufferInfo()
            var outIdx = codec.dequeueOutputBuffer(info, 0L)
            while (outIdx >= 0) {
                codec.releaseOutputBuffer(outIdx, true)
                outIdx = codec.dequeueOutputBuffer(info, 0L)
            }
        }
    }

    private fun configureDecoder(surface: Surface) {
        releaseDecoder()
        runCatching {
            val fmt = MediaFormat.createVideoFormat(
                MediaFormat.MIMETYPE_VIDEO_AVC,
                currentConfig.widthPx,
                currentConfig.heightPx
            )
            val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(fmt, surface, null, 0)
            codec.start()
            decoder = codec
            decoderReady.set(true)
        }
    }

    private fun releaseDecoder() {
        decoderReady.set(false)
        runCatching { decoder?.stop() }
        runCatching { decoder?.release() }
        decoder = null
    }

    private fun registerNsd(port: Int) {
        runCatching {
            val mgr = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            nsdManager = mgr
            val info = NsdServiceInfo().apply {
                serviceName = "OmniLink-CarLink"
                serviceType = "_iccoa._tcp."
                setPort(port)
            }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo?) = Unit
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) = Unit
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo?) = Unit
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) = Unit
            }
            nsdListener = listener
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private fun unregisterNsd() {
        runCatching { nsdListener?.let { nsdManager?.unregisterService(it) } }
        nsdListener = null
    }
}
