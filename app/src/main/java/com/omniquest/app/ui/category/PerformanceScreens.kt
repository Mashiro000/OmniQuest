package com.omniquest.app.ui.category

import com.omniquest.core.model.cpuUsageLabel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.ui.formatSize
import com.omniquest.app.ui.formatUptime
import com.omniquest.core.designsystem.DangerousConfirmDialog
import com.omniquest.core.designsystem.GlassEmptyState
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.PermissionRequiredCard
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialMetricTile
import com.omniquest.core.designsystem.SpatialSegmentedPill
import com.omniquest.core.designsystem.SpatialSparklineChart
import com.omniquest.core.designsystem.StatusChip
import com.omniquest.core.designsystem.UnsupportedCapabilityBanner
import com.omniquest.core.model.AdbConnectionState
import com.omniquest.core.model.AlertSeverity
import com.omniquest.core.model.TelemetrySample
import kotlinx.coroutines.launch

/**
 * 设备 → 监控与测试（性能测试 & 性能分析报告）。
 * 旧版游戏优化/配置库页面已由独立工具 OmniBoost 取代并移除。
 */

// ---------------------------------------------------------------------------
// 性能 → 性能测试
// ---------------------------------------------------------------------------

@Composable
fun BenchmarkScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val history by vm.telemetryHistory.collectAsState()
    val t by vm.telemetry.collectAsState()
    val adb by vm.adbState.collectAsState()
    val settings by vm.settings.collectAsState()
    val scope = rememberCoroutineScope()

    var windowIndex by remember { mutableIntStateOf(0) } // 0 近 10 分钟 1 近 1 小时 2 全部
    var shellOutput by remember { mutableStateOf<String?>(null) }
    var shellCommand by remember { mutableStateOf("") }

    val windowMs = when (windowIndex) {
        0 -> 10 * 60_000L
        1 -> 60 * 60_000L
        else -> 0L
    }
    val samples: List<TelemetrySample> = remember(history, windowMs) {
        val ref = history.lastOrNull()?.timestampMs ?: System.currentTimeMillis()
        if (windowMs == 0L) history else history.filter { it.timestampMs >= ref - windowMs }
    }
    val fpsValues = samples.mapNotNull { it.fps }
    val frameTimeValues = samples.mapNotNull { it.frameTimeMs }
    val cpuValues = samples.mapNotNull { it.cpuUsage }
    val gpuValues = samples.mapNotNull { it.gpuUsage }
    val tempValues = samples.map { it.batteryTempC }
    val spanMinutes = if (samples.size < 2) 0L else
        (samples.last().timestampMs - samples.first().timestampMs) / 60_000
    val perApp = remember(samples) {
        samples.groupBy { it.packageName.ifBlank { "未知来源" } }
            .map { (pkg, list) -> Triple(pkg, list.size, list.mapNotNull { it.fps }) }
            .sortedByDescending { it.second }
    }

    CategoryList {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SpatialSegmentedPill(
                    options = listOf("近 10 分钟", "近 1 小时", "全部样本"),
                    selectedIndex = windowIndex,
                    onSelect = { windowIndex = it }
                )
                SpatialActionButton(
                    text = "立即采样",
                    icon = Icons.Rounded.Speed,
                    compact = true,
                    onClick = { scope.launch { vm.container.refreshTelemetryOnce() } }
                )
                SpatialActionButton(
                    text = "重建能力矩阵",
                    icon = Icons.Rounded.AutoAwesome,
                    compact = true,
                    onClick = { vm.refreshPermissionsAndCapabilities() }
                )
            }
        }

        item {
            SectionCard(
                title = "会话采样统计",
                subtitle = "数据来自守护服务每 ~${settings.telemetryIntervalMs / 1000} 秒落库的 telemetry_samples"
            ) {
                if (samples.isEmpty()) {
                    GlassEmptyState(
                        title = "当前窗口没有采样样本",
                        subtitle = "守护服务需要运行一段时间才会累积历史样本；点上方「立即采样」可刷新实时值，历史趋势仍需等待落库。",
                        icon = Icons.Rounded.Speed,
                        actionLabel = "立即采样",
                        onAction = { scope.launch { vm.container.refreshTelemetryOnce() } }
                    )
                } else {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SpatialMetricTile("样本数", "${samples.size}", "跨度 $spanMinutes 分钟", modifier = Modifier.weight(1f))
                        SpatialMetricTile(
                            title = "平均帧率",
                            value = metric(average(fpsValues)),
                            subtitle = "最低 " + metric(fpsValues.minOrNull()),
                            accent = tokens.accentCyan,
                            modifier = Modifier.weight(1f)
                        )
                        SpatialMetricTile(
                            title = "平均帧时间",
                            value = metric(average(frameTimeValues), " ms"),
                            subtitle = "峰值 " + metric(frameTimeValues.maxOrNull(), " ms"),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SpatialMetricTile("CPU 平均", metric(average(cpuValues), "%"), "峰值 " + metric(cpuValues.maxOrNull(), "%"), modifier = Modifier.weight(1f))
                        SpatialMetricTile("GPU 平均", metric(average(gpuValues), "%"), "峰值 " + metric(gpuValues.maxOrNull(), "%"), modifier = Modifier.weight(1f))
                        SpatialMetricTile(
                            title = "温度区间",
                            value = "%.1f°C".format(tempValues.maxOrNull() ?: 0f),
                            subtitle = "均 %.1f°C".format(average(tempValues)),
                            accent = if ((tempValues.maxOrNull() ?: 0f) >= 40f) tokens.accentAmber else null,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("帧率趋势（样本 fps）", style = MaterialTheme.typography.labelMedium, color = tokens.textSecondary)
                    SpatialSparklineChart(fpsValues, tokens.accentCyan)
                    Text("帧时间趋势（ms，越低越好）", style = MaterialTheme.typography.labelMedium, color = tokens.textSecondary)
                    SpatialSparklineChart(frameTimeValues, tokens.textPrimary)
                    Text("CPU 占用趋势（%）", style = MaterialTheme.typography.labelMedium, color = tokens.textSecondary)
                    SpatialSparklineChart(cpuValues, tokens.textTertiary, minValue = 0f, maxValue = 100f)
                }
            }
        }

        item {
            SectionCard(title = "实时快照", subtitle = "来自 RealTelemetryCollector 的最近一次采样") {
                InfoRow("前台应用", t.foregroundAppLabel.ifBlank { t.foregroundPackage.ifBlank { "--" } })
                InfoRow("显示刷新率", "%.1f Hz".format(t.currentRefreshRateHz))
                InfoRow("渲染分辨率", if (t.renderWidth > 0) "${t.renderWidth}×${t.renderHeight}" else "--")
                InfoRow("CPU 占用 / 频率", "${t.cpuUsageLabel} · ${t.cpuFreqMhz} MHz")
                InfoRow("GPU 占用 / 频率", "${t.gpuUsagePercent?.let { "%.1f%%".format(it) } ?: "--"} · ${t.gpuFreqMhz?.let { "$it MHz" } ?: "--"}")
                InfoRow("内存占用", "${formatSize(t.ramUsedBytes)} / ${formatSize(t.ramTotalBytes)}")
                InfoRow("热状态", "${t.thermalStatusLabel} · 电池 %.1f°C / SoC %.1f°C".format(t.batteryTempC, t.socTempC))
                InfoRow("已开机", formatUptime(t.uptimeSeconds))
            }
        }

        item {
            SectionCard(
                title = "样本按前台应用分布",
                subtitle = "同一批样本按上报的 foregroundPackage 归组，用于对比不同应用的负载"
            ) {
                if (perApp.isEmpty()) {
                    Text("当前窗口没有样本，无法归组。", style = MaterialTheme.typography.bodyMedium, color = tokens.textSecondary)
                } else {
                    perApp.forEachIndexed { index, (pkg, count, fps) ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(pkg, style = MaterialTheme.typography.bodySmall, color = tokens.textPrimary, modifier = Modifier.weight(1f))
                            Text("$count 样本", style = MaterialTheme.typography.labelMedium, color = tokens.textTertiary)
                            Spacer(Modifier.width(10.dp))
                            StatusChip("平均 " + metric(average(fps), " fps"), tokens.textSecondary)
                        }
                        if (index != perApp.lastIndex) {
                            HorizontalDivider(color = tokens.divider, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "原始数据采集 (dumpsys)",
                subtitle = "通过统一指令网关执行只读 shell 命令，输出原样展示，不做美化或编造"
            ) {
                if (adb != AdbConnectionState.CONNECTED) {
                    PermissionRequiredCard(
                        title = "采集 dumpsys 需要 ADB 连接",
                        description = "当前 ADB 状态：${adbLabel(adb)}。连接后可直接抓取热状态、合成器与 gfxinfo 原始输出。",
                        actionLabel = "连接 ADB",
                        isAdbRequirement = true,
                        onGrantClick = { vm.connectAdb() }
                    )
                } else {
                    val runShell: (String) -> Unit = { cmd ->
                        shellCommand = cmd
                        shellOutput = "正在执行: $cmd …"
                        vm.runAdbCommand(cmd, "BENCHMARK") { output ->
                            shellOutput = output.ifBlank { "命令无输出（退出码 0）" }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SpatialActionButton("热状态", icon = Icons.Rounded.Terminal, compact = true, onClick = { runShell("dumpsys thermalservice") })
                        SpatialActionButton("合成器层", icon = Icons.Rounded.Terminal, compact = true, onClick = { runShell("dumpsys SurfaceFlinger --list") })
                        SpatialActionButton("渲染属性", icon = Icons.Rounded.Terminal, compact = true, onClick = { runShell("getprop | grep -i oculus") })
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val fgPkg = t.foregroundPackage
                        SpatialActionButton(
                            text = "gfxinfo 帧统计",
                            icon = Icons.Rounded.Terminal,
                            compact = true,
                            enabled = fgPkg.isNotBlank(),
                            onClick = { runShell("dumpsys gfxinfo $fgPkg framestats") }
                        )
                        SpatialActionButton(
                            text = "最近 logcat",
                            icon = Icons.Rounded.Terminal,
                            compact = true,
                            onClick = { runShell("logcat -d -t 120") }
                        )
                        SpatialActionButton(
                            text = "控制器状态",
                            icon = Icons.Rounded.Terminal,
                            compact = true,
                            onClick = { runShell("dumpsys input | grep -i -E 'controller|hand'") }
                        )
                    }
                    if (t.foregroundPackage.isBlank()) {
                        Text(
                            "「gfxinfo 帧统计」需要先识别到前台包名，当前未识别到。",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textTertiary
                        )
                    }
                    val output = shellOutput
                    if (output != null) {
                        Spacer(Modifier.height(10.dp))
                        Text("命令: $shellCommand", style = MaterialTheme.typography.labelMedium, color = tokens.textTertiary)
                        Text(
                            output,
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textPrimary,
                            maxLines = 20,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        item {
            UnsupportedCapabilityBanner(
                title = "逐应用实测 FPS / 掉帧率评分",
                reason = "本页帧率来自系统采样（守护服务上报的显示刷新率与实际渲染统计），不是 OVRMetrics 的逐帧 eye-buffer 统计，" +
                    "因此不生成「跑分」。要做逐应用实测帧率，需要接入 OVRMetrics Tool 或解析 gfxinfo framestats，目前尚未实现。"
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 性能 → 性能分析报告
// ---------------------------------------------------------------------------

@Composable
fun PerfReportScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val t by vm.telemetry.collectAsState()
    val history by vm.telemetryHistory.collectAsState()
    val profiles by vm.profiles.collectAsState()
    val lastResult by vm.lastApplyResult.collectAsState()
    val usage by vm.usageSummary.collectAsState()
    val perms by vm.permissions.collectAsState()
    val scope = rememberCoroutineScope()

    val info = vm.staticInfo
    var confirmClear by remember { mutableStateOf(false) }
    val usageGranted = perms.firstOrNull { it.key == "usage_stats" }?.granted ?: false

    val spanMinutes = if (history.size < 2) 0L else
        (history.last().timestampMs - history.first().timestampMs) / 60_000
    val avgFps = average(history.mapNotNull { it.fps })
    val avgFrameTime = average(history.mapNotNull { it.frameTimeMs })
    val maxTemp = history.map { it.batteryTempC }.maxOrNull()
    val avgCpu = average(history.mapNotNull { it.cpuUsage })
    val appliedProfileName = lastResult?.let { res ->
        profiles.firstOrNull { it.id == res.profileId }?.name ?: res.profileId
    }

    CategoryList {
        item {
            SectionCard(title = "设备指纹", subtitle = "来自 CapabilityService.detectStaticInfo()，非固定文案") {
                InfoRow("机型", info.questModel.displayName)
                InfoRow("设备名", info.customDeviceName.ifBlank { info.systemDeviceName.ifBlank { "--" } })
                InfoRow("Android / SDK", "${info.androidVersion} (API ${info.sdkInt})")
                InfoRow("系统版本", info.firmwareBuild.ifBlank { "--" })
                InfoRow("安全补丁", info.securityPatch.ifBlank { "--" })
                InfoRow("SoC / 主板", "${info.socModel.ifBlank { "--" }} · ${info.hardwareBoard.ifBlank { "--" }}")
                InfoRow("内存 / 存储", "${formatSize(info.totalRamBytes)} / ${formatSize(info.totalStorageBytes)}")
                InfoRow("原生单眼分辨率", "${info.questModel.nativeEyeWidth}×${info.questModel.nativeEyeHeight}")
                InfoRow("硬件上限", "CPU Level ${info.questModel.maxCpuLevel} · GPU Level ${info.questModel.maxGpuLevel}")
            }
        }

        item {
            SectionCard(
                title = "实时状态",
                subtitle = formatUptime(t.uptimeSeconds) + " 前开机 · 采样于 " + (if (t.timestampMs > 0) "刚刚" else "尚未采集")
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpatialMetricTile("CPU", t.cpuUsageLabel, "${t.cpuFreqMhz} MHz", modifier = Modifier.weight(1f))
                    SpatialMetricTile(
                        title = "GPU",
                        value = t.gpuUsagePercent?.let { "%.1f%%".format(it) } ?: "--",
                        subtitle = t.gpuFreqMhz?.let { "$it MHz" } ?: "不可读",
                        modifier = Modifier.weight(1f)
                    )
                    SpatialMetricTile("刷新率", "%.0f Hz".format(t.currentRefreshRateHz), "帧时间 " + (t.frameTimeMs?.let { "%.1f ms".format(it) } ?: "--"), modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpatialMetricTile(
                        title = "电池温度",
                        value = "%.1f°C".format(t.batteryTempC),
                        subtitle = "SoC %.1f°C".format(t.socTempC),
                        accent = if (t.batteryTempC >= 40f) tokens.accentAmber else null,
                        modifier = Modifier.weight(1f)
                    )
                    SpatialMetricTile(
                        title = "电量",
                        value = "${t.batteryPercent}%",
                        subtitle = if (t.isCharging) "充电中 · ${t.chargeSource}" else (t.estimatedRemainingMinutes?.let { "约 $it 分钟" } ?: "估算不可用"),
                        modifier = Modifier.weight(1f)
                    )
                    SpatialMetricTile(
                        title = "内存",
                        value = "${t.ramUsedBytes / 1048576} MB",
                        subtitle = "共 ${formatSize(t.ramTotalBytes)}",
                        modifier = Modifier.weight(1f)
                    )
                }
                InfoRow("热状态", t.thermalStatusLabel)
                InfoRow("前台应用", t.foregroundAppLabel.ifBlank { t.foregroundPackage.ifBlank { "--" } })
                InfoRow("渲染分辨率", if (t.renderWidth > 0) "${t.renderWidth}×${t.renderHeight}" else "--")
                InfoRow("ADB", adbLabel(t.adbState))
            }
        }

        item {
            SectionCard(title = "会话历史统计", subtitle = "守护服务保留最近 7 天、最多 120 个样本") {
                if (history.isEmpty()) {
                    GlassEmptyState(
                        title = "还没有历史样本",
                        subtitle = "守护服务运行后会每 ~10 秒落库一条采样。也可以先立即采集一次实时数据。",
                        icon = Icons.Rounded.WarningAmber,
                        actionLabel = "立即采样",
                        onAction = { scope.launch { vm.container.refreshTelemetryOnce() } }
                    )
                } else {
                    InfoRow("样本数 / 跨度", "${history.size} 条 / $spanMinutes 分钟")
                    InfoRow("平均帧率", metric(avgFps, " fps"), valueColor = tokens.accentCyan)
                    InfoRow("平均帧时间", metric(avgFrameTime, " ms"))
                    InfoRow("平均 CPU 占用", metric(avgCpu, "%"))
                    InfoRow("峰值电池温度", maxTemp?.let { "%.1f°C".format(it) } ?: "--")
                    InfoRow("首个样本时间", java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(history.first().timestampMs)))
                    InfoRow("最近样本时间", java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(history.last().timestampMs)))
                    Spacer(Modifier.height(8.dp))
                    Text("帧率样本趋势", style = MaterialTheme.typography.labelMedium, color = tokens.textSecondary)
                    SpatialSparklineChart(history.mapNotNull { it.fps }, tokens.accentCyan)
                }
            }
        }

        item {
            SectionCard(title = "最近一次配置应用", subtitle = "来自 QuestCommandGateway 的真实回读结果") {
                val res = lastResult
                if (res == null) {
                    Text(
                        "本次会话还没有应用过优化配置。到「自定义配置」或「推荐配置库」应用一次后会在此汇总回读结果。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textSecondary
                    )
                } else {
                    InfoRow("方案", appliedProfileName ?: "--")
                    InfoRow("结果", if (res.success) "成功，属性已回读验证" else "失败", valueColor = if (res.success) tokens.accentGreen else tokens.accentRed)
                    InfoRow("生效属性", "${res.appliedProps.size} 项")
                    InfoRow("回读属性", "${res.verifiedProps.size} 项")
                    res.error?.let { InfoRow("错误", it, valueColor = tokens.accentRed) }
                    res.warnings.forEach { warning ->
                        Text("⚠ $warning", style = MaterialTheme.typography.bodySmall, color = tokens.accentAmber)
                    }
                    res.verifiedProps.forEach { (key, value) ->
                        Text("• $key = ${value.ifBlank { "(默认)" }}", style = MaterialTheme.typography.bodySmall, color = tokens.accentCyan)
                    }
                }
            }
        }

        item {
            SectionCard(title = "配置库存量", subtitle = "按评分排序，取前 5 套") {
                if (profiles.isEmpty()) {
                    Text("配置库为空。", style = MaterialTheme.typography.bodyMedium, color = tokens.textSecondary)
                } else {
                    profiles.sortedByDescending { it.rating }.take(5).forEach { p ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(p.name, style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary, modifier = Modifier.weight(1f))
                            StatusChip(sourceLabel(p.source), tokens.textSecondary)
                            if (p.rating > 0f) {
                                StatusChip("★ %.1f".format(p.rating), tokens.accentAmber)
                            }
                        }
                    }
                }
            }
        }

        item {
            SectionCard(title = "使用统计摘要", subtitle = "需授予使用情况访问权限，否则不展示任何数字") {
                if (!usageGranted) {
                    PermissionRequiredCard(
                        title = "未授予使用情况访问权限",
                        description = "Android 要求用户手动授权后才能读取应用使用时长；未授权时本页不会伪造排行。",
                        actionLabel = "前往授权",
                        onGrantClick = { vm.openPermission("usage_stats") }
                    )
                } else {
                    InfoRow("统计周期", usage.periodLabel)
                    InfoRow("总时长", "${usage.totalDurationMs / 60_000} 分钟")
                    InfoRow("有记录应用数", "${usage.appUsageRanking.size}")
                    usage.appUsageRanking.take(5).forEachIndexed { index, entry ->
                        InfoRow(
                            "${index + 1}. ${entry.label.ifBlank { entry.packageName }}",
                            "${entry.durationMs / 60_000} 分钟 · ${entry.launchCount} 次"
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    SpatialActionButton("统计近 7 天", compact = true, onClick = { vm.loadUsageStats(7, "近 7 天") })
                }
            }
        }

        item {
            SectionCard(title = "设备告警", subtitle = "由采样器在超温/低电/断连等条件下生成") {
                if (t.alerts.isEmpty()) {
                    Text("当前没有告警。", style = MaterialTheme.typography.bodyMedium, color = tokens.textSecondary)
                } else {
                    t.alerts.forEach { alert ->
                        val color = when (alert.severity) {
                            AlertSeverity.INFO -> tokens.accentCyan
                            AlertSeverity.WARNING -> tokens.accentAmber
                            AlertSeverity.CRITICAL -> tokens.accentRed
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(alert.title, style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                                Text(alert.detail, style = MaterialTheme.typography.bodySmall, color = tokens.textTertiary)
                            }
                            StatusChip(
                                label = when (alert.severity) {
                                    AlertSeverity.INFO -> "提示"
                                    AlertSeverity.WARNING -> "警告"
                                    AlertSeverity.CRITICAL -> "严重"
                                },
                                color = color
                            )
                        }
                        HorizontalDivider(color = tokens.divider)
                    }
                }
            }
        }

        item {
            SectionCard(title = "维护", subtitle = "采样与历史数据都写入本地 Room 数据库") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpatialActionButton(
                        text = "立即采样并刷新",
                        icon = Icons.Rounded.Refresh,
                        compact = true,
                        onClick = { scope.launch { vm.container.refreshTelemetryOnce() } }
                    )
                    SpatialActionButton(
                        text = "重建能力矩阵",
                        icon = Icons.Rounded.AutoAwesome,
                        compact = true,
                        onClick = { vm.refreshPermissionsAndCapabilities() }
                    )
                    SpatialActionButton(
                        text = "刷新应用列表",
                        icon = Icons.Rounded.Refresh,
                        compact = true,
                        onClick = { vm.refreshApps() }
                    )
                }
                Spacer(Modifier.height(10.dp))
                SpatialActionButton(
                    text = "清除历史采样样本",
                    icon = Icons.Rounded.Delete,
                    compact = true,
                    accent = tokens.accentRed,
                    onClick = { confirmClear = true }
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "清除只影响本机 telemetry_samples 历史记录，不影响配置库与设备参数。",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textTertiary
                )
            }
        }
    }

    if (confirmClear) {
        DangerousConfirmDialog(
            title = "清除全部历史采样？",
            message = "将删除 telemetry_samples 中的 ${history.size} 条记录，历史趋势图会清空，配置库与设备参数不受影响。",
            confirmLabel = "清除",
            onConfirm = {
                scope.launch { vm.container.database.telemetrySampleDao().clearAll() }
                confirmClear = false
            },
            onDismiss = { confirmClear = false }
        )
    }
}

// ---------------------------------------------------------------------------
// 私有辅助
// ---------------------------------------------------------------------------

private fun average(values: List<Float>): Float? =
    values.takeIf { it.isNotEmpty() }?.average()?.toFloat()

private fun metric(value: Float?, unit: String = ""): String =
    value?.let { "%.1f%s".format(it, unit) } ?: "暂不可用"

private fun adbLabel(state: AdbConnectionState): String = when (state) {
    AdbConnectionState.DISCONNECTED -> "未连接"
    AdbConnectionState.CONNECTING -> "连接中"
    AdbConnectionState.CONNECTED -> "已连接"
    AdbConnectionState.UNAUTHORIZED -> "未授权（请在头显内确认调试授权）"
    AdbConnectionState.ERROR -> "连接错误"
}

private fun sourceLabel(source: String): String = when (source) {
    "OFFICIAL_PRESET" -> "官方预设"
    "COMMUNITY" -> "社区方案"
    "BENCHMARK" -> "测试生成"
    "USER" -> "我的方案"
    else -> source
}
