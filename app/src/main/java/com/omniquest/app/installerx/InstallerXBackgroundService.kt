package com.omniquest.app.installerx

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.omniquest.app.OmniQuestApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class InstallerXBackgroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("installerx_active", "后台安装服务", NotificationManager.IMPORTANCE_LOW))
        startForeground(8031, NotificationCompat.Builder(this, "installerx_active")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("正在处理后台安装")
            .setOngoing(true)
            .build())
        val controller = (application as OmniQuestApplication).container.installerX
        scope.launch { controller.backgroundJobs.collect { if (it == 0) stopSelf() } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
