package com.omniquest.app.webcast

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * 采集探针的前台服务。
 *
 * Android 14 起，调用 `MediaProjectionManager.getMediaProjection` 前必须先有一个
 * `mediaProjection` 类型的前台服务在运行，否则系统直接拒绝。
 */
class WebCastProbeService : Service() {

    companion object {
        private const val CHANNEL_ID = "omniquest_webcast_probe"
        private const val NOTIF_ID = 1009
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "OmniLink 采集探针", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentTitle("OmniLink 采集探针")
            .setContentText("正在测量 MediaProjection 采集帧率")
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
