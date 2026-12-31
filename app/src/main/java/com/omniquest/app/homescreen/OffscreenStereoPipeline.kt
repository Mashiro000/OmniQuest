package com.omniquest.app.homescreen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import kotlinx.coroutines.runBlocking
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Headless EGL14 + GLES3 renderer that reads a 2D [VirtualDisplay] OES stream and renders
 * a true Side-by-Side (2560x720 = 1280x720 per eye) output onto an [outputSurface] owned by
 * Meta Spatial SDK's `StereoMode.LeftRight` panel.
 *
 * - When [stereoEnabled] is false: draws identical full-frame 2D into both halves so each eye
 *   sees a crisp single 2D image with zero double-image and zero depth inference overhead.
 * - When [stereoEnabled] is true: runs live Depth Anything inference asynchronously (~15Hz on new
 *   frames only) and draws left-eye / right-eye warped images into the left / right halves.
 *   Horizon OS OpenXR hardware compositor sends left half ONLY to left eye and right half ONLY
 *   to right eye for TRUE optical stereoscopic 3D.
 */
internal class OffscreenStereoPipeline(
    private val context: Context,
    private val outputSurface: Surface,
    private val perEyeWidth: Int = VirtualAppSessionManager.DEFAULT_WIDTH,
    private val perEyeHeight: Int = VirtualAppSessionManager.DEFAULT_HEIGHT,
    private val onInputSurfaceReady: (Surface) -> Unit,
) {
    @Volatile var stereoEnabled: Boolean = false
        set(value) {
            field = value
            handler.post { renderIfReady(force = true) }
        }
    @Volatile var disparityStrength: Float = 0.028f
    @Volatile var convergence: Float = 0.45f

    private val thread = HandlerThread("OffscreenStereo").apply { start() }
    private val handler = Handler(thread.looper)
    private val inferenceExecutor = Executors.newSingleThreadExecutor()
    private val inferenceBusy = AtomicBoolean(false)
    private val pendingDepthUpload = AtomicBoolean(false)
    private val frameAvailable = AtomicBoolean(false)
    private val estimator = MidasDepthEstimator(context.applicationContext)

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var released = false

    private var program = 0
    private var copyProgram = 0
    private var oesTextureId = 0
    private var depthTextureId = 0
    private var readbackFbo = 0
    private var readbackTex = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var inputSurface: Surface? = null

    private var uTexMatrixLoc = -1
    private var uVideoTexLoc = -1
    private var uDepthTexLoc = -1
    private var uStereoLoc = -1
    private var uDisparityLoc = -1
    private var uConvergenceLoc = -1
    private var copyTexMatrixLoc = -1
    private var copyVideoTexLoc = -1

    private val texMatrix = FloatArray(16)
    private val readbackSize = MidasDepthEstimator.INPUT_SIZE
    private val readbackBuffer: ByteBuffer = ByteBuffer
        .allocateDirect(readbackSize * readbackSize * 4)
        .order(ByteOrder.nativeOrder())
    private val readbackPixels = IntArray(readbackSize * readbackSize)
    private val readbackBitmap = Bitmap.createBitmap(readbackSize, readbackSize, Bitmap.Config.ARGB_8888)
    private val depthBytes = ByteArray(readbackSize * readbackSize)
    private val depthUploadBuffer: ByteBuffer = ByteBuffer
        .allocateDirect(readbackSize * readbackSize)
        .order(ByteOrder.nativeOrder())
    private var lastCaptureTimeMs = 0L

    private val quadVertices: FloatBuffer = ByteBuffer.allocateDirect(4 * 4 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(
                floatArrayOf(
                    -1f, -1f, 0f, 0f,
                     1f, -1f, 1f, 0f,
                    -1f,  1f, 0f, 1f,
                     1f,  1f, 1f, 1f,
                )
            )
            position(0)
        }

    fun start() {
        handler.post {
            if (released) return@post
            if (!initEgl()) return@post
            initGl()
            val st = SurfaceTexture(oesTextureId).apply {
                setDefaultBufferSize(perEyeWidth, perEyeHeight)
                setOnFrameAvailableListener({
                    frameAvailable.set(true)
                    renderIfReady(force = false)
                }, handler)
            }
            surfaceTexture = st
            val surf = Surface(st)
            inputSurface = surf
            onInputSurfaceReady(surf)
        }
    }

    fun ensureModelLoaded() {
        if (estimator.isReady || released) return
        inferenceExecutor.execute {
            val directLoad = estimator.loadBundledOrFile()
            if (directLoad.isSuccess) return@execute

            // The model is intentionally absent from the APK. Download it only after the
            // user enables stereoscopic mode, then keep it in app storage for later use.
            val downloaded = runBlocking {
                MidasDepthEstimator.downloadModelIfMissing(context) { pct ->
                    Log.d(TAG, "Downloading depth model: $pct%")
                }
            }
            downloaded.fold(
                onSuccess = { file ->
                    estimator.load(file).onFailure {
                        Log.w(TAG, "Failed to load downloaded depth model", it)
                    }
                },
                onFailure = { error ->
                    Log.w(TAG, "Failed to download depth model", error)
                },
            )
            if (estimator.isReady) return@execute
            directLoad.exceptionOrNull()?.let {
                Log.w(TAG, "Bundled depth model unavailable", it)
            }
        }
    }

    private fun initEgl(): Boolean {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) return false
        val version = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) return false
        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, 1, numConfigs, 0)
        val config = configs[0] ?: return false
        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        val surfAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, outputSurface, surfAttribs, 0)
        if (eglSurface == EGL14.EGL_NO_SURFACE) return false
        return EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
    }

    private fun initGl() {
        program = buildProgram(VERTEX_SHADER, STEREO_SBS_SHADER)
        uTexMatrixLoc = GLES30.glGetUniformLocation(program, "uTexMatrix")
        uVideoTexLoc = GLES30.glGetUniformLocation(program, "uVideoTex")
        uDepthTexLoc = GLES30.glGetUniformLocation(program, "uDepthTex")
        uStereoLoc = GLES30.glGetUniformLocation(program, "uStereo")
        uDisparityLoc = GLES30.glGetUniformLocation(program, "uDisparity")
        uConvergenceLoc = GLES30.glGetUniformLocation(program, "uConvergence")

        copyProgram = buildProgram(VERTEX_SHADER, COPY_SHADER)
        copyTexMatrixLoc = GLES30.glGetUniformLocation(copyProgram, "uTexMatrix")
        copyVideoTexLoc = GLES30.glGetUniformLocation(copyProgram, "uVideoTex")

        val ids = IntArray(2)
        GLES30.glGenTextures(2, ids, 0)
        oesTextureId = ids[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        depthTextureId = ids[1]
        val neutral = ByteBuffer.allocateDirect(readbackSize * readbackSize)
        repeat(readbackSize * readbackSize) { neutral.put(128.toByte()) }
        neutral.rewind()
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTextureId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, readbackSize, readbackSize, 0,
            GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, neutral,
        )

        val texIds = IntArray(1)
        GLES30.glGenTextures(1, texIds, 0)
        readbackTex = texIds[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, readbackTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, readbackSize, readbackSize, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null,
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)

        val fboIds = IntArray(1)
        GLES30.glGenFramebuffers(1, fboIds, 0)
        readbackFbo = fboIds[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, readbackFbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, readbackTex, 0,
        )
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun renderIfReady(force: Boolean) {
        if (released || eglSurface == EGL14.EGL_NO_SURFACE) return
        val st = surfaceTexture ?: return
        val hasNew = frameAvailable.compareAndSet(true, false)
        if (!hasNew && !force && !pendingDepthUpload.get()) return
        if (hasNew) {
            runCatching { st.updateTexImage() }
        }
        st.getTransformMatrix(texMatrix)

        if (hasNew && stereoEnabled && estimator.isReady) {
            maybeDispatchDepth()
        }
        if (pendingDepthUpload.compareAndSet(true, false)) {
            synchronized(depthUploadBuffer) {
                depthUploadBuffer.rewind()
                GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTextureId)
                GLES30.glTexSubImage2D(
                    GLES30.GL_TEXTURE_2D, 0, 0, 0, readbackSize, readbackSize,
                    GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, depthUploadBuffer,
                )
            }
        }

        val outW = perEyeWidth * 2
        val outH = perEyeHeight
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, outW, outH)
        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)
        GLES30.glUniform1i(uStereoLoc, if (stereoEnabled && estimator.isReady) 1 else 0)
        GLES30.glUniform1f(uDisparityLoc, disparityStrength)
        GLES30.glUniform1f(uConvergenceLoc, convergence)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES30.glUniform1i(uVideoTexLoc, 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTextureId)
        GLES30.glUniform1i(uDepthTexLoc, 1)

        drawQuad()
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun maybeDispatchDepth() {
        val now = System.currentTimeMillis()
        if (now - lastCaptureTimeMs < 66L || !inferenceBusy.compareAndSet(false, true)) return
        lastCaptureTimeMs = now
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, readbackFbo)
        GLES30.glViewport(0, 0, readbackSize, readbackSize)
        GLES30.glUseProgram(copyProgram)
        GLES30.glUniformMatrix4fv(copyTexMatrixLoc, 1, false, texMatrix, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES30.glUniform1i(copyVideoTexLoc, 0)
        drawQuad()
        readbackBuffer.rewind()
        GLES30.glReadPixels(0, 0, readbackSize, readbackSize, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, readbackBuffer)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        inferenceExecutor.execute {
            try {
                readbackBuffer.rewind()
                for (y in 0 until readbackSize) {
                    val srcRow = (readbackSize - 1 - y) * readbackSize * 4
                    val dstRow = y * readbackSize
                    for (x in 0 until readbackSize) {
                        val idx = srcRow + x * 4
                        val r = readbackBuffer.get(idx).toInt() and 0xFF
                        val g = readbackBuffer.get(idx + 1).toInt() and 0xFF
                        val b = readbackBuffer.get(idx + 2).toInt() and 0xFF
                        readbackPixels[dstRow + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
                readbackBitmap.setPixels(readbackPixels, 0, readbackSize, 0, 0, readbackSize, readbackSize)
                if (estimator.estimate(readbackBitmap, depthBytes)) {
                    synchronized(depthUploadBuffer) {
                        depthUploadBuffer.rewind()
                        depthUploadBuffer.put(depthBytes)
                    }
                    pendingDepthUpload.set(true)
                    handler.post { renderIfReady(force = false) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Depth inference failed", e)
            } finally {
                inferenceBusy.set(false)
            }
        }
    }

    private fun drawQuad() {
        quadVertices.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, quadVertices)
        quadVertices.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, quadVertices)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
    }

    private fun buildProgram(vsSrc: String, fsSrc: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vsSrc)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fsSrc)
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, vs)
        GLES30.glAttachShader(p, fs)
        GLES30.glLinkProgram(p)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        return p
    }

    private fun compileShader(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        return s
    }

    fun release() {
        if (released) return
        released = true
        inferenceExecutor.shutdown()
        handler.post {
            runCatching { inputSurface?.release() }
            inputSurface = null
            runCatching { surfaceTexture?.release() }
            surfaceTexture = null
            estimator.close()
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
                if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                EGL14.eglTerminate(eglDisplay)
            }
            eglDisplay = EGL14.EGL_NO_DISPLAY
            eglContext = EGL14.EGL_NO_CONTEXT
            eglSurface = EGL14.EGL_NO_SURFACE
            thread.quitSafely()
        }
    }

    companion object {
        private const val TAG = "OffscreenStereo"
        private const val VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;
out vec2 vUv;
void main() {
    vUv = aUv;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
"""
        private const val COPY_SHADER = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
in vec2 vUv;
uniform samplerExternalOES uVideoTex;
uniform mat4 uTexMatrix;
out vec4 fragColor;
void main() {
    fragColor = texture(uVideoTex, (uTexMatrix * vec4(vUv, 0.0, 1.0)).xy);
}
"""
        // Renders Left half for LEFT EYE and Right half for RIGHT EYE.
        // Hardware StereoMode.LeftRight in Meta Spatial SDK sends each half ONLY to its matching eye!
        private const val STEREO_SBS_SHADER = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
in vec2 vUv;
uniform samplerExternalOES uVideoTex;
uniform sampler2D uDepthTex;
uniform mat4 uTexMatrix;
uniform int uStereo;
uniform float uDisparity;
uniform float uConvergence;
out vec4 fragColor;

float sampleDepthSmooth(vec2 uv) {
    vec2 duv = vec2(uv.x, 1.0 - uv.y);
    float d0 = texture(uDepthTex, duv).r;
    vec2 e = vec2(1.0 / 256.0, 1.0 / 256.0);
    return (d0 * 2.0
        + texture(uDepthTex, duv + vec2(e.x, 0.0)).r
        + texture(uDepthTex, duv - vec2(e.x, 0.0)).r
        + texture(uDepthTex, duv + vec2(0.0, e.y)).r
        + texture(uDepthTex, duv - vec2(0.0, e.y)).r) / 6.0;
}

vec4 sampleVideo(vec2 uv) {
    return texture(uVideoTex, (uTexMatrix * vec4(clamp(uv, 0.0, 1.0), 0.0, 1.0)).xy);
}

vec2 warpUv(vec2 uv, float eyeSign) {
    float edgeFade = smoothstep(0.0, 0.045, uv.x) * smoothstep(0.0, 0.045, 1.0 - uv.x);
    float d = sampleDepthSmooth(uv);
    float shift = (d - uConvergence) * uDisparity * eyeSign * edgeFade;
    vec2 uv1 = vec2(clamp(uv.x - shift, 0.0, 1.0), uv.y);
    float d2 = sampleDepthSmooth(uv1);
    float shift2 = (mix(d, d2, 0.55) - uConvergence) * uDisparity * eyeSign * edgeFade;
    return vec2(clamp(uv.x - shift2, 0.0, 1.0), uv.y);
}

void main() {
    float isRight = vUv.x >= 0.5 ? 1.0 : 0.0;
    vec2 eyeUv = vec2(isRight > 0.5 ? (vUv.x - 0.5) * 2.0 : vUv.x * 2.0, vUv.y);
    if (uStereo == 0) {
        fragColor = sampleVideo(eyeUv);
        return;
    }
    float eyeSign = isRight > 0.5 ? -0.5 : 0.5;
    fragColor = sampleVideo(warpUv(eyeUv, eyeSign));
}
"""
    }
}
