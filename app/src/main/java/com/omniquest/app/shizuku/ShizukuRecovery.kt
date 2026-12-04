package com.omniquest.app.shizuku

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import com.omniquest.app.OmniQuestApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal const val SHIZUKU_RECOVERY_JOB = 6174

class ShizukuBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val app = context.applicationContext as? OmniQuestApplication ?: return
        if (!app.container.shizuku.restoreOnBoot.value) return
        val job = JobInfo.Builder(SHIZUKU_RECOVERY_JOB, ComponentName(context, ShizukuRecoveryJob::class.java))
            .setRequiredNetworkType(if (app.container.shizuku.restoreWithRoot) JobInfo.NETWORK_TYPE_NONE else JobInfo.NETWORK_TYPE_ANY)
            .setMinimumLatency(10_000)
            .setOverrideDeadline(120_000)
            .build()
        context.getSystemService(JobScheduler::class.java)?.schedule(job)
    }
}

class ShizukuRecoveryJob : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val controller = (application as OmniQuestApplication).container.shizuku
        if (!controller.restoreOnBoot.value || controller.status.value.connected) return false
        running = CoroutineScope(Dispatchers.Main).launch {
            try {
                if (controller.restoreWithRoot) controller.startRoot()
                else controller.startWireless(controller.discoverPort(pairing = false))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Android may require the user to re-enable wireless debugging after reboot.
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return false
    }
}
