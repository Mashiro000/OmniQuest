package com.omniquest.app.keymapper

import kotlinx.serialization.Serializable
import java.util.UUID

/** 触发手势类型。 */
@Serializable
enum class KeyTriggerType(val label: String, val shortLabel: String) {
    SHORT_PRESS("单按", "单按"),
    DOUBLE_PRESS("双击", "双击"),
    MULTI_PRESS("多击", "多击"),
    LONG_PRESS("长按", "长按"),
    HOLD_REPEAT("按住重复", "连发"),
    KEY_UP("松开", "松开"),
    COMBO("组合键", "组合"),
    SEQUENCE("按键序列", "序列")
}

/** 按键拦截行为策略。 */
@Serializable
enum class KeyBehaviorMode(val label: String, val description: String) {
    KEEP_ORIGINAL("保留原键", "执行映射动作的同时透传原始按键给系统"),
    INTERCEPT_ALWAYS("拦截原键", "拦截按键事件，不触发系统原有功能"),
    INTERCEPT_ON_MATCH("命中时拦截", "仅在规则命中时拦截，未命中自动回放原按键")
}

/** 动作大类（1.3 动作选择）。 */
@Serializable
enum class ActionCategory(val label: String) {
    SYSTEM("系统"),
    APP("应用"),
    MEDIA("媒体"),
    DEVICE("设备"),
    INPUT("输入"),
    AUTOMATION("自动化")
}

/** 设备能力与权限可用状态。 */
enum class ActionCapabilityStatus(val label: String) {
    AVAILABLE("可用"),
    NEEDS_PERMISSION("需授权"),
    UNSUPPORTED("当前设备不支持")
}

