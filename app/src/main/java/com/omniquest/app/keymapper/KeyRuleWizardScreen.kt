package com.omniquest.app.keymapper

import android.content.Intent
import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.omniquest.app.ui.VisionButtonStyle
import com.omniquest.app.ui.VisionChevronTrailing
import com.omniquest.app.ui.VisionContentList
import com.omniquest.app.ui.VisionGlassActionButton
import com.omniquest.app.ui.VisionGroup
import com.omniquest.app.ui.VisionRow
import com.omniquest.app.ui.VisionSliderTableRow
import com.omniquest.app.ui.VisionStatusBadge
import com.omniquest.app.ui.VisionToggleRow
import com.omniquest.app.ui.VisionTokens
import com.omniquest.core.designsystem.SmoothRoundedCornerShape
import com.omniquest.core.model.InstalledAppInfo
import dev.questui.QuestButton
import dev.questui.QuestButtonSize
import dev.questui.QuestSegmentedControl
import dev.questui.QuestSymbolButton
import dev.questui.QuestSymbolButtonSize
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape
import dev.questui.QuestToggle
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private enum class ActionPickerCategory(val label: String) {
    COMMON("常用"),
    APPS("应用与快捷方式"),
    OMNIQUEST("OmniQuest"),
    SYSTEM("系统"),
    MEDIA("媒体"),
    INPUT("模拟按键")
}

private data class SimpleActionEntry(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val badge: String? = null,
    val spec: KeyActionSpec,
    val keywords: List<String> = emptyList()
)

