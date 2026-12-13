package com.omniquest.app.shizuku

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import com.omniquest.app.OmniQuestApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal object ShizukuPairingNotification {
    const val CHANNEL = "shizuku_pairing"
    const val REPLY = "shizuku_pairing_code"
    const val ACTION = "com.omniquest.app.shizuku.PAIR_WIRELESS"
    const val ID = 6271
    const val ACTIVE_ID = 6272
    const val EXTRA_EXPIRES = "expires"
    const val EXTRA_PORT = "port"

    fun manager(context: Context): NotificationManager =
        context.getSystemService(NotificationManager::class.java).also {
            it.createNotificationChannel(NotificationChannel(CHANNEL, "Shizuku 无线配对", NotificationManager.IMPORTANCE_DEFAULT))
        }

    fun notification(context: Context, text: String): Notification.Builder =
        Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Shizuku 无线配对")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)

    fun show(context: Context, port: Int?) {
        val notifications = manager(context)
        check(notifications.areNotificationsEnabled() &&
            notifications.getNotificationChannel(CHANNEL).importance != NotificationManager.IMPORTANCE_NONE
        ) { "请先允许 Shizuku 配对通知" }
        val intent = Intent(context, ShizukuPairingService::class.java)
            .setAction(ACTION)
            .putExtra(EXTRA_EXPIRES, SystemClock.elapsedRealtime() + 120_000L)
            .putExtra(EXTRA_PORT, port ?: 0)
        val flags = PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_ONE_SHOT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val reply = PendingIntent.getForegroundService(context, ID, intent, flags)
        val input = RemoteInput.Builder(REPLY).setLabel("六位配对码").build()
        notifications.notify(
            ID,
            notification(context, "在系统无线调试中生成配对码，在此通知中输入。")
                .setTimeoutAfter(120_000)
                .addAction(Notification.Action.Builder(null, "输入配对码", reply).addRemoteInput(input).build())
                .build()
        )
    }
}

class ShizukuPairingService : Service() {
    private var operation: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = ShizukuPairingNotification
        val notifications = notification.manager(this)
        startForeground(notification.ACTIVE_ID, notification.notification(this, "正在配对").build())
        val code = RemoteInput.getResultsFromIntent(intent ?: Intent())?.getCharSequence(notification.REPLY)
            ?.toString()?.trim().orEmpty()
        val expires = intent?.getLongExtra(notification.EXTRA_EXPIRES, 0L) ?: 0L
        val port = intent?.getIntExtra(notification.EXTRA_PORT, 0) ?: 0
        notifications.cancel(notification.ID)
        operation?.cancel()

        operation = CoroutineScope(Dispatchers.Main).launch {
            val result = try {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) error("系统不支持无线配对")
                check(intent?.action == notification.ACTION && expires > SystemClock.elapsedRealtime() &&
                    code.matches(Regex("[0-9]{6}"))
                ) { "配对通知已过期或配对码格式无效" }
                val controller = (application as OmniQuestApplication).container.shizuku
                val targetPort = port.takeIf { it in 1..65535 } ?: controller.discoverPort(pairing = true)
                controller.pairWireless(targetPort, code)
                try {
                    controller.startAfterPairing(targetPort)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("ShizukuPairingService", "Paired but service launch failed", e)
                    "无线调试已配对，启动未完成。 ${e.message.orEmpty()}"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: LinkageError) {
                android.util.Log.e("ShizukuPairingService", "LinkageError during pairing", e)
                "设备无法加载无线配对组件。"
            } catch (e: Exception) {
                android.util.Log.e("ShizukuPairingService", "Pairing failed", e)
                e.message ?: "配对失败，请重新生成配对码。"
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            runCatching {
                notifications.notify(notification.ID, notification.notification(this@ShizukuPairingService, result)
                    .setTimeoutAfter(45_000).build())
            }
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        operation?.cancel()
        super.onDestroy()
    }
}
