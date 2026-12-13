package com.omniquest.app.phonecast

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneCastModelsTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun legacyPhoneCastConfigJsonDeserializesSafely() {
        val legacyJson = """
            {
              "maxSize": 1280,
              "defaultDpi": 200,
              "defaultAspectMode": "TABLET_4_3",
              "appProfiles": {
                "com.autonavi.minimap": {
                  "packageName": "com.autonavi.minimap",
                  "aspectMode": "LANDSCAPE_16_9",
                  "customDpi": 200,
                  "reloadAppOnDpiChange": true
                },
                "com.example.reader": {
                  "packageName": "com.example.reader",
                  "aspectMode": "PORTRAIT_9_16",
                  "customDpi": 160
                }
              }
            }
        """.trimIndent()

        val config = json.decodeFromString<PhoneCastConfig>(legacyJson)
        val amapProfile = config.appProfiles["com.autonavi.minimap"]
        val readerProfile = config.appProfiles["com.example.reader"]

        assertEquals(PhoneAspectMode.TABLET_4_3, config.defaultAspectMode)
        assertEquals(PhoneAspectMode.LANDSCAPE_16_9, amapProfile?.aspectMode)
        assertEquals(200, amapProfile?.customDpi)
        assertEquals(PhoneAspectMode.PORTRAIT_9_16, readerProfile?.aspectMode)
        assertEquals(160, readerProfile?.customDpi)
    }

    @Test
    fun defaultAspectModeIsFlexWindow() {
        assertEquals(PhoneAspectMode.FLEX_WINDOW, PhoneCastConfig().defaultAspectMode)
        assertEquals(PhoneAspectMode.FLEX_WINDOW, PhoneAppWindowProfile("com.example.app").aspectMode)
    }
}
