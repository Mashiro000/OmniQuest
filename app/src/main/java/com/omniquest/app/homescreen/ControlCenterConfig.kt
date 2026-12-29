package com.omniquest.app.homescreen

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SpaceDashboard
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.ui.graphics.vector.ImageVector
import com.omniquest.app.OmniContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ControlCenterQuickAction(
    val id: String,
    val labelZh: String,
    val labelEn: String,
    val subtitleZh: String,
    val icon: ImageVector,
) {
    SCREEN_RECORD("screen_record", "录屏", "Screen Record", "开始或停止头显录屏（保存到 Movies/OmniQuest）", Icons.Rounded.FiberManualRecord),
    SCREENSHOT("screenshot", "截图", "Screenshot", "立即截取当前画面（保存到 Pictures/OmniQuest）", Icons.Rounded.PhotoCamera),
    SCREEN_CAST("screen_cast", "投屏", "Screen Cast", "打开 OmniLink / 网页投屏", Icons.Rounded.Cast),
    APP_LAUNCHER("app_launcher", "应用启动器", "App Launcher", "打开 Omni 启动器窗口", Icons.Rounded.Apps),
    TOOLS("tools", "工具箱", "Tools", "打开 Omni 启动器工具页", Icons.Rounded.Build),
    OMNIQUEST("omniquest", "OmniQuest", "OmniQuest", "回到 OmniQuest 主窗口", Icons.Rounded.SpaceDashboard),
    APP_VOLUME("app_volume", "应用音量", "App Volume", "打开独立应用音量管理", Icons.Rounded.GraphicEq),
    PERF_HUD("perf_hud", "性能监控 HUD", "Perf HUD", "开启或关闭悬浮性能条", Icons.Rounded.MonitorHeart),
    LAUNCHER_SETTINGS("launcher_settings", "启动器设置", "Launcher Settings", "打开 Omni 启动器设置", Icons.Rounded.Tune),
    CONTROL_CENTER_SETTINGS("control_center_settings", "控制中心设置", "Control Center Settings", "自定义控制中心快捷项与通知", Icons.Rounded.Settings);

    companion object {
        val DEFAULT_ENABLED: List<ControlCenterQuickAction> = listOf(
            SCREEN_RECORD,
            SCREENSHOT,
            SCREEN_CAST,
            APP_LAUNCHER,
            TOOLS,
            OMNIQUEST,
            LAUNCHER_SETTINGS,
        )

        fun byId(id: String): ControlCenterQuickAction? = entries.firstOrNull { it.id == id }
    }
}

data class ControlCenterConfig(
    val enabledActions: List<ControlCenterQuickAction> = ControlCenterQuickAction.DEFAULT_ENABLED,
    val showNotifications: Boolean = true,
    val showVolumePanel: Boolean = true,
    val showWindowSwitcher: Boolean = true,
)

object ControlCenterStore {
    private const val PREFS_NAME = "omniquest_control_center"
    private const val KEY_ACTIONS = "quick_actions_v2"
    private const val KEY_SHOW_NOTIFICATIONS = "show_notifications"
    private const val KEY_SHOW_VOLUME = "show_volume_panel"
    private const val KEY_SHOW_WINDOWS = "show_window_switcher"

    private val _config = MutableStateFlow(ControlCenterConfig())
    val config: StateFlow<ControlCenterConfig> = _config.asStateFlow()

    @Volatile
    private var loaded = false

    fun ensureLoaded(context: Context): ControlCenterConfig {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    _config.value = readFromPrefs(context.applicationContext)
                    loaded = true
                }
            }
        }
        return _config.value
    }

    private fun readFromPrefs(context: Context): ControlCenterConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ACTIONS, null)
        val actions = if (raw == null) {
            ControlCenterQuickAction.DEFAULT_ENABLED
        } else {
            raw.split(',').mapNotNull { ControlCenterQuickAction.byId(it.trim()) }.distinct()
        }
        return ControlCenterConfig(
            enabledActions = actions,
            showNotifications = prefs.getBoolean(KEY_SHOW_NOTIFICATIONS, true),
            showVolumePanel = prefs.getBoolean(KEY_SHOW_VOLUME, true),
            showWindowSwitcher = prefs.getBoolean(KEY_SHOW_WINDOWS, true),
        )
    }

    fun update(context: Context, transform: (ControlCenterConfig) -> ControlCenterConfig) {
        val next = transform(ensureLoaded(context))
        _config.value = next
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_ACTIONS, next.enabledActions.joinToString(",") { it.id })
            .putBoolean(KEY_SHOW_NOTIFICATIONS, next.showNotifications)
            .putBoolean(KEY_SHOW_VOLUME, next.showVolumePanel)
            .putBoolean(KEY_SHOW_WINDOWS, next.showWindowSwitcher)
            .apply()
    }

    fun reset(context: Context) {
        update(context) { ControlCenterConfig() }
    }
}

