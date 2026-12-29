package com.omniquest.app

import com.omniquest.app.cleaner.CleanerSafetyEngine
import com.omniquest.app.cleaner.CoverageCounter
import org.junit.Assert.*
import org.junit.Test

class ScanProtectionTest {
    @Test fun cacheOverlapIsCountedOnceAcrossAccessChannels() {
        val stats = CoverageCounter(6)
        val threshold = 6L * 3600000
        assertFalse(stats.eligible("new", 17, threshold - 1))
        assertTrue(stats.eligible("old", 23, threshold))
        assertFalse(stats.eligible("old", 23, threshold))
        assertFalse(stats.eligible("unknown", -1, threshold))
        with(stats.snapshot()) {
            assertEquals(2, cacheFiles)
            assertEquals(40L, cacheBytes)
            assertEquals(17L, recentBytes)
            assertEquals(1, duplicates)
            assertEquals(1, unreadable)
        }
    }

    @Test fun protectedFilesAreExcludedEvenInAppCache() {
        val cache = "/sdcard/Android/data/com.example/cache/"
        for (name in listOf("state.db-wal", "state.DB", "task.crdownload", "level.SAV", "settings.ini", "main.obb", "data.sqlite3")) {
            assertTrue(name, CleanerSafetyEngine.isMandatoryProtectedPath(cache + name))
        }
        assertFalse(CleanerSafetyEngine.isMandatoryProtectedPath(cache + "image.tmp"))
    }
}
