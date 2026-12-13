package com.omniquest.app.ime

import androidx.compose.runtime.Composable
import dev.questui.QuestInputMethodService
import dev.questui.QuestKeyboardLabels

/**
 * OmniQuest 系统输入法服务，完整移植 `quest-ui` 的 `QuestInputMethodService`（含中英文与 Rime 拼音引擎）。
 */
class OmniQuestInputMethodService : QuestInputMethodService() {
    override fun onCreate() {
        val prefs = getSharedPreferences("quest_ui_ime", MODE_PRIVATE)
        if (!prefs.getBoolean("omniquest_default_pinyin_migrated", false)) {
            val editor = prefs.edit().putBoolean("omniquest_default_pinyin_migrated", true)
            val mode = prefs.getString("input_mode", null)
            if (mode == null || mode == "ENGLISH") {
                editor.putString("input_mode", "ICE_PINYIN")
                    .putString("last_chinese", "ICE_PINYIN")
                    .putBoolean("chinese", true)
            }
            editor.apply()
        }
        super.onCreate()
    }

    @Composable
    override fun keyboardLabels(): QuestKeyboardLabels = OmniQuestKeyboardLabels

    override fun englishSuggestions(text: String): List<String> = omniKeyboardSuggestions(text)
}

internal val OmniQuestKeyboardLabels = QuestKeyboardLabels(
    input = "输入内容",
    space = "空格",
    enter = "换行",
    shift = "切换大小写",
    delete = "删除",
    emoji = "表情",
    numbers = "数字和符号",
    letters = "字母",
    dictation = "语音输入",
)

internal fun omniKeyboardSuggestions(text: String): List<String> {
    val last = text.substringAfterLast(' ').substringAfterLast('\n')
    return when {
        text.isEmpty() -> listOf("Hello", "Thank you", "Good morning")
        last.equals("hello", ignoreCase = true) -> listOf("world", "sunshine", "darkness")
        last.isNotEmpty() -> listOf("world", "sunshine", "darkness", "Quest", "OmniQuest", "Shizuku", "keyboard")
            .filter { !it.equals(last, ignoreCase = true) && it.startsWith(last, ignoreCase = true) }
            .take(3)
            .ifEmpty { listOf("and", "the", "to") }
        else -> listOf("and", "the", "to")
    }
}
