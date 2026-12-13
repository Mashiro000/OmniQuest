package com.omniquest.omnispace

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Size
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Normalized 3-component RGB tint or direction vector (pure JVM for unit tests). */
data class LightVec3(val x: Float, val y: Float, val z: Float)

enum class AmbientLightSource {
    PASSTHROUGH_CAMERA,
    LIGHT_SENSOR,
    FALLBACK_DEFAULT,
}

/** Smoothed real-time ambient lighting estimate driving scene PBR & 3D icon shaders. */
data class AmbientLightState(
    /** Perceptual environment luminance in [0, 1]. */
    val luminance: Float = 0.52f,
    /** Comfortable brightness gain for UI/icon albedo (~0.70 dark room .. ~1.14 bright sunlit room). */
    val brightnessGain: Float = 0.96f,
    /** Subtle environment color tint blended at low weight (15%–25%) to avoid garish color casts. */
    val ambientTint: LightVec3 = LightVec3(1.0f, 0.99f, 0.97f),
    /** Estimated dominant light travel direction (pointing from light source toward scene). */
    val lightDirection: LightVec3 = LightVec3(-0.22f, -0.86f, -0.46f),
    val source: AmbientLightSource = AmbientLightSource.FALLBACK_DEFAULT,
)

/** Raw single-frame sample before temporal EMA smoothing. */
data class AmbientLightSample(
    val luminance: Float,
    val ambientTint: LightVec3,
    val lightDirection: LightVec3,
    val source: AmbientLightSource,
)

/**
 * Pure math analyzer that extracts luminance, subtle color tint, and dominant light direction
 * from a low-resolution RGB grid (e.g. 32x18 downsampled from Quest 3 Passthrough Camera2).
 */
object AmbientLightAnalyzer {
    const val GRID_WIDTH = 32
    const val GRID_HEIGHT = 18
    const val TINT_WEIGHT = 0.22f
    const val MIN_BRIGHTNESS_GAIN = 0.70f
    const val MAX_BRIGHTNESS_GAIN = 1.14f

    /**
     * Analyzes an interleaved linear/sRGB [0..1] RGB buffer of size [width] * [height] * 3.
     */
    fun analyzeRgbGrid(
        rgb: FloatArray,
        width: Int,
        height: Int,
        source: AmbientLightSource = AmbientLightSource.PASSTHROUGH_CAMERA,
    ): AmbientLightSample {
        if (width <= 0 || height <= 0 || rgb.size < width * height * 3) {
            return defaultSample(AmbientLightSource.FALLBACK_DEFAULT)
        }
        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        var sumLuma = 0.0
        var weightedX = 0.0
        var weightedY = 0.0
        var weightTotal = 0.0

        val invW = if (width > 1) 1.0 / (width - 1) else 0.0
        val invH = if (height > 1) 1.0 / (height - 1) else 0.0

        var idx = 0
        for (y in 0 until height) {
            // ny: +1 at top of frame (ceiling), -1 at bottom (floor)
            val ny = 1.0 - 2.0 * (y * invH)
            for (x in 0 until width) {
                // nx: -1 at left, +1 at right
                val nx = 2.0 * (x * invW) - 1.0
                val r = rgb[idx].coerceIn(0f, 1f).toDouble()
                val g = rgb[idx + 1].coerceIn(0f, 1f).toDouble()
                val b = rgb[idx + 2].coerceIn(0f, 1f).toDouble()
                idx += 3

                val luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
                sumR += r
                sumG += g
                sumB += b
                sumLuma += luma

                // Emphasize bright light sources (windows, ceiling fixtures) via squared luma weight.
                val w = luma * luma
                weightedX += nx * w
                weightedY += ny * w
                weightTotal += w
            }
        }

        val count = (width * height).toDouble()
        val avgLuma = (sumLuma / count).toFloat().coerceIn(0f, 1f)
        val avgR = (sumR / count).toFloat()
        val avgG = (sumG / count).toFloat()
        val avgB = (sumB / count).toFloat()

        // Extract normalized chromaticity and mix gently (22%) with neutral white.
        val maxChannel = max(max(avgR, avgG), max(avgB, 0.08f))
        val normR = (avgR / maxChannel).coerceIn(0.62f, 1.0f)
        val normG = (avgG / maxChannel).coerceIn(0.62f, 1.0f)
        val normB = (avgB / maxChannel).coerceIn(0.62f, 1.0f)
        val tint = LightVec3(
            x = (1f - TINT_WEIGHT) + TINT_WEIGHT * normR,
            y = (1f - TINT_WEIGHT) + TINT_WEIGHT * normG,
            z = (1f - TINT_WEIGHT) + TINT_WEIGHT * normB,
        )

        // Convert bright centroid (source position) into light travel direction (source -> scene).
        val (srcX, srcY) = if (weightTotal > 1e-4) {
            (weightedX / weightTotal).toFloat().coerceIn(-1f, 1f) to
                (weightedY / weightTotal).toFloat().coerceIn(-1f, 1f)
        } else {
            0.2f to 0.75f
        }
        // Dominant light comes mostly from above/front-side; negate centroid for travel vector.
        val rawDx = -srcX * 0.75f
        val rawDy = (-0.55f - srcY * 0.55f).coerceIn(-1.0f, -0.25f)
        val rawDz = -0.45f
        val dir = normalize(rawDx, rawDy, rawDz)

        return AmbientLightSample(
            luminance = avgLuma,
            ambientTint = tint,
            lightDirection = dir,
            source = source,
        )
    }

