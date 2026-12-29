package com.omniquest.app.homescreen

import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExploreOff
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.omniquest.app.MainActivity
import com.omniquest.app.OmniContainer
import com.omniquest.app.appvolume.AppVolumeController
import com.omniquest.app.rememberSyncedAmbientColor
import com.omniquest.app.service.SpatialOverlayService
import com.omniquest.app.ui.openToolWindow
import com.omniquest.app.webcast.QuestWebCast
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.OmniMenuScrollIndicator
import com.omniquest.core.designsystem.OmniQuestSpatialTheme
import com.omniquest.core.designsystem.SmoothRoundedCornerShape
import com.omniquest.core.designsystem.spatialRimBrush
import com.omniquest.core.model.AppSettingsState
import dev.questui.QuestProgressBar
import dev.questui.QuestSlider
import dev.questui.QuestSliderSize
import dev.questui.QuestSymbolButton
import dev.questui.QuestSymbolButtonSize
import dev.questui.QuestTheme
import dev.questui.configureQuestGlass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class Panel(val key: String, val title: String, val icon: ImageBitmap?, val shot: ImageBitmap?)

private data class SystemQuickStatus(
    val batteryPercent: Int?,
    val charging: Boolean,
    val wifiConnected: Boolean,
    val bluetoothEnabled: Boolean,
    val vpnActive: Boolean,
    val shellConnected: Boolean,
    val musicActive: Boolean,
)

private data class AppVolumeRowModel(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?,
    val volumePercent: Int,
    val muted: Boolean,
    val isPlaying: Boolean,
)

private val VisionBlue = Color(0xFF0A84FF)
private val VisionRed = Color(0xFFFF453A)
private val VisionGreen = Color(0xFF30D158)
private val ControlCardRadius = 34.dp
private val ControlInnerRadius = 20.dp
private val ControlCardWidth = 240.dp
private val ControlCardGap = 10.dp

