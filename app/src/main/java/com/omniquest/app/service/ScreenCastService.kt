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
    companion object {
        private const val BOOT_NOTIFY_CHANNEL = "omniquest_boot_launch"
        private const val BOOT_NOTIFY_ID = 1009
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_LOCKED_BOOT_COMPLETED) return
        val userManager = context.getSystemService(android.os.UserManager::class.java)
        if (userManager != null && !userManager.isUserUnlocked) return

        val app = context.applicationContext as? OmniQuestApplication ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val settings = app.container.settingsRepository.settingsFlow.first()
                val mode = settings.effectiveBootLaunchMode()
                if (mode == com.omniquest.core.model.BootLaunchMode.OFF) return@launch

                val svc = Intent(context, OmniDaemonService::class.java)
                    .putExtra(OmniDaemonService.EXTRA_BOOT_WAKE, true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(svc)
                } else {
                    context.startService(svc)
                }

                if (mode == com.omniquest.core.model.BootLaunchMode.OPEN_MAIN_WINDOW) {
                    launchMainWindowWithBalFallback(context, app)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun launchMainWindowWithBalFallback(context: Context, app: OmniQuestApplication) {
        val mainIntent = Intent(context, com.omniquest.app.MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val canOverlay = android.provider.Settings.canDrawOverlays(context)
        val a11yConnected = runCatching { app.container.keyMapper.runtimeState.value.serviceConnected }.getOrDefault(false)
        if (canOverlay || a11yConnected) {
            val started = runCatching { context.startActivity(mainIntent); true }.getOrDefault(false)
            if (started) return
        }
        if (app.container.shizuku.status.value.connected) {
            val res = app.container.shizuku.runShell(
                "am start -n ${context.packageName}/${com.omniquest.app.MainActivity::class.java.name}"
            )
            if (res.isSuccess) return
        }
        postBootLaunchNotification(context, mainIntent)
    }

    private fun postBootLaunchNotification(context: Context, mainIntent: Intent) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                BOOT_NOTIFY_CHANNEL,
                "OmniQuest 开机启动",
                NotificationManager.IMPORTANCE_HIGH
            )
            nm.createNotificationChannel(ch)
        }
        val pi = android.app.PendingIntent.getActivity(
            context,
            BOOT_NOTIFY_ID,
            mainIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, BOOT_NOTIFY_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("OmniQuest 已就绪")
            .setContentText("点击打开 OmniQuest 主窗口（授予悬浮窗或无障碍权限可开机自动弹出）")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        nm.notify(BOOT_NOTIFY_ID, notif)
    }
}
