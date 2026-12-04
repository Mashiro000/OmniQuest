package com.omniquest.app.service

import com.omniquest.core.model.cpuUsageLabel
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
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
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var windowManager: WindowManager? = null
    private var hudView: View? = null
    private var textView: TextView? = null
    private var updateJob: Job? = null

    override fun onCreate() {
        super.onCreate()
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
        return START_STICKY
    }

    private fun showHudIfNeeded() {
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
            startUpdating()
        }
    }

    private fun startUpdating() {
        val appContainer = (application as OmniQuestApplication).container
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        updateJob?.cancel()
        updateJob = scope.launch {
            while (isActive) {
                val cfg = appContainer.settingsRepository.overlayConfigFlow.first()
                val t = appContainer.latestTelemetry.value
                val parts = mutableListOf<String>()
                parts += fmt.format(Date())
                if (cfg.showFps) parts += "${t.currentRefreshRateHz.toInt()}Hz"
                if (cfg.showCpu) parts += "CPU ${t.cpuUsageLabel}"
                if (cfg.showGpu) parts += "GPU ${t.gpuUsagePercent?.toInt() ?: 0}%"
                if (cfg.showMemory) parts += "RAM ${t.ramUsedBytes / (1024 * 1024)}MB"
                if (cfg.showBattery) parts += "BAT ${t.batteryPercent}%"
                if (cfg.showTemp) parts += "${"%.1f".format(t.batteryTempC)}°C"
                textView?.text = parts.joinToString("  ·  ")
                hudView?.alpha = cfg.opacity.coerceIn(0.35f, 1.0f)
                delay(cfg.sampleIntervalMs.coerceIn(500L, 5000L))
            }
        }
    }

    private fun removeHud() {
        updateJob?.cancel()
        hudView?.let { runCatching { windowManager?.removeView(it) } }
        hudView = null
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        removeHud()
        scope.cancel()
        super.onDestroy()
    }
}
