package com.omniquest.omnispace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OmniSpaceGrabAndFloorScanTest {

    @Test
    fun `lazy follow freezes pose while paused during grab and resumes smoothly`() {
        val follow = LazyFollowHudSystem()
        val t0 = 1_000_000_000L
        val initialHead = HeadSample(WorldVector(0.0, 1.5, 0.0), WorldVector(0.0, 0.0, 1.0))
        val p0 = follow.update(initialHead, t0, paused = false)
        assertNotNull(p0)

        // Turn head 45 degrees right while grabbing (paused = true) -> HUD anchor must stay frozen
        val turnedHead = HeadSample(WorldVector(0.25, 1.55, -0.1), WorldVector(0.7071, 0.0, 0.7071))
        val pPaused = follow.update(turnedHead, t0 + 50_000_000L, paused = true)
        assertEquals(p0, pPaused)

        // Release grab (paused = false) -> anchor begins smoothly chasing the new head pose
        val pResumed = follow.update(turnedHead, t0 + 66_000_000L, paused = false)
        assertNotNull(pResumed)
        assertTrue("Expected yaw to start moving toward turned head on release", pResumed!!.yawRadians > p0!!.yawRadians)
        assertTrue("Expected horizontal x to interpolate smoothly", pResumed.position.x > p0.position.x)
    }

    @Test
    fun `spatial spring settles to exact 1_0 without scale distortion`() {
        val spring = SpatialSpring(17f)
        var value = 0f
        repeat(60) {
            value = spring.advance(1f, 0.016f)
        }
        assertEquals(1f, value, 0.001f)
    }

    @Test
    fun `floor height band and normal filter reject walls and furniture`() {
        assertTrue(FloorDepthCoverageModel.isWithinFloorHeightBand(0.0f))
        assertTrue(FloorDepthCoverageModel.isWithinFloorHeightBand(0.05f))
        assertTrue(FloorDepthCoverageModel.isWithinFloorHeightBand(-0.07f))
        assertFalse(FloorDepthCoverageModel.isWithinFloorHeightBand(0.10f))
        assertFalse(FloorDepthCoverageModel.isWithinFloorHeightBand(0.75f)) // table top
        assertFalse(FloorDepthCoverageModel.isWithinFloorHeightBand(2.40f)) // ceiling

        assertTrue(FloorDepthCoverageModel.isFloorNormal(0.99f))
        assertTrue(FloorDepthCoverageModel.isFloorNormal(0.86f))
        assertFalse(FloorDepthCoverageModel.isFloorNormal(0.0f))  // vertical wall
        assertFalse(FloorDepthCoverageModel.isFloorNormal(-0.99f)) // downward ceiling
    }

    @Test
    fun `floor reach estimator responds to head pitch and formats badge`() {
        val levelReach = FloorDepthCoverageModel.estimateInstantFloorReachMeters(headY = 1.5f, forwardY = 0f)
        assertEquals(FloorDepthCoverageModel.MAX_SENSOR_RANGE_METERS, levelReach, 0.01f)

        val steepDownReach = FloorDepthCoverageModel.estimateInstantFloorReachMeters(headY = 1.5f, forwardY = -0.90f)
        assertTrue("Looking steeply down should yield shorter reach", steepDownReach < levelReach)

        val skyReach = FloorDepthCoverageModel.estimateInstantFloorReachMeters(headY = 1.5f, forwardY = 0.85f)
        assertEquals(0f, skyReach, 0.001f)

        val activeLabel = FloorScanUiState(
            enabled = true,
            hasPermission = true,
            status = FloorScanStatus.ACTIVE,
            reachMeters = 4.12f,
        ).badgeLabel()
        assertEquals("地面实时扫描 · 最远 4.1 m", activeLabel)

        val permLabel = FloorScanUiState(
            enabled = true,
            hasPermission = false,
            status = FloorScanStatus.NEEDS_PERMISSION,
        ).badgeLabel()
        assertEquals("地面扫描需场景权限 · 点击授权", permLabel)
    }
}
