package com.omniquest.app

import com.omniquest.app.cleaner.*
import com.omniquest.app.ui.cleaner.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class CleanerFlowTest {
    private fun snapshot(id: String, identity: String, connected: Boolean = true): CleanerUnifiedScanResult {
        val item = CleanerUiItem(id, UnifiedJunkCategory.APP_CACHE, "Example","dev.example",
            "sample","/sdcard/Android/data/dev.example/cache/sample",27,
            modifiedText="old",subTypeTag="cache",safety=SafetyLevel.SAFE_GREEN,reason="cache",impact="rebuild")
        return CleanerUnifiedScanResult(items=listOf(item), shizukuConnected=connected,
            itemMetadata=mapOf(id to ScannedItemMeta(item.path,300L,false,true,identity)))
    }

    @Test fun supplementalScanRespectsIdentityAndUserSelection() {
        val old = snapshot("A","10")
        val next = snapshot("B","10")
        assertEquals(setOf("B"),next.initialSelection(old,setOf("A")))
        assertTrue(next.initialSelection(old,emptySet()).isEmpty())
        assertTrue(snapshot("C","11").initialSelection(old,setOf("A")).isEmpty())
        assertTrue(snapshot("B","10",false).initialSelection(null,emptySet()).isEmpty())
        assertTrue(next.withoutPaths(setOf(next.items.single().path)).itemMetadata.isEmpty())
    }

    @Test fun changingRetentionRequiresRescan() {
        val initial = CleanerSettingsUi()
        assertTrue(initial.copy(cacheRetentionHours=6).changesScan(initial))
        assertTrue(initial.copy(logRetentionIndex=2).changesScan(initial))
        assertFalse(initial.copy(useRecycleBin=!initial.useRecycleBin).changesScan(initial))
    }

    @Test fun overviewWaitsForLastSamplerWithoutDelay() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val task = async {
            runOverviewChecks({ snapshot("A","1") }, { emptyList() }, {
                started.complete(Unit)
                gate.await()
                emptyList()
            }) {}
        }
        started.await()
        yield()
        assertFalse(task.isCompleted)
        gate.complete(Unit)
        assertTrue(task.await().unavailable.isEmpty())
    }

    @Test fun unavailableSensorAndCancelledWorkAreDistinct() = runBlocking {
        val report = runOverviewChecks({snapshot("A","1")},{error("unavailable")},{emptyList()}) {}
        assertEquals(listOf("设备状态 不可用"), report.unavailable)
        val never = CompletableDeferred<Unit>()
        val job = launch { runOverviewChecks({snapshot("A","1")},{never.await();emptyList()},{emptyList()}) {} }
        yield()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
    }

    @Test fun shortenedCacheRetentionAndDeduplication() {
        val counter = CoverageCounter(6)
        assertFalse(counter.eligible("active", 8, 6*3600000L-1))
        assertTrue(counter.eligible("old", 5, 6*3600000L))
        assertFalse(counter.eligible("old", 5, 6*3600000L))
        assertEquals(13L,counter.snapshot().cacheBytes)
    }
}
