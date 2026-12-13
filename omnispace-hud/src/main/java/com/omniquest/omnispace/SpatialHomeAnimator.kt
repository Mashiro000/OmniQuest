package com.omniquest.omnispace

import kotlin.math.hypot

/** Grid geometry & true-3D tab transition constants aligned with HomeScreen.kt rhythm. */
data class SpatialHomeTransitionConfig(
    val cellWidthMeters: Float = 0.098f,
    val rowHeightMeters: Float = 0.102f,
    val iconSizeMeters: Float = 0.062f,
    val ringStaggerMs: Float = 42f,
    val switchOverlapMs: Float = 95f,
    val exitDurationMs: Float = 200f,
    /** Real 3D Z-axis retreat distance in meters (+Z is away from viewer). */
    val exitRetreatMeters: Float = 0.18f,
    /**
     * Real 3D Z-axis fly-in spawn offset in meters (-Z is toward the viewer's eyes,
     * matching 2D HomeScreen.kt where incoming icons fly in from near the eyes and drop onto Z = 0).
     */
    val enterStartMeters: Float = -0.24f,
    /** Real 3D Z-axis forward float distance on hover (-Z is toward viewer). */
    val hoverLiftMeters: Float = -0.018f,
    /** Subtle pitch tilt in degrees when hovered. */
    val hoverTiltDegrees: Float = 3.5f,
    val enterSpringOmega: Float = 15.0f,
    val hoverSpringOmega: Float = 22.0f,
)

data class GridSlotCoord(
    val slot: Int,
    val row: Int,
    val col: Int,
    val slotsInRow: Int,
    val gridDx: Float,
    val gridDy: Float,
    val radialDistance: Float,
)

/** Computed 3D local transform & visual parameters for one icon tile. */
data class SpatialTilePose(
    val x: Float,
    val y: Float,
    val z: Float,
    val scale: Float,
    val alpha: Float,
    val pitchDegrees: Float,
    val yawDegrees: Float,
    val blur: Float = 0f,
)

/**
 * Pure JVM math engine for the 13-slot (4-5-4) 3D Home Screen grid,
 * ring-staggered true-3D Z-depth tab transitions, and hover micro-tilt.
 */
object SpatialHomeAnimator {
    const val SLOTS_PER_PAGE = 13

    fun slotCoord(slot: Int): GridSlotCoord {
        val clamped = slot.coerceIn(0, SLOTS_PER_PAGE - 1)
        val row = when {
            clamped < 4 -> 0
            clamped < 9 -> 1
            else -> 2
        }
        val col = when (row) {
            0 -> clamped
            1 -> clamped - 4
            else -> clamped - 9
        }
        val slotsInRow = if (row == 1) 5 else 4
        val gridDx = (col + 0.5f) - (slotsInRow / 2f)
        // Row 0 is top (+Y), Row 1 is middle (0), Row 2 is bottom (-Y)
        val gridDy = (1 - row).toFloat()
        val radialDistance = hypot(gridDx, (row - 1).toFloat() * 1.12f)
        return GridSlotCoord(clamped, row, col, slotsInRow, gridDx, gridDy, radialDistance)
    }

    fun slotDistance(slot: Int): Float = slotCoord(slot).radialDistance

    /** Base (x, y) position in meters on the Home focal plane (Z = 0). */
    fun basePosition(slot: Int, config: SpatialHomeTransitionConfig = SpatialHomeTransitionConfig()): Pair<Float, Float> {
        val c = slotCoord(slot)
        return (c.gridDx * config.cellWidthMeters) to (c.gridDy * config.rowHeightMeters)
    }

    /** Ring-staggered delay in ms before an outgoing tile starts retreating along +Z. */
    fun exitDelayMs(slot: Int, config: SpatialHomeTransitionConfig = SpatialHomeTransitionConfig()): Float =
        slotDistance(slot) * config.ringStaggerMs * 0.35f

    /** Ring-staggered delay in ms before an incoming tile starts emerging from +Z. */
    fun enterDelayMs(
        slot: Int,
        isCategorySwitch: Boolean,
        config: SpatialHomeTransitionConfig = SpatialHomeTransitionConfig(),
    ): Float {
        val base = if (isCategorySwitch) config.switchOverlapMs else 20f
        return base + slotDistance(slot) * config.ringStaggerMs
    }

    /**
     * Computes an outgoing tile's 3D pose at [elapsedMs] after the tab switch began.
     * Moves backward along +Z (0 -> +exitRetreatMeters), converges slightly toward center,
     * scales down, and fades out smoothly.
     */
    fun computeExitPose(
        slot: Int,
        elapsedMs: Float,
        config: SpatialHomeTransitionConfig = SpatialHomeTransitionConfig(),
    ): SpatialTilePose {
        val (baseX, baseY) = basePosition(slot, config)
        val delay = exitDelayMs(slot, config)
        val rawT = ((elapsedMs - delay) / config.exitDurationMs).coerceIn(0f, 1f)
        // FastOutLinearIn acceleration curve matching HomeScreen.kt
        val eased = rawT * rawT
        val alpha = (1f - eased).coerceIn(0f, 1f)
        return SpatialTilePose(
            x = baseX * (1f - 0.22f * eased),
            y = baseY * (1f - 0.20f * eased),
            z = config.exitRetreatMeters * eased,
            scale = (1f - 0.28f * eased).coerceIn(0.68f, 1f),
            alpha = alpha,
            pitchDegrees = 0f,
            yawDegrees = 0f,
            blur = 0.030f * eased,
        )
    }

