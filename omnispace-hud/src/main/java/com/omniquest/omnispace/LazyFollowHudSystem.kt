package com.omniquest.omnispace

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.expm1

/** Spatial SDK world space in meters. +Y is up and headset-local forward is +Z. */
data class WorldVector(val x: Double, val y: Double, val z: Double) {
    internal fun isFinite() = x.isFinite() && y.isFinite() && z.isFinite()
}

data class HeadSample(val position: WorldVector, val forward: WorldVector)
data class HudPose(val position: WorldVector, val yawRadians: Double)

/** One instance per HUD. Call from the scene update thread. */
class LazyFollowHudSystem {
    private var pose: HudPose? = null
    private var previousTimeNanos: Long? = null
    private var verticalVelocity = 0.0
    private var chasing = false

    /** Call when the reference space changes or the user explicitly recenters the HUD. */
    fun reset() {
        pose = null
        previousTimeNanos = null
        verticalVelocity = 0.0
        chasing = false
    }

    /** Null means tracking is unavailable, or orientation cannot initialize the HUD. */
    fun update(head: HeadSample?, frameTimeNanos: Long, paused: Boolean = false): HudPose? {
        if (head == null || !head.position.isFinite() || !head.forward.isFinite()) {
            previousTimeNanos = null
            verticalVelocity = 0.0
            return null
        }

        val forward = head.forward
        val horizontalLengthSquared = forward.x * forward.x + forward.z * forward.z
        val headYaw = if (horizontalLengthSquared >= MIN_HORIZONTAL_LENGTH_SQUARED) {
            atan2(forward.x, forward.z)
        } else {
            null
        }

        val current = pose
        if (current == null) {
            val initial = HudPose(head.position, headYaw ?: return null)
            pose = initial
            previousTimeNanos = frameTimeNanos
            return initial
        }

        if (paused) {
            previousTimeNanos = frameTimeNanos
            verticalVelocity = 0.0
            return current
        }

        val previousTime = previousTimeNanos
        if (previousTime != null && frameTimeNanos <= previousTime) return current
        previousTimeNanos = frameTimeNanos
        if (previousTime == null) return current
        val dt = (frameTimeNanos - previousTime) * 1e-9
        if (dt > MAX_FRAME_GAP_SECONDS) {
            verticalVelocity = 0.0
            return current
        }

        val horizontalBlend = -expm1(-dt / HORIZONTAL_TIME_CONSTANT)
        val position = current.position
        val target = head.position

        // Exact critically damped spring step for a constant target during this frame.
        val offsetY = position.y - target.y
        val slope = verticalVelocity + VERTICAL_OMEGA * offsetY
        val decay = exp(-VERTICAL_OMEGA * dt)
        val y = target.y + (offsetY + slope * dt) * decay
        verticalVelocity = (verticalVelocity - VERTICAL_OMEGA * slope * dt) * decay

        val next = HudPose(
            WorldVector(
                position.x + (target.x - position.x) * horizontalBlend,
                y,
                position.z + (target.z - position.z) * horizontalBlend,
            ),
            advanceYaw(current.yawRadians, headYaw, dt),
        )
        pose = next
        return next
    }

    private fun advanceYaw(currentYaw: Double, targetYaw: Double?, dt: Double): Double {
        if (targetYaw == null) return currentYaw

        val delta = wrapAngle(targetYaw - currentYaw)
        if (!chasing && abs(delta) > START_ANGLE) chasing = true
        if (!chasing) return currentYaw

        // Shortest-arc interpolation of yaw equals quaternion SLERP around a common Y axis.
        val blend = -expm1(-dt / YAW_TIME_CONSTANT)
        val step = delta * blend
        if (abs(delta - step) < STOP_ANGLE) chasing = false
        return wrapAngle(currentYaw + step)
    }

    private fun wrapAngle(angle: Double): Double {
        // Inputs are differences or convex steps between already normalized angles.
        return when {
            angle >= PI -> angle - 2.0 * PI
            angle < -PI -> angle + 2.0 * PI
            else -> angle
        }
    }

    private companion object {
        const val START_ANGLE = PI / 6.0
        const val STOP_ANGLE = PI / 60.0
        const val HORIZONTAL_TIME_CONSTANT = 0.22
        const val YAW_TIME_CONSTANT = 0.28
        const val VERTICAL_OMEGA = 2.5
        const val MAX_FRAME_GAP_SECONDS = 0.25
        const val MIN_HORIZONTAL_LENGTH_SQUARED = 0.01
    }
}
