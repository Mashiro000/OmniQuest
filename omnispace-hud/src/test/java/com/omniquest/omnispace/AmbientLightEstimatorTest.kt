package com.omniquest.omnispace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class AmbientLightEstimatorTest {

    private fun solidGrid(r: Float, g: Float, b: Float, w: Int = 32, h: Int = 18): FloatArray {
        val out = FloatArray(w * h * 3)
        var i = 0
        repeat(w * h) {
            out[i++] = r
            out[i++] = g
            out[i++] = b
        }
        return out
    }

    @Test
    fun darkAndBrightRoomsMapToComfortableBrightnessGain() {
        val darkSample = AmbientLightAnalyzer.analyzeRgbGrid(solidGrid(0.04f, 0.04f, 0.05f), 32, 18)
        val brightSample = AmbientLightAnalyzer.analyzeRgbGrid(solidGrid(0.95f, 0.96f, 0.94f), 32, 18)

        val darkGain = AmbientLightAnalyzer.luminanceToBrightnessGain(darkSample.luminance)
        val brightGain = AmbientLightAnalyzer.luminanceToBrightnessGain(brightSample.luminance)

        assertTrue("Dark room should dim softly (~0.70-0.80), got $darkGain", darkGain in 0.70f..0.82f)
        assertTrue("Bright room should lift softly (~1.08-1.15), got $brightGain", brightGain in 1.06f..1.15f)
        assertTrue(brightGain > darkGain)
    }

    @Test
    fun warmAndCoolRoomsProduceSubtleAmbientTint() {
        val warm = AmbientLightAnalyzer.analyzeRgbGrid(solidGrid(0.95f, 0.72f, 0.45f), 32, 18)
        val cool = AmbientLightAnalyzer.analyzeRgbGrid(solidGrid(0.55f, 0.78f, 0.98f), 32, 18)

        // Warm room should tint slightly red/amber > blue, while staying subtle (never garish)
        assertTrue(warm.ambientTint.x > warm.ambientTint.z)
        assertTrue(warm.ambientTint.z >= 0.85f)

        // Cool room should tint slightly blue > red, while staying subtle
        assertTrue(cool.ambientTint.z > cool.ambientTint.x)
        assertTrue(cool.ambientTint.x >= 0.85f)
    }

    @Test
    fun dominantLightDirectionReflectsBrightWindowSide() {
        val w = 32
        val h = 18
        val leftBright = FloatArray(w * h * 3)
        var idx = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val v = if (x < 8 && y < 6) 1.0f else 0.08f
                leftBright[idx++] = v
                leftBright[idx++] = v
                leftBright[idx++] = v
            }
        }
        val sample = AmbientLightAnalyzer.analyzeRgbGrid(leftBright, w, h)
        // Bright source on left (nx < 0) means light travels toward +X
        assertTrue("Expected +X light travel from left window, got ${sample.lightDirection.x}", sample.lightDirection.x > 0.15f)
        // Light travels downward (-Y)
        assertTrue("Expected -Y downward light travel, got ${sample.lightDirection.y}", sample.lightDirection.y < -0.4f)
        val len = sqrt(
            sample.lightDirection.x * sample.lightDirection.x +
                sample.lightDirection.y * sample.lightDirection.y +
                sample.lightDirection.z * sample.lightDirection.z,
        )
        assertEquals(1f, len, 0.01f)
    }

    @Test
    fun emaSmootherPreventsFlickerAndConvergesSmoothly() {
        val smoother = AmbientLightSmoother(timeConstantSeconds = 0.55f)
        val target = AmbientLightSample(
            luminance = 0.92f,
            ambientTint = LightVec3(1.0f, 0.95f, 0.90f),
            lightDirection = AmbientLightAnalyzer.normalize(0.4f, -0.8f, -0.4f),
            source = AmbientLightSource.PASSTHROUGH_CAMERA,
        )
        val initialLum = smoother.state.luminance
        val step1 = smoother.update(target, 0.05f)
        // After 50 ms, should move only a small fraction (no sudden flash)
        assertTrue(step1.luminance > initialLum)
        assertTrue(step1.luminance < 0.62f)

        var latest = step1
        repeat(40) {
            latest = smoother.update(target, 0.05f)
        }
        // After 2.05 s, should have converged closely to target luminance
        assertEquals(target.luminance, latest.luminance, 0.03f)
        assertEquals(AmbientLightSource.PASSTHROUGH_CAMERA, latest.source)
    }

    @Test
    fun contactShadowExpandsAndSoftensOnHoverLift() {
        val light = AmbientLightState(
            luminance = 0.65f,
            lightDirection = LightVec3(0.4f, -0.8f, -0.45f),
        )
        val resting = SpatialIconLighting.computeShadowVisual(light, hoverLift = 0f, iconAlpha = 1f)
        val lifted = SpatialIconLighting.computeShadowVisual(light, hoverLift = 1f, iconAlpha = 1f)

        assertTrue("Shadow should expand when icon lifts", lifted.scale > resting.scale)
        assertTrue("Shadow should soften when icon lifts", lifted.alpha < resting.alpha)
        assertTrue("Shadow should shift farther along light X when lifted", lifted.offsetX > resting.offsetX)
    }

    @Test
    fun sceneLightingThrottleSuppressesPerFrameSpam() {
        val throttle = SceneLightingThrottle(minIntervalMs = 120L, lumEpsilon = 0.008f)
        val steady = AmbientLightState(luminance = 0.50f, brightnessGain = 0.96f)
        assertTrue(throttle.shouldApply(steady, 1000L))
        // Same state on next frame & even after 500 ms -> suppressed
        assertTrue(!throttle.shouldApply(steady, 1016L))
        assertTrue(!throttle.shouldApply(steady, 1500L))
        // Tiny sub-epsilon drift -> suppressed
        assertTrue(!throttle.shouldApply(steady.copy(luminance = 0.503f), 1600L))
        // Meaningful change within minInterval -> suppressed until interval passes
        val brighter = steady.copy(luminance = 0.65f, brightnessGain = 1.04f)
        assertTrue(!throttle.shouldApply(brighter, 1050L))
        // Meaningful change after minInterval -> applied
        assertTrue(throttle.shouldApply(brighter, 1700L))
        assertEquals(2, throttle.applyCount)
    }
}
