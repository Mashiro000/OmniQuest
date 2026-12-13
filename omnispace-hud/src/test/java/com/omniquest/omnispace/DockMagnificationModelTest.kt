package com.omniquest.omnispace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DockMagnificationModelTest {

    @Test
    fun hoveringCenterSlotMagnifiesTargetAndNeighborsSmoothly() {
        val centerU = DockMagnificationModel.slotNormalizedU[1]
        val weights = DockMagnificationModel.computeWeights(centerU)

        assertEquals(1.0f, weights[1], 0.001f)
        // Immediate neighbors should receive linked micro-magnification
        assertTrue("Left neighbor weight expected 0.25..0.65, got ${weights[0]}", weights[0] in 0.25f..0.65f)
        assertTrue("Right neighbor weight expected 0.25..0.65, got ${weights[2]}", weights[2] in 0.25f..0.65f)
        // Distant icons should fall off monotonically
        assertTrue(weights[3] < weights[2])
        assertTrue(weights[4] <= weights[3])
    }

    @Test
    fun pointerOutsideOrOnDividerClearsHover() {
        assertEquals(-1, DockMagnificationModel.hoveredIndexForU(null))
        assertEquals(-1, DockMagnificationModel.hoveredIndexForU(0.01f))
        assertEquals(-1, DockMagnificationModel.hoveredIndexForU(DockMagnificationModel.DIVIDER_U))
        val zeroWeights = DockMagnificationModel.computeWeights(null)
        assertTrue(zeroWeights.all { it == 0f })
    }

    @Test
    fun visualTargetDrivesScaleForwardZFloatAndNeighborSpread() {
        val pointerU = DockMagnificationModel.slotNormalizedU[1]
        val target = DockMagnificationModel.computeVisualTarget(1, springWeight = 1f, pointerU = pointerU)
        val rightNeighbor = DockMagnificationModel.computeVisualTarget(2, springWeight = 0.5f, pointerU = pointerU)
        val leftNeighbor = DockMagnificationModel.computeVisualTarget(0, springWeight = 0.5f, pointerU = pointerU)

        assertEquals(1f + DockMagnificationModel.MAX_SCALE_BOOST, target.scale, 0.001f)
        assertEquals(DockMagnificationModel.MAX_Z_LIFT_METERS, target.offsetZ, 0.0005f)
        assertTrue("Target icon should float forward (-Z) by 14-20mm", target.offsetZ in -0.020f..-0.014f)
        assertTrue("Target icon should lift slightly upward (+Y)", target.offsetY > 0.007f)
        // Neighbors nudge outward in opposite directions so magnified icons don't overlap
        assertTrue(leftNeighbor.offsetX < 0f)
        assertTrue(rightNeighbor.offsetX > 0f)
    }
}
