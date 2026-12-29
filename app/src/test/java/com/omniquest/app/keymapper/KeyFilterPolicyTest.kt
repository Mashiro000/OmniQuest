package com.omniquest.app.keymapper

import android.view.KeyEvent
import kotlinx.serialization.json.Json
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyFilterPolicyTest {
    private val mapped = Json.decodeFromString<KeyMapperConfig>(
        """{"masterEnabled":true,"rules":[{"triggerKeyCodes":[96]}]}"""
    )

    @Test fun restoreSavedMappingWithoutOverridingUserChoice() {
        assertTrue(mapped.needsKeyFilter())
        assertFalse(mapped.copy(masterEnabled = false).needsKeyFilter())
        assertFalse(mapped.copy(paused = true).needsKeyFilter())
        assertFalse(mapped.copy(rules = mapped.rules.map { it.copy(enabled = false) }).needsKeyFilter())
    }

    @Test fun idleServiceOnlyFiltersForExplicitInputFeatures() {
        val idle = KeyMapperConfig()
        assertFalse(idle.needsKeyFilter())
        assertTrue(idle.needsKeyFilter(recording = true))
        assertTrue(idle.needsKeyFilter(dryRun = true))
        assertTrue(idle.needsKeyFilter(popup = true))
        assertTrue(idle.copy(scenes = listOf(idle.scenes.first().copy(holdLayerKeyCode = KeyEvent.KEYCODE_BUTTON_X))).needsKeyFilter())
    }

    @Test fun firstKeyCanBeReadBeforeAnyMappingExists() {
        val empty = KeyMapperConfig(masterEnabled = false, rules = emptyList())
        assertTrue(empty.needsKeyFilter(recording = true))
        assertTrue(empty.needsKeyFilter(detecting = true))
        assertFalse(empty.needsKeyFilter())
    }

    @Test fun systemPromptsBypassBindingsWithoutDisablingHomeMappings() {
        assertTrue(isAuthorizationWindow("com.android.systemui", "UsbDebuggingActivity"))
        assertTrue(isAuthorizationWindow("com.android.systemui", "WirelessDebuggingActivity"))
        assertTrue(isAuthorizationWindow("com.android.permissioncontroller", "android.app.Dialog"))
        assertFalse(isAuthorizationWindow("com.oculus.vrshell", "ShellActivity"))
    }

    @Test fun recordingLeavesSystemKeysAlone() {
        assertFalse(canRecordKey(KeyEvent.KEYCODE_POWER, KeyEvent.ACTION_DOWN))
        assertFalse(canRecordKey(KeyEvent.KEYCODE_HOME, KeyEvent.ACTION_UP))
        assertTrue(canRecordKey(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.ACTION_DOWN))
    }
}
