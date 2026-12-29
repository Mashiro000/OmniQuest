package com.omniquest.app

import com.omniquest.core.model.AppSettingsState
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class MainWindowFrostTest {
    @Test fun existingPreferencesKeepFrostAtEveryOpacity() {
        val old = Json.decodeFromString<AppSettingsState>("""{"glassOpacity":1.0}""")
        assertTrue(old.mainWindowFrosted)
        for (alpha in listOf(0f, .5f, .99f, 1f)) {
            val s = old.copy(glassOpacity = alpha)
            assertEquals(80, frostRadiusPx(s.mainWindowFrosted, s.lowOverheadMode))
        }
    }

    @Test fun legacyStrengthDoesNotReduceSystemFrost() {
        val saved = Json.decodeFromString<AppSettingsState>("""{"glassOpacity":0.6,"blurStrength":0.35}""")
        val off = saved.copy(mainWindowFrosted = false)
        assertEquals(0, frostRadiusPx(off.mainWindowFrosted, false))
        assertEquals(saved, off.copy(mainWindowFrosted = true))
        assertEquals(80, frostRadiusPx(saved.mainWindowFrosted, false))
        assertEquals(0, frostRadiusPx(true, true))
    }
}
