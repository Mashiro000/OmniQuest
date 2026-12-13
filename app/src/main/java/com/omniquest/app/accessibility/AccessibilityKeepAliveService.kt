package com.omniquest.app.accessibility

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.omniquest.app.OmniQuestApplication
import com.omniquest.app.ui.AccessibilityManagerMainWindow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 无障碍管理器后台守护前台服务：
 * - 监听解锁广播 (USER_PRESENT) 与应用冻结/解冻广播 (PACKAGE_CHANGED)
 * - 配合 AccessibilityManagerController 实现服务保活与定时崩溃巡检
 */
class AccessibilityKeepAliveService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            controllerOrNull()?.onDeviceUnlocked("解锁广播")
        }
    }

    private val packageStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val pkg = intent.data?.schemeSpecificPart ?: return
            controllerOrNull()?.onPackageStateChanged(action, pkg)
        }
    }

    private fun controllerOrNull(): AccessibilityManagerController? =
        (application as? OmniQuestApplication)?.container?.accessibilityManager

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val cfg = controllerOrNull()?.config?.value ?: AccessibilityManagerConfig()
        val notification = buildNotification(cfg.notifyTitle, cfg.notifyText)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure {
            runCatching { startForeground(NOTIFICATION_ID, notification) }
        }

        controllerOrNull()?.markDaemonRunning(true)

        val unlockFilter = IntentFilter(Intent.ACTION_USER_PRESENT)
        val pkgFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(unlockReceiver, unlockFilter, RECEIVER_EXPORTED)
            registerReceiver(packageStateReceiver, pkgFilter, RECEIVER_EXPORTED)
        } else {
            registerReceiver(unlockReceiver, unlockFilter)
            registerReceiver(packageStateReceiver, pkgFilter)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = controllerOrNull()
        val cfg = controller?.config?.value ?: AccessibilityManagerConfig()
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIFICATION_ID, buildNotification(cfg.notifyTitle, cfg.notifyText))

        val source = intent?.getStringExtra(EXTRA_SOURCE)
        if (controller != null) {
            scope.launch {
                controller.reconcileKeepAlive(source = source ?: "守护启动")
                if (source == SOURCE_ALARM && cfg.crashCheckEnabled) {
                    controller.checkAndRepairCrashedServices(source = "定时巡检", forceRepairAll = false)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        controllerOrNull()?.markDaemonRunning(false)
        runCatching { unregisterReceiver(unlockReceiver) }
        runCatching { unregisterReceiver(packageStateReceiver) }
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "无障碍服务保活守护",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
                enableLights(false)
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = Intent(this, AccessibilityManagerMainWindow::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "omniquest_a11y_keepalive"
        private const val NOTIFICATION_ID = 1092
        const val EXTRA_SOURCE = "source"
        const val SOURCE_ALARM = "Alarm"
    }
}
