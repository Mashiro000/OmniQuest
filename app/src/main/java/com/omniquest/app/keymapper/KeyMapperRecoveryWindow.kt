package com.omniquest.app.keymapper

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.omniquest.app.MainActivity
import com.omniquest.app.OmniQuestApplication
import com.omniquest.app.R
import com.omniquest.app.ui.VisionButtonStyle
import com.omniquest.app.ui.VisionGlassActionButton
import com.omniquest.app.ui.VisionTokens
import dev.questui.QuestTheme
import dev.questui.configureQuestGlass

/** System-launchable recovery surface. Opening the window never changes the stored pause setting. */
class KeyMapperRecoveryWindow : ComponentActivity() {
    companion object {
        private const val SHORTCUT_ID = "omnikey_recovery"

        internal fun publishShortcut(context: Context) {
            val manager = context.getSystemService(ShortcutManager::class.java) ?: return
            val label = context.getString(R.string.omnikey_recovery)
            runCatching {
                if (manager.dynamicShortcuts.any { it.id == SHORTCUT_ID && it.shortLabel == label }) return
                val shortcut = ShortcutInfo.Builder(context, SHORTCUT_ID)
                    .setActivity(ComponentName(context, MainActivity::class.java))
                    .setShortLabel(label)
                    .setIntent(Intent(context, KeyMapperRecoveryWindow::class.java).setAction(Intent.ACTION_VIEW))
                    .build()
                manager.addDynamicShortcuts(listOf(shortcut))
            }
        }
    }

    private val controller get() = (application as OmniQuestApplication).container.keyMapper

    override fun onStart() {
        super.onStart()
        controller.setRecoveryVisible(true)
    }

    override fun onStop() {
        controller.setRecoveryVisible(false)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        setContent {
            val config by controller.config.collectAsState()
            QuestTheme {
                Column(
                    Modifier.fillMaxSize().background(VisionTokens.PromptSurface).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(stringResource(R.string.omnikey_recovery), style = MaterialTheme.typography.headlineSmall,
                        color = VisionTokens.TextPrimary)
                    Text(stringResource(R.string.omnikey_recovery_description), color = VisionTokens.TextSecondary)
                    VisionGlassActionButton(
                        label = stringResource(if (config.paused) R.string.omnikey_resume_all else R.string.omnikey_pause_all),
                        style = VisionButtonStyle.Primary,
                        onClick = { controller.setPaused(!config.paused) }
                    )
                    VisionGlassActionButton(
                        label = stringResource(android.R.string.cancel),
                        style = VisionButtonStyle.Secondary,
                        onClick = { finish() }
                    )
                }
            }
        }
    }
}
