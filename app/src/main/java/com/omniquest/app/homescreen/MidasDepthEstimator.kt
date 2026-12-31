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
import java.security.MessageDigest

/**
 * Lightweight on-device monocular depth estimator powered by MiDaS v2.1 Small
 * (256x256 LiteRT FP16, NHWC, 100% GPU-clean CNN).
 *
 * - Runs completely on-device (no Root, no cloud).
 * - Compiles cleanly to Quest 3 GPU delegate (~15-30ms/frame), with CPU fallback.
 * - Includes robust percentile normalization + temporal EMA smoothing.
 * - Model file (~32 MB) is downloaded on demand via hf-mirror/HuggingFace and cached locally
 *   (not bundled in APK).
 */
internal class MidasDepthEstimator(private val context: Context) {
    companion object {
        private const val TAG = "MidasDepth"
        const val INPUT_SIZE = 256
        const val MODEL_FILE_NAME = "midas_small_256_fp16.tflite"
        private const val EXPECTED_MODEL_BYTES = 33_507_904L
        private const val MIN_MODEL_BYTES = EXPECTED_MODEL_BYTES - 1024L
        const val MODEL_DOWNLOAD_URL =
            "https://huggingface.co/litert-community/MiDaS-small/resolve/main/$MODEL_FILE_NAME?download=true"
        private val MODEL_DOWNLOAD_MIRRORS = listOf(
            "https://hf-mirror.com/litert-community/MiDaS-small/resolve/main/$MODEL_FILE_NAME?download=true",
            MODEL_DOWNLOAD_URL,
        )

        private const val MODEL_SHA256 =
            "bec9bce704789e504ec306196fcb0aabe90fd25c2b9d7db382339741950890ca"
        private val MEAN = floatArrayOf(123.675f, 116.28f, 103.53f)
        private val STD = floatArrayOf(58.395f, 57.12f, 57.375f)
        private const val RANGE_EMA_ALPHA = 0.14f
        private const val DEPTH_EMA_STILL = 0.18f
        private const val DEPTH_EMA_MOTION = 0.58f

        fun findModelFile(context: Context): File? {
            val external = context.getExternalFilesDir("models")?.let { File(it, MODEL_FILE_NAME) }
            if (external != null && external.isFile && external.length() > MIN_MODEL_BYTES) return external
            val internal = File(File(context.filesDir, "models"), MODEL_FILE_NAME)
            if (internal.isFile && internal.length() > MIN_MODEL_BYTES) return internal
            return null
        }

        fun hasBundledAsset(context: Context): Boolean {
            return runCatching {
                context.assets.openFd(MODEL_FILE_NAME).use { it.declaredLength > MIN_MODEL_BYTES }
            }.getOrElse {
                runCatching {
                    context.assets.open(MODEL_FILE_NAME).use { true }
                }.getOrDefault(false)
            }
        }

        private fun extractBundledAssetIfNeeded(context: Context): File {
            findModelFile(context)?.let { return it }
            val dir = File(context.filesDir, "models")
            if (!dir.exists()) dir.mkdirs()
            val tmpFile = File(dir, "$MODEL_FILE_NAME.tmp")
            val targetFile = File(dir, MODEL_FILE_NAME)
            context.assets.open(MODEL_FILE_NAME).use { input ->
                FileOutputStream(tmpFile).use { output ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                    }
                }
            }
            check(tmpFile.length() > MIN_MODEL_BYTES) { "内置模型文件不完整" }
            if (targetFile.exists()) targetFile.delete()
            check(tmpFile.renameTo(targetFile)) { "无法保存内置模型文件" }
            return targetFile
        }

