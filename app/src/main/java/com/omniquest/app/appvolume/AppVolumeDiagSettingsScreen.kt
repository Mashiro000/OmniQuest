package com.omniquest.app.appvolume

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.keymapper.KmSelectablePill
import com.omniquest.app.ui.category.CategoryList
import com.omniquest.app.ui.category.InfoRow
import com.omniquest.app.ui.category.SectionCard
import com.omniquest.app.ui.openToolWindow
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialSegmentedPill
import com.omniquest.core.designsystem.SpatialSliderRow
import com.omniquest.core.designsystem.SpatialTextField
import com.omniquest.core.designsystem.SpatialToggleRow
import com.omniquest.core.designsystem.StatusChip
import com.omniquest.core.model.InstalledAppInfo
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 5. 测试与诊断（5.1 调节测试 / 5.2 最近变更 / 5.3 冲突检查 / 5.4 服务与设备诊断）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VolumeDiagnosticsTab(
    vm: OmniQuestViewModel,
    config: AppVolumeConfig,
    runtime: AppVolumeRuntimeState,
    effectiveMap: Map<String, EffectiveAppVolume>,
    appLabelMap: Map<String, String>,
    controller: AppVolumeController,
    onJumpScene: () -> Unit,
    onJumpAutomation: () -> Unit,
    onJumpSettings: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSpatialTokens.current
    val scope = rememberCoroutineScope()
    val logs by controller.changeLogs.collectAsState()
    val conflicts by controller.conflicts.collectAsState()

    var subTab by remember { mutableIntStateOf(0) } // 0=调节测试, 1=最近变更, 2=冲突检查, 3=服务诊断
    val playingApps = remember(effectiveMap) { effectiveMap.values.filter { it.players.isNotEmpty() } }
    var testPkg by remember(playingApps) { mutableStateOf(playingApps.firstOrNull()?.packageName.orEmpty()) }
    var testResultText by remember { mutableStateOf("请选择一个正在播放的应用，点击下方档位试听验证实际音量变化") }

    CategoryList {
        item {
            SectionCard(
                title = "测试与诊断",
                subtitle = "检验 Shizuku 音频会话接管能力、分档试听验证、变更追溯与规则冲突检查"
            ) {
                SpatialSegmentedPill(
                    options = listOf(
                        "调节测试",
                        "最近变更 (${logs.size})",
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
                // 5.1 调节测试
                item {
                    SectionCard(
                        title = "5.1 实时调节测试（100% / 50% / 静音 / 恢复）",
                        subtitle = "测试请求是否成功下发至目标播放器，实际音量变化请佩戴头显试听确认",
                        trailing = {
                            SpatialActionButton(text = "刷新播放器", icon = Icons.Rounded.Refresh, compact = true, onClick = { controller.refreshAllOnce() })
                        }
                    ) {
                        if (playingApps.isEmpty()) {
                            Text("当前未检测到正在播放的应用（状态：应用未播放）。请先在任意应用中播放一段视频或音乐，再点「刷新播放器」。", style = MaterialTheme.typography.bodyMedium, color = tokens.accentAmber)
                        } else {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                playingApps.forEach { eff ->
                                    val lbl = appLabelMap[eff.packageName] ?: eff.packageName
                                    KmSelectablePill(
                                        label = "$lbl (${eff.players.size} 播放器)",
                                        selected = testPkg == eff.packageName,
                                        accent = tokens.accentBlue,
                                        onClick = { testPkg = eff.packageName }
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            val targetEff = effectiveMap[testPkg]
                            if (targetEff != null) {
                                InfoRow("播放器可见性", "已识别 ${targetEff.players.size} 个播放器 · ${if (targetEff.players.any { it.hasControlProxy }) "控制句柄可用" else "仅观察模式"}", valueColor = if (targetEff.players.any { it.hasControlProxy }) tokens.accentGreen else tokens.accentAmber)
                            }
                            Spacer(Modifier.height(10.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(
                                    "试调 100%" to 100,
                                    "试调 50%" to 50,
                                    "试调静音 (0%)" to 0,
                                    "恢复测试前设置" to null
                                ).forEach { (label, percent) ->
                                    SpatialActionButton(
                                        text = label,
                                        accent = if (percent == null) tokens.accentGreen else tokens.accentBlue,
                                        compact = true,
                                        enabled = testPkg.isNotBlank(),
                                        onClick = {
                                            scope.launch {
                                                val (st, detail) = controller.runVolumeTestStep(testPkg, percent)
                                                testResultText = "状态：${st.label} · $detail"
                                            }
                                        }
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(testResultText, style = MaterialTheme.typography.bodySmall, color = tokens.accentBlue)
                        }
                    }
                }
            }

            1 -> {
                // 5.2 最近变更
                item {
                    SectionCard(
                        title = "最近音量变更记录",
                        trailing = { SpatialActionButton(text = "清空记录", compact = true, onClick = { controller.clearLogs() }) }
                    ) {
                        if (logs.isEmpty()) {
                            Text("暂无音量变更记录", style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                        }
                    }
                }
                items(logs, key = { it.id }) { log ->
                    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
                    SectionCard(
                        title = "${fmt.format(Date(log.timestampMs))} · ${log.appLabel}",
                        subtitle = "${log.oldSummary} → ${log.newSummary} · ${log.reason}",
                        trailing = {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                StatusChip(label = log.sourceType.label, color = tokens.accentPurple)
                                StatusChip(
                                    label = log.applyStatus.label,
                                    color = if (log.applyStatus == VolumeApplyStatus.APPLIED || log.applyStatus == VolumeApplyStatus.SENT) tokens.accentGreen else tokens.accentAmber
                                )
                            }
                        }
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (log.sceneId != null) SpatialActionButton(text = "查看场景", compact = true, onClick = onJumpScene)
                            if (log.ruleId != null) SpatialActionButton(text = "查看规则", compact = true, onClick = onJumpAutomation)
                        }
                    }
                }
            }

            2 -> {
                // 5.3 冲突检查
                if (conflicts.isEmpty()) {
                    item {
                        SectionCard(title = "未发现音量规则冲突", subtitle = "所有自动化规则与场景配置均无互相覆盖冲突") {}
                    }
                } else {
                    items(conflicts, key = { it.id }) { cf ->
                        SectionCard(
                            title = cf.title,
                            subtitle = cf.detail,
                            trailing = {
                                SpatialActionButton(text = "调整优先级", compact = true, onClick = onJumpAutomation)
                            }
                        ) {}
                    }
                }
            }

            3 -> {
                // 5.4 服务与设备诊断
                item {
                    SectionCard(
                        title = "5.4 服务与设备诊断",
                        subtitle = "清晰区分「应用未播放」「暂未识别到播放器」「服务未连接」「当前播放无法控制」",
                        trailing = {
                            SpatialActionButton(
                                text = "复制诊断报告",
                                icon = Icons.Rounded.ContentCopy,
                                compact = true,
                                onClick = {
                                    val report = buildString {
                                        appendLine("Shizuku=${runtime.shizukuConnected}")
                                        appendLine("AudioBinder=${runtime.audioBinderReady}")
                                        appendLine("OutputDevice=${runtime.activeOutputDevice.name} (${runtime.activeOutputDevice.typeLabel})")
                                        appendLine("Diagnostic=${runtime.lastDiagnosticMessage}")
                                    }
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("appvolume_diag", report))
                                    vm.showNotice("已复制音量服务诊断报告")
                                }
                            )
                        }
                    ) {
                        InfoRow("Shizuku 运行状态", if (runtime.shizukuConnected) "已连接" else "服务未连接", valueColor = if (runtime.shizukuConnected) tokens.accentGreen else tokens.accentRed)
                        InfoRow("IAudioService 句柄直连", if (runtime.audioBinderReady) "可用（支持真实 PlayerProxy 调音）" else "未直连", valueColor = if (runtime.audioBinderReady) tokens.accentGreen else tokens.accentAmber)
                        InfoRow("当前音频输出设备", "${runtime.activeOutputDevice.name} (${runtime.activeOutputDevice.typeLabel})")
                        InfoRow("当前诊断结论", runtime.lastDiagnosticMessage)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpatialActionButton(text = "打开 Shizuku 窗口", icon = Icons.Rounded.Security, accent = tokens.accentGreen, compact = true, onClick = { openToolWindow(context, "shizuku") })
                            SpatialActionButton(text = "重新应用全部配置", compact = true, onClick = { controller.reapplyAllSavedVolumes(); vm.showNotice("已重新下发全部应用音量") })
                            SpatialActionButton(text = "前往设置", compact = true, onClick = onJumpSettings)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 6. 设置（6.1 服务与权限 / 6.2 调节偏好 / 6.3 快捷入口 / 6.4 高级音频 / 6.5 备份与迁移 / 6.6 外观与关于）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VolumeSettingsTab(
    vm: OmniQuestViewModel,
    config: AppVolumeConfig,
    runtime: AppVolumeRuntimeState,
    installedApps: List<InstalledAppInfo>,
    controller: AppVolumeController
) {
    val context = LocalContext.current
    val tokens = LocalSpatialTokens.current
    val keyMapper = vm.container.keyMapper
    val kmConfig by keyMapper.config.collectAsState()
    val kmRuntime by keyMapper.runtimeState.collectAsState()
    var subTab by remember { mutableIntStateOf(0) } // 0=服务与偏好, 1=快捷与高级音频, 2=备份与关于
    var backupText by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<VolumeBackupPreview?>(null) }
    var selectedTriggerType by remember { mutableStateOf(com.omniquest.app.keymapper.KeyTriggerType.SHORT_PRESS) }
    var recordingHotkey by remember { mutableStateOf(false) }
    var pendingConflict by remember { mutableStateOf<Pair<Int, List<com.omniquest.app.keymapper.KeyMappingRule>>?>(null) }

    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            if (recordingHotkey) keyMapper.stopRecordingKey()
        }
    }

    val boundRule = remember(kmConfig.rules) { keyMapper.findVolumeOverlayRule() }

    CategoryList {
        item {
            SectionCard(title = "应用音量设置", subtitle = "管理 Shizuku 服务连接、滑块与恢复偏好、高级音频能力与备份迁移") {
                SpatialSegmentedPill(
                    options = listOf("服务与偏好", "快捷与高级音频", "备份与关于"),
                    selectedIndex = subTab,
                    onSelect = { subTab = it },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        when (subTab) {
            0 -> {
                item {
                    SectionCard(title = "6.1 服务与权限") {
                        InfoRow("内置 Shizuku", if (runtime.shizukuConnected) "已授权并运行" else "未启动", valueColor = if (runtime.shizukuConnected) tokens.accentGreen else tokens.accentAmber)
                        InfoRow("跨应用悬浮窗权限（用于独立音量弹窗）", if (runtime.overlayGranted) "已授予" else "未授予", valueColor = if (runtime.overlayGranted) tokens.accentGreen else tokens.accentAmber)
                        InfoRow("全局热键与键盘控制（OmniKey 无障碍）", if (kmRuntime.fullyActive) "运行中" else "未启用", valueColor = if (kmRuntime.fullyActive) tokens.accentGreen else tokens.accentAmber)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpatialActionButton(text = "打开 Shizuku", icon = Icons.Rounded.Security, accent = tokens.accentGreen, compact = true, onClick = { openToolWindow(context, "shizuku") })
                            if (!runtime.overlayGranted) {
                                SpatialActionButton(text = "授予悬浮窗权限", accent = tokens.accentAmber, compact = true, onClick = { vm.openPermission("overlay") })
                            }
                            SpatialActionButton(text = "重新应用已保存配置", icon = Icons.Rounded.Refresh, compact = true, onClick = {
                                controller.reapplyAllSavedVolumes()
                                vm.showNotice("已重新下发所有已保存音量配置")
                            })
                        }
                    }
                }

                item {
                    SectionCard(title = "6.2 调节偏好") {
                        SpatialSliderRow(
                            title = "滑块调节步长",
                            valueLabel = "${config.sliderStep}%",
                            value = config.sliderStep.toFloat(),
                            valueRange = 1f..10f,
                            steps = 8,
                            onValueChange = { v -> controller.updateConfig { it.copy(sliderStep = v.roundToInt()) } }
                        )
                        SpatialToggleRow(
                            title = "松手后再生效（关闭则拖动实时生效）",
                            checked = config.applyOnReleaseOnly,
                            onCheckedChange = { v -> controller.updateConfig { it.copy(applyOnReleaseOnly = v) } }
                        )
                        SpatialToggleRow(
                            title = "Shizuku 重连后自动重新应用配置",
                            checked = config.reapplyOnReconnect,
                            onCheckedChange = { v -> controller.updateConfig { it.copy(reapplyOnReconnect = v) } }
                        )
                    }
                }
            }

            1 -> {
                item {
                    SectionCard(
                        title = "6.3 独立音量弹窗与全局快捷键",
                        subtitle = "固定尺寸独立空间弹窗，不隐藏其他窗口，支持 Esc 或超时自动关闭以及 ↑↓←→ / Space 纯键盘调节"
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpatialActionButton(
                                text = "立即呼出独立弹窗",
                                accent = tokens.accentBlue,
                                compact = true,
                                onClick = { AppVolumePopupWindowActivity.toggle(context) }
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        SpatialSliderRow(
                            title = "快捷面板最多显示应用数",
                            valueLabel = "${config.maxPinnedInQuickPanel} 个",
                            value = config.maxPinnedInQuickPanel.toFloat(),
                            valueRange = 3f..10f,
                            steps = 6,
                            onValueChange = { v -> controller.updateConfig { it.copy(maxPinnedInQuickPanel = v.roundToInt()) } }
                        )
                        SpatialSliderRow(
                            title = "无操作自动隐藏",
                            valueLabel = if (config.overlayAutoHideSeconds <= 0) "不自动隐藏" else "${config.overlayAutoHideSeconds} 秒",
                            value = config.overlayAutoHideSeconds.toFloat(),
                            valueRange = 0f..15f,
                            steps = 14,
                            onValueChange = { v -> controller.updateConfig { it.copy(overlayAutoHideSeconds = v.roundToInt()) } }
                        )
                        SpatialToggleRow(
                            title = "在弹窗底部显示快捷键提示",
                            checked = config.enableQuickPanelHint,
                            onCheckedChange = { v -> controller.updateConfig { it.copy(enableQuickPanelHint = v) } }
                        )

                        HorizontalDivider(color = tokens.divider)
                        Spacer(Modifier.height(8.dp))

                        val boundSummary = boundRule?.let { rule ->
                            val keys = com.omniquest.app.keymapper.KeyCodeCatalog.formatTriggerKeys(rule.triggerKeyCodes)
                            "${rule.triggerType.shortLabel} $keys" + if (rule.enabled) "" else "（已停用）"
                        } ?: "未绑定"
                        InfoRow("全局唤出快捷键", boundSummary, valueColor = if (boundRule?.enabled == true) tokens.accentGreen else tokens.textSecondary)
                        InfoRow("无障碍按键服务", if (kmRuntime.fullyActive) "已启用（支持全局热键与键盘控制）" else "未启用（请先在按键映射中开启）", valueColor = if (kmRuntime.fullyActive) tokens.accentGreen else tokens.accentAmber)

                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                com.omniquest.app.keymapper.KeyTriggerType.SHORT_PRESS,
                                com.omniquest.app.keymapper.KeyTriggerType.DOUBLE_PRESS,
                                com.omniquest.app.keymapper.KeyTriggerType.LONG_PRESS
                            ).forEach { trigger ->
                                KmSelectablePill(
                                    label = trigger.label,
                                    selected = selectedTriggerType == trigger,
                                    accent = tokens.accentBlue,
                                    onClick = { selectedTriggerType = trigger }
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpatialActionButton(
                                text = if (recordingHotkey) "等待按键…（点击取消）" else "录制全局快捷键",
                                accent = if (recordingHotkey) tokens.accentAmber else tokens.accentBlue,
                                compact = true,
                                onClick = {
                                    if (recordingHotkey) {
                                        keyMapper.stopRecordingKey()
                                        recordingHotkey = false
                                    } else {
                                        pendingConflict = null
                                        recordingHotkey = true
                                        keyMapper.startRecordingKey { keyCode, _, _ ->
                                            recordingHotkey = false
                                            val conflicts = keyMapper.findConflictingRules(
                                                keyCode = keyCode,
                                                triggerType = selectedTriggerType,
                                                excludeRuleId = boundRule?.id
                                            )
                                            if (conflicts.isNotEmpty()) {
                                                pendingConflict = keyCode to conflicts
                                            } else {
                                                val res = keyMapper.bindVolumeOverlayHotkey(keyCode, selectedTriggerType)
                                                vm.showNotice(res.fold({ it }, { it.message ?: "绑定失败" }))
                                            }
                                        }
                                    }
                                }
                            )
                            if (boundRule != null) {
                                SpatialActionButton(
                                    text = "清除绑定",
                                    compact = true,
                                    onClick = {
                                        keyMapper.clearVolumeOverlayHotkey()
                                        pendingConflict = null
                                        vm.showNotice("已清除独立音量弹窗快捷键")
                                    }
                                )
                            }
                            SpatialActionButton(
                                text = "打开按键映射",
                                compact = true,
                                onClick = { openToolWindow(context, "keymapper") }
                            )
                        }

                        pendingConflict?.let { (conflictKeyCode, conflictRules) ->
                            Spacer(Modifier.height(8.dp))
                            val keyName = com.omniquest.app.keymapper.KeyCodeCatalog.displayName(conflictKeyCode)
                            val names = conflictRules.joinToString("、") { it.displayTitle() }
                            Text(
                                text = "热键冲突：「${selectedTriggerType.shortLabel} $keyName」已被 $names 使用，是否仍要绑定？",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.accentAmber
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SpatialActionButton(
                                    text = "仍然绑定",
                                    accent = tokens.accentAmber,
                                    compact = true,
                                    onClick = {
                                        val res = keyMapper.bindVolumeOverlayHotkey(conflictKeyCode, selectedTriggerType)
                                        pendingConflict = null
                                        vm.showNotice(res.fold({ it }, { it.message ?: "绑定失败" }))
                                    }
                                )
                                SpatialActionButton(
                                    text = "取消",
                                    compact = true,
                                    onClick = { pendingConflict = null }
                                )
                            }
                        }
                    }
                }

                item {
                    SectionCard(
                        title = "6.4 高级音频",
                        subtitle = "每项能力均标注当前 Horizon OS / Quest 3 的真实支持状态"
                    ) {
                        InfoRow("按应用独立输出路由", "受 Horizon OS 音频策略限制（暂不支持独立分流）", valueColor = tokens.accentAmber)
                        InfoRow("均衡器预设", "当前预设：${config.eqPreset}（仅系统音频会话支持时生效）")
                        HorizontalDivider(color = tokens.divider)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("标准", "清晰人声", "影院低音", "游戏听声辨位").forEach { eq ->
                                KmSelectablePill(label = eq, selected = config.eqPreset == eq, accent = tokens.accentBlue, onClick = {
                                    controller.updateConfig { it.copy(eqPreset = eq) }
                                })
                            }
                        }
                        SpatialSliderRow(
                            title = "左右声道平衡（仅本机支持后端生效）",
                            valueLabel = when {
                                config.channelBalance < -0.05f -> "偏左 ${(-config.channelBalance * 100).roundToInt()}%"
                                config.channelBalance > 0.05f -> "偏右 ${(config.channelBalance * 100).roundToInt()}%"
                                else -> "居中"
                            },
                            value = config.channelBalance,
                            valueRange = -1f..1f,
                            onValueChange = { v -> controller.updateConfig { it.copy(channelBalance = v) } }
                        )
                    }
                }
            }

            2 -> {
                item {
                    SectionCard(title = "6.5 备份与迁移", subtitle = "导入前自动预览新增项、覆盖项与本机未安装的应用") {
                        SpatialActionButton(
                            text = "导出全部音量配置 JSON",
                            icon = Icons.Rounded.ContentCopy,
                            accent = tokens.accentBlue,
                            onClick = {
                                val dump = controller.exportBackupJson()
                                backupText = dump
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("appvolume_backup", dump))
                                vm.showNotice("已复制完整音量配置 JSON")
                            }
                        )
                        Spacer(Modifier.height(8.dp))
                        SpatialTextField(value = backupText, onValueChange = { backupText = it; preview = null }, placeholder = "粘贴备份 JSON 以预览导入", modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpatialActionButton(
                                text = "预览导入",
                                compact = true,
                                enabled = backupText.isNotBlank(),
                                onClick = {
                                    val installedSet = installedApps.map { it.packageName }.toSet()
                                    controller.previewBackupImport(backupText, installedSet)
                                        .onSuccess { preview = it }
                                        .onFailure { vm.showNotice("解析失败：${it.message}") }
                                }
                            )
                            preview?.let { p ->
                                SpatialActionButton(text = "合并导入", accent = tokens.accentGreen, compact = true, onClick = {
                                    vm.showNotice(controller.importBackupJson(p.rawJson, false).getOrElse { it.message ?: "失败" })
                                    preview = null
                                })
                                SpatialActionButton(text = "覆盖导入", accent = tokens.accentAmber, compact = true, onClick = {
                                    vm.showNotice(controller.importBackupJson(p.rawJson, true).getOrElse { it.message ?: "失败" })
                                    preview = null
                                })
                            }
                        }
                        preview?.let { p ->
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "预览：${p.profilesCount} 个应用、${p.scenesCount} 个场景、${p.rulesCount} 条规则；将覆盖 ${p.overwriteApps.size} 个应用；本机未安装应用 ${p.uninstalledApps.size} 个",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.accentBlue
                            )
                        }
                    }
                }

                item {
                    SectionCard(title = "6.6 外观、隐私与关于") {
                        SpatialToggleRow(title = "紧凑列表密度", checked = config.compactDensity, onCheckedChange = { v -> controller.updateConfig { it.copy(compactDensity = v) } })
                        SpatialToggleRow(title = "滑块显示百分比数值", checked = config.showPercent, onCheckedChange = { v -> controller.updateConfig { it.copy(showPercent = v) } })
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpatialActionButton(text = "清除变更日志", compact = true, onClick = { controller.clearLogs(); vm.showNotice("已清空音量日志") })
                            SpatialActionButton(text = "重置全部音量配置", icon = Icons.Rounded.Delete, accent = tokens.accentRed, compact = true, onClick = {
                                controller.resetAllConfigs()
                                vm.showNotice("已重置全部应用音量配置")
                            })
                            SpatialActionButton(text = "开源许可", compact = true, onClick = { openToolWindow(context, "licenses") })
                        }
                    }
                }
            }
        }
    }
}
