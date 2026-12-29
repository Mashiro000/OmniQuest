package com.omniquest.app.overview

import com.omniquest.app.cleaner.CleanerUnifiedScanResult
import com.omniquest.app.ui.cleaner.CleanerUiItem
import com.omniquest.app.ui.cleaner.SafetyLevel
import com.omniquest.app.ui.cleaner.UnifiedJunkCategory
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SmartCareTest {
    @Test fun timeoutAndDeniedAccessRemainLocal() = runBlocking {
        val slow = async { sample("自启", 25) { awaitCancellation() } }
        val denied = async { sample("应用") { throw SecurityException() } }
        val healthy = async { sample("设备") { 42 } }
        assertEquals("自启 超时", slow.await().issue)
        assertEquals("应用 不可用", denied.await().issue)
        assertEquals(42, healthy.await().value)
    }

    @Test fun fileTimeoutCancelsSharedScanAndNeverReusesOldInventory() = runBlocking {
        var stopped = false
        val timedOut = sampleFiles({ awaitCancellation() }, { stopped = true }, 25)
        assertTrue(stopped)
        assertNull(timedOut.value)
        val failed = sampleFiles({ throw SecurityException() }, { fail() })
        assertNull(failed.value)
        assertNotNull(failed.issue)
    }

    @Test fun preserveSpecialGameProfiles() {
        assertFalse(VrPerformanceAuditor.removable("__global__", "app.self"))
        assertFalse(VrPerformanceAuditor.removable("*", "app.self"))
        assertFalse(VrPerformanceAuditor.removable("app.self", "app.self"))
        assertTrue(VrPerformanceAuditor.removable("studio.game", "app.self"))
    }

    @Test fun classifyProfilesAgainstInstalledVrGames() {
        val audit = VrPerformanceAuditor.compare(
            setOf("normal", "tuned", "new"), setOf("tuned", "new", "stale"),
            setOf("gone", "normal", "tuned")
        )
        assertEquals(setOf("gone"), audit.deadProfiles)
        assertEquals(setOf("new"), audit.untunedGames)
    }

    @Test fun onlySafeCacheTypesAreRecommended() {
        val item = CleanerUiItem("id", UnifiedJunkCategory.APP_CACHE, "app", "pkg", "name", "path", 123,
            modifiedText = "", subTypeTag = "", safety = SafetyLevel.SAFE_GREEN, reason = "", impact = "")
        val questJunk = item.copy(id = "q1", category = UnifiedJunkCategory.QUEST_JUNK)
        val sysJunk = item.copy(id = "s1", category = UnifiedJunkCategory.SYSTEM_JUNK)
        val files = CleanerUnifiedScanResult(items = listOf(item, questJunk, sysJunk,
            item.copy(category = UnifiedJunkCategory.INSTALLER_JUNK),
            item.copy(category = UnifiedJunkCategory.UNINSTALL_RESIDUE),
            item.copy(matchedRuleId = "shader_cache"),
            item.copy(sizeBytes = 50L * 1024 * 1024),
            item.copy(safety = SafetyLevel.REVIEW_YELLOW),
            item.copy(isSystemTrimAction = true)))
        assertEquals(listOf(item, questJunk, sysJunk), SmartCareExecutor.recommended(files))
    }

    @Test fun failedProfileUpdateRestoresRemovedEntriesWithoutOverwritingNewerChanges() {
        var profiles = mapOf("gone" to 1, "edited" to 2)
        var first = true
        try {
            SmartCareExecutor.removeProfiles(mapOf("gone" to 1, "edited" to 1)) { transform ->
                profiles = transform(profiles)
                if (first) {
                    first = false
                    assertEquals(mapOf("edited" to 2), profiles)
                    profiles = profiles + ("added" to 3)
                    error("write failed")
                }
            }
            fail("更新失败应进入战报")
        } catch (_: IllegalStateException) {
            assertEquals(mapOf("gone" to 1, "edited" to 2, "added" to 3), profiles)
        }
    }

    @Test fun partialFailurePreservesOutcomesAndContinues() = runBlocking {
        val report = SmartCareExecutor.runSteps(linkedMapOf(
            "文件" to { "已处理 1 项" },
            "后台" to { error("未授权") },
            "配置" to { "已处理 2 项" }
        ))
        assertEquals(3, report.results.size)
        assertTrue(report.summary.contains("未授权"))
        assertTrue(report.summary.contains("已处理 2 项"))
    }

    @Test fun cancellationStopsFurtherActions() = runBlocking {
        var executed = false
        try {
            SmartCareExecutor.runSteps(linkedMapOf(
                "文件" to { throw CancellationException() },
                "配置" to { executed = true; "不应执行" }
            ))
            fail("未传播取消")
        } catch (_: CancellationException) {
            assertFalse(executed)
        }
    }
}
