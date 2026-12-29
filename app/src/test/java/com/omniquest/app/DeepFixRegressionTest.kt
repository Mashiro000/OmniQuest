package com.omniquest.app

import com.omniquest.app.cleaner.*
import com.omniquest.app.omniguard.GuardBatchSummary
import com.omniquest.app.ui.cleaner.UnifiedJunkCategory
import java.io.File
import java.nio.file.Files
import java.util.Comparator
import org.junit.Assert.*
import org.junit.Test

class DeepFixRegressionTest {
    @Test fun questCastCachesUseMatchingQuestRuleAndCategory() {
        for (pkg in listOf("com.oculus.metacam", "com.oculus.vrshell")) {
            assertEquals(UnifiedJunkCategory.QUEST_JUNK, cacheCategoryFor(pkg, false, "com.mashiro.omniquest"))
            assertEquals("quest_cast_temp", cacheRuleIdFor(pkg, false, "com.mashiro.omniquest"))
        }
        assertEquals(UnifiedJunkCategory.QUEST_JUNK, cacheCategoryFor("com.mashiro.omniquest", false, "com.mashiro.omniquest"))
        assertEquals("omniquest_self_cache", cacheRuleIdFor("com.mashiro.omniquest", false, "com.mashiro.omniquest"))
        assertEquals(UnifiedJunkCategory.APP_CACHE, cacheCategoryFor("com.oculus.browser", false, "com.mashiro.omniquest"))
        assertEquals("quest_browser_cache", cacheRuleIdFor("com.oculus.browser", false, "com.mashiro.omniquest"))
        assertEquals(UnifiedJunkCategory.UNINSTALL_RESIDUE, cacheCategoryFor("com.oculus.metacam", true, "com.mashiro.omniquest"))
        assertEquals("uninstall_orphan_dir", cacheRuleIdFor("com.oculus.metacam", true, "com.mashiro.omniquest"))
        assertNull(cacheRuleIdFor("dev.other", false, "com.mashiro.omniquest"))
    }

    @Test fun recentlyProtectedSharedFilesAreCountedApartFromCacheCoverage() {
        val counter = CoverageCounter(24)
        counter.noteRecentShared(128L)
        counter.noteRecentShared(64L)
        val snapshot = counter.snapshot()
        assertEquals(2, snapshot.recentSharedFiles)
        assertEquals(192L, snapshot.recentSharedBytes)
        assertEquals(0, snapshot.cacheFiles)
        assertEquals(0, snapshot.protectedItems)
    }

    @Test fun batchSummaryDoesNotCountCommandOnlyAsVerifiedOrInventMemoryDelta() {
        val summary = GuardBatchSummary(
            trigger = "overview", processedCount = 3, verifiedCount = 1, skippedCount = 0,
            failedCount = 1, dryRun = false, memBeforeKb = 2_048_000L, memAfterKb = 1_024_000L, timestampMs = 1L
        )
        assertEquals(1, summary.pendingCount)
        assertEquals(-1000L, summary.deltaMb)
        val unavailable = summary.copy(memBeforeKb = 0L, memAfterKb = 0L)
        assertEquals(0L, unavailable.deltaMb)
        assertEquals(0, summary.copy(processedCount = 1, verifiedCount = 2, failedCount = 0).pendingCount)
    }

    @Test fun hardLinksAreCountedOnceWhileSameContentCopiesRemainSeparate() {
        val root = Files.createTempDirectory("omni-dedup").toFile().canonicalFile
        try {
            val original = File(root, "a.bin").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            val hardLink = File(root, "b.bin")
            Files.createLink(hardLink.toPath(), original.toPath())
            val copy = File(root, "c.bin").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            assertNotNull(storageFileIdentityKey(original))
            assertNotEquals(storageFileIdentityKey(original), storageFileIdentityKey(copy))
            val dedup = StorageFileDeduplicator()
            assertTrue(dedup.accept(original))
            assertFalse(dedup.accept(hardLink))
            assertTrue(dedup.accept(copy))
        } finally {
            Files.walk(root.toPath()).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
        }
    }
}