data class ControlCenterNotificationItem(
    val key: String,
    val packageName: String,
    val title: String,
    val text: String,
    val postTime: Long,
    val clearable: Boolean,
)

class ControlCenterNotificationService : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        _connected.value = true
        refreshActiveNotifications()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (instance === this) instance = null
        _connected.value = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        refreshActiveNotifications()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        refreshActiveNotifications()
    }

    fun refreshActiveNotifications() {
        val list = runCatching {
            activeNotifications.orEmpty()
                .filter { it.packageName != packageName }
                .sortedByDescending { it.postTime }
                .mapNotNull { sbn ->
                    val extras = sbn.notification?.extras
                    val title = extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
                    val text = extras?.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString()?.trim()
                        ?: extras?.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
                        ?: ""
                    if (title.isBlank() && text.isBlank()) return@mapNotNull null
                    ControlCenterNotificationItem(
                        key = sbn.key,
                        packageName = sbn.packageName,
                        title = title.ifBlank { sbn.packageName.substringAfterLast('.') },
                        text = text,
                        postTime = sbn.postTime,
                        clearable = sbn.isClearable,
                    )
                }
        }.getOrDefault(emptyList())
        _notifications.value = list
    }

    companion object {
        @Volatile
        private var instance: ControlCenterNotificationService? = null

        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected.asStateFlow()

        private val _notifications = MutableStateFlow<List<ControlCenterNotificationItem>>(emptyList())
        val notifications: StateFlow<List<ControlCenterNotificationItem>> = _notifications.asStateFlow()

        fun isPermissionGranted(context: Context): Boolean {
            val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
            val flat = ComponentName(context, ControlCenterNotificationService::class.java).flattenToString()
            val shortFlat = ComponentName(context, ControlCenterNotificationService::class.java).flattenToShortString()
            return flat in enabled || shortFlat in enabled
        }

        fun refresh() {
            instance?.refreshActiveNotifications()
        }

        fun dismiss(key: String) {
            runCatching { instance?.cancelNotification(key) }
            _notifications.value = _notifications.value.filterNot { it.key == key }
        }

        fun dismissAll() {
            runCatching { instance?.cancelAllNotifications() }
            _notifications.value = _notifications.value.filterNot { it.clearable }
        }

        suspend fun grantViaPrivilegedShell(context: Context): Result<String> = withContext(Dispatchers.IO) {
            val component = ComponentName(context, ControlCenterNotificationService::class.java).flattenToString()
            val container = OmniContainer.get(context)
            val cmd = "cmd notification allow_listener $component"
            runCatching {
                if (container.shizuku.status.value.connected) {
                    container.shizuku.runShell(cmd).getOrThrow()
                } else {
                    container.adbClient.executeLocalShell(cmd, 8000).getOrThrow()
                }
            }
        }
    }
}

object ControlCenterCaptureManager {
    private val _recording = MutableStateFlow(false)
    val recording: StateFlow<Boolean> = _recording.asStateFlow()

    private var activeOutputPath: String? = null

    private suspend fun runShell(context: Context, command: String): String = withContext(Dispatchers.IO) {
        val container = OmniContainer.get(context)
        if (container.shizuku.status.value.connected) {
            container.shizuku.runShell(command).getOrThrow()
        } else {
            container.adbClient.executeLocalShell(command, 10000).getOrThrow()
        }
    }

    suspend fun takeScreenshot(context: Context): Result<String> = runCatching {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val path = "/sdcard/Pictures/OmniQuest/shot_$stamp.png"
        runShell(context, "mkdir -p /sdcard/Pictures/OmniQuest && screencap -p '$path'")
        path
    }

    suspend fun toggleRecording(context: Context): Result<String> = runCatching {
        if (!_recording.value) {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val path = "/sdcard/Movies/OmniQuest/rec_$stamp.mp4"
            val cmd = "mkdir -p /sdcard/Movies/OmniQuest && nohup screenrecord --time-limit 180 '$path' >/dev/null 2>&1 & echo \$!"
            runShell(context, cmd)
            activeOutputPath = path
            _recording.value = true
            "开始录屏：$path"
        } else {
            runShell(context, "pkill -INT screenrecord || killall -INT screenrecord || true")
            val saved = activeOutputPath ?: "/sdcard/Movies/OmniQuest"
            activeOutputPath = null
            _recording.value = false
            "录屏已保存：$saved"
        }
    }
}
