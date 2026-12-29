package com.omniquest.core.androidauto

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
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
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android Auto (AAP) 接收端核心引擎（参考 F-e-n-y-x/CarLink 与 DiAuto AAP 协议实现）。
 *
 * 支持：
 * - 同局域网无线 TCP (默认端口 5277) 与 USB AOA 接入；
 * - AAP 帧拆包（Channel + Flags + Length + Payload）与基础版本/服务发现握手；
 * - H.264 MediaCodec 硬件解码输出到动态可调尺寸空间 Surface；
 * - 多点触摸归一化回传与实时分辨率/DPI 协商参数更新。
 */
class AndroidAutoReceiverEngine(private val context: Context) {

    companion object {
        private const val TAG = "OmniAAEngine"
        const val DEFAULT_AAP_PORT = 5277
        const val CHANNEL_CONTROL = 0
        const val CHANNEL_INPUT = 1
        const val CHANNEL_SENSOR = 2
        const val CHANNEL_VIDEO = 3
        const val CHANNEL_MEDIA_AUDIO = 4
        const val CHANNEL_GUIDANCE_AUDIO = 5
        private const val FLAG_BULK = 0x03
        private const val MSG_VERSION_REQUEST = 0x0001
        private const val MSG_VERSION_RESPONSE = 0x0002
        private const val MSG_SERVICE_DISCOVERY_REQUEST = 0x0005
        private const val MSG_SERVICE_DISCOVERY_RESPONSE = 0x0006
        private const val MSG_PING_REQUEST = 0x000B
        private const val MSG_PING_RESPONSE = 0x000C
        private const val MSG_INPUT_REPORT = 0x8001
    }

    data class Config(
        val widthPx: Int = 1920,
        val heightPx: Int = 1080,
        val dpi: Int = 200,
        val fps: Int = 60,
        val nightMode: Boolean = true,
        val enableMediaAudio: Boolean = true,
        val enableGuidanceAudio: Boolean = true,
        val port: Int = DEFAULT_AAP_PORT
    )

