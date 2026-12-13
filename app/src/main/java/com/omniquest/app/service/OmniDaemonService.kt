package com.omniquest.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.omniquest.app.OmniQuestApplication
import com.omniquest.core.database.TelemetrySampleEntity
import com.omniquest.core.database.toModel
import com.omniquest.core.model.AutomationTriggerType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Low-overhead background daemon:
 * - Periodic real hardware telemetry sampling & history persistence
 * - Auto wireless ADB connection & reconnect
 * - Foreground app detection -> auto-apply bound game optimization profile / restore default on exit
 * - Event-driven Automation Engine triggers (battery, thermal, app launch/exit)
 */
class OmniDaemonService : Service() {
    companion object {
        private const val CHANNEL_ID = "omniquest_daemon"
        private const val NOTIFICATION_ID = 1001
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loopJob: Job? = null
    private var lastForegroundPkg: String = ""
    private var lastAppliedProfileId: String? = null
    private var sampleTick = 0

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification("正在守护 Quest 系统与自动画质优化"))
        startDaemonLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        loopJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun startDaemonLoop() {
        val container = (application as OmniQuestApplication).container
        loopJob?.cancel()
        loopJob = scope.launch {
            // Initial auto-connect ADB if enabled
            val initSettings = container.settingsRepository.settingsFlow.first()
            if (initSettings.autoConnectAdb && !container.adbClient.isConnected) {
                container.commandGateway.connect(initSettings.adbHost, initSettings.adbPort)
            }

            while (isActive) {
                val settings = container.settingsRepository.settingsFlow.first()
                val telemetry = runCatching { container.refreshTelemetryOnce() }.getOrNull()

                if (telemetry != null) {
                    sampleTick++
                    // Persist 1 telemetry point every ~10 seconds to keep DB light
                    if (sampleTick % 5 == 0) {
                        container.database.telemetrySampleDao().insert(
                            TelemetrySampleEntity(
                                timestampMs = telemetry.timestampMs,
                                packageName = telemetry.foregroundPackage,
                                fps = telemetry.fps ?: -1f,
                                frameTimeMs = telemetry.frameTimeMs ?: -1f,
                                cpuUsage = telemetry.cpuUsagePercent ?: -1f,
                                gpuUsage = telemetry.gpuUsagePercent ?: -1f,
                                ramUsedMb = (telemetry.ramUsedBytes / (1024 * 1024)).toInt(),
                                batteryPercent = telemetry.batteryPercent,
                                batteryTempC = telemetry.batteryTempC,
                                socTempC = telemetry.socTempC,
                                refreshRateHz = telemetry.currentRefreshRateHz,
                                measuredMetrics = true
                            )
                        )
                        // Retain 7 days
                        container.database.telemetrySampleDao()
                            .pruneBefore(System.currentTimeMillis() - 7L * 24 * 3600 * 1000)
                    }

                    // Foreground app change -> Unified foreground bus, auto game optimization & automation
                    val fg = telemetry.foregroundPackage
                    if (fg.isNotBlank() && fg != lastForegroundPkg) {
                        val prev = lastForegroundPkg
                        lastForegroundPkg = fg
                        container.publishForegroundPackage(fg)
                        if (prev.isNotBlank()) {
                            container.automationEngine.evaluateTrigger(AutomationTriggerType.APP_EXIT, prev)
                        }
                        container.automationEngine.evaluateTrigger(AutomationTriggerType.APP_LAUNCH, fg)

                        if (settings.autoApplyGameProfiles && container.commandGateway.isConnected) {
                            handleAutoProfileSwitch(container, fg)
                        }
                    }

                    // Battery / Thermal triggers
                    if (sampleTick % 15 == 0) {
                        container.automationEngine.evaluateTrigger(
                            AutomationTriggerType.BATTERY_BELOW,
                            telemetry.batteryPercent.toString()
                        )
                        container.automationEngine.evaluateTrigger(
                            AutomationTriggerType.TEMP_ABOVE,
                            telemetry.batteryTempC.toString()
                        )
                    }
                }

                delay(settings.telemetryIntervalMs.coerceIn(1000L, 10_000L))
            }
        }
    }

    private suspend fun handleAutoProfileSwitch(container: com.omniquest.app.OmniContainer, fgPkg: String) {
        val meta = container.database.appCustomMetaDao().find(fgPkg)
        val targetProfile = meta?.boundProfileId?.let {
            container.database.optimizationProfileDao().findById(it)?.toModel()
        } ?: container.database.optimizationProfileDao().findByPackage(fgPkg).firstOrNull()?.toModel()

        if (targetProfile != null && targetProfile.id != lastAppliedProfileId) {
            val result = container.commandGateway.applyOptimizationProfile(targetProfile, container.staticInfo.questModel)
            if (result.success) lastAppliedProfileId = targetProfile.id
        } else if (targetProfile == null && lastAppliedProfileId != null) {
            // Returned to Horizon OS Home -> restore home or default
            val homeProfile = container.database.optimizationProfileDao().findByPackage("SYSTEM_HOME").firstOrNull()?.toModel()
            val restored = if (homeProfile != null && fgPkg.contains("shell", true)) {
                container.commandGateway.applyOptimizationProfile(homeProfile, container.staticInfo.questModel).success
            } else {
                container.commandGateway.resetOptimizationProps().isSuccess
            }
            if (restored) lastAppliedProfileId = null
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "OmniQuest 系统守护", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("OmniQuest 空间系统助手")
            .setContentText(text)
            .setOngoing(true)
            .build()
}
