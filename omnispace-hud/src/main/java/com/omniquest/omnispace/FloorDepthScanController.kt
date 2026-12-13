package com.omniquest.omnispace

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.SpatialSDKExperimentalAPI
import com.meta.spatial.core.Vector3
import com.meta.spatial.core.Vector4
import com.meta.spatial.runtime.BlendMode
import com.meta.spatial.runtime.DepthTest
import com.meta.spatial.runtime.DepthWrite
import com.meta.spatial.runtime.EnvironmentDepthMode
import com.meta.spatial.runtime.MaterialSidedness
import com.meta.spatial.runtime.Scene
import com.meta.spatial.runtime.SceneMaterial
import com.meta.spatial.runtime.SceneMaterialAttribute
import com.meta.spatial.runtime.SceneMaterialDataType
import com.meta.spatial.toolkit.Mesh
import com.meta.spatial.toolkit.MeshCollision
import com.meta.spatial.toolkit.MeshCreationSystem
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.Visible
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.math.tan

/** Pure-JVM math helpers for real-time floor depth band filtering & coverage distance estimation. */
object FloorDepthCoverageModel {
    const val USE_SCENE_PERMISSION = "com.oculus.permission.USE_SCENE"
    const val FLOOR_BAND_METERS = 0.08f
    const val MIN_FLOOR_NORMAL_Y = 0.85f
    const val MAX_SENSOR_RANGE_METERS = 4.6f
    const val MIN_VALID_REACH_METERS = 0.6f

    fun isWithinFloorHeightBand(
        worldY: Float,
        floorY: Float = 0f,
        bandMeters: Float = FLOOR_BAND_METERS,
    ): Boolean = abs(worldY - floorY) < bandMeters

    fun isFloorNormal(
        normalY: Float,
        minNormalY: Float = MIN_FLOOR_NORMAL_Y,
    ): Boolean = normalY > minNormalY

    /**
     * Estimates the instantaneous floor depth coverage distance (in meters along XZ)
     * from the headset's height above LOCAL_FLOOR and vertical look pitch component [forwardY].
     */
    fun estimateInstantFloorReachMeters(
        headY: Float,
        forwardY: Float,
        maxRange: Float = MAX_SENSOR_RANGE_METERS,
    ): Float {
        val safeHeadY = headY.coerceIn(0.45f, 2.2f)
        val clampedForwardY = forwardY.coerceIn(-0.98f, 0.98f)
        // Approximate Quest 3 depth camera vertical half-FOV (~36 degrees)
        val pitchRad = kotlin.math.asin(clampedForwardY)
        val lowerRayPitch = pitchRad - Math.toRadians(36.0).toFloat()
        // If even the lower edge of the depth frustum points above the horizon, floor is out of view.
        if (lowerRayPitch >= -0.04f) return 0f

        val upperRayPitch = pitchRad + Math.toRadians(36.0).toFloat()
        val farFloorDist = if (upperRayPitch < -0.06f) {
            (safeHeadY / tan(-upperRayPitch)).coerceIn(MIN_VALID_REACH_METERS, maxRange)
        } else {
            // Horizon lies inside the depth frustum -> floor depth extends to the sensor's max effective range.
            maxRange
        }
        return farFloorDist.coerceIn(MIN_VALID_REACH_METERS, maxRange)
    }

    fun smoothReachMeters(previous: Float, target: Float, dtSeconds: Float): Float {
        if (target <= 0f) return (previous * exp(-4f * dtSeconds)).let { if (it < 0.05f) 0f else it }
        if (previous <= 0.05f) return target
        val alpha = 1f - exp(-6f * dtSeconds.coerceIn(0f, 0.1f))
        return previous + (target - previous) * alpha
    }
}

internal enum class FloorScanStatus {
    ACTIVE,
    PAUSED,
    NEEDS_PERMISSION,
    UNSUPPORTED,
}

internal data class FloorScanUiState(
    val enabled: Boolean = true,
    val hasPermission: Boolean = false,
    val status: FloorScanStatus = FloorScanStatus.NEEDS_PERMISSION,
    val reachMeters: Float = 0f,
) {
    fun badgeLabel(): String = when (status) {
        FloorScanStatus.ACTIVE -> if (reachMeters >= FloorDepthCoverageModel.MIN_VALID_REACH_METERS) {
            "地面实时扫描 · 最远 ${"%.1f".format(reachMeters)} m"
        } else {
            "地面实时扫描 · 探测中"
        }
        FloorScanStatus.PAUSED -> "地面扫描已关闭 · 点击开启"
        FloorScanStatus.NEEDS_PERMISSION -> "地面扫描需场景权限 · 点击授权"
        FloorScanStatus.UNSUPPORTED -> "当前设备不支持实时深度"
    }
}

