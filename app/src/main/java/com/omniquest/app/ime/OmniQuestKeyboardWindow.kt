package com.omniquest.app.ime

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import dev.questui.QuestKeyboard
import dev.questui.QuestTheme
import dev.questui.configureQuestGlass
import kotlinx.coroutines.launch
import java.util.UUID

private const val ANDROID_SETTINGS_PACKAGE = "com.android.settings"

/**
 * 独立 Horizon OS 玻璃键盘预览窗口，与 `vision os design for quest/sample` 的 `KeyboardWindow` 保持一致。
 */
class OmniQuestKeyboardWindow : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        setContent {
            QuestTheme {
                var value by rememberSaveable(stateSaver = TextFieldValue.Saver) {
                    mutableStateOf(TextFieldValue("Hello", TextRange(5)))
                }
                val snackbar = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                    if (result.resultCode == Activity.RESULT_OK) {
                        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { speech ->
                            val start = value.selection.min
                            val end = value.selection.max
                            val separator = if (start > 0 && !value.text[start - 1].isWhitespace()) " " else ""
                            val inserted = separator + speech
                            value = TextFieldValue(
                                value.text.replaceRange(start, end, inserted),
                                TextRange(start + inserted.length)
                            )
                        }
                    }
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color(0xFF959595).copy(alpha = 0.40f))
                        .systemBarsPadding()
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        QuestKeyboard(
                            value = value,
                            onValueChange = { value = it },
                            suggestions = omniKeyboardSuggestions(value.text),
                            labels = OmniQuestKeyboardLabels,
                            onClose = ::finishAndRemoveTask,
                            onDictation = {
                                try {
                                    voice.launch(
                                        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
                                    )
                                } catch (_: ActivityNotFoundException) {
                                    scope.launch { snackbar.showSnackbar("设备没有可用的语音输入服务") }
                                }
                            }
                        )
                    }
                    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
                }
            }
        }
    }
}

internal fun openAndroidKeyboardSettings(context: Context): Boolean = try {
    context.startActivity(
        Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)
            .setPackage(ANDROID_SETTINGS_PACKAGE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
    true
} catch (_: ActivityNotFoundException) {
    try {
        context.startActivity(
            Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (_: Exception) {
        false
    }
} catch (_: SecurityException) {
    false
}

internal fun showSystemInputMethodPicker(context: Context) {
    context.getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
}

internal fun launchKeyboardPreviewWindow(context: Context) {
    context.startActivity(
        Intent(context, OmniQuestKeyboardWindow::class.java).apply {
            data = Uri.parse("omniquest://keyboard/preview/${UUID.randomUUID()}")
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                    Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                    Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT
            )
        }
    )
}
