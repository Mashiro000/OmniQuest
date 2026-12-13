package com.omniquest.omnispace

import android.util.Log
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.SystemBase
import com.meta.spatial.core.Vector3
import com.meta.spatial.toolkit.Scale
import com.meta.spatial.toolkit.Transform
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The HUD anchor must be a root entity in the same reference space as the viewer.
 * The activity supplies the session lifecycle and hides the HUD when onPoseAvailable is false.
 */
class SpatialHudAdapter(
    private val hudAnchor: Entity,
    private val windowPanels: Map<Entity, Float>,
    private val canTrackViewer: () -> Boolean,
    private val isDraggingAnyWindow: () -> Boolean = { false },
    private val onPoseAvailable: (Boolean) -> Unit,
) : SystemBase() {
    private val follow = LazyFollowHudSystem()
    var isPoseAvailable = false
        private set
    private var nextTraceNanos = 0L
    private val windowScales = mutableMapOf<Entity, Float>()

    fun onReferenceSpaceChanged() {
        follow.reset()
        setPoseAvailable(false)
    }

    override fun execute() {
        val viewerPose = if (canTrackViewer()) getScene()?.getViewerPose() else null
        val head = viewerPose?.let {
            val norm = it.q.dot(it.q)
            if (!norm.isFinite() || norm !in 0.99f..1.01f) return@let null
            HeadSample(
                WorldVector(it.t.x.toDouble(), it.t.y.toDouble(), it.t.z.toDouble()),
                (it.q * Vector3(0f, 0f, 1f)).let { forward ->
                    WorldVector(forward.x.toDouble(), forward.y.toDouble(), forward.z.toDouble())
                },
            )
        }
        val now = System.nanoTime()
        val dragging = isDraggingAnyWindow()
        val pose = follow.update(head, now, paused = dragging)
        if (now >= nextTraceNanos) {
            nextTraceNanos = now + 50_000_000L
            if (Log.isLoggable(TRACE_TAG, Log.DEBUG) && head != null && pose != null) {
                val headYaw = Math.toDegrees(kotlin.math.atan2(head.forward.x, head.forward.z))
                Log.d(TRACE_TAG, "headYaw=$headYaw hudYaw=${Math.toDegrees(pose.yawRadians)} headY=${head.position.y} hudY=${pose.position.y} windowScales=${windowScales.values.joinToString()}")
            }
        }
        if (pose != null && viewerPose != null) {
            val p = pose.position
            val halfYaw = pose.yawRadians / 2.0
            val anchorPose = Pose(
                Vector3(p.x.toFloat(), p.y.toFloat(), p.z.toFloat()),
                Quaternion(cos(halfYaw).toFloat(), 0f, sin(halfYaw).toFloat(), 0f),
            )
            hudAnchor.setComponent(Transform(anchorPose))
            windowPanels.forEach { (panel, referenceDistance) ->
                val localPose = panel.getComponent<Transform>().transform
                val windowCenter = anchorPose * localPose.t
                val distance = (windowCenter - viewerPose.t).length()
                val safeRef = referenceDistance.coerceAtLeast(0.50f)
                // Keep angular size comfortable without shrinking panels excessively when pulled closer.
                val rawScale = (distance / safeRef).coerceIn(MIN_WINDOW_SCALE, MAX_WINDOW_SCALE)
                val quantized = (rawScale * 50f).roundToInt() / 50f
                val prev = windowScales[panel]
                if (prev == null || kotlin.math.abs(quantized - prev) >= SCALE_DEADBAND) {
                    windowScales[panel] = quantized
                    panel.setComponent(Scale(Vector3(quantized)))
                }
            }
        }

        setPoseAvailable(pose != null)
    }

    private fun setPoseAvailable(available: Boolean) {
        if (available != isPoseAvailable) {
            isPoseAvailable = available
            onPoseAvailable(available)
        }
    }

    private companion object {
        const val TRACE_TAG = "OmniSpaceFollow"
        // Keep near-field Dock and mid-field Home at stable physical sizes without shrinking abnormally.
        const val MIN_WINDOW_SCALE = 0.92f
        const val MAX_WINDOW_SCALE = 1.08f
        const val SCALE_DEADBAND = 0.02f
    }
}
