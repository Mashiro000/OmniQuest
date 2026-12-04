package com.omniquest.app.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.ContentValues
import android.graphics.Bitmap
import android.provider.MediaStore
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.omniquest.app.webcast.AdbWebCastSource
import com.omniquest.app.webcast.Fmp4Muxer
import com.omniquest.app.webcast.QuestWebCast
import com.omniquest.app.webcast.QuestWebCastServer
import com.omniquest.app.webcast.WebCastConfig
import com.omniquest.app.webcast.WebCastGlPipeline
import com.omniquest.app.webcast.WebCastJpegDecoder
import com.omniquest.app.webcast.WebCastState
import com.omniquest.app.webcast.WebCastTarget
import com.omniquest.app.webcast.WebCastRecording
import com.omniquest.app.webcast.WebCastSource
import com.omniquest.app.webcast.avcDimensions
import java.nio.ByteBuffer
import java.security.SecureRandom

/**
 * OmniLink 反向投屏前台服务（Quest → 局域网浏览器）。
 *
 * 管线：MediaProjection → VirtualDisplay → WebCastGlPipeline(OES GPU) → MediaCodec(H.264)
 *      → Fmp4Muxer(ftyp+moov / moof+mdat) → QuestWebCastServer(WebSocket + 按需 MJPEG)。
 * 可选并行采集：AudioPlaybackCaptureConfiguration → AudioRecord → MediaCodec(AAC-LC) → Fmp4Muxer。
 */
class QuestWebCastService : Service() {

    companion object {
        private const val TAG = "QuestWebCastService"
        private const val CHANNEL_ID = "omniquest_webcast"
        private const val NOTIF_ID = 1008
        const val EXTRA_TARGET = "capture_target"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data_intent"
        const val ACTION_ADB = "com.omniquest.webcast.ADB"
        const val ACTION_CAPTURE_FRAME = "com.omniquest.webcast.CAPTURE_FRAME"
        const val ACTION_RECORD = "com.omniquest.webcast.RECORD"
        const val ACTION_ROTATE_CODE = "com.omniquest.webcast.ROTATE_CODE"
        const val ACTION_REMOVE_VIEWER = "com.omniquest.webcast.REMOVE_VIEWER"
        const val EXTRA_VIEWER = "viewer"
        const val ACTION_STOP = "com.omniquest.webcast.STOP"
        private const val AUDIO_SAMPLE_RATE = 48_000
        private const val AUDIO_CHANNELS = 2
    }

    @Volatile private var running = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val muxerLock = Any()

    private var server: QuestWebCastServer? = null
    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var glPipeline: WebCastGlPipeline? = null

    private var adbSource: AdbWebCastSource? = null
    private var videoEncoder: MediaCodec? = null
    private var videoDrainThread: Thread? = null

    private var audioRecord: AudioRecord? = null
    private var audioEncoder: MediaCodec? = null
    private var audioCaptureThread: Thread? = null
    private var audioDrainThread: Thread? = null
    @Volatile private var audioActive = false

