package com.omniquest.app.cleaner

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Environment
import com.omniquest.app.BuildConfig
import com.omniquest.app.OmniContainer
import com.omniquest.app.ui.cleaner.CleanerSettingsUi
import com.omniquest.app.ui.formatCleanerBytes
import kotlinx.coroutines.*

/** User-initiated scans always have priority. Background scans never replace an open selection. */
class CleanerMaintenanceJob : JobService() {
    companion object {
        private const val ID = 6175
        private const val DAY = 86_400_000L

        fun configure(context: Context, settings: CleanerSettingsUi) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val interval = listOf(1,3,7).getOrElse(settings.scanIntervalIndex) { 3 } * DAY
            val existing = scheduler.getPendingJob(ID)
            val online = settings.autoUpdateRulesEnabled && BuildConfig.CLEANER_RULE_KEY.isNotBlank()
            if (!online && !settings.scheduledScanEnabled && !settings.lowSpaceAlertEnabled && !settings.autoSafeCacheMaintenance) {
                if (existing != null) scheduler.cancel(ID)
                return
            }
            if (existing?.intervalMillis == interval && existing.isRequireDeviceIdle == settings.vrGamingDndEnabled) return
            scheduler.schedule(JobInfo.Builder(ID,ComponentName(context,CleanerMaintenanceJob::class.java))
                .setPeriodic(interval).setPersisted(true).setRequiresBatteryNotLow(true)
                .setRequiresDeviceIdle(settings.vrGamingDndEnabled).build())
        }
    }

    private var running: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        val manager = OmniContainer.get(this).cleaner
        running = CoroutineScope(Dispatchers.IO).launch {
            try {
                val settings = manager.state.value.settings
                val net = getSystemService(android.net.ConnectivityManager::class.java)
                val wifi = net?.getNetworkCapabilities(net.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
                if (wifi && settings.autoUpdateRulesEnabled && BuildConfig.CLEANER_RULE_KEY.isNotBlank()) {
                    val repo = manager.ruleRepository
                    repo.checkOnlineManifest().getOrNull()?.let { repo.downloadAndApplyPacks(it) }
                }
                val junk = if (settings.scheduledScanEnabled || settings.autoSafeCacheMaintenance)
                    manager.maintenance(settings) else 0L
                val free = Environment.getExternalStorageDirectory().usableSpace
                val messages = buildList {
                    if (settings.lowSpaceAlertEnabled && free in 1 until (settings.lowSpaceThresholdGb*1073741824L).toLong())
                        add("可用空间剩余 ${formatCleanerBytes(free)}")
                    if (settings.junkThresholdAlertEnabled && junk >= settings.junkThresholdGb*1073741824L)
                        add("建议检查 ${formatCleanerBytes(junk)} 缓存")
                }
                val notifications = getSystemService(NotificationManager::class.java) ?: return@launch
                if (messages.isNotEmpty() && notifications.areNotificationsEnabled()) {
                    val channel = "cleaner_reminders"
                    notifications.createNotificationChannel(NotificationChannel(channel,"存储提醒",NotificationManager.IMPORTANCE_LOW))
                    notifications.notify(ID,Notification.Builder(this@CleanerMaintenanceJob,channel)
                        .setSmallIcon(android.R.drawable.stat_notify_more).setContentTitle("OmniQuest 空间清理")
                        .setContentText(messages.joinToString(" · ")).setAutoCancel(true).build())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Cleaner","定期检查未完成",e)
            } finally {
                if (isActive) jobFinished(params,false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return false
    }
}
