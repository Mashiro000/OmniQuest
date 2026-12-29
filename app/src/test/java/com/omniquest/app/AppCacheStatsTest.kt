package com.omniquest.app

import com.omniquest.app.cleaner.*
import org.junit.Assert.*
import org.junit.Test

class AppCacheStatsTest {
    @Test fun snapshotRejectsMissingAmbiguousOrMismatchedData() {
        assertEquals(mapOf("app.one" to 0L), diskCacheSnapshot(
            """Package Names: ["app.one","app.two","app.two","app.three"]
               Cache Sizes: [0,17,29,-1]"""
        ))
        assertTrue(diskCacheSnapshot("Permission Denial").isEmpty())
        assertTrue(diskCacheSnapshot("Package Names: [\"app\"]\nCache Sizes: []").isEmpty())
        assertTrue(diskCacheSnapshot("Package Names: malformed\nCache Sizes: [1]").isEmpty())
    }

    @Test fun estimatesNeverAddExternalToSystemTotal() {
        assertNull(internalEstimate(null, 5))
        assertNull(internalEstimate(5, null))
        assertEquals(0L, internalEstimate(1, 2))
        assertEquals(18L, internalEstimate(20, 2))
    }

    @Test fun uidProbeFailsClosedForUnsupportedOrIncompleteOutput() {
        assertNull(activeCacheUids(""))
        assertNull(activeCacheUids("UID NAME\n12000 com.game"))
        assertNull(activeCacheUids("UID NAME\n1000 system_server\nu0_a13 app"))
        assertEquals(setOf(1000, 12000), activeCacheUids("  UID  NAME\n1000 system_server\n12000 custom"))
    }

    @Test fun cacheOnlyRequiresExplicitSupport() {
        assertFalse(supportsCacheOnly("clear [--user USER_ID] PACKAGE"))
        assertFalse(supportsCacheOnly("clear [--user USER_ID] PACKAGE\nfoo --cache-only"))
        assertTrue(supportsCacheOnly("  clear [--user USER_ID] [--cache-only] PACKAGE"))
    }

    @Test fun externalTotalsExcludeNestedAndMisattributedCache() {
        val counter = ClassificationAggregator()
        for (path in listOf("cache/a", "code_cache/a", "files/cache/b", "files/other")) {
            counter.add(Classification(
                FileFact("/storage/emulated/0/Android/data/app.one/$path", "sdcard", 16, 1),
                "app.one", verdict = Verdict.PROTECTED, reasonCode = ReasonCode.RECENT_WRITE_GUARD
            ))
        }
        val snapshot = counter.snapshot()
        assertEquals(64L, snapshot.totalBytes)
        assertEquals(32L, snapshot.buckets.filter { it.standardExternalCache }.sumOf { it.bytes })
    }
}
