package com.omniquest.app.qgo

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.ui.CleanActionBtn
import com.omniquest.app.ui.openToolWindow
import com.omniquest.core.designsystem.XrSwitch
import com.omniquest.core.model.InstalledAppInfo
import com.omniquest.core.model.QuestModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * CleanMyMac X 风格「游戏调校」嵌入模式右侧详情子页：
 * 无硬边框、无厚重 VisionGroup / VisionHeroStatusCard 卡片，统一使用通透扁平行、极细微光分割线与固定底部操作栏。
 */

@Composable
internal fun QgoEmbeddedProfilesPane(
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
    val tiers = remember { listOf(QgoTier.BATTERY, QgoTier.BALANCED, QgoTier.HD, QgoTier.HD_PLUS, QgoTier.PERFORMANCE) }

    Box(Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                item("home_sec") { QgoFlatSectionLabel("Horizon OS 主界面优化") }
                item("home_row") {
                    QgoFlatActionRow(
                        title = "Horizon Home 环境画质",
                        subtitle = "${config.homeProfile.tier.badge} · ${config.homeProfile.compactSummary()}",
                        trailingText = "编辑",
                        showChevron = true,
                        onClick = onEditHome
                    )
                }

                item("global_sec") { QgoFlatSectionLabel("全局即时预设 (${questModel.displayName})") }
                itemsIndexed(tiers, key = { _, t -> "tier_${t.name}" }) { idx, tier ->
                    val p = remember(tier, questModel) {
                        QgoPresetCatalog.buildTierProfile(QgoConfig.PACKAGE_HOME, tier, questModel)
                    }
                    QgoFlatActionRow(
                        title = "${tier.label} (${tier.badge})",
                        subtitle = p.compactSummary(),
                        showDivider = idx < tiers.lastIndex,
                        trailing = {
                            CleanActionBtn("立即应用") {
                                scope.launch {
                                    val res = controller.applyGameProfile(p, "全局即时预设", "配置库一键应用")
                                    onNotice(res.fold(
                                        onSuccess = { "已全局应用 ${tier.label}" },
                                        onFailure = { "应用失败：${it.message}" }
                                    ))
                                }
                            }
                        }
                    )
                }

                item("catalog_sec") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp, bottom = 4.dp, start = 6.dp, end = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "热门游戏推荐配置 (${catalog.size})",
                            color = Color.White.copy(alpha = 0.56f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                        CleanActionBtn("同步云端源") { showCloudSyncModal = true }
                    }
                }
                itemsIndexed(catalog, key = { _, entry -> "cat_${entry.packageName}" }) { idx, entry ->
                    val isInstalled = entry.packageName in installedPkgs
                    val best = entry.tiers[QgoPresetCatalog.recommendedTier(entry.packageName, entry.gameTitle)] ?: entry.tiers.values.firstOrNull()
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            QgoAppIconBadge(
                                packageName = entry.packageName,
                                label = entry.gameTitle,
                                size = 34.dp,
                                cornerRadius = 9.dp
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = entry.gameTitle,
                                        color = Color.White,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (!isInstalled) {
                                        QgoSoftTag("未安装", Color.White.copy(alpha = 0.52f))
                                    }
                                }
                                Text(
                                    text = "${best?.compactSummary().orEmpty()} · ${entry.notes}",
                                    color = Color.White.copy(alpha = 0.54f),
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (best != null) {
                                CleanActionBtn("导入", primary = isInstalled) {
                                    controller.saveGameProfile(best.copy(packageName = entry.packageName))
                                    onNotice("已导入 ${entry.gameTitle} 推荐配置 (${best.tier.badge})")
                                }
                            }
                        }
                        if (idx < catalog.lastIndex) {
                            QgoFlatDivider(startIndent = 54.dp)
                        }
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

@Composable
internal fun QgoEmbeddedRecordingPane(
    config: QgoConfig,
    controller: QgoController,
    onNotice: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var draft by remember(config.captureSettings) { mutableStateOf(config.captureSettings) }
    val presets = remember { QgoPresetCatalog.recordingPresets() }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            item("rec_status") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (config.captureSettings.activeOverride) config.captureSettings.presetName else "系统默认录屏参数",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            QgoSoftTag(
                                text = if (config.captureSettings.activeOverride) "已增强" else "默认",
                                color = if (config.captureSettings.activeOverride) Color(0xFF34D399) else Color(0xFF38BDF8)
                            )
                        }
                        Text(
                            text = "${draft.width}×${draft.height} · ${draft.bitrateMbps} Mbps · ${draft.eyeMode.label}",
                            color = Color.White.copy(alpha = 0.60f),
                            fontSize = 12.sp
                        )
                    }
                    if (config.captureSettings.activeOverride) {
                        CleanActionBtn("恢复默认") {
                            scope.launch {
                                val r = controller.resetCaptureSettings()
                                onNotice(if (r.isSuccess) "已恢复系统默认录屏参数" else "恢复失败：${r.exceptionOrNull()?.message}")
                            }
                        }
                    }
                }
            }

            item("rec_presets_sec") { QgoFlatSectionLabel("一键录屏预设") }
            itemsIndexed(presets, key = { _, p -> p.presetName }) { idx, preset ->
                QgoFlatActionRow(
                    title = preset.presetName,
                    subtitle = "${preset.width}×${preset.height} · ${preset.bitrateMbps} Mbps · ${preset.eyeMode.label}",
                    showDivider = idx < presets.lastIndex,
                    trailing = {
                        CleanActionBtn("应用") {
                            draft = preset
                            scope.launch {
                                val r = controller.applyCaptureSettings(preset)
                                onNotice(if (r.isSuccess) "已应用录屏预设：${preset.presetName}" else "写入失败：${r.exceptionOrNull()?.message}")
                            }
                        }
                    }
                )
            }

            item("rec_custom_sec") { QgoFlatSectionLabel("自定义录屏参数") }
            item("rec_bitrate") {
                QgoFlatSliderRow(
                    title = "视频码率",
                    valueLabel = "${draft.bitrateMbps} Mbps",
                    value = draft.bitrateMbps.toFloat(),
                    valueRange = 15f..100f,
                    steps = 16,
                    onValueChange = { draft = draft.copy(bitrateMbps = (it / 5f).roundToInt() * 5) }
                )
            }
            item("rec_fullrate") {
                QgoFlatToggleRow(
                    title = "满帧率录制 (Full-Rate Capture)",
                    subtitle = "开启后按屏幕刷新率同步捕获，画面更丝滑但功耗略增",
                    checked = draft.fullRateCapture,
                    onCheckedChange = { draft = draft.copy(fullRateCapture = it) }
                )
            }
            item("rec_eye") {
                QgoFlatChipsRow(
                    title = "录制眼别",
                    labels = QgoCaptureEye.entries.map { it.label },
                    selectedIndex = QgoCaptureEye.entries.indexOf(draft.eyeMode),
                    showDivider = false,
                    onSelect = { draft = draft.copy(eyeMode = QgoCaptureEye.entries[it]) }
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "待写入：${draft.width}×${draft.height} · ${draft.bitrateMbps} Mbps · ${draft.eyeMode.label}",
                color = Color.White.copy(alpha = 0.66f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            CleanActionBtn("写入参数", primary = true) {
                scope.launch {
                    val r = controller.applyCaptureSettings(draft.copy(presetName = "自定义 ${draft.width}×${draft.height}"))
                    onNotice(if (r.isSuccess) "已写入自定义录屏参数" else "写入失败：${r.exceptionOrNull()?.message}")
                }
            }
        }
    }
}

