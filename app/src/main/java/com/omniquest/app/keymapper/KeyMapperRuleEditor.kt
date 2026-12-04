package com.omniquest.app.keymapper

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.omniquest.app.ui.category.CategoryList
import com.omniquest.app.ui.category.SectionCard
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.SmoothRoundedCornerShape
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialSegmentedPill
import com.omniquest.core.designsystem.SpatialSliderRow
import com.omniquest.core.designsystem.SpatialTextField
import com.omniquest.core.designsystem.SpatialToggleRow
import com.omniquest.core.model.InstalledAppInfo
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 1.2 新建 / 编辑映射 + 1.3 动作选择（含可用/需授权/不支持状态提示与草稿试跑）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KeyRuleEditorScreen(
    initialRule: KeyMappingRule,
    config: KeyMapperConfig,
    installedApps: List<InstalledAppInfo>,
    controller: KeyMapperController,
    onRequestAuth: () -> Unit,
    onCancel: () -> Unit,
    onSave: (KeyMappingRule) -> Unit
) {
    val tokens = LocalSpatialTokens.current
    val runtime by controller.runtimeState.collectAsState()

    var name by remember(initialRule.id) { mutableStateOf(initialRule.name) }
    var note by remember(initialRule.id) { mutableStateOf(initialRule.note) }
    var group by remember(initialRule.id) { mutableStateOf(initialRule.group) }
    var sceneId by remember(initialRule.id) { mutableStateOf(initialRule.sceneId) }
    var enabled by remember(initialRule.id) { mutableStateOf(initialRule.enabled) }

    var triggerType by remember(initialRule.id) { mutableStateOf(initialRule.triggerType) }
    var triggerKeys by remember(initialRule.id) { mutableStateOf(initialRule.triggerKeyCodes) }
    var multiPressCount by remember(initialRule.id) { mutableIntStateOf(initialRule.multiPressCount) }
    var repeatIntervalMs by remember(initialRule.id) { mutableStateOf(initialRule.repeatIntervalMs) }

    var actions by remember(initialRule.id) { mutableStateOf(initialRule.actions.ifEmpty { listOf(KeyActionSpec()) }) }
    var releaseActions by remember(initialRule.id) { mutableStateOf(initialRule.releaseActions) }
    var editingPhase by remember { mutableIntStateOf(0) } // 0=按下动作, 1=松开动作
    var activeActionIndex by remember { mutableIntStateOf(0) }

    var conditions by remember(initialRule.id) { mutableStateOf(initialRule.conditions) }
    var keyBehavior by remember(initialRule.id) { mutableStateOf(initialRule.keyBehavior) }
    var customLongPressMs by remember(initialRule.id) { mutableStateOf(initialRule.customLongPressMs ?: config.longPressDelayMs) }
    var customDoublePressMs by remember(initialRule.id) { mutableStateOf(initialRule.customDoublePressMs ?: config.doublePressDelayMs) }
    var priority by remember(initialRule.id) { mutableIntStateOf(initialRule.priority) }
    var stopPropagation by remember(initialRule.id) { mutableStateOf(initialRule.stopPropagation) }

    var editorSection by remember { mutableIntStateOf(0) } // 0=基础与触发, 1=执行动作, 2=条件与行为
    var recordingTarget by remember { mutableStateOf<String?>(null) }
    var presetGroup by remember { mutableStateOf("Quest 机身") }
    var actionSearch by remember { mutableStateOf("") }
    var actionCategory by remember { mutableStateOf(ActionCategory.SYSTEM) }
    var appSearch by remember { mutableStateOf("") }
    var scopeAppSearch by remember { mutableStateOf("") }
    var draftTestResult by remember { mutableStateOf<String?>(null) }

    fun stopRecord() {
        recordingTarget = null
        controller.stopRecordingKey()
    }

    fun startRecord(target: String) {
        recordingTarget = target
        controller.startRecordingKey { captured, _, _ ->
            if (target == "trigger") {
                if (triggerType == KeyTriggerType.COMBO || triggerType == KeyTriggerType.SEQUENCE) {
                    if (captured !in triggerKeys || triggerType == KeyTriggerType.SEQUENCE) {
                        triggerKeys = (triggerKeys + captured).take(4)
                    }
                } else {
                    triggerKeys = listOf(captured)
                    stopRecord()
                }
            } else if (target == "action_key") {
                val list = if (editingPhase == 0) actions else releaseActions
                val cur = list.getOrNull(activeActionIndex) ?: return@startRecordingKey
                val updatedSpec = cur.copy(targetKeyCodes = (cur.targetKeyCodes + captured).distinct().take(4))
                val nextList = list.mapIndexed { i, s -> if (i == activeActionIndex) updatedSpec else s }
                if (editingPhase == 0) actions = nextList else releaseActions = nextList
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { controller.stopRecordingKey() }
    }

    fun buildDraft(): KeyMappingRule = initialRule.copy(
        name = name.trim(),
        note = note.trim(),
        group = group.trim().ifBlank { "默认分组" },
        sceneId = sceneId,
        enabled = enabled,
        triggerKeyCodes = triggerKeys,
        triggerType = triggerType,
        multiPressCount = multiPressCount,
        repeatIntervalMs = repeatIntervalMs,
        actions = actions,
        releaseActions = releaseActions,
        conditions = conditions,
        keyBehavior = keyBehavior,
        customLongPressMs = customLongPressMs,
        customDoublePressMs = customDoublePressMs,
        priority = priority,
        stopPropagation = stopPropagation
    )

    val canSave = triggerKeys.isNotEmpty() &&
        ((triggerType != KeyTriggerType.COMBO && triggerType != KeyTriggerType.SEQUENCE) || triggerKeys.size >= 2) &&
        actions.isNotEmpty()

    CategoryList {
        // 顶部保存与测试栏
        item {
            SectionCard(
                title = if (initialRule.triggerKeyCodes.isEmpty()) "新建按键映射" else "编辑按键映射",
                subtitle = "配置触发手势、执行动作、生效条件与优先级，保存前可随时试跑草稿",
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SpatialActionButton(text = "返回", icon = Icons.AutoMirrored.Rounded.ArrowBack, compact = true, onClick = onCancel)
                        SpatialActionButton(
                            text = "试跑动作",
                            icon = Icons.Rounded.PlayArrow,
                            accent = tokens.accentBlue,
                            compact = true,
                            enabled = actions.isNotEmpty(),
                            onClick = {
                                val first = actions.first()
                                controller.testRunActionSpec(first)
                                draftTestResult = "已试跑动作「${first.summary()}」，可在「测试与诊断 → 执行日志」查看详细结果"
                            }
                        )
                        SpatialActionButton(
                            text = "保存规则",
                            icon = Icons.Rounded.Check,
                            accent = tokens.accentGreen,
                            enabled = canSave,
                            onClick = { onSave(buildDraft()) }
                        )
                    }
                }
            ) {
                if (draftTestResult != null) {
                    Text(draftTestResult!!, style = MaterialTheme.typography.bodySmall, color = tokens.accentBlue)
                    Spacer(Modifier.height(8.dp))
                }
                SpatialSegmentedPill(
                    options = listOf("1. 基本与触发", "2. 执行动作 (${actions.size})", "3. 条件与行为"),
                    selectedIndex = editorSection,
                    onSelect = { editorSection = it },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        when (editorSection) {
            0 -> {
                // 基本信息
                item {
                    SectionCard(title = "基本信息", subtitle = "名称、备注、分组、所属场景与启用状态") {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SpatialTextField(
                                value = name,
                                onValueChange = { name = it },
                                placeholder = "规则名称（留空自动生成）",
                                modifier = Modifier.weight(1f)
                            )
                            SpatialTextField(
                                value = group,
                                onValueChange = { group = it },
                                placeholder = "分组（如 机身快捷 / 手柄）",
                                modifier = Modifier.weight(0.7f)
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        SpatialTextField(
                            value = note,
                            onValueChange = { note = it },
                            placeholder = "备注说明（可选）",
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                        Text("所属场景", style = MaterialTheme.typography.labelLarge, color = tokens.textSecondary)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            config.scenes.forEach { sc ->
                                KmSelectablePill(
                                    label = sc.name,
                                    selected = sceneId == sc.id,
                                    accent = tokens.accentBlue,
                                    onClick = { sceneId = sc.id }
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        SpatialToggleRow(title = "启用此规则", checked = enabled, onCheckedChange = { enabled = it })
                    }
                }

                // 触发方式与按键录入
                item {
                    SectionCard(
                        title = "触发方式与按键录入",
                        subtitle = "支持单按、双击、多击、长按、按住重复、松开、组合键与按键序列"
                    ) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            KeyTriggerType.entries.forEach { t ->
                                KmSelectablePill(
                                    label = t.label,
                                    selected = triggerType == t,
                                    accent = tokens.accentPurple,
                                    onClick = {
                                        triggerType = t
                                        if (t != KeyTriggerType.COMBO && t != KeyTriggerType.SEQUENCE && triggerKeys.size > 1) {
                                            triggerKeys = triggerKeys.take(1)
                                        }
                                    }
                                )
                            }
                        }

                        if (triggerType == KeyTriggerType.MULTI_PRESS) {
                            Spacer(Modifier.height(8.dp))
                            SpatialSliderRow(
                                title = "多击次数",
                                valueLabel = "$multiPressCount 次",
                                value = multiPressCount.toFloat(),
                                valueRange = 3f..5f,
                                steps = 1,
                                onValueChange = { multiPressCount = it.roundToInt() }
                            )
                        }
                        if (triggerType == KeyTriggerType.HOLD_REPEAT) {
                            Spacer(Modifier.height(8.dp))
                            SpatialSliderRow(
                                title = "按住重复间隔",
                                valueLabel = "$repeatIntervalMs ms",
                                value = repeatIntervalMs.toFloat(),
                                valueRange = 80f..800f,
                                steps = 14,
                                onValueChange = { repeatIntervalMs = (it / 20f).roundToLong() * 20L }
                            )
                        }

                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            SpatialActionButton(
                                text = if (recordingTarget == "trigger") "停止录制（请按下物理按键…）" else "实时录制按键",
                                icon = if (recordingTarget == "trigger") Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord,
                                accent = if (recordingTarget == "trigger") tokens.accentRed else tokens.accentBlue,
                                onClick = { if (recordingTarget == "trigger") stopRecord() else startRecord("trigger") }
                            )
                            if (triggerKeys.isNotEmpty()) {
                                SpatialActionButton(text = "清空按键", compact = true, onClick = { triggerKeys = emptyList() })
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        if (triggerKeys.isEmpty()) {
                            Text("尚未选择触发按键", style = MaterialTheme.typography.bodySmall, color = tokens.accentAmber)
                        } else {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                triggerKeys.forEachIndexed { idx, code ->
                                    KmSelectablePill(
                                        label = "${idx + 1}. ${KeyCodeCatalog.displayName(code)} (#$code) ×",
                                        selected = true,
                                        accent = tokens.accentPurple,
                                        onClick = { triggerKeys = triggerKeys.filterIndexed { i, _ -> i != idx } }
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        HorizontalDivider(color = tokens.divider)
                        Spacer(Modifier.height(10.dp))
                        val groups = remember { KeyCodeCatalog.presets.map { it.group }.distinct() }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            groups.forEach { g ->
                                KmSelectablePill(label = g, selected = presetGroup == g, accent = tokens.accentBlue, onClick = { presetGroup = g })
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            KeyCodeCatalog.presets.filter { it.group == presetGroup }.forEach { preset ->
                                val picked = preset.keyCode in triggerKeys
                                KmSelectablePill(
                                    label = preset.label,
                                    selected = picked,
                                    accent = tokens.accentGreen,
                                    onClick = {
                                        triggerKeys = if (triggerType == KeyTriggerType.COMBO || triggerType == KeyTriggerType.SEQUENCE) {
                                            (triggerKeys + preset.keyCode).take(4)
                                        } else {
                                            listOf(preset.keyCode)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            1 -> {
                // 1.3 执行动作编排（支持按下/松开双阶段与多步动作链）
                item {
                    val currentList = if (editingPhase == 0) actions else releaseActions
                    val safeIdx = activeActionIndex.coerceIn(0, (currentList.size - 1).coerceAtLeast(0))

                    SectionCard(
                        title = "执行动作编排",
                        subtitle = "可编排多个顺序动作、引用动作库宏或动作菜单，也可分别配置按下与松开动作"
                    ) {
                        SpatialSegmentedPill(
                            options = listOf("按下时执行 (${actions.size})", "松开时执行 (${releaseActions.size})"),
                            selectedIndex = editingPhase,
                            onSelect = {
                                editingPhase = it
                                activeActionIndex = 0
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(Modifier.height(10.dp))
                        // 动作步骤列表
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            currentList.forEachIndexed { idx, spec ->
                                val cap = controller.inspectActionCapability(spec.actionType)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(SmoothRoundedCornerShape(12.dp))
                                        .background(if (idx == safeIdx) tokens.accentBlue.copy(alpha = 0.2f) else tokens.cardElevated)
                                        .clickable { activeActionIndex = idx }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("步骤 ${idx + 1}：${spec.summary()}", style = MaterialTheme.typography.titleSmall, color = tokens.textPrimary)
                                        Text(
                                            "${spec.actionType.category.label} · 所需权限：${spec.actionType.requiredPermissionHint}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = tokens.textSecondary
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        CapabilityBadge(cap)
                                        if (cap == ActionCapabilityStatus.NEEDS_PERMISSION) {
                                            SpatialActionButton(text = "去授权", icon = Icons.Rounded.Security, accent = tokens.accentAmber, compact = true, onClick = onRequestAuth)
                                        }
                                        if (currentList.size > 1 || editingPhase == 1) {
                                            SpatialActionButton(
                                                text = "删",
                                                icon = Icons.Rounded.Delete,
                                                accent = tokens.accentRed,
                                                compact = true,
                                                onClick = {
                                                    val next = currentList.filterIndexed { i, _ -> i != idx }
                                                    if (editingPhase == 0) actions = next else releaseActions = next
                                                    activeActionIndex = 0
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpatialActionButton(
                                text = "追加一步动作",
                                icon = Icons.Rounded.Add,
                                compact = true,
                                onClick = {
                                    val next = currentList + KeyActionSpec(actionType = KeyActionType.DELAY, delayMs = 200L)
                                    if (editingPhase == 0) actions = next else releaseActions = next
                                    activeActionIndex = next.lastIndex
                                }
                            )
                            if (config.savedActions.isNotEmpty()) {
                                SpatialActionButton(
                                    text = "导入「${config.savedActions.first().name}」",
                                    compact = true,
                                    onClick = {
                                        val next = currentList + config.savedActions.first().action.copy(id = java.util.UUID.randomUUID().toString())
                                        if (editingPhase == 0) actions = next else releaseActions = next
                                        activeActionIndex = next.lastIndex
                                    }
                                )
                            }
                        }

                        // 当前选中步骤的动作选择器与参数页
                        val activeSpec = currentList.getOrNull(safeIdx)
                        if (activeSpec != null) {
                            fun updateActive(transform: (KeyActionSpec) -> KeyActionSpec) {
                                val next = currentList.mapIndexed { i, s -> if (i == safeIdx) transform(s) else s }
                                if (editingPhase == 0) actions = next else releaseActions = next
                            }

                            Spacer(Modifier.height(14.dp))
                            HorizontalDivider(color = tokens.divider)
                            Spacer(Modifier.height(10.dp))
                            Text("正在配置：步骤 ${safeIdx + 1}", style = MaterialTheme.typography.titleSmall, color = tokens.accentBlue)
                            Spacer(Modifier.height(8.dp))

                            SpatialTextField(
                                value = actionSearch,
                                onValueChange = { actionSearch = it },
                                placeholder = "搜索动作名称（如 截图、返回、宏、Shell、应用）",
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))

                            // 最近使用动作
                            if (actionSearch.isBlank() && config.recentActionTypes.isNotEmpty()) {
                                Text("最近使用", style = MaterialTheme.typography.labelMedium, color = tokens.textTertiary)
                                Spacer(Modifier.height(4.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    config.recentActionTypes.take(6).forEach { act ->
                                        KmSelectablePill(
                                            label = act.label,
                                            selected = activeSpec.actionType == act,
                                            accent = tokens.accentPurple,
                                            onClick = { updateActive { it.copy(actionType = act) } }
                                        )
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                            }

                            // 分类选择
                            if (actionSearch.isBlank()) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ActionCategory.entries.forEach { cat ->
                                        KmSelectablePill(
                                            label = cat.label,
                                            selected = actionCategory == cat,
                                            accent = tokens.accentBlue,
                                            onClick = { actionCategory = cat }
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                            }

                            val candidateActions = KeyActionType.entries.filter {
                                if (actionSearch.isNotBlank()) {
                                    it.label.contains(actionSearch.trim(), true) || it.category.label.contains(actionSearch.trim(), true)
                                } else {
                                    it.category == actionCategory
                                }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                candidateActions.forEach { act ->
                                    val cap = controller.inspectActionCapability(act)
                                    val tag = when (cap) {
                                        ActionCapabilityStatus.AVAILABLE -> ""
                                        ActionCapabilityStatus.NEEDS_PERMISSION -> " [需授权]"
                                        ActionCapabilityStatus.UNSUPPORTED -> " [不支持]"
                                    }
                                    KmSelectablePill(
                                        label = "${act.label}$tag",
                                        selected = activeSpec.actionType == act,
                                        accent = when (cap) {
                                            ActionCapabilityStatus.AVAILABLE -> tokens.accentGreen
                                            ActionCapabilityStatus.NEEDS_PERMISSION -> tokens.accentAmber
                                            ActionCapabilityStatus.UNSUPPORTED -> tokens.accentRed
                                        },
                                        onClick = { updateActive { it.copy(actionType = act) } }
                                    )
                                }
                            }

                            // 参数配置区
                            Spacer(Modifier.height(12.dp))
                            when (activeSpec.actionType) {
                                KeyActionType.LAUNCH_APP -> {
                                    SpatialTextField(value = appSearch, onValueChange = { appSearch = it }, placeholder = "搜索目标应用", modifier = Modifier.fillMaxWidth())
                                    Spacer(Modifier.height(6.dp))
                                    val filteredApps = remember(installedApps, appSearch) {
                                        val q = appSearch.trim()
                                        installedApps.filter { q.isBlank() || it.label.contains(q, true) || it.packageName.contains(q, true) }.take(8)
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        filteredApps.forEach { app ->
                                            val sel = activeSpec.targetPackage == app.packageName
                                            Row(
                                                Modifier
                                                    .fillMaxWidth()
                                                    .clip(SmoothRoundedCornerShape(10.dp))
                                                    .background(if (sel) tokens.accentGreen.copy(alpha = 0.2f) else tokens.cardElevated)
                                                    .clickable { updateActive { it.copy(targetPackage = app.packageName, targetAppLabel = app.label) } }
                                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text("${app.label} (${app.packageName})", style = MaterialTheme.typography.bodySmall, color = tokens.textPrimary)
                                                if (sel) Icon(Icons.Rounded.Check, null, tint = tokens.accentGreen)
                                            }
                                        }
                                    }
                                }
                                KeyActionType.OPEN_URL, KeyActionType.INPUT_TEXT -> {
                                    SpatialTextField(
                                        value = activeSpec.textOrUrl,
                                        onValueChange = { v -> updateActive { it.copy(textOrUrl = v) } },
                                        placeholder = if (activeSpec.actionType == KeyActionType.OPEN_URL) "输入 URL 或 DeepLink（如 https://...）" else "输入要发送的文本",
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                KeyActionType.SIMULATE_KEY -> {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text("输出按键：${KeyCodeCatalog.formatTriggerKeys(activeSpec.targetKeyCodes)}", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                                        SpatialActionButton(
                                            text = if (recordingTarget == "action_key") "停止录制" else "录制输出键",
                                            compact = true,
                                            accent = if (recordingTarget == "action_key") tokens.accentRed else tokens.accentBlue,
                                            onClick = { if (recordingTarget == "action_key") stopRecord() else startRecord("action_key") }
                                        )
                                        if (activeSpec.targetKeyCodes.isNotEmpty()) {
                                            SpatialActionButton(text = "清空", compact = true, onClick = { updateActive { it.copy(targetKeyCodes = emptyList()) } })
                                        }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        KeyCodeCatalog.presets.take(16).forEach { p ->
                                            KmSelectablePill(
                                                label = p.label,
                                                selected = p.keyCode in activeSpec.targetKeyCodes,
                                                accent = tokens.accentPurple,
                                                onClick = {
                                                    val nextKeys = if (p.keyCode in activeSpec.targetKeyCodes) {
                                                        activeSpec.targetKeyCodes - p.keyCode
                                                    } else (activeSpec.targetKeyCodes + p.keyCode).take(4)
                                                    updateActive { it.copy(targetKeyCodes = nextKeys) }
                                                }
                                            )
                                        }
                                    }
                                }
                                KeyActionType.DELAY -> {
                                    SpatialSliderRow(
                                        title = "延时等待",
                                        valueLabel = "${activeSpec.delayMs} ms",
                                        value = activeSpec.delayMs.toFloat(),
                                        valueRange = 50f..3000f,
                                        steps = 29,
                                        onValueChange = { v -> updateActive { it.copy(delayMs = (v / 50f).roundToLong() * 50L) } }
                                    )
                                }
                                KeyActionType.RUN_MACRO -> {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        config.macros.forEach { m ->
                                            KmSelectablePill(
                                                label = "${m.name} (${m.steps.size}步)",
                                                selected = activeSpec.macroId == m.id,
                                                accent = tokens.accentGreen,
                                                onClick = { updateActive { it.copy(macroId = m.id) } }
                                            )
                                        }
                                    }
                                }
                                KeyActionType.OPEN_ACTION_MENU -> {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        config.actionMenus.forEach { menu ->
                                            KmSelectablePill(
                                                label = "${menu.name} (${menu.items.size}项)",
                                                selected = activeSpec.menuId == menu.id,
                                                accent = tokens.accentGreen,
                                                onClick = { updateActive { it.copy(menuId = menu.id) } }
                                            )
                                        }
                                    }
                                }
                                KeyActionType.SHELL_COMMAND -> {
                                    SpatialTextField(
                                        value = activeSpec.shellCommand,
                                        onValueChange = { v -> updateActive { it.copy(shellCommand = v) } },
                                        placeholder = "输入 Shell 命令（通过内置 Shizuku 执行）",
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                KeyActionType.SEND_INTENT -> {
                                    SpatialTextField(
                                        value = activeSpec.intentAction,
                                        onValueChange = { v -> updateActive { it.copy(intentAction = v) } },
                                        placeholder = "输入 Intent Action，例如 com.example.ACTION_TEST",
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                KeyActionType.ADJUST_BRIGHTNESS -> {
                                    SpatialSliderRow(
                                        title = "亮度调节步进",
                                        valueLabel = if (activeSpec.brightnessDelta >= 0) "+${activeSpec.brightnessDelta}" else "${activeSpec.brightnessDelta}",
                                        value = activeSpec.brightnessDelta.toFloat(),
                                        valueRange = -100f..100f,
                                        steps = 19,
                                        onValueChange = { v -> updateActive { it.copy(brightnessDelta = (v / 10f).roundToInt() * 10) } }
                                    )
                                }
                                else -> Unit
                            }
                        }
                    }
                }
            }

            2 -> {
                // 生效条件
                item {
                    SectionCard(
                        title = "生效条件",
                        subtitle = "按前台应用、输入设备、屏幕亮灭、锁屏、方向、充电状态与时间段过滤"
                    ) {
                        SpatialSegmentedPill(
                            options = ConditionMatchMode.entries.map { it.label },
                            selectedIndex = ConditionMatchMode.entries.indexOf(conditions.matchMode),
                            onSelect = { conditions = conditions.copy(matchMode = ConditionMatchMode.entries[it]) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))

                        // 前台 App 范围
                        SpatialSegmentedPill(
                            options = KeyScopeMode.entries.map { it.label },
                            selectedIndex = KeyScopeMode.entries.indexOf(conditions.scopeMode),
                            onSelect = { conditions = conditions.copy(scopeMode = KeyScopeMode.entries[it]) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (conditions.scopeMode != KeyScopeMode.GLOBAL) {
                            Spacer(Modifier.height(8.dp))
                            SpatialTextField(value = scopeAppSearch, onValueChange = { scopeAppSearch = it }, placeholder = "搜索应用加入条件", modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(6.dp))
                            val filtered = remember(installedApps, scopeAppSearch) {
                                val q = scopeAppSearch.trim()
                                installedApps.filter { q.isBlank() || it.label.contains(q, true) || it.packageName.contains(q, true) }.take(6)
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                filtered.forEach { app ->
                                    val sel = app.packageName in conditions.scopePackages
                                    KmSelectablePill(
                                        label = app.label,
                                        selected = sel,
                                        accent = tokens.accentBlue,
                                        onClick = {
                                            val next = if (sel) conditions.scopePackages - app.packageName else conditions.scopePackages + app.packageName
                                            conditions = conditions.copy(scopePackages = next)
                                        }
                                    )
                                }
                            }
                        }

                        // 指定输入设备
                        if (config.devices.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            Text("限定输入设备（不选则全部设备生效）", style = MaterialTheme.typography.labelLarge, color = tokens.textSecondary)
                            Spacer(Modifier.height(6.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                config.devices.forEach { dev ->
                                    val sel = dev.id in conditions.inputDeviceIds
                                    KmSelectablePill(
                                        label = dev.displayName(),
                                        selected = sel,
                                        accent = tokens.accentPurple,
                                        onClick = {
                                            val next = if (sel) conditions.inputDeviceIds - dev.id else conditions.inputDeviceIds + dev.id
                                            conditions = conditions.copy(inputDeviceIds = next)
                                        }
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text("屏幕状态", style = MaterialTheme.typography.labelMedium, color = tokens.textSecondary)
                                Spacer(Modifier.height(4.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ScreenCondition.entries.forEach { sc ->
                                        KmSelectablePill(label = sc.label, selected = conditions.screenState == sc, accent = tokens.accentBlue, onClick = { conditions = conditions.copy(screenState = sc) })
                                    }
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text("充电状态", style = MaterialTheme.typography.labelMedium, color = tokens.textSecondary)
                                Spacer(Modifier.height(4.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ChargingCondition.entries.forEach { ch ->
                                        KmSelectablePill(label = ch.label, selected = conditions.chargingState == ch, accent = tokens.accentGreen, onClick = { conditions = conditions.copy(chargingState = ch) })
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        SpatialToggleRow(
                            title = "限定生效时间段",
                            subtitle = if (conditions.timeWindowEnabled) "当前：${conditions.timeStartHour}:00 - ${conditions.timeEndHour}:00" else "全天 24 小时生效",
                            checked = conditions.timeWindowEnabled,
                            onCheckedChange = { conditions = conditions.copy(timeWindowEnabled = it) }
                        )
                        if (conditions.timeWindowEnabled) {
                            SpatialSliderRow(
                                title = "开始时间",
                                valueLabel = "${conditions.timeStartHour}:00",
                                value = conditions.timeStartHour.toFloat(),
                                valueRange = 0f..23f,
                                steps = 22,
                                onValueChange = { conditions = conditions.copy(timeStartHour = it.roundToInt()) }
                            )
                            SpatialSliderRow(
                                title = "结束时间",
                                valueLabel = "${conditions.timeEndHour}:00",
                                value = conditions.timeEndHour.toFloat(),
                                valueRange = 0f..23f,
                                steps = 22,
                                onValueChange = { conditions = conditions.copy(timeEndHour = it.roundToInt()) }
                            )
                        }
                    }
                }

                // 按键行为与规则优先级
                item {
                    SectionCard(
                        title = "按键行为与规则优先级",
                        subtitle = "控制是否拦截原键、时间阈值以及冲突时的优先顺序"
                    ) {
                        SpatialSegmentedPill(
                            options = KeyBehaviorMode.entries.map { it.label },
                            selectedIndex = KeyBehaviorMode.entries.indexOf(keyBehavior),
                            onSelect = { keyBehavior = KeyBehaviorMode.entries[it] },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(keyBehavior.description, style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)

                        Spacer(Modifier.height(10.dp))
                        SpatialSliderRow(
                            title = "本规则长按阈值",
                            valueLabel = "$customLongPressMs ms",
                            value = customLongPressMs.toFloat(),
                            valueRange = 200f..1500f,
                            steps = 25,
                            onValueChange = { customLongPressMs = (it / 50f).roundToLong() * 50L }
                        )
                        SpatialSliderRow(
                            title = "本规则连击间隔",
                            valueLabel = "$customDoublePressMs ms",
                            value = customDoublePressMs.toFloat(),
                            valueRange = 140f..600f,
                            steps = 22,
                            onValueChange = { customDoublePressMs = (it / 20f).roundToLong() * 20L }
                        )
                        SpatialSliderRow(
                            title = "规则优先级（数值越大越优先）",
                            valueLabel = "P$priority",
                            value = priority.toFloat(),
                            valueRange = 0f..100f,
                            steps = 19,
                            onValueChange = { priority = (it / 5f).roundToInt() * 5 }
                        )
                        SpatialToggleRow(
                            title = "命中后阻断后续规则",
                            subtitle = "关闭后允许同按键的更低优先级规则继续匹配执行",
                            checked = stopPropagation,
                            onCheckedChange = { stopPropagation = it }
                        )
                    }
                }
            }
        }
    }
}
