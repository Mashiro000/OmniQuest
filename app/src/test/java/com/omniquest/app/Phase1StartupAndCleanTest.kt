package com.omniquest.app

import com.omniquest.app.keymapper.KeyActionSpec
import com.omniquest.app.keymapper.KeyActionType
import com.omniquest.app.keymapper.KeyMapperController
import com.omniquest.app.nav.QuestNavState
import com.omniquest.app.nav.TopLevelCategory
import com.omniquest.core.model.AppSettingsState
import com.omniquest.core.model.BootLaunchMode
import com.omniquest.core.model.StartupLandingPage
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase1StartupAndCleanTest {

    @Test
    fun bootLaunchMode_migratesLegacyBooleanSafely() {
        assertEquals(
            BootLaunchMode.OFF,
            AppSettingsState(bootAutoStart = false, bootLaunchMode = "").effectiveBootLaunchMode()
        )
        assertEquals(
            BootLaunchMode.BACKGROUND_WAKE,
            AppSettingsState(bootAutoStart = true, bootLaunchMode = "").effectiveBootLaunchMode()
        )
        assertEquals(
            BootLaunchMode.OPEN_MAIN_WINDOW,
            AppSettingsState(bootAutoStart = true, bootLaunchMode = "OPEN_MAIN_WINDOW").effectiveBootLaunchMode()
        )
        assertEquals(
            BootLaunchMode.OFF,
            AppSettingsState(bootAutoStart = true, bootLaunchMode = "OFF").effectiveBootLaunchMode()
        )
    }

    @Test
    fun startupLanding_resolvesAllOptionsAndFallsBackOnInvalidRememberedRoute() {
        assertEquals(
            TopLevelCategory.Overview to "device",
            QuestNavState.resolveStartupLanding(AppSettingsState())
        )
        assertEquals(
            TopLevelCategory.Tools to "home",
            QuestNavState.resolveStartupLanding(
                AppSettingsState(startupLandingPage = StartupLandingPage.TOOLS_HOME.code)
            )
        )
        assertEquals(
            TopLevelCategory.Overview to "cleaner",
            QuestNavState.resolveStartupLanding(
                AppSettingsState(startupLandingPage = StartupLandingPage.CLEANER.code)
            )
        )
        assertEquals(
            TopLevelCategory.Overview to "omniguard_hub",
            QuestNavState.resolveStartupLanding(
                AppSettingsState(startupLandingPage = StartupLandingPage.GUARD.code)
            )
        )
        assertEquals(
            TopLevelCategory.Overview to "qgo_hub",
            QuestNavState.resolveStartupLanding(
                AppSettingsState(startupLandingPage = StartupLandingPage.GAME_TUNING.code)
            )
        )
        assertEquals(
            TopLevelCategory.Overview to "monitor",
            QuestNavState.resolveStartupLanding(
                AppSettingsState(
                    startupLandingPage = StartupLandingPage.REMEMBER_LAST.code,
                    lastVisitedCategory = "overview",
                    lastVisitedSubSection = "monitor"
                )
            )
        )
        assertEquals(
            TopLevelCategory.Overview to "device",
            QuestNavState.resolveStartupLanding(
                AppSettingsState(
                    startupLandingPage = StartupLandingPage.REMEMBER_LAST.code,
                    lastVisitedCategory = "invalid_cat",
                    lastVisitedSubSection = "invalid_sub"
                )
            )
        )
    }

    @Test
    fun keyActionType_cleanBackground_serializesAndDebouncesWithin3s() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val spec = KeyActionSpec(actionType = KeyActionType.CLEAN_BACKGROUND)
        val encoded = json.encodeToString(spec)
        val decoded = json.decodeFromString<KeyActionSpec>(encoded)
        assertEquals(KeyActionType.CLEAN_BACKGROUND, decoded.actionType)
        assertEquals("一键清理后台", decoded.summary())
        assertEquals("打开空间清理", KeyActionSpec(actionType = KeyActionType.OPEN_CLEANER).summary())
        assertEquals("打开空间透镜", KeyActionSpec(actionType = KeyActionType.OPEN_SPACE_LENS).summary())

        assertFalse(KeyMapperController.shouldDebounceCleanBackground(nowElapsedMs = 5_000L, lastRunElapsedMs = 0L))
        assertTrue(KeyMapperController.shouldDebounceCleanBackground(nowElapsedMs = 6_500L, lastRunElapsedMs = 5_000L))
        assertFalse(KeyMapperController.shouldDebounceCleanBackground(nowElapsedMs = 8_000L, lastRunElapsedMs = 5_000L))
    }
}