private val wizardQuickKeys = listOf(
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

private val wizardCommonActions = listOf(
    SimpleActionEntry(
        title = "打开控制中心",
        subtitle = "呼出三联控制中心（多任务、通知、快捷设置与独立音量）",
        icon = Icons.Rounded.AutoAwesome,
        badge = "推荐",
        spec = KeyActionSpec(actionType = KeyActionType.OMNI_FEATURE, textOrUrl = "open_control_center", targetAppLabel = "打开控制中心"),
        keywords = listOf("控制中心", "control", "面板")
    ),
    SimpleActionEntry(
        title = "开始 / 停止录屏",
        subtitle = "一键切换头显录屏并保存到 Movies/OmniQuest",
        icon = Icons.Rounded.FiberManualRecord,
        badge = "切换",
        spec = KeyActionSpec(actionType = KeyActionType.OMNI_FEATURE, textOrUrl = "toggle_screen_record", targetAppLabel = "开始 / 停止录屏"),
        keywords = listOf("录屏", "录制", "record")
    ),
    SimpleActionEntry(
        title = "立即截图",
        subtitle = "截取当前画面并保存到 Pictures/OmniQuest",
        icon = Icons.Rounded.TouchApp,
        spec = KeyActionSpec(actionType = KeyActionType.OMNI_FEATURE, textOrUrl = "take_screenshot_omniquest", targetAppLabel = "立即截图"),
        keywords = listOf("截图", "截屏", "screenshot")
    ),
    SimpleActionEntry(
        title = "切换独立音量面板",
        subtitle = "呼出或收起应用独立音量调节浮窗",
        icon = Icons.AutoMirrored.Rounded.VolumeUp,
        badge = "切换",
        spec = KeyActionSpec(actionType = KeyActionType.OMNI_FEATURE, textOrUrl = "toggle_volume_panel", targetAppLabel = "切换独立音量面板"),
        keywords = listOf("音量", "独立音量")
    ),
    SimpleActionEntry(
        title = "静音切换",
        subtitle = "快速静音或恢复媒体音量",
        icon = Icons.AutoMirrored.Rounded.VolumeUp,
        badge = "切换",
        spec = KeyActionSpec(actionType = KeyActionType.VOLUME_MUTE_TOGGLE),
        keywords = listOf("静音", "mute")
    ),
    SimpleActionEntry(
        title = "播放 / 暂停",
        subtitle = "控制当前正在播放的音乐或视频",
        icon = Icons.Rounded.PlayArrow,
        badge = "切换",
        spec = KeyActionSpec(actionType = KeyActionType.MEDIA_PLAY_PAUSE),
        keywords = listOf("播放", "暂停", "媒体")
    ),
    SimpleActionEntry(
        title = "打开 Omni 启动器",
        subtitle = "快速回到空间应用启动器主屏幕",
        icon = Icons.Rounded.Apps,
        spec = KeyActionSpec(actionType = KeyActionType.OMNI_FEATURE, textOrUrl = "tool_homescreen", targetAppLabel = "打开 Omni 启动器"),
        keywords = listOf("启动器", "桌面", "home")
    ),
    SimpleActionEntry(
        title = "切换性能监控 HUD",
        subtitle = "开启或关闭悬浮帧率 / 温度 / 电量条",
        icon = Icons.Rounded.AutoAwesome,
        badge = "切换",
        spec = KeyActionSpec(actionType = KeyActionType.OMNI_FEATURE, textOrUrl = "toggle_perf_hud", targetAppLabel = "切换性能监控 HUD"),
        keywords = listOf("性能", "hud", "帧率")
    ),
    SimpleActionEntry(
        title = "返回上一页",
        subtitle = "执行系统全局返回操作",
        icon = Icons.AutoMirrored.Rounded.ArrowBack,
        spec = KeyActionSpec(actionType = KeyActionType.GLOBAL_BACK),
        keywords = listOf("返回", "back")
    ),
)

private val wizardSystemActions = listOf(
    SimpleActionEntry("返回", "执行系统全局返回", Icons.AutoMirrored.Rounded.ArrowBack, spec = KeyActionSpec(actionType = KeyActionType.GLOBAL_BACK)),
    SimpleActionEntry("回到主页", "返回系统主界面", Icons.Rounded.Apps, spec = KeyActionSpec(actionType = KeyActionType.GLOBAL_HOME)),
    SimpleActionEntry("最近任务", "打开系统多任务切换", Icons.Rounded.Apps, spec = KeyActionSpec(actionType = KeyActionType.GLOBAL_RECENTS)),
    SimpleActionEntry("打开通知栏", "展开系统通知", Icons.Rounded.Settings, spec = KeyActionSpec(actionType = KeyActionType.GLOBAL_NOTIFICATIONS)),
    SimpleActionEntry("系统快捷设置", "展开系统快捷设置", Icons.Rounded.Settings, spec = KeyActionSpec(actionType = KeyActionType.GLOBAL_QUICK_SETTINGS)),
    SimpleActionEntry("系统截图", "调用系统或 Shizuku 截取屏幕", Icons.Rounded.TouchApp, spec = KeyActionSpec(actionType = KeyActionType.TAKE_SCREENSHOT)),
    SimpleActionEntry("提高亮度", "将屏幕亮度调高一档", Icons.Rounded.Settings, spec = KeyActionSpec(actionType = KeyActionType.ADJUST_BRIGHTNESS, brightnessDelta = 30)),
    SimpleActionEntry("降低亮度", "将屏幕亮度调低一档", Icons.Rounded.Settings, spec = KeyActionSpec(actionType = KeyActionType.ADJUST_BRIGHTNESS, brightnessDelta = -30)),
    SimpleActionEntry("切换自动旋转", "开启或关闭屏幕自动旋转", Icons.Rounded.Refresh, spec = KeyActionSpec(actionType = KeyActionType.TOGGLE_ROTATION)),
    SimpleActionEntry("锁屏 / 休眠", "立即锁定或关闭屏幕", Icons.Rounded.Settings, spec = KeyActionSpec(actionType = KeyActionType.LOCK_SCREEN)),
    SimpleActionEntry("仅屏蔽原按键", "按下时不执行任何操作，仅阻止原按键生效", Icons.Rounded.Stop, spec = KeyActionSpec(actionType = KeyActionType.BLOCK_KEY)),
)

private val wizardMediaActions = listOf(
    SimpleActionEntry("播放 / 暂停", "切换媒体播放与暂停状态", Icons.Rounded.PlayArrow, spec = KeyActionSpec(actionType = KeyActionType.MEDIA_PLAY_PAUSE)),
    SimpleActionEntry("下一首", "切换到下一首曲目或下一段视频", Icons.Rounded.PlayArrow, spec = KeyActionSpec(actionType = KeyActionType.MEDIA_NEXT)),
    SimpleActionEntry("上一首", "切换到上一首曲目", Icons.Rounded.PlayArrow, spec = KeyActionSpec(actionType = KeyActionType.MEDIA_PREVIOUS)),
    SimpleActionEntry("增大音量", "调高媒体音量", Icons.AutoMirrored.Rounded.VolumeUp, spec = KeyActionSpec(actionType = KeyActionType.VOLUME_UP)),
    SimpleActionEntry("减小音量", "调低媒体音量", Icons.AutoMirrored.Rounded.VolumeUp, spec = KeyActionSpec(actionType = KeyActionType.VOLUME_DOWN)),
    SimpleActionEntry("静音切换", "在静音与恢复音量之间切换", Icons.AutoMirrored.Rounded.VolumeUp, spec = KeyActionSpec(actionType = KeyActionType.VOLUME_MUTE_TOGGLE)),
    SimpleActionEntry("切换独立音量面板", "弹出或隐藏各应用独立音量调节条", Icons.AutoMirrored.Rounded.VolumeUp, spec = KeyActionSpec(actionType = KeyActionType.TOGGLE_VOLUME_PANEL)),
)

/**
 * Apple 快捷指令风格三步映射向导 + Xposed Edge 风格应用动作自动发现器：
 * 1. 录制按键  2. 选择执行操作  3. 确认保存（高级选项默认折叠）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KeyRuleWizardScreen(
    initialRule: KeyMappingRule,
    isNewRule: Boolean,
    config: KeyMapperConfig,
    installedApps: List<InstalledAppInfo>,
    controller: KeyMapperController,
    onRequestAuth: () -> Unit,
    onDeleteRule: ((String) -> Unit)? = null,
    onCancel: () -> Unit,
    onSave: (KeyMappingRule, Set<String>) -> Unit
) {
    val context = LocalContext.current
    val runtime by controller.runtimeState.collectAsState()

    var currentStep by remember(initialRule.id) { mutableIntStateOf(if (isNewRule && initialRule.triggerKeyCodes.isEmpty()) 0 else 2) }

    // 规则核心字段
    var name by remember(initialRule.id) { mutableStateOf(initialRule.name) }
    var sceneId by remember(initialRule.id) { mutableStateOf(initialRule.sceneId) }
    var enabled by remember(initialRule.id) { mutableStateOf(initialRule.enabled) }
    var triggerType by remember(initialRule.id) { mutableStateOf(initialRule.triggerType) }
    var triggerKeys by remember(initialRule.id) { mutableStateOf(initialRule.triggerKeyCodes) }
    var actions by remember(initialRule.id) {
        mutableStateOf(
            initialRule.actions.ifEmpty {
                listOf(KeyActionSpec(actionType = KeyActionType.OMNI_FEATURE, textOrUrl = "open_control_center", targetAppLabel = "打开控制中心"))
            }
        )
    }
    var keyBehavior by remember(initialRule.id) { mutableStateOf(initialRule.keyBehavior) }

    // 高级选项字段（默认隐藏）
    var conditions by remember(initialRule.id) { mutableStateOf(initialRule.conditions) }
    var priority by remember(initialRule.id) { mutableIntStateOf(initialRule.priority) }
    var stopPropagation by remember(initialRule.id) { mutableStateOf(initialRule.stopPropagation) }
    var customLongPressMs by remember(initialRule.id) { mutableStateOf(initialRule.customLongPressMs ?: config.longPressDelayMs) }
    var customDoublePressMs by remember(initialRule.id) { mutableStateOf(initialRule.customDoublePressMs ?: config.doublePressDelayMs) }
    var showAdvanced by remember(initialRule.id) { mutableStateOf(false) }

    // 录制与动作选择状态
    var recordingTarget by remember { mutableStateOf<String?>(null) } // "trigger" | "sim" | null
    androidx.compose.runtime.LaunchedEffect(runtime.isRecordingKey) {
        if (!runtime.isRecordingKey) recordingTarget = null
    }
    var pickerCategory by remember { mutableStateOf(ActionPickerCategory.COMMON) }
    var searchQuery by remember { mutableStateOf("") }
    var showActionSearch by remember { mutableStateOf(false) }
    var selectedApp by remember { mutableStateOf<InstalledAppInfo?>(null) }
    var discoveredActions by remember { mutableStateOf<List<DiscoveredAppAction>>(emptyList()) }
    var discoveringApp by remember { mutableStateOf(false) }
    var appActionSearch by remember { mutableStateOf("") }
    var editingStepIndex by remember { mutableIntStateOf(0) }
    var disableConflictsOnSave by remember { mutableStateOf(false) }
    var testFeedback by remember { mutableStateOf<String?>(null) }
    var customInputText by remember { mutableStateOf("") }

    val appIconCache = remember { mutableMapOf<String, ImageBitmap?>() }
    fun loadAppIcon(pkg: String): ImageBitmap? = appIconCache.getOrPut(pkg) {
        runCatching { context.packageManager.getApplicationIcon(pkg).toBitmap(72, 72).asImageBitmap() }.getOrNull()
    }

    fun stopRecord() {
        recordingTarget = null
        controller.stopRecordingKey()
    }

    DisposableEffect(Unit) { onDispose { controller.stopRecordingKey() } }

    LaunchedEffect(selectedApp, runtime.shizukuConnected) {
        val app = selectedApp
        if (app == null) {
            discoveredActions = emptyList()
            discoveringApp = false
        } else {
            discoveringApp = true
            discoveredActions = controller.appActionDiscovery.discoverForApp(
                packageName = app.packageName,
                appLabel = app.label,
                privilegedAvailable = runtime.shizukuConnected
            )
            discoveringApp = false
        }
    }

    fun buildCandidateRule(): KeyMappingRule = initialRule.copy(
        name = name.trim(),
        sceneId = sceneId,
        enabled = enabled,
        triggerType = triggerType,
        triggerKeyCodes = triggerKeys.distinct(),
        actions = actions,
        conditions = conditions,
        keyBehavior = keyBehavior,
        customLongPressMs = customLongPressMs.takeIf { it != config.longPressDelayMs },
        customDoublePressMs = customDoublePressMs.takeIf { it != config.doublePressDelayMs },
        priority = priority,
        stopPropagation = stopPropagation,
        forceEnabled = initialRule.forceEnabled || KeyProtection.checkConfirmation(
            initialRule.copy(triggerType = triggerType, triggerKeyCodes = triggerKeys, sceneId = sceneId),
            config
        ).needsConfirmation
    )

    val candidate = buildCandidateRule()
    val triggerReady = if (triggerType == KeyTriggerType.COMBO) triggerKeys.hasCompleteCombo() else triggerKeys.isNotEmpty()
    val hardBlock = KeyProtection.unsupportedReason(candidate)
    val confirmCheck = remember(candidate.triggerKeyCodes, candidate.triggerType, candidate.sceneId, config.rules) {
        KeyProtection.checkConfirmation(candidate, config)
    }

    fun applySelectedSpec(spec: KeyActionSpec) {
        val safeIdx = editingStepIndex.coerceIn(0, (actions.size - 1).coerceAtLeast(0))
        actions = if (actions.isEmpty()) listOf(spec) else actions.mapIndexed { idx, old -> if (idx == safeIdx) spec else old }
        selectedApp = null
        testFeedback = "已选择：${spec.summary()}"
        if (isNewRule && actions.size == 1) {
            currentStep = 2
        }
    }

    Column(Modifier.fillMaxSize()) {
        // 顶部三步进度栏（Apple 快捷指令风格）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf("1. 录制按键", "2. 选择操作", "3. 确认保存").forEachIndexed { idx, label ->
                val active = currentStep == idx
                val done = when (idx) {
                    0 -> triggerReady
                    1 -> actions.isNotEmpty()
                    else -> false
                }
                val bg = when {
                    active -> VisionTokens.Blue.copy(alpha = 0.26f)
                    done -> VisionTokens.Green.copy(alpha = 0.16f)
                    else -> VisionTokens.TableSurface
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(bg)
                        .clickable(enabled = idx == 0 || triggerReady) {
                            stopRecord()
                            selectedApp = null
                            currentStep = idx
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
                ) {
                    if (done && !active) {
                        Icon(Icons.Rounded.CheckCircle, null, tint = VisionTokens.Green, modifier = Modifier.size(16.dp))
                    }
                    Text(
                        text = label,
                        color = if (active) Color.White else VisionTokens.TextSecondary,
                        fontSize = 14.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }

        // 步骤主体内容
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (currentStep) {
                0 -> StepRecordKey(
                    triggerKeys = triggerKeys,
                    triggerType = triggerType,
                    keyBehavior = keyBehavior,
                    isRecording = recordingTarget == "trigger",
                    hardBlock = hardBlock,
                    riskReasons = confirmCheck.riskReasons,
                    onToggleRecord = {
                        if (recordingTarget == "trigger") {
                            stopRecord()
                        } else {
                            if (triggerType == KeyTriggerType.COMBO) triggerKeys = emptyList()
                            recordingTarget = "trigger"
                            controller.startRecordingKey { code, _, _ ->
                                if (triggerType == KeyTriggerType.COMBO) {
                                    triggerKeys = triggerKeys.recordComboKey(code)
                                    if (triggerKeys.hasCompleteCombo()) stopRecord()
                                } else if (triggerType == KeyTriggerType.SEQUENCE) {
                                    if (code !in triggerKeys) triggerKeys = (triggerKeys + code).take(3)
                                } else {
                                    triggerKeys = listOf(code)
                                    stopRecord()
                                }
                            }
                        }
                    },
                    onClearKeys = { triggerKeys = emptyList() },
                    onPickQuickKey = { code ->
                        stopRecord()
                        triggerKeys = if (triggerType == KeyTriggerType.COMBO) {
                            if (code in triggerKeys) triggerKeys - code else (triggerKeys + code).take(3)
                        } else {
                            listOf(code)
                        }
                    },
                    onSelectTriggerType = {
                        stopRecord()
                        triggerType = it
                        if (it != KeyTriggerType.COMBO && triggerKeys.size > 1) {
                            triggerKeys = listOf(triggerKeys.first())
                        }
                    },
                    onSelectBehavior = { keyBehavior = it }
                )

                1 -> StepPickAction(
                    currentSpec = actions.getOrNull(editingStepIndex) ?: actions.first(),
                    category = pickerCategory,
                    searchQuery = searchQuery,
                    showSearch = showActionSearch,
                    installedApps = installedApps,
                    selectedApp = selectedApp,
                    discoveredActions = discoveredActions,
                    discoveringApp = discoveringApp,
                    appActionSearch = appActionSearch,
                    shizukuConnected = runtime.shizukuConnected,
                    isRecordingSimKey = recordingTarget == "sim",
                    customInputText = customInputText,
                    testFeedback = testFeedback,
                    loadAppIcon = ::loadAppIcon,
                    onCategoryChange = {
                        pickerCategory = it
                        selectedApp = null
                        stopRecord()
                    },
                    onToggleSearch = {
                        showActionSearch = !showActionSearch
                        if (!showActionSearch) searchQuery = ""
                    },
                    onSearchChange = { searchQuery = it },
                    onOpenApp = { app ->
                        appActionSearch = ""
                        selectedApp = app
                    },
                    onCloseApp = { selectedApp = null },
                    onAppActionSearchChange = { appActionSearch = it },
                    onRefreshAppActions = {
                        val app = selectedApp ?: return@StepPickAction
                        controller.appActionDiscovery.invalidate(app.packageName)
                        selectedApp = null
                        selectedApp = app
                    },
                    onTestSpec = { spec ->
                        controller.testRunActionSpec(spec)
                        testFeedback = "已试运行：${spec.summary()}"
                    },
                    onSelectSpec = ::applySelectedSpec,
                    onToggleRecordSimKey = {
                        if (recordingTarget == "sim") {
                            stopRecord()
                        } else {
                            recordingTarget = "sim"
                            controller.startRecordingKey { code, _, _ ->
                                stopRecord()
                                applySelectedSpec(KeyActionSpec(actionType = KeyActionType.SIMULATE_KEY, targetKeyCodes = listOf(code)))
                            }
                        }
                    },
                    onCustomInputTextChange = { customInputText = it }
                )

                else -> StepConfirmAndSave(
                    candidate = candidate,
                    config = config,
                    controller = controller,
                    name = name,
                    sceneId = sceneId,
                    keyBehavior = keyBehavior,
                    actions = actions,
                    conditions = conditions,
                    priority = priority,
                    stopPropagation = stopPropagation,
                    customLongPressMs = customLongPressMs,
                    customDoublePressMs = customDoublePressMs,
                    showAdvanced = showAdvanced,
                    hardBlock = hardBlock,
                    confirmCheck = confirmCheck,
                    disableConflictsOnSave = disableConflictsOnSave,
                    testFeedback = testFeedback,
                    isNewRule = isNewRule,
                    onNameChange = { name = it },
                    onTestRule = {
                        controller.testRunRule(candidate)
                        testFeedback = "已试运行规则「${candidate.displayTitle()}」"
                    },
                    onToggleDisableConflicts = { disableConflictsOnSave = it },
                    onToggleAdvanced = { showAdvanced = !showAdvanced },
                    onJumpStep = { step ->
                        stopRecord()
                        currentStep = step
                    },
                    onAddExtraStep = {
                        actions = actions + KeyActionSpec(actionType = KeyActionType.DELAY, delayMs = 300L)
                        editingStepIndex = actions.lastIndex
                        currentStep = 1
                    },
                    onRemoveStep = { idx ->
                        if (actions.size > 1) {
                            actions = actions.filterIndexed { i, _ -> i != idx }
                            editingStepIndex = editingStepIndex.coerceIn(0, actions.lastIndex)
                        }
                    },
                    onEditStep = { idx ->
                        editingStepIndex = idx
                        currentStep = 1
                    },
                    onSceneChange = { sceneId = it },
                    onBehaviorChange = { keyBehavior = it },
                    onPriorityChange = { priority = it },
                    onStopPropagationChange = { stopPropagation = it },
                    onLongPressChange = { customLongPressMs = it },
                    onDoublePressChange = { customDoublePressMs = it },
                    onScopeModeChange = { conditions = conditions.copy(scopeMode = it) },
                    onRequestAuth = onRequestAuth,
                    onDeleteRule = if (!isNewRule && onDeleteRule != null) {
                        { onDeleteRule(initialRule.id) }
                    } else null
                )
            }
        }

        // 底部清晰操作栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            VisionGlassActionButton(
                label = if (currentStep == 0) "取消" else "上一步",
                style = VisionButtonStyle.Secondary,
                onClick = {
                    stopRecord()
                    if (currentStep == 0) onCancel()
                    else if (currentStep == 1 && selectedApp != null) selectedApp = null
                    else currentStep -= 1
                }
            )
            Spacer(Modifier.weight(1f))
            if (currentStep < 2) {
                val canAdvance = if (currentStep == 0) triggerReady && hardBlock == null else actions.isNotEmpty()
                QuestButton(
                    label = if (currentStep == 0) "下一步：选择操作" else "下一步：确认保存",
                    selected = true,
                    enabled = canAdvance,
                    size = QuestButtonSize.Regular,
                    onClick = {
                        stopRecord()
                        selectedApp = null
                        currentStep += 1
                    }
                )
            } else {
                QuestButton(
                    label = "保存映射",
                    selected = true,
                    enabled = triggerReady && actions.isNotEmpty() && hardBlock == null,
                    size = QuestButtonSize.Regular,
                    onClick = {
                        stopRecord()
                        val conflictsToDisable = if (disableConflictsOnSave) {
                            confirmCheck.conflictingRules.map { it.id }.toSet()
                        } else emptySet()
                        onSave(candidate, conflictsToDisable)
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepRecordKey(
    triggerKeys: List<Int>,
    triggerType: KeyTriggerType,
    keyBehavior: KeyBehaviorMode,
    isRecording: Boolean,
    hardBlock: String?,
    riskReasons: List<String>,
    onToggleRecord: () -> Unit,
    onClearKeys: () -> Unit,
    onPickQuickKey: (Int) -> Unit,
    onSelectTriggerType: (KeyTriggerType) -> Unit,
    onSelectBehavior: (KeyBehaviorMode) -> Unit
) {
    val basicGestures = listOf(
        KeyTriggerType.SHORT_PRESS,
        KeyTriggerType.DOUBLE_PRESS,
        KeyTriggerType.LONG_PRESS,
        KeyTriggerType.COMBO
    )
    var showQuickKeyGrid by remember { mutableStateOf(false) }

    VisionContentList {
        // 第一步最先选「怎么触发」（单按 / 双击 / 长按 / 组合键），再录制按键
        item(key = "step1_gesture") {
            VisionGroup("1. 选择触发方式") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val idx = basicGestures.indexOf(triggerType).coerceAtLeast(0)
                    QuestSegmentedControl(
                        labels = basicGestures.map { it.label },
                        selected = idx,
                        onSelect = { onSelectTriggerType(basicGestures[it]) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = when (triggerType) {
                            KeyTriggerType.SHORT_PRESS -> "轻按一次立即触发"
                            KeyTriggerType.DOUBLE_PRESS -> "连续快速按两次触发，不影响单按原功能"
                            KeyTriggerType.LONG_PRESS -> "按住约半秒触发，推荐用于音量键，不干扰单按调音量"
                            KeyTriggerType.COMBO -> "依次或同时按下 2 个按键即可录制组合键"
                            else -> "已使用高级手势「${triggerType.label}」"
                        },
                        color = VisionTokens.TextSecondary,
                        fontSize = 13.sp
                    )
                }
            }
        }

        // 第二块：录制按键
        item(key = "step1_record_card") {
            VisionGroup("2. 按下要映射的按键") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(SmoothRoundedCornerShape(18.dp))
                            .background(
                                if (isRecording) VisionTokens.Blue.copy(alpha = 0.22f)
                                else Color.White.copy(alpha = 0.06f)
                            )
                            .clickable(onClick = onToggleRecord)
                            .padding(vertical = 20.dp, horizontal = 18.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (isRecording) Icons.Rounded.FiberManualRecord else Icons.Rounded.Keyboard,
                                contentDescription = null,
                                tint = if (isRecording) VisionTokens.Red else VisionTokens.Blue,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                text = when {
                                    isRecording -> if (triggerType == KeyTriggerType.COMBO) comboRecordingLabel(triggerKeys) else "正在监听… 请按下任意实体键"
                                    triggerKeys.isEmpty() -> "点击开始录制实体按键"
                                    else -> "${triggerType.label} ${KeyCodeCatalog.formatTriggerKeys(triggerKeys)}"
                                },
                                color = VisionTokens.TextPrimary,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = when {
                                    isRecording && triggerType == KeyTriggerType.COMBO -> "两个不同的键会自动完成录制。R1 和 RB 是同一个键。"
                                    isRecording -> "支持头显音量键、手柄与蓝牙键盘；再次点击停止"
                                    triggerKeys.isEmpty() -> "按下头显音量键、手柄或键盘即可自动识别"
                                    else -> "点击可重新录制"
                                },
                                color = VisionTokens.TextSecondary,
                                fontSize = 12.5.sp
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        VisionGlassActionButton(
                            label = if (showQuickKeyGrid) "收起常用键" else "手动点选常用键",
                            style = VisionButtonStyle.Secondary,
                            onClick = { showQuickKeyGrid = !showQuickKeyGrid }
                        )
                        if (triggerKeys.isNotEmpty()) {
                            VisionGlassActionButton("清空按键", style = VisionButtonStyle.Secondary, onClick = onClearKeys)
                        }
                    }

                    if (showQuickKeyGrid) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            wizardQuickKeys.forEach { (code, label) ->
                                val selected = code in triggerKeys
                                QuestButton(
                                    label = label,
                                    selected = selected,
                                    size = QuestButtonSize.Small,
                                    onClick = { onPickQuickKey(code) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // 第三块：是否保留原按键功能（精简清晰）
        item(key = "step1_behavior") {
            VisionGroup("原按键行为") {
                VisionRow(
                    title = "替换原按键（推荐）",
                    subtitle = "仅命中时替换原功能，未命中时原按键照常生效",
                    icon = Icons.Rounded.CheckCircle,
                    iconTint = if (keyBehavior != KeyBehaviorMode.KEEP_ORIGINAL) VisionTokens.Blue else VisionTokens.TextTertiary,
                    showDivider = true,
                    onClick = { onSelectBehavior(KeyBehaviorMode.INTERCEPT_ON_MATCH) },
                    trailing = {
                        if (keyBehavior != KeyBehaviorMode.KEEP_ORIGINAL) {
                            Icon(Icons.Rounded.Check, null, tint = VisionTokens.Blue, modifier = Modifier.size(20.dp))
                        }
                    }
                )
                VisionRow(
                    title = "保留原按键同时触发",
                    subtitle = "执行映射的同时，系统原有按键功能照常生效",
                    icon = Icons.Rounded.TouchApp,
                    iconTint = if (keyBehavior == KeyBehaviorMode.KEEP_ORIGINAL) VisionTokens.Green else VisionTokens.TextTertiary,
                    onClick = { onSelectBehavior(KeyBehaviorMode.KEEP_ORIGINAL) },
                    trailing = {
                        if (keyBehavior == KeyBehaviorMode.KEEP_ORIGINAL) {
                            Icon(Icons.Rounded.Check, null, tint = VisionTokens.Green, modifier = Modifier.size(20.dp))
                        }
                    }
                )
            }
        }

        // 风险与不可绑定提示
        if (hardBlock != null || riskReasons.isNotEmpty()) {
            item(key = "step1_risk") {
                VisionGroup("安全提示") {
                    VisionRow(
                        icon = Icons.Rounded.Warning,
                        iconTint = if (hardBlock != null) VisionTokens.Red else VisionTokens.Amber,
                        title = if (hardBlock != null) "此按键受系统保护，无法映射" else "注意：该按键有系统原有用途",
                        subtitle = hardBlock ?: (riskReasons.joinToString("；") + "。建议使用「长按」或「双击」，随时可在主页一键暂停映射。")
                    )
                }
            }
        }
    }
}

@Composable
private fun StepPickAction(
    currentSpec: KeyActionSpec,
    category: ActionPickerCategory,
    searchQuery: String,
    showSearch: Boolean,
    installedApps: List<InstalledAppInfo>,
    selectedApp: InstalledAppInfo?,
    discoveredActions: List<DiscoveredAppAction>,
    discoveringApp: Boolean,
    appActionSearch: String,
    shizukuConnected: Boolean,
    isRecordingSimKey: Boolean,
    customInputText: String,
    testFeedback: String?,
    loadAppIcon: (String) -> ImageBitmap?,
    onCategoryChange: (ActionPickerCategory) -> Unit,
    onToggleSearch: () -> Unit,
    onSearchChange: (String) -> Unit,
    onOpenApp: (InstalledAppInfo) -> Unit,
    onCloseApp: () -> Unit,
    onAppActionSearchChange: (String) -> Unit,
    onRefreshAppActions: () -> Unit,
    onTestSpec: (KeyActionSpec) -> Unit,
    onSelectSpec: (KeyActionSpec) -> Unit,
    onToggleRecordSimKey: () -> Unit,
    onCustomInputTextChange: (String) -> Unit
) {
    // 若已点进某个应用，展示 Xposed Edge 风格「应用可执行操作」发现页
    if (selectedApp != null) {
        AppDiscoveredActionsView(
            app = selectedApp,
            appIcon = loadAppIcon(selectedApp.packageName),
            actions = discoveredActions,
            loading = discoveringApp,
            search = appActionSearch,
            shizukuConnected = shizukuConnected,
            onSearchChange = onAppActionSearchChange,
            onBack = onCloseApp,
            onRefresh = onRefreshAppActions,
            onTest = onTestSpec,
            onSelect = onSelectSpec
        )
        return
    }

    val q = searchQuery.trim()
    val searching = q.isNotBlank()

    VisionContentList {
        // 精简顶栏：左侧分类分段 + 右上角搜索图标按钮，点击才展开搜索框
        item(key = "step2_header") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (showSearch) {
                        QuestTextField(
                            value = searchQuery,
                            onValueChange = onSearchChange,
                            label = "搜索应用或功能",
                            placeholder = "输入控制中心、录屏、截图或应用名…",
                            shape = QuestTextFieldShape.Pill,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        QuestSegmentedControl(
                            labels = ActionPickerCategory.entries.map { it.label },
                            selected = ActionPickerCategory.entries.indexOf(category),
                            onSelect = { onCategoryChange(ActionPickerCategory.entries[it]) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    QuestSymbolButton(
                        onClick = onToggleSearch,
                        selected = showSearch,
                        size = QuestSymbolButtonSize.Regular,
                        contentDescription = if (showSearch) "关闭搜索" else "搜索应用或功能"
                    ) { tint ->
                        Icon(Icons.Rounded.Search, null, tint = tint, modifier = Modifier.size(19.dp))
                    }
                }
                if (testFeedback != null) {
                    Text(testFeedback, color = VisionTokens.Green, fontSize = 13.sp, modifier = Modifier.padding(start = 6.dp))
                }
            }
        }

        if (searching) {
            // 全局聚合搜索：OmniQuest 功能 + 常用/系统/媒体 + 已安装应用
            val matchedOmni = OmniFeatureRegistry.search(q)
            val matchedSystem = (wizardCommonActions + wizardSystemActions + wizardMediaActions)
                .distinctBy { it.title }
                .filter { it.title.contains(q, true) || it.subtitle.contains(q, true) || it.keywords.any { k -> k.contains(q, true) } }
            val matchedApps = installedApps.filter {
                it.label.contains(q, true) || it.packageName.contains(q, true)
            }.take(20)

            if (matchedOmni.isNotEmpty()) {
                item(key = "search_omni") {
                    VisionGroup("OmniQuest 功能 (${matchedOmni.size})") {
                        matchedOmni.forEachIndexed { idx, f ->
                            val spec = KeyActionSpec(actionType = KeyActionType.OMNI_FEATURE, textOrUrl = f.id, targetAppLabel = f.title)
                            ActionChoiceRow(
                                icon = f.icon,
                                title = f.title,
                                subtitle = f.subtitle,
                                badge = f.actionKind.badge,
                                showDivider = idx < matchedOmni.lastIndex,
                                onTest = { onTestSpec(spec) },
                                onSelect = { onSelectSpec(spec) }
                            )
                        }
                    }
                }
            }

            if (matchedApps.isNotEmpty()) {
                item(key = "search_apps") {
                    VisionGroup("已安装应用 · 点击查看可用操作 (${matchedApps.size})") {
                        matchedApps.forEachIndexed { idx, app ->
                            val icon = loadAppIcon(app.packageName)
                            VisionRow(
                                title = app.label,
                                subtitle = "点击自动发现快捷方式、应用内页面与操作",
                                leading = { AppIconBadge(icon) },
                                showDivider = idx < matchedApps.lastIndex,
                                onClick = { onOpenApp(app) },
                                trailing = { VisionChevronTrailing("选择操作") }
                            )
                        }
                    }
                }
            }

            if (matchedSystem.isNotEmpty()) {
                item(key = "search_sys") {
                    VisionGroup("系统与媒体操作 (${matchedSystem.size})") {
                        matchedSystem.forEachIndexed { idx, entry ->
                            ActionChoiceRow(
                                icon = entry.icon,
                                title = entry.title,
                                subtitle = entry.subtitle,
                                badge = entry.badge,
                                showDivider = idx < matchedSystem.lastIndex,
                                onTest = { onTestSpec(entry.spec) },
                                onSelect = { onSelectSpec(entry.spec) }
                            )
                        }
                    }
                }
            }

            if (matchedOmni.isEmpty() && matchedApps.isEmpty() && matchedSystem.isEmpty()) {
                item(key = "search_empty") {
                    VisionGroup {
                        VisionRow(title = "未找到「$q」相关操作", subtitle = "试试搜索应用名称，或清空关键词按分类浏览")
                    }
                }
            }
        } else {
            when (category) {
                ActionPickerCategory.COMMON -> item(key = "cat_common") {
                    VisionGroup("常用快捷操作") {
                        wizardCommonActions.forEachIndexed { idx, entry ->
                            ActionChoiceRow(
                                icon = entry.icon,
                                title = entry.title,
                                subtitle = entry.subtitle,
                                badge = entry.badge,
                                showDivider = idx < wizardCommonActions.lastIndex,
                                onTest = { onTestSpec(entry.spec) },
                                onSelect = { onSelectSpec(entry.spec) }
                            )
                        }
                    }
                }

                ActionPickerCategory.APPS -> item(key = "cat_apps") {
                    VisionGroup("点击任意应用查看可用操作 (${installedApps.size})") {
                        if (installedApps.isEmpty()) {
                            VisionRow(title = "正在读取已安装应用…", subtitle = "稍候即可选择任意应用及其快捷方式")
                        } else {
                            val sorted = installedApps.sortedBy { it.label.lowercase() }
                            sorted.forEachIndexed { idx, app ->
                                val icon = loadAppIcon(app.packageName)
                                VisionRow(
                                    title = app.label,
                                    subtitle = if (shizukuConnected) "支持快捷方式、应用内页面、Deep Link 与关闭" else "支持打开应用与公开页面（连接 Shizuku 可发现更多）",
                                    leading = { AppIconBadge(icon) },
                                    showDivider = idx < sorted.lastIndex,
                                    onClick = { onOpenApp(app) },
                                    trailing = { VisionChevronTrailing("查看操作") }
                                )
                            }
                        }
                    }
                }

                ActionPickerCategory.OMNIQUEST -> {
                    OmniFeatureGroup.entries.forEach { group ->
                        val items = OmniFeatureRegistry.features.filter { it.group == group }
                        item(key = "cat_omni_${group.name}") {
                            VisionGroup(group.label) {
                                items.forEachIndexed { idx, f ->
                                    val spec = KeyActionSpec(
                                        actionType = KeyActionType.OMNI_FEATURE,
                                        textOrUrl = f.id,
                                        targetAppLabel = f.title
                                    )
                                    ActionChoiceRow(
                                        icon = f.icon,
                                        title = f.title,
                                        subtitle = f.subtitle + if (f.requiresPrivilegedShell && !shizukuConnected) "（需 Shizuku / ADB）" else "",
                                        badge = f.actionKind.badge,
                                        showDivider = idx < items.lastIndex,
                                        onTest = { onTestSpec(spec) },
                                        onSelect = { onSelectSpec(spec) }
                                    )
                                }
                            }
                        }
                    }
                }

                ActionPickerCategory.SYSTEM -> item(key = "cat_system") {
                    VisionGroup("系统操作") {
                        wizardSystemActions.forEachIndexed { idx, entry ->
                            ActionChoiceRow(
                                icon = entry.icon,
                                title = entry.title,
                                subtitle = entry.subtitle,
                                showDivider = idx < wizardSystemActions.lastIndex,
                                onTest = { onTestSpec(entry.spec) },
                                onSelect = { onSelectSpec(entry.spec) }
                            )
                        }
                    }
                }

                ActionPickerCategory.MEDIA -> item(key = "cat_media") {
                    VisionGroup("媒体与音量控制") {
                        wizardMediaActions.forEachIndexed { idx, entry ->
                            ActionChoiceRow(
                                icon = entry.icon,
                                title = entry.title,
                                subtitle = entry.subtitle,
                                showDivider = idx < wizardMediaActions.lastIndex,
                                onTest = { onTestSpec(entry.spec) },
                                onSelect = { onSelectSpec(entry.spec) }
                            )
                        }
                    }
                }

                ActionPickerCategory.INPUT -> item(key = "cat_input") {
                    VisionGroup("模拟按键与输入（需 Shizuku / ADB）") {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            VisionGlassActionButton(
                                label = if (isRecordingSimKey) "正在监听… 按下要模拟的按键" else "录制要模拟的目标按键",
                                style = if (isRecordingSimKey) VisionButtonStyle.Primary else VisionButtonStyle.Secondary,
                                icon = Icons.Rounded.Keyboard,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = onToggleRecordSimKey
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(
                                    KeyEvent.KEYCODE_BACK to "返回键",
                                    KeyEvent.KEYCODE_ENTER to "确认 Enter",
                                    KeyEvent.KEYCODE_SPACE to "空格 Space",
                                    KeyEvent.KEYCODE_DPAD_UP to "方向上",
                                    KeyEvent.KEYCODE_DPAD_DOWN to "方向下",
                                    KeyEvent.KEYCODE_PAGE_UP to "上一页",
                                    KeyEvent.KEYCODE_PAGE_DOWN to "下一页",
                                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to "播放/暂停"
                                ).forEach { (code, label) ->
                                    QuestButton(
                                        label = label,
                                        size = QuestButtonSize.Small,
                                        onClick = { onSelectSpec(KeyActionSpec(actionType = KeyActionType.SIMULATE_KEY, targetKeyCodes = listOf(code))) }
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                QuestTextField(
                                    value = customInputText,
                                    onValueChange = onCustomInputTextChange,
                                    label = "输入固定文本",
                                    placeholder = "按下后自动输入这段文字",
                                    shape = QuestTextFieldShape.Pill,
                                    modifier = Modifier.weight(1f)
                                )
                                QuestButton(
                                    label = "选用",
                                    enabled = customInputText.isNotBlank(),
                                    size = QuestButtonSize.Small,
                                    onClick = {
                                        onSelectSpec(KeyActionSpec(actionType = KeyActionType.INPUT_TEXT, textOrUrl = customInputText.trim()))
                                    }
                                )
                            }
                        }
                        ActionChoiceRow(
                            icon = Icons.Rounded.Keyboard,
                            title = "粘贴剪贴板内容",
                            subtitle = "将当前剪贴板文字输入到焦点框中",
                            showDivider = false,
                            onTest = { onTestSpec(KeyActionSpec(actionType = KeyActionType.PASTE_CLIPBOARD)) },
                            onSelect = { onSelectSpec(KeyActionSpec(actionType = KeyActionType.PASTE_CLIPBOARD)) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppDiscoveredActionsView(
    app: InstalledAppInfo,
    appIcon: ImageBitmap?,
    actions: List<DiscoveredAppAction>,
    loading: Boolean,
    search: String,
    shizukuConnected: Boolean,
    onSearchChange: (String) -> Unit,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onTest: (KeyActionSpec) -> Unit,
    onSelect: (KeyActionSpec) -> Unit
) {
    val q = search.trim()
    val filtered = remember(actions, q) {
        if (q.isBlank()) actions
        else actions.filter { it.title.contains(q, true) || it.subtitle.contains(q, true) || it.kind.sectionTitle.contains(q, true) }
    }

    VisionContentList {
        item(key = "app_header") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                VisionGroup {
                    VisionRow(
                        title = app.label,
                        subtitle = if (loading) "正在扫描应用快捷方式与公开页面…" else "已自动发现 ${actions.size} 个可执行操作",
                        leading = { AppIconBadge(appIcon) },
                        trailing = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                QuestSymbolButton(
                                    onClick = onRefresh,
                                    size = QuestSymbolButtonSize.Small,
                                    contentDescription = "重新扫描"
                                ) { tint ->
                                    Icon(Icons.Rounded.Refresh, null, tint = tint, modifier = Modifier.size(16.dp))
                                }
                                VisionGlassActionButton("返回应用列表", onClick = onBack)
                            }
                        }
                    )
                }
                QuestTextField(
                    value = search,
                    onValueChange = onSearchChange,
                    label = "筛选「${app.label}」的操作",
                    placeholder = "按名称、快捷方式或页面名搜索",
                    shape = QuestTextFieldShape.Pill,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        if (!loading) {
            DiscoveredActionKind.entries.forEach { kind ->
                val groupItems = filtered.filter { it.kind == kind }
                if (groupItems.isNotEmpty()) {
                    item(key = "app_kind_${kind.name}") {
                        VisionGroup("${kind.sectionTitle} (${groupItems.size})") {
                            groupItems.forEachIndexed { idx, item ->
                                ActionChoiceRow(
                                    icon = Icons.Rounded.Apps,
                                    title = item.title,
                                    subtitle = item.subtitle + if (item.requiresPrivilegedShell && !shizukuConnected) " · 需 Shizuku/ADB" else "",
                                    badge = kind.badge,
                                    showDivider = idx < groupItems.lastIndex,
                                    onTest = { onTest(item.spec) },
                                    onSelect = { onSelect(item.spec) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StepConfirmAndSave(
    candidate: KeyMappingRule,
    config: KeyMapperConfig,
    controller: KeyMapperController,
    name: String,
    sceneId: String,
    keyBehavior: KeyBehaviorMode,
    actions: List<KeyActionSpec>,
    conditions: RuleConditions,
    priority: Int,
    stopPropagation: Boolean,
    customLongPressMs: Long,
    customDoublePressMs: Long,
    showAdvanced: Boolean,
    hardBlock: String?,
    confirmCheck: KeyProtection.ConfirmationCheck,
    disableConflictsOnSave: Boolean,
    testFeedback: String?,
    isNewRule: Boolean,
    onNameChange: (String) -> Unit,
    onTestRule: () -> Unit,
    onToggleDisableConflicts: (Boolean) -> Unit,
    onToggleAdvanced: () -> Unit,
    onJumpStep: (Int) -> Unit,
    onAddExtraStep: () -> Unit,
    onRemoveStep: (Int) -> Unit,
    onEditStep: (Int) -> Unit,
    onSceneChange: (String) -> Unit,
    onBehaviorChange: (KeyBehaviorMode) -> Unit,
    onPriorityChange: (Int) -> Unit,
    onStopPropagationChange: (Boolean) -> Unit,
    onLongPressChange: (Long) -> Unit,
    onDoublePressChange: (Long) -> Unit,
    onScopeModeChange: (KeyScopeMode) -> Unit,
    onRequestAuth: () -> Unit,
    onDeleteRule: (() -> Unit)?
) {
    val firstActionCap = actions.firstOrNull()?.let { controller.inspectActionCapability(it.actionType) } ?: ActionCapabilityStatus.AVAILABLE

    VisionContentList {
        // 自然语言总结卡片
        item(key = "step3_summary") {
            VisionGroup("映射预览") {
                VisionRow(
                    icon = Icons.Rounded.Gamepad,
                    iconTint = VisionTokens.Blue,
                    title = "当「${candidate.triggerType.label} ${KeyCodeCatalog.formatTriggerKeys(candidate.triggerKeyCodes)}」时",
                    subtitle = "执行：${candidate.primaryActionSummary()}",
                    showDivider = true,
                    trailing = {
                        VisionGlassActionButton(
                            label = "试运行",
                            icon = Icons.Rounded.PlayArrow,
                            style = VisionButtonStyle.Primary,
                            onClick = onTestRule
                        )
                    }
                )
                VisionRow(
                    title = "对原按键的影响",
                    subtitle = when (keyBehavior) {
                        KeyBehaviorMode.KEEP_ORIGINAL -> "保留原按键功能（执行映射的同时，原功能照常生效）"
                        KeyBehaviorMode.INTERCEPT_ON_MATCH -> "命中时替换原按键（未命中此规则时，原按键照常生效）"
                        KeyBehaviorMode.INTERCEPT_ALWAYS -> "完全拦截原按键（系统不再收到此按键）"
                    },
                    showDivider = true,
                    onClick = { onJumpStep(0) },
                    trailing = { VisionChevronTrailing("修改按键") }
                )
                VisionRow(
                    title = "权限与可用状态",
                    subtitle = testFeedback ?: when (firstActionCap) {
                        ActionCapabilityStatus.AVAILABLE -> "当前设备可直接运行，无需额外授权"
                        ActionCapabilityStatus.NEEDS_PERMISSION -> "需要授权：${actions.firstOrNull()?.actionType?.requiredPermissionHint.orEmpty()}"
                        ActionCapabilityStatus.UNSUPPORTED -> "当前设备不支持此操作"
                    },
                    trailing = {
                        if (firstActionCap == ActionCapabilityStatus.NEEDS_PERMISSION) {
                            VisionGlassActionButton("去授权", onClick = onRequestAuth)
                        } else {
                            VisionStatusBadge(firstActionCap.label, if (firstActionCap == ActionCapabilityStatus.AVAILABLE) VisionTokens.Green else VisionTokens.Red)
                        }
                    }
                )
            }
        }

        // 冲突检测提示
        if (confirmCheck.conflictingRules.isNotEmpty() || hardBlock != null) {
            item(key = "step3_conflict") {
                VisionGroup("冲突与安全检查") {
                    if (hardBlock != null) {
                        VisionRow(
                            icon = Icons.Rounded.Warning,
                            iconTint = VisionTokens.Red,
                            title = "无法保存",
                            subtitle = hardBlock
                        )
                    } else {
                        VisionRow(
                            icon = Icons.Rounded.Warning,
                            iconTint = VisionTokens.Amber,
                            title = "检测到 ${confirmCheck.conflictingRules.size} 条同按键规则",
                            subtitle = confirmCheck.conflictingRules.joinToString("、") { it.displayTitle() },
                            showDivider = true
                        )
                        VisionToggleRow(
                            title = "保存时自动停用冲突规则",
                            subtitle = "避免按一次键同时触发多条规则",
                            checked = disableConflictsOnSave,
                            onCheckedChange = onToggleDisableConflicts
                        )
                    }
                }
            }
        }

        // 可选自定义名称
        item(key = "step3_name") {
            VisionGroup("规则名称（可选）") {
                Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp)) {
                    QuestTextField(
                        value = name,
                        onValueChange = onNameChange,
                        label = "留空将自动按按键和动作命名",
                        placeholder = candidate.displayTitle(),
                        shape = QuestTextFieldShape.Pill,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // 高级设置折叠区（默认折叠，不干扰普通用户）
        item(key = "step3_advanced_toggle") {
            VisionGroup {
                VisionRow(
                    icon = Icons.Rounded.Settings,
                    iconTint = VisionTokens.TextSecondary,
                    title = "高级设置",
                    subtitle = "多步骤动作、场景、应用范围、拦截策略、长按时长与优先级",
                    onClick = onToggleAdvanced,
                    trailing = {
                        Icon(
                            imageVector = if (showAdvanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = VisionTokens.TextSecondary
                        )
                    }
                )
                if (showAdvanced) {
                    // 多步骤动作
                    actions.forEachIndexed { idx, step ->
                        VisionRow(
                            title = "步骤 ${idx + 1}：${step.summary()}",
                            subtitle = "点击更换此步骤操作",
                            showDivider = true,
                            onClick = { onEditStep(idx) },
                            trailing = {
                                if (actions.size > 1) {
                                    QuestSymbolButton(
                                        onClick = { onRemoveStep(idx) },
                                        size = QuestSymbolButtonSize.Small,
                                        contentDescription = "移除步骤"
                                    ) { tint ->
                                        Icon(Icons.Rounded.Delete, null, tint = tint, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        )
                    }
                    VisionRow(
                        icon = Icons.Rounded.Add,
                        iconTint = VisionTokens.Blue,
                        title = "添加下一步动作（多步骤组合）",
                        showDivider = true,
                        onClick = onAddExtraStep
                    )

                    // 所属场景
                    val sceneLabels = config.scenes.map { it.name }
                    val sceneIdx = config.scenes.indexOfFirst { it.id == sceneId }.coerceAtLeast(0)
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("所属场景", color = VisionTokens.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        QuestSegmentedControl(
                            labels = sceneLabels,
                            selected = sceneIdx,
                            onSelect = { onSceneChange(config.scenes[it].id) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    // 拦截策略
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("拦截策略", color = VisionTokens.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        QuestSegmentedControl(
                            labels = KeyBehaviorMode.entries.map { it.label },
                            selected = KeyBehaviorMode.entries.indexOf(keyBehavior),
                            onSelect = { onBehaviorChange(KeyBehaviorMode.entries[it]) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    // 生效范围
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("应用生效范围", color = VisionTokens.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        val simpleScopes = listOf(KeyScopeMode.GLOBAL, KeyScopeMode.OMNIQUEST_ONLY)
                        val scopeIdx = simpleScopes.indexOf(conditions.scopeMode).coerceAtLeast(0)
                        QuestSegmentedControl(
                            labels = listOf("全部应用", "仅 OmniQuest 内"),
                            selected = scopeIdx,
                            onSelect = { onScopeModeChange(simpleScopes[it]) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    VisionSliderTableRow(
                        title = "长按判定时长",
                        valueLabel = "${customLongPressMs}ms",
                        value = customLongPressMs.toFloat(),
                        valueRange = 200f..1200f,
                        onValueChange = { onLongPressChange((it / 50f).roundToLong() * 50L) },
                        showDivider = true
                    )
                    VisionSliderTableRow(
                        title = "双击间隔窗口",
                        valueLabel = "${customDoublePressMs}ms",
                        value = customDoublePressMs.toFloat(),
                        valueRange = 150f..600f,
                        onValueChange = { onDoublePressChange((it / 25f).roundToLong() * 25L) },
                        showDivider = true
                    )
                    VisionSliderTableRow(
                        title = "规则优先级",
                        valueLabel = "$priority",
                        value = priority.toFloat(),
                        valueRange = 1f..100f,
                        onValueChange = { onPriorityChange(it.roundToInt()) },
                        showDivider = true
                    )
                    VisionToggleRow(
                        title = "命中后阻断后续规则",
                        subtitle = "防止同按键下低优先级规则被重复执行",
                        checked = stopPropagation,
                        onCheckedChange = onStopPropagationChange
                    )
                }
            }
        }

        if (onDeleteRule != null) {
            item(key = "step3_delete") {
                VisionGlassActionButton(
                    label = "删除此映射规则",
                    style = VisionButtonStyle.Destructive,
                    icon = Icons.Rounded.Delete,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onDeleteRule
                )
            }
        }
    }
}

@Composable
private fun ActionChoiceRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    badge: String? = null,
    showDivider: Boolean = true,
    onTest: () -> Unit,
    onSelect: () -> Unit
) {
    VisionRow(
        icon = icon,
        iconTint = VisionTokens.Blue,
        title = title,
        subtitle = subtitle,
        showDivider = showDivider,
        onClick = onSelect,
        trailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!badge.isNullOrBlank()) {
                    VisionStatusBadge(badge, VisionTokens.Blue)
                }
                QuestSymbolButton(
                    onClick = onTest,
                    size = QuestSymbolButtonSize.Small,
                    contentDescription = "试运行 $title"
                ) { tint ->
                    Icon(Icons.Rounded.PlayArrow, null, tint = tint, modifier = Modifier.size(16.dp))
                }
            }
        }
    )
}

@Composable
private fun AppIconBadge(icon: ImageBitmap?) {
    if (icon != null) {
        Image(
            bitmap = icon,
            contentDescription = null,
            modifier = Modifier
                .size(34.dp)
                .clip(SmoothRoundedCornerShape(9.dp))
        )
    } else {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(SmoothRoundedCornerShape(9.dp))
                .background(VisionTokens.Blue.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Apps, null, tint = VisionTokens.Blue, modifier = Modifier.size(18.dp))
        }
    }
}
