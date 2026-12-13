package com.omniquest.app.ime

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import dev.questui.QuestTextField
import dev.questui.QuestTheme
import dev.questui.configureQuestGlass
import java.util.UUID

private const val ANDROID_SETTINGS_PACKAGE = "com.android.settings"

/** An independent editor that exercises the selected system input method. */
class OmniQuestKeyboardWindow : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        setContent {
            QuestTheme {
                var value by rememberSaveable { mutableStateOf("") }
                val focusRequester = remember { FocusRequester() }
                val keyboard = LocalSoftwareKeyboardController.current
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color(0xFF959595).copy(alpha = 0.40f))
                        .systemBarsPadding()
                        .padding(24.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    QuestTextField(
                        value = value,
                        onValueChange = { value = it },
                        label = "输入法预览",
                        placeholder = "在此测试当前系统输入法",
                        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester)
                    )
                }
                LaunchedEffect(focusRequester, keyboard) {
                    focusRequester.requestFocus()
                    withFrameNanos { }
                    keyboard?.show()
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
