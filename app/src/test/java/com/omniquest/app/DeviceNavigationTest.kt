package com.omniquest.app

import com.omniquest.app.nav.TopLevelCategory
import com.omniquest.core.model.AppSettingsState
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class DeviceNavigationTest {
    @Test fun oldSettingsAndFreshInstallsStartOnLeft() {
        val legacy = Json.decodeFromString<AppSettingsState>("""{"sidebarOpacity":0.4}""")
        assertFalse(AppSettingsState().deviceNavigationOnTop)
        assertFalse(legacy.deviceNavigationOnTop)
        val restored = Json.decodeFromString<AppSettingsState>(
            Json.encodeToString(legacy.copy(deviceNavigationOnTop = true))
        )
        assertTrue(restored.deviceNavigationOnTop)
        assertEquals(legacy, restored.copy(deviceNavigationOnTop = false))
    }

    @Test fun deviceIconsFollowOnlyTheDeviceSidebar() {
        val items = TopLevelCategory.Overview.subNav
        assertEquals(listOf("device", "cleaner", "cleaner_tools", "spacelens", "omniguard_hub",
            "accessibility", "qgo_hub", "apps", "permissions", "status"), items.map { it.id })
        assertTrue(items.all { it.icon != null })
    }
}
