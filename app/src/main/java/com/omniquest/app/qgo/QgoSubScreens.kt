package com.omniquest.app.qgo

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.SensorsOff
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.ui.VisionButtonStyle
import com.omniquest.app.ui.VisionChevronTrailing
import com.omniquest.app.ui.VisionContentList
import com.omniquest.app.ui.VisionGlassActionButton
import com.omniquest.app.ui.VisionGroup
import com.omniquest.app.ui.VisionHeroStatusCard
import com.omniquest.app.ui.VisionRow
import com.omniquest.app.ui.VisionSliderTableRow
import com.omniquest.app.ui.VisionStatusBadge
import com.omniquest.app.ui.VisionToggleRow
import com.omniquest.app.ui.VisionTokens
import com.omniquest.app.ui.openToolWindow
import com.omniquest.core.model.InstalledAppInfo
import com.omniquest.core.model.QuestModel
import dev.questui.QuestSegmentedControl
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 2. 配置库（Horizon Home 专属优化 + 全局一键预设 + 内置/云端热门游戏配置库）
 */
@Composable
internal fun QgoProfilesTab(
    config: QgoConfig,
    questModel: QuestModel,
    apps: List<InstalledAppInfo>,
    controller: QgoController,
    onEditHome: () -> Unit,
    onNotice: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val installedPkgs = remember(apps) { apps.map { it.packageName }.toSet() }
    val catalog = remember(questModel, config.cloudCatalog, apps) {
        (config.cloudCatalog + QgoPresetCatalog.forInstalledApps(questModel, apps)).distinctBy { it.packageName }
    }
    var showCloudSyncModal by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        VisionContentList {
            // Horizon Home 优化入口
            item(key = "prof_home") {
                VisionGroup("Horizon OS 主界面优化") {
                    VisionRow(
                        icon = Icons.Rounded.Home,
                        iconTint = VisionTokens.Blue,
                        title = "Horizon Home 环境画质",
                        subtitle = "${config.homeProfile.tier.badge} · ${config.homeProfile.compactSummary()}",
                        onClick = onEditHome,
                        trailing = { VisionChevronTrailing("编辑") }
                    )
                }
            }

            // 全局通用预设一键下发
            item(key = "prof_global") {
                val tiers = listOf(QgoTier.BATTERY, QgoTier.BALANCED, QgoTier.HD, QgoTier.HD_PLUS, QgoTier.PERFORMANCE)
                VisionGroup("全局即时预设 (${questModel.displayName})") {
                    tiers.forEachIndexed { idx, tier ->
                        val p = QgoPresetCatalog.buildTierProfile(QgoConfig.PACKAGE_HOME, tier, questModel)
                        VisionRow(
                            icon = Icons.Rounded.AutoAwesome,
                            iconTint = VisionTokens.Green,
                            title = "${tier.label} (${tier.badge})",
                            subtitle = p.compactSummary(),
                            showDivider = idx < tiers.lastIndex,
                            trailing = {
                                VisionGlassActionButton("立即应用", onClick = {
                                    scope.launch {
                                        val res = controller.applyGameProfile(p, "全局即时预设", "配置库一键应用")
                                        onNotice(res.fold(
                                            onSuccess = { "已全局应用 ${tier.label}" },
                                            onFailure = { "应用失败：${it.message}" }
                                        ))
                                    }
                                })
                            }
                        )
                    }
                }
            }

            // 内置 + 云端游戏配置库
            item(key = "prof_catalog") {
                VisionGroup(
                    title = "热门游戏推荐配置 (${catalog.size})",
                    trailingHeader = {
                        VisionGlassActionButton("同步云端源", icon = Icons.Rounded.CloudDownload, onClick = { showCloudSyncModal = true })
                    }
                ) {
                    catalog.forEachIndexed { idx, entry ->
                        val isInstalled = entry.packageName in installedPkgs
                        val best = entry.tiers[QgoPresetCatalog.recommendedTier(entry.packageName, entry.gameTitle)] ?: entry.tiers.values.firstOrNull()
                        VisionRow(
                            title = entry.gameTitle,
                            subtitle = "${best?.compactSummary().orEmpty()} · ${entry.notes}",
                            showDivider = idx < catalog.lastIndex,
                            leading = {
                                QgoAppIconBadge(
                                    packageName = entry.packageName,
                                    label = entry.gameTitle,
                                    size = 36.dp,
                                    cornerRadius = 9.dp
                                )
                            },
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (!isInstalled) VisionStatusBadge("未安装", VisionTokens.TextSecondary)
                                    if (best != null) {
                                        VisionGlassActionButton("导入", style = if (isInstalled) VisionButtonStyle.Primary else VisionButtonStyle.Secondary, onClick = {
                                            controller.saveGameProfile(best.copy(packageName = entry.packageName))
                                            onNotice("已导入 ${entry.gameTitle} 推荐配置 (${best.tier.badge})")
                                        })
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }

        if (showCloudSyncModal) {
            QgoTextInputModal(
                title = "同步云端配置库",
                message = "输入返回 QgoCatalogEntry JSON 数组的 HTTPS 地址，同步后将自动合并到配置库",
                placeholder = "https://example.com/omniboost-profiles.json",
                initialValue = config.cloudRepoUrl,
                confirmLabel = "立即同步",
                onConfirm = { url ->
                    showCloudSyncModal = false
                    scope.launch {
                        val res = controller.syncCloudProfiles(url)
                        onNotice(res.getOrElse { "同步失败：${it.message}" })
                    }
                },
                onDismiss = { showCloudSyncModal = false }
            )
        }
    }
}

/**
 * 3. 录屏增强（模块 5）
 */
@Composable
internal fun QgoRecordingTab(
    config: QgoConfig,
    controller: QgoController,
    onNotice: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var draft by remember(config.captureSettings) { mutableStateOf(config.captureSettings) }

    VisionContentList {
        item(key = "rec_hero") {
            VisionHeroStatusCard(
                icon = Icons.Rounded.Videocam,
                accent = if (config.captureSettings.activeOverride) VisionTokens.Green else VisionTokens.Blue,
                title = if (config.captureSettings.activeOverride) config.captureSettings.presetName else "系统默认录屏参数",
                badgeText = if (config.captureSettings.activeOverride) "已增强" else "默认",
                subtitle = "${draft.width}×${draft.height} · ${draft.bitrateMbps} Mbps · ${draft.eyeMode.label}",
                trailing = {
                    if (config.captureSettings.activeOverride) {
                        VisionGlassActionButton("恢复默认", VisionButtonStyle.Destructive, onClick = {
                            scope.launch {
                                val r = controller.resetCaptureSettings()
                                onNotice(if (r.isSuccess) "已恢复系统默认录屏参数" else "恢复失败：${r.exceptionOrNull()?.message}")
                            }
                        })
                    }
                }
            )
        }

        item(key = "rec_presets") {
            val presets = remember { QgoPresetCatalog.recordingPresets() }
            VisionGroup("一键录屏预设") {
                presets.forEachIndexed { idx, preset ->
                    VisionRow(
                        title = preset.presetName,
                        subtitle = "${preset.width}×${preset.height} · ${preset.bitrateMbps} Mbps · ${preset.eyeMode.label}",
                        showDivider = idx < presets.lastIndex,
                        trailing = {
                            VisionGlassActionButton("应用", onClick = {
                                draft = preset
                                scope.launch {
                                    val r = controller.applyCaptureSettings(preset)
                                    onNotice(if (r.isSuccess) "已应用录屏预设：${preset.presetName}" else "写入失败：${r.exceptionOrNull()?.message}")
                                }
                            })
                        }
                    )
                }
            }
        }

        item(key = "rec_custom") {
            VisionGroup(
                title = "自定义录屏参数",
                trailingHeader = {
                    VisionGlassActionButton("写入参数", VisionButtonStyle.Primary, onClick = {
                        scope.launch {
                            val r = controller.applyCaptureSettings(draft.copy(presetName = "自定义 ${draft.width}×${draft.height}"))
                            onNotice(if (r.isSuccess) "已写入自定义录屏参数" else "写入失败：${r.exceptionOrNull()?.message}")
                        }
                    })
                }
            ) {
                VisionSliderTableRow(
                    title = "视频码率",
                    valueLabel = "${draft.bitrateMbps} Mbps",
                    value = draft.bitrateMbps.toFloat(),
                    valueRange = 15f..100f,
                    steps = 16,
                    showDivider = true,
                    onValueChange = { draft = draft.copy(bitrateMbps = (it / 5f).roundToInt() * 5) }
                )
                VisionToggleRow(
                    title = "满帧率录制 (Full-Rate Capture)",
                    subtitle = "开启后按屏幕刷新率同步捕获，画面更丝滑但功耗略增",
                    checked = draft.fullRateCapture,
                    showDivider = true,
                    onCheckedChange = { draft = draft.copy(fullRateCapture = it) }
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("录制眼别", color = VisionTokens.TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(0.5f))
                    QuestSegmentedControl(
                        labels = QgoCaptureEye.entries.map { it.label },
                        selected = QgoCaptureEye.entries.indexOf(draft.eyeMode),
                        onSelect = { draft = draft.copy(eyeMode = QgoCaptureEye.entries[it]) },
                        modifier = Modifier.weight(1.5f)
                    )
                }
            }
        }
    }
}

/**
 * 4. 性能浮窗 HUD + 单局帧率与功耗复盘（模块 6 + Scene 复盘增强）
 */
@Composable
internal fun QgoHudTab(
    vm: OmniQuestViewModel,
    controller: QgoController,
    onNotice: (String) -> Unit
) {
    val overlayCfg by vm.overlayConfig.collectAsState()
    val hudVisible by com.omniquest.app.service.SpatialOverlayService.visible.collectAsState()
    val config by controller.config.collectAsState()
    val runtime by controller.runtime.collectAsState()
    var inspectingReport by remember { mutableStateOf<QgoSessionReport?>(null) }

    Box(Modifier.fillMaxSize()) {
        VisionContentList {
            item(key = "hud_hero") {
                VisionHeroStatusCard(
                    icon = Icons.Rounded.MonitorHeart,
                    accent = if (hudVisible) VisionTokens.Green else VisionTokens.Blue,
                    title = if (hudVisible) "性能浮窗 HUD 运行中" else "性能浮窗 HUD 已关闭",
                    badgeText = if (runtime.isRecordingSession) "复盘录制中" else null,
                    badgeColor = VisionTokens.Red,
                    subtitle = if (runtime.isRecordingSession) {
                        "正在记录：${runtime.recordingSessionLabel}"
                    } else {
                        "显示刷新率、CPU/GPU 负载、温度与电量；Quest 上固定在 OmniQuest 主窗口顶部"
                    },
                    trailing = {
                        VisionGlassActionButton(
                            label = if (hudVisible) "关闭浮窗" else "立即显示",
                            style = if (hudVisible) VisionButtonStyle.Destructive else VisionButtonStyle.Primary,
                            onClick = { vm.setPerformanceHudVisible(!hudVisible) }
                        )
                    }
                )
            }

            item(key = "hud_metrics") {
                VisionGroup("浮窗显示指标") {
                    VisionToggleRow("FPS 帧率", checked = overlayCfg.showFps, showDivider = true, onCheckedChange = { v -> vm.updateOverlayConfig(overlayCfg.copy(showFps = v)) })
                    VisionToggleRow("CPU 负载", checked = overlayCfg.showCpu, showDivider = true, onCheckedChange = { v -> vm.updateOverlayConfig(overlayCfg.copy(showCpu = v)) })
                    VisionToggleRow("GPU 负载", checked = overlayCfg.showGpu, showDivider = true, onCheckedChange = { v -> vm.updateOverlayConfig(overlayCfg.copy(showGpu = v)) })
                    VisionToggleRow("内存占用", checked = overlayCfg.showMemory, showDivider = true, onCheckedChange = { v -> vm.updateOverlayConfig(overlayCfg.copy(showMemory = v)) })
                    VisionToggleRow("电池与温度", checked = overlayCfg.showBattery, showDivider = true, onCheckedChange = { v -> vm.updateOverlayConfig(overlayCfg.copy(showBattery = v, showTemp = v)) })
                    VisionSliderTableRow(
                        title = "浮窗背景不透明度",
                        valueLabel = "${(overlayCfg.opacity * 100).roundToInt()}%",
                        value = overlayCfg.opacity,
                        valueRange = 0.25f..0.95f,
                        onValueChange = { v -> vm.updateOverlayConfig(overlayCfg.copy(opacity = v)) }
                    )
                }
            }

            // 单局帧率与功耗复盘（纯 Shizuku 免 Root）
            item(key = "hud_sessions") {
                val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
                VisionGroup(
                    title = "单局帧率与功耗复盘 (${config.sessionReports.size})",
                    trailingHeader = {
                        VisionGlassActionButton(
                            label = if (runtime.isRecordingSession) "结束并保存" else "手动开始录制",
                            style = if (runtime.isRecordingSession) VisionButtonStyle.Destructive else VisionButtonStyle.Secondary,
                            onClick = {
                                if (runtime.isRecordingSession) {
                                    val rep = controller.stopSessionRecordingAndSave()
                                    onNotice(if (rep != null) "已生成复盘报告：平均 ${rep.avgFps.roundToInt()} FPS" else "采样时长不足，未生成报告")
                                } else {
                                    controller.startSessionRecording(
                                        runtime.activeAppliedPackage ?: "manual.session",
                                        runtime.activeAppliedBadge,
                                        "手动录制"
                                    )
                                    onNotice("已开始录制帧率、温度与功耗曲线")
                                }
                            }
                        )
                    }
                ) {
                    VisionToggleRow(
                        title = "启动游戏自动记录帧率与功耗",
                        subtitle = "退出返回主界面后自动生成平均 FPS、1% Low 帧、最高温度与功耗报告",
                        checked = config.autoRecordSession,
                        showDivider = config.sessionReports.isNotEmpty(),
                        onCheckedChange = { v -> controller.updateConfig { it.copy(autoRecordSession = v) } }
                    )
                    config.sessionReports.take(10).forEachIndexed { idx, rep ->
                        val minStr = "${(rep.durationSeconds / 60).coerceAtLeast(1)} 分钟"
                        VisionRow(
                            title = "${rep.appLabel} (${rep.profileBadge})",
                            subtitle = "${fmt.format(Date(rep.startTimeMs))} · $minStr · 均 ${String.format(Locale.US, "%.1f", rep.avgFps)} FPS · 1% Low ${String.format(Locale.US, "%.1f", rep.onePercentLowFps)} · ${String.format(Locale.US, "%.1f", rep.avgPowerWatts)}W",
                            showDivider = idx < config.sessionReports.take(10).lastIndex,
                            onClick = { inspectingReport = rep },
                            trailing = { VisionChevronTrailing(if (rep.maxSocTempC > 0) "${rep.maxSocTempC.roundToInt()}℃" else "温度未知") }
                        )
                    QgoAdviceRow(rep, config, controller, onNotice)
                    }
                }
            }
        }

        inspectingReport?.let { rep ->
            QgoConfirmModal(
                title = "${rep.appLabel} · 单局复盘报告",
                message = buildString {
                    appendLine("档位：${rep.profileBadge}  ·  时长：${rep.durationSeconds} 秒")
                    appendLine("平均帧率：${String.format(Locale.US, "%.1f", rep.avgFps)} FPS")
                    appendLine("1% Low 帧：${String.format(Locale.US, "%.1f", rep.onePercentLowFps)} FPS  ·  最低：${String.format(Locale.US, "%.1f", rep.minFps)} FPS")
                    appendLine("最高 SoC 温度：${String.format(Locale.US, "%.1f", rep.maxSocTempC)} ℃")
                    append("平均功耗：${String.format(Locale.US, "%.2f", rep.avgPowerWatts)} W")
                },
                confirmLabel = "删除此报告",
                destructive = true,
                onConfirm = {
                    controller.deleteSessionReport(rep.id)
                    inspectingReport = null
                    onNotice("已删除该条复盘报告")
                },
                onDismiss = { inspectingReport = null }
            )
        }
    }
}

/**
 * 5. 工具与诊断（模块 7：距离传感器 / 休眠 / Private DNS + 实时 debug.oculus.* 属性回读）
 */
@Composable
internal fun QgoToolsDiagTab(
    config: QgoConfig,
    runtime: QgoRuntimeState,
    controller: QgoController,
    onNotice: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val logs by controller.applyLogs.collectAsState()
    var showDnsModal by remember { mutableStateOf(false) }
    var showThermalModal by remember { mutableStateOf(false) }
    var showBatteryModal by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        VisionContentList {
            // 纯 Shizuku 性能守护与后台内存清理
            item(key = "tools_guard") {
                VisionGroup("性能守护与内存释放") {
                    VisionRow(
                        icon = Icons.Rounded.CleaningServices,
                        iconTint = VisionTokens.Blue,
                        title = "立即清理后台释放内存",
                        subtitle = "通过 Shizuku 清理非必要后台进程，减少大型 VR 游戏闪退",
                        showDivider = true,
                        trailing = {
                            VisionGlassActionButton("立即清理", VisionButtonStyle.Primary, onClick = {
                                scope.launch {
                                    val r = controller.cleanBackgroundMemory()
                                    onNotice(r.fold(
                                        onSuccess = { it.killedHint },
                                        onFailure = { it.message ?: "清理失败" }
                                    ))
                                }
                            })
                        }
                    )
                    VisionToggleRow(
                        title = "高温自动降档保护（当前阈值 ${config.thermalThresholdC}℃）",
                        subtitle = "SoC 超温时自动从 HD/HD+ 平滑降档为均衡，点击下方调整阈值",
                        checked = config.thermalGuardEnabled,
                        showDivider = true,
                        onCheckedChange = { v -> controller.updateConfig { it.copy(thermalGuardEnabled = v) } }
                    )
                    VisionRow(
                        icon = Icons.Rounded.Thermostat,
                        iconTint = VisionTokens.Amber,
                        title = "温控降档阈值",
                        showDivider = true,
                        onClick = { showThermalModal = true },
                        trailing = { VisionChevronTrailing("${config.thermalThresholdC}℃") }
                    )
                    VisionToggleRow(
                        title = "低电量自动切换续航档（当前阈值 ${config.lowBatteryThresholdPercent}%）",
                        subtitle = "未充电且低于阈值时自动切换续航配置延长游玩时间",
                        checked = config.lowBatteryGuardEnabled,
                        showDivider = true,
                        onCheckedChange = { v -> controller.updateConfig { it.copy(lowBatteryGuardEnabled = v) } }
                    )
                    VisionRow(
                        icon = Icons.Rounded.BatteryAlert,
                        iconTint = VisionTokens.Red,
                        title = "低电量保护阈值",
                        onClick = { showBatteryModal = true },
                        trailing = { VisionChevronTrailing("${config.lowBatteryThresholdPercent}%") }
                    )
                }
            }

            item(key = "tools_sys") {
                VisionGroup("头显系统增强") {
                    VisionToggleRow(
                        title = "禁用距离传感器（摘头显不息屏）",
                        subtitle = "串流 Virtual Desktop 或开发调试时防止短暂摘下头显断连",
                        checked = config.proximitySensorDisabled,
                        showDivider = true,
                        onCheckedChange = { disabled ->
                            scope.launch {
                                val r = controller.setProximitySensorDisabled(disabled)
                                onNotice(if (r.isSuccess) (if (disabled) "已禁用距离传感器" else "已恢复距离传感器") else "设置失败：${r.exceptionOrNull()?.message}")
                            }
                        }
                    )
                    val timeouts = listOf(60_000L to "1分钟", 180_000L to "3分钟", 600_000L to "10分钟", 3_600_000L to "1小时")
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("自动休眠时间", color = VisionTokens.TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(0.5f))
                        QuestSegmentedControl(
                            labels = timeouts.map { it.second },
                            selected = timeouts.indexOfFirst { it.first == config.screenOffTimeoutMs }.coerceAtLeast(1),
                            onSelect = { idx ->
                                scope.launch {
                                    val r = controller.setScreenOffTimeout(timeouts[idx].first)
                                    onNotice(if (r.isSuccess) "休眠时间已设为 ${timeouts[idx].second}" else "设置失败")
                                }
                            },
                            modifier = Modifier.weight(1.5f)
                        )
                    }
                    VisionRow(
                        icon = Icons.Rounded.Dns,
                        iconTint = VisionTokens.Green,
                        title = "Private DNS 去广告",
                        subtitle = if (config.dnsMode == QgoDnsMode.CUSTOM) config.customDnsHost else config.dnsMode.label,
                        onClick = { showDnsModal = true },
                        trailing = { VisionChevronTrailing(config.dnsMode.label) }
                    )
                }
            }

            item(key = "tools_props") {
                VisionGroup(
                    title = "当前系统 debug.oculus.* 实时属性",
                    trailingHeader = {
                        VisionGlassActionButton("重新读取", onClick = {
                            scope.launch {
                                controller.refreshLiveOculusProps()
                                onNotice("已刷新系统属性回读")
                            }
                        })
                    }
                ) {
                    val entries = runtime.liveOculusProps.entries.toList()
                    if (entries.isEmpty()) {
                        VisionRow(title = "暂无实时属性", subtitle = "连接内置 Shizuku 后点击「重新读取」查看当前系统属性（需冷启动 VR 应用后在 VrApi 生效）")
                    } else {
                        entries.forEachIndexed { idx, (k, v) ->
                            VisionRow(
                                title = k.removePrefix("debug.oculus."),
                                showDivider = idx < entries.lastIndex,
                                trailing = { Text(v.ifBlank { "默认" }, color = if (v.isBlank()) VisionTokens.TextTertiary else VisionTokens.Green, fontSize = 14.sp) }
                            )
                        }
                    }
                }
            }

            if (logs.isNotEmpty()) {
                item(key = "tools_logs") {
                    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
                    VisionGroup(
                        title = "最近应用与回读日志 (${logs.size})",
                        trailingHeader = { VisionGlassActionButton("清空", onClick = { controller.clearLogs() }) }
                    ) {
                        logs.take(12).forEachIndexed { idx, log ->
                            VisionRow(
                                title = "${fmt.format(Date(log.timestampMs))} · ${log.appLabel} (${log.profileBadge})",
                                subtitle = log.reason + if (log.warnings.isNotEmpty()) " · ${log.warnings.first()}" else "",
                                showDivider = idx < logs.take(12).lastIndex,
                                trailing = { VisionStatusBadge(if (log.success) "已写入" else "失败", if (log.success) VisionTokens.Green else VisionTokens.Red) }
                            )
                        }
                    }
                }
            }
        }

        if (showDnsModal) {
            QgoPickerModal(
                title = "Private DNS 设置",
                message = "选择加密 DNS（通过内置 Shizuku 写入系统全局配置）",
                options = QgoDnsMode.entries.filter { it != QgoDnsMode.CUSTOM }.map { it.name to it.label },
                selectedId = config.dnsMode.name,
                onSelect = { name ->
                    showDnsModal = false
                    val mode = QgoDnsMode.entries.firstOrNull { it.name == name } ?: return@QgoPickerModal
                    scope.launch {
                        val r = controller.setPrivateDns(mode)
                        onNotice(if (r.isSuccess) "DNS 已切换为 ${mode.label}" else "设置失败：${r.exceptionOrNull()?.message}")
                    }
                },
                onDismiss = { showDnsModal = false }
            )
        }

        if (showThermalModal) {
            QgoPickerModal(
                title = "温控自动降档阈值",
                message = "当 SoC 温度达到此阈值且当前处于高负载档位时，自动降档为均衡",
                options = listOf("52" to "52℃（保守凉爽）", "58" to "58℃（推荐均衡）", "64" to "64℃（宽松性能）"),
                selectedId = config.thermalThresholdC.toString(),
                onSelect = { v ->
                    v?.toIntOrNull()?.let { deg -> controller.updateConfig { it.copy(thermalThresholdC = deg) } }
                    showThermalModal = false
                },
                onDismiss = { showThermalModal = false }
            )
        }

        if (showBatteryModal) {
            QgoPickerModal(
                title = "低电量保护阈值",
                message = "当头显未充电且电量低于此阈值时，自动切换为续航档",
                options = listOf("15" to "15%", "20" to "20%（推荐）", "30" to "30%"),
                selectedId = config.lowBatteryThresholdPercent.toString(),
                onSelect = { v ->
                    v?.toIntOrNull()?.let { pct -> controller.updateConfig { it.copy(lowBatteryThresholdPercent = pct) } }
                    showBatteryModal = false
                },
                onDismiss = { showBatteryModal = false }
            )
        }
    }
}

/**
 * 6. 设置（Shizuku / Auto-Detect / 提示 / JSON 备份与恢复）
 */
@Composable
internal fun QgoSettingsTab(
    vm: OmniQuestViewModel,
    config: QgoConfig,
    runtime: QgoRuntimeState,
    controller: QgoController,
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    var showImportModal by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        VisionContentList {
            item(key = "set_auto") {
                VisionGroup("自动化与权限") {
                    VisionToggleRow(
                        title = "Auto-Detect 无感自动优化",
                        subtitle = "从 Meta 主界面直接启动游戏时自动应用对应画质配置",
                        checked = config.autoDetectEnabled,
                        showDivider = true,
                        onCheckedChange = { v -> controller.updateConfig { it.copy(autoDetectEnabled = v) } }
                    )
                    VisionToggleRow(
                        title = "启动游戏前联动 OmniGuard",
                        subtitle = "通过 OmniGuard 休眠未受保护的 2D 后台，尊重预览模式",
                        checked = config.autoCleanRamOnLaunch,
                        showDivider = true,
                        onCheckedChange = { v -> controller.updateConfig { it.copy(autoCleanRamOnLaunch = v) } }
                    )
                    VisionToggleRow(
                        title = "退出游戏自动恢复 Horizon Home 配置",
                        subtitle = "关闭后将清空覆写恢复系统默认",
                        checked = config.autoRestoreHome,
                        showDivider = true,
                        onCheckedChange = { v -> controller.updateConfig { it.copy(autoRestoreHome = v) } }
                    )
                    VisionToggleRow(
                        title = "配置生效时显示提示文字 (Toast)",
                        checked = config.showApplyToast,
                        showDivider = true,
                        onCheckedChange = { v -> controller.updateConfig { it.copy(showApplyToast = v) } }
                    )
                    VisionRow(
                        title = "无障碍毫秒级检测通道",
                        subtitle = runtime.detectionChannel,
                        trailing = {
                            if (!runtime.accessibilityAutoDetectReady) {
                                VisionGlassActionButton("一键启用", VisionButtonStyle.Primary, onClick = { vm.enableKeyMapperServiceViaShizuku() })
                            } else {
                                VisionStatusBadge("已就绪", VisionTokens.Green)
                            }
                        }
                    )
                }
            }

            item(key = "set_backup") {
                VisionGroup("备份与迁移") {
                    VisionRow(
                        icon = Icons.Rounded.ContentCopy,
                        iconTint = VisionTokens.Blue,
                        title = "导出全部 OmniBoost 配置 JSON",
                        subtitle = "复制到剪贴板，包含全部游戏画质配置、文件夹与录屏参数",
                        showDivider = true,
                        onClick = {
                            val dump = controller.exportBackupJson()
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("omniboost_backup", dump))
                            onNotice("已复制全部 OmniBoost 配置 JSON（${dump.length} 字符）")
                        },
                        trailing = { VisionChevronTrailing() }
                    )
                    VisionRow(
                        title = "导入 OmniBoost 配置 JSON",
                        subtitle = "从剪贴板粘贴备份 JSON 合并恢复",
                        showDivider = true,
                        onClick = { showImportModal = true },
                        trailing = { VisionChevronTrailing() }
                    )
                    VisionRow(
                        title = "打开内置 Shizuku 窗口",
                        subtitle = if (runtime.privilegedReady) "特权通道正常" else "未启动，点击前往启动",
                        onClick = { openToolWindow(context, "shizuku") },
                        trailing = { VisionChevronTrailing() }
                    )
                }
            }
        }

        if (showImportModal) {
            QgoTextInputModal(
                title = "导入 OmniBoost 配置 JSON",
                message = "粘贴之前导出的 JSON 备份内容，将自动合并游戏配置与文件夹",
                placeholder = "在此粘贴 JSON 文本",
                confirmLabel = "开始导入",
                onConfirm = { raw ->
                    showImportModal = false
                    val r = controller.importBackupJson(raw)
                    onNotice(r.getOrElse { "导入失败：${it.message}" })
                },
                onDismiss = { showImportModal = false }
            )
        }
    }
}
