package com.omniquest.app.appvolume

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.keymapper.KmSelectablePill
import com.omniquest.app.ui.category.CategoryList
import com.omniquest.app.ui.category.InfoRow
import com.omniquest.app.ui.category.SectionCard
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.SmoothRoundedCornerShape
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialSegmentedPill
import com.omniquest.core.designsystem.SpatialSliderRow
import com.omniquest.core.designsystem.SpatialTextField
import com.omniquest.core.designsystem.SpatialToggleRow
import com.omniquest.core.designsystem.StatusChip
import com.omniquest.core.designsystem.XrSwitch
import com.omniquest.core.model.InstalledAppInfo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/**
 * 3. 场景（3.1 场景列表 / 3.2 场景编辑 / 3.3 临时场景 / 3.4 提示与快捷开关）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VolumeScenesTab(
    vm: OmniQuestViewModel,
    config: AppVolumeConfig,
    installedApps: List<InstalledAppInfo>,
    appLabelMap: Map<String, String>,
    controller: AppVolumeController
) {
    val tokens = LocalSpatialTokens.current
    var editingScene by remember { mutableStateOf<VolumeScene?>(null) }

    val edit = editingScene
    if (edit != null) {
        VolumeSceneEditorView(
            initial = edit,
            installedApps = installedApps,
            appLabelMap = appLabelMap,
            onCancel = { editingScene = null },
            onSave = { saved ->
                controller.upsertScene(saved)
                vm.showNotice("已保存音量场景「${saved.name}」")
                editingScene = null
            }
        )
        return
    }

    val temp = config.tempScene
    val activeId = temp?.sceneId ?: config.activeSceneId
    val activeName = config.scenes.firstOrNull { it.id == activeId }?.name ?: "无（按设备与默认配置）"

    CategoryList {
        item {
            SectionCard(
                title = "音量场景",
                subtitle = "保存一组系统媒体音量与分应用音量配置，支持手动切换、定时临时场景与一键恢复日常音量",
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SpatialActionButton(
                            text = "恢复日常音量",
                            icon = Icons.Rounded.RestartAlt,
                            compact = true,
                            onClick = {
                                controller.restoreDailyVolume()
                                vm.showNotice("已恢复日常默认音量")
                            }
                        )
                        SpatialActionButton(
                            text = "新建场景",
                            icon = Icons.Rounded.Add,
                            accent = tokens.accentBlue,
                            onClick = { editingScene = VolumeScene(name = "自定义场景") }
                        )
                    }
                }
            ) {
                InfoRow("当前生效场景", activeName, valueColor = tokens.accentGreen)
                if (temp != null) {
                    val remMin = temp.expiresAtMs?.let { ((it - System.currentTimeMillis()).coerceAtLeast(0L) / 60_000L) + 1 }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (remMin != null) "临时场景剩余约 $remMin 分钟，结束后自动重算设备音量" else "临时场景已启用（直到手动结束）",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.accentAmber
                        )
                        SpatialActionButton(text = "结束临时场景", accent = tokens.accentAmber, compact = true, onClick = { controller.endTempScene() })
                    }
                }
                SpatialToggleRow(
                    title = "切换场景时显示提示 (Toast)",
                    checked = config.showSceneToast,
                    onCheckedChange = { enabled -> controller.updateConfig { it.copy(showSceneToast = enabled) } }
                )
            }
        }

        items(config.scenes, key = { it.id }) { sc ->
            val isActive = sc.id == activeId
            val affectedCount = (sc.appVolumes.keys + sc.mutedApps).size
            SectionCard(
                title = sc.name,
                subtitle = sc.description.ifBlank { "影响 $affectedCount 个应用" },
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (isActive) StatusChip(label = if (temp?.sceneId == sc.id) "临时生效中" else "当前生效", color = tokens.accentGreen)
                        sc.systemMediaVolume?.let { StatusChip(label = "系统 ${it}%", color = tokens.accentBlue) }
                        StatusChip(label = "$affectedCount 个应用", color = tokens.textSecondary)
                    }
                }
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpatialActionButton(
                        text = "立即启用",
                        icon = Icons.Rounded.PlayArrow,
                        accent = tokens.accentGreen,
                        compact = true,
                        onClick = { controller.activateScene(sc.id) }
                    )
                    SpatialActionButton(
                        text = "临时 30 分钟",
                        icon = Icons.Rounded.Timer,
                        compact = true,
                        onClick = { controller.activateScene(sc.id, tempDurationMinutes = 30) }
                    )
                    SpatialActionButton(
                        text = "临时 1 小时",
                        icon = Icons.Rounded.Timer,
                        compact = true,
                        onClick = { controller.activateScene(sc.id, tempDurationMinutes = 60) }
                    )
                    SpatialActionButton(text = "编辑", icon = Icons.Rounded.Edit, compact = true, onClick = { editingScene = sc })
                    SpatialActionButton(text = "复制", icon = Icons.Rounded.ContentCopy, compact = true, onClick = {
                        controller.upsertScene(sc.copy(id = UUID.randomUUID().toString(), name = "${sc.name} (副本)", isBuiltIn = false))
                        vm.showNotice("已复制场景「${sc.name}」")
                    })
                    if (!sc.isBuiltIn) {
                        SpatialActionButton(text = "删除", icon = Icons.Rounded.Delete, accent = tokens.accentRed, compact = true, onClick = {
                            controller.deleteScene(sc.id)
                            vm.showNotice("已删除场景「${sc.name}」")
                        })
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VolumeSceneEditorView(
    initial: VolumeScene,
    installedApps: List<InstalledAppInfo>,
    appLabelMap: Map<String, String>,
    onCancel: () -> Unit,
    onSave: (VolumeScene) -> Unit
) {
    val tokens = LocalSpatialTokens.current
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var desc by remember(initial.id) { mutableStateOf(initial.description) }
    var overrideSys by remember(initial.id) { mutableStateOf(initial.systemMediaVolume != null) }
    var sysVol by remember(initial.id) { mutableIntStateOf(initial.systemMediaVolume ?: 50) }
    var appVolumes by remember(initial.id) { mutableStateOf(initial.appVolumes) }
    var mutedApps by remember(initial.id) { mutableStateOf(initial.mutedApps) }
    var appSearch by remember { mutableStateOf("") }

    CategoryList {
        item {
            SectionCard(
                title = "编辑音量场景",
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SpatialActionButton(text = "取消", compact = true, onClick = onCancel)
                        SpatialActionButton(
                            text = "保存场景",
                            icon = Icons.Rounded.Check,
                            accent = tokens.accentGreen,
                            enabled = name.isNotBlank(),
                            onClick = {
                                onSave(
                                    initial.copy(
                                        name = name.trim(),
                                        description = desc.trim(),
                                        systemMediaVolume = if (overrideSys) sysVol else null,
                                        appVolumes = appVolumes,
                                        mutedApps = mutedApps
                                    )
                                )
                            }
                        )
                    }
                }
            ) {
                SpatialTextField(value = name, onValueChange = { name = it }, placeholder = "场景名称（如 夜间 / 影院）", modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                SpatialTextField(value = desc, onValueChange = { desc = it }, placeholder = "场景说明", modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                SpatialToggleRow(title = "同时调整系统媒体音量", checked = overrideSys, onCheckedChange = { overrideSys = it })
                if (overrideSys) {
                    SpatialSliderRow(
                        title = "场景系统媒体音量",
                        valueLabel = "${sysVol}%",
                        value = sysVol.toFloat(),
                        valueRange = 0f..100f,
                        onValueChange = { sysVol = it.roundToInt() }
                    )
                }
            }
        }

        item {
            SectionCard(title = "场景应用清单与保存前预览", subtitle = "选择应用加入该场景，其余未选应用保持原样") {
                SpatialTextField(value = appSearch, onValueChange = { appSearch = it }, placeholder = "搜索应用添加到场景", modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                val candidates = remember(installedApps, appSearch) {
                    val q = appSearch.trim()
                    installedApps.filter { q.isBlank() || it.label.contains(q, true) || it.packageName.contains(q, true) }.take(8)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    candidates.forEach { app ->
                        val added = app.packageName in appVolumes || app.packageName in mutedApps
                        KmSelectablePill(
                            label = app.label,
                            selected = added,
                            accent = tokens.accentBlue,
                            onClick = {
                                if (added) {
                                    appVolumes = appVolumes - app.packageName
                                    mutedApps = mutedApps - app.packageName
                                } else {
                                    appVolumes = appVolumes + (app.packageName to 50)
                                }
                            }
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = tokens.divider)
                Spacer(Modifier.height(8.dp))
                val allPkgs = (appVolumes.keys + mutedApps).toList()
                if (allPkgs.isEmpty()) {
                    Text("尚未添加应用到该场景", style = MaterialTheme.typography.bodySmall, color = tokens.textTertiary)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        allPkgs.forEach { pkg ->
                            val lbl = appLabelMap[pkg] ?: pkg
                            val muted = pkg in mutedApps
                            val vol = if (muted) 0 else (appVolumes[pkg] ?: 50)
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(SmoothRoundedCornerShape(12.dp))
                                    .background(tokens.cardElevated)
                                    .padding(10.dp)
                            ) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(lbl, style = MaterialTheme.typography.titleSmall, color = tokens.textPrimary)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SpatialActionButton(
                                            text = if (muted) "取消静音" else "设为静音",
                                            accent = if (muted) tokens.accentRed else null,
                                            compact = true,
                                            onClick = { mutedApps = if (muted) mutedApps - pkg else mutedApps + pkg }
                                        )
                                        SpatialActionButton(text = "移除", compact = true, onClick = {
                                            appVolumes = appVolumes - pkg
                                            mutedApps = mutedApps - pkg
                                        })
                                    }
                                }
                                if (!muted) {
                                    SpatialSliderRow(
                                        title = "目标音量",
                                        valueLabel = "${vol}%",
                                        value = vol.toFloat(),
                                        valueRange = 0f..100f,
                                        onValueChange = { appVolumes = appVolumes + (pkg to it.roundToInt()) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 4. 自动化（4.1 规则列表 / 4.2 规则编辑 / 4.3 触发与恢复 / 4.4 规则预览模拟）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VolumeAutomationTab(
    vm: OmniQuestViewModel,
    config: AppVolumeConfig,
    runtime: AppVolumeRuntimeState,
    outputDevices: List<AudioOutputDeviceInfo>,
    installedApps: List<InstalledAppInfo>,
    appLabelMap: Map<String, String>,
    controller: AppVolumeController
) {
    val tokens = LocalSpatialTokens.current
    var subTab by remember { mutableIntStateOf(0) } // 0=规则列表, 1=规则预览模拟
    var editingRule by remember { mutableStateOf<VolumeAutoRule?>(null) }

    // 4.4 模拟器输入
    var simHour by remember { mutableIntStateOf(22) }
    var simDeviceId by remember { mutableStateOf(outputDevices.firstOrNull()?.id ?: "speaker") }
    var simFgPkg by remember { mutableStateOf("") }
    var simResult by remember { mutableStateOf<VolumeSimulationResult?>(null) }

    val edit = editingRule
    if (edit != null) {
        VolumeAutoRuleEditor(
            initial = edit,
            config = config,
            outputDevices = outputDevices,
            installedApps = installedApps,
            onCancel = { editingRule = null },
            onSave = { saved ->
                controller.upsertRule(saved)
                vm.showNotice("已保存自动化规则「${saved.name}」")
                editingRule = null
            }
        )
        return
    }

    CategoryList {
        item {
            SectionCard(
                title = "音量自动化",
                subtitle = "按前台应用、开始播放、时间段与音频设备自动切换场景或调节指定应用音量",
                trailing = {
                    SpatialActionButton(
                        text = "新建规则",
                        icon = Icons.Rounded.Add,
                        accent = tokens.accentBlue,
                        onClick = { editingRule = VolumeAutoRule(name = "新自动化规则") }
                    )
                }
            ) {
                SpatialSegmentedPill(
                    options = listOf("规则列表 (${config.rules.size})", "规则预览模拟"),
                    selectedIndex = subTab,
                    onSelect = { subTab = it },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        if (subTab == 0) {
            if (config.rules.isEmpty()) {
                item {
                    SectionCard(
                        title = "尚未创建自动化规则",
                        subtitle = "例如：连接蓝牙耳机时自动提高音乐音量，或晚上 22:00 自动切换「夜间低音」场景"
                    ) {}
                }
            } else {
                items(config.rules.sortedByDescending { it.priority }, key = { it.id }) { rule ->
                    val isActive = rule.id in runtime.activeRuleIds
                    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
                    SectionCard(
                        title = rule.name,
                        subtitle = buildString {
                            append("优先级 P${rule.priority}")
                            if (rule.timeEnabled) append(" · ${rule.startHour}:00-${rule.endHour}:00")
                            if (rule.deviceIds.isNotEmpty()) append(" · ${rule.deviceIds.size} 台设备")
                            if (rule.foregroundPackages.isNotEmpty()) append(" · ${rule.foregroundPackages.size} 个前台应用")
                            if (rule.lastTriggeredMs > 0) append(" · 最近触发 ${fmt.format(Date(rule.lastTriggeredMs))}")
                        },
                        trailing = {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (isActive) StatusChip(label = "当前生效", color = tokens.accentGreen)
                                SpatialActionButton(text = "编辑", icon = Icons.Rounded.Edit, compact = true, onClick = { editingRule = rule })
                                SpatialActionButton(text = "删", icon = Icons.Rounded.Delete, accent = tokens.accentRed, compact = true, onClick = { controller.deleteRule(rule.id) })
                                XrSwitch(checked = rule.enabled, onCheckedChange = { controller.upsertRule(rule.copy(enabled = it)) })
                            }
                        }
                    ) {}
                }
            }
        } else {
            // 4.4 规则预览模拟器
            item {
                SectionCard(
                    title = "4.4 规则预览模拟器",
                    subtitle = "模拟指定时间、音频输出设备与前台应用，预览命中顺序与最终生效音量"
                ) {
                    SpatialSliderRow(
                        title = "模拟时间（小时）",
                        valueLabel = "${simHour}:00",
                        value = simHour.toFloat(),
                        valueRange = 0f..23f,
                        steps = 22,
                        onValueChange = { simHour = it.roundToInt() }
                    )
                    Text("模拟输出设备", style = MaterialTheme.typography.labelLarge, color = tokens.textSecondary)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        outputDevices.forEach { dev ->
                            KmSelectablePill(label = dev.name, selected = simDeviceId == dev.id, accent = tokens.accentBlue, onClick = { simDeviceId = dev.id })
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    SpatialTextField(value = simFgPkg, onValueChange = { simFgPkg = it }, placeholder = "模拟前台应用包名（可选）", modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(10.dp))
                    SpatialActionButton(
                        text = "运行模拟预览",
                        icon = Icons.Rounded.PlayArrow,
                        accent = tokens.accentGreen,
                        onClick = { simResult = controller.simulateAutomation(simHour, simDeviceId, simFgPkg.trim()) }
                    )
                }
            }

            simResult?.let { res ->
                item {
                    SectionCard(
                        title = "模拟结果",
                        subtitle = "命中 ${res.triggeredRules.size} 条规则 · 最终场景：${res.resultingSceneName ?: "无"}"
                    ) {
                        if (res.triggeredRules.isNotEmpty()) {
                            InfoRow("命中规则顺序", res.triggeredRules.joinToString(" > ") { "${it.name}(P${it.priority})" }, valueColor = tokens.accentBlue)
                        }
                        if (res.appFinalVolumes.isEmpty()) {
                            Text("无受影响的已配置应用", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                        } else {
                            res.appFinalVolumes.entries.take(15).forEach { (pkg, pair) ->
                                InfoRow(appLabelMap[pkg] ?: pkg, "${pair.first}% (${pair.second})")
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VolumeAutoRuleEditor(
    initial: VolumeAutoRule,
    config: AppVolumeConfig,
    outputDevices: List<AudioOutputDeviceInfo>,
    installedApps: List<InstalledAppInfo>,
    onCancel: () -> Unit,
    onSave: (VolumeAutoRule) -> Unit
) {
    val tokens = LocalSpatialTokens.current
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var priority by remember(initial.id) { mutableIntStateOf(initial.priority) }
    var matchAll by remember(initial.id) { mutableStateOf(initial.matchAll) }
    var deviceIds by remember(initial.id) { mutableStateOf(initial.deviceIds) }
    var fgApps by remember(initial.id) { mutableStateOf(initial.foregroundPackages) }
    var timeEnabled by remember(initial.id) { mutableStateOf(initial.timeEnabled) }
    var startHour by remember(initial.id) { mutableIntStateOf(initial.startHour) }
    var endHour by remember(initial.id) { mutableIntStateOf(initial.endHour) }
    var actionSceneId by remember(initial.id) { mutableStateOf(initial.actionSceneId) }
    var restoreOnExit by remember(initial.id) { mutableStateOf(initial.restoreOnExit) }
    var cooldownSec by remember(initial.id) { mutableIntStateOf(initial.cooldownSeconds) }
    var appSearch by remember { mutableStateOf("") }

    CategoryList {
        item {
            SectionCard(
                title = "编辑自动化规则",
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SpatialActionButton(text = "取消", compact = true, onClick = onCancel)
                        SpatialActionButton(
                            text = "保存规则",
                            icon = Icons.Rounded.Check,
                            accent = tokens.accentGreen,
                            enabled = name.isNotBlank(),
                            onClick = {
                                onSave(
                                    initial.copy(
                                        name = name.trim(),
                                        priority = priority,
                                        matchAll = matchAll,
                                        deviceIds = deviceIds,
                                        foregroundPackages = fgApps,
                                        timeEnabled = timeEnabled,
                                        startHour = startHour,
                                        endHour = endHour,
                                        actionSceneId = actionSceneId,
                                        restoreOnExit = restoreOnExit,
                                        cooldownSeconds = cooldownSec
                                    )
                                )
                            }
                        )
                    }
                }
            ) {
                SpatialTextField(value = name, onValueChange = { name = it }, placeholder = "规则名称", modifier = Modifier.fillMaxWidth())
                SpatialSliderRow(title = "优先级", valueLabel = "P$priority", value = priority.toFloat(), valueRange = 0f..100f, steps = 19, onValueChange = { priority = (it / 5f).roundToInt() * 5 })
                SpatialSegmentedPill(
                    options = listOf("全部条件同时满足", "任一条件满足"),
                    selectedIndex = if (matchAll) 0 else 1,
                    onSelect = { matchAll = (it == 0) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        item {
            SectionCard(title = "触发条件", subtitle = "按音频输出设备、前台应用或时间段触发") {
                Text("连接指定音频设备", style = MaterialTheme.typography.labelLarge, color = tokens.textSecondary)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    outputDevices.forEach { dev ->
                        val sel = dev.id in deviceIds
                        KmSelectablePill(
                            label = dev.name,
                            selected = sel,
                            accent = tokens.accentPurple,
                            onClick = { deviceIds = if (sel) deviceIds - dev.id else deviceIds + dev.id }
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                SpatialTextField(value = appSearch, onValueChange = { appSearch = it }, placeholder = "搜索前台应用条件", modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                val apps = remember(installedApps, appSearch) {
                    val q = appSearch.trim()
                    installedApps.filter { q.isBlank() || it.label.contains(q, true) || it.packageName.contains(q, true) }.take(8)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    apps.forEach { app ->
                        val sel = app.packageName in fgApps
                        KmSelectablePill(
                            label = app.label,
                            selected = sel,
                            accent = tokens.accentBlue,
                            onClick = { fgApps = if (sel) fgApps - app.packageName else fgApps + app.packageName }
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                SpatialToggleRow(title = "时间段条件", subtitle = if (timeEnabled) "${startHour}:00 - ${endHour}:00" else "关闭", checked = timeEnabled, onCheckedChange = { timeEnabled = it })
                if (timeEnabled) {
                    SpatialSliderRow(title = "开始小时", valueLabel = "${startHour}:00", value = startHour.toFloat(), valueRange = 0f..23f, steps = 22, onValueChange = { startHour = it.roundToInt() })
                    SpatialSliderRow(title = "结束小时", valueLabel = "${endHour}:00", value = endHour.toFloat(), valueRange = 0f..23f, steps = 22, onValueChange = { endHour = it.roundToInt() })
                }
            }
        }

        item {
            SectionCard(title = "执行动作与恢复策略") {
                Text("切换至目标场景", style = MaterialTheme.typography.labelLarge, color = tokens.textSecondary)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    KmSelectablePill(label = "不切换场景", selected = actionSceneId == null, accent = tokens.textSecondary, onClick = { actionSceneId = null })
                    config.scenes.forEach { sc ->
                        KmSelectablePill(label = sc.name, selected = actionSceneId == sc.id, accent = tokens.accentGreen, onClick = { actionSceneId = sc.id })
                    }
                }
                Spacer(Modifier.height(8.dp))
                SpatialToggleRow(title = "条件结束时自动恢复原音量", checked = restoreOnExit, onCheckedChange = { restoreOnExit = it })
                SpatialSliderRow(title = "触发冷却时间（防抖）", valueLabel = "${cooldownSec} 秒", value = cooldownSec.toFloat(), valueRange = 0f..60f, steps = 11, onValueChange = { cooldownSec = (it / 5f).roundToInt() * 5 })
            }
        }
    }
}
