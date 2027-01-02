package com.omniquest.app.overview

import com.omniquest.app.omniguard.GuardAppEntry
import com.omniquest.app.omniguard.GuardBatchSummary
import com.omniquest.app.omniguard.GuardProtectionReason
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SmartCareGuardTest {
    @Test fun classificationPrefersProtectionOverGameAndUsageHints() {
        val self = "studio.self"
        val pkg = "studio.game"
        assertEquals(StartupAdvice.DISABLE, StartupAuditScanner.classify(pkg, "Game", self, game = true).advice)
        assertEquals(StartupAdvice.DISABLE, StartupAuditScanner.classify(pkg, "App", self, infrequentSideload = true).advice)
        assertEquals(StartupAdvice.DISABLE, StartupAuditScanner.classify(pkg, "文件管理", self).advice)
        assertEquals(StartupAdvice.KEEP, StartupAuditScanner.classify(pkg, "Cloud Sync", self, game = true).advice)
        for (reason in listOf("当前输入法", "已启用无障碍", "VPN", "投屏中", "音频播放中")) {
            val decision = StartupAuditScanner.classify(pkg, "Game", self, protectedReason = reason, game = true)
            assertEquals(StartupAdvice.KEEP, decision.advice)
            assertTrue(decision.locked)
            assertEquals(reason, decision.reason)
        }
        for (core in listOf(self, "com.oculus.vrshell", "com.meta.shell.env", "com.android.systemui", "android")) {
            val decision = StartupAuditScanner.classify(core, "Game", self, game = true)
            assertEquals(StartupAdvice.CORE, decision.advice)
            assertTrue(decision.locked)
        }
    }

    @Test fun unsupportedAppOpsNeverReportsSuccess() {
        assertNull(StartupAuditScanner.deniedPackages("Error: unknown operation BOOT_COMPLETED"))
        assertNull(StartupAuditScanner.deniedPackages(null))
        assertEquals(setOf("app.one", "app.two"), StartupAuditScanner.deniedPackages("app.one\napp.two"))
    }

    @Test fun highMemoryOnlyIncludesRunningUnmanagedBeyondThreshold() {
        val app = GuardAppEntry("studio.game", "Game", false, rssKb = 31L * 1024, isRunning = true)
        val candidates = listOf(app, app.copy(packageName = "studio.small", rssKb = 30L * 1024),
            app.copy(packageName = "studio.managed", isManaged = true),
            app.copy(packageName = "studio.idle", isRunning = false),
            app.copy(softProtectionReasons = listOf(GuardProtectionReason.VPN_SERVICE)),
            app.copy(isSystemApp = true), app.copy(isFrozen = true)) +
            GuardProtectionReason.entries.filterNot { it == GuardProtectionReason.NONE }.map { app.copy(protectionReason = it) }
        val report = GuardRecommendations.from(candidates, "studio.self", true)
        assertEquals(listOf(app), report.highMemory)
        assertEquals(3, report.unmanaged.size)
        assertEquals(1, report.managed.size)
        assertTrue(GuardRecommendations.from(candidates, "studio.self", false).unmanaged.isEmpty())
    }

    @Test fun oneTapUsesOnlySelectedPackagesAndSeparatesFailuresFromSkips() = runBlocking {
        val plan = SmartCarePlan(startupPackages = setOf("approved", "protected", "failed"), enrollPackages = setOf("approved"))
        val writes = mutableListOf<String>()
        val steps = SmartCareExecutor.guardSteps(plan, disable = {
            StartupAuditScanner.applyBatch(it, setOf("approved", "failed")) { pkg ->
                writes += pkg
                pkg != "failed"
            }
        }, enroll = {
            assertEquals(setOf("approved"), it)
            GuardBatchSummary("test", 1, 1, 0, 0, false, 100L * 1024, 150L * 1024, 0L,
                enrolledPackages = it, hibernatedPackages = it)
        })
        val report = SmartCareExecutor.runSteps(steps)
        assertEquals(listOf("approved", "failed"), writes)
        assertTrue(report.summary.contains("已核实 1 项，跳过 1 项，未确认 1 项"))
        assertTrue(report.summary.contains("已纳管 1 项，已休眠 1 项"))
        assertTrue(report.summary.contains("+50 MB"))
    }

    @Test fun previewAndFailedObservationNeverClaimMemoryGains() {
        val batch = GuardBatchSummary("test", 1, 0, 0, 1, false, 100L * 1024, 150L * 1024, 0L,
            observationError = "未读回")
        assertFalse(batch.careSummary().contains("+50 MB"))
        assertTrue(batch.copy(dryRun = true).careSummary().contains("仅预览"))
    }
}
