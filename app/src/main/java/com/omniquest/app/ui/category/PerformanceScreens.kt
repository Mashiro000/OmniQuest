package com.omniquest.app.ui.category

import com.omniquest.core.model.cpuUsageLabel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import com.omniquest.core.designsystem.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import com.omniquest.core.designsystem.SpatialGlassSurface
import com.omniquest.core.designsystem.SpatialMetricTile
import com.omniquest.core.designsystem.SpatialSegmentedPill
import com.omniquest.core.designsystem.SpatialSliderRow
import com.omniquest.core.designsystem.SpatialSparklineChart
import com.omniquest.core.designsystem.SpatialToggleRow
import com.omniquest.core.designsystem.StatusChip
import com.omniquest.core.designsystem.UnsupportedCapabilityBanner
import com.omniquest.core.model.AdbConnectionState
import com.omniquest.core.model.AlertSeverity
import com.omniquest.core.model.AppDisplayType
import com.omniquest.core.model.FfrLevel
import com.omniquest.core.model.InstalledAppInfo
import com.omniquest.core.model.OptimizationPresetMode
import com.omniquest.core.model.OptimizationProfile
import com.omniquest.core.model.TelemetrySample
import java.util.UUID
import kotlinx.coroutines.launch

/**
 * 性能分类的 5 个二级页面。
 *
 * 数据来源一律是真实链路，没有任何模拟数据：
 * - 硬件/系统：`OmniContainer.staticInfo`（`CapabilityService.detectStaticInfo()`）。
 * - 实时采样：`OmniQuestViewModel.telemetry`（`RealTelemetryCollector`）与
 *   `telemetryHistory`（守护服务每 ~10 秒落库一条，保留 7 天）。
 * - 配置库：`optimizationProfileDao()`（含 9 条 `OFFICIAL_PRESET` 种子预设）。
 * - 参数写入：`QuestCommandGateway.applyOptimizationProfile()` + `getprop` 回读验证。
 * - 单项能力缺失时用 `UnsupportedCapabilityBanner` / `PermissionRequiredCard` 明说，
 *   而不是用假数字填满界面。
 */

// ---------------------------------------------------------------------------
// 性能 → 游戏优化
// ---------------------------------------------------------------------------