/** 映射动作类型。 */
@Serializable
enum class KeyActionType(
    val label: String,
    val category: ActionCategory,
    val requiredPermissionHint: String = "无障碍服务"
) {
    OPEN_HOME("打开 OmniQuest 主屏幕", ActionCategory.AUTOMATION, "基础能力"),
    OPEN_LINK("打开 OmniLink", ActionCategory.AUTOMATION, "基础能力"),
    OPEN_BOOST("打开 OmniBoost", ActionCategory.AUTOMATION, "基础能力"),
    OPEN_GUARD("打开后台守护", ActionCategory.AUTOMATION, "基础能力"),
    OPEN_CLEANER("打开空间清理", ActionCategory.AUTOMATION, "基础能力"),
    OPEN_SPACE_LENS("打开空间透镜", ActionCategory.AUTOMATION, "基础能力"),
    CLEAN_BACKGROUND("一键清理后台", ActionCategory.AUTOMATION, "Shizuku / 无障碍"),
    OPEN_TOOL("打开指定工具", ActionCategory.AUTOMATION, "基础能力"),
    OPEN_SETTINGS("打开设置中心", ActionCategory.AUTOMATION, "基础能力"),
    STOP_CAST("停止当前投屏", ActionCategory.AUTOMATION, "基础能力"),
    START_MONITOR("开启性能监控 HUD", ActionCategory.AUTOMATION, "基础能力"),
    STOP_MONITOR("关闭性能监控 HUD", ActionCategory.AUTOMATION, "基础能力"),
    SWITCH_SCENE("切换配置", ActionCategory.AUTOMATION, "基础能力"),
    APP_SHORTCUT("启动应用快捷方式", ActionCategory.APP, "快捷方式宿主权限"),
    ACTIVITY_INTENT("打开公开 Intent", ActionCategory.AUTOMATION, "基础能力"),

    // 系统
    GLOBAL_BACK("返回", ActionCategory.SYSTEM, "无障碍服务"),
    GLOBAL_HOME("主页", ActionCategory.SYSTEM, "无障碍服务"),
    GLOBAL_RECENTS("最近任务", ActionCategory.SYSTEM, "无障碍服务"),
    GLOBAL_NOTIFICATIONS("通知栏", ActionCategory.SYSTEM, "无障碍服务"),
    GLOBAL_QUICK_SETTINGS("快捷设置", ActionCategory.SYSTEM, "无障碍服务"),

    // 应用
    LAUNCH_APP("打开应用", ActionCategory.APP, "基础能力"),
    LAUNCH_ACTIVITY("打开应用页面", ActionCategory.APP, "基础能力"),
    STOP_APP("关闭应用", ActionCategory.APP, "Shizuku"),
    OPEN_URL("打开链接 / 快捷方式", ActionCategory.APP, "基础能力"),
    OMNI_FEATURE("OmniQuest 功能", ActionCategory.AUTOMATION, "基础能力"),

    // 媒体
    MEDIA_PLAY_PAUSE("播放 / 暂停", ActionCategory.MEDIA, "基础能力"),
    MEDIA_PREVIOUS("上一首", ActionCategory.MEDIA, "基础能力"),
    MEDIA_NEXT("下一首", ActionCategory.MEDIA, "基础能力"),
    VOLUME_UP("增大音量", ActionCategory.MEDIA, "基础能力"),
    VOLUME_DOWN("减小音量", ActionCategory.MEDIA, "基础能力"),
    VOLUME_MUTE_TOGGLE("静音切换", ActionCategory.MEDIA, "基础能力"),
    TOGGLE_VOLUME_PANEL("切换独立音量面板", ActionCategory.MEDIA, "基础能力"),

    // 设备
    TOGGLE_FLASHLIGHT("手电筒", ActionCategory.DEVICE, "闪光灯硬件"),
    ADJUST_BRIGHTNESS("亮度调节", ActionCategory.DEVICE, "修改系统设置 / Shizuku"),
    TOGGLE_ROTATION("自动旋转切换", ActionCategory.DEVICE, "修改系统设置 / Shizuku"),
    LOCK_SCREEN("锁屏", ActionCategory.DEVICE, "无障碍服务"),
    TAKE_SCREENSHOT("截图", ActionCategory.DEVICE, "无障碍服务 / Shizuku"),
    TOGGLE_HUD("切换性能悬浮窗 HUD", ActionCategory.DEVICE, "悬浮窗权限"),

    // 输入
    SIMULATE_KEY("发送按键 / 组合键", ActionCategory.INPUT, "Shizuku"),
    INPUT_TEXT("输入文本", ActionCategory.INPUT, "Shizuku"),
    PASTE_CLIPBOARD("粘贴剪贴板", ActionCategory.INPUT, "Shizuku"),

    // 自动化
    DELAY("延时等待", ActionCategory.AUTOMATION, "基础能力"),
    RUN_MACRO("调用宏", ActionCategory.AUTOMATION, "基础能力"),
    OPEN_ACTION_MENU("打开快捷面板", ActionCategory.AUTOMATION, "基础能力"),
    SEND_INTENT("发送 Intent 广播", ActionCategory.AUTOMATION, "Shizuku / 基础能力"),
    SHELL_COMMAND("执行 Shell 命令", ActionCategory.AUTOMATION, "Shizuku"),
    BLOCK_KEY("屏蔽原按键（无操作）", ActionCategory.AUTOMATION, "无障碍服务"),
    UNAVAILABLE("未知动作", ActionCategory.AUTOMATION, "目标不可用")
}