/**
 * Controls official Meta Spatial SDK 0.15.0 [EnvironmentDepthMode.TEXTURE_ONLY] real-time floor scan
 * rendered with a gridless, additive-blended custom GLSL shader.
 */
@OptIn(SpatialSDKExperimentalAPI::class)
internal class FloorDepthScanController(
    private val context: Context,
    private val scene: Scene,
    private val meshSystem: MeshCreationSystem,
    private val hudAnchor: Entity,
    private val onUiStateChanged: (FloorScanUiState) -> Unit,
) {
    private var scanEntity: Entity? = null
    private var scanMaterial: SceneMaterial? = null
    private var enabled = true
    private var depthModeApplied = false
    private var supported = SceneMaterial.supportsCustomShaders()
    private var reachMeters = 0f
    private var elapsedSec = 0f
    private var lastReportedLabel = ""
    private var lastReportTimeSec = -10f

    init {
        createOverlayEntity()
        syncMode(forceLog = true)
    }

    fun hasScenePermission(): Boolean =
        context.checkSelfPermission(FloorDepthCoverageModel.USE_SCENE_PERMISSION) == PackageManager.PERMISSION_GRANTED

    fun isEnabled(): Boolean = enabled

    fun toggle(): Boolean {
        enabled = !enabled
        syncMode(forceLog = true)
        return enabled
    }

    fun setEnabled(enable: Boolean) {
        if (enabled == enable) return
        enabled = enable
        syncMode(forceLog = true)
    }

    fun onPermissionChanged() {
        syncMode(forceLog = true)
    }

    fun advance(dt: Float, viewerPose: Pose?, tracking: Boolean) {
        elapsedSec += dt
        val hasPerm = hasScenePermission()
        val active = supported && enabled && hasPerm && tracking

        if (active && viewerPose != null) {
            val forward = viewerPose.q * Vector3(0f, 0f, 1f)
            val instantReach = FloorDepthCoverageModel.estimateInstantFloorReachMeters(
                headY = viewerPose.t.y,
                forwardY = forward.y,
            )
            reachMeters = FloorDepthCoverageModel.smoothReachMeters(reachMeters, instantReach, dt)
            scanEntity?.setComponent(Transform(Pose(Vector3(viewerPose.t.x, FLOOR_OVERLAY_Y, viewerPose.t.z), Quaternion())))
            scanMaterial?.apply {
                setAttribute(
                    "scanParams",
                    Vector4(FLOOR_OVERLAY_Y, elapsedSec, FloorDepthCoverageModel.MAX_SENSOR_RANGE_METERS, 1f),
                )
                setAttribute(
                    "userPos",
                    Vector4(viewerPose.t.x, viewerPose.t.y, viewerPose.t.z, reachMeters),
                )
            }
        } else {
            reachMeters = FloorDepthCoverageModel.smoothReachMeters(reachMeters, 0f, dt)
            scanMaterial?.setAttribute(
                "scanParams",
                Vector4(0f, elapsedSec, FloorDepthCoverageModel.MAX_SENSOR_RANGE_METERS, 0f),
            )
        }

        scanEntity?.setComponent(Visible(active))

        // Throttle UI state emissions to ~4Hz or immediate on status change
        val state = buildUiState(hasPerm)
        val label = state.badgeLabel()
        if (label != lastReportedLabel && (elapsedSec - lastReportTimeSec >= 0.25f || statusChanged(label))) {
            lastReportedLabel = label
            lastReportTimeSec = elapsedSec
            onUiStateChanged(state)
        }
    }

    private fun statusChanged(newLabel: String): Boolean {
        val oldPrefix = lastReportedLabel.substringBefore('·')
        val newPrefix = newLabel.substringBefore('·')
        return oldPrefix != newPrefix
    }

    private fun syncMode(forceLog: Boolean = false) {
        val hasPerm = hasScenePermission()
        val shouldRunDepth = supported && enabled && hasPerm
        if (shouldRunDepth != depthModeApplied) {
            depthModeApplied = shouldRunDepth
            runCatching {
                scene.setEnvironmentDepthMode(
                    if (shouldRunDepth) EnvironmentDepthMode.OCCLUSION else EnvironmentDepthMode.OFF,
                )
                Log.i(
                    TAG,
                    "EnvironmentDepth mode -> ${if (shouldRunDepth) "OCCLUSION" else "OFF"} (hasPerm=$hasPerm, enabled=$enabled, supported=$supported)",
                )
            }.onFailure { err ->
                supported = false
                depthModeApplied = false
                Log.w(TAG, "EnvironmentDepth unsupported or failed to toggle", err)
            }
        } else if (forceLog) {
            Log.i(
                TAG,
                "EnvironmentDepth state: enabled=$enabled hasPerm=$hasPerm supported=$supported modeActive=$depthModeApplied",
            )
        }
        val state = buildUiState(hasPerm)
        lastReportedLabel = state.badgeLabel()
        lastReportTimeSec = elapsedSec
        onUiStateChanged(state)
    }

    private fun buildUiState(hasPerm: Boolean): FloorScanUiState {
        val status = when {
            !supported -> FloorScanStatus.UNSUPPORTED
            !hasPerm -> FloorScanStatus.NEEDS_PERMISSION
            !enabled -> FloorScanStatus.PAUSED
            else -> FloorScanStatus.ACTIVE
        }
        return FloorScanUiState(
            enabled = enabled,
            hasPermission = hasPerm,
            status = status,
            reachMeters = reachMeters,
        )
    }

    private fun createOverlayEntity() {
        if (!supported) return
        runCatching {
            val mat = SceneMaterial.custom(
                shader = "shaders/floor_depth_scan",
                params = arrayOf(
                    SceneMaterialAttribute("scanParams", SceneMaterialDataType.Vector4),
                    SceneMaterialAttribute("userPos", SceneMaterialDataType.Vector4),
                ),
            ).apply {
                setBlendMode(BlendMode.ADDITIVE)
                setDepthWrite(DepthWrite.DISABLE)
                setDepthTest(DepthTest.LESS_OR_EQUAL)
                setSidedness(MaterialSidedness.DOUBLE_SIDED)
                setRenderOrder(2)
                setAttribute("scanParams", Vector4(FLOOR_OVERLAY_Y, 0f, FloorDepthCoverageModel.MAX_SENSOR_RANGE_METERS, 0f))
                setAttribute("userPos", Vector4(0f, 1.5f, 0f, 0f))
            }
            scanMaterial = mat
            val meshUri = "mesh://omniquest/floor_depth_scan_quad"
            meshSystem.meshManager.meshCreators[meshUri] = {
                createFloorQuad(FLOOR_QUAD_HALF_SIZE, mat)
            }
            scanEntity = Entity.create(
                listOf(
                    Transform(Pose(Vector3(0f, FLOOR_OVERLAY_Y, 0f))),
                    Mesh(Uri.parse(meshUri), hittable = MeshCollision.NoCollision),
                    Visible(false),
                ),
            )
        }.onFailure { err ->
            supported = false
            Log.w(TAG, "Failed to initialize floor_depth_scan shader overlay", err)
        }
    }

    fun destroy() {
        runCatching {
            if (depthModeApplied) {
                scene.setEnvironmentDepthMode(EnvironmentDepthMode.OFF)
                depthModeApplied = false
            }
        }
        scanEntity?.destroy()
        scanEntity = null
        scanMaterial = null
    }

    private fun createFloorQuad(halfSize: Float, material: SceneMaterial): com.meta.spatial.runtime.SceneMesh {
        val positions = floatArrayOf(
            -halfSize, 0f, -halfSize,
            halfSize, 0f, -halfSize,
            halfSize, 0f, halfSize,
            -halfSize, 0f, halfSize,
        )
        val normals = floatArrayOf(
            0f, 1f, 0f,
            0f, 1f, 0f,
            0f, 1f, 0f,
            0f, 1f, 0f,
        )
        val uvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        val colors = intArrayOf(-1, -1, -1, -1)
        val indices = intArrayOf(0, 1, 2, 0, 2, 3)
        return com.meta.spatial.runtime.SceneMesh.meshWithMaterials(
            positions,
            normals,
            uvs,
            colors,
            indices,
            intArrayOf(0, 6),
            arrayOf(material),
            true,
        )
    }

    private companion object {
        const val TAG = "OmniSpaceDepth"
        const val FLOOR_OVERLAY_Y = 0.015f
        const val FLOOR_QUAD_HALF_SIZE = 5.5f
    }
}
