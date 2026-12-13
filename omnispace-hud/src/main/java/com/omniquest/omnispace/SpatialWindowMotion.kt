package com.omniquest.omnispace

import com.meta.spatial.core.Entity
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.Vector3
import com.meta.spatial.toolkit.Scale
import com.meta.spatial.toolkit.Transform
import kotlin.math.abs
import kotlin.math.exp

/** Critically damped spring with an analytic integration step. */
internal class SpatialSpring(private val omega: Float, initial: Float = 0f) {
    var value = initial
        private set
    private var velocity = 0f

    fun reset(newValue: Float) {
        value = newValue
        velocity = 0f
    }

    fun advance(target: Float, dt: Float): Float {
        val delta = value - target
        val slope = velocity + omega * delta
        val decay = exp(-omega * dt)
        value = target + (delta + slope * dt) * decay
        velocity = (velocity - omega * slope * dt) * decay
        if (abs(value - target) < 0.002f && abs(velocity) < 0.015f) {
            value = target
            velocity = 0f
        }
        return value
    }
}

/** The animation pivot is independent of the entity manipulated by Interaction SDK. */
internal class SpatialWindowMotion(private val pivot: Entity) {
    private val spring = SpatialSpring(17f)

    private var lastValue = -1f
    private var lastLift = -1f
    private var lastProximity = -1f

    fun advance(open: Boolean, dt: Float, lift: Float = 0f, proximity: Float = 1f): Float {
        val value = spring.advance(if (open) 1f else 0f, dt).coerceIn(0f, 1f)
        if (value == lastValue && lift == lastLift && abs(proximity - lastProximity) < 0.005f) return value
        lastValue = value
        lastLift = lift
        lastProximity = proximity
        pivot.setComponents(
            Transform(Pose(Vector3(0f, 0f, 0.09f * (1f - value) - 0.014f * lift), Quaternion.fromEuler(1.5f * lift, 0f, 0f))),
            Scale(Vector3(proximity * (0.88f + 0.12f * value))),
        )
        return value
    }
}
