package com.omniquest.app.ime

import android.view.View
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import kotlin.math.roundToInt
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
        // Set the initial size before Horizon creates the spatial panel on token attachment.
        window?.window?.let { onConfigureWindow(it, false, false) }
    }

    private fun fitPanel(win: android.view.Window) {
        if (!isInputViewShown) return
        val density = resources.displayMetrics.density
        val minW = (624 * density).roundToInt()
        val minH = (284 * density).roundToInt()
        val bounds = if (android.os.Build.VERSION.SDK_INT >= 30) win.windowManager.currentWindowMetrics.bounds else null
        val targetW = maxOf(bounds?.width() ?: 0, minW)
        val targetH = maxOf(bounds?.height() ?: 0, minH)
        win.setGravity(android.view.Gravity.TOP or android.view.Gravity.START)
        win.setLayout(targetW, targetH)
    }

    override fun onWindowShown() {
        super.onWindowShown()
        val win = window?.window ?: return
        fitPanel(win)
        win.decorView.post { if (win.decorView.isAttachedToWindow) fitPanel(win) }
    }

    override fun onCreateInputView(): View {
        val keyboard = super.onCreateInputView()
        return object : FrameLayout(keyboard.context) {
            init { addView(keyboard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val density = resources.displayMetrics.density
                val defaultW = (624 * density).roundToInt()
                val defaultH = (284 * density).roundToInt()
                val measuredW = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                    defaultW
                } else {
                    MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
                }
                val measuredH = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                    defaultH
                } else {
                    MeasureSpec.getSize(heightMeasureSpec).coerceAtLeast(1)
                }
                keyboard.measure(
                    MeasureSpec.makeMeasureSpec(measuredW, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(measuredH, MeasureSpec.EXACTLY),
                )
                keyboard.scaleX = 1f
                keyboard.scaleY = 1f
                setMeasuredDimension(measuredW, measuredH)
            }
        }
    }

    @Composable
    override fun keyboardLabels(): QuestKeyboardLabels = OmniQuestKeyboardLabels

    override fun englishSuggestions(text: String): List<String> = omniKeyboardSuggestions(text)

    override fun emailDomains(): List<String> = OmniEmailDomains
}

/**
 * 中国大陆常用邮箱后缀（按用户使用量从高到低排序，共 15 个）。
 */
internal val OmniEmailDomains = listOf(
    "@qq.com",
    "@163.com",
    "@126.com",
    "@foxmail.com",
    "@sina.com",
    "@139.com",
    "@aliyun.com",
    "@yeah.net",
    "@sohu.com",
    "@gmail.com",
    "@outlook.com",
    "@hotmail.com",
    "@icloud.com",
    "@189.cn",
    "@sina.cn",
)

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
