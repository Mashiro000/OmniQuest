package com.omniquest.app.homescreen

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.GpuDelegate
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * Lightweight on-device monocular depth estimator powered by MiDaS v2.1 Small (256x256 TFLite).
 *
 * - Runs completely on-device (no Root, no cloud).
 * - Uses GPU delegate when supported on Quest 3 (Snapdragon XR2 Gen 2), with clean CPU fallback.
 * - Includes temporal EMA smoothing to reduce frame-to-frame depth flicker.
 * - Model file is loaded from app storage (and can be downloaded on demand if missing).
 */
internal class MidasDepthEstimator(private val context: Context) {
    companion object {
        private const val TAG = "MidasDepth"
        const val INPUT_SIZE = 256
        const val MODEL_FILE_NAME = "depth_model.tflite"
        const val MODEL_DOWNLOAD_URL =
            "https://raw.githubusercontent.com/shubham0204/MiDaS-Android/master/app/src/main/assets/depth_model.tflite"

        private val MEAN = floatArrayOf(123.675f, 116.28f, 103.53f)
        private val STD = floatArrayOf(58.395f, 57.12f, 57.375f)
        private const val EMA_ALPHA = 0.35f

        fun findModelFile(context: Context): File? {
            val external = context.getExternalFilesDir("models")?.let { File(it, MODEL_FILE_NAME) }
            if (external != null && external.isFile && external.length() > 1_000_000L) return external
            val internal = File(File(context.filesDir, "models"), MODEL_FILE_NAME)
            if (internal.isFile && internal.length() > 1_000_000L) return internal
            return null
        }

        suspend fun downloadModelIfMissing(
            context: Context,
            onProgress: (Int) -> Unit,
        ): Result<File> = withContext(Dispatchers.IO) {
            findModelFile(context)?.let { return@withContext Result.success(it) }
            runCatching {
                val dir = context.getExternalFilesDir("models") ?: File(context.filesDir, "models")
                if (!dir.exists()) dir.mkdirs()
                val tmpFile = File(dir, "$MODEL_FILE_NAME.tmp")
                val targetFile = File(dir, MODEL_FILE_NAME)
                val conn = (URL(MODEL_DOWNLOAD_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 60000
                    instanceFollowRedirects = true
                }
                val code = conn.responseCode
                check(code in 200..299) { "模型下载失败（HTTP $code）" }
                val total = conn.contentLengthLong.coerceAtLeast(1L)
                var downloaded = 0L
                var lastPct = -1
                conn.inputStream.use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            downloaded += read
                            val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
                conn.disconnect()
                check(tmpFile.length() > 1_000_000L) { "模型文件不完整" }
                if (targetFile.exists()) targetFile.delete()
                check(tmpFile.renameTo(targetFile)) { "无法保存模型文件" }
                targetFile
            }
        }
    }

    private var interpreter: Interpreter? = null
    private var gpuDelegate: GpuDelegate? = null
    var backendLabel: String = "未初始化"
        private set
    @Volatile
    var lastInferenceMs: Long = 0L
        private set

    private val pixelCount = INPUT_SIZE * INPUT_SIZE
    private val pixels = IntArray(pixelCount)
    private val inputBuffer: ByteBuffer = ByteBuffer
        .allocateDirect(pixelCount * 3 * 4)
        .order(ByteOrder.nativeOrder())
    private val outputBuffer: ByteBuffer = ByteBuffer
        .allocateDirect(pixelCount * 4)
        .order(ByteOrder.nativeOrder())
    private val rawDepth = FloatArray(pixelCount)
    private val smoothDepth = FloatArray(pixelCount)
    private var hasPrevFrame = false

    val isReady: Boolean get() = interpreter != null

    fun load(modelFile: File): Result<Unit> = runCatching {
        close()
        val mapped = mapModelFile(modelFile)
        // Prefer GPU delegate on Quest 3; fall back cleanly to 4-thread CPU if unavailable.
        val gpuLoaded = runCatching {
            val delegate = GpuDelegate()
            val options = Interpreter.Options().apply {
                addDelegate(delegate)
                setNumThreads(4)
            }
            val interp = Interpreter(mapped, options)
            gpuDelegate = delegate
            interpreter = interp
            backendLabel = "GPU"
        }.isSuccess

        if (!gpuLoaded) {
            gpuDelegate?.close()
            gpuDelegate = null
            val options = Interpreter.Options().apply {
                setNumThreads(4)
            }
            interpreter = Interpreter(mapped, options)
            backendLabel = "CPU×4"
        }
        hasPrevFrame = false
        Log.i(TAG, "Loaded MiDaS model (${modelFile.length() / 1024 / 1024}MB) on $backendLabel")
    }

    private fun mapModelFile(file: File): MappedByteBuffer {
        FileInputStream(file).use { fis ->
            val channel = fis.channel
            return channel.map(FileChannel.MapMode.READ_ONLY, 0L, channel.size())
        }
    }

    /**
     * Runs depth inference on a 256x256 ARGB Bitmap and writes normalized uint8 depth bytes (0..255)
     * into [outDepthBytes] (capacity >= 256 * 256). Higher value = closer to viewer.
     */
    fun estimate(bitmap: Bitmap, outDepthBytes: ByteArray): Boolean {
        val interp = interpreter ?: return false
        if (outDepthBytes.size < pixelCount) return false

        val src = if (bitmap.width == INPUT_SIZE && bitmap.height == INPUT_SIZE) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true)
        }
        try {
            src.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        } finally {
            if (src !== bitmap) src.recycle()
        }

        inputBuffer.rewind()
        for (i in 0 until pixelCount) {
            val c = pixels[i]
            val r = ((c shr 16) and 0xFF).toFloat()
            val g = ((c shr 8) and 0xFF).toFloat()
            val b = (c and 0xFF).toFloat()
            inputBuffer.putFloat((r - MEAN[0]) / STD[0])
            inputBuffer.putFloat((g - MEAN[1]) / STD[1])
            inputBuffer.putFloat((b - MEAN[2]) / STD[2])
        }
        inputBuffer.rewind()
        outputBuffer.rewind()

        val start = System.currentTimeMillis()
        interp.run(inputBuffer, outputBuffer)
        lastInferenceMs = System.currentTimeMillis() - start

        outputBuffer.rewind()
        outputBuffer.asFloatBuffer().get(rawDepth)

        var min = Float.MAX_VALUE
        var max = -Float.MAX_VALUE
        for (i in 0 until pixelCount) {
            val v = rawDepth[i]
            if (v < min) min = v
            if (v > max) max = v
        }
        val range = (max - min).coerceAtLeast(1e-4f)
        for (i in 0 until pixelCount) {
            val norm = ((rawDepth[i] - min) / range).coerceIn(0f, 1f)
            val smoothed = if (hasPrevFrame) {
                smoothDepth[i] + EMA_ALPHA * (norm - smoothDepth[i])
            } else {
                norm
            }
            smoothDepth[i] = smoothed
            outDepthBytes[i] = (smoothed * 255f).toInt().coerceIn(0, 255).toByte()
        }
        hasPrevFrame = true
        return true
    }

    fun close() {
        runCatching { interpreter?.close() }
        interpreter = null
        runCatching { gpuDelegate?.close() }
        gpuDelegate = null
        hasPrevFrame = false
    }
}