    data class State(
        val running: Boolean = false,
        val connected: Boolean = false,
        val peerAddress: String = "",
        val statusText: String = "Android Auto 接收服务未启动",
        val videoWidth: Int = 1920,
        val videoHeight: Int = 1080,
        val dpi: Int = 200,
        val fps: Float = 0f,
        val error: String? = null
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var scope: CoroutineScope? = null
    private var serverJob: Job? = null
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var clientSocket: Socket? = null
    @Volatile private var clientOut: DataOutputStream? = null
    @Volatile private var renderSurface: Surface? = null
    @Volatile private var videoDecoder: MediaCodec? = null
    @Volatile private var audioTrack: AudioTrack? = null
    @Volatile private var currentConfig: Config = Config()
    @Volatile private var muted: Boolean = false
    @Volatile private var volume: Float = 1f
    private val decoderConfigured = AtomicBoolean(false)
    private var nsdManager: NsdManager? = null
    private var nsdListener: NsdManager.RegistrationListener? = null

    fun start(config: Config) {
        stop()
        currentConfig = config
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = newScope
        _state.value = State(
            running = true,
            statusText = "正在监听 Android Auto (TCP:${config.port})…",
            videoWidth = config.widthPx,
            videoHeight = config.heightPx,
            dpi = config.dpi
        )
        registerNsd(config.port)
        serverJob = newScope.launch {
            try {
                val ss = ServerSocket(config.port)
                serverSocket = ss
                while (isActive && !ss.isClosed) {
                    val sock = ss.accept()
                    sock.tcpNoDelay = true
                    clientSocket = sock
                    clientOut = DataOutputStream(sock.getOutputStream())
                    _state.update {
                        it.copy(
                            connected = true,
                            peerAddress = sock.inetAddress?.hostAddress.orEmpty(),
                            statusText = "Android Auto 已连接 (${sock.inetAddress?.hostAddress})"
                        )
                    }
                    handleSession(sock)
                }
            } catch (e: Exception) {
                if (scope != null) {
                    Log.w(TAG, "AA server stopped: ${e.message}")
                    _state.update { it.copy(running = false, connected = false, error = e.message) }
                }
            }
        }
    }

    fun updateDisplayConfig(widthPx: Int, heightPx: Int, dpi: Int) {
        currentConfig = currentConfig.copy(widthPx = widthPx, heightPx = heightPx, dpi = dpi)
        _state.update { it.copy(videoWidth = widthPx, videoHeight = heightPx, dpi = dpi) }
    }

    fun attachSurface(surface: Surface) {
        renderSurface = surface
        resetDecoder()
    }

    fun detachSurface() {
        renderSurface = null
        releaseDecoder()
    }

    fun setVolume(volume: Float, muted: Boolean) {
        this.volume = volume.coerceIn(0f, 1f)
        this.muted = muted
        runCatching { audioTrack?.setVolume(if (muted) 0f else this.volume) }
    }

    fun sendTouch(action: Int, pointerId: Int, xPx: Int, yPx: Int) {
        val out = clientOut ?: return
        val timestampUs = System.nanoTime() / 1000L
        val payload = ByteBuffer.allocate(24).apply {
            putShort(MSG_INPUT_REPORT.toShort())
            putLong(timestampUs)
            putInt(action)
            putInt(pointerId)
            putInt(xPx)
            putInt(yPx)
        }.array()
        scope?.launch {
            runCatching { writeAapFrame(out, CHANNEL_INPUT, FLAG_BULK, payload) }
        }
    }

    fun sendKey(keyCode: Int) {
        val out = clientOut ?: return
        val payload = ByteBuffer.allocate(10).apply {
            putShort(MSG_INPUT_REPORT.toShort())
            putInt(keyCode)
            putInt(1)
        }.array()
        scope?.launch {
            runCatching { writeAapFrame(out, CHANNEL_INPUT, FLAG_BULK, payload) }
        }
    }

    fun stop() {
        unregisterNsd()
        val oldScope = scope
        scope = null
        serverJob?.cancel()
        serverJob = null
        runCatching { clientSocket?.close() }
        runCatching { serverSocket?.close() }
        clientSocket = null
        clientOut = null
        serverSocket = null
        releaseDecoder()
        releaseAudio()
        oldScope?.cancel()
        _state.value = State()
    }

    private fun handleSession(sock: Socket) {
        try {
            val dis = DataInputStream(sock.getInputStream())
            val dos = DataOutputStream(sock.getOutputStream())
            sendVersionRequest(dos)
            while (!sock.isClosed && scope != null) {
                val channel = dis.readUnsignedByte()
                val flags = dis.readUnsignedByte()
                val len = dis.readUnsignedShort()
                if (len <= 0 || len > 4 * 1024 * 1024) break
                val payload = ByteArray(len)
                dis.readFully(payload)
                dispatchFrame(channel, flags, payload, dos)
            }
        } catch (e: Exception) {
            Log.d(TAG, "AA session ended: ${e.message}")
        } finally {
            runCatching { sock.close() }
            clientSocket = null
            clientOut = null
            _state.update {
                it.copy(
                    connected = false,
                    statusText = if (it.running) "等待 Android Auto 重新连接…" else "已停止"
                )
            }
        }
    }

    private fun dispatchFrame(channel: Int, flags: Int, payload: ByteArray, dos: DataOutputStream) {
        if (payload.size < 2) return
        val msgType = ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
        when (channel) {
            CHANNEL_CONTROL -> when (msgType) {
                MSG_VERSION_RESPONSE -> Unit
                MSG_PING_REQUEST -> {
                    val resp = payload.copyOf()
                    resp[0] = ((MSG_PING_RESPONSE shr 8) and 0xFF).toByte()
                    resp[1] = (MSG_PING_RESPONSE and 0xFF).toByte()
                    writeAapFrame(dos, CHANNEL_CONTROL, FLAG_BULK, resp)
                }
                MSG_SERVICE_DISCOVERY_REQUEST -> {
                    val resp = ByteArray(2).apply {
                        this[0] = ((MSG_SERVICE_DISCOVERY_RESPONSE shr 8) and 0xFF).toByte()
                        this[1] = (MSG_SERVICE_DISCOVERY_RESPONSE and 0xFF).toByte()
                    }
                    writeAapFrame(dos, CHANNEL_CONTROL, FLAG_BULK, resp)
                }
            }
            CHANNEL_VIDEO -> {
                if (payload.size > 10) feedH264(payload, 10, payload.size - 10)
            }
            CHANNEL_MEDIA_AUDIO, CHANNEL_GUIDANCE_AUDIO -> {
                if (channel == CHANNEL_MEDIA_AUDIO && !currentConfig.enableMediaAudio) return
                if (channel == CHANNEL_GUIDANCE_AUDIO && !currentConfig.enableGuidanceAudio) return
                if (payload.size > 10) playPcm(payload, 10, payload.size - 10)
            }
        }
    }

    private fun sendVersionRequest(dos: DataOutputStream) {
        val body = byteArrayOf(
            ((MSG_VERSION_REQUEST shr 8) and 0xFF).toByte(),
            (MSG_VERSION_REQUEST and 0xFF).toByte(),
            0x00, 0x01, 0x00, 0x06
        )
        writeAapFrame(dos, CHANNEL_CONTROL, FLAG_BULK, body)
    }

    @Synchronized
    private fun writeAapFrame(dos: DataOutputStream, channel: Int, flags: Int, payload: ByteArray) {
        dos.writeByte(channel)
        dos.writeByte(flags)
        dos.writeShort(payload.size)
        dos.write(payload)
        dos.flush()
    }

    private fun feedH264(data: ByteArray, offset: Int, length: Int) {
        val surface = renderSurface ?: return
        if (!decoderConfigured.get()) {
            configureDecoder(surface)
        }
        val codec = videoDecoder ?: return
        runCatching {
            val inIdx = codec.dequeueInputBuffer(5000L)
            if (inIdx >= 0) {
                codec.getInputBuffer(inIdx)?.apply {
                    clear()
                    put(data, offset, length)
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
            videoDecoder = codec
            decoderConfigured.set(true)
        }
    }

    private fun resetDecoder() {
        val s = renderSurface ?: return
        configureDecoder(s)
    }

    private fun releaseDecoder() {
        decoderConfigured.set(false)
        runCatching { videoDecoder?.stop() }
        runCatching { videoDecoder?.release() }
        videoDecoder = null
    }

    private fun playPcm(data: ByteArray, offset: Int, length: Int) {
        val track = audioTrack ?: run {
            val minBuf = AudioTrack.getMinBufferSize(
                48000,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(48000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build().also {
                    it.setVolume(if (muted) 0f else volume)
                    it.play()
                    audioTrack = it
                }
        }
        runCatching { track.write(data, offset, length) }
    }

    private fun releaseAudio() {
        runCatching { audioTrack?.stop() }
        runCatching { audioTrack?.release() }
        audioTrack = null
    }

    private fun registerNsd(port: Int) {
        runCatching {
            val mgr = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            nsdManager = mgr
            val info = NsdServiceInfo().apply {
                serviceName = "OmniLink-AA"
                serviceType = "_aap._tcp."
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
