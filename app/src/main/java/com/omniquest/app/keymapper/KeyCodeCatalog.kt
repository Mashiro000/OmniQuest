package com.omniquest.app.keymapper

import android.view.KeyEvent

/** 常用按键与友好中文名称映射表（覆盖 Quest 机身键、蓝牙手柄、外接键盘与媒体键）。 */
object KeyCodeCatalog {

    data class KeyPreset(
        val keyCode: Int,
        val label: String,
        val group: String
    )

    data class RuleTemplate(
        val id: String,
        val title: String,
        val description: String,
        val requiredPermission: String,
        val paramsToCustomize: String,
        val rule: KeyMappingRule
    )

    val presets: List<KeyPreset> = listOf(
        // Quest 机身按键
        KeyPreset(KeyEvent.KEYCODE_VOLUME_UP, "音量+", "Quest 机身"),
        KeyPreset(KeyEvent.KEYCODE_VOLUME_DOWN, "音量-", "Quest 机身"),
        KeyPreset(KeyEvent.KEYCODE_HEADSETHOOK, "耳机线控", "Quest 机身"),

        // 游戏手柄（Xbox / PlayStation / Switch / 通用蓝牙手柄）
        KeyPreset(KeyEvent.KEYCODE_BUTTON_A, "手柄 A", "游戏手柄"),
        KeyPreset(KeyEvent.KEYCODE_BUTTON_B, "手柄 B", "游戏手柄"),
        KeyPreset(KeyEvent.KEYCODE_BUTTON_X, "手柄 X", "游戏手柄"),
        KeyPreset(KeyEvent.KEYCODE_BUTTON_Y, "手柄 Y", "游戏手柄"),
        KeyPreset(KeyEvent.KEYCODE_BUTTON_L1, "手柄 L1 / LB", "游戏手柄"),
        KeyPreset(KeyEvent.KEYCODE_BUTTON_R1, "手柄 R1 / RB", "游戏手柄"),
        KeyPreset(KeyEvent.KEYCODE_BUTTON_L2, "手柄 L2 / LT", "游戏手柄"),
        KeyPreset(KeyEvent.KEYCODE_BUTTON_R2, "手柄 R2 / RT", "游戏手柄"),
        KeyPreset(KeyEvent.KEYCODE_BUTTON_THUMBL, "手柄 L3", "游戏手柄"),
        KeyPreset(KeyEvent.KEYCODE_BUTTON_THUMBR, "手柄 R3", "游戏手柄"),
        KeyPreset(KeyEvent.KEYCODE_BUTTON_SELECT, "手柄 Select", "游戏手柄"),
        KeyPreset(KeyEvent.KEYCODE_BUTTON_START, "手柄 Start", "游戏手柄"),
        KeyPreset(KeyEvent.KEYCODE_BUTTON_MODE, "手柄 Home/Mode", "游戏手柄"),

        // 方向键与导航
        KeyPreset(KeyEvent.KEYCODE_DPAD_UP, "方向键 上", "方向与导航"),
        KeyPreset(KeyEvent.KEYCODE_DPAD_DOWN, "方向键 下", "方向与导航"),
        KeyPreset(KeyEvent.KEYCODE_DPAD_LEFT, "方向键 左", "方向与导航"),
        KeyPreset(KeyEvent.KEYCODE_DPAD_RIGHT, "方向键 右", "方向与导航"),
        KeyPreset(KeyEvent.KEYCODE_DPAD_CENTER, "方向键 确认", "方向与导航"),
        KeyPreset(KeyEvent.KEYCODE_BACK, "返回键", "方向与导航"),
        KeyPreset(KeyEvent.KEYCODE_HOME, "主页键", "方向与导航"),
        KeyPreset(KeyEvent.KEYCODE_MENU, "菜单键", "方向与导航"),

        // 键盘常用键
        KeyPreset(KeyEvent.KEYCODE_ESCAPE, "Esc", "外接键盘"),
        KeyPreset(KeyEvent.KEYCODE_ENTER, "Enter", "外接键盘"),
        KeyPreset(KeyEvent.KEYCODE_SPACE, "Space", "外接键盘"),
        KeyPreset(KeyEvent.KEYCODE_TAB, "Tab", "外接键盘"),
        KeyPreset(KeyEvent.KEYCODE_F1, "F1", "外接键盘"),
        KeyPreset(KeyEvent.KEYCODE_F2, "F2", "外接键盘"),
        KeyPreset(KeyEvent.KEYCODE_F3, "F3", "外接键盘"),
        KeyPreset(KeyEvent.KEYCODE_F4, "F4", "外接键盘"),
        KeyPreset(KeyEvent.KEYCODE_F5, "F5", "外接键盘"),
        KeyPreset(KeyEvent.KEYCODE_F6, "F6", "外接键盘"),
        KeyPreset(KeyEvent.KEYCODE_F7, "F7", "外接键盘"),
        KeyPreset(KeyEvent.KEYCODE_F8, "F8", "外接键盘"),
        KeyPreset(KeyEvent.KEYCODE_F9, "F9", "外接键盘"),
        KeyPreset(KeyEvent.KEYCODE_F10, "F10", "外接键盘"),
        KeyPreset(KeyEvent.KEYCODE_F11, "F11", "外接键盘"),
        KeyPreset(KeyEvent.KEYCODE_F12, "F12", "外接键盘"),

        // 媒体控制
        KeyPreset(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "播放 / 暂停", "媒体键"),
        KeyPreset(KeyEvent.KEYCODE_MEDIA_NEXT, "下一曲", "媒体键"),
        KeyPreset(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "上一曲", "媒体键"),
        KeyPreset(KeyEvent.KEYCODE_VOLUME_MUTE, "静音键", "媒体键")
    )