@Composable
fun GameOptimizerScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val apps by vm.apps.collectAsState()
    val profiles by vm.profiles.collectAsState()
    val adb by vm.adbState.collectAsState()
    val t by vm.telemetry.collectAsState()
    val settings by vm.settings.collectAsState()
    val loading by vm.appsLoading.collectAsState()

    var typeFilter by remember { mutableIntStateOf(0) } // 0 全部 1 VR 2 MR 3 2D
    var showOnlyBound by remember { mutableIntStateOf(0) } // 0 全部 1 仅已绑定
    var bindTarget by remember { mutableStateOf<InstalledAppInfo?>(null) }

    val candidates = remember(apps, typeFilter, showOnlyBound) {
        apps.filter { app ->
            !app.isSystemApp &&
                (showOnlyBound == 0 || app.boundProfileId != null) &&
                when (typeFilter) {
                    1 -> app.displayType == AppDisplayType.VR
                    2 -> app.displayType == AppDisplayType.MR
                    3 -> app.displayType == AppDisplayType.FLAT_2D
                    else -> true
                }
        }
    }
    val boundCount = apps.count { it.boundProfileId != null }
    val fgApp = apps.firstOrNull { it.packageName == t.foregroundPackage }
    val fgProfile = profiles.firstOrNull { it.id == fgApp?.boundProfileId }
    val globalPresets = profiles.filter { it.packageName == null }.take(4)

    val context = androidx.compose.ui.platform.LocalContext.current
    CategoryList {
        item {
            SectionCard(
                title = "OmniBoost 智擎优化中心",
                subtitle = "支持每款游戏 HD+ / 性能 / 续航多档预设、无感 Auto-Detect、录屏增强，以及联动应用音量与按键映射",
                trailing = {
                    SpatialActionButton(
                        text = "打开 OmniBoost 窗口",
                        icon = Icons.Rounded.AutoAwesome,
                        accent = tokens.accentBlue,
                        onClick = { com.omniquest.app.ui.openToolWindow(context, "qgo") }
                    )
                }
            ) {}
        }
        if (adb != AdbConnectionState.CONNECTED) {
            item {
                PermissionRequiredCard(
                    title = "游戏优化需要本地无线 ADB 授权",
                    description = "连接后可写入 debug.oculus.* 渲染参数，并在游戏启动/退出时自动切换配置。" +
                        "当前 ADB 状态：${adbLabel(adb)}。",
                    actionLabel = "立即连接 ADB",
                    isAdbRequirement = true,
                    onGrantClick = { vm.connectAdb() }
                )
            }
        }

        item {
            SectionCard(
                title = "当前前台应用",
                subtitle = "由 OmniDaemonService 实时上报，非模拟数据",
                trailing = {
                    StatusChip(
                        label = if (t.foregroundPackage.isBlank()) "未知" else "已识别",
                        color = if (t.foregroundPackage.isBlank()) tokens.textSecondary else tokens.accentCyan
                    )
                }
            ) {
                InfoRow("应用名称", t.foregroundAppLabel.ifBlank { "--" })
                InfoRow("包名", t.foregroundPackage.ifBlank { "--" })
                InfoRow("绑定配置", fgProfile?.name ?: "未绑定")
                InfoRow("显示类型", fgApp?.displayType?.label ?: "--")
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SpatialActionButton("刷新应用列表", icon = Icons.Rounded.Refresh, compact = true, onClick = { vm.refreshApps() })
                    if (fgApp != null) {
                        SpatialActionButton("绑定配置", icon = Icons.Rounded.Tune, compact = true, onClick = { bindTarget = fgApp })
                        SpatialActionButton("启动", icon = Icons.Rounded.PlayArrow, compact = true, onClick = { vm.launchApp(fgApp) })
                        SpatialActionButton("强制停止", icon = Icons.Rounded.Stop, compact = true, onClick = { vm.forceStopApp(fgApp.packageName) })
                    } else if (t.foregroundPackage.isNotBlank()) {
                        SpatialActionButton("强制停止该应用", icon = Icons.Rounded.Stop, compact = true, onClick = { vm.forceStopApp(t.foregroundPackage) })
                    }
                }
            }
        }

        item {
            SectionCard(title = "全局预设一键应用", subtitle = "来自配置库的全局方案（packageName = null）") {
                if (globalPresets.isEmpty()) {
                    Text(
                        "配置库中还没有全局方案，可在「推荐配置库」或「自定义配置」中创建。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textSecondary
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        globalPresets.forEach { p ->
                            SpatialActionButton(
                                text = p.presetMode.label,
                                compact = true,
                                accent = if (p.presetMode == OptimizationPresetMode.BALANCED) tokens.accentBlue else null,
                                onClick = { vm.applyProfile(p) }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                SpatialActionButton("恢复系统默认画质", icon = Icons.Rounded.RestartAlt, compact = true, onClick = { vm.resetOptimization() })
            }
        }

        item {
            SectionCard(title = "自动切换", subtitle = "开机守护服务监听前台应用变化后自动应用/恢复") {
                SpatialToggleRow(
                    title = "游戏启动自动应用绑定配置 / 退出自动恢复默认",
                    subtitle = "需要 ADB 连接；切换结果会写入 ADB 指令日志",
                    checked = settings.autoApplyGameProfiles,
                    onCheckedChange = { enabled -> vm.updateSettings { s -> s.copy(autoApplyGameProfiles = enabled) } }
                )
                InfoRow("后台守护服务", if (settings.autoStartDaemon) "已开启" else "已关闭")
                InfoRow("ADB 状态", adbLabel(adb))
                InfoRow("已绑定配置的应用", "$boundCount / ${apps.count { !it.isSystemApp }}")
            }
        }

        item {
            SectionCard(
                title = "应用优化列表",
                subtitle = "共 ${candidates.size} 个候选 · 绑定后启动即生效"
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SpatialSegmentedPill(
                        options = listOf("全部", "VR", "MR", "2D"),
                        selectedIndex = typeFilter,
                        onSelect = { typeFilter = it }
                    )
                    SpatialSegmentedPill(
                        options = listOf("全部应用", "仅已绑定"),
                        selectedIndex = showOnlyBound,
                        onSelect = { showOnlyBound = it }
                    )
                }
                if (loading) {
                    Text("正在扫描已安装应用…", style = MaterialTheme.typography.bodySmall, color = tokens.textTertiary)
                } else if (candidates.isEmpty()) {
                    Text(
                        "没有符合条件的应用。若列表为空，请确认已授予应用列表权限后点击上方「刷新应用列表」。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textSecondary
                    )
                }
            }
        }

        items(candidates.take(40), key = { it.packageName }) { app ->
            val bound = profiles.firstOrNull { it.id == app.boundProfileId }
            SpatialGlassSurface(cornerRadius = 18.dp, padding = PaddingValues(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(app.effectiveLabel, style = MaterialTheme.typography.titleMedium, color = tokens.textPrimary)
                            StatusChip(app.displayType.label, tokens.textSecondary)
                            if (bound != null) {
                                StatusChip("已绑定 ${bound.presetMode.label}", tokens.accentGreen)
                            } else {
                                StatusChip("未绑定", tokens.textTertiary)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${app.packageName} · v${app.versionName} · ${formatSize(app.apkSizeBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textTertiary
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SpatialActionButton("绑定", icon = Icons.Rounded.Tune, compact = true, onClick = { bindTarget = app })
                        SpatialActionButton("启动", icon = Icons.Rounded.PlayArrow, compact = true, onClick = { vm.launchApp(app) })
                        SpatialActionButton("强停", icon = Icons.Rounded.Stop, compact = true, onClick = { vm.forceStopApp(app.packageName) })
                    }
                }
            }
        }

        item {
            UnsupportedCapabilityBanner(
                title = "逐游戏实测帧率 / 掉帧数据",
                reason = "当前没有接入 OVRMetrics Tool 或 gfxinfo framestats 解析，因此本页不显示逐游戏 FPS。" +
                    "自动切换依据的是系统上报的前台包名（真实值）；帧率实测请在「性能测试」页采集 dumpsys 快照。"
            )
        }
    }

    bindTarget?.let { app ->
        androidx.compose.ui.window.Dialog(onDismissRequest = { bindTarget = null }) {
            dev.questui.QuestPrompt(
                title = "为「${app.effectiveLabel}」绑定性能配置",
                message = "绑定关系写入应用自定义元数据，启动该应用时由守护服务自动应用对应参数。",
                containerColor = tokens.panelBaseColor,
                modifier = Modifier.widthIn(min = 360.dp, max = 460.dp)
            ) {
                dev.questui.QuestSeparator()
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (profiles.isEmpty()) {
                        Text(
                            "配置库为空，请先创建方案。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.textSecondary,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                    profiles.take(8).forEach { p ->
                        val isBound = app.boundProfileId == p.id
                        dev.questui.QuestPromptAction(
                            label = if (isBound) "✓ ${p.name} (${p.presetMode.label})" else "${p.name} · ${p.presetMode.label}",
                            role = if (isBound) dev.questui.QuestPromptRole.PRIMARY else dev.questui.QuestPromptRole.SECONDARY,
                            onClick = {
                                vm.updateAppCustomMeta(app.packageName, app.customLabel, app.groupName, p.id)
                                bindTarget = null
                            }
                        )
                    }
                    if (app.boundProfileId != null) {
                        dev.questui.QuestPromptAction(
                            label = "解除绑定",
                            role = dev.questui.QuestPromptRole.DESTRUCTIVE,
                            onClick = {
                                vm.updateAppCustomMeta(app.packageName, app.customLabel, app.groupName, null)
                                bindTarget = null
                            }
                        )
                    }
                    dev.questui.QuestPromptAction(
                        label = "关闭",
                        role = dev.questui.QuestPromptRole.SECONDARY,
                        onClick = { bindTarget = null }
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 性能 → 推荐配置库
// ---------------------------------------------------------------------------

@Composable
fun ProfileLibraryScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val profiles by vm.profiles.collectAsState()
    val lastResult by vm.lastApplyResult.collectAsState()
    val device = vm.staticInfo.questModel

    var filter by remember { mutableIntStateOf(0) } // 0 全部 1 官方预设 2 我的方案
    var pendingDelete by remember { mutableStateOf<OptimizationProfile?>(null) }

    val filtered = remember(profiles, filter) {
        when (filter) {
            1 -> profiles.filter { it.source == "OFFICIAL_PRESET" || it.source == "COMMUNITY" }
            2 -> profiles.filter { it.source != "OFFICIAL_PRESET" }
            else -> profiles
        }.sortedWith(compareByDescending<OptimizationProfile> { it.rating }.thenBy { it.presetMode.ordinal })
    }
    val officialCount = profiles.count { it.source == "OFFICIAL_PRESET" }
    val avgRating = profiles.map { it.rating }.filter { it > 0f }.let { if (it.isEmpty()) 0f else it.sum() / it.size }

    CategoryList {
        item {
            SpatialSegmentedPill(
                options = listOf("全部 (${profiles.size})", "官方预设 ($officialCount)", "我的方案 (${profiles.size - officialCount})"),
                selectedIndex = filter,
                onSelect = { filter = it }
            )
        }

        item {
            SectionCard(title = "配置库概览", subtitle = "设备 ${device.displayName} · 原生单眼 ${device.nativeEyeWidth}×${device.nativeEyeHeight}") {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpatialMetricTile("方案总数", "${profiles.size}", "含官方与自建", modifier = Modifier.weight(1f))
                    SpatialMetricTile("官方预设", "$officialCount", "随数据库种子写入", modifier = Modifier.weight(1f))
                    SpatialMetricTile(
                        title = "平均评分",
                        value = "%.1f".format(avgRating),
                        subtitle = "仅统计有评分方案",
                        accent = if (avgRating >= 4f) tokens.accentGreen else null,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        lastResult?.let { res ->
            item {
                SectionCard(
                    title = if (res.success) "最近一次应用已回读验证" else "最近一次应用失败",
                    subtitle = res.error ?: "通过 getprop 回读确认系统属性值"
                ) {
                    res.verifiedProps.forEach { (key, value) ->
                        InfoRow(key, value.ifBlank { "(默认)" }, valueColor = tokens.accentCyan)
                    }
                    res.warnings.forEach { warning ->
                        Text("⚠ $warning", style = MaterialTheme.typography.bodySmall, color = tokens.accentAmber)
                    }
                    Text(
                        "生效属性 ${res.appliedProps.size} 项 · 回读 ${res.verifiedProps.size} 项",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textTertiary
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                GlassEmptyState(
                    title = "没有匹配的配置",
                    subtitle = "切换筛选条件，或到「自定义配置」中新建一套方案后保存到配置库。",
                    icon = Icons.Rounded.Tune
                )
            }
        }

        items(filtered, key = { it.id }) { p ->
            SpatialGlassSurface(cornerRadius = 18.dp, padding = PaddingValues(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(p.name, style = MaterialTheme.typography.titleMedium, color = tokens.textPrimary)
                            StatusChip(sourceLabel(p.source), tokens.textSecondary)
                            if (p.rating > 0f) {
                                StatusChip("★ %.1f (${p.ratingCount})".format(p.rating), tokens.accentAmber)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            p.presetMode.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textTertiary
                        )
                        Text(
                            "${p.presetMode.label} · ${"%.2f".format(p.resolutionScale)}x " +
                                "(${p.resolvedWidth(device)}×${p.resolvedHeight(device)}) · " +
                                "${p.refreshRateHz?.let { "${it}Hz" } ?: "默认刷新率"} · " +
                                "CPU ${p.cpuLevel ?: "动态"} / GPU ${p.gpuLevel ?: "动态"} · " +
                                "FFR ${p.ffrLevel?.label ?: "默认"} · 动态FFR ${p.dynamicFfr?.let { if (it) "开" else "关" } ?: "默认"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary
                        )
                        Text(
                            "目标: ${p.packageName ?: "全局"} · 设备: ${p.targetDevice.displayName} · 增强: " +
                                buildString {
                                    if (p.gpuBoost) append("GPU Boost ")
                                    if (p.enableSharpening) append("锐化 ")
                                    if (p.enableSuperResolution) append("超分 ")
                                    if (isEmpty()) append("无")
                                }.trim(),
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textTertiary
                        )
                        if (p.notes.isNotBlank()) {
                            Text(p.notes, style = MaterialTheme.typography.bodySmall, color = tokens.textTertiary)
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SpatialActionButton("应用", icon = Icons.Rounded.Check, compact = true, onClick = { vm.applyProfile(p) })
                        SpatialActionButton(
                            text = "复制为自定义",
                            icon = Icons.Rounded.Save,
                            compact = true,
                            onClick = {
                                vm.saveProfile(
                                    p.copy(
                                        id = UUID.randomUUID().toString(),
                                        name = "${p.name} 副本",
                                        source = "USER",
                                        rating = 0f,
                                        ratingCount = 0,
                                        updatedAtMs = System.currentTimeMillis()
                                    )
                                )
                            }
                        )
                        if (p.source != "OFFICIAL_PRESET") {
                            SpatialActionButton("删除", icon = Icons.Rounded.Delete, compact = true, onClick = { pendingDelete = p })
                        }
                    }
                }
            }
        }

        item {
            SectionCard(title = "关于预设", subtitle = "官方预设随数据库首次初始化写入，可复制后自由修改") {
                InfoRow("官方预设", "$officialCount 套（不可直接删除）")
                InfoRow("应用设备", "按 ${device.displayName} 的原生单眼分辨率换算")
                InfoRow("支持刷新率", device.supportedRefreshRates.joinToString(" / ") { "${it}Hz" })
                InfoRow("CPU / GPU 等级上限", "${device.maxCpuLevel} / ${device.maxGpuLevel}")
            }
        }
    }

    pendingDelete?.let { p ->
        DangerousConfirmDialog(
            title = "删除配置「${p.name}」？",
            message = "删除后该方案不可恢复；已绑定它的应用会失去绑定关系。",
            confirmLabel = "删除",
            onConfirm = {
                vm.deleteProfile(p.id)
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null }
        )
    }
}

// ---------------------------------------------------------------------------
// 性能 → 自定义配置
// ---------------------------------------------------------------------------

@Composable
fun CustomProfileScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val profiles by vm.profiles.collectAsState()
    val adb by vm.adbState.collectAsState()
    val lastResult by vm.lastApplyResult.collectAsState()
    val device = vm.staticInfo.questModel

    var name by remember { mutableStateOf("") }
    var packageName by remember { mutableStateOf("") }
    var scale by remember { mutableFloatStateOf(1.2f) }
    var refreshIndex by remember { mutableIntStateOf(device.supportedRefreshRates.indexOf(90).coerceAtLeast(0)) }
    var cpuLevel by remember { mutableIntStateOf(3) }
    var gpuLevel by remember { mutableIntStateOf(4.coerceAtMost(device.maxGpuLevel)) }
    var ffrIndex by remember { mutableIntStateOf(2) }
    var dynamicFfr by remember { mutableStateOf(true) }
    var sharpening by remember { mutableStateOf(true) }
    var superRes by remember { mutableStateOf(false) }
    var gpuBoost by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<OptimizationProfile?>(null) }

    val resolvedW = ((device.nativeEyeWidth * scale).toInt() / 16 * 16)
    val resolvedH = ((device.nativeEyeHeight * scale).toInt() / 16 * 16)
    val myProfiles = profiles.filter { it.source != "OFFICIAL_PRESET" }

    fun loadInto(p: OptimizationProfile) {
        name = p.name
        packageName = p.packageName.orEmpty()
        scale = p.resolutionScale
        refreshIndex = p.refreshRateHz?.let { r -> device.supportedRefreshRates.indexOf(r) }
            ?.takeIf { it >= 0 } ?: refreshIndex
        cpuLevel = p.cpuLevel ?: cpuLevel
        gpuLevel = p.gpuLevel ?: gpuLevel
        ffrIndex = p.ffrLevel?.let { f -> FfrLevel.entries.indexOf(f) }?.takeIf { it >= 0 } ?: ffrIndex
        dynamicFfr = p.dynamicFfr ?: dynamicFfr
        sharpening = p.enableSharpening
        superRes = p.enableSuperResolution
        gpuBoost = p.gpuBoost
    }

    val draft = OptimizationProfile(
        id = UUID.randomUUID().toString(),
        name = name.ifBlank { "自定义方案" },
        packageName = packageName.trim().ifBlank { null },
        targetDevice = device,
        presetMode = OptimizationPresetMode.CUSTOM,
        resolutionScale = scale,
        refreshRateHz = device.supportedRefreshRates.getOrNull(refreshIndex),
        cpuLevel = cpuLevel,
        gpuLevel = gpuLevel,
        ffrLevel = FfrLevel.entries.getOrNull(ffrIndex) ?: FfrLevel.MEDIUM,
        dynamicFfr = dynamicFfr,
        enableSharpening = sharpening,
        enableSuperResolution = superRes,
        gpuBoost = gpuBoost,
        updatedAtMs = System.currentTimeMillis()
    )

    val context = androidx.compose.ui.platform.LocalContext.current
    CategoryList {
        item {
            SectionCard(
                title = "OmniBoost 智擎优化中心",
                subtitle = "支持每款游戏 HD+ / 性能 / 续航多档预设、无感 Auto-Detect、录屏增强，以及联动应用音量与按键映射",
                trailing = {
                    SpatialActionButton(
                        text = "打开 OmniBoost 窗口",
                        icon = Icons.Rounded.AutoAwesome,
                        accent = tokens.accentBlue,
                        onClick = { com.omniquest.app.ui.openToolWindow(context, "qgo") }
                    )
                }
            ) {}
        }
        if (adb != AdbConnectionState.CONNECTED) {
            item {
                PermissionRequiredCard(
                    title = "写入渲染参数需要 ADB 授权",
                    description = "编辑与保存配置不需要 ADB；应用并回读验证需要连接本地 ADB（当前：${adbLabel(adb)}）。",
                    actionLabel = "连接 ADB",
                    isAdbRequirement = true,
                    onGrantClick = { vm.connectAdb() }
                )
            }
        }

        item {
            SectionCard(title = "方案信息", subtitle = "留空包名 = 全局方案；SYSTEM_HOME = Horizon 主界面") {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("方案名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = packageName,
                    onValueChange = { packageName = it },
                    label = { Text("绑定包名（可留空）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                InfoRow("目标设备", "${device.displayName} · 原生 ${device.nativeEyeWidth}×${device.nativeEyeHeight}")
            }
        }

        item {
            SectionCard(title = "渲染参数", subtitle = "通过内置 Shizuku / ADB 写入 debug.oculus.*，仅对冷启动的 VR/MR 游戏生效（2D 面板无效）") {
                SpatialSliderRow(
                    title = "渲染分辨率 / 超级采样倍率",
                    valueLabel = "${"%.2f".format(scale)}x (${resolvedW}×${resolvedH})",
                    value = scale,
                    valueRange = 0.6f..1.8f,
                    onValueChange = { scale = it }
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("目标刷新率", style = MaterialTheme.typography.titleSmall, color = tokens.textPrimary)
                    SpatialSegmentedPill(
                        options = device.supportedRefreshRates.map { "${it}Hz" },
                        selectedIndex = refreshIndex.coerceIn(0, device.supportedRefreshRates.lastIndex),
                        onSelect = { refreshIndex = it }
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    SpatialSliderRow(
                        title = "CPU 性能等级",
                        valueLabel = "Level $cpuLevel / ${device.maxCpuLevel}",
                        value = cpuLevel.toFloat(),
                        valueRange = 0f..device.maxCpuLevel.toFloat(),
                        steps = (device.maxCpuLevel - 1).coerceAtLeast(0),
                        onValueChange = { cpuLevel = it.toInt() },
                        modifier = Modifier.weight(1f)
                    )
                    SpatialSliderRow(
                        title = "GPU 性能等级",
                        valueLabel = "Level $gpuLevel / ${device.maxGpuLevel}",
                        value = gpuLevel.toFloat(),
                        valueRange = 0f..device.maxGpuLevel.toFloat(),
                        steps = (device.maxGpuLevel - 1).coerceAtLeast(0),
                        onValueChange = { gpuLevel = it.toInt() },
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("固定注视点渲染 (FFR)", style = MaterialTheme.typography.titleSmall, color = tokens.textPrimary)
                    SpatialSegmentedPill(
                        options = FfrLevel.entries.map { it.label },
                        selectedIndex = ffrIndex.coerceIn(0, FfrLevel.entries.lastIndex),
                        onSelect = { ffrIndex = it }
                    )
                }
                SpatialToggleRow("动态注视点渲染 (DFR)", "根据视线动态调整边缘渲染密度", dynamicFfr, { dynamicFfr = it })
                SpatialToggleRow("GPU 性能增强 (Adreno Boost)", "写入 debug.oculus.adrenoboost=1 并拉高 GPU 等级", gpuBoost, { gpuBoost = it })
            }
        }

        item {
            SectionCard(title = "参数摘要", subtitle = "应用前请确认换算结果，避免超出设备能力") {
                InfoRow("方案名称", draft.name)
                InfoRow("绑定目标", draft.packageName ?: "全局")
                InfoRow("输出单眼分辨率", "${resolvedW}×${resolvedH}")
                InfoRow("目标刷新率", draft.refreshRateHz?.let { "${it}Hz" } ?: "系统默认")
                InfoRow("CPU / GPU 等级", "Level $cpuLevel / Level $gpuLevel")
                InfoRow("FFR / 动态 FFR", "${draft.ffrLevel?.label ?: "默认"} / ${if (dynamicFfr) "开" else "关"}")
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SpatialActionButton("立即应用并验证", icon = Icons.Rounded.AutoAwesome, onClick = { vm.applyProfile(draft) })
                    SpatialActionButton("保存到配置库", icon = Icons.Rounded.Save, onClick = { vm.saveProfile(draft) })
                    SpatialActionButton("恢复系统默认", icon = Icons.Rounded.RestartAlt, compact = true, onClick = { vm.resetOptimization() })
                }
            }
        }

        lastResult?.let { res ->
            item {
                SectionCard(
                    title = if (res.success) "应用成功 · 回读验证通过" else "应用失败",
                    subtitle = res.error ?: "已通过 getprop 回读确认属性值"
                ) {
                    res.verifiedProps.forEach { (key, value) ->
                        InfoRow(key, value.ifBlank { "(默认)" }, valueColor = tokens.accentCyan)
                    }
                    res.warnings.forEach { warning ->
                        Text("⚠ $warning", style = MaterialTheme.typography.bodySmall, color = tokens.accentAmber)
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "我的方案 (${myProfiles.size})",
                subtitle = "点击卡片把参数载入上方编辑器；应用/删除直接写入数据库与设备"
            ) {
                if (myProfiles.isEmpty()) {
                    Text(
                        "还没有自建方案。调整上方参数后点击「保存到配置库」即可出现在这里。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textSecondary
                    )
                } else {
                    myProfiles.forEachIndexed { index, p ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(p.name, style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                                Text(
                                    "${p.packageName ?: "全局"} · ${"%.2f".format(p.resolutionScale)}x · ${p.refreshRateHz ?: "--"}Hz · CPU ${p.cpuLevel ?: "动态"} / GPU ${p.gpuLevel ?: "动态"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.textTertiary
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SpatialActionButton("载入", compact = true, onClick = { loadInto(p) })
                                SpatialActionButton("应用", compact = true, accent = tokens.accentGreen, onClick = { vm.applyProfile(p) })
                                SpatialActionButton("删除", icon = Icons.Rounded.Delete, compact = true, onClick = { pendingDelete = p })
                            }
                        }
                        if (index != myProfiles.lastIndex) {
                            HorizontalDivider(color = tokens.divider, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }
        }

        item {
            UnsupportedCapabilityBanner(
                title = "锐化 / 超分辨率 / GPU Boost 的实际生效情况",
                reason = "这些开关会写入对应 debug.oculus.* 属性并回读，但不同 Horizon OS 版本是否真正启用取决于运行时；" +
                    "应用后请以「性能测试」页的采样与画质观感为准，面板不会虚报为已生效。"
            )
        }
    }

    pendingDelete?.let { p ->
        DangerousConfirmDialog(
            title = "删除配置「${p.name}」？",
            message = "删除后不可恢复，已绑定它的应用会失去绑定关系。",
            confirmLabel = "删除",
            onConfirm = {
                vm.deleteProfile(p.id)
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null }
        )
    }
}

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
