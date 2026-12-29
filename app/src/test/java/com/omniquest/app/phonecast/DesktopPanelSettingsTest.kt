package com.omniquest.app.phonecast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopPanelSettingsTest {
    @Test fun formatsUseEvenDimensionsWithinEncoderLimits() {
        for (preset in listOf("720p", "1080p", "1440p", "4k", "native", "custom")) {
            for (format in listOf("wide", "ultra", "standard", "portrait")) {
                val cfg = DesktopCastSettings(resolutionPreset = preset, displayFormat = format)
                val (w,h) = cfg.virtualDimensions()
                assertTrue(w in 1..3840 && h in 1..2160 && w % 2 == 0 && h % 2 == 0)
                assertEquals(cfg.formatRatio!!, w.toFloat() / h, 0.005f)
            }
        }
    }

    @Test fun autoPreservesCustomSizeAndNativeFallback() {
        assertEquals(2560 to 1440, DesktopCastSettings(resolutionPreset = "custom").virtualDimensions())
        assertEquals(1920 to 1080, DesktopCastSettings(resolutionPreset = "native").virtualDimensions())
        assertEquals(1080 to 1920, DesktopCastSettings(displayFormat = "portrait").virtualDimensions())
    }
}