    private var muxer: Fmp4Muxer? = null
    private var activeConfig = WebCastConfig()
    private var streamWidth = 1280
    private var streamHeight = 720
    private var lastSyncRequestMs = 0L

    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        QuestWebCast.ensureLoaded(this)
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCast()
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_RECORD -> toggleRecording()
            ACTION_CAPTURE_FRAME -> captureFrame()
            ACTION_ROTATE_CODE -> if (running) {
                val code = "%04d".format(SecureRandom().nextInt(10_000))
                server?.rotateCode(code)
                QuestWebCast.updateState { it.copy(accessCode = code) }
            }
            ACTION_REMOVE_VIEWER -> server?.removeViewer(intent.getLongExtra(EXTRA_VIEWER, 0))
        }
        if (running) return START_NOT_STICKY
        val adb = intent?.action == ACTION_ADB
        val attempt = runCatching {
            val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            @Suppress("DEPRECATION")
            val data = intent?.getParcelableExtra<Intent>(EXTRA_DATA)
            check(adb || (resultCode == Activity.RESULT_OK && data != null)) { "未获得屏幕录制授权" }
            startForegroundCompat(buildNotification("正在初始化局域网投屏…"), adb, data != null)
            val target = intent?.getStringExtra(EXTRA_TARGET)?.let(WebCastTarget::valueOf) ?: WebCastTarget.DISPLAY
            startCast(resultCode, data, adb, target)
        }
        if (attempt.isFailure) {
            val msg = attempt.exceptionOrNull()?.message ?: "启动投屏服务失败"
            Log.e(TAG, "startCast failed", attempt.exceptionOrNull())
            stopCast()
            QuestWebCast.reportError("启动投屏失败：$msg")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startCast(resultCode: Int?, data: Intent?, adb: Boolean, target: WebCastTarget) {
        val cfg = QuestWebCast.config.value.copy(
            target = target,
            captureAudio = target == WebCastTarget.DISPLAY && QuestWebCast.config.value.captureAudio
        )
        activeConfig = cfg
        streamWidth = cfg.resolution.longSide
        streamHeight = streamWidth * 9 / 16

        // 1. 启动 HTTP + WebSocket 推流服务器
        val html = assets.open("webcast_viewer.html").use { it.readBytes() }
        val srv = QuestWebCastServer(
            pageHtml = html,
            onKeyFrameNeeded = { requestKeyFrame() },
            onViewersChanged = { list ->
                QuestWebCast.updateState { it.copy(viewers = list) }
                updateNotification()
            },
            statusJson = { buildStatusJson() },
            cacheGop = adb
        )
        val code = if (cfg.accessCodeEnabled) "%04d".format(SecureRandom().nextInt(10_000)) else null
        srv.accessCode = code
        val boundPort = srv.start(cfg.preferredPort)
        server = srv

        if (adb) {
            var notice: String? = null
            if (cfg.captureAudio && data != null && resultCode == Activity.RESULT_OK) {
                notice = runCatching {
                    val mp = startProjection(resultCode, data, target)
                    startAudioPipeline(mp)
                }.getOrElse { "内部声音授权不可用，已改为纯视频" }
                audioActive = notice == null
            }
            startAdbCapture(cfg, boundPort, code, notice)
            return
        }

        // 2. 初始化 MediaProjection
        val mp = startProjection(checkNotNull(resultCode), checkNotNull(data), target)

        // 3. 可选音频采集（先于视频编码启动，以便 Fmp4Muxer 确定是否包含音轨）
        var notice: String? = null
        audioActive = false
        if (cfg.captureAudio) {
            val audioErr = startAudioPipeline(mp)
            if (audioErr != null) {
                notice = audioErr
                Log.w(TAG, "Audio degraded to video-only: $audioErr")
            } else {
                audioActive = true
            }
        }

        // 4. 配置 H.264 硬件编码器 + GPU 零拷贝管线 + VirtualDisplay
        val vCodec = createVideoEncoder(streamWidth, streamHeight, cfg.fps, cfg.bitrateMbps)
        videoEncoder = vCodec
        val encoderInputSurface = vCodec.createInputSurface()
        try {
            vCodec.start()
        } catch (e: Exception) {
            encoderInputSurface.release()
            throw e
        }

        val gl = WebCastGlPipeline(
            width = streamWidth,
            height = streamHeight,
            fps = cfg.fps,
            encoderSurface = encoderInputSurface,
            mjpegWanted = { server?.mjpegWanted == true },
            onJpeg = { jpg -> server?.pushJpeg(jpg) }
        )
        glPipeline = gl
        gl.start()

        val density = resources.displayMetrics.densityDpi.coerceAtLeast(160)
        virtualDisplay = checkNotNull(mp.createVirtualDisplay(
            "OmniQuestWebCast",
            streamWidth,
            streamHeight,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            gl.inputSurface,
            null,
            null
        ))

        running = true


        registerNetworkCallback()

        val ip = QuestWebCast.findLanIpv4()
        QuestWebCast.updateState {
            WebCastState(
                target = target,
                targetFps = cfg.fps,
                running = true,
                starting = false,
                ip = ip,
                port = boundPort,
                accessCode = code,
                width = streamWidth,
                height = streamHeight,
                bitrateMbps = cfg.bitrateMbps,
                audioActive = audioActive,
                viewers = emptyList(),
                notice = notice,
                error = null
            )
        }
        videoDrainThread = Thread({
            val result = runCatching { drainVideoLoop(vCodec) }
            mainHandler.post {
                if (running && videoEncoder === vCodec) {
                    QuestWebCast.reportError(result.exceptionOrNull()?.message ?: "视频编码已停止")
                    stopSelf()
                }
            }
        }, "WebCast-VideoDrain").apply { start() }
        if (audioActive) startAudioThreads()
        updateNotification()
    }

    private fun startProjection(resultCode: Int, data: Intent, target: WebCastTarget): MediaProjection {
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = checkNotNull(mpm.getMediaProjection(resultCode, data)) { "MediaProjection 获取失败" }
        projection = mp
        val cb = object : MediaProjection.Callback() {
            override fun onStop() {
                if (projection === mp) stopSelf()
            }

            override fun onCapturedContentResize(width: Int, height: Int) {
                if (projection === mp) QuestWebCast.updateState { it.copy(sourceWidth = width, sourceHeight = height) }
            }

            override fun onCapturedContentVisibilityChanged(isVisible: Boolean) {
                if (!isVisible && target == WebCastTarget.SYSTEM_WINDOW && projection === mp) {
                    QuestWebCast.reportError("共享内容已不可见，请重新选择窗口")
                    stopSelf()
                }
            }
        }
        projectionCallback = cb
        mp.registerCallback(cb, mainHandler)
        return mp
    }

    private data class VideoSample(val time: Long, val bytes: ByteArray, val key: Boolean)

    private fun startAdbCapture(cfg: WebCastConfig, port: Int, code: String?, notice: String?) {
        val source = AdbWebCastSource(streamWidth, streamHeight, cfg.bitrateMbps)
        adbSource = source
        val srv = checkNotNull(server)
        running = true
        registerNetworkCallback()
        QuestWebCast.updateState {
            WebCastState(source = WebCastSource.ADB, starting = true, ip = QuestWebCast.findLanIpv4(), port = port,
                accessCode = code, width = streamWidth, height = streamHeight, bitrateMbps = cfg.bitrateMbps, audioActive = audioActive, notice = notice)
        }
        val timeout = Runnable {
            if (adbSource === source && !QuestWebCast.state.value.running) {
                stopCast()
                QuestWebCast.reportError("ADB 录屏未输出画面，请戴上并唤醒头显后重试")
                stopSelf()
            }
        }
        mainHandler.postDelayed(timeout, 10_000)
        videoDrainThread = Thread({
            var jpegDecoder: WebCastJpegDecoder? = null
            val result = runCatching {
                lateinit var decoderConfig: Pair<ByteArray, ByteArray>
                var jpegFailed = false
                fun configureStream(sps: ByteArray, pps: ByteArray) {
                    val (width, height) = avcDimensions(sps)
                    streamWidth = width
                    streamHeight = height
                    val stream = Fmp4Muxer(width, height, cfg.fps, sps, pps,
                        if (audioActive) AUDIO_SAMPLE_RATE else null, AUDIO_CHANNELS)
                    synchronized(muxerLock) {
                        muxer = stream
                        srv.setStream(stream.buildInitSegment(),
                            """{"mime":${jsonStr(stream.mimeType)},"width":$width,"height":$height,"audio":${stream.hasAudio},"source":"ADB","crop":${jsonStr(streamCrop(cfg, true))}}""")
                    }
                    QuestWebCast.updateState { it.copy(width = width, height = height, codec = stream.mimeType) }
                }
                var previous: VideoSample? = null
                var firstFrameNs = 0L
                var fpsWindowNs = 0L
                var frames = 0
                var videoBytes = 0L
                source.read(onConfig = { sps, pps ->
                    decoderConfig = sps to pps
                    configureStream(sps, pps)
                }, onFrame = { frame, key ->
                    if (running) {
                        if (muxer?.hasAudio == true && !audioActive) {
                            srv.resetStream()
                            val (sps, pps) = decoderConfig
                            configureStream(sps, pps)
                            previous = null
                        }
                        val now = System.nanoTime()
                        if (firstFrameNs == 0L) {
                            firstFrameNs = now
                            fpsWindowNs = now
                            mainHandler.removeCallbacks(timeout)
                            QuestWebCast.updateState { it.copy(running = true, starting = false) }
                            if (audioActive) startAudioThreads()
                            updateNotification()
                        }
                        val dts = maxOf((previous?.time ?: -1) + 1, (now - firstFrameNs) * 90_000 / 1_000_000_000)
                        previous?.let { sample ->
                            synchronized(muxerLock) {
                                muxer?.videoFragment(sample.time, sample.bytes, sample.key,
                                    (dts - sample.time).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                                    ?.let { srv.broadcastVideo(it, sample.key) }
                            }
                        }
                        previous = VideoSample(dts, frame, key)
                        frames++
                        videoBytes += frame.size
                        if (now - fpsWindowNs >= 1_000_000_000L) {
                            val measured = (frames * 1_000_000_000L / (now - fpsWindowNs)).toInt()
                            QuestWebCast.updateState { it.copy(fps = measured, videoKbps = (videoBytes * 8_000_000L / (now - fpsWindowNs)).toInt()) }
                            fpsWindowNs = now
                            frames = 0
                            videoBytes = 0
                        }
                        if (!srv.mjpegWanted) {
                            jpegDecoder?.close()
                            jpegDecoder = null
                            jpegFailed = false
                        } else if (!jpegFailed) {
                            runCatching {
                                if (key && jpegDecoder == null) {
                                    val (sps, pps) = decoderConfig
                                    jpegDecoder = WebCastJpegDecoder(streamWidth, streamHeight, cfg.fps,
                                        sps, pps, { srv.mjpegWanted }, srv::pushJpeg)
                                }
                                jpegDecoder?.offer(frame, dts * 1000 / 90, key)
                            }.onFailure {
                                Log.w(TAG, "ADB MJPEG decoder failed", it)
                                jpegDecoder?.close()
                                jpegDecoder = null
                                jpegFailed = true
                                srv.disconnectMjpeg()
                            }
                        }
                    }
                })
            }
            jpegDecoder?.close()
            mainHandler.post {
                mainHandler.removeCallbacks(timeout)
                if (adbSource === source) {
                    stopCast()
                    QuestWebCast.reportError(result.exceptionOrNull()?.message ?: "ADB 录屏已结束")
                    stopSelf()
                }
            }
        }, "WebCast-ADB").apply { start() }
    }

    private fun createVideoEncoder(width: Int, height: Int, fps: Int, bitrateMbps: Int): MediaCodec {
        val mime = MediaFormat.MIMETYPE_VIDEO_AVC
        val hardwareEncoder = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { info ->
            info.isEncoder && info.isHardwareAccelerated && info.supportedTypes.any { it.equals(mime, true) } &&
                runCatching {
                    val caps = info.getCapabilitiesForType(mime)
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface in caps.colorFormats &&
                        caps.videoCapabilities?.areSizeAndRateSupported(width, height, fps.toDouble()) == true
                }.getOrDefault(false)
        } ?: error("当前设备的硬件 H.264 编码器不支持 ${width}×$height @ $fps FPS")
        val codec = MediaCodec.createByCodecName(hardwareEncoder.name)
        val baseFormat = { withProfileAndCbr: Boolean ->
            MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateMbps * 1_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                if (withProfileAndCbr) {
                    val profile = if (width >= 2560) MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
                        else MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline
                    setInteger(MediaFormat.KEY_PROFILE, profile)
                    setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
                }
            }
        }
        try {
            codec.configure(baseFormat(true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        } catch (e: Exception) {
            Log.w(TAG, "Profile/CBR configure fallback: ${e.message}")
            try {
                codec.reset()
                codec.configure(baseFormat(false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            } catch (fallback: Exception) {
                codec.release()
                throw fallback
            }
        }
        return codec
    }

    private fun drainVideoLoop(codec: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        var startUs = -1L
        var previous: VideoSample? = null
        var frames = 0
        var videoBytes = 0L
        var metricsAt = System.nanoTime()
        val cap = activeConfig.bitrateMbps * 1_000_000
        var encoderBitrate = cap
        var congestedIntervals = 0
        var stableIntervals = 0

        fun adjustBitrate() {
            if (!activeConfig.adaptiveBitrate) return
            val srv = server ?: return
            val pressure = srv.takeCongestedCount()
            val viewers = srv.websocketViewerCount
            if (viewers > 0 && pressure * 2 > viewers) {
                congestedIntervals++
                stableIntervals = 0
            } else {
                congestedIntervals = 0
                stableIntervals++
            }
            val desired = when {
                congestedIntervals >= 2 -> maxOf(cap / 3, encoderBitrate * 3 / 4)
                stableIntervals >= 8 -> minOf(cap, encoderBitrate + cap / 8)
                else -> encoderBitrate
            }
            if (desired != encoderBitrate) {
                runCatching {
                    codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, desired) })
                }.onSuccess { encoderBitrate = desired }
                congestedIntervals = 0
                stableIntervals = 0
            }
        }
        val frameStep90k = 90_000L / activeConfig.fps.coerceAtLeast(1)

        fun tryInitMuxer() {
            val s = sps ?: return
            val p = pps ?: return
            synchronized(muxerLock) {
                if (muxer != null) return
                val (width, height) = avcDimensions(s)
                streamWidth = width
                streamHeight = height
                val m = Fmp4Muxer(
                    width = streamWidth,
                    height = streamHeight,
                    fps = activeConfig.fps,
                    sps = s,
                    pps = p,
                    audioSampleRate = if (audioActive) AUDIO_SAMPLE_RATE else null,
                    audioChannels = AUDIO_CHANNELS
                )
                muxer = m
                QuestWebCast.updateState { it.copy(width = width, height = height, codec = m.mimeType) }
                val init = m.buildInitSegment()
                val meta = """{"mime":${jsonStr(m.mimeType)},"width":$streamWidth,"height":$streamHeight,"fps":${activeConfig.fps},"audio":${m.hasAudio},"crop":${jsonStr(streamCrop(activeConfig, false))}}"""
                server?.setStream(init, meta)
            }
        }

        while (running) {
            val idx = try {
                codec.dequeueOutputBuffer(info, 20_000)
            } catch (_: Exception) {
                break
            }
            when {
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val fmt = codec.outputFormat
                    extractNal(fmt.getByteBuffer("csd-0"))?.let { sps = it }
                    extractNal(fmt.getByteBuffer("csd-1"))?.let { pps = it }
                    tryInitMuxer()
                }
                idx >= 0 -> {
                    try {
                        val buf = codec.getOutputBuffer(idx)
                        if (buf != null && info.size > 0) {
                            val bytes = ByteArray(info.size)
                            buf.position(info.offset)
                            buf.get(bytes)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                for (nal in Fmp4Muxer.splitAnnexB(bytes)) {
                                    if (nal.isEmpty()) continue
                                    when (nal[0].toInt() and 0x1F) {
                                        7 -> sps = nal
                                        8 -> pps = nal
                                    }
                                }
                                tryInitMuxer()
                            } else {
                                synchronized(muxerLock) {
                                    if (muxer?.hasAudio == true && !audioActive) {
                                        server?.resetStream()
                                        muxer = null
                                        previous = null
                                    }
                                }
                                if (muxer == null) tryInitMuxer()
                                val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                                if (startUs < 0) startUs = info.presentationTimeUs
                                var dts90k = ((info.presentationTimeUs - startUs) * 90L / 1000L).coerceAtLeast(0L)
                                previous?.let { sample ->
                                    if (dts90k <= sample.time) dts90k = sample.time + frameStep90k
                                    val duration = (dts90k - sample.time).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                                    synchronized(muxerLock) {
                                        muxer?.videoFragment(sample.time, sample.bytes, sample.key, duration)
                                            ?.let { server?.broadcastVideo(it, sample.key) }
                                    }
                                }
                                previous = VideoSample(dts90k, bytes, isKey)
                                frames++
                                videoBytes += bytes.size
                                val now = System.nanoTime()
                                val elapsed = now - metricsAt
                                if (elapsed >= 1_000_000_000L) {
                                    adjustBitrate()
                                    QuestWebCast.updateState { it.copy(
                                        fps = (frames * 1_000_000_000L / elapsed).toInt(),
                                        videoKbps = (videoBytes * 8_000_000L / elapsed).toInt()
                                    ) }
                                    frames = 0
                                    videoBytes = 0
                                    metricsAt = now
                                }
                            }
                        }
                    } finally {
                        runCatching { codec.releaseOutputBuffer(idx, false) }
                    }
                }
            }
        }
    }

    private fun extractNal(bb: ByteBuffer?): ByteArray? {
        bb ?: return null
        val dup = bb.duplicate()
        val raw = ByteArray(dup.remaining())
        dup.get(raw)
        return Fmp4Muxer.splitAnnexB(raw).firstOrNull()
    }

    private fun requestKeyFrame() {
        val now = System.currentTimeMillis()
        if (now - lastSyncRequestMs < 200) {
            glPipeline?.requestRedraw()
            return
        }
        lastSyncRequestMs = now
        runCatching {
            videoEncoder?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        }
        glPipeline?.requestRedraw()
    }

    // region 可选音频采集（AudioPlaybackCapture + AAC-LC）

    @SuppressLint("MissingPermission")
    private fun startAudioPipeline(mp: MediaProjection): String? {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return "未授予录音权限，已降级为纯视频投屏"
        }
        return try {
            val playbackCfg = AudioPlaybackCaptureConfiguration.Builder(mp)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .build()
            val channelMask = AudioFormat.CHANNEL_IN_STEREO
            val minBuf = AudioRecord.getMinBufferSize(AUDIO_SAMPLE_RATE, channelMask, AudioFormat.ENCODING_PCM_16BIT)
                .coerceAtLeast(4096)
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(AUDIO_SAMPLE_RATE)
                .setChannelMask(channelMask)
                .build()
            val recorder = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuf * 2)
                .setAudioPlaybackCaptureConfig(playbackCfg)
                .build()
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                return "系统拒绝内部音频采集，已降级为纯视频投屏"
            }

            audioRecord = recorder
            val aCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            audioEncoder = aCodec
            val aFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, AUDIO_SAMPLE_RATE, AUDIO_CHANNELS).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
            }
            aCodec.configure(aFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            aCodec.start()
            recorder.startRecording()

            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            null
        } catch (e: Throwable) {
            releaseAudio()
            "音频采集不可用（${e.javaClass.simpleName}），已降级为纯视频投屏"
        }
    }

    private fun startAudioThreads() {
        val recorder = audioRecord ?: return
        val codec = audioEncoder ?: return
        audioCaptureThread = Thread({
            val pcm = ByteArray(1024 * AUDIO_CHANNELS * 2) // 1024 samples per AAC frame
            var ptsUs = 0L
            while (running && audioActive) {
                val read = try { recorder.read(pcm, 0, pcm.size) } catch (_: Exception) { -1 }
                if (read < 0) {
                    disableAudio(codec)
                    break
                }
                if (read == 0) continue
                try {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx) ?: continue
                        inBuf.clear()
                        val n = minOf(read, inBuf.remaining())
                        inBuf.put(pcm, 0, n)
                        codec.queueInputBuffer(inIdx, 0, n, ptsUs, 0)
                        ptsUs += (n / (AUDIO_CHANNELS * 2)) * 1_000_000L / AUDIO_SAMPLE_RATE
                    }
                } catch (_: Exception) {
                    disableAudio(codec)
                    break
                }
            }
        }, "WebCast-AudioIn").apply { start() }

        audioDrainThread = Thread({
            val info = MediaCodec.BufferInfo()
            var sampleTime = 0L
            while (running && audioActive) {
                val idx = try {
                    codec.dequeueOutputBuffer(info, 20_000)
                } catch (_: Exception) {
                    disableAudio(codec)
                    break
                }
                if (idx >= 0) {
                    try {
                        val buf = codec.getOutputBuffer(idx)
                        if (buf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            val aac = ByteArray(info.size)
                            buf.position(info.offset)
                            buf.get(aac)
                            synchronized(muxerLock) {
                                muxer?.takeIf { it.hasAudio }?.audioFragment(sampleTime, aac)
                                    ?.let { server?.broadcastAudio(it) }
                            }
                            sampleTime += 1024
                        }
                    } finally {
                        runCatching { codec.releaseOutputBuffer(idx, false) }
                    }
                }
            }
        }, "WebCast-AudioOut").apply { start() }
    }

    private fun disableAudio(codec: MediaCodec) {
        mainHandler.post {
            if (!running || audioEncoder !== codec) return@post
            releaseAudio()
            QuestWebCast.updateState { it.copy(audioActive = false, notice = "音频采集中断，已降级为纯视频投屏") }
            requestKeyFrame()
        }
    }

    private fun releaseAudio() {
        audioActive = false
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        runCatching { audioEncoder?.stop() }
        runCatching { audioEncoder?.release() }
        audioEncoder = null
        runCatching { audioCaptureThread?.join(500) }
        runCatching { audioDrainThread?.join(500) }
        audioCaptureThread = null
        audioDrainThread = null
    }

    // endregion

    private fun registerNetworkCallback() {
        unregisterNetworkCallback()
        val cm = getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        connectivityManager = cm
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refreshLanIp()
            override fun onLinkPropertiesChanged(network: Network, linkProperties: android.net.LinkProperties) = refreshLanIp()
            override fun onLost(network: Network) = refreshLanIp()
        }
        networkCallback = cb
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .build()
        runCatching { cm.registerNetworkCallback(req, cb) }
    }

    private fun unregisterNetworkCallback() {
        val cm = connectivityManager
        val cb = networkCallback
        if (cm != null && cb != null) runCatching { cm.unregisterNetworkCallback(cb) }
        networkCallback = null
    }

    private fun refreshLanIp() {
        val ip = QuestWebCast.findLanIpv4()
        QuestWebCast.updateState { if (it.running) it.copy(ip = ip) else it }
        updateNotification()
    }

    private fun streamCrop(config: WebCastConfig, adb: Boolean): String =
        when {
            adb && config.defaultCrop.id in listOf("auto", "left", "right") -> "adb_eye_wide"
            config.defaultCrop.id == "auto" -> "full"
            else -> config.defaultCrop.id
        }

    private fun buildStatusJson(): String {
        val st = QuestWebCast.state.value
        return """{"running":${st.running},"width":${st.width},"height":${st.height},"fps":${st.fps},"targetFps":${st.targetFps},"videoKbps":${st.videoKbps},"droppedFragments":${server?.droppedFragments ?: 0},"recording":${st.recordingStartedMs > 0},"sourceWidth":${st.sourceWidth} ,"sourceHeight":${st.sourceHeight},"upscaled":${st.sourceWidth > 0 && st.sourceHeight > 0 && (st.width > st.sourceWidth || st.height > st.sourceHeight)},"source":${jsonStr(st.source.name)},"target":${jsonStr(st.target.name)},"codec":${jsonStr(st.codec.orEmpty())},"bitrateMbps":${st.bitrateMbps},"audio":${st.audioActive} ,"viewers":${st.viewers.size},"crop":${jsonStr(streamCrop(activeConfig, st.source == WebCastSource.ADB))}}"""
    }

    private fun jsonStr(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private fun captureFrame() {
        val gl = glPipeline ?: return
        gl.captureFrame { frame ->
            val result = frame.mapCatching { bitmap ->
                try {
                    val name = "OmniLink-${System.currentTimeMillis()}.png"
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, name)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/OmniLink")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val uri = checkNotNull(contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
                    try {
                        checkNotNull(contentResolver.openOutputStream(uri)).use {
                            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                        }
                        contentResolver.update(uri, ContentValues().apply {
                            put(MediaStore.Images.Media.IS_PENDING, 0)
                        }, null, null)
                    } catch (e: Exception) {
                        runCatching { contentResolver.delete(uri, null, null) }
                        throw e
                    }
                    "Pictures/OmniLink/$name"
                } finally {
                    bitmap.recycle()
                }
            }
            QuestWebCast.updateState { it.copy(screenshotStatus = result.getOrNull()
                ?: (result.exceptionOrNull()?.message ?: "截图失败")) }
        }
    }

    private fun toggleRecording() {
        val srv = server ?: return
        srv.recording?.let {
            it.stop()
            return
        }
        val init = srv.initSegment ?: return
        lateinit var recorder: WebCastRecording
        recorder = WebCastRecording(applicationContext, init) { path, error ->
            mainHandler.post {
                if (srv.recording === recorder) srv.recording = null
                QuestWebCast.updateState {
                    if (server != null && server !== srv) it
                    else it.copy(recordingStartedMs = 0, recordingPath = path, recordingNotice = error)
                }
            }
        }
        srv.recording = recorder
        QuestWebCast.updateState { it.copy(recordingStartedMs = recorder.startedMs, recordingPath = null, recordingNotice = null) }
        recorder.start()
        requestKeyFrame()
    }

    private fun stopCast() {
        running = false
        val source = adbSource
        adbSource = null
        source?.close()
        unregisterNetworkCallback()
        releaseAudio()

        runCatching { virtualDisplay?.release() }
        virtualDisplay = null

        runCatching { glPipeline?.release() }
        glPipeline = null

        runCatching { videoEncoder?.stop() }
        runCatching { videoEncoder?.release() }
        videoEncoder = null
        runCatching { videoDrainThread?.join(800) }
        videoDrainThread = null

        synchronized(muxerLock) { muxer = null }

        projectionCallback?.let { cb -> runCatching { projection?.unregisterCallback(cb) } }
        projectionCallback = null
        runCatching { projection?.stop() }
        projection = null

        runCatching { server?.stop() }
        server = null

        QuestWebCast.updateState {
            WebCastState(error = it.error)
        }
    }

    // region 通知栏

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "OmniLink 网页投屏", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String): Notification {
        val stopIntent = Intent(this, QuestWebCastService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentTitle("Quest 网页投屏运行中")
            .setContentText(text)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "停止投屏", stopPending)
            .build()
    }

    private fun startForegroundCompat(notif: Notification, adb: Boolean, hasProjection: Boolean) {
        val captureType = if (hasProjection) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
        val type = if (adb && Build.VERSION.SDK_INT >= 34) captureType or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            else captureType
        startForeground(NOTIF_ID, notif, type)
    }

    private fun updateNotification() {
        val st = QuestWebCast.state.value
        if (!st.running) return
        val text = "${st.baseUrl ?: "局域网未连接"} · ${st.viewers.size} 位观众"
        runCatching {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
        }
    }

    // endregion

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopCast()
        super.onDestroy()
    }
}
