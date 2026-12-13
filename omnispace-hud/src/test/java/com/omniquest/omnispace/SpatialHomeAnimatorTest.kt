package com.omniquest.omnispace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialHomeAnimatorTest {

    @Test
    fun ringStaggerIncreasesFromCenterToOuterCorners() {
        val centerDist = SpatialHomeAnimator.slotDistance(6) // row 1, col 2 (center of 5)
        val innerDist = SpatialHomeAnimator.slotDistance(5)  // row 1, col 1
        val cornerDist = SpatialHomeAnimator.slotDistance(0) // row 0, col 0

        assertEquals(0f, centerDist, 0.001f)
        assertTrue(innerDist > centerDist)
        assertTrue(cornerDist > innerDist)

        assertTrue(SpatialHomeAnimator.exitDelayMs(0) > SpatialHomeAnimator.exitDelayMs(6))
        assertTrue(SpatialHomeAnimator.enterDelayMs(0, true) > SpatialHomeAnimator.enterDelayMs(6, true))
    }

    @Test
    fun exitPoseRetreatsAlongPositiveZAndConverges() {
        val config = SpatialHomeTransitionConfig()
        val start = SpatialHomeAnimator.computeExitPose(slot = 0, elapsedMs = 0f, config = config)
        val mid = SpatialHomeAnimator.computeExitPose(
            slot = 0,
            elapsedMs = SpatialHomeAnimator.exitDelayMs(0, config) + config.exitDurationMs * 0.5f,
            config = config,
        )
        val end = SpatialHomeAnimator.computeExitPose(
            slot = 0,
            elapsedMs = SpatialHomeAnimator.exitDelayMs(0, config) + config.exitDurationMs + 5f,
            config = config,
        )

        assertEquals(0f, start.z, 0.001f)
        assertEquals(1f, start.alpha, 0.001f)
        assertTrue("Mid exit should retreat along +Z", mid.z > 0.03f)
        assertTrue("End exit should reach full +Z retreat (0.15-0.28m)", end.z in 0.15f..0.28f)
        assertEquals(0f, end.alpha, 0.001f)
        assertTrue("End exit should shrink", end.scale < 0.80f)
        // Outer corner converges closer to center (|end.x| < |start.x|)
        assertTrue(kotlin.math.abs(end.x) < kotlin.math.abs(start.x))
    }

    @Test
    fun enterPoseFliesInFromViewerEyesAndFloatsForwardOnHover() {
        val config = SpatialHomeTransitionConfig()
        val initial = SpatialHomeAnimator.computeEnterPose(slot = 6, enterProgress = 0f, hoverLift = 0f, config = config)
        val settled = SpatialHomeAnimator.computeEnterPose(slot = 6, enterProgress = 1f, hoverLift = 0f, config = config)
        val hovered = SpatialHomeAnimator.computeEnterPose(slot = 6, enterProgress = 1f, hoverLift = 1f, config = config)

        // Fly-in starts closer to viewer's eyes (-Z) and larger, then drops onto Z = 0
        assertTrue("Initial enter should spawn near viewer (-Z), got ${initial.z}", initial.z < -0.20f)
        assertTrue("Initial enter should start slightly larger like 2D fly-in", initial.scale > 1.20f)
        assertEquals(0f, initial.alpha, 0.001f)

        assertEquals(0f, settled.z, 0.001f)
        assertEquals(1f, settled.alpha, 0.001f)
        assertEquals(1f, settled.scale, 0.001f)

        assertTrue("Hover should float forward along -Z by 16-24mm", hovered.z in -0.024f..-0.016f)
        assertTrue("Hover should apply subtle pitch tilt", hovered.pitchDegrees > 2.0f)
        assertTrue("Hover should scale up subtly", hovered.scale > 1.05f)
    }

    @Test
    fun gesturePlaneHitTestMapsCenterToSlot6() {
        val config = SpatialHomeTransitionConfig()
        val centerSlot = SpatialHomeAnimator.hitTestSlot(0.5f, 0.5f, 0.54f, 0.33f, 13, config)
        assertEquals(6, centerSlot)
        assertEquals(-1, SpatialHomeAnimator.hitTestSlot(0.01f, 0.01f, 0.54f, 0.33f, 13, config))
    }

    @Test
    fun horizontalPageSlideRetreatsIntoPositiveZAtEdges() {
        val config = SpatialHomeTransitionConfig()
        val centered = SpatialHomeAnimator.computePageSlidePose(slot = 6, pageOffset = 0f, config = config)
        val nearEdge = SpatialHomeAnimator.computePageSlidePose(slot = 6, pageOffset = 0.55f, config = config)
        val pastEdge = SpatialHomeAnimator.computePageSlidePose(slot = 6, pageOffset = 0.85f, config = config)

        assertEquals(0f, centered.z, 0.001f)
        assertEquals(1f, centered.alpha, 0.001f)
        assertEquals(0f, centered.blur, 0.0001f)
        assertTrue("Edge tile should retreat backward into +Z depth", nearEdge.z > 0.03f)
        assertTrue("Edge tile should have continuous blur > 0", nearEdge.blur > 0.004f)
        assertTrue("Edge tile should curve inward in yaw", nearEdge.yawDegrees < -3f)
        assertTrue("Past edge tile should fade out completely", pastEdge.alpha <= 0.02f)
        assertTrue("Past edge tile should reach full continuous blur", pastEdge.blur > nearEdge.blur)
        assertTrue("Past edge tile should retreat deeply along +Z", pastEdge.z >= 0.20f)
    }
}