/** 单步执行动作配置（支持规则动作列表、我的动作库、宏步骤、动作菜单复用）。 */
@Serializable
data class KeyActionSpec(
    val id: String = UUID.randomUUID().toString(),
    val actionType: KeyActionType = KeyActionType.GLOBAL_BACK,
    val targetKeyCodes: List<Int> = emptyList(),
    val targetPackage: String = "",
    val targetAppLabel: String = "",
    val textOrUrl: String = "",
    val shellCommand: String = "",
    val intentAction: String = "",
    val delayMs: Long = 300L,
    val brightnessDelta: Int = 25,
    val macroId: String = "",
    val menuId: String = "",
    val continueOnError: Boolean = true,
    val sceneTargetId: String = "",
    val intentExtras: String = "",
    val shortcutId: String = "",
    val unknownActionId: String = ""
) {
    fun summary(): String = when (actionType) {
        KeyActionType.OMNI_FEATURE -> OmniFeatureRegistry.findById(textOrUrl)?.title
            ?: targetAppLabel.ifBlank { textOrUrl.ifBlank { "OmniQuest 功能" } }
        KeyActionType.OPEN_TOOL -> OmniFeatureRegistry.findById("tool_$textOrUrl")?.title
            ?: if (textOrUrl == "controlcenter") "打开控制中心" else "打开工具 · $textOrUrl"
        KeyActionType.SIMULATE_KEY -> "发送 ${KeyCodeCatalog.formatTriggerKeys(targetKeyCodes)}"
        KeyActionType.LAUNCH_APP -> "打开 ${targetAppLabel.ifBlank { targetPackage.ifBlank { "未选应用" } }}"
        KeyActionType.LAUNCH_ACTIVITY -> targetAppLabel.ifBlank { "打开 ${textOrUrl.substringAfterLast('.').ifBlank { targetPackage }}" }
        KeyActionType.STOP_APP -> "关闭 ${targetAppLabel.ifBlank { targetPackage.ifBlank { "未选应用" } }}"
        KeyActionType.APP_SHORTCUT -> targetAppLabel.ifBlank { "快捷方式 · ${shortcutId.ifBlank { targetPackage }}" }
        KeyActionType.ACTIVITY_INTENT -> targetAppLabel.ifBlank { "打开 ${textOrUrl.take(24).ifBlank { intentAction.take(24) }}" }
        KeyActionType.OPEN_URL -> "打开链接 ${textOrUrl.take(24).ifBlank { "未填写" }}"
        KeyActionType.INPUT_TEXT -> "输入文本「${textOrUrl.take(18)}」"
        KeyActionType.DELAY -> "延时 ${delayMs}ms"
        KeyActionType.RUN_MACRO -> "调用宏"
        KeyActionType.OPEN_ACTION_MENU -> "打开快捷面板"
        KeyActionType.SEND_INTENT -> "Intent ${intentAction.take(24).ifBlank { "未填写" }}"
        KeyActionType.SHELL_COMMAND -> "Shell: ${shellCommand.take(22).ifBlank { "未填写" }}"
        KeyActionType.ADJUST_BRIGHTNESS -> if (brightnessDelta >= 0) "亮度 +${brightnessDelta}" else "亮度 ${brightnessDelta}"
        KeyActionType.UNAVAILABLE -> "未知动作 · $unknownActionId"
        else -> actionType.label
    }
}

/** 生效条件匹配模式。 */
@Serializable
enum class ConditionMatchMode(val label: String) {
    ALL("全部满足"),
    ANY("任一满足")
}

/** 全局应用过滤模式。 */
@Serializable
enum class GlobalAppFilterMode(val label: String) {
    ALL("全部应用"),
    BLACKLIST("黑名单"),
    WHITELIST("白名单")
}

/** 规则生效范围。 */
@Serializable
enum class KeyScopeMode(val label: String) {
    GLOBAL("不限应用"),
    ONLY_APPS("白名单（仅所选应用）"),
    EXCLUDE_APPS("黑名单（排除所选应用）"),
    OMNIQUEST_ONLY("仅 OmniQuest")
}

@Serializable
enum class ScreenCondition(val label: String) {
    ANY("不限"),
    SCREEN_ON("仅亮屏"),
    SCREEN_OFF("仅息屏")
}

@Serializable
enum class LockCondition(val label: String) {
    ANY("不限"),
    UNLOCKED("仅解锁"),
    LOCKED("仅锁屏")
}

@Serializable
enum class OrientationCondition(val label: String) {
    ANY("不限"),
    LANDSCAPE("仅横屏"),
    PORTRAIT("仅竖屏")
}