@Composable
internal fun QgoEmbeddedHudPane(
    vm: OmniQuestViewModel,
    controller: QgoController,
    onNotice: (String) -> Unit
) {
    val overlayCfg by vm.overlayConfig.collectAsState()
    val hudVisible by com.omniquest.app.service.SpatialOverlayService.visible.collectAsState()
    val config by controller.config.collectAsState()
    val runtime by controller.runtime.collectAsState()
    var inspectingReport by remember { mutableStateOf<QgoSessionReport?>(null) }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    Box(Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                item("hud_strip") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = if (hudVisible) "性能浮窗 HUD 运行中" else "性能浮窗 HUD 已关闭",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                if (runtime.isRecordingSession) {
                                    QgoSoftTag("复盘录制中", Color(0xFFF87171))
                                }
                            }
                            Text(
                                text = if (runtime.isRecordingSession) {
                                    "正在记录：${runtime.recordingSessionLabel}"
                                } else {
                                    "实时显示刷新率、CPU/GPU 负载、温度与电量"
                                },
                                color = Color.White.copy(alpha = 0.60f),
                                fontSize = 12.sp
                            )
                        }
                        CleanActionBtn(
                            text = if (hudVisible) "关闭浮窗" else "立即显示",
                            primary = !hudVisible
                        ) { vm.setPerformanceHudVisible(!hudVisible) }
                    }
                }

                item("hud_metrics_sec") { QgoFlatSectionLabel("浮窗显示指标") }
                item("m_fps") {
                    QgoFlatToggleRow("FPS 帧率", null, overlayCfg.showFps) {
                        vm.updateOverlayConfig(overlayCfg.copy(showFps = it))
                    }
                }
                item("m_cpu") {
                    QgoFlatToggleRow("CPU 负载", null, overlayCfg.showCpu) {
                        vm.updateOverlayConfig(overlayCfg.copy(showCpu = it))
                    }
                }
                item("m_gpu") {
                    QgoFlatToggleRow("GPU 负载", null, overlayCfg.showGpu) {
                        vm.updateOverlayConfig(overlayCfg.copy(showGpu = it))
                    }
                }
                item("m_mem") {
                    QgoFlatToggleRow("内存占用", null, overlayCfg.showMemory) {
                        vm.updateOverlayConfig(overlayCfg.copy(showMemory = it))
                    }
                }
                item("m_bat") {
                    QgoFlatToggleRow("电池与温度", null, overlayCfg.showBattery) {
                        vm.updateOverlayConfig(overlayCfg.copy(showBattery = it, showTemp = it))
                    }
                }
                item("m_opacity") {
                    QgoFlatSliderRow(
                        title = "浮窗背景不透明度",
                        valueLabel = "${(overlayCfg.opacity * 100).roundToInt()}%",
                        value = overlayCfg.opacity,
                        valueRange = 0.25f..0.95f,
                        steps = 0,
                        showDivider = false,
                        onValueChange = { vm.updateOverlayConfig(overlayCfg.copy(opacity = it)) }
                    )
                }

                item("hud_sessions_sec") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp, bottom = 4.dp, start = 6.dp, end = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "单局帧率与功耗复盘 (${config.sessionReports.size})",
                            color = Color.White.copy(alpha = 0.56f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                        CleanActionBtn(
                            text = if (runtime.isRecordingSession) "结束并保存" else "手动开始录制",
                            primary = runtime.isRecordingSession
                        ) {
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
                    }
                }
                item("hud_auto_rec") {
                    QgoFlatToggleRow(
                        title = "启动游戏自动记录帧率与功耗",
                        subtitle = "退出返回主界面后自动生成平均 FPS、1% Low 帧、最高温度与功耗报告",
                        checked = config.autoRecordSession,
                        showDivider = config.sessionReports.isNotEmpty(),
                        onCheckedChange = { v -> controller.updateConfig { it.copy(autoRecordSession = v) } }
                    )
                }
                val visibleReports = config.sessionReports.take(10)
                itemsIndexed(visibleReports, key = { _, rep -> rep.id }) { idx, rep ->
                    val minStr = "${(rep.durationSeconds / 60).coerceAtLeast(1)} 分钟"
                    QgoFlatActionRow(
                        title = "${rep.appLabel} (${rep.profileBadge})",
                        subtitle = "${fmt.format(Date(rep.startTimeMs))} · $minStr · 均 ${String.format(Locale.US, "%.1f", rep.avgFps)} FPS · 1% Low ${String.format(Locale.US, "%.1f", rep.onePercentLowFps)} · ${String.format(Locale.US, "%.1f", rep.avgPowerWatts)}W",
                        trailingText = if (rep.maxSocTempC > 0) "${rep.maxSocTempC.roundToInt()}℃" else "温度未知",
                        showChevron = true,
                        showDivider = idx < visibleReports.lastIndex,
                        onClick = { inspectingReport = rep }
                    )
                    QgoAdviceRow(rep, config, controller, onNotice)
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

@Composable
internal fun QgoEmbeddedToolsDiagPane(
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
    val timeouts = remember { listOf(60_000L to "1分钟", 180_000L to "3分钟", 600_000L to "10分钟", 3_600_000L to "1小时") }
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    Box(Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                item("g_sec") { QgoFlatSectionLabel("性能守护与内存释放") }
                item("g_clean") {
                    QgoFlatActionRow(
                        title = "立即清理后台释放内存",
                        subtitle = "通过 Shizuku 清理非必要后台进程，减少大型 VR 游戏闪退",
                        trailing = {
                            CleanActionBtn("立即清理", primary = true) {
                                scope.launch {
                                    val r = controller.cleanBackgroundMemory()
                                    onNotice(r.fold(
                                        onSuccess = { it.killedHint },
                                        onFailure = { it.message ?: "清理失败" }
                                    ))
                                }
                            }
                        }
                    )
                }
                item("g_thermal") {
                    QgoFlatToggleRow(
                        title = "高温自动降档保护（${config.thermalThresholdC}℃）",
                        subtitle = "SoC 超温时自动从 HD/HD+ 平滑降档为均衡",
                        checked = config.thermalGuardEnabled,
                        onCheckedChange = { v -> controller.updateConfig { it.copy(thermalGuardEnabled = v) } }
                    )
                }
                item("g_thermal_val") {
                    QgoFlatActionRow(
                        title = "温控降档阈值",
                        subtitle = "点击调整触发降档的 SoC 温度阈值",
                        trailingText = "${config.thermalThresholdC}℃",
                        showChevron = true,
                        onClick = { showThermalModal = true }
                    )
                }
                item("g_bat") {
                    QgoFlatToggleRow(
                        title = "低电量自动切换续航档（${config.lowBatteryThresholdPercent}%）",
                        subtitle = "未充电且低于阈值时自动切换续航配置延长游玩时间",
                        checked = config.lowBatteryGuardEnabled,
                        onCheckedChange = { v -> controller.updateConfig { it.copy(lowBatteryGuardEnabled = v) } }
                    )
                }
                item("g_bat_val") {
                    QgoFlatActionRow(
                        title = "低电量保护阈值",
                        subtitle = "点击调整低电量触发百分比",
                        trailingText = "${config.lowBatteryThresholdPercent}%",
                        showChevron = true,
                        showDivider = false,
                        onClick = { showBatteryModal = true }
                    )
                }

                item("sys_sec") { QgoFlatSectionLabel("头显系统增强") }
                item("sys_prox") {
                    QgoFlatToggleRow(
                        title = "禁用距离传感器（摘头显不息屏）",
                        subtitle = "串流 Virtual Desktop 或开发调试时防止短暂摘下头显断连",
                        checked = config.proximitySensorDisabled,
                        onCheckedChange = { disabled ->
                            scope.launch {
                                val r = controller.setProximitySensorDisabled(disabled)
                                onNotice(if (r.isSuccess) (if (disabled) "已禁用距离传感器" else "已恢复距离传感器") else "设置失败：${r.exceptionOrNull()?.message}")
                            }
                        }
                    )
                }
                item("sys_sleep") {
                    QgoFlatChipsRow(
                        title = "自动休眠时间",
                        labels = timeouts.map { it.second },
                        selectedIndex = timeouts.indexOfFirst { it.first == config.screenOffTimeoutMs }.coerceAtLeast(1),
                        onSelect = { idx ->
                            scope.launch {
                                val r = controller.setScreenOffTimeout(timeouts[idx].first)
                                onNotice(if (r.isSuccess) "休眠时间已设为 ${timeouts[idx].second}" else "设置失败")
                            }
                        }
                    )
                }
                item("sys_dns") {
                    QgoFlatActionRow(
                        title = "Private DNS 去广告",
                        subtitle = if (config.dnsMode == QgoDnsMode.CUSTOM) config.customDnsHost else config.dnsMode.label,
                        trailingText = config.dnsMode.label,
                        showChevron = true,
                        showDivider = false,
                        onClick = { showDnsModal = true }
                    )
                }

                item("props_sec") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp, bottom = 4.dp, start = 6.dp, end = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "当前系统 debug.oculus.* 实时属性",
                            color = Color.White.copy(alpha = 0.56f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                        CleanActionBtn("重新读取") {
                            scope.launch {
                                controller.refreshLiveOculusProps()
                                onNotice("已刷新系统属性回读")
                            }
                        }
                    }
                }
                val entries = runtime.liveOculusProps.entries.toList()
                if (entries.isEmpty()) {
                    item("props_empty") {
                        QgoFlatActionRow(
                            title = "暂无实时属性",
                            subtitle = "连接内置 Shizuku 后点击「重新读取」查看当前系统属性",
                            showDivider = false
                        )
                    }
                } else {
                    itemsIndexed(entries, key = { _, e -> "prop_${e.key}" }) { idx, (k, v) ->
                        QgoFlatActionRow(
                            title = k.removePrefix("debug.oculus."),
                            subtitle = null,
                            showDivider = idx < entries.lastIndex,
                            trailing = {
                                Text(
                                    text = v.ifBlank { "默认" },
                                    color = if (v.isBlank()) Color.White.copy(alpha = 0.42f) else Color(0xFF34D399),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        )
                    }
                }

                if (logs.isNotEmpty()) {
                    item("logs_sec") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 14.dp, bottom = 4.dp, start = 6.dp, end = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "最近应用与回读日志 (${logs.size})",
                                color = Color.White.copy(alpha = 0.56f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                            CleanActionBtn("清空") { controller.clearLogs() }
                        }
                    }
                    val recentLogs = logs.take(12)
                    itemsIndexed(recentLogs, key = { idx, log -> "log_${log.timestampMs}_$idx" }) { idx, log ->
                        QgoFlatActionRow(
                            title = "${fmt.format(Date(log.timestampMs))} · ${log.appLabel} (${log.profileBadge})",
                            subtitle = log.reason + if (log.warnings.isNotEmpty()) " · ${log.warnings.first()}" else "",
                            showDivider = idx < recentLogs.lastIndex,
                            trailing = {
                                QgoSoftTag(
                                    text = if (log.success) "已写入" else "失败",
                                    color = if (log.success) Color(0xFF34D399) else Color(0xFFF87171)
                                )
                            }
                        )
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

@Composable
internal fun QgoEmbeddedSettingsPane(
    vm: OmniQuestViewModel,
    config: QgoConfig,
    runtime: QgoRuntimeState,
    controller: QgoController,
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    var showImportModal by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            item("s_auto_sec") { QgoFlatSectionLabel("自动化与权限") }
            item("s_autodetect") {
                QgoFlatToggleRow(
                    title = "Auto-Detect 无感自动优化",
                    subtitle = "从 Meta 主界面直接启动游戏时自动应用对应画质配置",
                    checked = config.autoDetectEnabled,
                    onCheckedChange = { v -> controller.updateConfig { it.copy(autoDetectEnabled = v) } }
                )
            }
            item("g_autoclean") {
                QgoFlatToggleRow(
                    title = "启动游戏前联动 OmniGuard",
                    subtitle = "通过 OmniGuard 休眠未受保护的 2D 后台，尊重预览模式",
                    checked = config.autoCleanRamOnLaunch,
                    onCheckedChange = { v -> controller.updateConfig { it.copy(autoCleanRamOnLaunch = v) } }
                )
            }
            item("s_restore") {
                QgoFlatToggleRow(
                    title = "退出游戏自动恢复 Horizon Home 配置",
                    subtitle = "关闭后将清空覆写恢复系统默认",
                    checked = config.autoRestoreHome,
                    onCheckedChange = { v -> controller.updateConfig { it.copy(autoRestoreHome = v) } }
                )
            }
            item("s_toast") {
                QgoFlatToggleRow(
                    title = "配置生效时显示提示文字 (Toast)",
                    subtitle = null,
                    checked = config.showApplyToast,
                    onCheckedChange = { v -> controller.updateConfig { it.copy(showApplyToast = v) } }
                )
            }
            item("s_a11y") {
                QgoFlatActionRow(
                    title = "无障碍毫秒级检测通道",
                    subtitle = runtime.detectionChannel,
                    showDivider = false,
                    trailing = {
                        if (!runtime.accessibilityAutoDetectReady) {
                            CleanActionBtn("一键启用", primary = true) { vm.enableKeyMapperServiceViaShizuku() }
                        } else {
                            QgoSoftTag("已就绪", Color(0xFF34D399))
                        }
                    }
                )
            }

            item("s_backup_sec") { QgoFlatSectionLabel("备份与迁移") }
            item("s_export") {
                QgoFlatActionRow(
                    title = "导出全部 OmniBoost 配置 JSON",
                    subtitle = "复制到剪贴板，包含全部游戏画质配置、文件夹与录屏参数",
                    showChevron = true,
                    onClick = {
                        val dump = controller.exportBackupJson()
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("omniboost_backup", dump))
                        onNotice("已复制全部 OmniBoost 配置 JSON（${dump.length} 字符）")
                    }
                )
            }
            item("s_import") {
                QgoFlatActionRow(
                    title = "导入 OmniBoost 配置 JSON",
                    subtitle = "从剪贴板粘贴备份 JSON 合并恢复",
                    showChevron = true,
                    onClick = { showImportModal = true }
                )
            }
            item("s_shizuku") {
                QgoFlatActionRow(
                    title = "打开内置 Shizuku 窗口",
                    subtitle = if (runtime.privilegedReady) "特权通道正常" else "未启动，点击前往启动",
                    showChevron = true,
                    showDivider = false,
                    onClick = { openToolWindow(context, "shizuku") }
                )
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

@Composable
private fun QgoFlatSectionLabel(text: String) {
    Text(
        text = text,
        color = Color.White.copy(alpha = 0.56f),
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp, start = 8.dp)
    )
}

@Composable
private fun QgoFlatDivider(startIndent: androidx.compose.ui.unit.Dp = 8.dp) {
}

@Composable
private fun QgoSoftTag(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(text = text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun QgoFlatActionRow(
    title: String,
    subtitle: String? = null,
    trailingText: String? = null,
    showChevron: Boolean = false,
    showDivider: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = Color.White.copy(alpha = 0.54f),
                        fontSize = 11.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (trailing != null) {
                trailing()
            } else {
                if (!trailingText.isNullOrBlank()) {
                    Text(
                        text = trailingText,
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                if (showChevron) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.42f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
        if (showDivider) QgoFlatDivider()
    }
}

@Composable
private fun QgoFlatToggleRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    showDivider: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    QgoFlatActionRow(
        title = title,
        subtitle = subtitle,
        showDivider = showDivider,
        onClick = { onCheckedChange(!checked) },
        trailing = {
            XrSwitch(checked = checked, onCheckedChange = onCheckedChange)
        }
    )
}

@Composable
private fun QgoFlatSliderRow(
    title: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    showDivider: Boolean = true,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                Text(valueLabel, color = Color(0xFFBAE6FD), fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
            Slider(
                value = value,
                onValueChange = onValueChange,
                valueRange = valueRange,
                steps = steps,
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = Color(0xFF38BDF8),
                    inactiveTrackColor = Color.White.copy(alpha = 0.16f)
                )
            )
        }
        if (showDivider) QgoFlatDivider()
    }
}

@Composable
private fun QgoFlatChipsRow(
    title: String,
    labels: List<String>,
    selectedIndex: Int,
    showDivider: Boolean = true,
    onSelect: (Int) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(title, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                labels.forEachIndexed { idx, label ->
                    val selected = idx == selectedIndex
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f))
                            .clickable { onSelect(idx) }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = label,
                            color = if (selected) Color.White else Color.White.copy(alpha = 0.68f),
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
                        )
                    }
                }
            }
        }
        if (showDivider) QgoFlatDivider()
    }
}