    /** Maps perceptual environment luminance [0..1] into comfortable icon brightness gain. */
    fun luminanceToBrightnessGain(luminance: Float): Float {
        val clamped = luminance.coerceIn(0f, 1f)
        // Smooth S-like response: dark room (~0.08) -> ~0.72, indoor (~0.45) -> ~0.95, bright (~0.90) -> ~1.13
        val curved = sqrt(clamped)
        return (MIN_BRIGHTNESS_GAIN + (MAX_BRIGHTNESS_GAIN - MIN_BRIGHTNESS_GAIN) * curved)
            .coerceIn(MIN_BRIGHTNESS_GAIN, MAX_BRIGHTNESS_GAIN)
    }

    /** Converts Android lux sensor reading into perceptual luminance [0..1]. */
    fun luxToLuminance(lux: Float): Float {
        if (!lux.isFinite() || lux <= 0f) return 0.05f
        // Log-scale mapping: 5 lux -> ~0.18, 150 lux -> ~0.52, 2000+ lux -> ~0.92
        return (ln(1.0 + lux.toDouble()) / ln(3000.0)).toFloat().coerceIn(0.05f, 1.0f)
    }

    fun defaultSample(source: AmbientLightSource = AmbientLightSource.FALLBACK_DEFAULT): AmbientLightSample =
        AmbientLightSample(
            luminance = 0.52f,
            ambientTint = LightVec3(1.0f, 0.99f, 0.97f),
            lightDirection = normalize(-0.22f, -0.86f, -0.46f),
            source = source,
        )

    fun normalize(x: Float, y: Float, z: Float): LightVec3 {
        val len = sqrt(x * x + y * y + z * z)
        return if (len > 1e-5f) LightVec3(x / len, y / len, z / len) else LightVec3(0f, -0.85f, -0.52f)
    }
}

/**
 * Temporal Exponential Moving Average (EMA) low-pass filter (time constant 400–800 ms)
 * so ambient brightness, tint, and light direction transition smoothly without flicker.
 */