@Serializable
enum class ChargingCondition(val label: String) {
    ANY("不限"),
    CHARGING("仅充电中"),
    NOT_CHARGING("仅未充电")
}

/** 规则生效条件集合（1.2 生效条件）。 */
@Serializable
data class RuleConditions(
    val matchMode: ConditionMatchMode = ConditionMatchMode.ALL,
    val scopeMode: KeyScopeMode = KeyScopeMode.GLOBAL,
    val scopePackages: List<String> = emptyList(),
    val includeSystemHome: Boolean = true,
    val inputDeviceIds: List<String> = emptyList(),
    val screenState: ScreenCondition = ScreenCondition.ANY,
    val lockState: LockCondition = LockCondition.ANY,
    val orientation: OrientationCondition = OrientationCondition.ANY,
    val chargingState: ChargingCondition = ChargingCondition.ANY,
    val timeWindowEnabled: Boolean = false,
    val timeStartHour: Int = 8,
    val timeEndHour: Int = 23
) {
    fun summary(): String {
        val parts = mutableListOf<String>()
        when (scopeMode) {
            KeyScopeMode.GLOBAL -> Unit
            KeyScopeMode.ONLY_APPS -> parts += "仅 ${scopePackages.size} 个应用"
            KeyScopeMode.EXCLUDE_APPS -> parts += "排除 ${scopePackages.size} 个应用"
            KeyScopeMode.OMNIQUEST_ONLY -> parts += scopeMode.label
        }
        if (inputDeviceIds.isNotEmpty()) parts += "指定 ${inputDeviceIds.size} 台设备"
        if (screenState != ScreenCondition.ANY) parts += screenState.label
        if (lockState != LockCondition.ANY) parts += lockState.label
        if (orientation != OrientationCondition.ANY) parts += orientation.label
        if (chargingState != ChargingCondition.ANY) parts += chargingState.label
        if (timeWindowEnabled) parts += "${timeStartHour}:00-${timeEndHour}:00"
        return if (parts.isEmpty()) "全局无条件" else parts.joinToString(" · ")
    }
}

/** 单条按键映射规则（1.1 & 1.2）。 */
@Serializable
data class KeyMappingRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val note: String = "",
    val group: String = "默认分组",
    val sceneId: String = SCENE_GLOBAL_ID,
    val enabled: Boolean = true,
    val triggerKeyCodes: List<Int> = emptyList(),
    val triggerType: KeyTriggerType = KeyTriggerType.SHORT_PRESS,
    val multiPressCount: Int = 3,
    val repeatIntervalMs: Long = 160L,
    val actions: List<KeyActionSpec> = listOf(KeyActionSpec(actionType = KeyActionType.GLOBAL_BACK)),
    val releaseActions: List<KeyActionSpec> = emptyList(),
    val conditions: RuleConditions = RuleConditions(),
    val keyBehavior: KeyBehaviorMode = KeyBehaviorMode.INTERCEPT_ON_MATCH,
    val customLongPressMs: Long? = null,
    val customDoublePressMs: Long? = null,
    val priority: Int = 50,
    val stopPropagation: Boolean = true,
    val forceEnabled: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis()
) {
    fun displayTitle(): String {
        if (name.isNotBlank()) return name
        val keys = KeyCodeCatalog.formatTriggerKeys(triggerKeyCodes)
        val act = primaryActionSummary()
        return "${triggerType.shortLabel} $keys → $act"
    }

    fun primaryActionSummary(): String {
        if (actions.isEmpty()) return "无动作"
        val first = actions.first().summary()
        return if (actions.size == 1) first else "$first 等 ${actions.size} 步"
    }

    companion object {
        const val SCENE_GLOBAL_ID = "global"
    }
}

