package com.omniquest.app.ui

import com.omniquest.app.nav.QuestNavState
import com.omniquest.app.canReadHeadsetCamera
import com.omniquest.app.supportsAmbientGlass
import com.omniquest.app.LocalAmbientGlassStatus
import com.omniquest.app.HEADSET_CAMERA_PERMISSION
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Palette
import com.omniquest.app.ime.launchKeyboardPreviewWindow
import com.omniquest.app.ime.openAndroidKeyboardSettings
import com.omniquest.app.ime.showSystemInputMethodPicker
import dev.questui.QuestImeLicensesButton
import dev.questui.QuestTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import com.omniquest.core.designsystem.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.omniquest.core.designsystem.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.core.designsystem.*
import com.omniquest.core.model.*
import java.util.UUID

@Composable
fun MonitorScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val t by vm.telemetry.collectAsState()
    val history by vm.telemetryHistory.collectAsState()
    val overlay by vm.overlayConfig.collectAsState()
    val usage by vm.usageSummary.collectAsState()
    var tab by remember { mutableIntStateOf(0) }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SpatialSegmentedPill(listOf("实时监控", "悬浮监控", "使用统计"), tab, { tab = it })
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            when (tab) {
                0 -> {
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SpatialMetricTile("CPU", "${t.cpuUsageLabel}", "${t.cpuFreqMhz} MHz", modifier = Modifier.weight(1f))
                            SpatialMetricTile("GPU", t.gpuUsagePercent?.let { "${it.toInt()}%" } ?: "--", "${t.gpuFreqMhz ?: "--"} MHz", modifier = Modifier.weight(1f))
                            SpatialMetricTile("内存", "${t.ramUsedBytes / 1048576} MB", "剩余 ${(t.ramTotalBytes - t.ramUsedBytes) / 1048576} MB", modifier = Modifier.weight(1f))
                            SpatialMetricTile("刷新率", "${t.currentRefreshRateHz.toInt()} Hz", "帧时间≈${t.frameTimeMs?.let { "%.1f".format(it) } ?: "--"}ms", modifier = Modifier.weight(1f))
                        }
                    }
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SpatialMetricTile("电池温度", "${"%.1f".format(t.batteryTempC)}°C", t.thermalStatusLabel, modifier = Modifier.weight(1f))
                            SpatialMetricTile("耗电速率", "${t.batteryCurrentMa} mA", t.estimatedRemainingMinutes?.let { "续航约 $it 分钟" } ?: "充电/无法估算", modifier = Modifier.weight(1f))
                            SpatialMetricTile("下行/上行", formatSpeed(t.rxBytesPerSec), "↑ ${formatSpeed(t.txBytesPerSec)}", modifier = Modifier.weight(1f))
                        }
                    }
                    item {
                        SpatialGlassSurface {
                            SpatialSectionHeader("历史趋势", "后台守护每 ~10 秒落库一次，保留 7 天")
                            if (history.size < 2) {
                                Text("历史样本不足，守护服务运行一段时间后显示。", color = tokens.textTertiary, style = MaterialTheme.typography.bodySmall)
                            } else {
                                Text("CPU %", color = tokens.textSecondary, style = MaterialTheme.typography.labelMedium)
                                SpatialSparklineChart(history.mapNotNull { it.cpuUsage }, tokens.textPrimary, minValue = 0f, maxValue = 100f)
                                Text("GPU %", color = tokens.textSecondary, style = MaterialTheme.typography.labelMedium)
                                SpatialSparklineChart(history.mapNotNull { it.gpuUsage }, tokens.textTertiary, minValue = 0f, maxValue = 100f)
                                Text("电池温度 °C", color = tokens.textSecondary, style = MaterialTheme.typography.labelMedium)
                                SpatialSparklineChart(history.map { it.batteryTempC }, tokens.accentAmber)
                            }
                        }
                    }
                    item {
                        UnsupportedCapabilityBanner("逐应用 FPS / 掉帧 / 合成器数据", "此处 FPS 为显示刷新率，非游戏实测帧率；逐应用帧数据需 ADB 解析 gfxinfo/OVRMetrics，尚待真机验证后接入。")
                    }
                }
                1 -> item {
                    SpatialGlassSurface {
                        SpatialSectionHeader("跨应用性能悬浮窗", "需要悬浮窗权限；VR 全屏沉浸应用中系统可能隐藏 2D 浮层")
                        SpatialToggleRow("启用悬浮监控", null, overlay.enabled, { vm.updateOverlayConfig(overlay.copy(enabled = it)) })
                        SpatialToggleRow("显示 CPU", null, overlay.showCpu, { vm.updateOverlayConfig(overlay.copy(showCpu = it)) })
                        SpatialToggleRow("显示 GPU", null, overlay.showGpu, { vm.updateOverlayConfig(overlay.copy(showGpu = it)) })
                        SpatialToggleRow("显示内存", null, overlay.showMemory, { vm.updateOverlayConfig(overlay.copy(showMemory = it)) })
                        SpatialToggleRow("显示电量", null, overlay.showBattery, { vm.updateOverlayConfig(overlay.copy(showBattery = it)) })
                        SpatialToggleRow("显示温度", null, overlay.showTemp, { vm.updateOverlayConfig(overlay.copy(showTemp = it)) })
                        SpatialSliderRow("透明度", "${(overlay.opacity * 100).toInt()}%", overlay.opacity, 0.35f..1f, { vm.updateOverlayConfig(overlay.copy(opacity = it)) })
                        SpatialSliderRow("刷新间隔", "${overlay.sampleIntervalMs} ms", overlay.sampleIntervalMs.toFloat(), 500f..5000f, { vm.updateOverlayConfig(overlay.copy(sampleIntervalMs = it.toLong())) })
                    }
                }
                else -> {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpatialActionButton("今日", compact = true, onClick = { vm.loadUsageStats(1, "今日") })
                            SpatialActionButton("本周", compact = true, onClick = { vm.loadUsageStats(7, "近 7 天") })
                            SpatialActionButton("本月", compact = true, onClick = { vm.loadUsageStats(30, "近 30 天") })
                            SpatialActionButton("本年", compact = true, onClick = { vm.loadUsageStats(365, "近 365 天") })
                        }
                    }
                    item { SpatialSectionHeader("${usage.periodLabel} · 总时长 ${usage.totalDurationMs / 60000} 分钟") }
                    if (usage.appUsageRanking.isEmpty()) {
                        item { PermissionRequiredCard("需要使用情况访问权限", "授权后才能统计应用使用时长与排行。", onGrantClick = { vm.openPermission("usage_stats") }) }
                    } else {
                        items(usage.appUsageRanking, key = { it.packageName }) { e ->
                            SpatialGlassSurface(cornerRadius = 16.dp, padding = PaddingValues(12.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(e.label, color = tokens.textPrimary, style = MaterialTheme.typography.titleSmall)
                                    Text("${e.durationMs / 60000} 分钟", color = tokens.accentCyan, style = MaterialTheme.typography.labelMedium)
                                }
                                Spacer(Modifier.height(6.dp))
                                LinearProgressIndicator(progress = { (e.durationMs.toFloat() / usage.appUsageRanking.first().durationMs.coerceAtLeast(1)).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FilesScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val path by vm.currentPath.collectAsState()
    val items by vm.fileItems.collectAsState()
    val downloads by vm.downloadTasks.collectAsState()
    val backups by vm.backupRecords.collectAsState()
    val apps by vm.apps.collectAsState()
    var tab by remember { mutableIntStateOf(0) }
    var showHidden by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SpatialSegmentedPill(listOf("文件", "下载", "备份与恢复"), tab, { tab = it })
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            when (tab) {
                0 -> {
                    item {
                        SpatialGlassSurface(cornerRadius = 18.dp, padding = PaddingValues(12.dp)) {
                            Text(path, color = tokens.textSecondary, style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                SpatialActionButton("上级", compact = true, onClick = { java.io.File(path).parent?.let { vm.loadDirectory(it, showHidden) } })
                                SpatialActionButton("内部存储", compact = true, onClick = { vm.loadDirectory("/sdcard", showHidden) })
                                SpatialActionButton("Android/obb", compact = true, onClick = { vm.loadDirectory("/sdcard/Android/obb", showHidden) })
                                SpatialActionButton("Android/data", compact = true, onClick = { vm.loadDirectory("/sdcard/Android/data", showHidden) })
                                SpatialActionButton(if (showHidden) "隐藏隐藏文件" else "显示隐藏文件", compact = true, onClick = { showHidden = !showHidden; vm.loadDirectory(path, showHidden) })
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(newFolder, { newFolder = it }, label = { Text("新建文件夹") }, singleLine = true, modifier = Modifier.weight(1f))
                                SpatialActionButton("创建", compact = true, onClick = { if (newFolder.isNotBlank()) { vm.createFolder(newFolder.trim()); newFolder = "" } })
                            }
                        }
                    }
                    if (items.isEmpty()) item { GlassEmptyState("目录为空或无访问权限", "请授予所有文件访问权限；Android/data 需连接 ADB。") }
                    items(items, key = { it.path }) { f ->
                        SpatialGlassSurface(cornerRadius = 14.dp, padding = PaddingValues(12.dp), onClick = {
                            if (f.isDirectory) vm.loadDirectory(f.path, showHidden)
                            else if (f.name.substringAfterLast('.', "").lowercase() in com.omniquest.app.installerx.InstallerXFileExtensions)
                                vm.container.installerX.launchInstallerWithPaths(listOf(f.path))
                        }) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text((if (f.isDirectory) "📁 " else "") + f.name, color = tokens.textPrimary, style = MaterialTheme.typography.titleSmall)
                                    Text(if (f.isDirectory) "文件夹" else formatSize(f.sizeBytes), color = tokens.textTertiary, style = MaterialTheme.typography.bodySmall)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (f.name.substringAfterLast('.', "").lowercase() in com.omniquest.app.installerx.InstallerXFileExtensions)
                                        SpatialActionButton("安装", compact = true, onClick = { vm.container.installerX.launchInstallerWithPaths(listOf(f.path)) })
                                    SpatialActionButton("删除", compact = true, onClick = { vm.deleteFileItem(f) })
                                }
                            }
                        }
                    }
                }
                1 -> {
                    item {
                        SpatialGlassSurface {
                            SpatialSectionHeader("新建下载", "支持断点续传、失败自动重试、下载后解压/安装")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(url, { url = it }, label = { Text("https:// 直链") }, singleLine = true, modifier = Modifier.weight(1f))
                                SpatialActionButton("下载", onClick = { if (url.startsWith("http")) { vm.enqueueDownload(url.trim(), false, false); url = "" } })
                            }
                        }
                    }
                    if (downloads.isEmpty()) item { GlassEmptyState("没有下载任务", "输入直链开始下载") }
                    items(downloads, key = { it.id }) { d ->
                        SpatialGlassSurface(cornerRadius = 16.dp, padding = PaddingValues(12.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(d.title, color = tokens.textPrimary, style = MaterialTheme.typography.titleSmall)
                                    Text("${formatSize(d.downloadedBytes)} / ${if (d.totalBytes > 0) formatSize(d.totalBytes) else "?"} · ${formatSpeed(d.speedBytesPerSec)}", color = tokens.textTertiary, style = MaterialTheme.typography.bodySmall)
                                    d.errorMessage?.let { Text(it, color = tokens.accentRed, style = MaterialTheme.typography.bodySmall) }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    StatusChip(d.status.name, tokens.textSecondary)
                                    SpatialActionButton("暂停", compact = true, onClick = { vm.container.downloadService.pauseTask(d.id) })
                                    SpatialActionButton("继续", compact = true, onClick = { vm.container.downloadService.startTask(d.id) })
                                    SpatialActionButton("取消", compact = true, onClick = { vm.container.downloadService.cancelTask(d.id) })
                                }
                            }
                            if (d.totalBytes > 0) {
                                Spacer(Modifier.height(6.dp))
                                LinearProgressIndicator(progress = { (d.downloadedBytes.toFloat() / d.totalBytes).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
                else -> {
                    item {
                        UnsupportedCapabilityBanner("游戏私有存档 (/data/data)", "Android 沙盒限制，非 Root 无法备份；本页仅备份 APK / OBB / 优化配置，记录中如实标注。")
                    }
                    item {
                        SpatialGlassSurface {
                            SpatialSectionHeader("选择应用备份")
                            apps.filter { !it.isSystemApp }.take(12).forEach { a ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(a.effectiveLabel, color = tokens.textPrimary, style = MaterialTheme.typography.titleSmall)
                                    SpatialActionButton("备份", compact = true, onClick = { vm.backupApp(a) })
                                }
                                Spacer(Modifier.height(4.dp))
                            }
                        }
                    }
                    item { SpatialSectionHeader("备份记录") }
                    if (backups.isEmpty()) item { GlassEmptyState("暂无备份", "选择上方应用开始备份") }
                    items(backups, key = { it.id }) { b ->
                        SpatialGlassSurface(cornerRadius = 16.dp, padding = PaddingValues(12.dp)) {
                            Text("${b.appLabel} v${b.versionName}", color = tokens.textPrimary, style = MaterialTheme.typography.titleSmall)
                            Text("${formatSize(b.totalSizeBytes)} · APK ${if (b.backedUpApk) "✓" else "✗"} · OBB ${if (b.backedUpObb) "✓" else "✗"} · 私有存档 ✗（沙盒限制） · SHA ${b.sha256}", color = tokens.textTertiary, style = MaterialTheme.typography.bodySmall)
                            Text(b.backupDirPath, color = tokens.textTertiary, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MediaAndConnectScreen(vm: OmniQuestViewModel, onRequestCast: () -> Unit, onStopCast: () -> Unit) {
    val tokens = LocalSpatialTokens.current
    val cfg by vm.captureConfig.collectAsState()
    val media by vm.mediaFiles.collectAsState()
    val casting by vm.isCasting.collectAsState()
    val serverOn by vm.remoteServerRunning.collectAsState()
    val remotes by vm.connectedRemoteDevices.collectAsState()
    val settings by vm.settings.collectAsState()
    val t by vm.telemetry.collectAsState()
    var tab by remember { mutableIntStateOf(0) }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SpatialSegmentedPill(listOf("截图与录屏", "无线投屏", "跨设备互联"), tab, { tab = it })
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            when (tab) {
                0 -> {
                    item {
                        SpatialGlassSurface {
                            SpatialSectionHeader("录制参数", "通过 debug.oculus.capture.* 写入，需 ADB；重启后系统会清空")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CaptureAspectRatio.entries.forEach { r ->
                                    SpatialActionButton(r.label.substringBefore(' '), compact = true, accent = if (cfg.width == r.width && cfg.height == r.height) tokens.accentBlue else null,
                                        onClick = { vm.applyCaptureConfig(cfg.copy(width = r.width, height = r.height)) })
                                }
                            }
                            SpatialSliderRow("码率", "${cfg.bitrateMbps} Mbps", cfg.bitrateMbps.toFloat(), 2f..60f, { vm.applyCaptureConfig(cfg.copy(bitrateMbps = it.toInt())) })
                            SpatialToggleRow("全帧率录制", null, cfg.fullRateCapture, { vm.applyCaptureConfig(cfg.copy(fullRateCapture = it)) })
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CaptureEyeMode.entries.forEach { e ->
                                    SpatialActionButton(e.label, compact = true, accent = if (cfg.eyeMode == e) tokens.accentBlue else null, onClick = { vm.applyCaptureConfig(cfg.copy(eyeMode = e)) })
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SpatialActionButton("立即截图", onClick = { vm.takeScreenshot() })
                                SpatialActionButton("5 秒延时截图", onClick = { vm.takeScreenshot(5) })
                                SpatialActionButton("恢复默认录制配置", onClick = { vm.resetCaptureConfig() })
                                SpatialActionButton("刷新媒体库", onClick = { vm.refreshMediaLibrary() })
                            }
                        }
                    }
                    item { UnsupportedCapabilityBanner("录屏启停", "系统录屏由 Horizon OS 控制；本应用负责参数写入与媒体库，录制请使用系统录制按钮。麦克风/系统声音策略由系统决定。") }
                    if (media.isEmpty()) item { GlassEmptyState("媒体库为空", "截图或录屏后显示在此") }
                    items(media.take(60), key = { it.path }) { f ->
                        SpatialGlassSurface(cornerRadius = 14.dp, padding = PaddingValues(12.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(f.name, color = tokens.textPrimary, style = MaterialTheme.typography.titleSmall)
                                    Text(formatSize(f.sizeBytes), color = tokens.textTertiary, style = MaterialTheme.typography.bodySmall)
                                }
                                SpatialActionButton("删除", compact = true, onClick = { vm.deleteFileItem(f); vm.refreshMediaLibrary() })
                            }
                        }
                    }
                }
                1 -> {
                    item {
                        SpatialGlassSurface {
                            SpatialSectionHeader("浏览器无线投屏", "MediaProjection 抓帧 → 局域网 MJPEG；受保护内容(FLAG_SECURE)无法捕获")
                            Text("观看地址：https://${t.ipAddress}:${settings.remoteServerPort}  (配对 PIN 见互联页)", color = tokens.accentCyan, style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SpatialActionButton(if (casting) "停止投屏" else "开始投屏", accent = if (casting) tokens.accentRed else tokens.accentBlue,
                                    onClick = {
                                        if (casting) onStopCast() else {
                                            if (!serverOn) vm.toggleCompanionServer()
                                            onRequestCast()
                                        }
                                    })
                            }
                            Text("当前为 JPEG 轮询方案（约 8 fps），低延迟 WebRTC/H.264 暂未实现。", color = tokens.textTertiary, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                else -> {
                    item {
                        SpatialGlassSurface {
                            SpatialSectionHeader("局域网管理服务", "PIN 鉴权，会话令牌；仅明文 HTTP，请只在可信局域网使用")
                            SpatialToggleRow("启用互联服务 (端口 ${settings.remoteServerPort})", "地址 https://${t.ipAddress}:${settings.remoteServerPort}", serverOn, { vm.toggleCompanionServer() })
                            OutlinedTextField(settings.remotePinCode, { v -> vm.updateSettings { it.copy(remotePinCode = v.filter(Char::isDigit).take(8)) } }, label = { Text("配对 PIN (重启服务后生效)") }, singleLine = true)
                        }
                    }
                    item { SpatialSectionHeader("已授权设备 (${remotes.size})") }
                    if (remotes.isEmpty()) item { GlassEmptyState("没有已连接设备", "在手机/电脑浏览器打开上方地址并输入 PIN") }
                    items(remotes, key = { it.token }) { d ->
                        SpatialGlassSurface(cornerRadius = 16.dp, padding = PaddingValues(12.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("${d.deviceName} · ${d.ipAddress}", color = tokens.textPrimary, style = MaterialTheme.typography.titleSmall)
                                SpatialActionButton("撤销授权", compact = true, accent = tokens.accentRed, onClick = { vm.revokeRemoteDevice(d.token) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ToolboxScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val logs by vm.adbLogs.collectAsState()
    val saved by vm.savedCommands.collectAsState()
    val adb by vm.adbState.collectAsState()
    var cmd by remember { mutableStateOf("") }
    var out by remember { mutableStateOf("") }
    var confirmCmd by remember { mutableStateOf<String?>(null) }
    var host by remember { mutableStateOf("127.0.0.1") }
    var port by remember { mutableStateOf("5555") }
    val risky = Regex("""\b(reboot|rm\s|pm\s+(uninstall|clear)|wipe|format|dd\s)""")

    fun run(c: String) { vm.runAdbCommand(c, "TERMINAL") { out = it } }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            SpatialGlassSurface {
                SpatialSectionHeader("ADB 连接", "状态：$adb。需在头显开发者设置启用 ADB 并信任本应用密钥")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(host, { host = it }, label = { Text("主机") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(port, { port = it.filter(Char::isDigit) }, label = { Text("端口") }, singleLine = true, modifier = Modifier.weight(0.5f))
                    SpatialActionButton("连接", onClick = { vm.connectAdb(host, port.toIntOrNull() ?: 5555) })
                    SpatialActionButton("断开", onClick = { vm.disconnectAdb() })
                }
            }
        }
        item {
            SpatialGlassSurface {
                SpatialSectionHeader("ADB Shell 终端", "高风险命令会二次确认")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(cmd, { cmd = it }, label = { Text("shell 命令") }, singleLine = true, modifier = Modifier.weight(1f))
                    SpatialActionButton("执行", onClick = {
                        if (cmd.isNotBlank()) { if (risky.containsMatchIn(cmd)) confirmCmd = cmd else run(cmd) }
                    })
                }
                if (out.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(out.take(4000), color = tokens.accentCyan, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            SpatialGlassSurface {
                SpatialSectionHeader("常用命令", "点击填入终端")
                saved.forEach { s ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.title, color = if (s.dangerous) tokens.accentRed else tokens.textPrimary, style = MaterialTheme.typography.titleSmall)
                            Text(s.command, color = tokens.textTertiary, style = MaterialTheme.typography.bodySmall)
                        }
                        SpatialActionButton("填入", compact = true, onClick = { cmd = s.command })
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
        item {
            SpatialGlassSurface {
                SpatialSectionHeader("系统工具", "")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpatialActionButton("Logcat(最近120行)", compact = true, onClick = { run("logcat -d -t 120") })
                    SpatialActionButton("系统设置", compact = true, onClick = { run("am start -a android.settings.SETTINGS") })
                    SpatialActionButton("Ping 8.8.8.8", compact = true, onClick = { run("ping -c 4 8.8.8.8") })
                    SpatialActionButton("DNS 查看", compact = true, onClick = { run("getprop | grep dns") })
                    SpatialActionButton("传感器", compact = true, onClick = { run("dumpsys sensorservice | head -n 40") })
                    SpatialActionButton("重启头显", compact = true, accent = tokens.accentRed, onClick = { confirmCmd = "reboot" })
                }
            }
        }
        item { SpatialSectionHeader("命令日志", "最近 ${logs.size} 条") }
        items(logs.take(30), key = { it.id }) { l ->
            SpatialGlassSurface(cornerRadius = 12.dp, padding = PaddingValues(10.dp)) {
                Text("[${l.source}] ${l.command}  (${l.durationMs}ms)", color = tokens.textSecondary, style = MaterialTheme.typography.labelMedium)
                Text(l.output.take(300), color = tokens.textTertiary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    confirmCmd?.let { c ->
        DangerousConfirmDialog("确认执行高风险命令？", c, onConfirm = { run(c); confirmCmd = null }, onDismiss = { confirmCmd = null })
    }
}

@Composable
fun AutomationScreen(vm: OmniQuestViewModel) {
    var confirmRule by remember { mutableStateOf<AutomationRule?>(null) }
    confirmRule?.let { rule ->
        DangerousConfirmDialog(
            "执行高风险自动化？",
            rule.actions.joinToString("\n") { "${it.type.label} · ${it.param1}" },
            onConfirm = { vm.runAutomationRuleNow(rule); confirmRule = null },
            onDismiss = { confirmRule = null }
        )
    }
    val tokens = LocalSpatialTokens.current
    val rules by vm.automationRules.collectAsState()
    val profiles by vm.profiles.collectAsState()
    var name by remember { mutableStateOf("") }
    var trigIdx by remember { mutableIntStateOf(0) }
    var trigParam by remember { mutableStateOf("") }
    var actIdx by remember { mutableIntStateOf(0) }
    var actParam by remember { mutableStateOf("") }
    val trigs = AutomationTriggerType.entries
    val acts = AutomationActionType.entries

    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            SpatialGlassSurface {
                SpatialSectionHeader("新建自动化", "触发器 + 单动作；后台守护服务监听应用启停/电量/温度。其余触发器引擎已定义但尚未接入事件源")
                OutlinedTextField(name, { name = it }, label = { Text("任务名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Text("触发条件：${trigs[trigIdx].label}", color = tokens.textPrimary, style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SpatialActionButton("上一个", compact = true, onClick = { trigIdx = (trigIdx + trigs.size - 1) % trigs.size })
                    SpatialActionButton("下一个", compact = true, onClick = { trigIdx = (trigIdx + 1) % trigs.size })
                    OutlinedTextField(trigParam, { trigParam = it }, label = { Text("参数(包名/阈值)") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(6.dp))
                Text("执行动作：${acts[actIdx].label}${if (acts[actIdx] == AutomationActionType.APPLY_PROFILE) "（参数填配置ID，如 ${profiles.firstOrNull()?.id ?: "preset_balanced"}）" else ""}", color = tokens.textPrimary, style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SpatialActionButton("上一个", compact = true, onClick = { actIdx = (actIdx + acts.size - 1) % acts.size })
                    SpatialActionButton("下一个", compact = true, onClick = { actIdx = (actIdx + 1) % acts.size })
                    OutlinedTextField(actParam, { actParam = it }, label = { Text("动作参数") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                SpatialActionButton("保存任务", onClick = {
                    if (name.isNotBlank()) {
                        vm.saveAutomationRule(AutomationRule(UUID.randomUUID().toString(), name.trim(), true, trigs[trigIdx], trigParam.trim(), "", listOf(AutomationActionStep(acts[actIdx], actParam.trim()))))
                        name = ""
                    }
                })
            }
        }
        if (rules.isEmpty()) item { GlassEmptyState("还没有自动化任务", "在上方创建第一个") }
        items(rules, key = { it.id }) { r ->
            SpatialGlassSurface(cornerRadius = 18.dp, padding = PaddingValues(14.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.name, color = tokens.textPrimary, style = MaterialTheme.typography.titleMedium)
                        Text("${r.triggerType.label} ${r.triggerParam} → ${r.actions.joinToString { it.type.label + " " + it.param1 }}", color = tokens.textSecondary, style = MaterialTheme.typography.bodySmall)
                        if (r.lastRunResult.isNotBlank()) Text("上次结果：${r.lastRunResult}", color = tokens.textTertiary, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SpatialActionButton(if (r.enabled) "停用" else "启用", compact = true, onClick = { vm.saveAutomationRule(r.copy(enabled = !r.enabled)) })
                        SpatialActionButton("立即运行", compact = true, onClick = {
                            if (r.actions.any { it.type in setOf(AutomationActionType.RUN_ADB_COMMAND, AutomationActionType.CLEAN_PATH) }) {
                                confirmRule = r
                            } else vm.runAutomationRuleNow(r)
                        })
                        SpatialActionButton("复制", compact = true, onClick = { vm.saveAutomationRule(r.copy(id = UUID.randomUUID().toString(), name = r.name + " 副本")) })
                        SpatialActionButton("删除", compact = true, onClick = { vm.deleteAutomationRule(r.id) })
                    }
                }
            }
        }
    }
}

@Composable
fun AiScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val msgs by vm.aiMessages.collectAsState()
    val busy by vm.aiBusy.collectAsState()
    var input by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(msgs, key = { it.id }) { m ->
                SpatialGlassSurface(cornerRadius = 18.dp, elevated = m.role == "user", padding = PaddingValues(12.dp)) {
                    Text(if (m.role == "user") "你" else "助手", color = tokens.textTertiary, style = MaterialTheme.typography.labelSmall)
                    Text(m.content, color = tokens.textPrimary, style = MaterialTheme.typography.bodyMedium)
                    m.pendingConfirmation?.let { c ->
                        Spacer(Modifier.height(8.dp))
                        Text(c.description, color = tokens.accentAmber, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpatialActionButton("确认执行", compact = true, accent = tokens.accentRed, onClick = { vm.approveAiTool(c) })
                            SpatialActionButton("取消", compact = true, onClick = { vm.rejectAiTool(c) })
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, { input = it }, placeholder = { Text("例如：为什么游戏卡顿？/ 启动 Beat Saber") }, singleLine = true, modifier = Modifier.weight(1f))
            SpatialActionButton(if (busy) "思考中…" else "发送", enabled = !busy, onClick = { vm.sendAiMessage(input); input = "" })
        }
    }
}

/**
 * 设置页。
 *
 * 规则 1：左侧分类栏宽 268dp（半透明、单列短标签、清晰选中态），右侧占剩余宽度；
 * 窗口过窄时切换顺序导航并保留选中项。规则 1 的设置项网格（60dp 最小高度、
 * 20/16dp 水平内边距、16sp Medium 标题、细分隔线）由 SpatialSettingsGroup /
 * SpatialSettingRow 实现。
 */
@Composable
fun SettingsScreen(vm: OmniQuestViewModel, selectedCategory: String = "appearance") {
    val tokens = LocalSpatialTokens.current
    val s by vm.settings.collectAsState()
    val perms by vm.permissions.collectAsState()
    val caps by vm.capabilities.collectAsState()
    val widgets by vm.spatialWidgets.collectAsState()
    var resetConfirm by remember { mutableStateOf(false) }
    // 分类选中态与持久化设置同步，重新进入时保留选中项与滚动位置。
    var category by remember(selectedCategory) { mutableStateOf(selectedCategory) }
    val selectCategory: (String) -> Unit = { c ->
        category = c
        vm.updateSettings { it.copy(settingsCategory = c) }
    }

    // 窗口过窄时（规则 1）退化为顺序导航：先选分类，再进详情。
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compactNav = maxWidth < 640.dp
        if (compactNav) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("设置", style = MaterialTheme.typography.headlineSmall, color = tokens.textPrimary)
                androidx.compose.foundation.lazy.LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(settingsCategories, key = { it.id }) { entry ->
                        SpatialActionButton(
                            text = entry.label,
                            enabled = entry.id != category,
                            onClick = { selectCategory(entry.id) }
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    SettingsCategoryContent(
                        category = category, vm = vm, s = s, perms = perms, caps = caps,
                        widgets = widgets, onResetRequest = { resetConfirm = true }
                    )
                }
            }
        } else {
            val tableInset = ((maxWidth - SpatialDims.SidebarWidth) * 0.094f).coerceIn(24.dp, 84.dp)
            val currentLabel = settingsCategories.firstOrNull { it.id == category }?.label ?: "设置"
            Row(Modifier.fillMaxSize()) {
                SpatialCategorySidebar("设置", settingsCategories, category, selectCategory)
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(92.dp)
                            .padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            currentLabel,
                            color = tokens.textPrimary,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = tableInset)
                    ) {
                        SettingsCategoryContent(
                            category = category, vm = vm, s = s, perms = perms, caps = caps,
                            widgets = widgets, onResetRequest = { resetConfirm = true }
                        )
                    }
                }
            }
        }
    }

    if (resetConfirm) {
        DangerousConfirmDialog(
            "恢复默认设置？",
            "将清空所有软件设置（不影响数据库内容）。",
            onConfirm = { vm.resetAllSettings(); resetConfirm = false },
            onDismiss = { resetConfirm = false }
        )
    }
}

@Composable
private fun GlassOpacitySlider(title: String, savedValue: Float, onCommit: (Float) -> Unit) {
    var draft by remember { mutableStateOf(savedValue) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(savedValue, dragging) {
        if (!dragging) draft = savedValue
    }
    SpatialSliderRow(
        title = title,
        valueLabel = "${kotlin.math.round(draft * 100).toInt()}%",
        value = draft,
        valueRange = 0f..1f,
        onValueChange = {
            dragging = true
            draft = it
        },
        onValueChangeFinished = {
            dragging = false
            onCommit(draft)
        }
    )
}

@Composable
private fun AmbientColorSetting(vm: OmniQuestViewModel, enabled: Boolean) {
    val context = LocalContext.current
    val supported = remember(context) { QuestNavState.isXrHeadset() && context.supportsAmbientGlass() }
    val status = LocalAmbientGlassStatus.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.updateSettings { it.copy(matchAmbientColor = true) }
        else vm.showNotice("透视相机授权未开启")
    }
    SpatialSettingRow(
        title = "环境取色",
        subtitle = if (supported) "$status · 仅在头显前台取色，画面不保存、不上传"
        else "需要支持透视相机的 Quest 和 Horizon OS",
        showDivider = true,
        trailing = {
            XrSwitch(
                checked = enabled,
                modifier = Modifier.semantics { contentDescription = "环境取色" },
                enabled = supported || enabled,
                onCheckedChange = { checked ->
                    if (!checked || context.canReadHeadsetCamera()) {
                        vm.updateSettings { it.copy(matchAmbientColor = checked) }
                    } else {
                        launcher.launch(HEADSET_CAMERA_PERMISSION)
                    }
                }
            )
        }
    )
}

private val settingsCategories = listOf(
    SpatialSidebarItem("appearance", "外观", Icons.Rounded.Palette),
    SpatialSidebarItem("glass", "空间玻璃", Icons.Rounded.BlurOn),
    SpatialSidebarItem("keyboard", "输入法", Icons.Rounded.Keyboard),
    SpatialSidebarItem("system", "后台与 ADB", Icons.Rounded.Settings),
    SpatialSidebarItem("ai", "AI 接口", Icons.Rounded.AutoAwesome),
    SpatialSidebarItem("permission", "权限", Icons.Rounded.Lock),
    SpatialSidebarItem("capability", "功能矩阵", Icons.Rounded.Checklist),
    SpatialSidebarItem("widget", "空间小组件", Icons.Rounded.Widgets),
    SpatialSidebarItem("device", "设备参数", Icons.Rounded.Devices),
    SpatialSidebarItem("performance", "全局性能", Icons.Rounded.Speed),
    SpatialSidebarItem("capture", "截图与录制", Icons.Rounded.Videocam),
    SpatialSidebarItem("adb", "ADB 连接", Icons.Rounded.Terminal),
    SpatialSidebarItem("about", "关于", Icons.Rounded.Info)
)

@Composable
private fun SettingsCategoryContent(
    category: String,
    vm: OmniQuestViewModel,
    s: AppSettingsState,
    perms: List<PermissionStatusItem>,
    caps: List<CapabilityItem>,
    widgets: List<SpatialWidgetConfig>,
    onResetRequest: () -> Unit
) {
    when (category) {
        "device" -> { com.omniquest.app.ui.category.SystemParamsScreen(vm); return }
        "performance" -> { OptimizerScreen(vm); return }
        "capture" -> { com.omniquest.app.ui.category.CaptureConfigScreen(vm); return }
        "adb" -> { com.omniquest.app.ui.category.AdbManagerScreen(vm); return }
    }
    val tokens = LocalSpatialTokens.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        when (category) {
            "appearance" -> item {
                SpatialSettingsGroup(title = "主题与动效") {
                    SpatialSettingRow(
                        title = "主题",
                        subtitle = "深色 / 浅色 / 跟随系统",
                        showDivider = true,
                        trailing = {
                            SpatialSegmentedPill(
                                options = listOf("深色", "浅色", "跟随系统"),
                                selectedIndex = listOf("DARK", "LIGHT", "SYSTEM")
                                    .indexOf(s.themeMode).coerceAtLeast(0),
                                onSelect = { i ->
                                    vm.updateSettings {
                                        it.copy(themeMode = listOf("DARK", "LIGHT", "SYSTEM")[i])
                                    }
                                }
                            )
                        }
                    )
                    SpatialSettingRow(
                        title = "动画效果",
                        subtitle = "关闭后不播放悬停缩放与过渡动画",
                        showDivider = true,
                        trailing = {
                            XrSwitch(
                                checked = s.animationsEnabled,
                                onCheckedChange = { v ->
                                    vm.updateSettings { it.copy(animationsEnabled = v) }
                                }
                            )
                        }
                    )
                    SpatialSettingRow(
                        title = "低性能开销模式",
                        subtitle = "关闭模糊、动画与悬停缩放",
                        trailing = {
                            XrSwitch(
                                checked = s.lowOverheadMode,
                                onCheckedChange = { v ->
                                    vm.updateSettings { it.copy(lowOverheadMode = v) }
                                }
                            )
                        }
                    )
                }
            }

            "glass" -> item {
                SpatialSettingsGroup(title = "玻璃材质") {
                    GlassOpacitySlider("主窗口不透明度", s.glassOpacity) { opacity ->
                        vm.updateSettings { it.copy(glassOpacity = opacity) }
                    }
                    GlassOpacitySlider("侧栏不透明度", s.sidebarOpacity) { opacity ->
                        vm.updateSettings { it.copy(sidebarOpacity = opacity) }
                    }
                    AmbientColorSetting(vm, s.matchAmbientColor)
                    SpatialSettingRow(
                        title = "导航栏高光描边",
                        subtitle = "默认关闭；开启后侧栏与工具栏显示亮度描边，用于亮背景上维持层级",
                        showDivider = true,
                        trailing = {
                            XrSwitch(
                                checked = s.glassSpecularHighlight,
                                onCheckedChange = { v ->
                                    vm.updateSettings { it.copy(glassSpecularHighlight = v) }
                                }
                            )
                        }
                    )
                    SpatialSettingRow(
                        title = "窗口背景模糊",
                        subtitle = "房间背景由 Horizon OS 合成。不透明度调节玻璃底色。磨砂半径由头显系统控制。"
                    )
                }
            }

            "keyboard" -> item {
                val context = LocalContext.current
                var sampleText by remember { mutableStateOf("") }
                var settingsUnavailable by remember { mutableStateOf(false) }
                SpatialSettingsGroup(
                    title = "OmniQuest 键盘（Quest UI Keyboard）",
                    description = "启用并切换为「OmniQuest 键盘」后，长按空格键可切换中英文输入（内置 Rime 全拼与词库）。"
                ) {
                    SpatialSettingRow(
                        title = "启用系统输入法",
                        subtitle = if (settingsUnavailable) {
                            "请前往 Android 原生设置 → 系统 → 键盘 → 屏幕键盘 中启用「OmniQuest 键盘」"
                        } else {
                            "打开系统屏幕键盘管理，勾选启用 OmniQuest 键盘"
                        },
                        showDivider = true,
                        trailing = {
                            SpatialActionButton(
                                text = "启用输入法",
                                compact = true,
                                onClick = { settingsUnavailable = !openAndroidKeyboardSettings(context) }
                            )
                        }
                    )
                    SpatialSettingRow(
                        title = "切换当前输入法",
                        subtitle = "拉起系统输入法选择器并切换到 OmniQuest 键盘",
                        showDivider = true,
                        trailing = {
                            SpatialActionButton(
                                text = "切换输入法",
                                compact = true,
                                onClick = { showSystemInputMethodPicker(context) }
                            )
                        }
                    )
                    SpatialSettingRow(
                        title = "独立键盘窗口预览",
                        subtitle = "以独立 Horizon OS 玻璃窗口打开键盘进行交互预览",
                        showDivider = true,
                        trailing = {
                            SpatialActionButton(
                                text = "打开预览",
                                compact = true,
                                onClick = { launchKeyboardPreviewWindow(context) }
                            )
                        }
                    )
                    SpatialSettingRow(title = "输入测试", showDivider = true) {
                        QuestTextField(
                            value = sampleText,
                            onValueChange = { sampleText = it },
                            label = "测试输入",
                            placeholder = "点击此处呼出 OmniQuest 键盘测试输入…",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    SpatialSettingRow(
                        title = "开源许可证",
                        subtitle = "查看内置 Rime 引擎、词库及全部第三方开源许可（Sidebar and Table 视图）",
                        trailing = {
                            SpatialActionButton(
                                text = "查看许可证",
                                compact = true,
                                onClick = {
                                    context.startActivity(
                                        android.content.Intent(context, OpenSourceLicensesWindow::class.java)
                                            .putExtra(OpenSourceLicensesWindow.EXTRA_INITIAL_CATEGORY, "ime")
                                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
                                    )
                                }
                            )
                        }
                    )
                }
            }

            "system" -> item {
                SpatialSettingsGroup(title = "后台与 ADB") {
                    SpatialSettingRow(
                        title = "自动连接 ADB",
                        subtitle = "启动时尝试连接本机 ADB",
                        showDivider = true,
                        trailing = {
                            XrSwitch(
                                checked = s.autoConnectAdb,
                                onCheckedChange = { v ->
                                    vm.updateSettings { it.copy(autoConnectAdb = v) }
                                }
                            )
                        }
                    )
                    SpatialSettingRow(
                        title = "开机自启守护服务",
                        showDivider = true,
                        trailing = {
                            XrSwitch(
                                checked = s.bootAutoStart,
                                onCheckedChange = { v ->
                                    vm.updateSettings { it.copy(bootAutoStart = v) }
                                }
                            )
                        }
                    )
                    SpatialSettingRow(
                        title = "遥测采样间隔",
                        subtitle = "${s.telemetryIntervalMs} ms",
                        content = {
                            SpatialSliderRow(
                                title = "采样间隔",
                                valueLabel = "${s.telemetryIntervalMs} ms",
                                value = s.telemetryIntervalMs.toFloat(),
                                valueRange = 1000f..10000f,
                                onValueChange = { v ->
                                    vm.updateSettings { it.copy(telemetryIntervalMs = v.toLong()) }
                                }
                            )
                        }
                    )
                }
            }

            "ai" -> item {
                SpatialSettingsGroup(
                    title = "AI 接口（OpenAI 兼容）",
                    description = "API Key 以明文保存在本机应用私有存储"
                ) {
                    SpatialSettingRow(title = "Base URL", showDivider = true) {
                        OutlinedTextField(
                            s.aiBaseUrl,
                            { v -> vm.updateSettings { it.copy(aiBaseUrl = v) } },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    SpatialSettingRow(title = "模型", showDivider = true) {
                        OutlinedTextField(
                            s.aiModel,
                            { v -> vm.updateSettings { it.copy(aiModel = v) } },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    SpatialSettingRow(title = "API Key") {
                        OutlinedTextField(
                            s.aiApiKey,
                            { v -> vm.updateSettings { it.copy(aiApiKey = v) } },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            "permission" -> {
                item {
                    AppOpsOverviewCard(vm)
                    Spacer(Modifier.height(14.dp))
                }
                item {
                    SpatialSettingsGroup(title = "本应用权限状态") {
                        perms.forEachIndexed { i, p ->
                            SpatialSettingRow(
                                title = p.title,
                                subtitle = p.description,
                                showDivider = i != perms.lastIndex,
                                trailing = {
                                    if (p.granted) {
                                        GrantedBadge(true)
                                    } else {
                                        SpatialActionButton(
                                            text = "授权",
                                            compact = true,
                                            accent = tokens.accentAmber,
                                            onClick = {
                                                if (p.key == "adb_local") vm.connectAdb()
                                                else vm.openPermission(p.key)
                                            }
                                        )
                                    }
                                }
                            )
                        }
                    }
                }
            }

            "capability" -> item {
                SpatialSettingsGroup(title = "功能可行性矩阵") {
                    caps.forEachIndexed { i, c ->
                        SpatialSettingRow(
                            title = c.title,
                            subtitle = c.reason,
                            showDivider = i != caps.lastIndex,
                            trailing = { CapabilityBadge(c.status) }
                        )
                    }
                }
            }

            "widget" -> item {
                SpatialSettingsGroup(
                    title = "空间小组件",
                    description = "仅保存配置；独立浮窗渲染目前只实现性能 HUD，其余类型尚未渲染"
                ) {
                    widgets.forEachIndexed { i, w ->
                        SpatialSettingRow(
                            title = w.type.label,
                            showDivider = i != widgets.lastIndex,
                            trailing = {
                                XrSwitch(
                                    checked = w.enabled,
                                    onCheckedChange = { v ->
                                        vm.updateSpatialWidgets(
                                            widgets.map { if (it.id == w.id) it.copy(enabled = v) else it }
                                        )
                                    }
                                )
                            }
                        )
                    }
                }
            }

            else -> item {
                val context = LocalContext.current
                SpatialSettingsGroup(title = "关于") {
                    SpatialSettingRow(
                        title = "OmniQuest 1.0.0",
                        subtitle = "${vm.staticInfo.questModel.displayName} · Android ${vm.staticInfo.androidVersion}",
                        showDivider = true
                    )
                    SpatialSettingRow(
                        title = "开源许可证",
                        subtitle = "查看 AppOpsNext、Shizuku、InstallerX、Rime 及全部第三方开源组件协议",
                        showDivider = true,
                        trailing = {
                            SpatialActionButton(
                                text = "查看全部",
                                compact = true,
                                onClick = { openToolWindow(context, "licenses") }
                            )
                        }
                    )
                    SpatialSettingRow(
                        title = "恢复全部默认设置",
                        subtitle = "清空所有软件设置（不影响数据库内容）",
                        trailing = {
                            SpatialActionButton(
                                text = "恢复",
                                compact = true,
                                accent = tokens.accentRed,
                                onClick = onResetRequest
                            )
                        }
                    )
                }
            }
        }
    }
}
