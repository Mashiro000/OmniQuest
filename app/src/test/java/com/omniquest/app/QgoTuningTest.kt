package com.omniquest.app

import com.omniquest.app.qgo.*
import com.omniquest.core.model.QuestModel
import org.junit.Assert.*
import org.junit.Test

class QgoTuningTest {
    private val game = "com.beatgames.beatsaber"
    private fun report(fps: Float, low: Float, temp: Float) = QgoSessionReport(
        packageName = game, appLabel = "Beat Saber", profileBadge = "HD", startTimeMs = 0, endTimeMs = 60000,
        sampleCount = 30, avgFps = fps, onePercentLowFps = low, minFps = low, maxSocTempC = temp,
        avgPowerWatts = 3f, startBatteryPercent = 90, endBatteryPercent = 88, targetHz = 100)

    @Test fun fourPlansPreserveLegacyAndSwitch() {
        val legacy = QgoGameProfile(game)
        val initial = QgoConfig(gameProfiles = mapOf(game to legacy))
        val full = (1..3).fold(initial) { cfg, i -> cfg.savePlan(legacy.copy(resolutionPercent = 100 + i), "p$i") }
        assertEquals(4, full.savedPlans.getValue(game).size)
        assertSame(full, full.savePlan(legacy, "fifth"))
        assertEquals(101, full.selectPlan(game, "p1").gameProfiles[game]?.resolutionPercent)
        assertEquals(legacy, full.selectPlan(game, "默认").gameProfiles[game])
        assertSame(full, full.selectPlan(game, "absent"))
        val reduced = full.removePlan(game, "p3")
        assertEquals(3, reduced.savedPlans.getValue(game).size)
        assertEquals(legacy, reduced.gameProfiles[game])
    }

    @Test fun adviceThresholdsAndMissingTelemetry() {
        assertEquals(QgoAdvice.HOT, report(82f, 70f, 72f).advice())
        assertEquals(QgoAdvice.SLOW, report(89f, 81f, 50f).advice())
        assertEquals(QgoAdvice.SLOW, report(99f, 74f, 58f).advice())
        assertNull(report(90f, 75f, 58f).advice())
        assertEquals(QgoAdvice.HEADROOM, report(98f, 75f, 58f).advice())
        assertNull(report(98f, 75f, 0f).advice())
        assertNull(report(0f, 0f, 44f).advice())
        assertNull(report(80f, 65f, 44f).copy(targetHz = null).advice())
    }

    @Test fun adoptionIsIdempotentAndPreservesLinks() {
        val session = report(80f, 78f, 75f)
        val cfg = QgoConfig(thermalGuardEnabled = false, sessionReports = listOf(session))
            .savePlan(QgoGameProfile(game, cleanOnLaunch = true), "Fast")
        val next = cfg.adoptAdvice(session.id)
        assertEquals(90, next.savedPlans.getValue(game).getValue("Fast").resolutionPercent)
        assertTrue(next.thermalGuardEnabled)
        assertEquals(true, next.gameProfiles[game]?.cleanOnLaunch)
        assertSame(next, next.adoptAdvice(session.id))
    }

    @Test fun recommendationsAndReadback() {
        assertEquals(QgoTier.PERFORMANCE, QgoPresetCatalog.recommendedTier(game))
        assertEquals(QgoTier.HD_PLUS, QgoPresetCatalog.recommendation("alternate.id", "Red Matter 2", QuestModel.QUEST_3)?.tier)
        assertNull(QgoPresetCatalog.recommendedTier("unknown.title"))
        assertFalse(verifiedProperties(mapOf("a" to ""), emptyMap()))
        assertFalse(verifiedProperties(mapOf("a" to "1"), mapOf("a" to "2")))
        assertTrue(verifiedProperties(mapOf("a" to "1"), mapOf("a" to "1")))
    }
}