/** 场景与全局规则的合并策略（2.2 场景详情）。 */
@Serializable
enum class SceneMergeMode(val label: String, val description: String) {
    OVERLAY_GLOBAL("叠加到全局", "场景规则与全局规则同时生效，按优先级排序"),
    OVERRIDE_CONFLICTS("覆盖冲突全局规则", "同触发键时优先执行场景规则，屏蔽全局冲突规则"),
    EXCLUSIVE("仅本场景生效", "切换至此场景时暂停全局规则，仅运行场景内规则")
}

/** 场景定义（2. 场景）。 */
@Serializable
data class KeyScene(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String = "",
    val mergeMode: SceneMergeMode = SceneMergeMode.OVERRIDE_CONFLICTS,
    val priority: Int = 50,
    val autoForegroundPackages: List<String> = emptyList(),
    val autoDeviceIds: List<String> = emptyList(),
    val autoTimeEnabled: Boolean = false,
    val autoStartHour: Int = 9,
    val autoEndHour: Int = 22,
    val isBuiltIn: Boolean = false,
    val enabled: Boolean = true,
    val holdLayerKeyCode: Int? = null
)

/** 动作库：我的动作（3.1）。 */
@Serializable
data class SavedActionItem(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val favorite: Boolean = false,
    val action: KeyActionSpec,
    val updatedAtMs: Long = System.currentTimeMillis()
)

/** 动作库：宏步骤（3.2）。 */
@Serializable
data class MacroStep(
    val id: String = UUID.randomUUID().toString(),
    val action: KeyActionSpec,
    val repeatCount: Int = 1,
    val continueOnError: Boolean = true
)

/** 动作库：宏（3.2）。 */
@Serializable
data class KeyMacro(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String = "",
    val steps: List<MacroStep> = emptyList()
)

/** 动作菜单显示位置（3.3）。 */
@Serializable
enum class ActionMenuPosition(val label: String) {
    CENTER("屏幕居中"),
    BOTTOM("底部悬浮"),
    SIDE("右侧贴边")
}

@Serializable
data class ActionMenuItem(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val action: KeyActionSpec
)

/** 动作库：动作菜单（3.3）。 */
@Serializable
data class KeyActionMenu(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val position: ActionMenuPosition = ActionMenuPosition.CENTER,
    val dismissOnSelect: Boolean = true,
    val items: List<ActionMenuItem> = emptyList()
)

/** 设备分组类型（4.1）。 */
@Serializable
enum class InputDeviceCategory(val label: String) {
    BUILTIN("机身内置按键"),
    GAMEPAD("游戏手柄"),
    BLUETOOTH("蓝牙设备"),
    USB("USB 外设")
}

/** 已识别输入设备记录（4.1 & 4.2）。 */
@Serializable
data class InputDeviceRecord(
    val id: String,
    val name: String,
    val alias: String = "",
    val category: InputDeviceCategory = InputDeviceCategory.BUILTIN,
    val connected: Boolean = true,
    val lastSeenMs: Long = System.currentTimeMillis(),
    val lastKeyCode: Int = 0,
    val vendorId: Int = 0,
    val productId: Int = 0
) {
    fun displayName(): String = alias.ifBlank { name }
}

