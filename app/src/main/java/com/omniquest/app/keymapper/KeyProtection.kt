package com.omniquest.app.keymapper

import android.view.KeyEvent

/**
 * 按键风险与硬限制分级：
 * - [Level.UNSUPPORTED]：Android 无障碍底层确实无法可靠截获的系统硬限制键（电源/睡眠/唤醒/主页/最近任务及无效键码）。
 * - [Level.WARN]：风险提示键（音量键、手柄 A/B/Start/Select/Mode、方向键、返回/Esc 等），全部允许绑定、保存，并在二次确认后强制启用。
 * - [Level.BINDABLE]：普通可绑定按键，无需额外确认。
 */
internal object KeyProtection {
    enum class Level(val label: String) {
        BINDABLE("可绑定"),
        WARN("风险提示"),
        UNSUPPORTED("系统硬限制")
    }

    data class Binding(val level: Level, val reason: String = "") {
        val unsupported: Boolean get() = level == Level.UNSUPPORTED
        val warn: Boolean get() = level == Level.WARN
    }

    data class ConfirmationCheck(
        val riskReasons: List<String> = emptyList(),
        val conflictingRules: List<KeyMappingRule> = emptyList()
    ) {
        val needsConfirmation: Boolean
            get() = riskReasons.isNotEmpty() || conflictingRules.isNotEmpty()

        fun summaryMessage(): String = buildList {
            riskReasons.forEach { add("• $it") }
            if (conflictingRules.isNotEmpty()) {
                val names = conflictingRules.take(4).joinToString("、") { "「${it.displayTitle()}」" }
                val more = if (conflictingRules.size > 4) " 等 ${conflictingRules.size} 条规则" else ""
                add("• 与已启用规则 $names$more 存在按键冲突")
            }
        }.joinToString("\n")
    }

    private val warnNavigation = setOf(
        KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT,
        KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_CENTER,
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_TAB,
        KeyEvent.KEYCODE_BUTTON_A
    )

    private val warnBackOrMenu = setOf(
        KeyEvent.KEYCODE_BACK,
        KeyEvent.KEYCODE_ESCAPE,
        KeyEvent.KEYCODE_BUTTON_B,
        KeyEvent.KEYCODE_MENU,
        KeyEvent.KEYCODE_BUTTON_MODE,
        KeyEvent.KEYCODE_BUTTON_START,
        KeyEvent.KEYCODE_BUTTON_SELECT,
        KeyEvent.KEYCODE_DEL
    )

    private val warnVolume = setOf(
        KeyEvent.KEYCODE_VOLUME_UP,
        KeyEvent.KEYCODE_VOLUME_DOWN,
        KeyEvent.KEYCODE_VOLUME_MUTE
    )

    fun binding(code: Int): Binding = when {
        code <= 0 -> Binding(Level.UNSUPPORTED, "无效按键标识（keyCode <= 0），无法绑定。")
        code == KeyEvent.KEYCODE_HOME || code == KeyEvent.KEYCODE_APP_SWITCH ->
            Binding(Level.UNSUPPORTED, "主页与任务切换由系统底层接管，Android 无障碍无法可靠截获。")
        code == KeyEvent.KEYCODE_POWER || code == KeyEvent.KEYCODE_SLEEP || code == KeyEvent.KEYCODE_WAKEUP ->
            Binding(Level.UNSUPPORTED, "电源、睡眠与唤醒由系统底层接管，Android 无障碍无法可靠截获。")
        code in warnVolume ->
            Binding(Level.WARN, "此按键可能影响头显原生音量调节，可在侧边栏随时「暂停全部映射」恢复。")
        code in warnBackOrMenu ->
            Binding(Level.WARN, "此按键可能影响系统/应用返回或菜单操作，确认后将按您的规则强制启用。")
        code in warnNavigation ->
            Binding(Level.WARN, "此按键可能影响界面焦点导航或确认操作，确认后将按您的规则强制启用。")
        else -> Binding(Level.BINDABLE)
    }

    fun layerBinding(code: Int): Binding = binding(code)

    /** 仅对真正不可接管的系统硬限制返回阻止原因；风险键一律返回 null（允许绑定与强制开启）。 */
    fun unsupportedReason(rule: KeyMappingRule): String? {
        val code = rule.triggerKeyCodes.firstOrNull { binding(it).unsupported } ?: return null
        val policy = binding(code)
        return "${policy.level.label} · ${KeyCodeCatalog.displayName(code)}：${policy.reason}"
    }

    /** 检查启用/保存该规则前是否需要弹出「二次确认后强制开启」弹窗。 */
    fun checkConfirmation(rule: KeyMappingRule, config: KeyMapperConfig): ConfirmationCheck {
        if (!rule.enabled || rule.triggerKeyCodes.isEmpty() || unsupportedReason(rule) != null) {
            return ConfirmationCheck()
        }
        val riskReasons = rule.triggerKeyCodes
            .distinct()
            .mapNotNull { code ->
                val b = binding(code)
                if (b.warn) "${KeyCodeCatalog.displayName(code)}：${b.reason}" else null
            }
        val conflicts = findConflictingRules(rule, config)
        return ConfirmationCheck(riskReasons = riskReasons, conflictingRules = conflicts)
    }

    fun findConflictingRules(rule: KeyMappingRule, config: KeyMapperConfig): List<KeyMappingRule> {
        if (rule.triggerKeyCodes.isEmpty()) return emptyList()
        return config.rules.filter { other ->
            other.id != rule.id &&
                other.enabled &&
                other.triggerKeyCodes.any { it in rule.triggerKeyCodes } &&
                (other.sceneId == rule.sceneId ||
                    other.sceneId == KeyMappingRule.SCENE_GLOBAL_ID ||
                    rule.sceneId == KeyMappingRule.SCENE_GLOBAL_ID)
        }
    }
}