class AmbientLightSmoother(
    private val timeConstantSeconds: Float = 0.55f,
    initial: AmbientLightState = AmbientLightState(),
) {
    var state: AmbientLightState = initial
        private set

    fun update(sample: AmbientLightSample, dtSeconds: Float): AmbientLightState {
        val dt = dtSeconds.coerceIn(0f, 2.0f)
        val alpha = if (dt <= 0f) 0f else (1.0 - exp((-dt / timeConstantSeconds).toDouble())).toFloat().coerceIn(0f, 1f)
        val prev = state
        val nextLum = lerp(prev.luminance, sample.luminance.coerceIn(0f, 1f), alpha)
        val nextTint = LightVec3(
            lerp(prev.ambientTint.x, sample.ambientTint.x, alpha),
            lerp(prev.ambientTint.y, sample.ambientTint.y, alpha),
            lerp(prev.ambientTint.z, sample.ambientTint.z, alpha),
        )
        val nextDir = AmbientLightAnalyzer.normalize(
            lerp(prev.lightDirection.x, sample.lightDirection.x, alpha),
            lerp(prev.lightDirection.y, sample.lightDirection.y, alpha),
            lerp(prev.lightDirection.z, sample.lightDirection.z, alpha),
        )
        state = AmbientLightState(
            luminance = nextLum,
            brightnessGain = AmbientLightAnalyzer.luminanceToBrightnessGain(nextLum),
            ambientTint = nextTint,
            lightDirection = nextDir,
            source = sample.source,
        )
        return state
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}

/**
 * Quest 3 Passthrough Camera API (Camera2 low-res 32x18 @ ~3 Hz) ambient light estimator
 * with graceful fallback to hardware light sensor or safe indoor defaults.
 */
class AmbientLightEstimator(private val context: Context) {
    private val smoother = AmbientLightSmoother(timeConstantSeconds = 0.55f)
    @Volatile
    private var latestSample: AmbientLightSample = AmbientLightAnalyzer.defaultSample()
    private var lastAdvanceMs = 0L
    private var lastLogMs = 0L

    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var lastCameraSampleMs = 0L
    private var started = false

    private val sensorManager by lazy { context.getSystemService(SensorManager::class.java) }
    private var lightSensorRegistered = false
    private val lightSensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val lux = event.values.firstOrNull() ?: return
            val lum = AmbientLightAnalyzer.luxToLuminance(lux)
            latestSample = AmbientLightSample(
                luminance = lum,
                ambientTint = LightVec3(1.0f, 0.99f, 0.97f),
                lightDirection = AmbientLightAnalyzer.normalize(-0.22f, -0.86f, -0.46f),
                source = AmbientLightSource.LIGHT_SENSOR,
            )
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    val currentState: AmbientLightState get() = smoother.state

    fun hasCameraPermission(): Boolean {
        val standard = context.checkSelfPermission(Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        val headset = context.checkSelfPermission(HEADSET_CAMERA_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
        return standard || headset
    }

    fun requiredPermissions(): Array<String> {
        val list = mutableListOf(Manifest.permission.CAMERA)
        // Include Horizon OS headset camera permission when declared by the OS.
        val hasHorizonPerm = runCatching {
            context.packageManager.getPermissionInfo(HEADSET_CAMERA_PERMISSION, 0) != null
        }.getOrDefault(false)
        if (hasHorizonPerm) list += HEADSET_CAMERA_PERMISSION
        return list.toTypedArray()
    }

    fun start() {
        if (started) return
        started = true
        lastAdvanceMs = SystemClock.uptimeMillis()
        if (hasCameraPermission() && startPassthroughCamera()) {
            Log.i(TAG, "AmbientLightEstimator started with Passthrough Camera2")
            return
        }
        startFallbackSensor()
    }

    fun stop() {
        if (!started) return
        started = false
        stopPassthroughCamera()
        stopFallbackSensor()
    }

    /** Call once per scene frame to advance the EMA filter smoothly. */
    fun advance(nowMs: Long = SystemClock.uptimeMillis()): AmbientLightState {
        val dt = if (lastAdvanceMs == 0L) 0.016f else ((nowMs - lastAdvanceMs).coerceIn(0L, 250L) / 1000f)
        lastAdvanceMs = nowMs
        val state = smoother.update(latestSample, dt)
        if (nowMs - lastLogMs >= LOG_INTERVAL_MS) {
            lastLogMs = nowMs
            Log.i(
                TAG,
                "source=${state.source} lum=${"%.3f".format(state.luminance)} " +
                    "gain=${"%.3f".format(state.brightnessGain)} " +
                    "tint=(${"%.2f".format(state.ambientTint.x)},${"%.2f".format(state.ambientTint.y)},${"%.2f".format(state.ambientTint.z)}) " +
                    "dir=(${"%.2f".format(state.lightDirection.x)},${"%.2f".format(state.lightDirection.y)},${"%.2f".format(state.lightDirection.z)})",
            )
        }
        return state
    }

    @SuppressLint("MissingPermission")
    private fun startPassthroughCamera(): Boolean {
        return runCatching {
            val manager = context.getSystemService(CameraManager::class.java) ?: return false
            val cameraId = selectPassthroughCameraId(manager) ?: return false
            val characteristics = manager.getCameraCharacteristics(cameraId)
            val streamMap = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return false
            val sizes = streamMap.getOutputSizes(ImageFormat.YUV_420_888)
            val chosen = sizes?.minByOrNull { abs(it.width * it.height - 320 * 240) } ?: Size(320, 240)

            val thread = HandlerThread("OmniSpaceAmbientLight").apply { start() }
            val handler = Handler(thread.looper)
            backgroundThread = thread
            backgroundHandler = handler

            val reader = ImageReader.newInstance(chosen.width, chosen.height, ImageFormat.YUV_420_888, 2)
            reader.setOnImageAvailableListener({ r ->
                val image = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                try {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastCameraSampleMs >= SAMPLE_INTERVAL_MS) {
                        lastCameraSampleMs = now
                        val rgb = downsampleYuvToRgbGrid(image, AmbientLightAnalyzer.GRID_WIDTH, AmbientLightAnalyzer.GRID_HEIGHT)
                        latestSample = AmbientLightAnalyzer.analyzeRgbGrid(
                            rgb,
                            AmbientLightAnalyzer.GRID_WIDTH,
                            AmbientLightAnalyzer.GRID_HEIGHT,
                            AmbientLightSource.PASSTHROUGH_CAMERA,
                        )
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "Ambient camera sample failed", t)
                } finally {
                    image.close()
                }
            }, handler)
            imageReader = reader

            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (!started) {
                        camera.close()
                        return
                    }
                    cameraDevice = camera
                    runCatching {
                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(
                            listOf(reader.surface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: CameraCaptureSession) {
                                    if (!started) return
                                    captureSession = session
                                    runCatching {
                                        val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                            addTarget(reader.surface)
                                            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                                            set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                                        }.build()
                                        session.setRepeatingRequest(req, null, handler)
                                    }.onFailure {
                                        Log.w(TAG, "Repeating ambient light capture failed; falling back", it)
                                        fallbackFromCamera()
                                    }
                                }

                                override fun onConfigureFailed(session: CameraCaptureSession) {
                                    Log.w(TAG, "Ambient camera session configure failed; falling back")
                                    fallbackFromCamera()
                                }
                            },
                            handler,
                        )
                    }.onFailure {
                        Log.w(TAG, "Ambient camera createCaptureSession failed; falling back", it)
                        fallbackFromCamera()
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    cameraDevice = null
                    fallbackFromCamera()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    Log.w(TAG, "Ambient camera error=$error; falling back")
                    camera.close()
                    cameraDevice = null
                    fallbackFromCamera()
                }
            }, handler)
            true
        }.getOrElse {
            Log.w(TAG, "Passthrough Camera2 unavailable (${it.message}); falling back")
            stopPassthroughCamera()
            false
        }
    }

    private fun selectPassthroughCameraId(manager: CameraManager): String? {
        val ids = manager.cameraIdList
        if (ids.isEmpty()) return null
        // Prefer Quest Passthrough RGB camera (typically BACK-facing / external metadata camera)
        for (id in ids) {
            val chars = runCatching { manager.getCameraCharacteristics(id) }.getOrNull() ?: continue
            val facing = chars.get(CameraCharacteristics.LENS_FACING)
            if (facing == CameraCharacteristics.LENS_FACING_BACK || facing == CameraCharacteristics.LENS_FACING_EXTERNAL) {
                return id
            }
        }
        return ids.firstOrNull()
    }

    private fun fallbackFromCamera() {
        stopPassthroughCamera()
        if (started) startFallbackSensor()
    }

    private fun stopPassthroughCamera() {
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { imageReader?.close() }
        imageReader = null
        backgroundThread?.quitSafely()
        backgroundThread = null
        backgroundHandler = null
    }

    private fun startFallbackSensor() {
        val sensor = sensorManager?.getDefaultSensor(Sensor.TYPE_LIGHT)
        if (sensor != null && !lightSensorRegistered) {
            lightSensorRegistered = sensorManager?.registerListener(
                lightSensorListener,
                sensor,
                SensorManager.SENSOR_DELAY_NORMAL,
            ) == true
            if (lightSensorRegistered) {
                Log.i(TAG, "AmbientLightEstimator using Sensor.TYPE_LIGHT fallback")
                return
            }
        }
        latestSample = AmbientLightAnalyzer.defaultSample(AmbientLightSource.FALLBACK_DEFAULT)
        Log.i(TAG, "AmbientLightEstimator using safe default fallback")
    }

    private fun stopFallbackSensor() {
        if (lightSensorRegistered) {
            runCatching { sensorManager?.unregisterListener(lightSensorListener) }
            lightSensorRegistered = false
        }
    }

    private fun downsampleYuvToRgbGrid(image: Image, gridW: Int, gridH: Int): FloatArray {
        val out = FloatArray(gridW * gridH * 3)
        val w = image.width
        val h = image.height
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val yRowStride = yPlane.rowStride
        val yPixStride = yPlane.pixelStride
        val uvRowStride = uPlane.rowStride
        val uvPixStride = uPlane.pixelStride

        var dst = 0
        for (gy in 0 until gridH) {
            val py = min(h - 1, (gy * h) / gridH)
            val uvY = py / 2
            for (gx in 0 until gridW) {
                val px = min(w - 1, (gx * w) / gridW)
                val uvX = px / 2
                val yIdx = py * yRowStride + px * yPixStride
                val uvIdx = uvY * uvRowStride + uvX * uvPixStride

                val yVal = (yBuf.get(yIdx).toInt() and 0xFF) / 255f
                val uVal = ((uBuf.get(uvIdx).toInt() and 0xFF) - 128) / 255f
                val vVal = ((vBuf.get(uvIdx).toInt() and 0xFF) - 128) / 255f

                val r = (yVal + 1.402f * vVal).coerceIn(0f, 1f)
                val g = (yVal - 0.344136f * uVal - 0.714136f * vVal).coerceIn(0f, 1f)
                val b = (yVal + 1.772f * uVal).coerceIn(0f, 1f)

                out[dst++] = r
                out[dst++] = g
                out[dst++] = b
            }
        }
        return out
    }

    companion object {
        const val TAG = "OmniSpaceLight"
        const val HEADSET_CAMERA_PERMISSION = "horizonos.permission.HEADSET_CAMERA"
        private const val SAMPLE_INTERVAL_MS = 333L // ~3 Hz
        private const val LOG_INTERVAL_MS = 3000L
    }
}