        suspend fun downloadModelIfMissing(
            context: Context,
            onProgress: (Int) -> Unit,
        ): Result<File> = withContext(Dispatchers.IO) {
            findModelFile(context)?.let { return@withContext Result.success(it) }
            if (hasBundledAsset(context)) {
                return@withContext runCatching { extractBundledAssetIfNeeded(context) }
            }
            runCatching {
                val dir = context.getExternalFilesDir("models") ?: File(context.filesDir, "models")
                if (!dir.exists()) dir.mkdirs()
                val tmpFile = File(dir, "$MODEL_FILE_NAME.tmp")
                val targetFile = File(dir, MODEL_FILE_NAME)
                var lastError: Throwable? = null
                for (mirrorUrl in MODEL_DOWNLOAD_MIRRORS) {
                    val downloadedOk = runCatching {
                        val existingBytes = if (tmpFile.isFile) tmpFile.length() else 0L
                        val conn = (URL(mirrorUrl).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 15000
                            readTimeout = 60000
                            instanceFollowRedirects = true
                            if (existingBytes > 0L) {
                                setRequestProperty("Range", "bytes=$existingBytes-")
                            }
                        }
                        try {
                            val code = conn.responseCode
                            val append = code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L
                            check(code in 200..299 || code == HttpURLConnection.HTTP_PARTIAL) {
                                "模型下载失败（HTTP $code）"
                            }
                            val baseOffset = if (append) existingBytes else 0L
                            val contentLen = conn.contentLengthLong
                            val total = if (contentLen > 0L) baseOffset + contentLen else EXPECTED_MODEL_BYTES
                            var downloaded = baseOffset
                            var lastPct = -1
                            conn.inputStream.use { input ->
                                FileOutputStream(tmpFile, append).use { output ->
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
                        } finally {
                            conn.disconnect()
                        }
                        check(tmpFile.length() in MIN_MODEL_BYTES..(EXPECTED_MODEL_BYTES + 1024L)) {
                            tmpFile.delete()
                            "模型文件大小异常（${tmpFile.length()} bytes）"
                        }
                        check(sha256(tmpFile) == MODEL_SHA256) {
                            tmpFile.delete()
                            "模型校验失败"
                        }
                        if (targetFile.exists()) targetFile.delete()
                        check(tmpFile.renameTo(targetFile)) { "无法保存模型文件" }
                    }.onFailure { lastError = it }.isSuccess
                    if (downloadedOk) return@runCatching targetFile
                }
                throw lastError ?: IllegalStateException("模型下载失败")
            }
        }

        private fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
        }
    }

    private val interpreterLock = Any()
    private var interpreter: Interpreter? = null
    private var gpuDelegate: GpuDelegate? = null
    private val depthHistogram = IntArray(256)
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
    private var smoothPMin = 0f
    private var smoothPMax = 1f
    private var hasPrevRange = false

    val isReady: Boolean get() = interpreter != null

    fun loadBundledOrFile(): Result<Unit> = runCatching {
        findModelFile(context)?.let { file ->
            load(file).getOrThrow()
            return@runCatching
        }
        val mappedFromFd = runCatching {
            context.assets.openFd(MODEL_FILE_NAME).use { afd ->
                FileInputStream(afd.fileDescriptor).use { fis ->
                    val buffer = fis.channel.map(
                        FileChannel.MapMode.READ_ONLY,
                        afd.startOffset,
                        afd.declaredLength,
                    )
                    buffer to afd.declaredLength
                }
            }
        }
        if (mappedFromFd.isSuccess) {
            val (mapped, length) = mappedFromFd.getOrThrow()
            loadMappedBuffer(mapped, length, source = "bundled-asset")
            return@runCatching
        }
        val extracted = extractBundledAssetIfNeeded(context)
        load(extracted).getOrThrow()
    }

    fun load(modelFile: File): Result<Unit> = runCatching {
        val mapped = mapModelFile(modelFile)
        loadMappedBuffer(mapped, modelFile.length(), source = "file")
    }

    private fun loadMappedBuffer(mapped: MappedByteBuffer, sizeBytes: Long, source: String) {
        synchronized(interpreterLock) {
            closeLocked()
            // Prefer GPU delegate on Quest 3; fall back cleanly to 4-thread CPU if unavailable.
            val gpuResult = runCatching {
                val delegate = GpuDelegate()
                val options = Interpreter.Options().apply {
                    addDelegate(delegate)
                    setNumThreads(4)
                }
                val interp = Interpreter(mapped, options)
                gpuDelegate = delegate
                interpreter = interp
                backendLabel = "GPU"
            }

            if (gpuResult.isFailure) {
                Log.w(TAG, "GPU delegate failed, falling back to CPU: ${gpuResult.exceptionOrNull()?.message}")
                gpuDelegate?.close()
                gpuDelegate = null
                val options = Interpreter.Options().apply {
                    setNumThreads(4)
                }
                runCatching {
                    interpreter = Interpreter(mapped, options)
                    backendLabel = "CPU×4"
                }.onFailure { err ->
                    Log.e(TAG, "CPU interpreter also failed for Depth Anything V2", err)
                    throw err
                }
            }
            hasPrevFrame = false
            Log.i(TAG, "Loaded MiDaS Small FP16 model (${sizeBytes / 1024 / 1024}MB, $source) on $backendLabel")
        }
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
    fun estimate(bitmap: Bitmap, outDepthBytes: ByteArray): Boolean = synchronized(interpreterLock) {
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
            // MiDaS v2.1 Small expects ImageNet-normalized RGB floats in NHWC order.
            inputBuffer.putFloat((r - MEAN[0]) / STD[0])
            inputBuffer.putFloat((g - MEAN[1]) / STD[1])
            inputBuffer.putFloat((b - MEAN[2]) / STD[2])
        }
        return runInferenceAndPostprocess(interp, outDepthBytes)
    }

