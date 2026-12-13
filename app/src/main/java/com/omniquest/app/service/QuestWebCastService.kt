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
import android.view.Display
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
import android.util.Base64
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.omniquest.app.webcast.QuestSystemCastSource
import com.omniquest.app.webcast.WebCastSurfaceDecoder
import com.omniquest.app.webcast.Fmp4Muxer
import com.omniquest.app.webcast.KeyFrameReason
import com.omniquest.app.webcast.QuestWebCast
import com.omniquest.app.webcast.QuestWebCastServer
import com.omniquest.app.webcast.WebCastConfig
import com.omniquest.app.webcast.WebCastCropMode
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
        const val ACTION_APPLY_CONFIG = "com.omniquest.webcast.APPLY_CONFIG"
        const val EXTRA_VIEWER = "viewer"
        const val ACTION_STOP = "com.omniquest.webcast.STOP"
        private const val AUDIO_SAMPLE_RATE = 48_000
        private const val AUDIO_CHANNELS = 2
        private const val IDLE_WARM_GOP_FRAMES = 300
    }

    @Volatile private var running = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val muxerLock = Any()

    private var server: QuestWebCastServer? = null
    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var glPipeline: WebCastGlPipeline? = null

    private var adbSource: QuestSystemCastSource? = null
    private var systemDecoder: WebCastSurfaceDecoder? = null
    private var systemCaptureThread: Thread? = null
    private var videoEncoder: MediaCodec? = null
    private var videoDrainThread: Thread? = null

    private var audioRecord: AudioRecord? = null
    private var audioEncoder: MediaCodec? = null
    private var audioCaptureThread: Thread? = null
    private var audioDrainThread: Thread? = null
    @Volatile private var audioActive = false

    private var muxer: Fmp4Muxer? = null
    @Volatile private var muxerGeneration = 0
    @Volatile private var latestVideoTimeUs = -1L
    private var activeConfig = WebCastConfig()
    private var streamWidth = 1280
    private var streamHeight = 720
    private var lastSyncRequestMs = 0L
    @Volatile private var lastKeyFrameAtMs = 0L
    private val pipelineRebuildLock = Any()
    private var pendingRehandshakeCheck: Runnable? = null
    private val debouncedPanelConfigApply = Runnable {
        if (!running) return@Runnable
        val latest = QuestWebCast.config.value
        val ver = QuestWebCast.configVersion
        applyLiveConfigAndBroadcast(activeConfig, latest, ver)
    }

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
            ACTION_APPLY_CONFIG -> if (running) {
                mainHandler.removeCallbacks(debouncedPanelConfigApply)
                mainHandler.postDelayed(debouncedPanelConfigApply, 120L)
            }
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
        val passthrough = adb && !cfg.transcodeCompat
        val html = assets.open("webcast_viewer.html").use { it.readBytes() }
        val srv = QuestWebCastServer(
            pageHtml = html,
            onKeyFrameNeeded = { reason -> requestKeyFrame(reason) },
            onViewersChanged = { list ->
                QuestWebCast.updateState { it.copy(viewers = list) }
                updateNotification()
            },
            statusJson = { buildStatusJson() },
            cacheGop = passthrough,
            onConfigUpdate = { body -> handleRemoteConfigUpdate(body) }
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
        setupProjectionVideoPipeline(mp, streamWidth, streamHeight, cfg.fps, cfg.bitrateMbps)

        running = true

        registerNetworkCallback()

        val ip = QuestWebCast.findLanIpv4()
        QuestWebCast.updateState {
            WebCastState(
                target = target,
                targetFps = cfg.fps,
                displayRefreshHz = currentDisplayRefreshHz(),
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
                error = null,
                capabilities = QuestWebCast.capabilitiesFor(WebCastSource.PROJECTION)
            )
        }
        startProjectionDrainThread()
        if (audioActive) startAudioThreads()
        updateNotification()
    }

    private fun setupProjectionVideoPipeline(
        mp: MediaProjection,
        width: Int,
        height: Int,
        fps: Int,
        bitrateMbps: Int
    ) {
        val vCodec = createVideoEncoder(width, height, fps, bitrateMbps)
        videoEncoder = vCodec
        val encoderInputSurface = vCodec.createInputSurface()
        try {
            vCodec.start()
        } catch (e: Exception) {
            encoderInputSurface.release()
            vCodec.release()
            videoEncoder = null
            throw e
        }

        val gl = WebCastGlPipeline(
            width = width,
            height = height,
            fps = fps,
            encoderSurface = encoderInputSurface,
            mjpegWanted = { server?.mjpegWanted == true },
            onJpeg = { jpg -> server?.pushJpeg(jpg) },
            videoInUse = {
                val currentServer = server
                currentServer != null && (currentServer.initSegment == null ||
                    currentServer.websocketViewerCount > 0 || currentServer.recording != null)
            }
        )
        glPipeline = gl
        gl.start()

        val density = resources.displayMetrics.densityDpi.coerceAtLeast(160)
        virtualDisplay = checkNotNull(mp.createVirtualDisplay(
            "OmniQuestWebCast",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            gl.inputSurface,
            null,
            null
        ))
    }

    private fun startProjectionDrainThread() {
        val vCodec = videoEncoder ?: return
        val gl = glPipeline ?: return
        videoDrainThread = Thread({
            val result = runCatching { drainVideoLoop(vCodec, gl) }
            mainHandler.post {
                if (running && videoEncoder === vCodec) {
                    QuestWebCast.reportError(result.exceptionOrNull()?.message ?: "视频编码已停止")
                    stopSelf()
                }
            }
        }, "WebCast-VideoDrain").apply { start() }
    }

    /** 普通录屏运行中修改分辨率或帧率时，平滑重建视频采集/编码管线，不中断授权与 WebSocket 连接。 */
    private fun rebuildProjectionVideoPipeline(updated: WebCastConfig) {
        synchronized(pipelineRebuildLock) {
            val mp = projection ?: return
            if (!running || adbSource != null) return
            val newW = updated.resolution.longSide
            val newH = newW * 9 / 16
            val oldCodec = videoEncoder
            val oldGl = glPipeline
            val oldVd = virtualDisplay
            val oldThread = videoDrainThread

            videoEncoder = null
            glPipeline = null
            virtualDisplay = null
            videoDrainThread = null

            runCatching { oldVd?.release() }
            runCatching { oldGl?.release() }
            runCatching { oldCodec?.stop() }
            runCatching { oldCodec?.release() }
            runCatching { oldThread?.join(600) }

            synchronized(muxerLock) {
                muxer = null
                server?.resetStream(disconnectClients = false)
            }
            streamWidth = newW
            streamHeight = newH
            runCatching {
                setupProjectionVideoPipeline(mp, newW, newH, updated.fps, updated.bitrateMbps)
                startProjectionDrainThread()
                QuestWebCast.updateState {
                    it.copy(
                        width = newW,
                        height = newH,
                        targetFps = updated.fps,
                        bitrateMbps = updated.bitrateMbps
                    )
                }
            }.onFailure { err ->
                Log.e(TAG, "rebuildProjectionVideoPipeline failed", err)
                QuestWebCast.reportError("切换分辨率失败：${err.message}")
            }
        }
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
    private class PendingFmp4Frame(val dts90k: Long, val bytes: ByteArray, val isKey: Boolean)

    private fun startAdbCapture(cfg: WebCastConfig, port: Int, code: String?, notice: String?) {
        val passthrough = !cfg.transcodeCompat
        val effectiveRefresh = if (cfg.adbRefreshRate > 0) cfg.adbRefreshRate else if (cfg.fps >= 90) cfg.fps else 0
        val source = QuestSystemCastSource(
            context = this,
            width = streamWidth,
            height = streamHeight,
            fps = cfg.fps,
            bitrateMbps = cfg.bitrateMbps,
            refreshRate = effectiveRefresh,
            eye = if (cfg.defaultCrop in setOf(WebCastCropMode.RIGHT_EYE, WebCastCropMode.RIGHT_EYE_WIDE)) 0 else 1
        )
        adbSource = source
        if (!passthrough) {
            val codec = createVideoEncoder(streamWidth, streamHeight, cfg.fps, cfg.bitrateMbps)
            videoEncoder = codec
            val encoderSurface = codec.createInputSurface()
            try {
                codec.start()
            } catch (error: Exception) {
                encoderSurface.release()
                throw error
            }
            val gl = WebCastGlPipeline(
                width = streamWidth,
                height = streamHeight,
                fps = cfg.fps,
                encoderSurface = encoderSurface,
                mjpegWanted = { server?.mjpegWanted == true },
                onJpeg = { server?.pushJpeg(it) },
                videoInUse = {
                    val currentServer = server
                    currentServer != null && (currentServer.initSegment == null ||
                        currentServer.websocketViewerCount > 0 || currentServer.recording != null)
                },
                throttleFps = false
            )
            glPipeline = gl
            gl.start()
            videoDrainThread = Thread({
                val result = runCatching { drainVideoLoop(codec, gl) }
                mainHandler.post {
                    if (running && videoEncoder === codec) {
                        QuestWebCast.reportError(result.exceptionOrNull()?.message ?: "视频编码已停止")
                        stopSelf()
                    }
                }
            }, "WebCast-VideoDrain").apply { start() }
        }
        running = true
        registerNetworkCallback()
        QuestWebCast.updateState {
            WebCastState(
                source = WebCastSource.ADB,
                targetFps = cfg.fps,
                adbRefreshRate = effectiveRefresh,
                displayRefreshHz = currentDisplayRefreshHz(),
                passthrough = passthrough,
                starting = true,
                ip = QuestWebCast.findLanIpv4(),
                port = port,
                accessCode = code,
                width = streamWidth,
                height = streamHeight,
                bitrateMbps = cfg.bitrateMbps,
                audioActive = audioActive,
                notice = notice,
                capabilities = QuestWebCast.capabilitiesFor(WebCastSource.ADB)
            )
        }
        val timeout = Runnable {
            if (adbSource === source && !QuestWebCast.state.value.running) {
                QuestWebCast.reportError("系统投屏尚未交付画面，请确认头显追踪正常")
                stopSelf()
            }
        }
        mainHandler.postDelayed(timeout, 15_000)
        systemCaptureThread = Thread({
            val result = runCatching {
                if (passthrough) {
                    runCastPassthroughLoop(source, cfg, timeout)
                } else {
                    val gl = checkNotNull(glPipeline)
                    source.read(onConfig = { sps, pps ->
                        check(running && adbSource === source) { "投屏已停止" }
                        systemDecoder?.close()
                        val (width, height) = avcDimensions(sps)
                        val decoder = WebCastSurfaceDecoder(width, height, sps, pps, gl.inputSurface) { error ->
                            mainHandler.post {
                                if (adbSource === source) {
                                    QuestWebCast.reportError(error.message ?: "系统投屏解码停止")
                                    stopSelf()
                                }
                            }
                        }
                        if (!running || adbSource !== source) {
                            decoder.close()
                            error("投屏已停止")
                        }
                        systemDecoder = decoder
                        mainHandler.removeCallbacks(timeout)
                        QuestWebCast.updateState { it.copy(running = true, starting = false, sourceWidth = width, sourceHeight = height) }
                        if (audioActive && audioCaptureThread == null) startAudioThreads()
                    }, onFrame = { bytes, _, _ -> systemDecoder?.offer(bytes) })
                }
            }
            mainHandler.post {
                mainHandler.removeCallbacks(timeout)
                if (adbSource === source) {
                    QuestWebCast.reportError(result.exceptionOrNull()?.message ?: "系统投屏已停止")
                    stopSelf()
                }
            }
        }, "WebCast-SystemCapture").apply { start() }
    }

    /**
     * Cast 2.0 零转码直通循环：直接将系统服务输出的 H.264 推送到 WebCodecs / fMP4，
     * 避免硬解 → GL → 二次硬编带来的多帧管线延迟和 VPU 过载。
     */
    private fun runCastPassthroughLoop(source: QuestSystemCastSource, cfg: WebCastConfig, timeout: Runnable) {
        var startUs = -1L
        var pendingFmp4: PendingFmp4Frame? = null
        var frames = 0
        var videoBytes = 0L
        var metricsAt = System.nanoTime()
        var currentSps: ByteArray? = null
        var currentPps: ByteArray? = null

        fun ensureMuxerInitialized(sps: ByteArray, pps: ByteArray) {
            synchronized(muxerLock) {
                if (muxer != null) return
                val (width, height) = avcDimensions(sps)
                streamWidth = width
                streamHeight = height
                val currentFps = activeConfig.fps
                val m = Fmp4Muxer(
                    width = width,
                    height = height,
                    fps = currentFps,
                    sps = sps,
                    pps = pps,
                    audioSampleRate = if (audioActive) AUDIO_SAMPLE_RATE else null,
                    audioChannels = AUDIO_CHANNELS
                )
                muxer = m
                muxerGeneration++
                latestVideoTimeUs = -1L
                val init = m.buildInitSegment()
                val meta = buildStreamMetaJson(m, passthrough = true)
                val rawMeta = buildRawStreamMetaJson(sps, pps, width, height, currentFps, m.hasAudio, passthrough = true)
                server?.setStream(init, meta, rawMeta)
                QuestWebCast.updateState {
                    it.copy(
                        running = true,
                        starting = false,
                        width = width,
                        height = height,
                        sourceWidth = width,
                        sourceHeight = height,
                        codec = m.mimeType
                    )
                }
            }
        }

        source.read(onConfig = { sps, pps ->
            check(running && adbSource === source) { "投屏已停止" }
            val spsChanged = currentSps == null || !currentSps.contentEquals(sps) || currentPps == null || !currentPps.contentEquals(pps)
            currentSps = sps
            currentPps = pps
            // 首帧 SPS/PPS 伴随 IDR 一起到达，提前标记关键帧时间，防止初始化阶段误判超时重握手
            lastKeyFrameAtMs = android.os.SystemClock.elapsedRealtime()
            mainHandler.removeCallbacks(timeout)
            if (spsChanged) {
                pendingFmp4 = null
                synchronized(muxerLock) {
                    if (muxer != null) {
                        // 保持现有 WebSocket 连接不断开，直接下发新的 stream init / rawMeta
                        server?.resetStream(disconnectClients = false)
                        muxer = null
                    }
                }
            }
            ensureMuxerInitialized(sps, pps)
            if (audioActive && audioCaptureThread == null) startAudioThreads()
        }, onFrame = { bytes, isKey, timestampUs ->
            if (!running || adbSource !== source) return@read
            if (isKey) lastKeyFrameAtMs = android.os.SystemClock.elapsedRealtime()
            synchronized(muxerLock) {
                if (muxer?.hasAudio == true && !audioActive) {
                    pendingFmp4 = null
                    server?.resetStream(disconnectClients = true)
                    muxer = null
                }
            }
            if (muxer == null) {
                val s = currentSps
                val p = currentPps
                if (s != null && p != null) ensureMuxerInitialized(s, p)
            }
            if (startUs < 0) startUs = timestampUs
            val relUs = (timestampUs - startUs).coerceAtLeast(0L)
            val srv = server
            if (srv != null) {
                // 保持 GOP 严格连续：要么从 IDR 起每一帧都连续存入，要么在无观众跳过 P 帧时立即清空 GOP
                val keepWarmRawGop = isKey || (srv.hasValidRawGop && srv.rawGopFrameCount < IDLE_WARM_GOP_FRAMES)
                if (srv.rawViewerCount > 0 || keepWarmRawGop) {
                    val avcc = Fmp4Muxer.annexBToAvcc(bytes)
                    if (avcc != null) {
                        srv.broadcastRawVideo(avcc, isKey, relUs)
                    } else if (!isKey) {
                        srv.invalidateRawGop()
                    }
                } else {
                    srv.invalidateRawGop()
                }

                // 1 帧前瞻精确计算 fMP4 帧时长：保证 prev.dts90k + duration == curr.dts90k，
                // 若遇重握手或画面停顿 > 1 秒，前移 startUs 消除时间轴断档，彻底杜绝 Chromium MSE 缓冲分段冻帧
                var dts90k = relUs * 90L / 1000L
                val prev = pendingFmp4
                if (prev != null) {
                    if (dts90k <= prev.dts90k) dts90k = prev.dts90k + 1L
                    val maxStep90k = if (isKey) 90_000L else 180_000L
                    val delta90k = dts90k - prev.dts90k
                    val exactDuration = if (delta90k > maxStep90k) {
                        val clamped = (90_000L / activeConfig.fps.coerceAtLeast(1)).coerceIn(1L, 9_000L)
                        val excess90k = delta90k - clamped
                        startUs += excess90k * 1000L / 90L
                        dts90k = prev.dts90k + clamped
                        clamped.toInt()
                    } else {
                        delta90k.coerceAtLeast(1L).toInt()
                    }
                    latestVideoTimeUs = prev.dts90k * 1000L / 90L
                    val keepWarmFmp4Gop = prev.isKey || (srv.hasValidFmp4Gop && srv.fmp4GopFrameCount < IDLE_WARM_GOP_FRAMES)
                    if (srv.fmp4ViewerCount > 0 || srv.recording != null || keepWarmFmp4Gop) {
                        synchronized(muxerLock) {
                            val frag = muxer?.videoFragment(prev.dts90k, prev.bytes, prev.isKey, exactDuration)
                            if (frag != null) {
                                srv.broadcastVideo(frag, prev.isKey)
                            } else if (!prev.isKey) {
                                srv.invalidateFmp4Gop()
                            }
                        }
                    } else {
                        srv.invalidateFmp4Gop()
                    }
                }
                pendingFmp4 = PendingFmp4Frame(dts90k, bytes, isKey)
            }
            frames++
            videoBytes += bytes.size
            val now = System.nanoTime()
            val elapsed = now - metricsAt
            if (elapsed >= 1_000_000_000L) {
                val measuredFps = (frames * 1_000_000_000L / elapsed).toInt()
                val kbps = (videoBytes * 8_000_000L / elapsed).toInt()
                QuestWebCast.updateState {
                    it.copy(
                        fps = measuredFps,
                        captureFps = measuredFps,
                        submittedFps = measuredFps,
                        videoKbps = kbps,
                        displayRefreshHz = currentDisplayRefreshHz()
                    )
                }
                frames = 0
                videoBytes = 0
                metricsAt = now
            }
        })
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
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                if (withProfileAndCbr) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                    }
                    val profile = if (width >= 2560) MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
                        else MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline
                    setInteger(MediaFormat.KEY_PROFILE, profile)
                    setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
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

    private fun drainVideoLoop(codec: MediaCodec, gl: WebCastGlPipeline) {
        val info = MediaCodec.BufferInfo()
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        var startUs = -1L
        var pendingFmp4: PendingFmp4Frame? = null
        var frames = 0
        var videoBytes = 0L
        var metricsAt = System.nanoTime()
        var capturedAtLastSample = 0L
        var submittedAtLastSample = 0L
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
                muxerGeneration++
                latestVideoTimeUs = -1L
                QuestWebCast.updateState { it.copy(width = width, height = height, codec = m.mimeType) }
                val init = m.buildInitSegment()
                val meta = buildStreamMetaJson(m, passthrough = false)
                val rawMeta = buildRawStreamMetaJson(s, p, width, height, activeConfig.fps, m.hasAudio, passthrough = false)
                server?.setStream(init, meta, rawMeta)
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
                                        pendingFmp4 = null
                                        server?.resetStream()
                                        muxer = null
                                        latestVideoTimeUs = -1L
                                    }
                                }
                                if (muxer == null) tryInitMuxer()
                                val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                                if (isKey) lastKeyFrameAtMs = android.os.SystemClock.elapsedRealtime()
                                if (startUs < 0) startUs = info.presentationTimeUs
                                val relUs = (info.presentationTimeUs - startUs).coerceAtLeast(0L)
                                val srv = server
                                if (srv != null && srv.rawViewerCount > 0) {
                                    Fmp4Muxer.annexBToAvcc(bytes)?.let { avcc ->
                                        srv.broadcastRawVideo(avcc, isKey, relUs)
                                    }
                                }
                                var dts90k = relUs * 90L / 1000L
                                val prev = pendingFmp4
                                if (prev != null) {
                                    if (dts90k <= prev.dts90k) dts90k = prev.dts90k + 1L
                                    val maxStep90k = if (isKey) 90_000L else 180_000L
                                    val delta90k = dts90k - prev.dts90k
                                    val exactDuration = if (delta90k > maxStep90k) {
                                        val clamped = (90_000L / activeConfig.fps.coerceAtLeast(1)).coerceIn(1L, 9_000L)
                                        val excess90k = delta90k - clamped
                                        startUs += excess90k * 1000L / 90L
                                        dts90k = prev.dts90k + clamped
                                        clamped.toInt()
                                    } else {
                                        delta90k.coerceAtLeast(1L).toInt()
                                    }
                                    latestVideoTimeUs = prev.dts90k * 1000L / 90L
                                    if (srv != null && (srv.fmp4ViewerCount > 0 || srv.recording != null)) {
                                        synchronized(muxerLock) {
                                            muxer?.videoFragment(prev.dts90k, prev.bytes, prev.isKey, exactDuration)
                                                ?.let { srv.broadcastVideo(it, prev.isKey) }
                                        }
                                    }
                                }
                                pendingFmp4 = PendingFmp4Frame(dts90k, bytes, isKey)
                                frames++
                                videoBytes += bytes.size
                                val now = System.nanoTime()
                                val elapsed = now - metricsAt
                                if (elapsed >= 1_000_000_000L) {
                                    adjustBitrate()
                                    val captured = gl.capturedFrames
                                    val submitted = gl.submittedFrames
                                    QuestWebCast.updateState { it.copy(
                                        fps = (frames * 1_000_000_000L / elapsed).toInt(),
                                        captureFps = ((captured - capturedAtLastSample) * 1_000_000_000L / elapsed).toInt(),
                                        submittedFps = ((submitted - submittedAtLastSample) * 1_000_000_000L / elapsed).toInt(),
                                        videoKbps = (videoBytes * 8_000_000L / elapsed).toInt(),
                                        displayRefreshHz = currentDisplayRefreshHz()
                                    ) }
                                    frames = 0
                                    videoBytes = 0
                                    metricsAt = now
                                    capturedAtLastSample = captured
                                    submittedAtLastSample = submitted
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

    private fun requestKeyFrame(reason: KeyFrameReason = KeyFrameReason.CLIENT_REQUEST) {
        val now = System.currentTimeMillis()
        if (now - lastSyncRequestMs < 200) {
            glPipeline?.requestRedraw()
            return
        }
        lastSyncRequestMs = now
        val enc = videoEncoder
        if (enc != null) {
            runCatching {
                enc.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
            }
            glPipeline?.requestRedraw()
            return
        }
        // Cast 2.0 直通模式：先发轻量 XRSP 101 同步，若超过对应阈值仍有观众卡在 waitingKey，则受控执行或排队重握手
        adbSource?.requestSyncFrame()
        val delayMs = when (reason) {
            KeyFrameReason.NEW_VIEWER_NO_GOP -> 500L
            KeyFrameReason.CLIENT_REQUEST -> 800L
            KeyFrameReason.CLIENT_CONGESTED -> 1_200L
        }
        scheduleControlledRehandshakeCheck(delayMs, lastKeyFrameAtMs)
    }

    private fun scheduleControlledRehandshakeCheck(delayMs: Long, keySnapshot: Long) {
        pendingRehandshakeCheck?.let(mainHandler::removeCallbacks)
        val checkTask = Runnable {
            if (!running) return@Runnable
            val srv = server ?: return@Runnable
            val source = adbSource ?: return@Runnable
            // 如果期间已经收到新的 IDR 或已经没有等待关键帧的观众，无需重握手
            if (lastKeyFrameAtMs != keySnapshot || !srv.hasWaitingClients()) return@Runnable
            val remainingCooldownMs = source.requestRehandshakeWithDelayMs()
            if (remainingCooldownMs > 0L) {
                // 冷却期内不丢弃请求，排入冷却结束后自动复查并执行，防止快速刷新或二次连入永久卡死
                scheduleControlledRehandshakeCheck(remainingCooldownMs + 60L, keySnapshot)
            }
        }
        pendingRehandshakeCheck = checkTask
        mainHandler.postDelayed(checkTask, delayMs)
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
            var observedGen = -1
            var sampleTime = -1L
            val maxDriftSamples = AUDIO_SAMPLE_RATE * 120L / 1000L // ±120ms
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
                            val videoUs = latestVideoTimeUs
                            if (videoUs >= 0L) {
                                val gen = muxerGeneration
                                val targetSampleTime = videoUs * AUDIO_SAMPLE_RATE / 1_000_000L
                                var shouldEmit = true
                                if (gen != observedGen || sampleTime < 0L) {
                                    observedGen = gen
                                    sampleTime = targetSampleTime
                                } else {
                                    val drift = sampleTime - targetSampleTime
                                    if (drift > maxDriftSamples) {
                                        // 音频时钟领先视频 > 120ms：跳过当前 21ms 帧等待视频对齐，避免回退重叠或 MSE 缓冲无交集
                                        shouldEmit = false
                                    } else if (drift < -maxDriftSamples) {
                                        // 音频时钟落后视频 > 120ms：单调前跳对齐视频时间轴
                                        sampleTime = targetSampleTime
                                    }
                                }
                                if (shouldEmit) {
                                    val aac = ByteArray(info.size)
                                    buf.position(info.offset)
                                    buf.get(aac)
                                    val audioPtsUs = sampleTime * 1_000_000L / AUDIO_SAMPLE_RATE
                                    server?.broadcastRawAudio(aac, audioPtsUs)
                                    synchronized(muxerLock) {
                                        muxer?.takeIf { it.hasAudio }?.audioFragment(sampleTime, aac)
                                            ?.let { server?.broadcastAudio(it) }
                                    }
                                    sampleTime += 1024
                                }
                            }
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

    private fun streamCrop(config: WebCastConfig): String =
        config.resolvedViewerCrop(QuestWebCast.state.value.capabilities?.capturesCompositor ?: true)

    private fun buildConfigBroadcastJson(cfg: WebCastConfig, version: Long): String {
        val capturesCompositor = QuestWebCast.state.value.capabilities?.capturesCompositor ?: true
        return """{"type":"config","version":$version,"config":${cfg.toSyncJson(capturesCompositor)}}"""
    }

    private fun buildStreamMetaJson(m: Fmp4Muxer, passthrough: Boolean): String {
        val ver = QuestWebCast.configVersion
        val cfg = activeConfig
        return """{"mode":"fmp4","configVersion":$ver,"source":${jsonStr(QuestWebCast.state.value.source.name)},"passthrough":$passthrough,"capturesCompositor":true,"mime":${jsonStr(m.mimeType)},"width":$streamWidth,"height":$streamHeight,"fps":${cfg.fps},"audio":${m.hasAudio},"crop":${jsonStr(streamCrop(cfg))},"fit":${jsonStr(cfg.fitMode.id)},"rotation":${cfg.rotation},"mirrored":${cfg.mirrored},"bg":${jsonStr(cfg.bgMode.id)}}"""
    }

    private fun buildRawStreamMetaJson(
        sps: ByteArray,
        pps: ByteArray,
        width: Int,
        height: Int,
        fps: Int,
        hasAudio: Boolean,
        passthrough: Boolean
    ): String {
        val ver = QuestWebCast.configVersion
        val cfg = activeConfig
        val codec = Fmp4Muxer.avcCodecString(sps)
        val avcC = Base64.encodeToString(Fmp4Muxer.buildAvcC(sps, pps), Base64.NO_WRAP)
        val asc = Base64.encodeToString(Fmp4Muxer.audioSpecificConfig(AUDIO_SAMPLE_RATE, AUDIO_CHANNELS), Base64.NO_WRAP)
        return """{"mode":"raw","configVersion":$ver,"source":${jsonStr(QuestWebCast.state.value.source.name)},"passthrough":$passthrough,"capturesCompositor":true,"codec":${jsonStr(codec)},"avcC":${jsonStr(avcC)},"width":$width,"height":$height,"fps":$fps,"audio":$hasAudio,"audioSampleRate":$AUDIO_SAMPLE_RATE,"audioChannels":$AUDIO_CHANNELS,"audioConfig":${jsonStr(asc)},"crop":${jsonStr(streamCrop(cfg))},"fit":${jsonStr(cfg.fitMode.id)},"rotation":${cfg.rotation},"mirrored":${cfg.mirrored},"bg":${jsonStr(cfg.bgMode.id)}}"""
    }

    private fun currentDisplayRefreshHz(): Int = runCatching {
        val dm = getSystemService(DISPLAY_SERVICE) as? DisplayManager
        val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        kotlin.math.round(display?.refreshRate ?: 0f).toInt()
    }.getOrDefault(0)

    /**
     * 统一应用配置变更（来自网页端 `/api/config` 或头显端 OmniLink 面板），实时生效并通过 WS 广播给全部在线观众。
     */
    private fun applyLiveConfigAndBroadcast(prev: WebCastConfig, updated: WebCastConfig, version: Long): Pair<Boolean, String> {
        val nextActive = updated.copy(target = activeConfig.target, captureAudio = activeConfig.captureAudio)
        activeConfig = nextActive

        // 1. 立即通过 WebSocket 向所有在线观众广播最新配置快照（画面/视觉参数零延迟同步）
        server?.broadcastConfig(buildConfigBroadcastJson(nextActive, version))

        val streamChanged = prev.resolution != nextActive.resolution ||
            prev.fps != nextActive.fps ||
            prev.bitrateMbps != nextActive.bitrateMbps ||
            prev.adbRefreshRate != nextActive.adbRefreshRate ||
            prev.defaultCrop != nextActive.defaultCrop

        if (!streamChanged) {
            return true to "画面与视觉设置已实时同步"
        }

        val castSource = adbSource
        if (castSource != null) {
            val newW = nextActive.resolution.longSide
            val newH = newW * 9 / 16
            val newEye = if (nextActive.defaultCrop in setOf(WebCastCropMode.RIGHT_EYE, WebCastCropMode.RIGHT_EYE_WIDE)) 0 else 1
            val effectiveRefresh = if (nextActive.adbRefreshRate > 0) nextActive.adbRefreshRate else if (nextActive.fps >= 90) nextActive.fps else 0
            Thread({
                castSource.updateLiveConfig(newW, newH, nextActive.fps, nextActive.bitrateMbps, effectiveRefresh, newEye)
                val desiredBps = nextActive.bitrateMbps * 1_000_000
                runCatching {
                    videoEncoder?.setParameters(Bundle().apply {
                        putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, desiredBps)
                    })
                }
                QuestWebCast.updateState {
                    it.copy(
                        targetFps = nextActive.fps,
                        adbRefreshRate = effectiveRefresh,
                        bitrateMbps = nextActive.bitrateMbps,
                        displayRefreshHz = currentDisplayRefreshHz()
                    )
                }
            }, "WebCast-LiveConfig").start()
            return true to "已实时同步（${nextActive.resolution.label} · ${nextActive.fps} FPS · ${nextActive.bitrateMbps} Mbps）"
        }

        // 普通录屏（MediaProjection）模式
        val dimsOrFpsChanged = prev.resolution != nextActive.resolution || prev.fps != nextActive.fps
        if (dimsOrFpsChanged) {
            Thread({ rebuildProjectionVideoPipeline(nextActive) }, "WebCast-RebuildMP").start()
            return true to "已平滑切换编码管线（${nextActive.resolution.label} · ${nextActive.fps} FPS · ${nextActive.bitrateMbps} Mbps）"
        }
        if (prev.bitrateMbps != nextActive.bitrateMbps) {
            runCatching {
                videoEncoder?.setParameters(Bundle().apply {
                    putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, nextActive.bitrateMbps * 1_000_000)
                })
            }
            QuestWebCast.updateState { it.copy(bitrateMbps = nextActive.bitrateMbps) }
            return true to "码率已实时调整为 ${nextActive.bitrateMbps} Mbps"
        }
        return true to "设置已实时同步"
    }

    private fun handleRemoteConfigUpdate(body: String): Pair<Int, String> {
        return try {
            val json = org.json.JSONObject(body)
            val resId = json.optString("res", "").takeIf { it.isNotEmpty() }
            val fps = if (json.has("fps")) json.optInt("fps", -1).takeIf { it > 0 } else null
            val bitrate = if (json.has("bitrate")) json.optInt("bitrate", -1).takeIf { it > 0 } else null
            val refreshRate = if (json.has("refreshRate")) json.optInt("refreshRate", -1).takeIf { it >= 0 } else null
            val cropId = json.optString("crop", "").takeIf { it.isNotEmpty() }
            val fitId = json.optString("fit", "").takeIf { it.isNotEmpty() }
            val rotation = if (json.has("rotation")) json.optInt("rotation", -1).takeIf { it >= 0 } else null
            val mirrored = if (json.has("mirrored")) json.optBoolean("mirrored") else null
            val bgId = json.optString("bg", "").takeIf { it.isNotEmpty() }

            val prev = QuestWebCast.config.value
            val (version, updated) = QuestWebCast.updateConfig(this) {
                it.applyRemotePatch(
                    resolutionId = resId,
                    targetFps = fps,
                    targetBitrateMbps = bitrate,
                    targetRefreshRate = refreshRate,
                    cropId = cropId,
                    fitId = fitId,
                    targetRotation = rotation,
                    targetMirrored = mirrored,
                    bgId = bgId
                )
            }
            val (appliedLive, message) = applyLiveConfigAndBroadcast(prev, updated, version)
            val capturesCompositor = QuestWebCast.state.value.capabilities?.capturesCompositor ?: true
            200 to """{"ok":true,"version":$version,"appliedLive":$appliedLive,"message":${jsonStr(message)},"config":${updated.toSyncJson(capturesCompositor)}}"""
        } catch (e: Exception) {
            400 to """{"ok":false,"error":${jsonStr(e.message ?: "invalid_json")}}"""
        }
    }

    private fun buildStatusJson(): String {
        val st = QuestWebCast.state.value
        val cfg = activeConfig
        val ver = QuestWebCast.configVersion
        val upscaled = st.upscaled
        val displayHz = st.displayRefreshHz.takeIf { it > 0 } ?: currentDisplayRefreshHz()
        val capturesCompositor = st.capabilities?.capturesCompositor ?: true
        return """{"running":${st.running},"configVersion":$ver,"width":${st.width},"height":${st.height},"res":${jsonStr(cfg.resolution.id)},"fps":${st.fps},"targetFps":${st.targetFps},"adbRefreshRate":${st.adbRefreshRate},"displayRefreshHz":$displayHz,"passthrough":${st.passthrough},"canRemoteConfig":true,"captureFps":${st.captureFps},"submittedFps":${st.submittedFps},"videoKbps":${st.videoKbps},"droppedFragments":${server?.droppedFragments ?: 0},"recording":${st.recordingStartedMs > 0},"sourceWidth":${st.sourceWidth} ,"sourceHeight":${st.sourceHeight},"upscaled":$upscaled,"meetsTargetFps":${st.meetsTargetFps},"source":${jsonStr(st.source.name)},"target":${jsonStr(st.target.name)},"codec":${jsonStr(st.codec.orEmpty())},"bitrateMbps":${st.bitrateMbps},"audio":${st.audioActive} ,"viewers":${st.viewers.size},"crop":${jsonStr(cfg.resolvedViewerCrop(capturesCompositor))},"defaultCrop":${jsonStr(cfg.defaultCrop.id)},"fit":${jsonStr(cfg.fitMode.id)},"rotation":${cfg.rotation},"mirrored":${cfg.mirrored},"bg":${jsonStr(cfg.bgMode.id)},"maxFps":${st.capabilities?.maxFps ?: 0},"capturesCompositor":$capturesCompositor,"sourceNote":${jsonStr(st.capabilities?.note.orEmpty())},"blackSuspected":${st.blackSuspected},"notice":${st.notice?.let { jsonStr(it) } ?: "null"}}"""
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
        mainHandler.removeCallbacks(debouncedPanelConfigApply)
        pendingRehandshakeCheck?.let(mainHandler::removeCallbacks)
        pendingRehandshakeCheck = null
        val source = adbSource
        adbSource = null
        source?.close()
        systemDecoder?.close()
        systemDecoder = null
        runCatching { systemCaptureThread?.join(800) }
        systemCaptureThread = null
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