    /** Total duration in ms until the farthest outgoing tile finishes retreating. */
    fun totalExitDurationMs(config: SpatialHomeTransitionConfig = SpatialHomeTransitionConfig()): Float {
        var maxEnd = 0f
        for (slot in 0 until SLOTS_PER_PAGE) {
            val end = exitDelayMs(slot, config) + config.exitDurationMs
            if (end > maxEnd) maxEnd = end
        }
        return maxEnd
    }

    /**
     * Computes an incoming/resting tile's 3D pose from its spring [enterProgress] (0..1)
     * and [hoverLift] (0..1).
     * Matches 2D HomeScreen.kt: incoming icons fly in from near the viewer's eyes (-Z, spread wide,
     * larger scale) and drop cleanly into the final focal plane (Z = 0).
     */
    fun computeEnterPose(
        slot: Int,
        enterProgress: Float,
        hoverLift: Float = 0f,
        config: SpatialHomeTransitionConfig = SpatialHomeTransitionConfig(),
    ): SpatialTilePose {
        val coord = slotCoord(slot)
        val (baseX, baseY) = basePosition(slot, config)
        val e = enterProgress.coerceIn(0f, 1.15f)
        val inv = (1f - e).coerceAtLeast(0f)
        val lift = hoverLift.coerceIn(0f, 1f)

        val z = config.enterStartMeters * inv + config.hoverLiftMeters * lift
        val x = baseX * (1f + 0.34f * inv)
        val y = baseY * (1f + 0.30f * inv) + 0.004f * lift
        val flyScale = (1f + (0.30f + 0.04f * coord.radialDistance) * inv).coerceIn(0.80f, 1.65f)
        val scale = flyScale * (1f + 0.08f * lift)
        val alpha = (e * 1.45f).coerceIn(0f, 1f)
        // Subtle inward yaw tilt toward center + slight upward pitch on hover
        val yawDeg = -coord.gridDx * 1.4f * lift
        val pitchDeg = config.hoverTiltDegrees * lift
        val blur = 0.028f * inv * inv

        return SpatialTilePose(
            x = x,
            y = y,
            z = z,
            scale = scale,
            alpha = alpha,
            pitchDegrees = pitchDeg,
            yawDegrees = yawDeg,
            blur = blur,
        )
    }

    /**
     * Computes a tile's 3D pose during horizontal page dragging / page switching.
     * Matches 2D HomeScreen.kt horizontal swipe + middle-row parallax, while adding true 3D
     * left/right edge disappearance (retreating into +Z depth, curving inward in yaw, shrinking,
     * and smoothly fading out at the edges).
     *
     * @param pageOffset 0f = settled on current page, -1f = one full page left, +1f = one full page right.
     */
    fun computePageSlidePose(
        slot: Int,
        pageOffset: Float,
        hoverLift: Float = 0f,
        config: SpatialHomeTransitionConfig = SpatialHomeTransitionConfig(),
    ): SpatialTilePose {
        val coord = slotCoord(slot)
        val (baseX, baseY) = basePosition(slot, config)
        val pageSpan = config.cellWidthMeters * 4.85f
        val middleRowExtra = if (coord.row == 1) pageOffset * config.cellWidthMeters * 0.28f else 0f
        val x = baseX + pageOffset * pageSpan + middleRowExtra

        // Left & right edge 3D retreat zone
        val edgeStartX = config.cellWidthMeters * 2.15f
        val edgeEndX = config.cellWidthMeters * 3.35f
        val absX = kotlin.math.abs(x)
        val edge = ((absX - edgeStartX) / (edgeEndX - edgeStartX).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
        val fade = edge * edge * (3f - 2f * edge) // smoothstep matching HomeScreen.kt

        val lift = hoverLift.coerceIn(0f, 1f) * (1f - fade)
        val z = 0.26f * fade + config.hoverLiftMeters * lift
        val y = baseY + 0.004f * lift
        val scale = (1f - 0.36f * fade).coerceIn(0.55f, 1f) * (1f + 0.08f * lift)
        val alpha = (1f - fade).coerceIn(0f, 1f)
        val edgeYaw = if (x >= 0f) -28f * fade else 28f * fade
        val hoverYaw = -coord.gridDx * 1.4f * lift
        val pitchDeg = config.hoverTiltDegrees * lift

        return SpatialTilePose(
            x = x,
            y = y,
            z = z,
            scale = scale,
            alpha = alpha,
            pitchDegrees = pitchDeg,
            yawDegrees = edgeYaw + hoverYaw,
            blur = 0.034f * fade,
        )
    }

    /**
     * Hit-tests normalized panel coordinates (u in [0..1] left->right, v in [0..1] top->bottom)
     * on a gesture plane of size [planeWidthMeters] x [planeHeightMeters] against the 13-slot grid.
     * Returns the hit slot index (0..12), or -1 if outside all icon hit radii.
     */
    fun hitTestSlot(
        u: Float,
        v: Float,
        planeWidthMeters: Float,
        planeHeightMeters: Float,
        itemCount: Int,
        config: SpatialHomeTransitionConfig = SpatialHomeTransitionConfig(),
    ): Int {
        if (u !in 0f..1f || v !in 0f..1f || itemCount <= 0) return -1
        val px = (u - 0.5f) * planeWidthMeters
        val py = (0.5f - v) * planeHeightMeters
        val hitRadius = (config.iconSizeMeters * 0.64f)
        val hitRadiusSq = hitRadius * hitRadius
        var bestSlot = -1
        var bestDistSq = hitRadiusSq
        val limit = itemCount.coerceAtMost(SLOTS_PER_PAGE)
        for (slot in 0 until limit) {
            val (bx, by) = basePosition(slot, config)
            val dx = px - bx
            val dy = py - by
            val dSq = dx * dx + dy * dy
            if (dSq <= bestDistSq) {
                bestDistSq = dSq
                bestSlot = slot
            }
        }
        return bestSlot
    }
}
