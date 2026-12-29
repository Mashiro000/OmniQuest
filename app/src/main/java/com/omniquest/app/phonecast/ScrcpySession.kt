package com.omniquest.app.phonecast

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.Surface
import com.omniquest.app.BuildConfig
import com.omniquest.core.adb.RemoteAdbClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * Manages a single live Genymobile/scrcpy v5.0.1 session (Video + Audio + Control)
 * over [RemoteAdbClient].
 */
class ScrcpySession(
    val sessionId: String = UUID.randomUUID().toString(),
    val packageName: String,
    val appLabel: String,
    val mode: PhoneSessionMode,
    initialAspectMode: PhoneAspectMode,
    private val adbClient: RemoteAdbClient,
    private val configProvider: () -> PhoneCastConfig,
    private val ownsPhoneAudio: (String) -> Boolean,
    private val onRemoteClipboard: (String) -> Unit,
    private val onSessionError: (String) -> Unit,
    private val beforeSingleAppStart: (suspend () -> Unit)? = null
) : Closeable {
    companion object {
        private const val TAG = "OmniLinkSession"
        private val newDisplayLog = Regex("""New display: \d+x\d+/\d+ \(id=(\d+)\)$""")
        private val PACKAGE_NAME_REGEX = Regex("""[A-Za-z_][A-Za-z0-9_.]*""")
    }

    data class SessionUiState(
        val connected: Boolean = false,
        val firstFrameRendered: Boolean = false,
        val statusMessage: String = "正在启动手机投屏引擎...",
        val error: String? = null,
        val videoWidth: Int = 1080,
        val videoHeight: Int = 1920,
        val localRotationDeg: Int = 0,
        val fps: Float = 0f,
        val aspectMode: PhoneAspectMode = PhoneAspectMode.LANDSCAPE_16_9,
        val currentDpi: Int = 200,
        val muted: Boolean = false,
        val windowVolume: Float = 1f,
        val relaysPhoneAudio: Boolean = false,
        val screenOff: Boolean = false,
        val codecLabel: String = "",
        val isRecording: Boolean = false,
        val recordingDurationSec: Int = 0
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val controlExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "OmniLink-Ctrl-$sessionId").apply { isDaemon = true }
    }
    private val closed = AtomicBoolean(false)
    private val clipboardSeq = AtomicLong(1L)

    // Coalesce high-frequency ACTION_MOVE events per pointer so stop-and-wait ADB control writes never queue stale drags
    private data class PendingTouchMove(val pointerId: Long, val x: Int, val y: Int, val screenWidth: Int, val screenHeight: Int, val pressure: Float)
    private val pendingTouchMoves = java.util.concurrent.ConcurrentHashMap<Long, PendingTouchMove>()
    private val touchMoveFlushScheduled = AtomicBoolean(false)

    private val _state = MutableStateFlow(
        SessionUiState(
            videoWidth = initialAspectMode.defaultWidth,
            videoHeight = initialAspectMode.defaultHeight,
            aspectMode = initialAspectMode
        )
    )
    val state: StateFlow<SessionUiState> = _state.asStateFlow()

    @Volatile private var renderSurface: Surface? = null
    @Volatile private var serverStream: RemoteAdbClient.AdbStream? = null
    @Volatile private var virtualDisplay: Pair<RemoteAdbClient.AdbStream, Int>? = null
    private val densityLock = Mutex()
    @Volatile private var videoStream: RemoteAdbClient.AdbStream? = null
    @Volatile private var audioStream: RemoteAdbClient.AdbStream? = null
    @Volatile private var controlStream: RemoteAdbClient.AdbStream? = null
    @Volatile private var controlDos: DataOutputStream? = null
    private val audioLock = Any()
    @Volatile private var audioTrack: AudioTrack? = null
    @Volatile private var masterVolume: Float = 1f
    @Volatile private var videoCodecInstance: MediaCodec? = null
    @Volatile private var videoOutputThread: Thread? = null
    @Volatile private var lastVideoConfigBytes: ByteArray? = null
    @Volatile private var currentVideoMime: String = MediaFormat.MIMETYPE_VIDEO_AVC

    private var sessionJob: Job? = null
    private var backRecoveryJob: Job? = null
    @Volatile private var restarting: Boolean = false
    @Volatile private var lastCustomDpi: Int = 0
    @Volatile private var lastQualityOverride: PhoneQualityPreset? = null
    @Volatile private var lastRequestedWidth: Int = 0
    @Volatile private var lastRequestedHeight: Int = 0
    private val surfaceLock = Any()

    // Local MP4 screen recording via MediaMuxer directly from the live scrcpy video stream
    private val recordLock = Any()
    @Volatile private var recordingActive: Boolean = false
    private var recordMuxer: MediaMuxer? = null
    private var recordVideoTrackIndex: Int = -1
    private var recordMuxerStarted: Boolean = false
    private var recordOutputFile: File? = null
    private var recordFirstPtsUs: Long = -1L
    private var recordLastPtsUs: Long = -1L
    private var recordStartWallMs: Long = 0L

    fun attachSurface(surface: Surface?) {
        synchronized(surfaceLock) {
            renderSurface = surface
            if (surface != null && surface.isValid) {
                val cfg = lastVideoConfigBytes
                val s = _state.value
                if (cfg != null && s.videoWidth > 0 && s.videoHeight > 0) {
                    runCatching { reconfigureVideoDecoderLocked(currentVideoMime, s.videoWidth, s.videoHeight, cfg) }
                    // Ask scrcpy-server for an immediate IDR keyframe so TextureView displays instantly
                    postControl { ScrcpyProtocol.writeEmptyCommand(it, ScrcpyProtocol.TYPE_RESET_VIDEO) }
                }
            }
        }
    }

    fun detachSurface(surface: Surface?) {
        synchronized(surfaceLock) {
            if (surface == null || renderSurface === surface) {
                renderSurface = null
            }
        }
    }

    fun start(customDpi: Int = 0, qualityOverride: PhoneQualityPreset? = null, initialMuted: Boolean = false) {
        if (sessionJob != null) return
        lastCustomDpi = customDpi
        lastQualityOverride = qualityOverride
        _state.update { it.copy(muted = initialMuted) }
        sessionJob = scope.launch {
            runSession(customDpi, qualityOverride)
        }
    }

    /**
     * Hot-restarts the scrcpy stream on the SAME live Surface when resolution, FPS, bitrate, codec, or audio changes.
     */
    fun restartStream() = restartStream(null)

    @Synchronized
    private fun restartStream(qualityOverride: PhoneQualityPreset?) {
        if (closed.get() || restarting) return
        restarting = true
        val prevJob = sessionJob
        sessionJob = scope.launch {
            closeStreamsOnly()
            prevJob?.cancelAndJoin()
            closeStreamsOnly()
            if (closed.get()) return@launch
            restarting = false
            lastQualityOverride = qualityOverride
            runSession(lastCustomDpi, qualityOverride)
        }
    }

    @Volatile
    private var virtualDisplayMaxSize = 0

    private fun virtualDisplaySize(width: Int, height: Int): Pair<Int, Int> {
        val longEdge = maxOf(width, height)
        val limit = virtualDisplayMaxSize
        val scale = if (limit in 1 until longEdge) limit.toDouble() / longEdge else 1.0
        val scaledWidth = ((width * scale).toInt() and 0xFFF8).coerceAtLeast(8)
        val scaledHeight = ((height * scale).toInt() and 0xFFF8).coerceAtLeast(8)
        return scaledWidth to scaledHeight
    }

    private suspend fun runSession(customDpi: Int, qualityOverride: PhoneQualityPreset?) {
        _state.update { it.copy(connected = false, firstFrameRendered = false, error = null,
            statusMessage = "正在启动 scrcpy 服务端...") }
        var firstFrameWatchdog: Job? = null
        val cfg = configProvider()
        masterVolume = cfg.masterVolume
        val scid = Random.nextInt(1, 0x7FFFFFFF)
        val socketName = "scrcpy_%08x".format(scid)

        val effectiveMaxSize = qualityOverride?.maxSize ?: cfg.maxSize
        val effectiveFps = qualityOverride?.maxFps ?: cfg.maxFps
        val effectiveBitrate = (qualityOverride?.bitrateMbps ?: cfg.bitrateMbps).coerceIn(2, 40) * 1_000_000
        val aspect = _state.value.aspectMode
        val dpi = when {
            customDpi > 0 -> customDpi
            cfg.defaultDpi > 0 -> cfg.defaultDpi
            else -> aspect.defaultDpi
        }
        _state.update { it.copy(currentDpi = dpi) }

        val args = mutableListOf(
            ScrcpyProtocol.SCRCPY_VERSION,
            "scid=%08x".format(scid),
            "log_level=info",
            "tunnel_forward=true",
            "send_dummy_byte=true",
            "send_device_meta=true",
            "send_stream_meta=true",
            "send_frame_meta=true",
            "video=true",
            "video_codec=${cfg.videoCodec.scrcpyValue}",
            "video_codec_options=i-frame-interval=5,priority=0",
            "video_bit_rate=$effectiveBitrate",
            "max_fps=$effectiveFps",
            "downsize_on_error=true",
            "cleanup=false"
        )

        val enableAudio = cfg.audioEnabled && ownsPhoneAudio(sessionId)
        _state.update { it.copy(relaysPhoneAudio = enableAudio) }
        val enableControl = mode != PhoneSessionMode.CAMERA_PIP

        args += "audio=$enableAudio"
        if (enableAudio) {
            args += "audio_codec=${cfg.audioCodec.scrcpyValue}"
            if (cfg.audioDup) args += "audio_dup=true"
        }
        args += "control=$enableControl"
        if (enableControl) {
            args += "clipboard_autosync=${cfg.clipboardSyncEnabled}"
            if (cfg.stayAwakeWhileConnected) args += "stay_awake=true"
        }

        when (mode) {
            PhoneSessionMode.SINGLE_APP -> {
                virtualDisplayMaxSize = effectiveMaxSize
                val reqW = lastRequestedWidth
                val reqH = lastRequestedHeight
                val (w, h) = if (reqW > 0 && reqH > 0) {
                    virtualDisplaySize(reqW, reqH)
                } else {
                    virtualDisplaySize(aspect.defaultWidth, aspect.defaultHeight)
                }
                args += "new_display=${w}x${h}/$dpi"
                args += "flex_display=true"
                args += "vd_system_decorations=false"
                args += "vd_destroy_content=${!cfg.keepContentOnWindowClose}"
            }
            PhoneSessionMode.FULL_MIRROR -> {
                if (effectiveMaxSize > 0) args += "max_size=$effectiveMaxSize"
                // Ensure physical Display 0 respects app portrait/landscape requests (games -> landscape, exit -> portrait)
                scope.launch {
                    runCatching {
                        adbClient.execShell("wm set-ignore-orientation-request -d 0 false", timeoutMs = 4_000L)
                    }
                }
            }
            PhoneSessionMode.CAMERA_PIP -> {
                args += "video_source=camera"
                args += "camera_facing=${cfg.cameraFacing}"
                args += "camera_size=1280x720"
            }
        }

        val serverCmd = "CLASSPATH=${ScrcpyProtocol.REMOTE_SERVER_PATH} " +
            "app_process / com.genymobile.scrcpy.Server ${args.joinToString(" ")}"

        try {
            if (mode == PhoneSessionMode.SINGLE_APP) {
                beforeSingleAppStart?.invoke()
            }
            _state.update { it.copy(statusMessage = "正在启动 scrcpy 服务端...") }
            val srv = adbClient.openStream("shell:$serverCmd", 10_000L)
            serverStream = srv
            Log.i(TAG, "scrcpy shell channel opened, version=${ScrcpyProtocol.SCRCPY_VERSION}")

            // Drain server stdout/stderr in background for diagnostics
            val serverExited = AtomicBoolean(false)
            scope.launch {
                runCatching {
                    val reader = srv.inputStream.bufferedReader()
                    while (isActive && !closed.get()) {
                        val line = reader.readLine() ?: break
                        if (line.contains("INFO: Device:")) Log.i(TAG, "Phone scrcpy server started")
                        if (mode == PhoneSessionMode.SINGLE_APP) {
                            val displayId = newDisplayLog.find(line)?.groupValues?.get(1)?.toIntOrNull()
                            if (displayId != null && displayId > 0 && serverStream === srv) {
                                virtualDisplay = srv to displayId
                                Log.i(TAG, "Session virtual display ready: id=$displayId")
                                scope.launch {
                                    adbClient.execShell("wm set-ignore-orientation-request -d $displayId true", timeoutMs = 4_000L)
                                        .onSuccess { out ->
                                            if (out.contains("Unknown", ignoreCase = true) || out.contains("Error", ignoreCase = true)) {
                                                Log.w(TAG, "wm set-ignore-orientation-request unsupported on display $displayId: ${out.trim()}")
                                            }
                                        }
                                        .onFailure { e ->
                                            Log.w(TAG, "wm set-ignore-orientation-request failed on display $displayId: ${e.message}")
                                        }
                                }
                            }
                        }
                    }
                }
                serverExited.set(true)
            }

            // Retry while the phone starts app_process and wait for the first socket marker.
            _state.update { it.copy(statusMessage = "正在建立视频通道...") }
            var vStream: RemoteAdbClient.AdbStream? = null
            withTimeoutOrNull(12_000L) {
                while (!closed.get() && !serverExited.get()) {
                    val candidate = try {
                        adbClient.openLocalAbstract(socketName, 1_500L)
                    } catch (e: IOException) {
                        delay(180)
                        continue
                    }
                    videoStream = candidate
                    Log.i(TAG, "Video ADB channel opened")
                    val dummy = runInterruptible { candidate.inputStream.read() }
                    if (dummy != 0) throw IOException("scrcpy 视频握手标记无效")
                    vStream = candidate
                    break
                }
            }
            val video = vStream ?: throw IOException(
                if (serverExited.get()) "手机端 scrcpy 服务在建立视频通道前退出" else "等待 scrcpy 视频通道或握手标记超时"
            )

            // Connect audio & control sockets in exact DesktopConnection.open order
            val aStream = if (enableAudio) {
                adbClient.openLocalAbstract(socketName, 5_000L).also { audioStream = it }
            } else null

            val cStream = if (enableControl) {
                adbClient.openLocalAbstract(socketName, 5_000L).also { controlStream = it }
            } else null

            if (cStream != null) {
                controlDos = DataOutputStream(cStream.outputStream)
                if (mode == PhoneSessionMode.SINGLE_APP && packageName.isNotBlank()) {
                    sendStartApp(packageName)
                }
                if (cfg.turnScreenOffOnConnect || (mode == PhoneSessionMode.FULL_MIRROR && cfg.turnScreenOffOnMirror)) {
                    sendDisplayPower(false)
                    // Retry once after 450ms for OEMs (e.g. HyperOS/ColorOS) that ignore early power-off before first frame
                    scope.launch {
                        delay(450L)
                        if (!closed.get()) sendDisplayPower(false)
                    }
                }
                // Launch control reader for remote clipboard sync
                scope.launch { runControlReader(DataInputStream(cStream.inputStream)) }
            }

            if (aStream != null) {
                scope.launch { runAudioLoop(aStream, cfg.audioBufferMs) }
            }

            // Video loop (blocking on this coroutine with large BufferedInputStream for zero-stall reads)
            _state.update { it.copy(statusMessage = "正在读取视频协议头...") }
            val startupTimedOut = AtomicBoolean(false)
            firstFrameWatchdog = scope.launch {
                delay(12_000)
                if (!_state.value.firstFrameRendered) {
                    startupTimedOut.set(true)
                    video.close()
                }
            }
            try {
                runVideoLoop(DataInputStream(BufferedInputStream(video.inputStream, 256 * 1024)))
            } catch (e: IOException) {
                if (startupTimedOut.get()) throw IOException("${_state.value.statusMessage.removeSuffix("...")}超时", e)
                throw e
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!closed.get() && !restarting) {
                Log.e(TAG, "Session error: ${e.message}", e)
                val error = e.message ?: "投屏连接中断"
                _state.update { it.copy(connected = false, error = error) }
                onSessionError(error)
            }
        } finally {
            firstFrameWatchdog?.cancel()
            if (!restarting) {
                closeInternal()
            }
        }
    }

    private val decodedFrames = AtomicLong()
    private val textureFrames = AtomicLong()
    private val debugStatsLock = Any()
    private val debugDecDeltasUs = ArrayList<Long>(256)
    private val debugDecLatUs = ArrayList<Long>(256)
    private val debugPtsEnqueueNs = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    @Volatile private var debugLastDecOutNs = 0L

    internal fun onVideoTextureUpdated() {
        if (BuildConfig.DEBUG) textureFrames.incrementAndGet()
    }

    private fun pctUs(list: List<Long>, p: Double): Double {
        if (list.isEmpty()) return 0.0
        val s = list.sorted()
        val idx = ((p / 100.0) * (s.size - 1)).toInt().coerceIn(0, s.size - 1)
        return s[idx] / 1000.0
    }

    private fun runVideoLoop(dis: DataInputStream) {
        // 1. Read 64-byte device name meta (sent on first socket)
        val deviceMeta = ByteArray(64)
        dis.readFully(deviceMeta)

        // 2. Read 4-byte video codec ID
        val codecId = dis.readInt()
        if (codecId == 0 || codecId == 1) {
            throw IOException("手机端视频编码器初始化失败 (code=$codecId)")
        }
        val (mime, codecLabel) = when (codecId) {
            ScrcpyProtocol.CODEC_H265 -> MediaFormat.MIMETYPE_VIDEO_HEVC to "H.265"
            ScrcpyProtocol.CODEC_AV1 -> MediaFormat.MIMETYPE_VIDEO_AV1 to "AV1"
            else -> MediaFormat.MIMETYPE_VIDEO_AVC to "H.264"
        }
        currentVideoMime = mime
        _state.update { it.copy(connected = true, statusMessage = "正在等待解码器首帧...", codecLabel = codecLabel, error = null) }

        Log.i(TAG, "Video protocol header read: $codecLabel")
        var curW = _state.value.videoWidth
        var curH = _state.value.videoHeight
        var received = 0
        var inputTimeouts = 0
        var previousPtsUs = Long.MIN_VALUE
        var windowPtsUs = 0L
        var windowNs = 0L
        var previousNs = 0L
        var maxReceiveGapNs = 0L
        var maxSourceGapUs = 0L
        val srcDeltasUs = ArrayList<Long>(256)
        val rcvDeltasUs = ArrayList<Long>(256)

        while (!closed.get()) {
            when (val pkt = ScrcpyProtocol.readStreamPacket(dis)) {
                is ScrcpyProtocol.StreamPacket.SessionResize -> {
                    val prevW = curW
                    val prevH = curH
                    curW = pkt.width
                    curH = pkt.height
                    val dimsChanged = curW != prevW || curH != prevH
                    _state.update {
                        it.copy(
                            videoWidth = curW,
                            videoHeight = curH,
                            localRotationDeg = if (dimsChanged) 0 else it.localRotationDeg
                        )
                    }
                    Log.i(TAG, "Session resize -> ${curW}x${curH}")
                    // If scrcpy v5.0.1 flex_display initialized at 512x512 placeholder, immediately push our target size!
                    if (mode == PhoneSessionMode.SINGLE_APP && curW == 512 && curH == 512) {
                        val target = _state.value.aspectMode
                        val reqW = lastRequestedWidth.takeIf { it > 0 } ?: target.defaultWidth
                        val reqH = lastRequestedHeight.takeIf { it > 0 } ?: target.defaultHeight
                        resizeVirtualDisplay(reqW, reqH, target)
                    }
                }
                is ScrcpyProtocol.StreamPacket.MediaFrame -> {
                    if (pkt.isConfig) {
                        lastVideoConfigBytes = pkt.data
                        synchronized(surfaceLock) {
                            if (renderSurface?.isValid == true) {
                                reconfigureVideoDecoderLocked(mime, curW, curH, pkt.data)
                            }
                        }
                    } else {
                        if (BuildConfig.DEBUG) {
                            val now = System.nanoTime()
                            debugPtsEnqueueNs[pkt.ptsUs] = now
                            if (previousPtsUs == Long.MIN_VALUE) {
                                windowNs = now
                                windowPtsUs = pkt.ptsUs
                            } else {
                                received++
                                val rcvGapNs = now - previousNs
                                val srcGapUs = pkt.ptsUs - previousPtsUs
                                maxReceiveGapNs = maxOf(maxReceiveGapNs, rcvGapNs)
                                maxSourceGapUs = maxOf(maxSourceGapUs, srcGapUs)
                                if (srcGapUs in 1..94_999L) srcDeltasUs.add(srcGapUs)
                                if (rcvGapNs > 0) rcvDeltasUs.add(rcvGapNs / 1000L)
                            }
                            previousNs = now
                            previousPtsUs = pkt.ptsUs
                            val elapsedNs = now - windowNs
                            if (elapsedNs >= 2_000_000_000L) {
                                val elapsedSeconds = elapsedNs / 1e9
                                val sourceSeconds = (pkt.ptsUs - windowPtsUs) / 1e6
                                val sourceFps = if (sourceSeconds > 0) received / sourceSeconds else 0.0
                                val decList: List<Long>
                                val latList: List<Long>
                                synchronized(debugStatsLock) {
                                    decList = ArrayList(debugDecDeltasUs)
                                    latList = ArrayList(debugDecLatUs)
                                    debugDecDeltasUs.clear()
                                    debugDecLatUs.clear()
                                }
                                if (debugPtsEnqueueNs.size > 512) debugPtsEnqueueNs.clear()
                                val rcvBurst = rcvDeltasUs.count { it < 6_000L }
                                val decBurst = decList.count { it < 6_000L }
                                Log.i(
                                    TAG,
                                    String.format(
                                        java.util.Locale.US,
                                        "Cast metrics: sec=%.2f srcFps=%.2f rcvFps=%.2f decFps=%.2f texFps=%.1f to=%d " +
                                            "srcP50=%.1f srcP90=%.1f srcMax=%.1f | " +
                                            "rcvP50=%.1f rcvP90=%.1f rcvMax=%.1f rcvBurst=%d/%d | " +
                                            "decP50=%.1f decP90=%.1f decBurst=%d/%d decLatP50=%.1f decLatP90=%.1f",
                                        elapsedSeconds, sourceFps, received / elapsedSeconds,
                                        decodedFrames.getAndSet(0) / elapsedSeconds,
                                        textureFrames.getAndSet(0) / elapsedSeconds,
                                        inputTimeouts,
                                        pctUs(srcDeltasUs, 50.0), pctUs(srcDeltasUs, 90.0), maxSourceGapUs / 1000.0,
                                        pctUs(rcvDeltasUs, 50.0), pctUs(rcvDeltasUs, 90.0), maxReceiveGapNs / 1e6,
                                        rcvBurst, rcvDeltasUs.size,
                                        pctUs(decList, 50.0), pctUs(decList, 90.0), decBurst, decList.size,
                                        pctUs(latList, 50.0), pctUs(latList, 90.0)
                                    )
                                )
                                windowNs = now
                                windowPtsUs = pkt.ptsUs
                                received = 0
                                inputTimeouts = 0
                                maxReceiveGapNs = 0
                                maxSourceGapUs = 0
                                srcDeltasUs.clear()
                                rcvDeltasUs.clear()
                            }
                        }
                        if (recordingActive) {
                            writeVideoPacketToRecorder(mime, curW, curH, pkt)
                        }
                        val codec = videoCodecInstance
                        if (codec == null) {
                            synchronized(surfaceLock) {
                                val cfgBytes = lastVideoConfigBytes
                                if (renderSurface?.isValid == true && cfgBytes != null) {
                                    reconfigureVideoDecoderLocked(mime, curW, curH, cfgBytes)
                                }
                            }
                        }
                        val activeCodec = videoCodecInstance ?: continue
                        try {
                            val inIdx = activeCodec.dequeueInputBuffer(20_000L)
                            if (inIdx >= 0) {
                                val inBuf = activeCodec.getInputBuffer(inIdx)
                                if (inBuf != null) {
                                    inBuf.clear()
                                    inBuf.put(pkt.data)
                                    val flags = if (pkt.isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                                    activeCodec.queueInputBuffer(inIdx, 0, pkt.data.size, pkt.ptsUs, flags)
                                }
                            } else if (BuildConfig.DEBUG) {
                                inputTimeouts++
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Video decode input error, resetting codec: ${e.message}")
                            synchronized(surfaceLock) {
                                releaseVideoDecoderLocked()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun reconfigureVideoDecoderLocked(mime: String, width: Int, height: Int, csdBytes: ByteArray) {
        releaseVideoDecoderLocked()
        val surface = renderSurface ?: return
        if (!surface.isValid) return

        val codec = MediaCodec.createDecoderByType(mime)
        val format = MediaFormat.createVideoFormat(mime, width.coerceAtLeast(64), height.coerceAtLeast(64))
        format.setByteBuffer("csd-0", ByteBuffer.wrap(csdBytes))
        // Request realistic high operating rate (120fps) instead of Short.MAX_VALUE (32767)
        // which causes Qualcomm C2Vdec to fall back to the 30fps clock table under concurrent decode load.
        val cfgFps = configProvider().maxFps
        val targetRate = if (cfgFps <= 0) 120 else cfgFps.coerceIn(60, 120)
        format.setInteger(MediaFormat.KEY_PRIORITY, 0)
        format.setInteger(MediaFormat.KEY_OPERATING_RATE, targetRate)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { surface.setFrameRate(targetRate.toFloat(), Surface.FRAME_RATE_COMPATIBILITY_DEFAULT) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && configProvider().lowLatencyMode) {
            format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        }
        runCatching { format.setInteger("vendor.qti-ext-dec-low-latency.enable", 1) }
        runCatching { format.setInteger("vendor.low-latency.enable", 1) }
        codec.configure(format, surface, null, 0)
        codec.start()
        videoCodecInstance = codec
        Log.i(TAG, "Video decoder started: ${width}x$height")
        codec.setOnFrameRenderedListener({ decoder, _, _ ->
            if (videoCodecInstance === decoder && !_state.value.firstFrameRendered) {
                _state.update { it.copy(firstFrameRendered = true, statusMessage = "已连接 (${it.codecLabel})") }
                Log.i(TAG, "First video frame rendered to surface")
            }
        }, Handler(Looper.getMainLooper()))

        // Dedicated high-priority output drain thread: drop stale backlog frames and render only the latest frame immediately
        val outThread = Thread({
            val outInfo = MediaCodec.BufferInfo()
            var frameCount = 0
            var lastFpsTs = System.currentTimeMillis()
            while (!closed.get() && videoCodecInstance === codec && !Thread.currentThread().isInterrupted) {
                try {
                    var latestIdx = codec.dequeueOutputBuffer(outInfo, 10_000L)
                    if (latestIdx < 0) continue

                    // Drain any queued older decoded frames so display never lags or piles up when source FPS exceeds panel VSync
                    while (true) {
                        val nextIdx = codec.dequeueOutputBuffer(outInfo, 0L)
                        if (nextIdx >= 0) {
                            codec.releaseOutputBuffer(latestIdx, false)
                            latestIdx = nextIdx
                        } else {
                            break
                        }
                    }

                    val releaseNowNs = System.nanoTime()
                    codec.releaseOutputBuffer(latestIdx, true)
                    if (BuildConfig.DEBUG) {
                        decodedFrames.incrementAndGet()
                        val prev = debugLastDecOutNs
                        debugLastDecOutNs = releaseNowNs
                        val enq = debugPtsEnqueueNs.remove(outInfo.presentationTimeUs)
                        synchronized(debugStatsLock) {
                            if (prev > 0L) debugDecDeltasUs.add((releaseNowNs - prev) / 1000L)
                            if (enq != null && releaseNowNs >= enq) debugDecLatUs.add((releaseNowNs - enq) / 1000L)
                        }
                    }
                    frameCount++
                    val now = System.currentTimeMillis()
                    if (now - lastFpsTs >= 1000L) {
                        val fps = frameCount * 1000f / (now - lastFpsTs).coerceAtLeast(1L)
                        frameCount = 0
                        lastFpsTs = now
                        _state.update { it.copy(fps = fps) }
                    }
                } catch (_: IllegalStateException) {
                    break
                } catch (e: Exception) {
                    if (!closed.get() && videoCodecInstance === codec) {
                        Log.w(TAG, "Video output drain error: ${e.message}")
                    }
                    break
                }
            }
        }, "OmniLink-VideoOut-$sessionId")
        outThread.isDaemon = true
        outThread.priority = Thread.MAX_PRIORITY
        outThread.start()
        videoOutputThread = outThread
    }

    private fun releaseVideoDecoderLocked() {
        val prevCodec = videoCodecInstance
        videoCodecInstance = null
        videoOutputThread?.interrupt()
        videoOutputThread = null
        runCatching {
            prevCodec?.stop()
            prevCodec?.release()
        }
    }

    private fun runAudioLoop(stream: RemoteAdbClient.AdbStream, bufferMs: Int) {
        val dis = DataInputStream(BufferedInputStream(stream.inputStream, 64 * 1024))
        var decoder: MediaCodec? = null
        var loopTrack: AudioTrack? = null
        try {
            val codecId = dis.readInt()
            if (codecId == 0 || codecId == 1) {
                Log.i(TAG, "Phone disabled audio stream (code=$codecId)")
                return
            }

            val sampleRate = 48_000
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val targetBuf = maxOf(minBuf, (sampleRate * 4 * bufferMs) / 1000)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(targetBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
            loopTrack = track
            synchronized(audioLock) {
                if (closed.get() || audioStream !== stream) return
                audioTrack = track
                applyCurrentAudioVolume()
                track.play()
            }

            val bufInfo = MediaCodec.BufferInfo()
            while (!closed.get()) {
                val pkt = ScrcpyProtocol.readStreamPacket(dis)
                if (pkt !is ScrcpyProtocol.StreamPacket.MediaFrame) continue
                if (codecId == ScrcpyProtocol.CODEC_RAW) {
                    if (!pkt.isConfig && pkt.data.isNotEmpty()) {
                        track.write(pkt.data, 0, pkt.data.size)
                    }
                    continue
                }
                if (pkt.isConfig) {
                    runCatching { decoder?.stop(); decoder?.release() }
                    val mime = when (codecId) {
                        ScrcpyProtocol.CODEC_AAC -> MediaFormat.MIMETYPE_AUDIO_AAC
                        else -> MediaFormat.MIMETYPE_AUDIO_OPUS
                    }
                    val fmt = MediaFormat.createAudioFormat(mime, sampleRate, 2)
                    if (codecId == ScrcpyProtocol.CODEC_OPUS) {
                        fmt.setByteBuffer("csd-0", ByteBuffer.wrap(pkt.data))
                        val preSkip = ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putLong(0L)
                        preSkip.flip()
                        fmt.setByteBuffer("csd-1", preSkip)
                        val seekPreRoll = ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putLong(80_000_000L)
                        seekPreRoll.flip()
                        fmt.setByteBuffer("csd-2", seekPreRoll)
                    } else {
                        fmt.setByteBuffer("csd-0", ByteBuffer.wrap(pkt.data))
                    }
                    decoder = MediaCodec.createDecoderByType(mime).apply {
                        configure(fmt, null, null, 0)
                        start()
                    }
                    continue
                }
                val dec = decoder ?: continue
                val inIdx = dec.dequeueInputBuffer(10_000L)
                if (inIdx >= 0) {
                    dec.getInputBuffer(inIdx)?.let { inBuf ->
                        inBuf.clear()
                        inBuf.put(pkt.data)
                        dec.queueInputBuffer(inIdx, 0, pkt.data.size, pkt.ptsUs, 0)
                    }
                }
                while (true) {
                    val outIdx = dec.dequeueOutputBuffer(bufInfo, 0L)
                    if (outIdx >= 0) {
                        val outBuf = dec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufInfo.size > 0) {
                            val pcm = ByteArray(bufInfo.size)
                            outBuf.position(bufInfo.offset)
                            outBuf.get(pcm)
                            track.write(pcm, 0, pcm.size)
                        }
                        dec.releaseOutputBuffer(outIdx, false)
                    } else break
                }
            }
        } catch (e: Exception) {
            if (!closed.get()) Log.w(TAG, "Audio loop ended: ${e.message}")
        } finally {
            runCatching { decoder?.stop(); decoder?.release() }
            synchronized(audioLock) {
                if (audioTrack === loopTrack) audioTrack = null
                loopTrack?.let { runCatching { it.release() } }
            }
        }
    }

    private fun runControlReader(dis: DataInputStream) {
        try {
            while (!closed.get()) {
                when (val msg = ScrcpyProtocol.readDeviceMessage(dis)) {
                    is ScrcpyProtocol.DeviceMessage.Clipboard -> {
                        if (msg.text.isNotEmpty()) {
                            onRemoteClipboard(msg.text)
                        }
                    }
                    is ScrcpyProtocol.DeviceMessage.AckClipboard -> Unit
                    is ScrcpyProtocol.DeviceMessage.UhidOutput -> Unit
                }
            }
        } catch (_: Exception) {
            // Normal on close
        }
    }

    private fun postControl(block: (DataOutputStream) -> Unit) {
        if (closed.get()) return
        controlExecutor.execute {
            val dos = controlDos ?: return@execute
            runCatching { block(dos) }.onFailure { Log.w(TAG, "Control send failed: ${it.message}") }
        }
    }

    // region Public Controls & Input Injection

    fun setMuted(muted: Boolean) {
        _state.update { it.copy(muted = muted) }
        applyCurrentAudioVolume()
    }

    fun updateMasterVolume(volume: Float) {
        masterVolume = volume.coerceIn(0f, 1f)
        applyCurrentAudioVolume()
    }

    fun setWindowVolume(volume: Float) {
        _state.update { it.copy(windowVolume = volume.coerceIn(0f, 1f)) }
        applyCurrentAudioVolume()
    }

    private fun applyCurrentAudioVolume() {
        synchronized(audioLock) {
            val state = _state.value
            val volume = if (state.muted) 0f else masterVolume * state.windowVolume
            audioTrack?.let { track -> runCatching { track.setVolume(volume) } }
        }
    }

    fun sendTouch(action: Int, pointerId: Long, x: Int, y: Int, pressure: Float = 1f) {
        val s = _state.value
        val cx = x.coerceIn(0, s.videoWidth)
        val cy = y.coerceIn(0, s.videoHeight)
        if (action == android.view.MotionEvent.ACTION_MOVE) {
            pendingTouchMoves[pointerId] = PendingTouchMove(pointerId, cx, cy, s.videoWidth, s.videoHeight, pressure)
            if (touchMoveFlushScheduled.compareAndSet(false, true)) {
                postControl { dos ->
                    touchMoveFlushScheduled.set(false)
                    val snapshot = pendingTouchMoves.keys.toList()
                    for (pid in snapshot) {
                        val move = pendingTouchMoves.remove(pid) ?: continue
                        ScrcpyProtocol.writeInjectTouch(
                            dos = dos,
                            action = android.view.MotionEvent.ACTION_MOVE,
                            pointerId = move.pointerId,
                            x = move.x,
                            y = move.y,
                            screenWidth = move.screenWidth,
                            screenHeight = move.screenHeight,
                            pressure = move.pressure
                        )
                    }
                }
            }
            return
        }
        if (BuildConfig.DEBUG && action == android.view.MotionEvent.ACTION_DOWN) {
            Log.i(TAG, "TouchDown monoNs=${System.nanoTime()} x=$cx y=$cy")
        }
        // Flush/drop any superseded pending move for this pointer before DOWN/UP to keep strict ordering
        val lastMove = pendingTouchMoves.remove(pointerId)
        postControl { dos ->
            if (lastMove != null && action == android.view.MotionEvent.ACTION_UP) {
                ScrcpyProtocol.writeInjectTouch(
                    dos = dos,
                    action = android.view.MotionEvent.ACTION_MOVE,
                    pointerId = lastMove.pointerId,
                    x = lastMove.x,
                    y = lastMove.y,
                    screenWidth = lastMove.screenWidth,
                    screenHeight = lastMove.screenHeight,
                    pressure = lastMove.pressure
                )
            }
            ScrcpyProtocol.writeInjectTouch(
                dos = dos,
                action = action,
                pointerId = pointerId,
                x = cx,
                y = cy,
                screenWidth = s.videoWidth,
                screenHeight = s.videoHeight,
                pressure = pressure
            )
        }
    }

    fun sendScroll(x: Int, y: Int, hScroll: Float, vScroll: Float) {
        val s = _state.value
        postControl {
            ScrcpyProtocol.writeInjectScroll(
                dos = it,
                x = x.coerceIn(0, s.videoWidth),
                y = y.coerceIn(0, s.videoHeight),
                screenWidth = s.videoWidth,
                screenHeight = s.videoHeight,
                hScroll = hScroll,
                vScroll = vScroll
            )
        }
    }

    internal val inputDisplay: Int?
        get() = virtualDisplay?.takeIf { mode == PhoneSessionMode.SINGLE_APP &&
            serverStream === it.first && controlDos != null && state.value.connected }?.second

    internal suspend fun focusedEditor(display: Int): PhoneEditor? {
        if (inputDisplay != display) return null
        val metadata = adbClient.execShell(PhoneEditor.QUERY, timeoutMs = 1500L).getOrNull() ?: return null
        return PhoneEditor.parse(metadata, display, packageName)?.takeIf { inputDisplay == display }
    }

    fun sendKeyPress(keycode: Int, metaState: Int = 0) {
        postControl {
            ScrcpyProtocol.writeInjectKeycode(it, KeyEvent.ACTION_DOWN, keycode, 0, metaState)
            ScrcpyProtocol.writeInjectKeycode(it, KeyEvent.ACTION_UP, keycode, 0, metaState)
        }
    }

    fun sendTextOrClipboardPaste(text: String) {
        if (text.isEmpty()) return
        val isPureAscii = text.all { it.code in 0x20..0x7E }
        postControl {
            if (isPureAscii && text.length <= 200) {
                ScrcpyProtocol.writeInjectText(it, text)
            } else {
                // Seamless Chinese / Emoji input via scrcpy SET_CLIPBOARD + paste!
                ScrcpyProtocol.writeSetClipboard(it, clipboardSeq.getAndIncrement(), text, paste = true)
            }
        }
    }

    fun sendClipboard(text: String, paste: Boolean = false) {
        postControl {
            ScrcpyProtocol.writeSetClipboard(it, clipboardSeq.getAndIncrement(), text, paste)
        }
    }

    fun sendBack() {
        postControl { control ->
            if (mode == PhoneSessionMode.SINGLE_APP) {
                ScrcpyProtocol.writeInjectKeycode(control, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0, 0)
                ScrcpyProtocol.writeInjectKeycode(control, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0, 0)
                val display = virtualDisplay ?: return@postControl
                backRecoveryJob?.cancel()
                backRecoveryJob = scope.launch {
                    // Allow app-managed navigation and activity transitions to finish first.
                    delay(450)
                    val (server, displayId) = display
                    if (serverStream !== server || virtualDisplay != display) return@launch
                    val foreground = resumedActivityOnDisplay(displayId) ?: return@launch
                    if (foreground.startsWith("$packageName/")) return@launch
                    postControl { currentControl ->
                        if (currentControl === control && virtualDisplay == display) {
                            ScrcpyProtocol.writeStartApp(currentControl, packageName)
                        }
                    }
                    delay(900)
                    if (serverStream !== server || virtualDisplay != display || controlDos !== control) {
                        return@launch
                    }
                    val resumed = resumedActivityOnDisplay(displayId) ?: return@launch
                    if (resumed.startsWith("$packageName/")) {
                        Log.i(TAG, "Restored application after Back left virtual display $displayId")
                    } else {
                        Log.i(TAG, "Recreating virtual display after Back closed its application")
                        restartStream(lastQualityOverride)
                    }
                }
            } else {
                ScrcpyProtocol.writeBackOrScreenOn(control, KeyEvent.ACTION_DOWN)
                ScrcpyProtocol.writeBackOrScreenOn(control, KeyEvent.ACTION_UP)
            }
        }
    }

    // An empty display can be absent from the activity dump. A failed query is distinct.
    private suspend fun resumedActivityOnDisplay(displayId: Int): String? {
        val activities = adbClient.execShell("dumpsys activity activities", 4_000L)
            .getOrNull() ?: return null
        if (!activities.startsWith("ACTIVITY MANAGER ACTIVITIES")) return null
        return activities.lineSequence()
            .dropWhile { !it.startsWith("Display #$displayId ") }
            .drop(1)
            .takeWhile { !it.startsWith("Display #") }
            .firstOrNull { it.contains("ResumedActivity") && it.contains("ActivityRecord{") }
            ?.trim()?.split(' ')?.firstOrNull { '/' in it }
            .orEmpty()
    }

    fun sendHome() = sendKeyPress(KeyEvent.KEYCODE_HOME)
    fun sendRecents() = sendKeyPress(KeyEvent.KEYCODE_APP_SWITCH)
    fun sendRotate() {
        postControl { ScrcpyProtocol.writeEmptyCommand(it, ScrcpyProtocol.TYPE_ROTATE_DEVICE) }
    }

    fun rotateDisplayLocal(): Int {
        var next = 0
        _state.update {
            next = (it.localRotationDeg + 90) % 360
            it.copy(localRotationDeg = next)
        }
        return next
    }

    fun sendExpandNotifications() {
        postControl { ScrcpyProtocol.writeEmptyCommand(it, ScrcpyProtocol.TYPE_EXPAND_NOTIFICATION_PANEL) }
    }

    fun sendExpandSettings() {
        postControl { ScrcpyProtocol.writeEmptyCommand(it, ScrcpyProtocol.TYPE_EXPAND_SETTINGS_PANEL) }
    }

    fun sendDisplayPower(on: Boolean) {
        _state.update { it.copy(screenOff = !on) }
        postControl { ScrcpyProtocol.writeSetDisplayPower(it, on) }
    }

    fun sendStartApp(pkg: String) {
        postControl { ScrcpyProtocol.writeStartApp(it, pkg) }
    }

    fun sendScanFile(remotePath: String) {
        postControl { ScrcpyProtocol.writeScanFile(it, remotePath) }
    }

    /**
     * Live virtual display resize (scrcpy v5.0.1 `flex_display=true`).
     */
    fun resizeVirtualDisplay(width: Int, height: Int, aspectMode: PhoneAspectMode? = null) {
        if (aspectMode != null) {
            _state.update { it.copy(aspectMode = aspectMode) }
        }
        if (mode == PhoneSessionMode.SINGLE_APP) {
            if (width > 0 && height > 0) {
                lastRequestedWidth = width
                lastRequestedHeight = height
            }
            val (targetWidth, targetHeight) = virtualDisplaySize(width, height)
            postControl { ScrcpyProtocol.writeResizeDisplay(it, targetWidth, targetHeight) }
        }
    }

    suspend fun updateVirtualDisplayDpi(newDpi: Int): Result<Int> = densityLock.withLock {
        if (closed.get() || mode != PhoneSessionMode.SINGLE_APP) {
            return@withLock Result.failure(IllegalStateException("当前会话不支持切换 DPI"))
        }
        val dpi = newDpi.coerceIn(100, 480)
        lastCustomDpi = dpi
        _state.update { it.copy(currentDpi = dpi) }
        if (packageName.matches(PACKAGE_NAME_REGEX)) {
            adbClient.execShell("am force-stop --user current $packageName", timeoutMs = 4_000L)
                .onFailure { Log.w(TAG, "Force-stop $packageName before DPI rebuild failed: ${it.message}") }
        }
        Log.i(TAG, "Rebuilding virtual display for $packageName with DPI=$dpi")
        restartStream(lastQualityOverride)
        Result.success(dpi)
    }

    /**
     * Starts local MP4 recording directly from the live scrcpy video stream (zero phone overhead).
     */
    fun startRecording(outputFile: File): Result<File> {
        return runCatching {
            synchronized(recordLock) {
                if (recordingActive) return Result.success(recordOutputFile ?: outputFile)
                outputFile.parentFile?.mkdirs()
                recordOutputFile = outputFile
                recordMuxer = null
                recordVideoTrackIndex = -1
                recordMuxerStarted = false
                recordFirstPtsUs = -1L
                recordLastPtsUs = -1L
                recordStartWallMs = System.currentTimeMillis()
                recordingActive = true
            }
            _state.update { it.copy(isRecording = true, recordingDurationSec = 0) }
            // Request an immediate IDR keyframe so MediaMuxer begins cleanly right away
            postControl { ScrcpyProtocol.writeEmptyCommand(it, ScrcpyProtocol.TYPE_RESET_VIDEO) }
            outputFile
        }
    }

    /**
     * Stops local MP4 recording and finalizes the file. Returns the saved file if frames were written.
     */
    fun stopRecording(): File? {
        val finishedFile: File?
        synchronized(recordLock) {
            recordingActive = false
            val muxer = recordMuxer
            val started = recordMuxerStarted
            val target = recordOutputFile
            recordMuxer = null
            recordVideoTrackIndex = -1
            recordMuxerStarted = false
            recordOutputFile = null
            if (muxer != null) {
                runCatching {
                    if (started) muxer.stop()
                }.onFailure { Log.w(TAG, "Muxer stop failed: ${it.message}") }
                runCatching { muxer.release() }
            }
            finishedFile = if (started && target != null && target.exists() && target.length() > 0L) {
                target
            } else {
                runCatching { target?.delete() }
                null
            }
        }
        _state.update { it.copy(isRecording = false, recordingDurationSec = 0) }
        return finishedFile
    }

    private fun writeVideoPacketToRecorder(
        mime: String,
        width: Int,
        height: Int,
        pkt: ScrcpyProtocol.StreamPacket.MediaFrame
    ) {
        synchronized(recordLock) {
            if (!recordingActive) return
            try {
                if (!recordMuxerStarted) {
                    if (!pkt.isKeyFrame) return
                    val csd = lastVideoConfigBytes ?: return
                    val outFile = recordOutputFile ?: return
                    val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    val format = MediaFormat.createVideoFormat(
                        mime,
                        width.coerceAtLeast(64),
                        height.coerceAtLeast(64)
                    )
                    format.setByteBuffer("csd-0", ByteBuffer.wrap(csd))
                    val trackIdx = muxer.addTrack(format)
                    muxer.start()
                    recordMuxer = muxer
                    recordVideoTrackIndex = trackIdx
                    recordMuxerStarted = true
                    recordFirstPtsUs = pkt.ptsUs
                    recordLastPtsUs = -1L
                }
                val muxer = recordMuxer ?: return
                val relPts = (pkt.ptsUs - recordFirstPtsUs).coerceAtLeast(0L)
                val safePts = if (recordLastPtsUs >= 0L && relPts <= recordLastPtsUs) {
                    recordLastPtsUs + 1_000L
                } else {
                    relPts
                }
                recordLastPtsUs = safePts
                val info = MediaCodec.BufferInfo().apply {
                    offset = 0
                    size = pkt.data.size
                    presentationTimeUs = safePts
                    flags = if (pkt.isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                }
                muxer.writeSampleData(recordVideoTrackIndex, ByteBuffer.wrap(pkt.data), info)
                val sec = ((System.currentTimeMillis() - recordStartWallMs) / 1000L).toInt().coerceAtLeast(0)
                if (sec != _state.value.recordingDurationSec) {
                    _state.update { it.copy(recordingDurationSec = sec) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Recording frame failed: ${e.message}")
            }
        }
    }

    // endregion

    private fun closeStreamsOnly() {
        synchronized(surfaceLock) {
            releaseVideoDecoderLocked()
            lastVideoConfigBytes = null
        }
        runCatching { videoStream?.close() }
        runCatching { audioStream?.close() }
        runCatching { controlStream?.close() }
        runCatching { serverStream?.close() }
        synchronized(audioLock) {
            audioStream = null
            audioTrack?.let { runCatching { it.stop() } }
            audioTrack = null
        }
        videoStream = null
        controlStream = null
        serverStream = null
        virtualDisplay = null
        controlDos = null
    }

    private fun closeInternal() {
        stopRecording()
        closeStreamsOnly()
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            sessionJob?.cancel()
            closeInternal()
            scope.cancel()
            controlExecutor.shutdownNow()
        }
    }
}
