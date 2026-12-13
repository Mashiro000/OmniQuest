package com.omniquest.app.webcast

import android.app.Activity
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.atomic.AtomicLong

/**
 * MediaProjection 采集端帧率探针。
 *
 * 目的：在不经过 GL 管线、MediaCodec 和网络的前提下，直接测量
 * `MediaProjection → VirtualDisplay → ImageReader` 这条链路实际交付多少新帧。
 * 只有把采集端和后段隔离开，才能判断 30 FPS 上限来自系统合成器还是我们自己的调度。
 *
 * 用法（adb）：
 * ```
 * adb shell am start -n <pkg>/com.omniquest.app.webcast.WebCastProbeActivity \
 *   --ei width 1920 --ei height 1080 --ei seconds 6
 * ```
 * 结果以 `WebCastProbe` tag 写入 logcat，每秒一行。
 */
class WebCastProbeActivity : Activity() {

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    private val newFrames = AtomicLong(0)
    private val duplicateFrames = AtomicLong(0)
    private var lastTimestamp = Long.MIN_VALUE
    private var lastFrameNs = 0L
    private var windowStartNs = 0L
    private var windowNew = 0L
    private var windowDup = 0L
    private var lastLuma = -1
    private var changedInWindow = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val width = intent.getIntExtra("width", 1920)
        val height = intent.getIntExtra("height", 1080)
        val seconds = intent.getIntExtra("seconds", 6)
        // 记录启动时的系统属性，便于对照「启动前设置」与「运行中设置」的差异。
        val fullRate = runCatching {
            Class.forName("android.os.SystemProperties")
                .getMethod("get", String::class.java)
                .invoke(null, "debug.oculus.fullRateCapture") as? String
        }.getOrNull()
        val refresh = runCatching {
            Class.forName("android.os.SystemProperties")
                .getMethod("get", String::class.java)
                .invoke(null, "debug.oculus.refreshRate") as? String
        }.getOrNull()
        Log.i(TAG, "start props fullRateCapture=$fullRate refreshRate=$refresh")
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        // Android 14 起必须先有 mediaProjection 类型的前台服务。
        startForegroundService(Intent(this, WebCastProbeService::class.java))
        startActivityForResult(mpm.createScreenCaptureIntent(), REQUEST_CODE)
        Log.i(TAG, "probe requested ${width}x$height for ${seconds}s")
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CODE) return
        if (resultCode != RESULT_OK || data == null) {
            Log.e(TAG, "RESULT: authorization denied")
            finish()
            return
        }
        // 给前台服务一点时间完成 startForeground。
        SystemClock.sleep(400)
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = runCatching { mpm.getMediaProjection(resultCode, data) }.getOrElse {
            Log.e(TAG, "RESULT: getMediaProjection failed: ${it.message}")
            finish()
            return
        }
        if (mp == null) {
            Log.e(TAG, "RESULT: getMediaProjection returned null")
            finish()
            return
        }
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                Log.i(TAG, "projection stopped by system")
                finish()
            }
        }, Handler(mainLooper))

        val width = intent.getIntExtra("width", 1920)
        val height = intent.getIntExtra("height", 1080)
        val seconds = intent.getIntExtra("seconds", 6)

        val t = HandlerThread("WebCast-Probe").apply { start() }
        val h = Handler(t.looper)
        thread = t
        handler = h

        // Quest 的 XR 合成器向应用 Surface 写的是 RGBA_8888（0x1），
        // 用 YUV_420_888 接收会抛 UnsupportedOperationException。
        val imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 4)
        reader = imageReader
        windowStartNs = System.nanoTime()
        imageReader.setOnImageAvailableListener({ r -> onImage(r) }, h)

        virtualDisplay = mp.createVirtualDisplay(
            "OmniQuestProbe",
            width,
            height,
            resources.displayMetrics.densityDpi.coerceAtLeast(160),
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader.surface,
            null,
            h
        )
        Log.i(TAG, "RESULT: capture started ${width}x$height")

        Handler(mainLooper).postDelayed({
            val total = newFrames.get() + duplicateFrames.get()
            val elapsed = (System.nanoTime() - windowStartNs) / 1_000_000_000.0
            Log.i(TAG, "RESULT: done newFrames=${newFrames.get()} duplicates=${duplicateFrames.get()} " +
                "changed=$changedInWindow elapsed=${"%.2f".format(elapsed)}s " +
                "newFps=${"%.2f".format(newFrames.get() / elapsed.coerceAtLeast(0.001))} " +
                "deliveryFps=${"%.2f".format(total / elapsed.coerceAtLeast(0.001))} " +
                "size=${width}x$height")
            stopProbe()
        }, seconds * 1000L)
    }

    private fun onImage(r: ImageReader) {
        val image = r.acquireLatestImage() ?: return
        try {
            val now = System.nanoTime()
            val ts = image.timestamp
            if (ts == lastTimestamp || now - lastFrameNs < 500_000L) {
                // 同一时间戳或间隔不足 0.5ms：合成器重复投递，不是新帧。
                duplicateFrames.incrementAndGet()
                windowDup++
                return
            }
            lastTimestamp = ts
            lastFrameNs = now
            newFrames.incrementAndGet()
            windowNew++

            // 抽样读取 RGBA 中心像素，确认画面确实在变（避免把静止帧算成新帧）。
            val plane = image.planes[0]
            val buffer = plane.buffer
            val stride = plane.rowStride
            val pixelStride = plane.pixelStride
            val luma = if (buffer.remaining() > stride * (image.height / 2)) {
                // 取 3 个采样点的绿色通道均值，足以区分测试画面的逐帧变化。
                var sum = 0
                var count = 0
                for (fraction in intArrayOf(2, 3, 4)) {
                    val x = image.width / fraction
                    val y = image.height / fraction
                    val index = stride * y + pixelStride * x
                    if (index + 2 < buffer.remaining()) {
                        sum += buffer.get(index + 1).toInt() and 0xFF
                        count++
                    }
                }
                if (count > 0) sum / count else 0
            } else 0
            if (lastLuma >= 0 && luma != lastLuma) changedInWindow++
            lastLuma = luma

            if (now - windowStartNs >= 1_000_000_000L) {
                val elapsed = (now - windowStartNs) / 1_000_000_000.0
                Log.i(TAG, "window newFps=${"%.1f".format(windowNew / elapsed)} " +
                    "deliveryFps=${"%.1f".format((windowNew + windowDup) / elapsed)} " +
                    "new=$windowNew dup=$windowDup changed=$changedInWindow")
                windowStartNs = now
                windowNew = 0
                windowDup = 0
                changedInWindow = 0
            }
        } finally {
            image.close()
        }
    }

    private fun stopProbe() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { reader?.setOnImageAvailableListener(null, null) }
        runCatching { reader?.close() }
        reader = null
        runCatching { projection?.unregisterCallback(object : MediaProjection.Callback() {}) }
        runCatching { projection?.stop() }
        projection = null
        thread?.quitSafely()
        thread = null
        stopService(Intent(this, WebCastProbeService::class.java))
        finish()
    }

    override fun onDestroy() {
        stopProbe()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "WebCastProbe"
        const val REQUEST_CODE = 4711
    }
}