    /**
     * Fast-path depth inference directly from a bottom-up GLES RGBA [ByteBuffer] (256x256x4),
     * skipping intermediate IntArray/Bitmap copies to reduce frame latency.
     */
    fun estimateRgbaBottomUp(rgbaBuffer: ByteBuffer, outDepthBytes: ByteArray): Boolean = synchronized(interpreterLock) {
        val interp = interpreter ?: return false
        if (outDepthBytes.size < pixelCount || rgbaBuffer.capacity() < pixelCount * 4) return false

        val invStd0 = 1f / STD[0]
        val invStd1 = 1f / STD[1]
        val invStd2 = 1f / STD[2]
        val mean0 = MEAN[0]
        val mean1 = MEAN[1]
        val mean2 = MEAN[2]

        inputBuffer.rewind()
        for (y in 0 until INPUT_SIZE) {
            val srcRow = (INPUT_SIZE - 1 - y) * INPUT_SIZE * 4
            for (x in 0 until INPUT_SIZE) {
                val idx = srcRow + x * 4
                val r = (rgbaBuffer.get(idx).toInt() and 0xFF).toFloat()
                val g = (rgbaBuffer.get(idx + 1).toInt() and 0xFF).toFloat()
                val b = (rgbaBuffer.get(idx + 2).toInt() and 0xFF).toFloat()
                inputBuffer.putFloat((r - mean0) * invStd0)
                inputBuffer.putFloat((g - mean1) * invStd1)
                inputBuffer.putFloat((b - mean2) * invStd2)
            }
        }
        return runInferenceAndPostprocess(interp, outDepthBytes)
    }

    private fun runInferenceAndPostprocess(interp: Interpreter, outDepthBytes: ByteArray): Boolean {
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
        val rawRange = (max - min).coerceAtLeast(1e-4f)
        // Robust 2%..98% percentile stretch prevents subtitles/borders/outliers from flattening scene depth.
        depthHistogram.fill(0)
        val invRawRange = 255f / rawRange
        for (i in 0 until pixelCount) {
            val bin = ((rawDepth[i] - min) * invRawRange).toInt().coerceIn(0, 255)
            depthHistogram[bin]++
        }
        val lowCut = (pixelCount * 0.02f).toInt()
        val highCut = (pixelCount * 0.98f).toInt()
        var acc = 0
        var lowBin = 0
        var highBin = 255
        var foundLow = false
        for (b in 0..255) {
            acc += depthHistogram[b]
            if (!foundLow && acc >= lowCut) {
                lowBin = b
                foundLow = true
            }
            if (acc >= highCut) {
                highBin = b
                break
            }
        }
        val curPMin = min + (lowBin / 255f) * rawRange
        val curPMax = min + (highBin / 255f) * rawRange
        val curRange = (curPMax - curPMin).coerceAtLeast(rawRange * 0.08f).coerceAtLeast(1e-4f)

        // Temporal smoothing on depth range eliminates global "breathing" / edge jitter from subtitles or camera shake.
        if (!hasPrevRange || kotlin.math.abs(curPMax - smoothPMax) > curRange * 0.75f) {
            smoothPMin = curPMin
            smoothPMax = curPMax
            hasPrevRange = true
        } else {
            smoothPMin += RANGE_EMA_ALPHA * (curPMin - smoothPMin)
            smoothPMax += RANGE_EMA_ALPHA * (curPMax - smoothPMax)
        }
        val range = (smoothPMax - smoothPMin).coerceAtLeast(1e-4f)

        // Motion-adaptive temporal EMA: strong stabilization on quiet pixels, fast tracking on scene motion.
        for (i in 0 until pixelCount) {
            val norm = ((rawDepth[i] - smoothPMin) / range).coerceIn(0f, 1f)
            val smoothed = if (hasPrevFrame) {
                val prev = smoothDepth[i]
                val diff = kotlin.math.abs(norm - prev)
                val alpha = if (diff < 0.06f) {
                    DEPTH_EMA_STILL
                } else {
                    val t = ((diff - 0.06f) / 0.22f).coerceIn(0f, 1f)
                    DEPTH_EMA_STILL + t * (DEPTH_EMA_MOTION - DEPTH_EMA_STILL)
                }
                prev + alpha * (norm - prev)
            } else {
                norm
            }
            smoothDepth[i] = smoothed
            outDepthBytes[i] = (smoothed * 255f).toInt().coerceIn(0, 255).toByte()
        }
        hasPrevFrame = true
        return true
    }

    private fun closeLocked() {
        runCatching { interpreter?.close() }
        interpreter = null
        runCatching { gpuDelegate?.close() }
        gpuDelegate = null
        hasPrevFrame = false
        hasPrevRange = false
    }

    fun close() {
        synchronized(interpreterLock) {
            closeLocked()
        }
    }
}
