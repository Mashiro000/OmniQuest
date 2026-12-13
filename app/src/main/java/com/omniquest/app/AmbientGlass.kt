package com.omniquest.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.omniquest.app.nav.QuestNavState
import com.omniquest.core.model.AppSettingsState

internal const val HEADSET_CAMERA_PERMISSION = "horizonos.permission.HEADSET_CAMERA"
internal val LocalAmbientGlassStatus = staticCompositionLocalOf { "已关闭" }

internal fun Context.supportsAmbientGlass(): Boolean =
    Build.MODEL.startsWith("Quest 3", ignoreCase = true) &&
        runCatching { packageManager.getPermissionInfo(HEADSET_CAMERA_PERMISSION, 0) }.isSuccess

internal fun Context.canReadHeadsetCamera(): Boolean =
    checkSelfPermission(HEADSET_CAMERA_PERMISSION) == PackageManager.PERMISSION_GRANTED

/**
 * 进程级共享环境取色中心：
 * - 多窗口（主窗口、OmniFiles、主屏幕、各独立工具窗口）共用同一路透视相机采样，避免互相抢占相机；
 * - 引用计数归零时才释放相机，确保关闭或暂停主窗口后，独立工具窗口仍持续实时跟随环境变色。
 */
private object AmbientGlassHub {
    var sample by mutableStateOf<Color?>(null)
        private set
    var activeStatus by mutableStateOf("等待取色")
        private set

    private var activeConsumers = 0
    private var sampler: AmbientGlassSampler? = null

    fun acquire(context: Context) {
        activeConsumers++
        if (sampler == null) {
            if (context.supportsAmbientGlass() && context.canReadHeadsetCamera()) {
                activeStatus = "正在等待相机画面"
                sampler = AmbientGlassSampler(
                    context.applicationContext,
                    onColor = { color ->
                        sample = color
                        QuestNavState.ambientColor = color
                        activeStatus = "正在根据环境调整玻璃底色"
                    },
                    onUnavailable = {
                        sample = null
                        QuestNavState.ambientColor = null
                        activeStatus = "透视相机暂不可用，请检查头显透视是否开启"
                    }
                ).also { it.start() }
            } else {
                activeStatus = if (context.supportsAmbientGlass()) "需要透视相机授权" else "当前设备不支持取色"
            }
        }
    }

    fun release() {
        activeConsumers = (activeConsumers - 1).coerceAtLeast(0)
        if (activeConsumers == 0) {
            sampler?.close()
            sampler = null
            sample = null
            QuestNavState.ambientColor = null
        }
    }
}

@Composable
internal fun rememberAmbientGlass(
    enabled: Boolean,
    lowOverhead: Boolean,
    animationsEnabled: Boolean
): Pair<Color?, String> {
    val context = LocalContext.current
    if (enabled && !lowOverhead) {
        LifecycleResumeEffect(context) {
            AmbientGlassHub.acquire(context)
            onPauseOrDispose {
                AmbientGlassHub.release()
            }
        }
    }
    val status = when {
        !enabled -> "已关闭"
        lowOverhead -> "低开销模式已暂停取色"
        else -> AmbientGlassHub.activeStatus
    }
    val rawSample = if (enabled && !lowOverhead) AmbientGlassHub.sample else null
    val tint by animateColorAsState(
        targetValue = rawSample ?: Color.Transparent,
        animationSpec = tween(if (animationsEnabled && !lowOverhead) 750 else 0),
        label = "ambient glass tint"
    )
    return (tint.takeIf { rawSample != null }) to status
}

/** 供所有独立工具窗口与子窗口复用的环境取色联动入口。 */
@Composable
internal fun rememberSyncedAmbientColor(settings: AppSettingsState): Color? {
    val spatialWindow = QuestNavState.isXrHeadset()
    return rememberAmbientGlass(
        enabled = spatialWindow && settings.matchAmbientColor,
        lowOverhead = settings.lowOverheadMode,
        animationsEnabled = settings.animationsEnabled
    ).first
}

