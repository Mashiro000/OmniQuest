package com.omniquest.app.phonecast

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.omniquest.app.OmniContainer
import com.omniquest.core.designsystem.OmniQuestSpatialTheme
import dev.questui.configureQuestGlass

/**
 * Standalone spatial VisionOS window for browsing & transferring files on the connected phone.
 */
open class PhoneFileManagerActivity : ComponentActivity() {
    private var request by mutableStateOf(0)
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        request++
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        val container = OmniContainer.get(this)

        setContent {
            val settings by container.settingsRepository.settingsFlow.collectAsState(
                initial = com.omniquest.core.model.AppSettingsState()
            )
            val ambientColor = com.omniquest.app.rememberSyncedAmbientColor(settings)
            com.omniquest.app.SystemWindowBlur(window = window, lowOverheadMode = settings.lowOverheadMode)
            OmniQuestSpatialTheme(
                themeMode = settings.themeMode,
                glassOpacity = settings.glassOpacity,
                blurStrength = settings.blurStrength,
                lowOverheadMode = settings.lowOverheadMode,
                animationsEnabled = settings.animationsEnabled,
                glassSpecularHighlight = settings.glassSpecularHighlight,
                sidebarOpacity = settings.sidebarOpacity,
                ambientColor = ambientColor
            ) {
                if (this@PhoneFileManagerActivity is PhoneImportActivity)
                    ImportPanel(
                        container = container,
                        pkg = intent.getStringExtra("pkg"),
                        apk = intent.getStringExtra("apk"),
                        lowOverheadMode = settings.lowOverheadMode
                    ) { finish() }
                else com.omniquest.app.omnifiles.OmniFilesScreen(phoneRequest = request)
            }
        }
    }
}

class PhoneImportActivity : PhoneFileManagerActivity()

internal fun startImport(context: android.content.Context, pkg: String? = null, apk: String? = null) {
    context.startActivity(android.content.Intent(context, PhoneImportActivity::class.java)
        .putExtra("pkg",pkg).putExtra("apk",apk)
        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
            android.content.Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT))
}
