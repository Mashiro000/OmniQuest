package com.omniquest.app

import org.junit.Assert.assertEquals
import org.junit.Test

class StartupContentTest {
    @Test fun restoringServiceSkipsGuide() {
        assertEquals(StartupContent.Wait, startupContent(true, false, false, false))
        assertEquals(StartupContent.Wait, startupContent(true, true, true, false))
        assertEquals(StartupContent.Main, startupContent(true, true, false, true))
    }

    @Test fun waitForLandingAndAllowOfflineEntry() {
        assertEquals(StartupContent.Wait, startupContent(false, true, false, true))
        assertEquals(StartupContent.Guide, startupContent(true, true, false, false))
        assertEquals(StartupContent.Main, startupContent(true, true, true, true))
    }
}
