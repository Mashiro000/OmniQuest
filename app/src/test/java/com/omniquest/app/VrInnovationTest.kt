package com.omniquest.app

import com.omniquest.app.cleaner.*
import org.junit.Assert.*
import org.junit.Test

class VrInnovationTest {
    @Test fun attributionRejectsNestedAndEscapingPaths() {
        for (root in listOf("ModData/", "Android/obb/", "")) {
            assertEquals("com.game.vr", CorpseAttributionDb.owner("${root}com.game.vr/cache/a.tmp"))
            assertNull(CorpseAttributionDb.owner("${root}com.game.vr/../other"))
        }
        assertNull(CorpseAttributionDb.owner("Download/com.game.vr/cache/a.tmp"))
        assertNull(CorpseAttributionDb.owner("ModData/unknown/cache/a.tmp"))
    }

    @Test fun recordingAndIdleThresholdsAreStrict() {
        assertTrue(shortRecording(4999))
        for (value in listOf(null, 0L, -1L, 5000L)) assertFalse(shortRecording(value))
        val limit = 2L shl 30
        val now = 100L * 86400000
        assertTrue(idleLargeGame(limit + 1, 1, now))
        assertFalse(idleLargeGame(limit, 1, now))
        assertFalse(idleLargeGame(limit + 1, 40L * 86400000, now))
        assertFalse(idleLargeGame(limit + 1, null, now))
    }

    @Test fun storageAlwaysReconciles() {
        assertEquals(listOf(30L, 40L, 30L), accountStorage(100, listOf(30, 40)))
        assertEquals(listOf(30L, 70L, 0L), accountStorage(100, listOf(30, 80)))
    }

    @Test fun recordingCanAppearInBothReadOnlyViewsWithoutDuplicateRows() {
        val index = VrFileIndex()
        repeat(2) { index.add("/sdcard/Oculus/VideoShots/clip.MP4", 50L shl 20, 1) }
        index.add("/sdcard/Download/a.mp4", 500, 1)
        assertEquals(index.largeFiles.single().path, index.questMedia.single().path)
        assertTrue(index.questMedia.single().isVideo)
        assertFalse(index.questMedia.single().shortClip)
    }
}
