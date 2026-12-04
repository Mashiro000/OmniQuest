package com.omniquest.app.service

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.omniquest.app.OmniQuestApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

/**
 * MediaProjection-based wireless screen casting service.
 * Captures display frames into low-latency JPEG buffers served by CompanionRemoteServer.
 */
class ScreenCastService : Service() {
    companion object {
        private const val CHANNEL_ID = "omniquest_cast"
        private const val NOTIF_ID = 1003
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data_intent"
        const val EXTRA_WIDTH = "width"
        const val EXTRA_HEIGHT = "height"
        const val ACTION_STOP = "com.omniquest.STOP_CAST"
    }

    private var projectionCallback: MediaProjection.Callback? = null
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "OmniQuest 无线投屏", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentTitle("OmniQuest 无线投屏运行中")
            .setContentText("正在向局域网已授权设备推送实时画面")
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notif)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCast()
            stopSelf()
            return START_NOT_STICKY
        }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>(EXTRA_DATA)
        val width = intent?.getIntExtra(EXTRA_WIDTH, 960) ?: 960
        val height = intent?.getIntExtra(EXTRA_HEIGHT, 540) ?: 540

        if (resultCode == Activity.RESULT_OK && data != null) {
            val attempt = runCatching { startCast(resultCode, data, width, height) }
            if (attempt.isFailure) {
                val container = (application as OmniQuestApplication).container
                container.castError.value = "系统无法启动屏幕捕获"
                stopCast()
                stopSelf()
            }
        } else {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startCast(resultCode: Int, data: Intent, width: Int, height: Int) {
        stopCast()
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = checkNotNull(mpm.getMediaProjection(resultCode, data))
        projection = mp
        val thread = HandlerThread("OmniCastThread").apply { start() }
        handlerThread = thread
        val handler = Handler(thread.looper)

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        val appContainer = (application as OmniQuestApplication).container
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                if (projection === mp) stopSelf()
            }
        }
        projectionCallback = callback
        mp.registerCallback(callback, Handler(mainLooper))

        var lastFrameTime = 0L
        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val now = System.currentTimeMillis()
                if (now - lastFrameTime < 120L) return@setOnImageAvailableListener
                lastFrameTime = now
                val plane = img.planes[0]
                val rowPadding = plane.rowStride - plane.pixelStride * width
                val bmp = Bitmap.createBitmap(width + rowPadding / plane.pixelStride, height, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(plane.buffer)
                val cropped = Bitmap.createBitmap(bmp, 0, 0, width, height)
                val baos = ByteArrayOutputStream()
                cropped.compress(Bitmap.CompressFormat.JPEG, 70, baos)
                if (appContainer.castActive.value) appContainer.latestCastFrameJpeg = baos.toByteArray()
                if (cropped !== bmp) cropped.recycle()
                bmp.recycle()
            } finally {
                img.close()
            }
        }, handler)

        virtualDisplay = checkNotNull(mp.createVirtualDisplay(
            "OmniQuestCast",
            width,
            height,
            resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        ))
        appContainer.castError.value = null
        appContainer.castActive.value = true
    }

    private fun stopCast() {
        val appContainer = (application as OmniQuestApplication).container
        appContainer.castActive.value = false
        appContainer.latestCastFrameJpeg = null
        runCatching { virtualDisplay?.release() }
        runCatching { imageReader?.close() }
        projectionCallback?.let { callback -> projection?.unregisterCallback(callback) }
        projectionCallback = null
        runCatching { projection?.stop() }
        runCatching { handlerThread?.quitSafely() }
        virtualDisplay = null
        imageReader = null
        projection = null
        handlerThread = null
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopCast()
        super.onDestroy()
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as? OmniQuestApplication ?: return
        CoroutineScope(Dispatchers.IO).launch {
            val settings = app.container.settingsRepository.settingsFlow.first()
            if (settings.bootAutoStart) {
                val svc = Intent(context, OmniDaemonService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(svc)
                } else {
                    context.startService(svc)
                }
            }
        }
    }
}
