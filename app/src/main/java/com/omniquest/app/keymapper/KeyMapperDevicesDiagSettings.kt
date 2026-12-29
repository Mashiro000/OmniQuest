package com.omniquest.app.keymapper

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.ui.category.CategoryList
import com.omniquest.app.ui.category.InfoRow
import com.omniquest.app.ui.category.SectionCard
import com.omniquest.app.ui.openToolWindow
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.SmoothRoundedCornerShape
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialSegmentedPill
import com.omniquest.core.designsystem.SpatialSliderRow
import com.omniquest.core.designsystem.SpatialTextField
import com.omniquest.core.designsystem.SpatialToggleRow
import com.omniquest.core.designsystem.StatusChip
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 4. 设备（4.1 设备列表 / 4.2 设备详情 / 4.3 按键检测）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KeyMapperDevicesTab(
    config: KeyMapperConfig,
    controller: KeyMapperController,
    onCreateRuleWithKey: (keyCode: Int, deviceId: String?) -> Unit,
    onNotice: (String) -> Unit
) {
    val tokens = LocalSpatialTokens.current
    val detectedKeys by controller.detectedKeys.collectAsState()
    val runtime by controller.runtimeState.collectAsState()
    var subTab by remember { mutableIntStateOf(0) } // 0=设备列表, 1=按键检测
    if (subTab == 1) {
        androidx.lifecycle.compose.LifecycleResumeEffect(controller) {
            controller.detectingKeys.value = true
            onPauseOrDispose { controller.detectingKeys.value = false }
        }
    }
    var selectedDeviceId by remember { mutableStateOf<String?>(null) }
    var aliasInput by remember { mutableStateOf("") }

    CategoryList {
        item {
            SectionCard(
                title = "输入设备与按键检测",
                subtitle = "按机身内置按键、游戏手柄、蓝牙与 USB 外设分组管理，并实时检测实体按键是否传给系统",
                trailing = {
                    SpatialActionButton(
                        text = "扫描设备",
                        icon = Icons.Rounded.Refresh,
                        compact = true,
                        onClick = {
                            controller.refreshInputDevices()
                            onNotice("已刷新已连接输入设备列表")
                        }
                    )
                }
            ) {
                SpatialSegmentedPill(
                    options = listOf("设备列表 (${config.devices.size})", "实时按键检测 (${detectedKeys.size})"),
                    selectedIndex = subTab,
                    onSelect = { subTab = it },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        if (subTab == 0) {
            val detailDev = config.devices.firstOrNull { it.id == selectedDeviceId }
            if (detailDev != null) {
                item {
                    val boundRules = controller.findRulesUsingDevice(detailDev.id)
                    SectionCard(
                        title = "设备详情：${detailDev.displayName()}",
                        subtitle = "原始名称：${detailDev.name} · 类型：${detailDev.category.label}",
                        trailing = {
                            SpatialActionButton(text = "收起详情", compact = true, onClick = { selectedDeviceId = null })
                        }
                    ) {
                        InfoRow(label = "连接状态", value = if (detailDev.connected) "已连接" else "离线", valueColor = if (detailDev.connected) tokens.accentGreen else tokens.textTertiary)
                        InfoRow(label = "Vendor / Product ID", value = "0x${detailDev.vendorId.toString(16)} / 0x${detailDev.productId.toString(16)}")
                        InfoRow(label = "已绑定专属规则", value = "${boundRules.size} 条")
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpatialTextField(value = aliasInput, onValueChange = { aliasInput = it }, placeholder = "自定义设备备注名（如 Xbox 白色手柄）", modifier = Modifier.weight(1f))
                            SpatialActionButton(
                                text = "重命名",
                                accent = tokens.accentBlue,
                                compact = true,
                                onClick = {
                                    controller.renameDevice(detailDev.id, aliasInput)
                                    onNotice("已更新设备名称")
                                }
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpatialActionButton(
                                text = "为此设备新建专属规则",
                                icon = Icons.Rounded.Add,
                                accent = tokens.accentGreen,
                                compact = true,
                                onClick = { onCreateRuleWithKey(0, detailDev.id) }
                            )
                            val otherDev = config.devices.firstOrNull { it.id != detailDev.id }
                            if (otherDev != null && boundRules.isNotEmpty()) {
                                SpatialActionButton(
                                    text = "复制规则到「${otherDev.displayName()}」",
                                    icon = Icons.Rounded.ContentCopy,
                                    compact = true,
                                    onClick = {
                                        val count = controller.copyDeviceRules(detailDev.id, otherDev.id)
                                        onNotice("已复制 $count 条规则到 ${otherDev.displayName()}")
                                    }
                                )
                            }
                        }
                    }
                }
            }

            InputDeviceCategory.entries.forEach { cat ->
                val list = config.devices.filter { it.category == cat }
                if (list.isNotEmpty()) {
                    item {
                        SectionCard(title = cat.label, subtitle = "共 ${list.size} 台设备") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                list.forEach { dev ->
                                    val boundCount = controller.findRulesUsingDevice(dev.id).size
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(SmoothRoundedCornerShape(12.dp))
                                            .background(tokens.cardElevated)
                                            .clickable {
                                                selectedDeviceId = dev.id
                                                aliasInput = dev.alias
                                            }
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(dev.displayName(), style = MaterialTheme.typography.titleSmall, color = tokens.textPrimary)
                                            Text("原始名：${dev.name} · 绑定规则 $boundCount 条", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                                        }
                                        StatusChip(
                                            label = if (dev.connected) "在线" else "离线",
                                            color = if (dev.connected) tokens.accentGreen else tokens.textTertiary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // 4.3 按键检测（支持一键带入新建规则）
            item {
                SectionCard(
                    title = "实时按键检测",
                    subtitle = "按下 Quest 音量键、蓝牙手柄按钮或外接键盘按键，实时查看键码、来源设备与重复状态",
                    trailing = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (runtime.shizukuConnected) {
                                SpatialActionButton(
                                    text = if (runtime.privilegedGamepadMonitorActive) "停止底层监听" else "启动底层手柄监听",
                                    accent = if (runtime.privilegedGamepadMonitorActive) tokens.accentAmber else tokens.accentGreen,
                                    compact = true,
                                    onClick = {
                                        if (runtime.privilegedGamepadMonitorActive) {
                                            controller.stopPrivilegedGamepadMonitor()
                                            onNotice("已停止 Shizuku 底层手柄监听")
                                        } else {
                                            controller.startPrivilegedGamepadMonitor()
                                            onNotice("已启动 Shizuku 底层手柄监听（InputEvent）")
                                        }
                                    }
                                )
                            }
                            SpatialActionButton(text = "清空记录", compact = true, onClick = { controller.clearDetectedKeys() })
                        }
                    }
                ) {
                    if (detectedKeys.isEmpty()) {
                        Text(
                            "请直接按下任意实体按键（如头显音量+ / 音量-、手柄按键、十字键或扳机 LT/RT）。检测成功后可一键带入新建映射规则。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.textSecondary
                        )
                    } else {
                        val fmt = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()) }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            detectedKeys.take(15).forEach { ev ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(SmoothRoundedCornerShape(12.dp))
                                        .background(tokens.cardElevated)
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            "${ev.keyName} (#${ev.keyCode}) · ${ev.actionLabel}${if (ev.isRepeat) " [重复]" else ""} · [${ev.eventSource}]",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = tokens.textPrimary
                                        )
                                        Text(
                                            "${fmt.format(Date(ev.timestampMs))} · ${ev.deviceName} · scan ${ev.scanCode} · source 0x${ev.source.toString(16)}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = tokens.textSecondary
                                        )
                                    }
                                    SpatialActionButton(
                                        text = "用此键建规则",
                                        icon = Icons.Rounded.Add,
                                        accent = tokens.accentBlue,
                                        compact = true,
                                        onClick = { onCreateRuleWithKey(ev.keyCode, ev.deviceId) }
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
 * 5. 测试与诊断（5.1 实时测试 / 5.2 执行日志 / 5.3 冲突检查 / 5.4 服务诊断）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KeyMapperDiagnosticsTab(
    vm: OmniQuestViewModel,
    config: KeyMapperConfig,
    runtime: KeyMapperRuntimeState,
    controller: KeyMapperController,
    onJumpEditRule: (String) -> Unit,
    onJumpAuthSettings: () -> Unit,
    onJumpKeyDetector: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSpatialTokens.current
    val traces by controller.dryRunTraces.collectAsState()
    val inputs by controller.detectedKeys.collectAsState()
    val ruleProgress by controller.ruleRunProgress.collectAsState()
    val runningRules by controller.runningRuleIds.collectAsState()
    val logs by controller.eventLogs.collectAsState()
    val conflicts by controller.conflicts.collectAsState()

    var subTab by remember { mutableIntStateOf(0) } // 0=实时测试, 1=执行日志, 2=冲突检查, 3=服务诊断
    if (subTab == 0) {
        androidx.lifecycle.compose.LifecycleResumeEffect(controller) {
            controller.detectingKeys.value = true
            onPauseOrDispose { controller.detectingKeys.value = false }
        }
    }
    var logFilterResult by remember { mutableIntStateOf(0) } // 0=全部, 1=仅成功, 2=仅失败
    var expandedLogId by remember { mutableStateOf<Long?>(null) }

    CategoryList {
        item {
            SectionCard(
                title = "测试与诊断",
                subtitle = "实时追踪按键处理链路、排查规则冲突与区分「未收到按键 / 条件不满足 / 缺少权限」"
            ) {
                SpatialSegmentedPill(
                    options = listOf(
                        "实时测试",
                        "执行日志 (${logs.size})",
                        "冲突检查 (${conflicts.size})",
                        "服务诊断"
                    ),
                    selectedIndex = subTab,
                    onSelect = { subTab = it },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        when (subTab) {
            0 -> {
                // 5.1 实时测试
                item {
                    SectionCard(
                        title = "实时测试链路（干跑 / 试运行）",
                        subtitle = "按下实体键后显示：收到的按键 → 识别的手势 → 匹配场景 → 命中的规则 → 执行结果",
                        trailing = {
                            SpatialActionButton(text = "清空追踪", compact = true, onClick = { controller.clearDryRunTraces() })
                        }
                    ) {
                        SpatialToggleRow(
                            title = "仅观察",
                            subtitle = if (runtime.dryRunEnabled) "已激活：正在捕获按键处理链路" else "开启后按下实体键即可观察匹配过程",
                            checked = runtime.dryRunEnabled,
                            onCheckedChange = { controller.setDryRunConfig(it, false, runtime.dryRunTargetRuleId) }
                        )
                        if (inputs.isEmpty()) Text("尚未观察到 Android 按键事件。", color = tokens.textSecondary)
                        inputs.take(4).forEach { event ->
                            Text("[${event.eventSource}] ${event.deviceName} · ${event.keyName} (#${event.keyCode}, scan ${event.scanCode}) · ${event.actionLabel}", color = tokens.textSecondary)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("测试范围", style = MaterialTheme.typography.labelLarge, color = tokens.textSecondary)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            KmSelectablePill(
                                label = "全部当前配置",
                                selected = runtime.dryRunTargetRuleId == null,
                                accent = tokens.accentBlue,
                                onClick = { controller.setDryRunConfig(runtime.dryRunEnabled, runtime.dryRunExecuteActions, null) }
                            )
                            config.rules.take(8).forEach { r ->
                                KmSelectablePill(
                                    label = r.displayTitle(),
                                    selected = runtime.dryRunTargetRuleId == r.id,
                                    accent = tokens.accentPurple,
                                    onClick = { controller.setDryRunConfig(runtime.dryRunEnabled, runtime.dryRunExecuteActions, r.id) }
                                )
                            }
                        }
                    }
                }

                items(traces, key = { it.id }) { tr ->
                    SectionCard(
                        title = "${tr.receivedKey} → ${tr.recognizedGesture}",
                        subtitle = "场景：${tr.matchedScene} · 命中规则：${tr.matchedRuleTitle ?: "无"}",
                        trailing = {
                            StatusChip(
                                label = if (tr.dryRunOnly) "干跑" else "试运行",
                                color = if (tr.dryRunOnly) tokens.accentBlue else tokens.accentGreen
                            )
                        }
                    ) {
                        Text(tr.executionResult, style = MaterialTheme.typography.bodySmall, color = tokens.textPrimary)
                    }
                }
            }

            1 -> {
                // 5.2 执行日志
                item {
                    SectionCard(
                        title = "组合执行与日志",
                        trailing = {
                            SpatialActionButton(text = "清空日志", compact = true, onClick = { controller.clearLogs() })
                        }
                    ) {
                        ruleProgress.take(6).forEach { Text(it, color = tokens.textSecondary) }
                        config.rules.filter { it.id in runningRules }.forEach { rule ->
                            SpatialActionButton(text = "取消 · ${rule.displayTitle()}", compact = true,
                                onClick = { controller.cancelRuleRun(rule.id) })
                        }
                        SpatialSegmentedPill(
                            options = listOf("全部 (${logs.size})", "仅成功", "仅失败"),
                            selectedIndex = logFilterResult,
                            onSelect = { logFilterResult = it },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                val filteredLogs = logs.filter {
                    when (logFilterResult) {
                        1 -> it.success
                        2 -> !it.success
                        else -> true
                    }
                }
                items(filteredLogs, key = { it.id }) { log ->
                    val expanded = expandedLogId == log.id
                    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
                    SectionCard(
                        title = "${fmt.format(Date(log.timestampMs))} · ${log.keyName} · ${log.detail}",
                        subtitle = "场景：${log.sceneName} · 耗时 ${log.durationMs}ms${if (log.matchedRuleName != null) " · 规则：${log.matchedRuleName}" else ""}",
                        trailing = {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                StatusChip(label = if (log.success) "成功" else "失败", color = if (log.success) tokens.accentGreen else tokens.accentRed)
                                SpatialActionButton(text = if (expanded) "收起" else "详情", compact = true, onClick = { expandedLogId = if (expanded) null else log.id })
                            }
                        }
                    ) {
                        if (expanded) {
                            if (log.conditionSummary.isNotBlank()) InfoRow(label = "条件判断", value = log.conditionSummary)
                            if (log.deviceName.isNotBlank()) InfoRow(label = "来源设备", value = log.deviceName)
                            if (log.foregroundPackage.isNotBlank()) InfoRow(label = "前台应用", value = log.foregroundPackage)
                            log.stepResults.forEach { step ->
                                Text("• $step", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                            }
                            Spacer(Modifier.height(8.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (log.matchedRuleId != null) {
                                    SpatialActionButton(text = "跳回编辑规则", icon = Icons.Rounded.Edit, compact = true, onClick = { onJumpEditRule(log.matchedRuleId) })
                                }
                                if (log.missingPermissionKey != null || !log.success) {
                                    SpatialActionButton(text = "前往授权页", icon = Icons.Rounded.Security, accent = tokens.accentAmber, compact = true, onClick = onJumpAuthSettings)
                                }
                                SpatialActionButton(
                                    text = "复制诊断",
                                    icon = Icons.Rounded.ContentCopy,
                                    compact = true,
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("keymapper_log", "${log.keyName} | ${log.detail} | ${log.stepResults.joinToString("; ")}"))
                                        vm.showNotice("已复制该条诊断信息")
                                    }
                                )
                            }
                        }
                    }
                }
            }

            2 -> {
                // 5.3 冲突检查
                if (conflicts.isEmpty()) {
                    item {
                        SectionCard(title = "未发现规则冲突", subtitle = "所有已启用规则的触发按键、手势和场景优先级均无重叠竞争") {}
                    }
                } else {
                    items(conflicts, key = { it.id }) { cf ->
                        SectionCard(
                            title = cf.title,
                            subtitle = "冲突场景：${cf.sceneName}",
                            trailing = {
                                StatusChip(label = "${cf.severity}风险", color = if (cf.severity == "高") tokens.accentRed else tokens.accentAmber)
                            }
                        ) {
                            Text(cf.detail, style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                            Spacer(Modifier.height(8.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                cf.ruleIds.forEach { rId ->
                                    val title = config.rules.firstOrNull { it.id == rId }?.displayTitle() ?: rId
                                    SpatialActionButton(
                                        text = "编辑：$title",
                                        icon = Icons.Rounded.Edit,
                                        compact = true,
                                        onClick = { onJumpEditRule(rId) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            3 -> {
                // 5.4 服务诊断
                item {
                    SectionCard(
                        title = "故障分流诊断",
                        subtitle = "清晰区分「设备没收到键 / 规则条件不满足 / 动作缺少权限」三类问题"
                    ) {
                        InfoRow("1. 无障碍按键拦截服务", if (runtime.fullyActive) "正常已绑定" else "未绑定（将导致无法捕获按键）", valueColor = if (runtime.fullyActive) tokens.accentGreen else tokens.accentRed)
                        InfoRow("2. 内置 Shizuku 特权桥", if (runtime.shizukuConnected) "已连接" else "未启动（模拟按键/Shell/输入文本受限）", valueColor = if (runtime.shizukuConnected) tokens.accentGreen else tokens.accentAmber)
                        InfoRow("3. WRITE_SECURE_SETTINGS", if (runtime.writeSecureSettingsGranted) "已授予" else "未授予", valueColor = if (runtime.writeSecureSettingsGranted) tokens.accentGreen else tokens.textSecondary)
                        InfoRow("4. 悬浮窗 / 系统设置权限", "${if (runtime.overlayGranted) "悬浮窗正常" else "缺悬浮窗"} · ${if (runtime.writeSettingsGranted) "系统设置正常" else "缺系统设置"}", valueColor = tokens.textPrimary)
                        Spacer(Modifier.height(10.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpatialActionButton(text = "去按键检测验证是否收键", accent = tokens.accentBlue, compact = true, onClick = onJumpKeyDetector)
                            SpatialActionButton(text = "Shizuku 一键补全授权", icon = Icons.Rounded.Security, accent = tokens.accentGreen, compact = true, onClick = { vm.enableKeyMapperServiceViaShizuku() })
                            SpatialActionButton(text = "打开 Shizuku 窗口", compact = true, onClick = { openToolWindow(context, "shizuku") })
                        }
                    }
                }
            }
        }
    }
}

/**
 * 6. 设置（6.1 服务与权限 / 6.2 全局行为 / 6.3 外观与反馈 / 6.4 备份与迁移 / 6.5 隐私与日志）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KeyMapperSettingsTab(
    vm: OmniQuestViewModel,
    config: KeyMapperConfig,
    runtime: KeyMapperRuntimeState,
    controller: KeyMapperController
) {
    val context = LocalContext.current
    val tokens = LocalSpatialTokens.current
    var subTab by remember { mutableIntStateOf(0) } // 0=服务与权限, 1=行为与外观, 2=备份与隐私
    var backupJsonInput by remember { mutableStateOf("") }
    var importSceneIds by remember { mutableStateOf<Set<String>?>(null) }
    var importPreview by remember { mutableStateOf<BackupImportPreview?>(null) }
    var pendingExport by remember { mutableStateOf<String?>(null) }
    val backupScope = rememberCoroutineScope()
    val createBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val json = pendingExport
        pendingExport = null
        if (uri != null && json != null) backupScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    requireNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use { it.write(json) }
                }
            }
            vm.showNotice(result.fold({ "已导出 OmniKey 备份" }, { it.message ?: "导出失败" }))
        }
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) backupScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use { it.readText() }
                }
            }
            result.onSuccess { raw ->
                backupJsonInput = raw
                importSceneIds = null
                controller.previewBackupImport(raw)
                    .onSuccess { importPreview = it }
                    .onFailure { importPreview = null; vm.showNotice(it.message ?: "备份格式无效") }
            }.onFailure { vm.showNotice(it.message ?: "读取失败") }
        }
    }

    CategoryList {
        item {
            SectionCard(title = androidx.compose.ui.res.stringResource(com.omniquest.app.R.string.omnikey_settings_title), subtitle = "管理无障碍与 Shizuku 授权、全局手势阈值、备份迁移与隐私排除") {
                SpatialSegmentedPill(
                    options = listOf("服务与权限", "行为与反馈", "备份与隐私"),
                    selectedIndex = subTab,
                    onSelect = { subTab = it },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        when (subTab) {
            0 -> {
                item {
                    SectionCard(title = "6.1 服务与权限中心", subtitle = "展示每项权限解锁的具体动作与当前头显支持情况") {
                        InfoRow("无障碍服务（解锁全局按键拦截/导航/截图）", if (runtime.fullyActive) "已就绪" else "未启用", valueColor = if (runtime.fullyActive) tokens.accentGreen else tokens.accentAmber)
                        InfoRow("内置 Shizuku（解锁自动授权/模拟组合键/Shell/文本输入）", if (runtime.shizukuConnected) "已连接" else "未启动", valueColor = if (runtime.shizukuConnected) tokens.accentGreen else tokens.accentAmber)
                        InfoRow("修改系统设置（解锁亮度/旋转切换）", if (runtime.writeSettingsGranted) "已授权" else "需授权", valueColor = if (runtime.writeSettingsGranted) tokens.accentGreen else tokens.textSecondary)
                        InfoRow("悬浮窗权限（解锁性能 HUD 切换）", if (runtime.overlayGranted) "已授权" else "需授权", valueColor = if (runtime.overlayGranted) tokens.accentGreen else tokens.textSecondary)
                        InfoRow("闪光灯硬件（手电筒动作）", if (runtime.hasFlashlight) "支持" else "当前头显不支持", valueColor = if (runtime.hasFlashlight) tokens.accentGreen else tokens.accentRed)
                        InfoRow("息屏 / 锁屏按键捕获", "受 Horizon OS 电源策略限制，亮屏时稳定可用", valueColor = tokens.textSecondary)
                        Spacer(Modifier.height(10.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpatialActionButton(text = "Shizuku 一键全部授权", icon = Icons.Rounded.Security, accent = tokens.accentGreen, onClick = { vm.enableKeyMapperServiceViaShizuku() })
                            SpatialActionButton(text = "打开 Shizuku 窗口", compact = true, onClick = { openToolWindow(context, "shizuku") })
                            SpatialActionButton(text = "系统无障碍设置", icon = Icons.Rounded.Settings, compact = true, onClick = { vm.openAccessibilitySettings() })
                            if (runtime.accessibilityEnabled) {
                                SpatialActionButton(text = "停用无障碍服务", icon = Icons.Rounded.Stop, accent = tokens.accentRed, compact = true, onClick = { vm.disableKeyMapperServiceViaShizuku() })
                            }
                        }
                    }
                }
            }

            1 -> {
                item {
                    SectionCard(title = "6.2 全局映射行为", subtitle = "配置默认手势阈值、原键策略与临时暂停") {
                        SpatialToggleRow(
                            title = "临时暂停全部映射",
                            subtitle = "遇到误映射或原键被拦截时可立即暂停恢复操作",
                            checked = config.paused,
                            onCheckedChange = { vm.setKeyMapperPaused(it) }
                        )
                        HorizontalDivider(color = tokens.divider)
                        SpatialSliderRow(
                            title = "默认长按阈值",
                            valueLabel = "${config.longPressDelayMs} ms",
                            value = config.longPressDelayMs.toFloat(),
                            valueRange = 200f..1200f,
                            steps = 19,
                            onValueChange = { v -> vm.updateKeyMapperConfig { it.copy(longPressDelayMs = (v / 50f).roundToLong() * 50L) } }
                        )
                        SpatialSliderRow(
                            title = "默认双击 / 连击窗口",
                            valueLabel = "${config.doublePressDelayMs} ms",
                            value = config.doublePressDelayMs.toFloat(),
                            valueRange = 140f..600f,
                            steps = 22,
                            onValueChange = { v -> vm.updateKeyMapperConfig { it.copy(doublePressDelayMs = (v / 20f).roundToLong() * 20L) } }
                        )
                        SpatialSliderRow(
                            title = "默认按住重复间隔",
                            valueLabel = "${config.repeatIntervalMs} ms",
                            value = config.repeatIntervalMs.toFloat(),
                            valueRange = 80f..800f,
                            steps = 14,
                            onValueChange = { v -> vm.updateKeyMapperConfig { it.copy(repeatIntervalMs = (v / 20f).roundToLong() * 20L) } }
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("默认原键策略", style = MaterialTheme.typography.labelLarge, color = tokens.textSecondary)
                        Spacer(Modifier.height(6.dp))
                        SpatialSegmentedPill(
                            options = KeyBehaviorMode.entries.map { it.label },
                            selectedIndex = KeyBehaviorMode.entries.indexOf(config.defaultKeyBehavior),
                            onSelect = { idx -> vm.updateKeyMapperConfig { it.copy(defaultKeyBehavior = KeyBehaviorMode.entries[idx]) } },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                item {
                    SectionCard(title = "6.3 外观与反馈") {
                        SpatialToggleRow(
                            title = "触发时触觉震动反馈",
                            checked = config.hapticFeedback,
                            onCheckedChange = { enabled -> vm.updateKeyMapperConfig { it.copy(hapticFeedback = enabled) } }
                        )
                        SpatialToggleRow(
                            title = "触发时弹出提示文字 (Toast)",
                            checked = config.showTriggerToast,
                            onCheckedChange = { enabled -> vm.updateKeyMapperConfig { it.copy(showTriggerToast = enabled) } }
                        )
                        SpatialToggleRow(
                            title = "紧凑规则列表密度",
                            subtitle = "开启后每页显示更多映射规则卡片",
                            checked = config.compactListDensity,
                            onCheckedChange = { enabled -> vm.updateKeyMapperConfig { it.copy(compactListDensity = enabled) } }
                        )
                    }
                }
            }

            2 -> {
                item {
                    SectionCard(title = "6.4 备份与迁移", subtitle = "支持完整 JSON 导出、导入前变更预览与自动快照回滚") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpatialActionButton(
                                text = "导出完整配置到剪贴板",
                                icon = Icons.Rounded.ContentCopy,
                                accent = tokens.accentBlue,
                                onClick = {
                                    val dump = controller.exportBackupJson()
                                    backupJsonInput = dump
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("omniquest_keymapper_backup", dump))
                                    vm.showNotice("已复制完整备份 JSON（${dump.length} 字符）")
                                }
                            )
                            SpatialActionButton(
                                text = "导出当前配置到剪贴板",
                                compact = true,
                                onClick = {
                                    val dump = controller.exportBackupJson(onlySceneId = config.activeSceneId)
                                    backupJsonInput = dump
                                    importPreview = null
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("OmniKey", dump))
                                }
                            )
                            SpatialActionButton(
                                text = "恢复导入前快照",
                                icon = Icons.Rounded.Restore,
                                compact = true,
                                onClick = {
                                    val res = controller.restoreRollbackSnapshot()
                                    vm.showNotice(res.getOrElse { it.message ?: "无可恢复快照" })
                                }
                            )
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpatialActionButton(text = "保存全部配置文件", compact = true, onClick = {
                                pendingExport = controller.exportBackupJson()
                                createBackup.launch("OmniKey.json")
                            })
                            SpatialActionButton(text = "保存当前配置文件", compact = true, onClick = {
                                pendingExport = controller.exportBackupJson(onlySceneId = config.activeSceneId)
                                createBackup.launch("OmniKey-profile.json")
                            })
                            SpatialActionButton(text = "选择备份文件", compact = true, onClick = {
                                openBackup.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                            })
                        }
                        Spacer(Modifier.height(10.dp))
                        SpatialTextField(
                            value = backupJsonInput,
                            onValueChange = { backupJsonInput = it; importPreview = null },
                            placeholder = "在此粘贴备份 JSON，点击下方预览后导入",
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpatialActionButton(
                                text = "预览导入变更",
                                compact = true,
                                enabled = backupJsonInput.isNotBlank(),
                                onClick = {
                                    val res = controller.previewBackupImport(backupJsonInput)
                                    res.onSuccess { importSceneIds = null; importPreview = it }
                                        .onFailure { vm.showNotice("JSON 解析失败：${it.message}") }
                                }
                            )
                            if (importPreview != null) {
                                SpatialActionButton(
                                    text = "合并导入",
                                    accent = tokens.accentGreen,
                                    compact = true,
                                    onClick = {
                                        val res = controller.importBackupJson(importPreview!!.rawJson, replaceExisting = false, selectedSceneIds = importSceneIds)
                                        vm.showNotice(res.getOrElse { it.message ?: "导入失败" })
                                        importPreview = null
                                    }
                                )
                                SpatialActionButton(
                                    text = "另存为新配置",
                                    compact = true,
                                    enabled = importPreview?.profiles?.isNotEmpty() == true && importSceneIds?.isEmpty() != true,
                                    onClick = {
                                        val res = controller.importBackupJson(importPreview!!.rawJson, false, importSceneIds, asNewProfiles = true)
                                        vm.showNotice(res.getOrElse { it.message ?: "导入失败" })
                                        importPreview = null
                                    }
                                )
                                SpatialActionButton(
                                    text = "覆盖导入",
                                    enabled = importSceneIds == null,
                                    accent = tokens.accentAmber,
                                    compact = true,
                                    onClick = {
                                        val res = controller.importBackupJson(importPreview!!.rawJson, replaceExisting = true)
                                        vm.showNotice(res.getOrElse { it.message ?: "导入失败" })
                                        importPreview = null
                                    }
                                )
                            }
                        }
                        importPreview?.let { p ->
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                val all = p.profiles.map { it.id }.toSet()
                                p.profiles.forEach { scene ->
                                    val selection = importSceneIds ?: all
                                    KmSelectablePill(scene.name, scene.id in selection, tokens.accentBlue, onClick = {
                                        val next = if (scene.id in selection) selection - scene.id else selection + scene.id
                                        importSceneIds = next.takeUnless { it == all }
                                    })
                                }
                            }
                            Text("新增规则 ${p.newRuleCount} · 重复 ${p.duplicateRuleNames.size} · 冲突 ${p.conflicts.size}")
                            p.conflicts.forEach { Text(it, color = tokens.accentAmber) }
                            p.protectedBindings.forEach { Text("系统硬限制（导入后无法触发） · $it", color = tokens.accentAmber) }
                            p.unknownActions.forEach { Text("未知动作 · $it", color = tokens.accentAmber) }
                            p.missingPackages.forEach { Text("缺少应用 · $it · 待重新配置", color = tokens.accentAmber) }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "预览：包含 ${p.rulesCount} 条规则、${p.scenesCount} 个场景、${p.macrosCount} 个宏、${p.menusCount} 个菜单" +
                                    if (p.duplicateRuleNames.isNotEmpty()) "；检测到 ${p.duplicateRuleNames.size} 条同名规则" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.accentBlue
                            )
                        }
                    }
                }

                item {
                    SectionCard(title = "6.5 隐私与日志", subtitle = "控制诊断日志记录、保留时长与清除本地数据") {
                        SpatialToggleRow(
                            title = "记录按键诊断与执行日志",
                            checked = config.recordDiagnostics,
                            onCheckedChange = { enabled -> vm.updateKeyMapperConfig { it.copy(recordDiagnostics = enabled) } }
                        )
                        SpatialSliderRow(
                            title = "日志保留时长",
                            valueLabel = "${config.logRetentionHours} 小时",
                            value = config.logRetentionHours.toFloat(),
                            valueRange = 1f..72f,
                            steps = 11,
                            onValueChange = { v -> vm.updateKeyMapperConfig { it.copy(logRetentionHours = v.roundToInt()) } }
                        )
                        Spacer(Modifier.height(8.dp))
                        SpatialActionButton(
                            text = "清空全部按键映射本地数据",
                            icon = Icons.Rounded.Delete,
                            accent = tokens.accentRed,
                            compact = true,
                            onClick = {
                                controller.clearAllLocalData()
                                vm.showNotice("已清空全部按键映射本地配置与日志")
                            }
                        )
                    }
                }
            }
        }
    }
}
