package com.omniquest.app.keymapper

import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.omniquest.app.ui.VisionButtonStyle
import com.omniquest.app.ui.VisionContentList
import com.omniquest.app.ui.VisionGlassActionButton
import com.omniquest.app.ui.VisionGroup
import com.omniquest.app.ui.VisionRow
import com.omniquest.app.ui.VisionSliderTableRow
import com.omniquest.app.ui.VisionToggleRow
import com.omniquest.app.ui.VisionTokens
import com.omniquest.core.model.InstalledAppInfo
import dev.questui.QuestSegmentedControl
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private enum class UnifiedActionTab(val label: String) {
    COMMON("常用"),
    SYSTEM("系统"),
    APP("应用"),
    MEDIA("媒体"),
    ADVANCED("按键与高级")
}

private val primaryGestures = listOf(
    KeyTriggerType.SHORT_PRESS,
    KeyTriggerType.LONG_PRESS,
    KeyTriggerType.DOUBLE_PRESS,
    KeyTriggerType.COMBO
)

private val extraGestures = listOf(
    KeyTriggerType.MULTI_PRESS,
    KeyTriggerType.HOLD_REPEAT,
    KeyTriggerType.KEY_UP,
    KeyTriggerType.SEQUENCE
)

private val quickPresetKeys = listOf(
    KeyEvent.KEYCODE_VOLUME_UP to "音量+",
    KeyEvent.KEYCODE_VOLUME_DOWN to "音量-",
    KeyEvent.KEYCODE_BUTTON_A to "手柄 A",
    KeyEvent.KEYCODE_BUTTON_B to "手柄 B",
    KeyEvent.KEYCODE_BUTTON_X to "手柄 X",
    KeyEvent.KEYCODE_BUTTON_Y to "手柄 Y",
    KeyEvent.KEYCODE_BUTTON_L1 to "L1",
    KeyEvent.KEYCODE_BUTTON_R1 to "R1",
    KeyEvent.KEYCODE_BUTTON_L2 to "L2",
    KeyEvent.KEYCODE_BUTTON_R2 to "R2",
    KeyEvent.KEYCODE_BUTTON_SELECT to "Select",
    KeyEvent.KEYCODE_BUTTON_START to "Start"
)

private val commonActionTypes = listOf(
    KeyActionType.TAKE_SCREENSHOT,
    KeyActionType.VOLUME_MUTE_TOGGLE,
    KeyActionType.MEDIA_PLAY_PAUSE,
    KeyActionType.TOGGLE_HUD,
    KeyActionType.OPEN_ACTION_MENU,
    KeyActionType.GLOBAL_BACK,
    KeyActionType.GLOBAL_HOME,
    KeyActionType.OPEN_HOME,
    KeyActionType.OPEN_LINK,
    KeyActionType.OPEN_BOOST,
    KeyActionType.OPEN_GUARD,
    KeyActionType.OPEN_CLEANER,
    KeyActionType.OPEN_SPACE_LENS,
    KeyActionType.CLEAN_BACKGROUND,
    KeyActionType.SWITCH_SCENE
)

private fun actionsForTab(tab: UnifiedActionTab): List<KeyActionType> = when (tab) {
    UnifiedActionTab.COMMON -> commonActionTypes
    UnifiedActionTab.SYSTEM -> listOf(
        KeyActionType.GLOBAL_BACK,
        KeyActionType.GLOBAL_HOME,
        KeyActionType.GLOBAL_RECENTS,
        KeyActionType.GLOBAL_NOTIFICATIONS,
        KeyActionType.GLOBAL_QUICK_SETTINGS,
        KeyActionType.TAKE_SCREENSHOT,
        KeyActionType.LOCK_SCREEN,
        KeyActionType.ADJUST_BRIGHTNESS,
        KeyActionType.TOGGLE_ROTATION,
        KeyActionType.TOGGLE_HUD,
        KeyActionType.START_MONITOR,
        KeyActionType.STOP_MONITOR,
        KeyActionType.STOP_CAST,
        KeyActionType.CLEAN_BACKGROUND,
        KeyActionType.OPEN_GUARD,
        KeyActionType.OPEN_CLEANER,
        KeyActionType.OPEN_SPACE_LENS,
        KeyActionType.OPEN_TOOL,
        KeyActionType.OPEN_SETTINGS
    )
    UnifiedActionTab.APP -> listOf(
        KeyActionType.LAUNCH_APP,
        KeyActionType.OPEN_URL,
        KeyActionType.APP_SHORTCUT,
        KeyActionType.OPEN_HOME,
        KeyActionType.OPEN_LINK,
        KeyActionType.OPEN_BOOST
    )
    UnifiedActionTab.MEDIA -> listOf(
        KeyActionType.MEDIA_PLAY_PAUSE,
        KeyActionType.MEDIA_PREVIOUS,
        KeyActionType.MEDIA_NEXT,
        KeyActionType.VOLUME_UP,
        KeyActionType.VOLUME_DOWN,
        KeyActionType.VOLUME_MUTE_TOGGLE
    )
    UnifiedActionTab.ADVANCED -> listOf(
        KeyActionType.SIMULATE_KEY,
        KeyActionType.INPUT_TEXT,
        KeyActionType.PASTE_CLIPBOARD,
        KeyActionType.DELAY,
        KeyActionType.RUN_MACRO,
        KeyActionType.OPEN_ACTION_MENU,
        KeyActionType.SWITCH_SCENE,
        KeyActionType.SEND_INTENT,
        KeyActionType.ACTIVITY_INTENT,
        KeyActionType.SHELL_COMMAND,
        KeyActionType.BLOCK_KEY
    )
}