/** 按键映射全局持久化配置。 */
@Serializable
data class KeyMapperConfig(
    val masterEnabled: Boolean = true,
    val paused: Boolean = false,
    val activeSceneId: String = KeyMappingRule.SCENE_GLOBAL_ID,
    val manualSceneOverride: Boolean = false,
    val lastSceneSwitchReason: String = "默认全局场景",
    val longPressDelayMs: Long = 450L,
    val doublePressDelayMs: Long = 280L,
    val repeatIntervalMs: Long = 160L,
    val defaultKeyBehavior: KeyBehaviorMode = KeyBehaviorMode.INTERCEPT_ON_MATCH,
    val appFilterMode: GlobalAppFilterMode = GlobalAppFilterMode.ALL,
    val globalExcludedPackages: List<String> = emptyList(),
    val globalIncludedPackages: List<String> = emptyList(),
    val allowTriggerOnSystemHome: Boolean = true,
    val hapticFeedback: Boolean = true,
    val showTriggerToast: Boolean = false,
    val compactListDensity: Boolean = false,
    val recordDiagnostics: Boolean = true,
    val logRetentionHours: Int = 24,
    val privacyExcludedPackages: List<String> = emptyList(),
    val rules: List<KeyMappingRule> = emptyList(),
    val scenes: List<KeyScene> = defaultScenes(),
    val savedActions: List<SavedActionItem> = defaultSavedActions(),
    val macros: List<KeyMacro> = defaultMacros(),
    val actionMenus: List<KeyActionMenu> = defaultActionMenus(),
    val devices: List<InputDeviceRecord> = emptyList(),
    val recentActionTypes: List<KeyActionType> = emptyList(),
    val formatVersion: Int = 1,
    val preferredSceneId: String = KeyMappingRule.SCENE_GLOBAL_ID
) {
    companion object {
        fun defaultScenes(): List<KeyScene> = listOf(
            KeyScene(
                id = KeyMappingRule.SCENE_GLOBAL_ID,
                name = "全局",
                description = "所有应用默认生效的基础规则集",
                mergeMode = SceneMergeMode.OVERLAY_GLOBAL,
                priority = 0,
                isBuiltIn = true
            ),
            KeyScene(
                id = "scene_game",
                name = "游戏",
                description = "VR / 手柄游戏专属按键布局，可覆盖全局音量与快捷操作",
                mergeMode = SceneMergeMode.OVERRIDE_CONFLICTS,
                priority = 80,
                isBuiltIn = true
            ),
            KeyScene(
                id = "scene_reading",
                name = "阅读与观影",
                description = "音量键翻页、快进快退与一键静音",
                mergeMode = SceneMergeMode.OVERRIDE_CONFLICTS,
                priority = 60,
                isBuiltIn = true
            ),
            KeyScene(
                id = "scene_keyboard",
                name = "外接键盘",
                description = "连接蓝牙或 USB 键盘时自动激活的效率快捷键",
                mergeMode = SceneMergeMode.OVERLAY_GLOBAL,
                priority = 70,
                isBuiltIn = true
            )
        )

        fun defaultSavedActions(): List<SavedActionItem> = listOf(
            SavedActionItem(
                id = "saved_screenshot",
                name = "系统截图",
                favorite = true,
                action = KeyActionSpec(actionType = KeyActionType.TAKE_SCREENSHOT)
            ),
            SavedActionItem(
                id = "saved_mute",
                name = "静音切换",
                favorite = true,
                action = KeyActionSpec(actionType = KeyActionType.VOLUME_MUTE_TOGGLE)
            ),
            SavedActionItem(
                id = "saved_hud",
                name = "切换性能悬浮窗 HUD",
                favorite = true,
                action = KeyActionSpec(actionType = KeyActionType.TOGGLE_HUD)
            )
        )

        fun defaultMacros(): List<KeyMacro> = listOf(
            KeyMacro(
                id = "macro_screenshot_home",
                name = "截图并返回主页",
                description = "先截取当前画面，等待 350ms 后返回主界面",
                steps = listOf(
                    MacroStep(action = KeyActionSpec(actionType = KeyActionType.TAKE_SCREENSHOT)),
                    MacroStep(action = KeyActionSpec(actionType = KeyActionType.DELAY, delayMs = 350L)),
                    MacroStep(action = KeyActionSpec(actionType = KeyActionType.GLOBAL_HOME))
                )
            )
        )

        fun defaultActionMenus(): List<KeyActionMenu> = listOf(
            KeyActionMenu(
                id = "menu_quick_quest",
                name = "Quest 快捷动作菜单",
                position = ActionMenuPosition.CENTER,
                dismissOnSelect = true,
                items = listOf(
                    ActionMenuItem(label = "系统截图", action = KeyActionSpec(actionType = KeyActionType.TAKE_SCREENSHOT)),
                    ActionMenuItem(label = "静音切换", action = KeyActionSpec(actionType = KeyActionType.VOLUME_MUTE_TOGGLE)),
                    ActionMenuItem(label = "播放 / 暂停", action = KeyActionSpec(actionType = KeyActionType.MEDIA_PLAY_PAUSE)),
                    ActionMenuItem(label = "切换性能 HUD", action = KeyActionSpec(actionType = KeyActionType.TOGGLE_HUD)),
                    ActionMenuItem(label = "返回主页", action = KeyActionSpec(actionType = KeyActionType.GLOBAL_HOME))
                )
            )
        )
    }
}