    private val friendlyNames: Map<Int, String> = presets.associate { it.keyCode to it.label }

    fun displayName(keyCode: Int): String {
        if (keyCode <= 0) return "未设置"
        friendlyNames[keyCode]?.let { return it }
        val raw = KeyEvent.keyCodeToString(keyCode)
        return raw.removePrefix("KEYCODE_").replace('_', ' ')
    }

    fun formatTriggerKeys(keyCodes: List<Int>): String {
        if (keyCodes.isEmpty()) return "未录制按键"
        return keyCodes.joinToString(" + ") { displayName(it) }
    }

    /** 3.4 模板库：带触发键、所需权限与替换参数提示的示例规则。 */
    fun builtInTemplates(): List<RuleTemplate> = listOf(
        RuleTemplate(
            id = "tpl_vol_up_screenshot",
            title = "长按音量+ → 系统截图",
            description = "短按仍正常加音量，长按 450ms 直接截取当前画面",
            requiredPermission = "无障碍服务（Shizuku 一键授权）",
            paramsToCustomize = "可调整长按阈值或限定仅在游戏中生效",
            rule = KeyMappingRule(
                name = "长按音量+ → 系统截图",
                group = "机身快捷",
                triggerKeyCodes = listOf(KeyEvent.KEYCODE_VOLUME_UP),
                triggerType = KeyTriggerType.LONG_PRESS,
                actions = listOf(KeyActionSpec(actionType = KeyActionType.TAKE_SCREENSHOT)),
                keyBehavior = KeyBehaviorMode.INTERCEPT_ON_MATCH
            )
        ),
        RuleTemplate(
            id = "tpl_vol_down_menu",
            title = "长按音量- → 呼出 Quest 快捷动作菜单",
            description = "一按弹出悬浮动作菜单（截图 / 静音 / 播放暂停 / 性能 HUD / 主页）",
            requiredPermission = "无障碍服务",
            paramsToCustomize = "可在「动作库 → 动作菜单」中增减菜单项",
            rule = KeyMappingRule(
                name = "长按音量- → 快捷动作菜单",
                group = "机身快捷",
                triggerKeyCodes = listOf(KeyEvent.KEYCODE_VOLUME_DOWN),
                triggerType = KeyTriggerType.LONG_PRESS,
                actions = listOf(
                    KeyActionSpec(
                        actionType = KeyActionType.OPEN_ACTION_MENU,
                        menuId = "menu_quick_quest"
                    )
                ),
                keyBehavior = KeyBehaviorMode.INTERCEPT_ON_MATCH
            )
        ),
        RuleTemplate(
            id = "tpl_combo_mute",
            title = "音量+ 与 音量- 同时按 → 静音切换",
            description = "双键组合一键静音/取消静音，不影响单按调音量",
            requiredPermission = "无障碍服务",
            paramsToCustomize = "可替换为打开指定应用或执行 Shell",
            rule = KeyMappingRule(
                name = "音量+ 与 音量- 组合 → 静音切换",
                group = "媒体控制",
                triggerKeyCodes = listOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN),
                triggerType = KeyTriggerType.COMBO,
                actions = listOf(KeyActionSpec(actionType = KeyActionType.VOLUME_MUTE_TOGGLE)),
                keyBehavior = KeyBehaviorMode.INTERCEPT_ON_MATCH
            )
        ),
        RuleTemplate(
            id = "tpl_double_play_pause",
            title = "双击音量+ → 播放 / 暂停媒体",
            description = "观影或听歌时无需摘头显，双击音量+ 控制播放状态",
            requiredPermission = "无障碍服务",
            paramsToCustomize = "可绑定到「阅读与观影」场景",
            rule = KeyMappingRule(
                name = "双击音量+ → 播放/暂停",
                group = "媒体控制",
                sceneId = "scene_reading",
                triggerKeyCodes = listOf(KeyEvent.KEYCODE_VOLUME_UP),
                triggerType = KeyTriggerType.DOUBLE_PRESS,
                actions = listOf(KeyActionSpec(actionType = KeyActionType.MEDIA_PLAY_PAUSE)),
                keyBehavior = KeyBehaviorMode.INTERCEPT_ON_MATCH
            )
        ),
        RuleTemplate(
            id = "tpl_gamepad_hud",
            title = "手柄 Select 长按 → 切换性能悬浮窗 HUD",
            description = "玩 VR / 串流游戏时用手柄快速开关 FPS/CPU/GPU 监控浮窗",
            requiredPermission = "无障碍服务 + 悬浮窗权限",
            paramsToCustomize = "可绑定到具体蓝牙手柄设备",
            rule = KeyMappingRule(
                name = "手柄 Select 长按 → 性能 HUD",
                group = "游戏手柄",
                sceneId = "scene_game",
                triggerKeyCodes = listOf(KeyEvent.KEYCODE_BUTTON_SELECT),
                triggerType = KeyTriggerType.LONG_PRESS,
                actions = listOf(KeyActionSpec(actionType = KeyActionType.TOGGLE_HUD)),
                keyBehavior = KeyBehaviorMode.INTERCEPT_ON_MATCH
            )
        )
    )
}
