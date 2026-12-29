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
import androidx.compose.material.icons.rounded.Tune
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
import androidx.compose.material.icons.rounded.Palette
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
import com.omniquest.app.service.SpatialOverlayService
import com.omniquest.app.update.UpdateResult
import com.omniquest.app.update.GITHUB_REPOSITORY_URL
import com.omniquest.app.update.openGitHubPage
import com.omniquest.core.designsystem.*
import com.omniquest.core.model.*
import java.util.UUID

@Composable
fun MonitorScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val t by vm.telemetry.collectAsState()
    val history by vm.telemetryHistory.collectAsState()
    val overlay by vm.overlayConfig.collectAsState()
    val hudVisible by SpatialOverlayService.visible.collectAsState()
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
                        SpatialSectionHeader(
                            "性能悬浮监控",
                            if (QuestNavState.isXrHeadset()) "固定在 OmniQuest 窗口顶部，可从监控栏直接关闭"
                            else "需要显示在其他应用上层的权限"
                        )
                        SpatialToggleRow("启用悬浮监控", null, hudVisible, vm::setPerformanceHudVisible)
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
    var resetConfirm by remember { mutableStateOf(false) }
    // 分类选中态与持久化设置同步，重新进入时保留选中项与滚动位置。
    val validInitialCategory = remember(selectedCategory) {
        if (settingsCategories.any { it.id == selectedCategory }) selectedCategory else "appearance"
    }
    var category by remember(validInitialCategory) { mutableStateOf(validInitialCategory) }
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
                        onResetRequest = { resetConfirm = true }
                    )
                }
            }
        } else {
            val tableInset = ((maxWidth - SpatialDims.SidebarWidth) * 0.094f).coerceIn(24.dp, 84.dp)
            val currentLabel = settingsCategories.firstOrNull { it.id == category }?.label ?: "设置"
            Row(Modifier.fillMaxSize()) {
                SpatialCategorySidebar(
                    title = "设置",
                    items = settingsCategories,
                    selectedId = category,
                    onSelect = selectCategory,
                    seamless = false
                )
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
                            onResetRequest = { resetConfirm = true }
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
private fun GlassPercentSlider(title: String, savedValue: Float, onCommit: (Float) -> Unit) {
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
            onCommit(kotlin.math.round(draft * 100) / 100f)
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

internal val settingsCategories = listOf(
    SpatialSidebarItem("appearance", "外观", Icons.Rounded.Palette),
    SpatialSidebarItem("glass", "空间玻璃", Icons.Rounded.BlurOn),
    SpatialSidebarItem("control_center", "控制中心设置", Icons.Rounded.Tune),
    SpatialSidebarItem("system", "后台与 ADB", Icons.Rounded.Settings),
    SpatialSidebarItem("permission", "权限", Icons.Rounded.Lock),
    SpatialSidebarItem("capability", "功能矩阵", Icons.Rounded.Checklist),
    SpatialSidebarItem("device", "设备参数", Icons.Rounded.Devices),
    SpatialSidebarItem("capture", "截图与录制", Icons.Rounded.Videocam),
    SpatialSidebarItem("adb", "ADB 与 Shizuku", Icons.Rounded.Terminal),
    SpatialSidebarItem("about", "关于", Icons.Rounded.Info)
)

@Composable
private fun SettingsCategoryContent(
    category: String,
    vm: OmniQuestViewModel,
    s: AppSettingsState,
    perms: List<PermissionStatusItem>,
    caps: List<CapabilityItem>,
    onResetRequest: () -> Unit
) {
    when (category) {
        "control_center" -> { com.omniquest.app.homescreen.ControlCenterSettingsScreen(vm); return }
        "device" -> { com.omniquest.app.ui.category.SystemParamsScreen(vm); return }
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
                        title = "设备导航位置",
                        subtitle = "仅影响「设备」页。顶部导航只显示图标。",
                        showDivider = true,
                        trailing = {
                            SpatialSegmentedPill(
                                options = listOf("左侧", "顶部"),
                                selectedIndex = if (s.deviceNavigationOnTop) 1 else 0,
                                onSelect = { index ->
                                    vm.updateSettings { it.copy(deviceNavigationOnTop = index == 1) }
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
                        title = "轻量 3D 图标",
                        subtitle = "开启后实时渲染玻璃图标，关闭后使用预渲染玻璃图标",
                        showDivider = true,
                        trailing = {
                            XrSwitch(
                                checked = s.liteGlassIcons,
                                onCheckedChange = { v -> vm.updateSettings { it.copy(liteGlassIcons = v) } }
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
                    GlassPercentSlider("主窗口不透明度（100% 完全遮挡背景）", s.glassOpacity) { opacity ->
                        vm.updateSettings { it.copy(glassOpacity = opacity) }
                    }
                    SpatialSettingRow(
                        title = "主窗口磨砂",
                        subtitle = when {
                            s.lowOverheadMode -> "低开销模式已暂停磨砂，退出后恢复原设置"
                            !s.mainWindowFrosted -> "已关闭系统磨砂，底色不透明度保持不变"
                            s.glassOpacity >= 1f -> "当前底色完全遮挡房间，降低主窗口不透明度可看到磨砂背景"
                            else -> "由 Horizon OS 合成磨砂，调低主窗口不透明度可透出更多背景"
                        },
                        showDivider = true,
                        trailing = {
                            XrSwitch(checked = s.mainWindowFrosted, onCheckedChange = { enabled ->
                                vm.updateSettings { it.copy(mainWindowFrosted = enabled) }
                            })
                        }
                    )
                    GlassPercentSlider("侧栏不透明度", s.sidebarOpacity) { opacity ->
                        vm.updateSettings { it.copy(sidebarOpacity = opacity) }
                    }
                    AmbientColorSetting(vm, s.matchAmbientColor)
                    SpatialSettingRow(
                        title = "氛围光场背景",
                        subtitle = "「设备」页光场亮度独立调节，主窗口不透明度控制底色",
                        showDivider = true,
                        trailing = {
                            XrSwitch(
                                checked = s.ambientMeshEnabled,
                                onCheckedChange = { v ->
                                    vm.updateSettings { it.copy(ambientMeshEnabled = v) }
                                }
                            )
                        }
                    )
                    if (s.ambientMeshEnabled) {
                        SpatialSettingRow(
                            title = "背景光场亮度",
                            subtitle = "${(s.ambientMeshBrightness * 100).toInt()}%（仅调节亮度。要遮挡房间背景，请将主窗口不透明度调至 100%）",
                            showDivider = true,
                            content = {
                                SpatialSliderRow(
                                    title = "光场亮度",
                                    valueLabel = "${(s.ambientMeshBrightness * 100).toInt()}%",
                                    value = s.ambientMeshBrightness,
                                    valueRange = 0.15f..1.0f,
                                    onValueChange = { v ->
                                        vm.updateSettings { it.copy(ambientMeshBrightness = v) }
                                    }
                                )
                            }
                        )
                    }
                    SpatialSettingRow(
                        title = "导航栏高光描边",
                        subtitle = "默认关闭；开启后侧栏与导航胶囊显示亮度描边，用于亮背景上维持层级",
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

                }
            }

            "system" -> item {
                SpatialSettingsGroup(title = "后台与 ADB") {
                    val hudVisible by SpatialOverlayService.visible.collectAsState()
                    SpatialToggleRow(
                        title = "性能悬浮监控",
                        checked = hudVisible,
                        onCheckedChange = vm::setPerformanceHudVisible
                    )
                    val ctx = LocalContext.current
                    val activeBootMode = s.effectiveBootLaunchMode()
                    val canOverlay = remember(s.bootLaunchMode) {
                        android.provider.Settings.canDrawOverlays(ctx)
                    }
                    val a11yRunning = vm.container.keyMapper.runtimeState.collectAsState().value.serviceConnected
                    SpatialSettingRow(
                        title = "开机启动模式",
                        subtitle = buildString {
                            append(activeBootMode.description)
                            if (activeBootMode == com.omniquest.core.model.BootLaunchMode.OPEN_MAIN_WINDOW &&
                                !canOverlay && !a11yRunning
                            ) {
                                append("（建议授予悬浮窗或开启无障碍服务以稳定弹出主窗口）")
                            }
                        },
                        showDivider = true,
                        content = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                com.omniquest.core.model.BootLaunchMode.entries.forEach { mode ->
                                    val selected = mode == activeBootMode
                                    SpatialActionButton(
                                        text = mode.label,
                                        compact = true,
                                        accent = if (selected) tokens.accentBlue else null,
                                        onClick = {
                                            vm.updateSettings {
                                                it.copy(
                                                    bootLaunchMode = mode.code,
                                                    bootAutoStart = mode != com.omniquest.core.model.BootLaunchMode.OFF
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    )
                    val activeLanding = s.effectiveStartupLandingPage()
                    SpatialSettingRow(
                        title = "启动默认页面",
                        subtitle = "打开 OmniQuest 主窗口后默认停留的页面（当前：${activeLanding.label}）",
                        showDivider = true,
                        content = {
                            androidx.compose.foundation.layout.FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                com.omniquest.core.model.StartupLandingPage.entries.forEach { page ->
                                    val selected = page == activeLanding
                                    SpatialActionButton(
                                        text = page.label,
                                        compact = true,
                                        accent = if (selected) tokens.accentBlue else null,
                                        onClick = {
                                            vm.updateSettings { it.copy(startupLandingPage = page.code) }
                                        }
                                    )
                                }
                            }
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

            "about" -> item {
                val context = LocalContext.current
                SpatialSettingsGroup(title = "关于") {
                    SpatialSettingRow(
                        title = "OmniQuest ${com.omniquest.app.BuildConfig.VERSION_NAME}",
                        subtitle = "${vm.staticInfo.questModel.displayName} · Android ${vm.staticInfo.androidVersion}",
                        showDivider = true
                    )
                    (androidx.activity.compose.LocalActivity.current as? com.omniquest.app.MainActivity)?.let { activity ->
                        SpatialSettingRow(
                            title = "首次使用引导",
                            subtitle = "再次查看功能和配置步骤，保留现有设置",
                            showDivider = true,
                            trailing = {
                                SpatialActionButton(text = "重新查看", compact = true, onClick = activity::replayWelcome)
                            }
                        )
                    }
                    val automaticChecks by vm.updateChecker.automaticChecksEnabled.collectAsState()
                    val manualResult by vm.updateChecker.manualResult.collectAsState()
                    val result = manualResult
                    SpatialSettingRow(
                        title = "自动检查更新",
                        subtitle = "打开 OmniQuest 时检查，发现新版会弹出提示",
                        showDivider = true,
                        trailing = {
                            XrSwitch(
                                checked = automaticChecks,
                                modifier = Modifier.semantics { contentDescription = "自动检查更新" },
                                onCheckedChange = vm.updateChecker::setAutomaticChecksEnabled
                            )
                        }
                    )
                    SpatialSettingRow(
                        title = "软件更新",
                        subtitle = when (result) {
                            null -> "从 GitHub Release 检查新版本"
                            UpdateResult.Checking -> "正在检查更新…"
                            UpdateResult.UpToDate -> "已是最新版本"
                            UpdateResult.Unavailable -> "暂时无法检查更新，请稍后重试"
                            is UpdateResult.Available -> "发现新版本 ${result.tag}"
                        },
                        showDivider = true,
                        trailing = {
                            SpatialActionButton(
                                text = "检查更新",
                                enabled = result != UpdateResult.Checking,
                                compact = true,
                                onClick = { vm.updateChecker.check(manual = true) }
                            )
                        }
                    )
                    if (result is UpdateResult.Available) {
                        SpatialSettingRow(
                            title = "新版发布页面",
                            showDivider = true,
                            trailing = {
                                SpatialActionButton(
                                    text = "打开 GitHub",
                                    compact = true,
                                    onClick = { openGitHubPage(context, result.releaseUrl, vm) }
                                )
                            }
                        )
                    }
                    SpatialSettingRow(
                        title = "GitHub 主页",
                        subtitle = "Mashiro000/OmniQuest",
                        showDivider = true,
                        trailing = {
                            SpatialActionButton(
                                text = "打开主页",
                                compact = true,
                                onClick = { openGitHubPage(context, GITHUB_REPOSITORY_URL, vm) }
                            )
                        }
                    )
                    QqSupportSetting(vm)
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
