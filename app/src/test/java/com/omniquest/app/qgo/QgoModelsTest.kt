package com.omniquest.app.qgo

import com.omniquest.core.model.QuestModel
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QgoModelsTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun legacyProfileJsonDeserializesWithSafeDefaults() {
        val legacyJson = """
            {
              "packageName": "com.beatgames.beatsaber",
              "tier": "HD",
              "resolutionPercent": 130,
              "refreshRateHz": 90
            }
        """.trimIndent()

        val profile = json.decodeFromString<QgoGameProfile>(legacyJson)
        assertEquals("com.beatgames.beatsaber", profile.packageName)
        assertEquals(QgoTier.HD, profile.tier)
        assertEquals(130, profile.resolutionPercent)
        assertEquals(QgoSharpeningMode.DEFAULT, profile.sharpeningMode)
        assertFalse(profile.disableDrs)
        assertFalse(profile.disableAppSw)
    }

    @Test
    fun newStabilityFieldsRoundTripAndCompactSummary() {
        val profile = QgoGameProfile(
            packageName = "com.test.vr",
            tier = QgoTier.PERFORMANCE,
            resolutionPercent = 90,
            refreshRateHz = 120,
            sharpeningMode = QgoSharpeningMode.SUPER_RES,
            disableDrs = true,
            disableAppSw = true
        )

        val encoded = json.encodeToString(profile)
        val decoded = json.decodeFromString<QgoGameProfile>(encoded)
        assertEquals(QgoSharpeningMode.SUPER_RES, decoded.sharpeningMode)
        assertTrue(decoded.disableDrs)
        assertTrue(decoded.disableAppSw)

        val summary = decoded.compactSummary()
        assertTrue(summary.contains("90%"))
        assertTrue(summary.contains("120Hz"))
        assertTrue(summary.contains("超采样"))
        assertTrue(summary.contains("禁DRS"))
        assertTrue(summary.contains("禁AppSW"))
    }

    @Test
    fun sharpeningModeMapsToVerifiedLayerFilterValues() {
        assertEquals("", QgoSharpeningMode.DEFAULT.propValue)
        assertEquals("0", QgoSharpeningMode.OFF.propValue)
        assertEquals("4", QgoSharpeningMode.CAS.propValue)
        assertEquals("2", QgoSharpeningMode.SUPER_RES.propValue)
    }

    @Test
    fun presetCatalogConfiguresQuest3TiersAppropriately() {
        val perf = QgoPresetCatalog.buildTierProfile("com.game", QgoTier.PERFORMANCE, QuestModel.QUEST_3)
        assertEquals(90, perf.resolutionPercent)
        assertEquals(QgoSharpeningMode.SUPER_RES, perf.sharpeningMode)
        assertTrue(perf.disableDrs)
        assertTrue(perf.disableAppSw)

        val balanced = QgoPresetCatalog.buildTierProfile("com.game", QgoTier.BALANCED, QuestModel.QUEST_3)
        assertEquals(QgoSharpeningMode.CAS, balanced.sharpeningMode)
        assertFalse(balanced.disableDrs)

        val hd = QgoPresetCatalog.buildTierProfile("com.game", QgoTier.HD, QuestModel.QUEST_3)
        assertEquals(QgoSharpeningMode.SUPER_RES, hd.sharpeningMode)
        assertTrue(hd.disableDrs)

        val orig = QgoPresetCatalog.buildTierProfile("com.game", QgoTier.ORIGINAL, QuestModel.QUEST_3)
        assertEquals(QgoSharpeningMode.DEFAULT, orig.sharpeningMode)
        assertFalse(orig.disableDrs)
        assertFalse(orig.disableAppSw)
    }
}
