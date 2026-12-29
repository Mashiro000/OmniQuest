package com.omniquest.app.phonecast

import android.app.*
import android.content.*
import android.net.wifi.WifiManager
import android.os.PowerManager
import kotlinx.coroutines.*

class TransferService : Service() {
    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("phone-files","OmniLink 文件传输",NotificationManager.IMPORTANCE_LOW))
        startForeground(43812, Notification.Builder(this,"phone-files")
            .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("OmniLink 正在传输文件")
            .setOngoing(true).build())
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY
}

private var transfers = 0
private val guard = Any()

@Suppress("DEPRECATION")
internal suspend fun <T> protectedTransfer(context: Context, block: suspend ()->T): T = withContext(Dispatchers.IO) {
    val app = context.applicationContext
    val intent = Intent(app,TransferService::class.java)
    val wake = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"OmniLink:files")
    val wifi = app.getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF,"OmniLink:files")
    synchronized(guard) {
        if (transfers==0) app.startForegroundService(intent)
        transfers++
    }
    try {
        wake.acquire()
        wifi.acquire()
        block()
    } finally {
        if (wifi.isHeld) wifi.release()
        if (wake.isHeld) wake.release()
        synchronized(guard) { if (--transfers==0) app.stopService(intent) }
    }
}

internal fun hasActivePhoneTransfer() = synchronized(guard) { transfers > 0 }