/**
 * 极简三步直出规则编辑器（统一 visionOS 风格）：
 * 1. 触发按键  2. 执行动作  3. 更多设置（默认折叠）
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
    onSave: (KeyMappingRule, Set<String>) -> Unit
) {
    val context = LocalContext.current
    val registry = controller.shortcutRegistry
    val runningRules by controller.runningRuleIds.collectAsState()

    var name by remember(initialRule.id) { mutableStateOf(initialRule.name) }
    var note by remember(initialRule.id) { mutableStateOf(initialRule.note) }
    var group by remember(initialRule.id) { mutableStateOf(initialRule.group) }
    var sceneId by remember(initialRule.id) { mutableStateOf(initialRule.sceneId) }
    var enabled by remember(initialRule.id) { mutableStateOf(initialRule.enabled) }

    var triggerType by remember(initialRule.id) { mutableStateOf(initialRule.triggerType) }
    var triggerKeys by remember(initialRule.id) { mutableStateOf(initialRule.triggerKeyCodes) }
    var multiPressCount by remember(initialRule.id) { mutableIntStateOf(initialRule.multiPressCount) }
    var repeatIntervalMs by remember(initialRule.id) { mutableStateOf(initialRule.repeatIntervalMs) }

    var actions by remember(initialRule.id) { mutableStateOf(initialRule.actions.ifEmpty { listOf(KeyActionSpec(actionType = KeyActionType.TAKE_SCREENSHOT)) }) }
    var releaseActions by remember(initialRule.id) { mutableStateOf(initialRule.releaseActions) }
    var editingPhase by remember { mutableIntStateOf(0) } // 0=按下动作, 1=松开动作
    var activeActionIndex by remember { mutableIntStateOf(0) }

    var conditions by remember(initialRule.id) { mutableStateOf(initialRule.conditions) }
    var keyBehavior by remember(initialRule.id) { mutableStateOf(initialRule.keyBehavior) }
    var customLongPressMs by remember(initialRule.id) { mutableStateOf(initialRule.customLongPressMs ?: config.longPressDelayMs) }
    var customDoublePressMs by remember(initialRule.id) { mutableStateOf(initialRule.customDoublePressMs ?: config.doublePressDelayMs) }
    var priority by remember(initialRule.id) { mutableIntStateOf(initialRule.priority) }
    var stopPropagation by remember(initialRule.id) { mutableStateOf(initialRule.stopPropagation) }

    var recordingTarget by remember { mutableStateOf<String?>(null) }
    val runtime by controller.runtimeState.collectAsState()
    androidx.compose.runtime.LaunchedEffect(runtime.isRecordingKey) {
        if (!runtime.isRecordingKey) recordingTarget = null
    }
    var showMoreGestures by remember(initialRule.id) { mutableStateOf(initialRule.triggerType in extraGestures) }
    var actionTab by remember { mutableStateOf(UnifiedActionTab.COMMON) }
    var actionSearch by remember { mutableStateOf("") }
    var showAdvancedActions by remember(initialRule.id) { mutableStateOf(initialRule.actions.size > 1 || initialRule.releaseActions.isNotEmpty()) }
    var showMoreOptions by remember { mutableStateOf(false) }
    var appSearch by remember { mutableStateOf("") }
    var scopeAppSearch by remember { mutableStateOf("") }
    var pendingForceConfirm by remember { mutableStateOf<Pair<KeyMappingRule, KeyProtection.ConfirmationCheck>?>(null) }

    fun stopRecord() {
        recordingTarget = null
        controller.stopRecordingKey()
    }

    fun startRecord(target: String) {
        if (target == "trigger" && triggerType == KeyTriggerType.COMBO) triggerKeys = emptyList()
        recordingTarget = target
        controller.startRecordingKey { captured, _, _ ->
            if (target == "trigger") {
                if (triggerType == KeyTriggerType.COMBO) {
                    triggerKeys = triggerKeys.recordComboKey(captured)
                    if (triggerKeys.hasCompleteCombo()) stopRecord()
                } else if (triggerType == KeyTriggerType.SEQUENCE) {
                    triggerKeys = (triggerKeys + captured).take(4)
                } else {
                    triggerKeys = listOf(captured)
                    stopRecord()
                }
            } else if (target == "action_key") {
                val list = if (editingPhase == 0) actions else releaseActions
                val safeIdx = activeActionIndex.coerceIn(0, (list.size - 1).coerceAtLeast(0))
                val cur = list.getOrNull(safeIdx) ?: return@startRecordingKey
                val updatedSpec = cur.copy(targetKeyCodes = (cur.targetKeyCodes + captured).distinct().take(4))
                val nextList = list.mapIndexed { i, s -> if (i == safeIdx) updatedSpec else s }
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

    val draft = buildDraft()
    val unsupported = KeyProtection.unsupportedReason(draft)
    val validation = (actions + releaseActions).firstNotNullOfOrNull { registry.preview(it).exceptionOrNull()?.message }
    val needsTwoKeys = (triggerType == KeyTriggerType.COMBO || triggerType == KeyTriggerType.SEQUENCE) && triggerKeys.size < 2
    val canSave = unsupported == null && validation == null && triggerKeys.isNotEmpty() && !needsTwoKeys && actions.isNotEmpty()

    fun trySave() {
        stopRecord()
        val finalRule = buildDraft()
        if (finalRule.enabled) {
            val check = KeyProtection.checkConfirmation(finalRule, config)
            if (check.needsConfirmation) {
                pendingForceConfirm = finalRule to check
                return
            }
        }
        onSave(finalRule, emptySet())
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            // 顶部固定极简主操作栏：取消 / 试运行 / 保存并启用
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                VisionGlassActionButton(
                    label = "取消",
                    style = VisionButtonStyle.Secondary,
                    onClick = {
                        stopRecord()
                        onCancel()
                    }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    VisionGlassActionButton(
                        label = if (initialRule.id in runningRules) "停止试运行" else "试运行",
                        icon = if (initialRule.id in runningRules) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        style = VisionButtonStyle.Secondary,
                        enabled = actions.isNotEmpty() && unsupported == null,
                        onClick = {
                            if (initialRule.id in runningRules) controller.cancelRuleRun(initialRule.id)
                            else controller.testRunRule(buildDraft())
                        }
                    )
                    VisionGlassActionButton(
                        label = if (enabled) "保存并启用" else "保存规则",
                        icon = Icons.Rounded.Check,
                        style = VisionButtonStyle.Primary,
                        enabled = canSave,
                        onClick = ::trySave
                    )
                }
            }

            // 仅在真正有阻断错误时展示一行简洁提示
            val errorText = unsupported ?: validation ?: if (needsTwoKeys) "组合键 / 按键序列至少需要录制 2 个按键" else null
            if (errorText != null) {
                Text(
                    text = errorText,
                    color = VisionTokens.Red,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(start = 6.dp, bottom = 10.dp)
                )
            }

            VisionContentList(modifier = Modifier.weight(1f)) {
                // ① 触发按键
                item(key = "step_1_trigger") {
                    VisionGroup("① 触发按键") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            // 大号直观录制区
                            val isRecTrigger = recordingTarget == "trigger"
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        if (isRecTrigger) VisionTokens.Red.copy(alpha = 0.22f)
                                        else VisionTokens.Blue.copy(alpha = 0.16f)
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = if (isRecTrigger) VisionTokens.Red.copy(alpha = 0.65f) else VisionTokens.Blue.copy(alpha = 0.45f),
                                        shape = RoundedCornerShape(14.dp)
                                    )
                                    .clickable {
                                        if (isRecTrigger) stopRecord() else startRecord("trigger")
                                    }
                                    .padding(horizontal = 18.dp, vertical = 16.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = if (isRecTrigger) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord,
                                            contentDescription = null,
                                            tint = if (isRecTrigger) VisionTokens.Red else VisionTokens.Blue,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Column {
                                            Text(
                                                text = if (isRecTrigger && triggerType == KeyTriggerType.COMBO) comboRecordingLabel(triggerKeys)
                                                else if (isRecTrigger) "正在录制：请按下实体键或手柄按键…" else if (triggerKeys.isEmpty()) "点此录制按键" else "已选：${KeyCodeCatalog.formatTriggerKeys(triggerKeys)}",
                                                color = VisionTokens.TextPrimary,
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = if (isRecTrigger && triggerType == KeyTriggerType.COMBO) "请按两个不同的键，R1 和 RB 是同一个键。"
                                                else if (isRecTrigger) "录制期间已屏蔽返回与焦点移动，再次点击停止" else "支持 Quest 音量键、蓝牙/USB 手柄按键、十字键与扳机 LT/RT",
                                                color = VisionTokens.TextSecondary,
                                                fontSize = 12.sp
                                            )
                                        }
                                    }
                                    if (triggerKeys.isNotEmpty() && !isRecTrigger) {
                                        VisionGlassActionButton(
                                            label = "清空",
                                            style = VisionButtonStyle.Secondary,
                                            onClick = { triggerKeys = emptyList() }
                                        )
                                    }
                                }
                            }

                            // 已录按键标签（支持点击移除）
                            if (triggerKeys.isNotEmpty()) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    triggerKeys.forEachIndexed { idx, code ->
                                        val warn = KeyProtection.binding(code).warn
                                        KmSelectablePill(
                                            label = "${KeyCodeCatalog.displayName(code)} (#$code) ×",
                                            selected = true,
                                            accent = if (warn) VisionTokens.Amber else VisionTokens.Blue,
                                            onClick = { triggerKeys = triggerKeys.filterIndexed { i, _ -> i != idx } }
                                        )
                                    }
                                }
                            }

                            // 常用 4 种手势 + 更多手势折叠
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("触发手势", color = VisionTokens.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Text(
                                        text = if (showMoreGestures) "收起更多手势" else "更多手势",
                                        color = VisionTokens.Blue,
                                        fontSize = 13.sp,
                                        modifier = Modifier.clickable { showMoreGestures = !showMoreGestures }
                                    )
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val visibleGestures = if (showMoreGestures) primaryGestures + extraGestures else primaryGestures
                                    visibleGestures.forEach { t ->
                                        KmSelectablePill(
                                            label = t.label,
                                            selected = triggerType == t,
                                            accent = VisionTokens.Blue,
                                            onClick = {
                                                triggerType = t
                                                if (t != KeyTriggerType.COMBO && t != KeyTriggerType.SEQUENCE && triggerKeys.size > 1) {
                                                    triggerKeys = triggerKeys.take(1)
                                                }
                                            }
                                        )
                                    }
                                }
                            }

                            if (triggerType == KeyTriggerType.MULTI_PRESS) {
                                VisionSliderTableRow(
                                    title = "多击次数",
                                    valueLabel = "$multiPressCount 次",
                                    value = multiPressCount.toFloat(),
                                    valueRange = 3f..5f,
                                    steps = 1,
                                    onValueChange = { multiPressCount = it.roundToInt() }
                                )
                            }
                            if (triggerType == KeyTriggerType.HOLD_REPEAT) {
                                VisionSliderTableRow(
                                    title = "按住重复间隔",
                                    valueLabel = "$repeatIntervalMs ms",
                                    value = repeatIntervalMs.toFloat(),
                                    valueRange = 80f..800f,
                                    steps = 14,
                                    onValueChange = { repeatIntervalMs = (it / 20f).roundToLong() * 20L }
                                )
                            }

                            HorizontalDivider(color = VisionTokens.Divider)

                            // 精简常用键快选
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("常用按键快选", color = VisionTokens.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    quickPresetKeys.forEach { (code, label) ->
                                        val picked = code in triggerKeys
                                        KmSelectablePill(
                                            label = label,
                                            selected = picked,
                                            accent = VisionTokens.Green,
                                            onClick = {
                                                triggerKeys = if (triggerType == KeyTriggerType.COMBO || triggerType == KeyTriggerType.SEQUENCE) {
                                                    if (picked && triggerType == KeyTriggerType.COMBO) triggerKeys - code
                                                    else (triggerKeys + code).take(4)
                                                } else {
                                                    listOf(code)
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // ② 执行动作
                item(key = "step_2_action") {
                    val currentList = if (editingPhase == 0) actions else releaseActions
                    val safeIdx = activeActionIndex.coerceIn(0, (currentList.size - 1).coerceAtLeast(0))
                    val activeSpec = currentList.getOrNull(safeIdx)

                    fun updateActive(transform: (KeyActionSpec) -> KeyActionSpec) {
                        val next = currentList.mapIndexed { i, s -> if (i == safeIdx) transform(s) else s }
                        if (editingPhase == 0) actions = next else releaseActions = next
                    }

                    VisionGroup("② 执行动作") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // 统一 5 分类分段器（常用 / 系统 / 应用 / 媒体 / 按键与高级）
                            QuestSegmentedControl(
                                labels = UnifiedActionTab.entries.map { it.label },
                                selected = UnifiedActionTab.entries.indexOf(actionTab),
                                onSelect = {
                                    actionTab = UnifiedActionTab.entries[it]
                                    actionSearch = ""
                                },
                                modifier = Modifier.fillMaxWidth()
                            )

                            QuestTextField(
                                value = actionSearch,
                                onValueChange = { actionSearch = it },
                                label = "搜索动作",
                                placeholder = "输入关键词（如 截图、返回、应用、按键、Shell）",
                                shape = QuestTextFieldShape.Pill,
                                modifier = Modifier.fillMaxWidth()
                            )

                            val candidates = remember(actionTab, actionSearch) {
                                val q = actionSearch.trim()
                                if (q.isNotBlank()) {
                                    KeyActionType.entries.filter { it != KeyActionType.UNAVAILABLE }.filter { act ->
                                        val label = registry.entries[act]?.let { context.getString(it.label) } ?: act.label
                                        label.contains(q, true) || act.label.contains(q, true)
                                    }
                                } else {
                                    actionsForTab(actionTab)
                                }
                            }

                            if (activeSpec != null) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    candidates.forEach { act ->
                                        val cap = controller.inspectActionCapability(act)
                                        val label = registry.entries[act]?.let { context.getString(it.label) } ?: act.label
                                        val selected = activeSpec.actionType == act
                                        KmSelectablePill(
                                            label = if (cap == ActionCapabilityStatus.NEEDS_PERMISSION) "$label · 需授权" else label,
                                            selected = selected,
                                            accent = when (cap) {
                                                ActionCapabilityStatus.AVAILABLE -> VisionTokens.Green
                                                ActionCapabilityStatus.NEEDS_PERMISSION -> VisionTokens.Amber
                                                ActionCapabilityStatus.UNSUPPORTED -> VisionTokens.Red
                                            },
                                            onClick = { updateActive { it.copy(actionType = act) } }
                                        )
                                    }
                                }

                                // 权限提示条（仅当所选动作缺少权限时展示）
                                val selectedCap = controller.inspectActionCapability(activeSpec.actionType)
                                if (selectedCap == ActionCapabilityStatus.NEEDS_PERMISSION) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(VisionTokens.Amber.copy(alpha = 0.14f))
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            "该动作需要「${activeSpec.actionType.requiredPermissionHint}」权限",
                                            color = VisionTokens.Amber,
                                            fontSize = 13.sp,
                                            modifier = Modifier.weight(1f)
                                        )
                                        VisionGlassActionButton(
                                            label = "去授权",
                                            icon = Icons.Rounded.Security,
                                            style = VisionButtonStyle.Secondary,
                                            onClick = onRequestAuth
                                        )
                                    }
                                }

                                // 动作参数内联配置
                                ActionParameterSection(
                                    activeSpec = activeSpec,
                                    config = config,
                                    installedApps = installedApps,
                                    registry = registry,
                                    appSearch = appSearch,
                                    onAppSearchChange = { appSearch = it },
                                    isRecordingActionKey = recordingTarget == "action_key",
                                    onToggleRecordActionKey = {
                                        if (recordingTarget == "action_key") stopRecord() else startRecord("action_key")
                                    },
                                    onUpdate = ::updateActive
                                )
                            }

                            HorizontalDivider(color = VisionTokens.Divider)

                            // 可展开的高级动作编排（多步动作链 / 松开动作 / 失败继续 / 保存到动作库）
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showAdvancedActions = !showAdvancedActions }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "高级动作编排（多步链 / 松开动作 / 动作库）",
                                    color = VisionTokens.TextSecondary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Icon(
                                    imageVector = if (showAdvancedActions) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    tint = VisionTokens.TextSecondary
                                )
                            }

                            if (showAdvancedActions) {
                                QuestSegmentedControl(
                                    labels = listOf("按下时执行 (${actions.size})", "松开时执行 (${releaseActions.size})"),
                                    selected = editingPhase,
                                    onSelect = {
                                        editingPhase = it
                                        activeActionIndex = 0
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    currentList.forEachIndexed { idx, spec ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(if (idx == safeIdx) VisionTokens.Blue.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.06f))
                                                .clickable { activeActionIndex = idx }
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                "步骤 ${idx + 1}：${spec.summary()}",
                                                color = VisionTokens.TextPrimary,
                                                fontSize = 14.sp,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (currentList.size > 1 || editingPhase == 1) {
                                                VisionGlassActionButton(
                                                    label = "删除",
                                                    icon = Icons.Rounded.Delete,
                                                    style = VisionButtonStyle.Destructive,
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

                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    VisionGlassActionButton(
                                        label = "追加一步",
                                        icon = Icons.Rounded.Add,
                                        style = VisionButtonStyle.Secondary,
                                        onClick = {
                                            val next = currentList + KeyActionSpec(actionType = KeyActionType.DELAY, delayMs = 200L)
                                            if (editingPhase == 0) actions = next else releaseActions = next
                                            activeActionIndex = next.lastIndex
                                        }
                                    )
                                    if (activeSpec != null) {
                                        VisionGlassActionButton(
                                            label = "保存到动作库",
                                            style = VisionButtonStyle.Secondary,
                                            enabled = registry.preview(activeSpec).isSuccess,
                                            onClick = {
                                                controller.upsertSavedAction(SavedActionItem(name = activeSpec.summary(), action = activeSpec))
                                            }
                                        )
                                    }
                                }

                                if (activeSpec != null) {
                                    VisionToggleRow(
                                        title = "当前步骤失败后继续执行下一步",
                                        checked = activeSpec.continueOnError,
                                        onCheckedChange = { v -> updateActive { it.copy(continueOnError = v) } }
                                    )
                                }
                            }
                        }
                    }
                }

                // ③ 更多设置（默认折叠）
                item(key = "step_3_more") {
                    VisionGroup("③ 更多设置（可选）") {
                        VisionRow(
                            title = if (showMoreOptions) "收起高级选项" else "名称、场景、生效范围与拦截策略",
                            subtitle = buildList {
                                val sceneName = config.scenes.firstOrNull { it.id == sceneId }?.name ?: "全局"
                                add("场景：$sceneName")
                                add(conditions.scopeMode.label)
                                add(keyBehavior.label)
                            }.joinToString(" · "),
                            onClick = { showMoreOptions = !showMoreOptions },
                            trailing = {
                                Icon(
                                    imageVector = if (showMoreOptions) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    tint = VisionTokens.TextSecondary
                                )
                            }
                        )

                        if (showMoreOptions) {
                            HorizontalDivider(color = VisionTokens.Divider)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    QuestTextField(
                                        value = name,
                                        onValueChange = { name = it },
                                        label = "规则名称",
                                        placeholder = "留空自动生成",
                                        modifier = Modifier.weight(1f)
                                    )
                                    QuestTextField(
                                        value = group,
                                        onValueChange = { group = it },
                                        label = "分组",
                                        placeholder = "默认分组",
                                        modifier = Modifier.weight(0.65f)
                                    )
                                }

                                QuestTextField(
                                    value = note,
                                    onValueChange = { note = it },
                                    label = "备注",
                                    placeholder = "可选说明",
                                    modifier = Modifier.fillMaxWidth()
                                )

                                // 所属场景
                                Text("所属场景", color = VisionTokens.TextSecondary, fontSize = 13.sp)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    config.scenes.forEach { sc ->
                                        KmSelectablePill(
                                            label = sc.name,
                                            selected = sceneId == sc.id,
                                            accent = VisionTokens.Blue,
                                            onClick = { sceneId = sc.id }
                                        )
                                    }
                                }

                                // 生效应用范围
                                Text("生效应用范围", color = VisionTokens.TextSecondary, fontSize = 13.sp)
                                QuestSegmentedControl(
                                    labels = KeyScopeMode.entries.map { it.label },
                                    selected = KeyScopeMode.entries.indexOf(conditions.scopeMode),
                                    onSelect = { conditions = conditions.copy(scopeMode = KeyScopeMode.entries[it]) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                if (conditions.scopeMode == KeyScopeMode.ONLY_APPS || conditions.scopeMode == KeyScopeMode.EXCLUDE_APPS) {
                                    VisionToggleRow(
                                        title = "在系统主界面允许触发",
                                        subtitle = "勾选后在 Quest 系统主界面也可触发此规则，无需手动搜索系统包名",
                                        checked = conditions.includeSystemHome,
                                        onCheckedChange = { conditions = conditions.copy(includeSystemHome = it) }
                                    )
                                    QuestTextField(
                                        value = scopeAppSearch,
                                        onValueChange = { scopeAppSearch = it },
                                        label = "筛选应用",
                                        placeholder = "搜索应用名或包名",
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    val filtered = remember(installedApps, scopeAppSearch) {
                                        val q = scopeAppSearch.trim()
                                        installedApps.filter { q.isBlank() || it.label.contains(q, true) || it.packageName.contains(q, true) }.take(8)
                                    }
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        filtered.forEach { app ->
                                            val sel = app.packageName in conditions.scopePackages
                                            KmSelectablePill(
                                                label = app.label,
                                                selected = sel,
                                                accent = VisionTokens.Blue,
                                                onClick = {
                                                    val next = if (sel) conditions.scopePackages - app.packageName else conditions.scopePackages + app.packageName
                                                    conditions = conditions.copy(scopePackages = next)
                                                }
                                            )
                                        }
                                    }
                                }

                                // 限定输入设备
                                if (config.devices.isNotEmpty()) {
                                    Text("指定输入设备（不选则全部设备生效）", color = VisionTokens.TextSecondary, fontSize = 13.sp)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        config.devices.forEach { dev ->
                                            val sel = dev.id in conditions.inputDeviceIds
                                            KmSelectablePill(
                                                label = dev.displayName(),
                                                selected = sel,
                                                accent = VisionTokens.Purple,
                                                onClick = {
                                                    val next = if (sel) conditions.inputDeviceIds - dev.id else conditions.inputDeviceIds + dev.id
                                                    conditions = conditions.copy(inputDeviceIds = next)
                                                }
                                            )
                                        }
                                    }
                                }

                                // 按键拦截策略
                                Text("按键拦截策略", color = VisionTokens.TextSecondary, fontSize = 13.sp)
                                QuestSegmentedControl(
                                    labels = KeyBehaviorMode.entries.map { it.label },
                                    selected = KeyBehaviorMode.entries.indexOf(keyBehavior),
                                    onSelect = { keyBehavior = KeyBehaviorMode.entries[it] },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(keyBehavior.description, color = VisionTokens.TextSecondary, fontSize = 12.sp)
                            }

                            HorizontalDivider(color = VisionTokens.Divider)
                            VisionSliderTableRow(
                                title = "长按判定时间",
                                valueLabel = "$customLongPressMs ms",
                                value = customLongPressMs.toFloat(),
                                valueRange = 200f..1500f,
                                steps = 25,
                                showDivider = true,
                                onValueChange = { customLongPressMs = (it / 50f).roundToLong() * 50L }
                            )
                            VisionSliderTableRow(
                                title = "连击间隔窗口",
                                valueLabel = "$customDoublePressMs ms",
                                value = customDoublePressMs.toFloat(),
                                valueRange = 140f..600f,
                                steps = 22,
                                showDivider = true,
                                onValueChange = { customDoublePressMs = (it / 20f).roundToLong() * 20L }
                            )
                            VisionSliderTableRow(
                                title = "规则优先级",
                                valueLabel = "P$priority",
                                value = priority.toFloat(),
                                valueRange = 0f..100f,
                                steps = 19,
                                showDivider = true,
                                onValueChange = { priority = (it / 5f).roundToInt() * 5 }
                            )
                            VisionToggleRow(
                                title = "命中后阻断低优先级规则",
                                checked = stopPropagation,
                                showDivider = true,
                                onCheckedChange = { stopPropagation = it }
                            )
                            VisionToggleRow(
                                title = "保存后立即启用此规则",
                                checked = enabled,
                                onCheckedChange = { enabled = it }
                            )
                        }
                    }
                }
            }
        }

        pendingForceConfirm?.let { (ruleToSave, check) ->
            ForceEnableConfirmOverlay(
                title = "确认保存并强制开启",
                check = check,
                onForceEnableCoexist = {
                    pendingForceConfirm = null
                    onSave(ruleToSave.copy(enabled = true, forceEnabled = true), emptySet())
                },
                onForceEnableDisableConflicts = if (check.conflictingRules.isNotEmpty()) {
                    {
                        pendingForceConfirm = null
                        onSave(
                            ruleToSave.copy(enabled = true, forceEnabled = true),
                            check.conflictingRules.map { it.id }.toSet()
                        )
                    }
                } else null,
                onCancel = { pendingForceConfirm = null }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionParameterSection(
    activeSpec: KeyActionSpec,
    config: KeyMapperConfig,
    installedApps: List<InstalledAppInfo>,
    registry: KeyShortcutRegistry,
    appSearch: String,
    onAppSearchChange: (String) -> Unit,
    isRecordingActionKey: Boolean,
    onToggleRecordActionKey: () -> Unit,
    onUpdate: ((KeyActionSpec) -> KeyActionSpec) -> Unit
) {
    val context = LocalContext.current
    when (activeSpec.actionType) {
        KeyActionType.OPEN_TOOL -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            KeyShortcutRegistry.tools.forEach { id ->
                val label = com.omniquest.app.nav.TopLevelCategory.Tools.subNav
                    .firstOrNull { it.id == id }?.let { item ->
                        item.labelRes?.let(context::getString) ?: item.label
                    } ?: id
                KmSelectablePill(label, activeSpec.textOrUrl == id, VisionTokens.Blue, onClick = {
                    onUpdate { it.copy(textOrUrl = id) }
                })
            }
        }
        KeyActionType.OPEN_SETTINGS -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            com.omniquest.app.ui.settingsCategories.forEach { page ->
                KmSelectablePill(page.label, activeSpec.textOrUrl == page.id, VisionTokens.Blue, onClick = {
                    onUpdate { it.copy(textOrUrl = page.id) }
                })
            }
        }
        KeyActionType.SWITCH_SCENE -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            config.scenes.filter { it.enabled }.forEach { profile ->
                KmSelectablePill(profile.name, activeSpec.sceneTargetId == profile.id, VisionTokens.Blue, onClick = {
                    onUpdate { it.copy(sceneTargetId = profile.id) }
                })
            }
        }
        KeyActionType.ACTIVITY_INTENT -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            QuestTextField(activeSpec.targetPackage, { v -> onUpdate { it.copy(targetPackage = v) } }, label = "目标包名", placeholder = "可选", modifier = Modifier.fillMaxWidth())
            QuestTextField(activeSpec.intentAction, { v -> onUpdate { it.copy(intentAction = v) } }, label = "Action", placeholder = "例如 android.intent.action.VIEW", modifier = Modifier.fillMaxWidth())
            QuestTextField(activeSpec.textOrUrl, { v -> onUpdate { it.copy(textOrUrl = v) } }, label = "URI", placeholder = "可选", modifier = Modifier.fillMaxWidth())
            QuestTextField(activeSpec.intentExtras, { v -> onUpdate { it.copy(intentExtras = v) } }, label = "Extras JSON", placeholder = "可选", modifier = Modifier.fillMaxWidth())
        }
        KeyActionType.LAUNCH_APP, KeyActionType.APP_SHORTCUT -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            QuestTextField(
                value = appSearch,
                onValueChange = onAppSearchChange,
                label = "选择应用",
                placeholder = "搜索应用名或包名",
                modifier = Modifier.fillMaxWidth()
            )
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
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (sel) VisionTokens.Green.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.06f))
                            .clickable { onUpdate { it.copy(targetPackage = app.packageName, targetAppLabel = app.label, shortcutId = "") } }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val icon = remember(app.packageName) {
                            runCatching { context.packageManager.getApplicationIcon(app.packageName).toBitmap(64, 64).asImageBitmap() }.getOrNull()
                        }
                        if (icon != null) Image(icon, null, Modifier.size(24.dp))
                        Text(
                            "${app.label} (${app.packageName})",
                            fontSize = 13.sp,
                            color = VisionTokens.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        if (sel) Icon(Icons.Rounded.Check, null, tint = VisionTokens.Green, modifier = Modifier.size(18.dp))
                    }
                }
            }
            if (activeSpec.actionType == KeyActionType.APP_SHORTCUT && activeSpec.targetPackage.isNotBlank()) {
                val shortcuts = remember(activeSpec.targetPackage) { registry.appShortcuts(activeSpec.targetPackage) }
                if (shortcuts.isEmpty()) {
                    Text(
                        if (registry.hasShortcutHostPermission()) "此应用没有可访问的快捷方式" else "需要系统快捷方式宿主权限",
                        color = VisionTokens.TextSecondary,
                        fontSize = 12.sp
                    )
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        shortcuts.forEach { (id, label) ->
                            KmSelectablePill(label, activeSpec.shortcutId == id, VisionTokens.Blue, onClick = {
                                onUpdate { it.copy(shortcutId = id) }
                            })
                        }
                    }
                }
            }
        }
        KeyActionType.OPEN_URL, KeyActionType.INPUT_TEXT -> {
            QuestTextField(
                value = activeSpec.textOrUrl,
                onValueChange = { v -> onUpdate { it.copy(textOrUrl = v) } },
                label = if (activeSpec.actionType == KeyActionType.OPEN_URL) "目标链接" else "输入文本",
                placeholder = if (activeSpec.actionType == KeyActionType.OPEN_URL) "https://... 或 DeepLink" else "要发送的文本",
                modifier = Modifier.fillMaxWidth()
            )
        }
        KeyActionType.SIMULATE_KEY -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "输出按键：${KeyCodeCatalog.formatTriggerKeys(activeSpec.targetKeyCodes)}",
                    color = VisionTokens.TextPrimary,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f)
                )
                VisionGlassActionButton(
                    label = if (isRecordingActionKey) "停止录制" else "录制输出键",
                    style = if (isRecordingActionKey) VisionButtonStyle.Destructive else VisionButtonStyle.Secondary,
                    onClick = onToggleRecordActionKey
                )
                if (activeSpec.targetKeyCodes.isNotEmpty()) {
                    VisionGlassActionButton(
                        label = "清空",
                        style = VisionButtonStyle.Secondary,
                        onClick = { onUpdate { it.copy(targetKeyCodes = emptyList()) } }
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                quickPresetKeys.forEach { (code, label) ->
                    val sel = code in activeSpec.targetKeyCodes
                    KmSelectablePill(
                        label = label,
                        selected = sel,
                        accent = VisionTokens.Purple,
                        onClick = {
                            val nextKeys = if (sel) activeSpec.targetKeyCodes - code else (activeSpec.targetKeyCodes + code).take(4)
                            onUpdate { it.copy(targetKeyCodes = nextKeys) }
                        }
                    )
                }
            }
        }
        KeyActionType.DELAY -> {
            VisionSliderTableRow(
                title = "延时等待",
                valueLabel = "${activeSpec.delayMs} ms",
                value = activeSpec.delayMs.toFloat(),
                valueRange = 50f..3000f,
                steps = 29,
                onValueChange = { v -> onUpdate { it.copy(delayMs = (v / 50f).roundToLong() * 50L) } }
            )
        }
        KeyActionType.RUN_MACRO -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            config.macros.forEach { m ->
                KmSelectablePill("${m.name} (${m.steps.size}步)", activeSpec.macroId == m.id, VisionTokens.Green, onClick = {
                    onUpdate { it.copy(macroId = m.id) }
                })
            }
        }
        KeyActionType.OPEN_ACTION_MENU -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            config.actionMenus.forEach { menu ->
                KmSelectablePill("${menu.name} (${menu.items.size}项)", activeSpec.menuId == menu.id, VisionTokens.Green, onClick = {
                    onUpdate { it.copy(menuId = menu.id) }
                })
            }
        }
        KeyActionType.SHELL_COMMAND -> {
            QuestTextField(
                value = activeSpec.shellCommand,
                onValueChange = { v -> onUpdate { it.copy(shellCommand = v) } },
                label = "Shell 命令",
                placeholder = "通过内置 Shizuku 执行",
                modifier = Modifier.fillMaxWidth()
            )
        }
        KeyActionType.SEND_INTENT -> {
            QuestTextField(
                value = activeSpec.intentAction,
                onValueChange = { v -> onUpdate { it.copy(intentAction = v) } },
                label = "Intent Action",
                placeholder = "例如 com.example.ACTION_TEST",
                modifier = Modifier.fillMaxWidth()
            )
        }
        KeyActionType.ADJUST_BRIGHTNESS -> {
            VisionSliderTableRow(
                title = "亮度调节步进",
                valueLabel = if (activeSpec.brightnessDelta >= 0) "+${activeSpec.brightnessDelta}" else "${activeSpec.brightnessDelta}",
                value = activeSpec.brightnessDelta.toFloat(),
                valueRange = -100f..100f,
                steps = 19,
                onValueChange = { v -> onUpdate { it.copy(brightnessDelta = (v / 10f).roundToInt() * 10) } }
            )
        }
        else -> Unit
    }
}
