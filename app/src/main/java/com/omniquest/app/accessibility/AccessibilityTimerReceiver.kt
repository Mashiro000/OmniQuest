package com.omniquest.app.accessibility

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock

/**
 * 定时崩溃巡检闹钟接收器（移植自 TimerReceiver）。
 */
class AccessibilityTimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_PERIODIC_CHECK) return
        val cfg = AccessibilityStore(context).load()
        if (cfg.oneKeyPaused || !cfg.crashCheckEnabled || !cfg.periodicCheckEnabled) {
            cancel(context)
            return
        }
        val serviceIntent = Intent(context, AccessibilityKeepAliveService::class.java)
            .putExtra(AccessibilityKeepAliveService.EXTRA_SOURCE, AccessibilityKeepAliveService.SOURCE_ALARM)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        }
        scheduleNext(context, cfg)
    }

    companion object {
        const val ACTION_PERIODIC_CHECK = "com.omniquest.app.accessibility.PERIODIC_CRASH_CHECK"

        fun scheduleNext(context: Context, config: AccessibilityManagerConfig) {
            if (config.oneKeyPaused || !config.crashCheckEnabled || !config.periodicCheckEnabled) {
                cancel(context)
                return
            }
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intervalMin = config.periodicIntervalMinutes.coerceIn(1, 240)
            val triggerAt = SystemClock.elapsedRealtime() + intervalMin * 60_000L
            val pi = buildPendingIntent(context, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            runCatching {
                if (config.periodicWakeIdle) {
                    am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
                } else {
                    am.set(AlarmManager.ELAPSED_REALTIME, triggerAt, pi)
                }
            }
        }

        fun cancel(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, AccessibilityTimerReceiver::class.java).setAction(ACTION_PERIODIC_CHECK),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) {
                runCatching { am.cancel(pi) }
            }
        }

        private fun buildPendingIntent(context: Context, flags: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, AccessibilityTimerReceiver::class.java).setAction(ACTION_PERIODIC_CHECK),
                flags
            )
    }
}
