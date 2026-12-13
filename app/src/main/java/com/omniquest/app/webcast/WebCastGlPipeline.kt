package com.omniquest.app.webcast

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.media.ImageReader
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * GPU 帧路由：VirtualDisplay → SurfaceTexture(OES) → EGL 直接绘制到 MediaCodec 输入 Surface。
 *
 * 全程纹理零 CPU 拷贝；同时负责：
 * - 帧率限速（Quest 合成器 72–120Hz，按目标 30/60fps 丢帧）；
 * - 静止画面时定时重绘上一帧，保证新观众请求的 IDR 能立即产出；
 * - 仅在有 MJPEG 观众时，额外以 ~12fps 绘制一份 640 宽的小图到 ImageReader 并压 JPEG。
 */
class WebCastGlPipeline(
    private val width: Int,
    private val height: Int,
    private val fps: Int,
    private val encoderSurface: Surface?,
    private val mjpegWanted: () -> Boolean,
    private val onJpeg: (ByteArray) -> Unit,
    private val videoInUse: () -> Boolean = { true },
    private val throttleFps: Boolean = fps < 90
) {
    private val thread = HandlerThread("WebCast-GL").apply { start() }
    private val handler = Handler(thread.looper)
    private val jpegThread = HandlerThread("WebCast-Jpeg").apply { start() }
    private val jpegHandler = Handler(jpegThread.looper)

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var encoderEgl: EGLSurface = EGL14.EGL_NO_SURFACE
    private var jpegEgl: EGLSurface = EGL14.EGL_NO_SURFACE
    private var jpegReader: ImageReader? = null
    private val jpegBusy = AtomicBoolean(false)
    private val screenshotBusy = AtomicBoolean(false)
    private val jpegW = 640
    private val jpegH = ((640f * height / width).toInt() / 2) * 2

    private var program = 0
    private var texId = 0
    private var surfaceTexture: SurfaceTexture? = null
    lateinit var inputSurface: Surface
        private set
    private val texMatrix = FloatArray(16)
    private var hasFrame = false
    private var lastDrawNs = 0L
    private var nextDrawNs = 0L
    private var lastJpegMs = 0L
    private var lastActivityMs = 0L
    private var lastEncoderSubmitMs = Long.MIN_VALUE
    private var lastSourceTimestamp = Long.MIN_VALUE
    @Volatile var capturedFrames = 0L
        private set
    @Volatile var submittedFrames = 0L
        private set
    private val frameIntervalNs = 1_000_000_000L / fps
    @Volatile private var released = false

    private val quad: FloatBuffer = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 0f, 0f, 1f, -1f, 1f, 0f, -1f, 1f, 0f, 1f, 1f, 1f, 1f, 1f)); position(0)
    }

    fun start() {
        val latch = CountDownLatch(1)
        var err: Throwable? = null
        handler.post {
            try { setup() } catch (t: Throwable) { err = t }
            latch.countDown()
        }
        latch.await()
        err?.let { throw it }
        handler.postDelayed(idleTick, 250)
    }

    /** 外部请求立即出一帧（新观众连入 / IDR）。 */
    fun requestRedraw() {
        handler.post { if (!released && hasFrame) drawFrame(System.nanoTime(), force = true) }
    }

    fun captureFrame(onResult: (Result<Bitmap>) -> Unit) {
        if (released || !screenshotBusy.compareAndSet(false, true)) return
        handler.post {
            val frame = runCatching {
                check(hasFrame && !released) { "正在等待采集画面" }
                val surface = EGL14.eglCreatePbufferSurface(eglDisplay, eglConfig,
                    intArrayOf(EGL14.EGL_WIDTH, width, EGL14.EGL_HEIGHT, height, EGL14.EGL_NONE), 0)
                check(surface != EGL14.EGL_NO_SURFACE) { "设备无法创建当前尺寸的截图缓冲" }
                try {
                    check(EGL14.eglMakeCurrent(eglDisplay, surface, surface, eglContext))
                    render(width, height)
                    val pixels = ByteBuffer.allocateDirect(width * height * 4)
                    GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
                    check(GLES20.glGetError() == GLES20.GL_NO_ERROR) { "读取截图失败" }
                    pixels.rewind()
                    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                        copyPixelsFromBuffer(pixels)
                    }
                } finally {
                    EGL14.eglMakeCurrent(eglDisplay, encoderEgl, encoderEgl, eglContext)
                    EGL14.eglDestroySurface(eglDisplay, surface)
                }
            }
            jpegHandler.post {
                try {
                    onResult(frame.mapCatching { bitmap ->
                        try {
                            Bitmap.createBitmap(bitmap, 0, 0, width, height,
                                Matrix().apply { setScale(1f, -1f) }, false)
                        } finally {
                            bitmap.recycle()
                        }
                    })
                } finally {
                    screenshotBusy.set(false)
                }
            }
        }
    }

    private fun setup() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val ver = IntArray(2)
        check(EGL14.eglInitialize(eglDisplay, ver, 0, ver, 1)) { "eglInitialize failed" }
        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            0x3142 /* EGL_RECORDABLE_ANDROID */, 1,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        check(EGL14.eglChooseConfig(eglDisplay, attribs, 0, configs, 0, 1, num, 0) && num[0] > 0) { "eglChooseConfig failed" }
        eglConfig = configs[0]
        eglContext = EGL14.eglCreateContext(
            eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
        )
        check(eglContext != EGL14.EGL_NO_CONTEXT) { "eglCreateContext failed" }
        encoderEgl = if (encoderSurface != null) {
            EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, encoderSurface, intArrayOf(EGL14.EGL_NONE), 0)
        } else {
            EGL14.eglCreatePbufferSurface(eglDisplay, eglConfig,
                intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        }
        check(encoderEgl != EGL14.EGL_NO_SURFACE &&
            EGL14.eglMakeCurrent(eglDisplay, encoderEgl, encoderEgl, eglContext)) { "EGL surface failed" }

        program = buildProgram()
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        texId = tex[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        val st = SurfaceTexture(texId)
        st.setDefaultBufferSize(width, height)
        st.setOnFrameAvailableListener({ onFrameAvailable(it) }, handler)
        surfaceTexture = st
        inputSurface = Surface(st)
    }

    private fun onFrameAvailable(st: SurfaceTexture) {
        if (released) return
        runCatching {
            st.updateTexImage()
            hasFrame = true
            val timestamp = st.timestamp
            if (timestamp > 0 && timestamp == lastSourceTimestamp) return
            lastSourceTimestamp = timestamp
            capturedFrames++
            if (!videoInUse() && !mjpegWanted() && lastEncoderSubmitMs != Long.MIN_VALUE) return
            st.getTransformMatrix(texMatrix)
            drawFrame(timestamp.takeIf { it > 0 } ?: System.nanoTime(), force = false)
        }
    }

    private val idleTick = object : Runnable {
        override fun run() {
            if (released) return
            val now = SystemClock.uptimeMillis()
            val activeVideo = videoInUse()
            val activeMjpeg = mjpegWanted()
            if (!activeMjpeg) releaseJpegTarget()
            if (hasFrame && (activeVideo || activeMjpeg) && now - lastActivityMs >= 250L) {
                drawFrame(System.nanoTime(), force = true)
            }
            handler.postDelayed(this, if (activeVideo || activeMjpeg) 250L else 500L)
        }
    }

    private fun drawFrame(tsNs: Long, force: Boolean) {
        val activeVideo = videoInUse()
        val activeMjpeg = mjpegWanted()
        val needBootstrapFrame = lastEncoderSubmitMs == Long.MIN_VALUE
        // 零观众且未录制、已产出过初始化帧时彻底暂停 GL 渲染与送编，避免在后台与头显 VR 合成器争抢 GPU/VPU
        if (!force && !activeVideo && !activeMjpeg && !needBootstrapFrame) return
        if (!force && throttleFps && tsNs < nextDrawNs - frameIntervalNs / 5) return
        val pts = maxOf(tsNs, lastDrawNs + 1_000)
        lastDrawNs = pts
        nextDrawNs = if (force || nextDrawNs == 0L) pts + frameIntervalNs
            else maxOf(nextDrawNs + frameIntervalNs, pts)
        lastActivityMs = SystemClock.uptimeMillis()

        if (encoderSurface != null && (force || activeVideo || needBootstrapFrame)) {
            EGL14.eglMakeCurrent(eglDisplay, encoderEgl, encoderEgl, eglContext)
            render(width, height)
            EGLExt.eglPresentationTimeANDROID(eglDisplay, encoderEgl, pts)
            if (EGL14.eglSwapBuffers(eglDisplay, encoderEgl)) {
                lastEncoderSubmitMs = lastActivityMs
                submittedFrames++
            }
        }

        if (mjpegWanted() && lastActivityMs - lastJpegMs >= 80 && !jpegBusy.get()) {
            lastJpegMs = lastActivityMs
            ensureJpegTarget()
            if (jpegEgl != EGL14.EGL_NO_SURFACE) {
                EGL14.eglMakeCurrent(eglDisplay, jpegEgl, jpegEgl, eglContext)
                render(jpegW, jpegH)
                EGL14.eglSwapBuffers(eglDisplay, jpegEgl)
                EGL14.eglMakeCurrent(eglDisplay, encoderEgl, encoderEgl, eglContext)
            }
        }
    }

    private fun render(w: Int, h: Int) {
        GLES20.glViewport(0, 0, w, h)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(program)
        val aPos = GLES20.glGetAttribLocation(program, "aPos")
        val aTex = GLES20.glGetAttribLocation(program, "aTex")
        quad.position(0)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(aPos)
        quad.position(2)
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(aTex)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uTexM"), 1, false, texMatrix, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun ensureJpegTarget() {
        if (jpegReader != null) return
        val reader = ImageReader.newInstance(jpegW, jpegH, PixelFormat.RGBA_8888, 2)
        reader.setOnImageAvailableListener({ r -> encodeJpeg(r) }, jpegHandler)
        val s = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, reader.surface, intArrayOf(EGL14.EGL_NONE), 0)
        if (s == EGL14.EGL_NO_SURFACE) { reader.close(); return }
        jpegReader = reader
        jpegEgl = s
    }

    private fun releaseJpegTarget() {
        if (jpegEgl != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(eglDisplay, encoderEgl, encoderEgl, eglContext)
            EGL14.eglDestroySurface(eglDisplay, jpegEgl)
            jpegEgl = EGL14.EGL_NO_SURFACE
        }
        jpegReader?.let { r -> jpegHandler.post { runCatching { r.close() } } }
        jpegReader = null
    }

    private var jpegBitmap: Bitmap? = null
    private val jpegOut = ByteArrayOutputStream(64 * 1024)

    private fun encodeJpeg(reader: ImageReader) {
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        jpegBusy.set(true)
        try {
            val plane = image.planes[0]
            val rowPixels = plane.rowStride / plane.pixelStride
            val bmp = jpegBitmap?.takeIf { it.width == rowPixels && it.height == image.height }
                ?: Bitmap.createBitmap(rowPixels, image.height, Bitmap.Config.ARGB_8888).also { jpegBitmap = it }
            bmp.copyPixelsFromBuffer(plane.buffer)
            val cropped = if (rowPixels != image.width) Bitmap.createBitmap(bmp, 0, 0, image.width, image.height) else bmp
            jpegOut.reset()
            cropped.compress(Bitmap.CompressFormat.JPEG, 70, jpegOut)
            if (cropped !== bmp) cropped.recycle()
            onJpeg(jpegOut.toByteArray())
        } catch (_: Throwable) {
        } finally {
            image.close()
            jpegBusy.set(false)
        }
    }

    fun release() {
        if (released) return
        released = true
        val latch = CountDownLatch(1)
        handler.removeCallbacksAndMessages(null)
        handler.post {
            runCatching { releaseJpegTarget() }
            runCatching { surfaceTexture?.setOnFrameAvailableListener(null) }
            runCatching { if (::inputSurface.isInitialized) inputSurface.release() }
            runCatching { surfaceTexture?.release() }
            runCatching { encoderSurface?.release() }
            runCatching {
                if (program != 0) GLES20.glDeleteProgram(program)
                if (texId != 0) GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
            }
            runCatching {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (encoderEgl != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, encoderEgl)
                if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                EGL14.eglReleaseThread()
                if (eglDisplay != EGL14.EGL_NO_DISPLAY) EGL14.eglTerminate(eglDisplay)
            }
            latch.countDown()
        }
        latch.await(2, java.util.concurrent.TimeUnit.SECONDS)
        thread.quitSafely()
        jpegThread.quitSafely()
        jpegBitmap = null
    }

    private fun buildProgram(): Int {
        val vs = """
            attribute vec4 aPos; attribute vec4 aTex; uniform mat4 uTexM; varying vec2 vTex;
            void main(){ gl_Position = aPos; vTex = (uTexM * aTex).xy; }
        """.trimIndent()
        val fs = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float; varying vec2 vTex; uniform samplerExternalOES sTex;
            void main(){ gl_FragColor = texture2D(sTex, vTex); }
        """.trimIndent()
        fun compile(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src)
            GLES20.glCompileShader(s)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "shader: " + GLES20.glGetShaderInfoLog(s) }
            return s
        }
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, compile(GLES20.GL_VERTEX_SHADER, vs))
        GLES20.glAttachShader(p, compile(GLES20.GL_FRAGMENT_SHADER, fs))
        GLES20.glLinkProgram(p)
        return p
    }
}
