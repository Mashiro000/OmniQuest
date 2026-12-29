package com.omniquest.app.service

import com.omniquest.core.model.cpuUsageLabel
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.omniquest.app.OmniQuestApplication
import com.omniquest.app.nav.QuestNavState
import com.omniquest.core.model.DeviceTelemetry
import com.omniquest.core.model.PerformanceOverlayConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Cross-app Spatial Overlay Service rendering lightweight glass HUDs:
 * - Performance Monitor HUD (FPS, CPU, GPU, RAM, Battery, Temp)
 * - Floating Spatial Widgets (Clock, Battery, Telemetry)
 */
class SpatialOverlayService : Service() {
    companion object {
        private const val CHANNEL_ID = "omniquest_overlay"
        private const val NOTIF_ID = 1002
        const val ACTION_SHOW_HUD = "com.omniquest.ACTION_SHOW_HUD"
        const val ACTION_HIDE_HUD = "com.omniquest.ACTION_HIDE_HUD"
        const val ACTION_TOGGLE_HUD = "com.omniquest.ACTION_TOGGLE_HUD"
        private val _visible = MutableStateFlow(false)
        val visible = _visible.asStateFlow()

        private var active: SpatialOverlayService? = null

        fun dismissForActivation() {
            active?.removeHud()
            _visible.value = false
        }

        fun request(context: Context, action: String) {
            if (QuestNavState.isXrHeadset()) {
                // Android application overlays can take over the Quest shell's display.
                _visible.update { showing ->
                    when (action) {
                        ACTION_SHOW_HUD -> true
                        ACTION_TOGGLE_HUD -> !showing
                        else -> false
                    }
                }
                return
            }

            val intent = Intent(context, SpatialOverlayService::class.java).setAction(action)
            if (action == ACTION_HIDE_HUD) context.stopService(intent)
            else context.startForegroundService(intent)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var windowManager: WindowManager? = null
    private var hudView: View? = null
    private var textView: TextView? = null
    private var updateJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        active = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "OmniQuest 空间悬浮监控", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("OmniQuest 空间悬浮窗")
            .setContentText("实时性能监控与空间小组件运行中")
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notif)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (QuestNavState.isXrHeadset()) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_HIDE_HUD -> {
                removeHud()
                stopSelf()
            }
            ACTION_TOGGLE_HUD -> {
                if (hudView != null) {
                    removeHud()
                    stopSelf()
                } else if (Settings.canDrawOverlays(this)) {
                    showHudIfNeeded()
                } else {
                    stopSelf()
                }
            }
            else -> {
                if (Settings.canDrawOverlays(this)) {
                    showHudIfNeeded()
                } else {
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun showHudIfNeeded() {
        if ((application as OmniQuestApplication).container.shizuku.activating.value) return
        if (hudView != null) return
        val containerLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(26, 16, 26, 16)
            background = GradientDrawable().apply {
                setColor(Color.argb(195, 18, 22, 30))
                cornerRadius = 36f
                setStroke(2, Color.argb(95, 255, 255, 255))
            }
        }
        val tv = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            text = "OmniQuest HUD 初始化中…"
        }
        containerLayout.addView(tv)
        textView = tv

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 28
            y = 28
        }

        // Draggable spatial HUD
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        containerLayout.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX - (event.rawX - touchX).toInt()
                    params.y = initialY + (event.rawY - touchY).toInt()
                    runCatching { windowManager?.updateViewLayout(containerLayout, params) }
                    true
                }
                else -> false
            }
        }

        runCatching {
            windowManager?.addView(containerLayout, params)
            hudView = containerLayout
            _visible.value = true
            startUpdating()
        }.onFailure { stopSelf() }
    }

    private fun startUpdating() {
        val appContainer = (application as OmniQuestApplication).container
        updateJob?.cancel()
        updateJob = scope.launch {
            while (isActive) {
                val cfg = appContainer.settingsRepository.overlayConfigFlow.first()
                textView?.text = formatPerformanceHud(cfg, appContainer.latestTelemetry.value)
                hudView?.alpha = cfg.opacity.coerceIn(0.35f, 1.0f)
                delay(cfg.sampleIntervalMs.coerceIn(500L, 5000L))
            }
        }
    }

    private fun removeHud() {
        updateJob?.cancel()
        hudView?.let { runCatching { windowManager?.removeViewImmediate(it) } }
        hudView = null
        if (!QuestNavState.isXrHeadset()) _visible.value = false
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        removeHud()
        scope.cancel()
        active = null
        super.onDestroy()
    }
}


internal fun formatPerformanceHud(config: PerformanceOverlayConfig, telemetry: DeviceTelemetry): String {
    val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    return buildList {
        add(fmt.format(Date()))
        if (config.showFps) add("${telemetry.currentRefreshRateHz.toInt()} Hz")
        if (config.showCpu) add("CPU ${telemetry.cpuUsageLabel}")
        if (config.showGpu) add("GPU ${telemetry.gpuUsagePercent?.toInt() ?: 0}%")
        if (config.showMemory) add("RAM ${telemetry.ramUsedBytes / (1024 * 1024)} MB")
        if (config.showBattery) add("电量 ${telemetry.batteryPercent}%")
        if (config.showTemp) add("${"%.1f".format(telemetry.batteryTempC)} °C")
    }.joinToString("  ·  ")
}
