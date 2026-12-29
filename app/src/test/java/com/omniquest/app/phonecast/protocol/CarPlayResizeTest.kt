package com.omniquest.app.phonecast.protocol

import org.junit.Assert.*
import org.junit.Test

class CarPlayResizeTest {
    private fun resize(w: Int, h: Int, enabled: Boolean = true) =
        DynamicWindowCalibrationEngine.calibrate(
            w, h, 1f, 1920, ProtocolUiDensity.STANDARD, allowViewAreaHotSwitch = enabled
        )

    @Test fun firstQuestResizeUsesAdvertisedArea() {
        val result = resize(864, 624)
        assertEquals(DynamicWindowCalibrationEngine.PresetViewArea.STANDARD_4_3, result.matchedPresetArea)
        assertFalse(result.requiresRenegotiation)
    }

    @Test fun freeAspectAndDisabledPresetsRenegotiate() {
        assertTrue(resize(864, 864).requiresRenegotiation)
        assertTrue(resize(864, 624, false).requiresRenegotiation)
    }

    @Test fun nonPresetWindowUsesClosestAdvertisedArea() {
        val engine = DynamicWindowCalibrationEngine
        val area = engine.nearestPreset(864, 864)
        assertEquals(DynamicWindowCalibrationEngine.PresetViewArea.STANDARD_4_3, area)
        assertEquals(1280 to 720, area.fit(1280, 720))
    }

    @Test fun advertisedAreasFitEachCanvas() {
        for ((width, height) in listOf(1280 to 720, 1920 to 1088, 2560 to 1440)) {
            for (preset in DynamicWindowCalibrationEngine.PresetViewArea.entries) {
                val (w, h) = preset.fit(width, height)
                assertTrue(w in 1..width && h in 1..height)
                assertTrue(w > 0 && h > 0)
            }
        }
    }
}
