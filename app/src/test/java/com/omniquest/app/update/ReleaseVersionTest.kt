package com.omniquest.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseVersionTest {
    @Test
    fun comparesVersionComponentsNumerically() {
        assertEquals(1, compareReleaseVersions("v1.10.0", "1.9.9"))
        assertEquals(-1, compareReleaseVersions("v1.0.0", "1.1.0"))
        assertEquals(1, compareReleaseVersions("v1.1.1", "1.1.0"))
    }

    @Test
    fun ignoresTheLocalDebugSuffix() {
        assertEquals(0, compareReleaseVersions("v1.1.0", "1.1.0-debug"))
    }

    @Test
    fun rejectsUnrecognizedReleaseTags() {
        assertNull(compareReleaseVersions("v1.2.0-rc.1", "1.1.0"))
        assertNull(compareReleaseVersions("latest", "1.1.0"))
    }
}