private class AmbientGlassSampler(
    private val context: Context,
    private val onColor: (Color) -> Unit,
    private val onUnavailable: () -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private var worker: HandlerThread? = null
    private var reader: ImageReader? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var request: CaptureRequest? = null
    private var closed = false

    private val capture = object : Runnable {
        override fun run() {
            if (closed) return
            val activeSession = session ?: return
            val activeRequest = request ?: return
            try {
                activeSession.capture(activeRequest, null, main)
                main.postDelayed(this, 1500L)
            } catch (_: Exception) {
                fail()
            }
        }
    }

    private val sampleDeadline = Runnable { fail() }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun start() {
        try {
            val manager = context.getSystemService(CameraManager::class.java)
            val sourceKey = CameraCharacteristics.Key("com.meta.extra_metadata.camera_source", Int::class.javaObjectType)
            val id = manager.cameraIdList.firstOrNull { cameraId ->
                runCatching { manager.getCameraCharacteristics(cameraId).get(sourceKey) == 0 }.getOrDefault(false)
            } ?: return fail()
            val size = manager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(ImageFormat.YUV_420_888)
                ?.minByOrNull { it.width.toLong() * it.height }
                ?: return fail()

            val thread = HandlerThread("OmniQuestAmbientColor").apply { start() }
            worker = thread
            val sampleHandler = Handler(thread.looper)
            val input = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
            reader = input
            input.setOnImageAvailableListener({ source ->
                val color = runCatching {
                    source.acquireLatestImage()?.use { it.averageColor() }
                }.getOrNull()
                if (color != null) main.post {
                    if (!closed) {
                        main.removeCallbacks(sampleDeadline)
                        main.postDelayed(sampleDeadline, 8000L)
                        onColor(color)
                    }
                }
            }, sampleHandler)

            main.postDelayed(sampleDeadline, 8000L)
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (closed) {
                        camera.close()
                        return
                    }
                    device = camera
                    try {
                        request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                            .apply { addTarget(input.surface) }.build()
                        camera.createCaptureSession(listOf(input.surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(configured: CameraCaptureSession) {
                                if (closed) configured.close()
                                else {
                                    session = configured
                                    capture.run()
                                }
                            }

                            override fun onConfigureFailed(configured: CameraCaptureSession) {
                                configured.close()
                                fail()
                            }
                        }, main)
                    } catch (_: Exception) {
                        fail()
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    fail()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    fail()
                }
            }, main)
        } catch (_: Exception) {
            fail()
        }
    }

    private fun fail() {
        if (closed) return
        close()
        onUnavailable()
    }

    fun close() {
        if (closed) return
        closed = true
        main.removeCallbacks(capture)
        main.removeCallbacks(sampleDeadline)
        session?.close()
        device?.close()
        val input = reader
        val thread = worker
        if (thread != null) {
            Handler(thread.looper).post {
                input?.close()
                thread.quitSafely()
            }
        }
    }
}

/** Average a sparse grid in the active image crop; only the resulting color is retained. */
private fun Image.averageColor(): Color {
    val crop = cropRect
    val samplesPerAxis = 8
    fun channel(plane: Image.Plane, x: Int, y: Int): Int {
        val index = plane.buffer.position() + y * plane.rowStride + x * plane.pixelStride
        return plane.buffer.get(index).toInt() and 255
    }
    var red = 0f
    var green = 0f
    var blue = 0f
    for (row in 0 until samplesPerAxis) {
        val y = crop.top + (2 * row + 1) * crop.height() / (2 * samplesPerAxis)
        for (column in 0 until samplesPerAxis) {
            val x = crop.left + (2 * column + 1) * crop.width() / (2 * samplesPerAxis)
            val yValue = (channel(planes[0], x, y) - 16) * 1.164f
            val u = channel(planes[1], x / 2, y / 2) - 128
            val v = channel(planes[2], x / 2, y / 2) - 128
            red += (yValue + 1.596f * v).coerceIn(0f, 255f)
            green += (yValue - 0.392f * u - 0.813f * v).coerceIn(0f, 255f)
            blue += (yValue + 2.017f * u).coerceIn(0f, 255f)
        }
    }
    val scale = samplesPerAxis * samplesPerAxis * 255f
    return Color(red / scale, green / scale, blue / scale)
}