/** 实时按键检测事件（4.3 按键检测）。 */
data class DetectedKeyEvent(
    val timestampMs: Long = System.currentTimeMillis(),
    val keyCode: Int,
    val keyName: String,
    val actionLabel: String,
    val isRepeat: Boolean,
    val deviceId: String,
    val deviceName: String,
    val source: Int = 0,
    val scanCode: Int = 0,
    val eventSource: String = "Accessibility"
)

/** 实时测试链路追踪（5.1 实时测试）。 */
data class DryRunTrace(
    val id: Long = System.nanoTime(),
    val timestampMs: Long = System.currentTimeMillis(),
    val receivedKey: String,
    val recognizedGesture: String,
    val matchedScene: String,
    val matchedRuleTitle: String?,
    val executionResult: String,
    val dryRunOnly: Boolean,
    val success: Boolean = true
)

/** 冲突检查条目（5.3 冲突检查）。 */
data class KeyConflictItem(
    val id: String,
    val severity: String, // "高" / "中"
    val title: String,
    val detail: String,
    val sceneName: String,
    val ruleIds: List<String>,
    val winningRuleId: String
)

/** 备份导入预览（6.4 备份与迁移）。 */
data class BackupImportPreview(
    val rulesCount: Int,
    val scenesCount: Int,
    val macrosCount: Int,
    val menusCount: Int,
    val savedActionsCount: Int,
    val duplicateRuleNames: List<String>,
    val rawJson: String,
    val newRuleCount: Int,
    val conflicts: List<String>,
    val unknownActions: List<String>,
    val missingPackages: List<String>,
    val profiles: List<KeyScene>,
    val protectedBindings: List<String> = emptyList()
)

/** 运行时服务状态。 */
data class KeyMapperRuntimeState(
    val accessibilityEnabled: Boolean = false,
    val serviceConnected: Boolean = false,
    val writeSecureSettingsGranted: Boolean = false,
    val writeSettingsGranted: Boolean = false,
    val overlayGranted: Boolean = false,
    val shizukuConnected: Boolean = false,
    val hasFlashlight: Boolean = false,
    val foregroundPackage: String = "",
    val isRecordingKey: Boolean = false,
    val dryRunEnabled: Boolean = false,
    val dryRunExecuteActions: Boolean = false,
    val dryRunTargetRuleId: String? = null,
    val lastAuthMessage: String? = null,
    val layerSceneId: String? = null,
    val privilegedGamepadMonitorActive: Boolean = false
) {
    val fullyActive: Boolean
        get() = accessibilityEnabled && serviceConnected
}

/** 执行日志条目（5.2 执行日志）。 */
data class KeyMapperEventLog(
    val id: Long = System.nanoTime(),
    val timestampMs: Long = System.currentTimeMillis(),
    val keyCode: Int,
    val keyName: String,
    val detail: String,
    val matchedRuleId: String? = null,
    val matchedRuleName: String? = null,
    val sceneName: String = "全局",
    val deviceName: String = "",
    val foregroundPackage: String = "",
    val conditionSummary: String = "",
    val stepResults: List<String> = emptyList(),
    val durationMs: Long = 0L,
    val missingPermissionKey: String? = null,
    val success: Boolean = true
)
