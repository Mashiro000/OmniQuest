package com.omniquest.app.ui

import com.omniquest.core.model.cpuUsageLabel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import com.omniquest.core.designsystem.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.core.designsystem.CapabilityBadge
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialGlassSurface
import com.omniquest.core.designsystem.SpatialMetricTile
import com.omniquest.core.designsystem.SpatialSectionHeader
import com.omniquest.core.designsystem.StatusChip
import com.omniquest.core.model.AdbConnectionState
import com.omniquest.core.model.AlertSeverity

@Composable
fun DashboardScreen(
    vm: OmniQuestViewModel,
    onNavigate: (String) -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSpatialTokens.current
    val t by vm.telemetry.collectAsState()
    val settings by vm.settings.collectAsState()
    val capabilities by vm.capabilities.collectAsState()
    val apps by vm.apps.collectAsState()
    val info = vm.staticInfo

    var showRenameDialog by remember { mutableStateOf(false) }
    var renameInput by remember { mutableStateOf(settings.customDeviceName.ifBlank { info.customDeviceName }) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        // Hero Device Banner
        item {
            SpatialGlassSurface(elevated = true, padding = PaddingValues(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = settings.customDeviceName.ifBlank { info.questModel.displayName },
                                style = MaterialTheme.typography.displaySmall,
                                color = tokens.textPrimary
                            )
                            StatusChip(info.questModel.displayName, tokens.textSecondary)
                            StatusChip(
                                label = when (t.adbState) {
                                    AdbConnectionState.CONNECTED -> "ADB 已连接"
                                    AdbConnectionState.CONNECTING -> "ADB 连接中"
                                    AdbConnectionState.UNAUTHORIZED -> "等待授权"
                                    else -> "ADB 未连接"
                                },
                                color = if (t.adbState == AdbConnectionState.CONNECTED) tokens.accentGreen else tokens.accentAmber
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Horizon OS / Android ${info.androidVersion} (API ${info.sdkInt}) · Build ${info.firmwareBuild} · 运行时间 ${formatUptime(t.uptimeSeconds)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "当前前台：${t.foregroundAppLabel} · IP ${t.ipAddress.ifBlank { "离线" }} · ${t.wifiSsid}",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textTertiary
                        )
                        Spacer(Modifier.height(12.dp))
                        SpatialActionButton(
                            text = "工具",
                            icon = Icons.Rounded.Build,
                            accent = tokens.accentBlue,
                            onClick = { com.omniquest.app.homescreen.HomeScreenWindow.openTools(context) }
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SpatialActionButton(
                            text = "重命名",
                            icon = Icons.Rounded.Edit,
                            compact = true,
                            onClick = { showRenameDialog = true }
                        )
                        SpatialActionButton(
                            text = if (t.adbState == AdbConnectionState.CONNECTED) "断开 ADB" else "连接本地 ADB",
                            icon = Icons.Rounded.Terminal,
                            compact = true,
                            onClick = {
                                if (t.adbState == AdbConnectionState.CONNECTED) vm.disconnectAdb()
                                else vm.connectAdb()
                            }
                        )
                    }
                }
            }
        }

        // Anomaly Alerts
        if (t.alerts.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    t.alerts.forEach { alert ->
                        val c = when (alert.severity) {
                            AlertSeverity.CRITICAL -> tokens.accentRed
                            AlertSeverity.WARNING -> tokens.accentAmber
                            AlertSeverity.INFO -> tokens.textSecondary
                        }
                        SpatialGlassSurface(cornerRadius = 18.dp, padding = PaddingValues(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(alert.title, style = MaterialTheme.typography.titleSmall, color = c)
                                    Text(alert.detail, style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                                }
                                if (alert.id == "adb_off") {
                                    SpatialActionButton("立即连接", onClick = { vm.connectAdb() }, compact = true)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Primary Real-Time Hardware Metrics Grid (Row 1)
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SpatialMetricTile(
                    title = "头显电量",
                    value = "${t.batteryPercent}%",
                    subtitle = "${t.chargeSource} · ${"%.1f".format(t.batteryTempC)}°C" + (t.estimatedRemainingMinutes?.let { " · 约${it}分钟" } ?: ""),
                    accent = if (t.batteryPercent > 20) tokens.accentGreen else tokens.accentRed,
                    modifier = Modifier.weight(1f)
                )
                SpatialMetricTile(
                    title = "左右手柄电量",
                    value = "L ${t.leftController.batteryPercent?.let { "$it%" } ?: "--"} · R ${t.rightController.batteryPercent?.let { "$it%" } ?: "--"}",
                    subtitle = if (t.adbState == AdbConnectionState.CONNECTED) "追踪: ${t.leftController.trackingStatus}/${t.rightController.trackingStatus}" else "需连接本地 ADB 读取",
                    accent = tokens.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                SpatialMetricTile(
                    title = "CPU / GPU",
                    value = "${t.cpuUsageLabel} / ${t.gpuUsagePercent?.toInt()?.let { "$it%" } ?: "--"}",
                    subtitle = "${t.cpuFreqMhz}MHz · GPU ${t.gpuFreqMhz ?: "--"}MHz · L${t.cpuLevel ?: "动"}/L${t.gpuLevel ?: "动"}",
                    
                    modifier = Modifier.weight(1f)
                )
                SpatialMetricTile(
                    title = "刷新率 & 渲染",
                    value = "${t.currentRefreshRateHz.toInt()} Hz",
                    subtitle = if (t.renderWidth > 0) "${t.renderWidth}×${t.renderHeight}" else "原生 ${info.questModel.nativeEyeWidth}×${info.questModel.nativeEyeHeight}",
                    accent = tokens.textPrimary,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Row 2: RAM / Storage / Thermal / Network
        item {
            val ramPct = if (t.ramTotalBytes > 0) (t.ramUsedBytes * 100 / t.ramTotalBytes).toInt() else 0
            val storageFreeGb = (t.storageTotalBytes - t.storageUsedBytes).coerceAtLeast(0L) / (1024f * 1024f * 1024f)
            val storageTotalGb = t.storageTotalBytes / (1024f * 1024f * 1024f)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SpatialMetricTile(
                    title = "内存占用",
                    value = "$ramPct%",
                    subtitle = "${t.ramUsedBytes / (1024 * 1024)} / ${t.ramTotalBytes / (1024 * 1024)} MB",
                    modifier = Modifier.weight(1f)
                )
                SpatialMetricTile(
                    title = "内部存储剩余",
                    value = "${"%.1f".format(storageFreeGb)} GB",
                    subtitle = "共 ${"%.0f".format(storageTotalGb)} GB",
                    modifier = Modifier.weight(1f)
                )
                SpatialMetricTile(
                    title = "温控状态",
                    value = t.thermalStatusLabel,
                    subtitle = "SoC ${"%.1f".format(t.socTempC)}°C · 电池 ${"%.1f".format(t.batteryTempC)}°C",
                    accent = if (t.thermalStatusCode >= 2) tokens.accentAmber else tokens.accentGreen,
                    modifier = Modifier.weight(1f)
                )
                SpatialMetricTile(
                    title = "实时网络",
                    value = if (t.wifiConnected) "${t.linkSpeedMbps} Mbps" else "未连接",
                    subtitle = "↓${formatSpeed(t.rxBytesPerSec)} · ↑${formatSpeed(t.txBytesPerSec)}",
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Quick Actions
        item {
            SpatialGlassSurface(padding = PaddingValues(16.dp)) {
                SpatialSectionHeader("快捷操作", "常用空间系统任务一键直达")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SpatialActionButton("游戏画质优化", icon = Icons.Rounded.Tune, onClick = { onNavigate("optimizer") })
                    SpatialActionButton("快捷截图", icon = Icons.Rounded.CameraAlt, onClick = { vm.takeScreenshot() })
                    SpatialActionButton("清理后台", icon = Icons.Rounded.CleaningServices, onClick = {
                        vm.runAdbCommand("am kill-all", "QUICK") { vm.showNotice("已发送后台进程清理指令") }
                    })
                    SpatialActionButton("性能监控", icon = Icons.Rounded.Speed, onClick = { onNavigate("monitor") })
                    SpatialActionButton("恢复默认画质", icon = Icons.Rounded.RestartAlt, onClick = { vm.resetOptimization() })
                }
            }
        }

        // Recent Apps + Capability Matrix side by side
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                SpatialGlassSurface(modifier = Modifier.weight(1f), padding = PaddingValues(16.dp)) {
                    SpatialSectionHeader(
                        title = "最近使用的应用",
                        trailing = { SpatialActionButton("全部应用", compact = true, onClick = { onNavigate("apps") }) }
                    )
                    val recent = apps.filter { !it.isSystemApp && it.lastUsedMs > 0 }.sortedByDescending { it.lastUsedMs }.take(5)
                    if (recent.isEmpty()) {
                        Text("暂无最近记录（授予使用情况权限后自动统计）", style = MaterialTheme.typography.bodySmall, color = tokens.textTertiary)
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            recent.forEach { app ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(app.effectiveLabel, style = MaterialTheme.typography.titleSmall, color = tokens.textPrimary)
                                        Text("${app.displayType.label} · ${app.packageName}", style = MaterialTheme.typography.bodySmall, color = tokens.textTertiary)
                                    }
                                    SpatialActionButton("启动", compact = true, onClick = { vm.launchApp(app) })
                                }
                            }
                        }
                    }
                }

                SpatialGlassSurface(modifier = Modifier.weight(1f), padding = PaddingValues(16.dp)) {
                    SpatialSectionHeader("设备能力实时检测", "透明标注权限与系统边界")
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        capabilities.take(5).forEach { cap ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(cap.title, style = MaterialTheme.typography.titleSmall, color = tokens.textPrimary)
                                    Text(cap.reason, style = MaterialTheme.typography.bodySmall, color = tokens.textTertiary)
                                }
                                CapabilityBadge(cap.status)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showRenameDialog) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { showRenameDialog = false }) {
            dev.questui.QuestPrompt(
                title = "自定义设备名称",
                message = "修改在 OmniQuest 中显示的头显名称，并在 ADB 已连接时同步写入系统",
                containerColor = tokens.panelBaseColor,
                modifier = Modifier.widthIn(min = 320.dp, max = 400.dp)
            ) {
                dev.questui.QuestTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    label = "设备名称",
                    placeholder = "输入设备名称",
                    modifier = Modifier.fillMaxWidth()
                )
                dev.questui.QuestSeparator()
                Column(modifier = Modifier.fillMaxWidth()) {
                    dev.questui.QuestPromptAction(
                        label = "保存",
                        role = dev.questui.QuestPromptRole.PRIMARY,
                        onClick = {
                            vm.updateSettings { it.copy(customDeviceName = renameInput.trim()) }
                            if (t.adbState == AdbConnectionState.CONNECTED) {
                                vm.runAdbCommand("settings put global device_name '${renameInput.trim()}'", "DASHBOARD")
                            }
                            showRenameDialog = false
                        }
                    )
                    dev.questui.QuestPromptAction(
                        label = "取消",
                        role = dev.questui.QuestPromptRole.SECONDARY,
                        onClick = { showRenameDialog = false }
                    )
                }
            }
        }
    }
}

fun formatUptime(sec: Long): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    return "${h}小时${m}分"
}

fun formatSpeed(bytesPerSec: Long): String = when {
    bytesPerSec >= 1024 * 1024 -> "${"%.1f".format(bytesPerSec / (1024f * 1024f))} MB/s"
    bytesPerSec >= 1024 -> "${bytesPerSec / 1024} KB/s"
    else -> "$bytesPerSec B/s"
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "${"%.2f".format(bytes / (1024.0 * 1024 * 1024))} GB"
    bytes >= 1024L * 1024 -> "${"%.1f".format(bytes / (1024.0 * 1024))} MB"
    bytes >= 1024L -> "${bytes / 1024} KB"
    else -> "$bytes B"
}