class ControlCenterWindow : ComponentActivity() {
    private val audio by lazy { getSystemService(AudioManager::class.java)!! }
    private var hudVisible = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ControlCenterStore.ensureLoaded(this)
        // 外层大窗口保持完全透明无模糊，仅下方控制中心面板呈现磨砂玻璃质感
        configureQuestGlass(0)
        setContent {
            val container = remember { OmniContainer.get(this) }
            val appSettings by container.settingsRepository.settingsFlow.collectAsState(
                initial = AppSettingsState()
            )
            val ambientColor = rememberSyncedAmbientColor(appSettings)
            OmniQuestSpatialTheme(
                themeMode = appSettings.themeMode,
                glassOpacity = appSettings.glassOpacity,
                blurStrength = appSettings.blurStrength,
                lowOverheadMode = appSettings.lowOverheadMode,
                animationsEnabled = appSettings.animationsEnabled,
                glassSpecularHighlight = appSettings.glassSpecularHighlight,
                sidebarOpacity = appSettings.sidebarOpacity,
                ambientColor = ambientColor,
            ) {
                QuestTheme {
                    Center(container)
                }
            }
        }
    }

    private fun readSystemStatus(container: OmniContainer): SystemQuickStatus {
        val batteryManager = getSystemService(BatteryManager::class.java)
        val battery = batteryManager
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?.takeIf { it in 0..100 }
        val charging = runCatching { batteryManager?.isCharging == true }.getOrDefault(false)
        val cm = getSystemService(ConnectivityManager::class.java)
        val activeCaps = runCatching { cm?.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
        val wifiConnected = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val vpnActive = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val bluetoothEnabled = runCatching {
            val bt = getSystemService(BluetoothManager::class.java)?.adapter
            bt?.isEnabled == true
        }.getOrElse {
            runCatching {
                Settings.Global.getInt(contentResolver, Settings.Global.BLUETOOTH_ON, 0) != 0
            }.getOrDefault(false)
        }
        val shellConnected = container.shizuku.status.value.connected || container.commandGateway.isConnected
        return SystemQuickStatus(
            batteryPercent = battery,
            charging = charging,
            wifiConnected = wifiConnected,
            bluetoothEnabled = bluetoothEnabled,
            vpnActive = vpnActive,
            shellConnected = shellConnected,
            musicActive = runCatching { audio.isMusicActive }.getOrDefault(false),
        )
    }

    private fun resolveAppInfo(packageName: String): Pair<String, ImageBitmap?> {
        val label = runCatching {
            val info = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(info)?.toString()?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: packageName.substringAfterLast('.')
        val icon = runCatching {
            packageManager.getApplicationIcon(packageName).toBitmap(64, 64).asImageBitmap()
        }.getOrNull()
        return label to icon
    }

    // Keep previews out of the command history database.
    private suspend fun query(close: String? = null): String {
        val container = OmniContainer.get(this)
        val argument = close?.let {
            require(it.matches(Regex("""[0-9]+:[\w.]+/[\w.$]+""")))
            " '$it'"
        }.orEmpty()
        val command = "CLASSPATH='${applicationInfo.sourceDir}' app_process / " +
            "com.omniquest.app.homescreen.PanelShell $taskId$argument"
        return if (container.shizuku.status.value.connected) {
            container.shizuku.runShell(command).getOrThrow()
        } else {
            container.adbClient.executeLocalShell(command, 10000).getOrThrow()
        }
    }

    private fun panelInfo(key: String, component: ComponentName): Panel {
        val info = runCatching { packageManager.getActivityInfo(component, 0) }.getOrNull()
        val title = info?.loadLabel(packageManager)?.toString() ?: component.packageName
        val icon = runCatching { info?.loadIcon(packageManager)?.toBitmap(88, 88)?.asImageBitmap() }.getOrNull()
        return Panel(key, title, icon, null)
    }

    private suspend fun panels(bridge: QuestPanelBridge?, previous: List<Panel>, force: Boolean): List<Panel> =
        withContext(Dispatchers.IO) {
            val cache = previous.associateBy { it.key }
            if (bridge != null) {
                try {
                    return@withContext bridge.windows(force).map { (key, component) ->
                        val item = cache[key] ?: panelInfo(key, component)
                        item.copy(shot = bridge.preview(key))
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    android.util.Log.w("QuestPanels", "Using shell fallback for window list", error)
                }
            }
            val output = query()
            check(output.lineSequence().any { it.trim() == "DONE" })
            output.lineSequence().filter { it.startsWith("PANEL ") }.mapNotNull { line ->
                val key = line.substringAfter(' ').substringBefore(' ')
                val component = ComponentName.unflattenFromString(key.substringAfter(':')) ?: return@mapNotNull null
                val shot = runCatching {
                    val bytes = Base64.decode(line.substringAfterLast(' '), Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }.getOrNull()
                (cache[key] ?: panelInfo(key, component)).copy(shot = shot)
            }.toList()
        }

    private fun openControlCenterSettings() {
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_SCREEN, "settings")
                    .putExtra(MainActivity.EXTRA_SETTINGS_CATEGORY, "control_center")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }
    }

    @Composable
    private fun Center(container: OmniContainer) {
        val l = rememberHomeLanguage()
        val tokens = LocalSpatialTokens.current
        val config by ControlCenterStore.config.collectAsState()
        val notifications by ControlCenterNotificationService.notifications.collectAsState()
        val recording by ControlCenterCaptureManager.recording.collectAsState()
        val webCastState by QuestWebCast.state.collectAsState()

        var windows by remember { mutableStateOf(emptyList<Panel>()) }
        var message by remember { mutableStateOf("") }
        var loading by remember { mutableStateOf(false) }
        var systemStatus by remember { mutableStateOf(readSystemStatus(container)) }
        var notifGranted by remember { mutableStateOf(ControlCenterNotificationService.isPermissionGranted(this)) }
        var showNotificationDrawer by remember { mutableStateOf(false) }
        var mediaTick by remember { mutableIntStateOf(0) }
        var tracking3dofActive by remember { mutableStateOf(false) }
        val appInfoCache = remember { mutableMapOf<String, Pair<String, ImageBitmap?>>() }
        val scope = rememberCoroutineScope()

        LaunchedEffect(Unit) {
            while (true) {
                tracking3dofActive = withContext(Dispatchers.IO) {
                    runCatching {
                        val cmd = "dumpsys activity service com.oculus.vrshell/.ShellService | grep -m1 'is3dofActive'"
                        val out = if (container.shizuku.status.value.connected) {
                            container.shizuku.runShell(cmd).getOrNull()
                        } else if (container.adbClient.isConnected) {
                            container.adbClient.executeLocalShell(cmd, 3000).getOrNull()
                        } else null
                        out?.contains("\"is3dofActive\":true") == true
                    }.getOrDefault(false)
                }
                delay(3000L)
            }
        }

        fun openHeadsetTrackingSettings() {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("systemux://settings"))
                .setClassName("com.oculus.vrshell", "com.oculus.vrshell.MainActivity")
                .putExtra("uri", "/system/headset_tracking")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val launched = runCatching { startActivity(intent); true }.getOrDefault(false)
            if (launched) {
                Toast.makeText(
                    this@ControlCenterWindow,
                    l("Opened Headset Tracking (3DoF) settings", "已打开头戴设备追踪设置（可关闭追踪进入 3DoF）"),
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                scope.launch {
                    val cmd = "am start -a android.intent.action.VIEW -n com.oculus.vrshell/.MainActivity -d 'systemux://settings' -e 'uri' '/system/headset_tracking'"
                    val ok = withContext(Dispatchers.IO) {
                        if (container.shizuku.status.value.connected) {
                            container.shizuku.runShell(cmd).isSuccess
                        } else {
                            container.adbClient.executeLocalShell(cmd, 4000).isSuccess
                        }
                    }
                    Toast.makeText(
                        this@ControlCenterWindow,
                        if (ok) l("Opened Headset Tracking (3DoF) settings", "已打开头戴设备追踪设置（可切换 3DoF）")
                        else l("Unable to open Headset Tracking settings", "无法打开头戴设备追踪设置"),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }

        LaunchedEffect(mediaTick) {
            while (true) {
                systemStatus = readSystemStatus(container)
                delay(2000L)
            }
        }

        val shizuku by container.shizuku.status.collectAsState()
        val bridge = remember(shizuku.connected) {
            if (shizuku.connected) QuestPanelBridge(container.shizuku, taskId) else null
        }
        val closing = remember { mutableSetOf<String>() }
        var revision by remember { mutableIntStateOf(0) }
        fun refresh() { revision++ }

        LaunchedEffect(config.showWindowSwitcher, showNotificationDrawer, bridge, revision) {
            if (!config.showWindowSwitcher || showNotificationDrawer) {
                windows = emptyList()
                loading = false
                return@LaunchedEffect
            }
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var first = true
                while (true) {
                    val started = android.os.SystemClock.elapsedRealtime()
                    val before = revision
                    loading = first
                    try {
                        val result = panels(bridge, windows, first)
                        // A snapshot requested before a close must never restore that card.
                        if (before == revision) {
                            val visible = result.filterNot { it.key in closing }
                            if (com.omniquest.app.BuildConfig.DEBUG && (first || windows.size != visible.size)) {
                                val elapsed = android.os.SystemClock.elapsedRealtime() - started
                                android.util.Log.d("QuestPanels", "Read ${visible.size} windows in ${elapsed}ms, previews=${visible.count { it.shot != null }}")
                            }
                            windows = visible
                            message = ""
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        message = l("Check local ADB or Shizuku", "请检查本机 ADB 或 Shizuku 连接")
                    } finally {
                        loading = false
                    }
                    first = false
                    val interval = if (bridge != null && message.isEmpty()) 900L else 3000L
                    delay((interval - (android.os.SystemClock.elapsedRealtime() - started)).coerceAtLeast(400L))
                }
            }
        }

        fun closePanel(panel: Panel) {
            if (!closing.add(panel.key)) return
            val started = android.os.SystemClock.elapsedRealtime()
            windows = windows.filterNot { it.key == panel.key }
            message = ""
            scope.launch {
                try {
                    val ok = withContext(Dispatchers.IO) {
                        val direct = bridge?.let {
                            runCatching { it.close(panel.key) }.onFailure { error ->
                                android.util.Log.w("QuestPanels", "Using shell fallback for close", error)
                            }.getOrNull()
                        }
                        direct ?: (query(panel.key).trim() == "REMOVED")
                    }
                    if (!ok) error("removeTask rejected")
                    if (com.omniquest.app.BuildConfig.DEBUG) {
                        val elapsed = android.os.SystemClock.elapsedRealtime() - started
                        android.util.Log.d("QuestPanels", "Close returned in ${elapsed}ms")
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    Toast.makeText(this@ControlCenterWindow, l("Could not close this window", "未能关闭该窗口"),
                        Toast.LENGTH_SHORT).show()
                } finally {
                    closing.remove(panel.key)
                    refresh()
                }
            }
        }

        fun closeAllPanels() {
            val targets = windows.filter { closing.add(it.key) }
            if (targets.isEmpty()) return
            windows = emptyList()
            message = ""
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        targets.forEach { panel ->
                            runCatching {
                                val direct = bridge?.close(panel.key)
                                if (direct != true) query(panel.key)
                            }
                        }
                    }
                } finally {
                    targets.forEach { closing.remove(it.key) }
                    refresh()
                }
            }
        }

        LifecycleResumeEffect(Unit) {
            systemStatus = readSystemStatus(container)
            notifGranted = ControlCenterNotificationService.isPermissionGranted(this@ControlCenterWindow)
            ControlCenterNotificationService.refresh()
            container.appVolume.refreshAllOnce()
            onPauseOrDispose { }
        }

        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 14.dp)) {
            val cardCount = if (config.showVolumePanel) 3 else 2
            val cardHeight = (maxHeight * 0.48f).coerceIn(308.dp, 344.dp)
            val cardWidth = minOf(ControlCardWidth, (maxWidth - ControlCardGap * (cardCount - 1)) / cardCount)

            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 顶部：通知详情浮层（展开时优先展示）或多任务窗口预览区
                if (showNotificationDrawer) {
                    NotificationDrawerPanel(
                        l = l,
                        notifications = notifications,
                        granted = notifGranted,
                        appInfoCache = appInfoCache,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        onResolveApp = ::resolveAppInfo,
                        onGrantViaAdb = {
                            scope.launch {
                                ControlCenterNotificationService.grantViaPrivilegedShell(this@ControlCenterWindow)
                                    .onSuccess {
                                        notifGranted = ControlCenterNotificationService.isPermissionGranted(this@ControlCenterWindow)
                                        ControlCenterNotificationService.refresh()
                                        Toast.makeText(
                                            this@ControlCenterWindow,
                                            if (notifGranted) l("Notification access granted", "通知读取权限已开启") else l("Permission command sent", "已发送授权命令"),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                    .onFailure {
                                        openControlCenterSettings()
                                    }
                            }
                        },
                        onOpenSettings = ::openControlCenterSettings,
                        onClose = { showNotificationDrawer = false },
                    )
                } else if (config.showWindowSwitcher) {
                    BoxWithConstraints(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        val headerReserve = 42.dp
                        val previewHeight = minOf(196.dp, (maxHeight - headerReserve).coerceAtLeast(116.dp))
                        val maxTileWidth = minOf(320.dp, (maxWidth - 28.dp).coerceAtLeast(160.dp))
                        if (windows.isNotEmpty()) {
                            val windowsScroll = rememberScrollState()
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = l("Open Windows (${windows.size})", "运行中窗口 (${windows.size})"),
                                        color = Color.White.copy(alpha = 0.88f),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(tokens.panelBaseColor.copy(alpha = 0.92f))
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                    Row(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(Color(0xD93A1E1E))
                                            .clickable(role = Role.Button, onClick = ::closeAllPanels)
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteSweep,
                                            contentDescription = null,
                                            tint = Color(0xFFFF6961),
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Text(
                                            text = l("Close All", "关闭全部"),
                                            color = Color(0xFFFF8A80),
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(windowsScroll)
                                        .padding(horizontal = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    windows.forEach { panel ->
                                        key(panel.key) {
                                            val shotRatio = panel.shot?.let { bmp ->
                                                if (bmp.height > 0) bmp.width.toFloat() / bmp.height.toFloat() else null
                                            } ?: (16f / 10f)
                                            val safeRatio = shotRatio.coerceIn(0.42f, 2.0f)
                                            val tileWidth = (previewHeight * safeRatio).coerceIn(92.dp, maxTileWidth)
                                            WindowPreviewTile(
                                                panel = panel,
                                                width = tileWidth,
                                                height = previewHeight,
                                                closeLabel = l("Close ", "关闭") + panel.title,
                                                onClose = { closePanel(panel) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }

                if (message.isNotEmpty() && config.showWindowSwitcher && !showNotificationDrawer) {
                    Text(
                        text = message,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color(0xD91A1B20))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        color = Color.White.copy(alpha = 0.90f),
                        fontSize = 13.sp,
                    )
                }

                // 下方磨砂玻璃控制面板（左：时钟状态+媒体+通知；中：快捷开关+自定义快捷项+总音量；右：独立应用音量）
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(ControlCardGap),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ClockAndMediaCard(
                            l = l,
                            status = systemStatus,
                            showNotifications = config.showNotifications,
                            notifGranted = notifGranted,
                            notifications = notifications,
                            appInfoCache = appInfoCache,
                            modifier = Modifier.size(cardWidth, cardHeight),
                            onMediaAction = { code ->
                                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                                scope.launch {
                                    delay(200L)
                                    mediaTick++
                                }
                            },
                            onClickNotifications = {
                                showNotificationDrawer = !showNotificationDrawer
                                ControlCenterNotificationService.refresh()
                            },
                        )
                        QuickControlsCard(
                            l = l,
                            status = systemStatus,
                            tracking3dofActive = tracking3dofActive,
                            actions = config.enabledActions,
                            recording = recording,
                            casting = webCastState.running || webCastState.starting,
                            modifier = Modifier.size(cardWidth, cardHeight),
                            onToggleTracking = ::openHeadsetTrackingSettings,
                            onExecuteAction = { action ->
                                executeQuickAction(l, action, scope)
                            },
                        )
                        if (config.showVolumePanel) {
                            PerAppVolumeCard(
                                l = l,
                                appVolume = container.appVolume,
                                modifier = Modifier.size(cardWidth, cardHeight),
                            )
                        }
                    }

                    // 底部独立圆形关闭按钮（跟随环境取色不透明玻璃底，默认无边框与高光）
                    QuestSymbolButton(
                        onClick = ::finishAndRemoveTask,
                        size = QuestSymbolButtonSize.Regular,
                        contentDescription = l("Dismiss", "收起控制中心"),
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(tokens.panelBaseColor.copy(alpha = 1f))
                            .then(
                                if (tokens.glassSpecularHighlight) {
                                    Modifier.border(1.dp, spatialRimBrush(0.9f), CircleShape)
                                } else {
                                    Modifier
                                }
                            ),
                    ) { iconTint ->
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }

    private fun executeQuickAction(
        l: HomeLanguage,
        action: ControlCenterQuickAction,
        scope: kotlinx.coroutines.CoroutineScope,
    ) {
        fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        fun open(intent: Intent) {
            runCatching { startActivity(intent) }.onFailure { toast(l("Unavailable", "此功能暂不可用")) }
        }
        when (action) {
            ControlCenterQuickAction.SCREEN_RECORD -> {
                scope.launch {
                    ControlCenterCaptureManager.toggleRecording(this@ControlCenterWindow)
                        .onSuccess { toast(it) }
                        .onFailure { toast(l("Check Shizuku/ADB for recording", "请先连接 Shizuku 或本地 ADB 后再录屏")) }
                }
            }
            ControlCenterQuickAction.SCREENSHOT -> {
                scope.launch {
                    ControlCenterCaptureManager.takeScreenshot(this@ControlCenterWindow)
                        .onSuccess { toast(l("Saved: ", "截图已保存：") + it.substringAfterLast('/')) }
                        .onFailure { toast(l("Check Shizuku/ADB for screenshot", "请先连接 Shizuku 或本地 ADB 后再截图")) }
                }
            }
            ControlCenterQuickAction.SCREEN_CAST -> openToolWindow(this, "phonecast")
            ControlCenterQuickAction.APP_LAUNCHER -> open(
                Intent(this, HomeScreenWindow::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
            ControlCenterQuickAction.TOOLS -> HomeScreenWindow.openTools(this)
            ControlCenterQuickAction.OMNIQUEST -> open(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
            ControlCenterQuickAction.APP_VOLUME -> openToolWindow(this, "appvolume")
            ControlCenterQuickAction.PERF_HUD -> {
                hudVisible = !hudVisible
                SpatialOverlayService.request(
                    this,
                    if (hudVisible) SpatialOverlayService.ACTION_SHOW_HUD else SpatialOverlayService.ACTION_HIDE_HUD,
                )
                toast(if (hudVisible) l("Performance HUD shown", "已开启性能监控 HUD") else l("Performance HUD hidden", "已关闭性能监控 HUD"))
            }
            ControlCenterQuickAction.LAUNCHER_SETTINGS -> open(
                Intent(this, HomeMenuSettingsWindow::class.java)
                    .setData(Uri.parse("omniquest://home/settings"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
            )
            ControlCenterQuickAction.CONTROL_CENTER_SETTINGS -> openControlCenterSettings()
        }
    }

    @Composable
    private fun ClockAndMediaCard(
        l: HomeLanguage,
        status: SystemQuickStatus,
        showNotifications: Boolean,
        notifGranted: Boolean,
        notifications: List<ControlCenterNotificationItem>,
        appInfoCache: MutableMap<String, Pair<String, ImageBitmap?>>,
        modifier: Modifier = Modifier,
        onMediaAction: (Int) -> Unit,
        onClickNotifications: () -> Unit,
    ) {
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(Unit) {
            while (true) {
                now = System.currentTimeMillis()
                delay(5000L)
            }
        }

        val dateText = remember(now, l) {
            SimpleDateFormat(
                l("EEE MMM d", "M月d日 EEE"),
                if (l == HomeLanguage.ZH) Locale.CHINA else Locale.US,
            ).format(Date(now))
        }
        val timeText = remember(now) {
            SimpleDateFormat("H:mm", Locale.US).format(Date(now))
        }

        ControlGlassSurface(radius = ControlCardRadius, modifier = modifier) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // 顶部：日期 + 大时钟 + 完整状态栏徽章
                Column(
                    modifier = Modifier.padding(top = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = dateText,
                        color = Color.White.copy(alpha = 0.80f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = timeText,
                        style = TextStyle(
                            fontSize = 56.sp,
                            lineHeight = 60.sp,
                            fontWeight = FontWeight.Normal,
                            letterSpacing = (-2.0).sp,
                            fontFeatureSettings = "tnum",
                            color = Color.White.copy(alpha = 0.96f),
                        ),
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        status.batteryPercent?.let { percent ->
                            VisionBatteryBadge(percent = percent, charging = status.charging)
                        }
                        Icon(
                            imageVector = if (status.wifiConnected) Icons.Rounded.Wifi else Icons.Rounded.WifiOff,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = if (status.wifiConnected) 0.88f else 0.38f),
                            modifier = Modifier.size(14.dp),
                        )
                        if (status.bluetoothEnabled) {
                            Icon(
                                imageVector = Icons.Rounded.Bluetooth,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.84f),
                                modifier = Modifier.size(13.dp),
                            )
                        }
                        if (status.vpnActive) {
                            Box(
                                modifier = Modifier
                                    .clip(SmoothRoundedCornerShape(4.dp))
                                    .background(Color.White.copy(alpha = 0.16f))
                                    .border(0.6.dp, Color.White.copy(alpha = 0.45f), SmoothRoundedCornerShape(4.dp))
                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "VPN",
                                    color = Color.White.copy(alpha = 0.94f),
                                    fontSize = 8.sp,
                                    lineHeight = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.3.sp,
                                )
                            }
                        }
                        if (status.shellConnected) {
                            Box(
                                modifier = Modifier
                                    .size(width = 16.dp, height = 12.dp)
                                    .clip(CircleShape)
                                    .background(VisionGreen.copy(alpha = 0.90f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Link,
                                    contentDescription = null,
                                    tint = Color(0xFF0A1F0F),
                                    modifier = Modifier.size(9.dp),
                                )
                            }
                        }
                    }
                }

                // 中部媒体控制 + 底部系统通知胶囊
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    RecessedModule(
                        modifier = Modifier.fillMaxWidth(),
                        radius = ControlInnerRadius,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(SmoothRoundedCornerShape(10.dp))
                                        .background(
                                            Brush.linearGradient(
                                                if (status.musicActive) {
                                                    listOf(Color(0xFF4B8BFF), Color(0xFF234078))
                                                } else {
                                                    listOf(Color(0x4DFFFFFF), Color(0x1EFFFFFF))
                                                }
                                            )
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MusicNote,
                                        contentDescription = null,
                                        tint = Color.White.copy(alpha = 0.94f),
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = if (status.musicActive) l("Now Playing", "正在播放") else l("Not Playing", "未在播放"),
                                        color = Color.White.copy(alpha = 0.95f),
                                        style = TextStyle(
                                            fontSize = 13.5.sp,
                                            lineHeight = 16.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = if (status.musicActive) l("Audio active", "系统音频播放中") else l("Media Controls", "媒体控制"),
                                        color = Color.White.copy(alpha = 0.56f),
                                        style = TextStyle(
                                            fontSize = 11.5.sp,
                                            lineHeight = 14.sp,
                                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            QuestProgressBar(
                                progress = if (status.musicActive) 0.56f else 0.14f,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .alpha(if (status.musicActive) 0.95f else 0.45f),
                            )

                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    QuestSymbolButton(
                                        onClick = { onMediaAction(KeyEvent.KEYCODE_MEDIA_PREVIOUS) },
                                        size = QuestSymbolButtonSize.Small,
                                        showBackground = false,
                                        contentDescription = l("Previous", "上一首"),
                                    ) { tint ->
                                        Icon(Icons.Rounded.SkipPrevious, null, tint = tint, modifier = Modifier.size(20.dp))
                                    }
                                    QuestSymbolButton(
                                        onClick = { onMediaAction(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
                                        size = QuestSymbolButtonSize.Small,
                                        showBackground = false,
                                        contentDescription = l("Play or pause", "播放或暂停"),
                                    ) { tint ->
                                        Icon(
                                            if (status.musicActive) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                            null,
                                            tint = tint,
                                            modifier = Modifier.size(24.dp),
                                        )
                                    }
                                    QuestSymbolButton(
                                        onClick = { onMediaAction(KeyEvent.KEYCODE_MEDIA_NEXT) },
                                        size = QuestSymbolButtonSize.Small,
                                        showBackground = false,
                                        contentDescription = l("Next", "下一首"),
                                    ) { tint ->
                                        Icon(Icons.Rounded.SkipNext, null, tint = tint, modifier = Modifier.size(20.dp))
                                    }
                                }
                                Icon(
                                    imageVector = Icons.Rounded.GraphicEq,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = if (status.musicActive) 0.72f else 0.36f),
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .size(15.dp),
                                )
                            }
                        }
                    }

                    if (showNotifications) {
                        val notifIcons = remember(notifications) {
                            notifications.map { it.packageName }.distinct().take(3).mapNotNull { pkg ->
                                appInfoCache.getOrPut(pkg) { resolveAppInfo(pkg) }.second
                            }
                        }
                        RecessedModule(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp),
                            radius = 22.dp,
                            onClick = onClickNotifications,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (notifIcons.isNotEmpty()) {
                                    Box(
                                        modifier = Modifier.width((22 + (notifIcons.size - 1) * 11).dp),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        notifIcons.forEachIndexed { idx, bmp ->
                                            Image(
                                                bitmap = bmp,
                                                contentDescription = null,
                                                modifier = Modifier
                                                    .offset(x = (idx * 11).dp)
                                                    .size(22.dp)
                                                    .clip(CircleShape)
                                                    .border(1.dp, Color.Black.copy(alpha = 0.35f), CircleShape),
                                                contentScale = ContentScale.Crop,
                                            )
                                        }
                                    }
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(if (notifGranted) VisionBlue.copy(alpha = 0.32f) else Color.White.copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Notifications,
                                            contentDescription = null,
                                            tint = Color.White.copy(alpha = 0.92f),
                                            modifier = Modifier.size(13.dp),
                                        )
                                    }
                                }
                                Text(
                                    text = when {
                                        !notifGranted -> l("Enable Notifications", "开启通知读取")
                                        notifications.isEmpty() -> l("No Notifications", "暂无通知")
                                        else -> l("${notifications.size} Notifications", "${notifications.size} 条通知")
                                    },
                                    modifier = Modifier.weight(1f),
                                    color = Color.White.copy(alpha = 0.92f),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.50f),
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun QuickControlsCard(
        l: HomeLanguage,
        status: SystemQuickStatus,
        tracking3dofActive: Boolean,
        actions: List<ControlCenterQuickAction>,
        recording: Boolean,
        casting: Boolean,
        modifier: Modifier = Modifier,
        onToggleTracking: () -> Unit,
        onExecuteAction: (ControlCenterQuickAction) -> Unit,
    ) {
        val stream = AudioManager.STREAM_MUSIC
        val maxVolume = audio.getStreamMaxVolume(stream).coerceAtLeast(1)
        var volume by remember { mutableFloatStateOf(audio.getStreamVolume(stream).toFloat()) }

        LaunchedEffect(Unit) {
            while (true) {
                volume = audio.getStreamVolume(stream).toFloat()
                delay(1500L)
            }
        }

        fun open(intent: Intent) {
            runCatching { startActivity(intent) }.onFailure {
                Toast.makeText(this, l("Unavailable", "此功能暂不可用"), Toast.LENGTH_SHORT).show()
            }
        }

        ControlGlassSurface(radius = ControlCardRadius, modifier = modifier) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    QuickToggleSymbol(
                        icon = Icons.Rounded.Wifi,
                        contentDescription = "Wi-Fi",
                        active = status.wifiConnected,
                        onClick = { open(Intent(Settings.ACTION_WIFI_SETTINGS)) },
                    )
                    QuickToggleSymbol(
                        icon = Icons.Rounded.Bluetooth,
                        contentDescription = l("Bluetooth", "蓝牙"),
                        active = status.bluetoothEnabled,
                        onClick = { open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                    )
                    QuickToggleSymbol(
                        icon = Icons.Rounded.Settings,
                        contentDescription = l("Control Center Settings", "控制中心设置"),
                        active = false,
                        onClick = ::openControlCenterSettings,
                    )
                    QuickToggleSymbol(
                        icon = Icons.Rounded.ExploreOff,
                        contentDescription = l("Headset Tracking (3DoF)", "关闭追踪（3DoF 模式）"),
                        active = tracking3dofActive,
                        onClick = onToggleTracking,
                    )
                }

                // 中部自定义快捷选项列表（支持滚动，录屏中呈 visionOS 红色高亮）
                val actionScroll = rememberScrollState()
                RecessedModule(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    radius = ControlInnerRadius,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        val effectiveActions = if (actions.isEmpty()) {
                            listOf(ControlCenterQuickAction.CONTROL_CENTER_SETTINGS)
                        } else {
                            actions
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(actionScroll)
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalArrangement = if (effectiveActions.size <= 4) {
                                Arrangement.SpaceEvenly
                            } else {
                                Arrangement.spacedBy(2.dp)
                            },
                        ) {
                            effectiveActions.forEach { action ->
                                val isRecordingItem = action == ControlCenterQuickAction.SCREEN_RECORD && recording
                                val isCastingItem = action == ControlCenterQuickAction.SCREEN_CAST && casting
                                val accentBg = when {
                                    isRecordingItem -> VisionRed
                                    isCastingItem -> VisionBlue
                                    else -> null
                                }
                                val displayLabel = when {
                                    isRecordingItem -> l("Stop Recording", "停止录屏")
                                    else -> l(action.labelEn, action.labelZh)
                                }
                                ControlShortcutRow(
                                    icon = action.icon,
                                    label = displayLabel,
                                    accentBackground = accentBg,
                                    onClick = { onExecuteAction(action) },
                                )
                            }
                        }
                        OmniMenuScrollIndicator(
                            scrollState = actionScroll,
                            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 2.dp),
                        )
                    }
                }

                QuestSlider(
                    value = volume,
                    onValueChange = { next ->
                        volume = next
                        audio.setStreamVolume(stream, next.toInt(), 0)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    valueRange = 0f..maxVolume.toFloat(),
                    size = QuestSliderSize.Large,
                    glyph = {
                        Icon(
                            imageVector = if (volume <= 0.01f) {
                                Icons.AutoMirrored.Rounded.VolumeOff
                            } else {
                                Icons.AutoMirrored.Rounded.VolumeUp
                            },
                            contentDescription = l("Volume", "音量"),
                            tint = Color.White.copy(alpha = 0.92f),
                            modifier = Modifier.size(19.dp),
                        )
                    },
                )
            }
        }
    }

    @Composable
    private fun PerAppVolumeCard(
        l: HomeLanguage,
        appVolume: AppVolumeController,
        modifier: Modifier = Modifier,
    ) {
        val effectiveMap by appVolume.effectiveVolumes.collectAsState()
        val activePlayers by appVolume.activePlayers.collectAsState()
        val config by appVolume.config.collectAsState()
        val appInfoCache = remember { mutableMapOf<String, Pair<String, ImageBitmap?>>() }

        val appRows = remember(effectiveMap, activePlayers, config) {
            val activePkgs = activePlayers.map { it.packageName }.distinct()
            val pinnedPkgs = config.profiles.values
                .filter { it.pinned }
                .sortedBy { it.pinOrder }
                .map { it.packageName }
            val orderedPkgs = (activePkgs + pinnedPkgs).distinct()
            orderedPkgs.map { pkg ->
                val eff = effectiveMap[pkg] ?: appVolume.resolveEffectiveVolume(pkg)
                val (label, icon) = appInfoCache.getOrPut(pkg) { resolveAppInfo(pkg) }
                AppVolumeRowModel(
                    packageName = pkg,
                    label = label,
                    icon = icon,
                    volumePercent = eff.displayVolume,
                    muted = eff.effectiveMuted,
                    isPlaying = eff.isPlaying,
                )
            }
        }

        val notifMax = audio.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION).coerceAtLeast(1)
        val callMax = audio.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL).coerceAtLeast(1)
        var notifVol by remember { mutableFloatStateOf(audio.getStreamVolume(AudioManager.STREAM_NOTIFICATION).toFloat()) }
        var callVol by remember { mutableFloatStateOf(audio.getStreamVolume(AudioManager.STREAM_VOICE_CALL).toFloat()) }
        LaunchedEffect(Unit) {
            while (true) {
                notifVol = audio.getStreamVolume(AudioManager.STREAM_NOTIFICATION).toFloat()
                callVol = audio.getStreamVolume(AudioManager.STREAM_VOICE_CALL).toFloat()
                delay(2000L)
            }
        }

        ControlGlassSurface(radius = ControlCardRadius, modifier = modifier) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.90f),
                            modifier = Modifier.size(17.dp),
                        )
                        Text(
                            text = l("App Volume", "独立音量"),
                            color = Color.White.copy(alpha = 0.95f),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    QuestSymbolButton(
                        onClick = { openToolWindow(this@ControlCenterWindow, "appvolume") },
                        size = QuestSymbolButtonSize.Small,
                        contentDescription = l("Open App Volume", "打开应用音量"),
                    ) { iconTint ->
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }

                val scroll = rememberScrollState()
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(scroll),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (appRows.isNotEmpty()) {
                            appRows.forEach { row ->
                                key(row.packageName) {
                                    AppVolumeSliderTile(
                                        row = row,
                                        muteDesc = l("Mute ", "静音") + row.label,
                                        onVolumeChange = { pct ->
                                            appVolume.setAppVolume(row.packageName, row.label, pct)
                                        },
                                        onToggleMute = {
                                            appVolume.toggleAppMute(row.packageName, row.label)
                                        },
                                    )
                                }
                            }
                        } else {
                            StreamVolumeSliderTile(
                                icon = Icons.Rounded.Notifications,
                                label = l("Notifications", "通知音量"),
                                value = notifVol,
                                max = notifMax,
                                onValueChange = { next ->
                                    notifVol = next
                                    audio.setStreamVolume(AudioManager.STREAM_NOTIFICATION, next.toInt(), 0)
                                },
                            )
                            StreamVolumeSliderTile(
                                icon = Icons.Rounded.Call,
                                label = l("Voice & Call", "语音通话"),
                                value = callVol,
                                max = callMax,
                                onValueChange = { next ->
                                    callVol = next
                                    audio.setStreamVolume(AudioManager.STREAM_VOICE_CALL, next.toInt(), 0)
                                },
                            )
                            RecessedModule(
                                modifier = Modifier.fillMaxWidth(),
                                radius = 16.dp,
                                onClick = { openToolWindow(this@ControlCenterWindow, "appvolume") },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = l("No playing apps · Manage", "暂无发声应用 · 点击管理"),
                                        modifier = Modifier.weight(1f),
                                        color = Color.White.copy(alpha = 0.62f),
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.ChevronRight,
                                        contentDescription = null,
                                        tint = Color.White.copy(alpha = 0.45f),
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }
                    OmniMenuScrollIndicator(
                        scrollState = scroll,
                        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun NotificationDrawerPanel(
    l: HomeLanguage,
    notifications: List<ControlCenterNotificationItem>,
    granted: Boolean,
    appInfoCache: MutableMap<String, Pair<String, ImageBitmap?>>,
    modifier: Modifier = Modifier,
    onResolveApp: (String) -> Pair<String, ImageBitmap?>,
    onGrantViaAdb: () -> Unit,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
) {
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.US) }
    ControlGlassSurface(radius = 28.dp, modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Notifications, null, tint = Color.White.copy(alpha = 0.90f), modifier = Modifier.size(18.dp))
                    Text(
                        text = l("Notifications (${notifications.size})", "系统通知（${notifications.size}）"),
                        color = Color.White.copy(alpha = 0.96f),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (granted && notifications.any { it.clearable }) {
                        QuestSymbolButton(
                            onClick = { ControlCenterNotificationService.dismissAll() },
                            size = QuestSymbolButtonSize.Small,
                            contentDescription = l("Clear all", "清空通知"),
                        ) { iconTint ->
                            Icon(Icons.Rounded.DeleteSweep, null, tint = iconTint, modifier = Modifier.size(16.dp))
                        }
                    }
                    QuestSymbolButton(
                        onClick = onOpenSettings,
                        size = QuestSymbolButtonSize.Small,
                        contentDescription = l("Control Center Settings", "控制中心设置"),
                    ) { iconTint ->
                        Icon(Icons.Rounded.Settings, null, tint = iconTint, modifier = Modifier.size(15.dp))
                    }
                    QuestSymbolButton(
                        onClick = onClose,
                        size = QuestSymbolButtonSize.Small,
                        contentDescription = l("Close", "关闭"),
                    ) { iconTint ->
                        Icon(Icons.Rounded.Close, null, tint = iconTint, modifier = Modifier.size(15.dp))
                    }
                }
            }

            if (!granted) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RecessedModule(radius = 18.dp, onClick = onGrantViaAdb) {
                            Text(
                                text = l("Grant via Shizuku / ADB", "通过 Shizuku / ADB 一键授权通知读取"),
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                color = Color.White.copy(alpha = 0.95f),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        RecessedModule(radius = 18.dp, onClick = onOpenSettings) {
                            Text(
                                text = l("Open Settings", "前往控制中心设置"),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                color = Color.White.copy(alpha = 0.80f),
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
            } else if (notifications.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = l("No active notifications", "当前没有未读通知"),
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 13.5.sp,
                    )
                }
            } else {
                val scroll = rememberScrollState()
                Box(Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(scroll),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        notifications.forEach { item ->
                            key(item.key) {
                                val (appLabel, appIcon) = appInfoCache.getOrPut(item.packageName) {
                                    onResolveApp(item.packageName)
                                }
                                RecessedModule(modifier = Modifier.fillMaxWidth(), radius = 16.dp) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        if (appIcon != null) {
                                            Image(
                                                bitmap = appIcon,
                                                contentDescription = null,
                                                modifier = Modifier.size(26.dp).clip(CircleShape),
                                                contentScale = ContentScale.Crop,
                                            )
                                        } else {
                                            Icon(Icons.Rounded.Notifications, null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(22.dp))
                                        }
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = "${item.title} · $appLabel",
                                                    modifier = Modifier.weight(1f),
                                                    color = Color.White.copy(alpha = 0.95f),
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = timeFmt.format(Date(item.postTime)),
                                                    color = Color.White.copy(alpha = 0.50f),
                                                    fontSize = 11.sp,
                                                )
                                            }
                                            if (item.text.isNotBlank()) {
                                                Text(
                                                    text = item.text,
                                                    color = Color.White.copy(alpha = 0.72f),
                                                    fontSize = 12.sp,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        if (item.clearable) {
                                            QuestSymbolButton(
                                                onClick = { ControlCenterNotificationService.dismiss(item.key) },
                                                size = QuestSymbolButtonSize.Mini,
                                                showBackground = false,
                                                contentDescription = l("Dismiss notification", "清除通知"),
                                            ) { iconTint ->
                                                Icon(Icons.Rounded.Close, null, tint = iconTint, modifier = Modifier.size(13.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    OmniMenuScrollIndicator(
                        scrollState = scroll,
                        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AppVolumeSliderTile(
    row: AppVolumeRowModel,
    muteDesc: String,
    onVolumeChange: (Int) -> Unit,
    onToggleMute: () -> Unit,
) {
    var localVol by remember(row.packageName) { mutableFloatStateOf(row.volumePercent.toFloat()) }
    LaunchedEffect(row.volumePercent, row.muted) {
        localVol = row.volumePercent.toFloat()
    }
    RecessedModule(modifier = Modifier.fillMaxWidth(), radius = 16.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (row.icon != null) {
                    Image(
                        bitmap = row.icon,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp).clip(CircleShape),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = row.label,
                    modifier = Modifier.weight(1f),
                    color = Color.White.copy(alpha = 0.94f),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${localVol.toInt()}%",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 11.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
                QuestSymbolButton(
                    onClick = onToggleMute,
                    size = QuestSymbolButtonSize.Mini,
                    showBackground = false,
                    contentDescription = muteDesc,
                ) { tint ->
                    Icon(
                        imageVector = if (row.muted || localVol <= 0.5f) {
                            Icons.AutoMirrored.Rounded.VolumeOff
                        } else {
                            Icons.AutoMirrored.Rounded.VolumeUp
                        },
                        contentDescription = null,
                        tint = if (row.muted) Color(0xFFFF6961) else tint,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            QuestSlider(
                value = localVol,
                onValueChange = { next ->
                    localVol = next
                    onVolumeChange(next.toInt())
                },
                modifier = Modifier.fillMaxWidth(),
                valueRange = 0f..100f,
                size = QuestSliderSize.Regular,
            )
        }
    }
}

@Composable
private fun StreamVolumeSliderTile(
    icon: ImageVector,
    label: String,
    value: Float,
    max: Int,
    onValueChange: (Float) -> Unit,
) {
    val pct = ((value / max.coerceAtLeast(1)) * 100f).toInt().coerceIn(0, 100)
    RecessedModule(modifier = Modifier.fillMaxWidth(), radius = 16.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.88f),
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = label,
                    modifier = Modifier.weight(1f),
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "$pct%",
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 11.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            QuestSlider(
                value = value.coerceIn(0f, max.toFloat()),
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth(),
                valueRange = 0f..max.toFloat(),
                size = QuestSliderSize.Regular,
            )
        }
    }
}

@Composable
private fun QuickToggleSymbol(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (active) VisionBlue else Color.Black.copy(alpha = 0.24f),
        animationSpec = tween(160),
        label = "quickToggleSymbolBg",
    )
    QuestSymbolButton(
        onClick = onClick,
        size = QuestSymbolButtonSize.Regular,
        enabled = enabled,
        showBackground = !active,
        contentDescription = contentDescription,
        modifier = Modifier
            .clip(CircleShape)
            .background(bg),
    ) { iconTint ->
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (active) Color.White else iconTint,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun VisionBatteryBadge(percent: Int, charging: Boolean) {
    val fillColor = when {
        charging -> VisionGreen
        percent <= 20 -> Color(0xFFFF5A52)
        else -> Color.White.copy(alpha = 0.88f)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(
            modifier = Modifier
                .width(26.dp)
                .height(13.dp)
                .clip(SmoothRoundedCornerShape(4.dp))
                .background(fillColor),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "$percent",
                color = Color(0xFF1C1C1E),
                fontSize = 8.5.sp,
                lineHeight = 9.sp,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
        Box(
            modifier = Modifier
                .width(2.dp)
                .height(5.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.55f)),
        )
    }
}

@Composable
private fun ControlGlassSurface(
    radius: Dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val tokens = LocalSpatialTokens.current
    val shape = SmoothRoundedCornerShape(radius)
    // 使用高不透明环境玻璃底色（tokens.panelBaseColor，对齐 floatingColor 94% 实感与环境取色），
    // 防止透出未模糊的 XR 背景，且默认无边框与高光。
    Box(
        modifier = modifier
            .clip(shape)
            .background(tokens.panelBaseColor.copy(alpha = 1f))
            .then(
                if (tokens.glassSpecularHighlight) {
                    Modifier.border(1.dp, spatialRimBrush(0.9f), shape)
                } else {
                    Modifier
                }
            ),
        content = content,
    )
}

@Composable
private fun RecessedModule(
    modifier: Modifier = Modifier,
    radius: Dp = ControlInnerRadius,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = SmoothRoundedCornerShape(radius)
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val bg by animateColorAsState(
        targetValue = when {
            onClick != null && pressed -> Color.Black.copy(alpha = 0.32f)
            onClick != null && hovered -> Color.White.copy(alpha = 0.08f)
            else -> Color.Black.copy(alpha = 0.22f)
        },
        animationSpec = tween(140),
        label = "recessedModuleBg",
    )
    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = source,
                        indication = null,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                }
            ),
        content = content,
    )
}

@Composable
private fun ControlShortcutRow(
    icon: ImageVector,
    label: String,
    accentBackground: Color? = null,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()
    val rowShape = SmoothRoundedCornerShape(13.dp)
    val bg by animateColorAsState(
        targetValue = when {
            accentBackground != null && pressed -> accentBackground.copy(alpha = 0.82f)
            accentBackground != null -> accentBackground
            pressed -> Color.White.copy(alpha = 0.18f)
            hovered || focused -> Color.White.copy(alpha = 0.10f)
            else -> Color.Transparent
        },
        animationSpec = tween(140),
        label = "shortcutRowBg",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(rowShape)
            .background(bg)
            .hoverable(source)
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White.copy(alpha = if (accentBackground != null) 0.98f else 0.90f),
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            color = Color.White.copy(alpha = if (accentBackground != null) 0.98f else 0.94f),
            fontSize = 13.5.sp,
            fontWeight = if (accentBackground != null) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun WindowPreviewTile(
    panel: Panel,
    width: Dp,
    height: Dp,
    closeLabel: String,
    onClose: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        targetValue = if (hovered) 1.02f else 1f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
        label = "windowPreviewScale",
    )
    val shape = SmoothRoundedCornerShape(20.dp)

    Box(
        modifier = Modifier
            .size(width, height)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(Color(0xE614151A))
            .hoverable(source),
    ) {
        panel.shot?.let {
            Image(
                bitmap = it,
                contentDescription = panel.title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High,
            )
        } ?: panel.icon?.let {
            Image(
                bitmap = it,
                contentDescription = panel.title,
                modifier = Modifier
                    .size(54.dp)
                    .align(Alignment.Center)
                    .clip(SmoothRoundedCornerShape(14.dp)),
            )
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.84f))))
                .padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            panel.icon?.let {
                Image(
                    bitmap = it,
                    contentDescription = null,
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape),
                )
            }
            Text(
                text = panel.title,
                modifier = Modifier.padding(start = 8.dp),
                color = Color.White.copy(alpha = 0.96f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        QuestSymbolButton(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.58f)),
            size = QuestSymbolButtonSize.Small,
            contentDescription = closeLabel,
        ) { iconTint ->
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
