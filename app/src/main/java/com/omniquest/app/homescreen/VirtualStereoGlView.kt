package com.omniquest.app.homescreen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

internal enum class VirtualStereoMode(val label: String, val shortLabel: String) {
    OFF("关闭 3D", "2D"),
    SBS("3D 模式", "3D"),
    DEPTH("3D 深度图", "深度图");

    val needsDepthModel: Boolean get() = this == SBS || this == DEPTH

    fun next(): VirtualStereoMode {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

/**
 * OpenGL ES 3.0 view that hosts a [VirtualDisplay] OES [SurfaceTexture] directly on the GPU
 * and optionally converts the live 2D stream into real-time stereoscopic 3D (SBS / Anaglyph / Depth)
 * using an on-device [MidasDepthEstimator].
 */
internal class VirtualStereoGlView(
    context: Context,
    private val estimator: MidasDepthEstimator,
    private val onSurfaceReady: (Surface, Int, Int) -> Unit,
    private val onSurfaceSizeChanged: (Int, Int) -> Unit,
    private val onStatsUpdate: (inferenceMs: Long, backend: String) -> Unit,
) : GLSurfaceView(context) {

    @Volatile var stereoMode: VirtualStereoMode = VirtualStereoMode.OFF
        set(value) {
            if (field != value) {
                field = value
                requestRender()
            }
        }
    @Volatile var disparityStrength: Float = 0.048f // comfortable cinema stereo depth without eye strain
    @Volatile var convergence: Float = 0.72f        // cinema zero-parallax plane: mostly recessed depth, gentle pop-out

    private val renderer = StereoRenderer()
    private var stereoLayerReady = false

    init {
        setEGLContextClientVersion(3)
        setRenderer(renderer)
        // Frame-driven rendering avoids redundant GPU draws and keeps 2D mode super smooth & cool.
        renderMode = RENDERMODE_WHEN_DIRTY
        preserveEGLContextOnPause = true
    }

    override fun surfaceCreated(holder: android.view.SurfaceHolder) {
        // Must invoke BEFORE super.surfaceCreated(holder) so HorizonOS configures the SurfaceView
        // compositor layer as Side-by-Side (left half -> left eye, right half -> right eye)
        // from the very first frame (dynamic 0->1 toggle on an active layer is ignored by vrshell).
        stereoLayerReady = runCatching {
            val method = setStereoCompositionMethod ?: return@runCatching false
            method.invoke(null, this, 1)
            true
        }.onFailure {
            Log.w(TAG, "setStereoComposition(1) failed", it)
        }.getOrDefault(false)
        Log.i(TAG, "surfaceCreated: HorizonOS setStereoComposition(1) = $stereoLayerReady")
        super.surfaceCreated(holder)
    }

    fun releaseResources() {
        queueEvent { renderer.release() }
        renderer.shutdownInference()
    }

    private inner class StereoRenderer : Renderer {
        private var program = 0
        private var oesTextureId = 0
        private var depthTextureId = 0
        private var surfaceTexture: SurfaceTexture? = null
        private var inputSurface: Surface? = null
        private var uTexMatrixLoc = -1
        private var uVideoTexLoc = -1
        private var uDepthTexLoc = -1
        private var uModeLoc = -1
        private var uDisparityLoc = -1
        private var uConvergenceLoc = -1
        private var uTexelSizeLoc = -1
        private var surfaceReported = false
        private var viewWidth = 1
        private var viewHeight = 1
        private var renderWidth = VirtualAppSessionManager.DEFAULT_WIDTH
        private var renderHeight = VirtualAppSessionManager.DEFAULT_HEIGHT
        private var bufferWidth = 1
        private var bufferHeight = 1

        private val texMatrix = FloatArray(16)
        private val frameAvailable = AtomicBoolean(false)

        // Depth readback & async inference state
        private val inferenceExecutor = Executors.newSingleThreadExecutor()
        private val inferenceBusy = AtomicBoolean(false)
        private var lastCaptureTimeMs = 0L
        private var readbackFbo = 0
        private var readbackTex = 0
        private val readbackSize = MidasDepthEstimator.INPUT_SIZE
        private val readbackBuffer: ByteBuffer = ByteBuffer
            .allocateDirect(readbackSize * readbackSize * 4)
            .order(ByteOrder.nativeOrder())
        private val readbackPixels = IntArray(readbackSize * readbackSize)
        private val readbackBitmap = Bitmap.createBitmap(readbackSize, readbackSize, Bitmap.Config.ARGB_8888)
        private val depthBytes = ByteArray(readbackSize * readbackSize)
        private val pendingDepthUpload = AtomicBoolean(false)
        private val depthUploadBuffer: ByteBuffer = ByteBuffer
            .allocateDirect(readbackSize * readbackSize)
            .order(ByteOrder.nativeOrder())

        private val quadVertices: FloatBuffer = ByteBuffer.allocateDirect(4 * 4 * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                // x, y, u, v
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

        private var copyProgram = 0
        private var copyTexMatrixLoc = -1
        private var copyVideoTexLoc = -1

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            GLES30.glClearColor(0.05f, 0.06f, 0.08f, 1f)
            program = buildProgram(VERTEX_SHADER, STEREO_FRAGMENT_SHADER)
            uTexMatrixLoc = GLES30.glGetUniformLocation(program, "uTexMatrix")
            uVideoTexLoc = GLES30.glGetUniformLocation(program, "uVideoTex")
            uDepthTexLoc = GLES30.glGetUniformLocation(program, "uDepthTex")
            uModeLoc = GLES30.glGetUniformLocation(program, "uMode")
            uDisparityLoc = GLES30.glGetUniformLocation(program, "uDisparity")
            uConvergenceLoc = GLES30.glGetUniformLocation(program, "uConvergence")
            uTexelSizeLoc = GLES30.glGetUniformLocation(program, "uTexelSize")

            copyProgram = buildProgram(VERTEX_SHADER, COPY_FRAGMENT_SHADER)
            copyTexMatrixLoc = GLES30.glGetUniformLocation(copyProgram, "uTexMatrix")
            copyVideoTexLoc = GLES30.glGetUniformLocation(copyProgram, "uVideoTex")

            oesTextureId = createOesTexture()
            depthTextureId = createDepthTexture()
            setupReadbackFbo()

            val st = SurfaceTexture(oesTextureId).apply {
                setDefaultBufferSize(VirtualAppSessionManager.DEFAULT_WIDTH, VirtualAppSessionManager.DEFAULT_HEIGHT)
                setOnFrameAvailableListener {
                    frameAvailable.set(true)
                    requestRender()
                }
            }
            surfaceTexture = st
            inputSurface = Surface(st)
            surfaceReported = false
        }

        private fun queryRealBufferSize() {
            val dpy = EGL14.eglGetCurrentDisplay()
            val surf = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
            if (dpy != EGL14.EGL_NO_DISPLAY && surf != EGL14.EGL_NO_SURFACE) {
                val wArr = IntArray(1)
                val hArr = IntArray(1)
                EGL14.eglQuerySurface(dpy, surf, EGL14.EGL_WIDTH, wArr, 0)
                EGL14.eglQuerySurface(dpy, surf, EGL14.EGL_HEIGHT, hArr, 0)
                if (wArr[0] > 0 && hArr[0] > 0) {
                    bufferWidth = wArr[0]
                    bufferHeight = hArr[0]
                    return
                }
            }
            bufferWidth = if (stereoLayerReady) viewWidth * 2 else viewWidth
            bufferHeight = viewHeight
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            viewWidth = width.coerceAtLeast(1)
            viewHeight = height.coerceAtLeast(1)
            queryRealBufferSize()
            val (hiW, hiH, hiDpi) = VirtualAppSessionManager.computeHighResTarget(viewWidth, viewHeight)
            renderWidth = hiW
            renderHeight = hiH
            Log.i(TAG, "onSurfaceChanged: view=${viewWidth}x${viewHeight}, virtualRender=${hiW}x${hiH}@${hiDpi}dpi, eglBuffer=${bufferWidth}x${bufferHeight}, stereoLayer=$stereoLayerReady")
            GLES30.glViewport(0, 0, bufferWidth, bufferHeight)
            val s = inputSurface ?: return
            if (!surfaceReported) {
                surfaceReported = true
                surfaceTexture?.setDefaultBufferSize(hiW, hiH)
                post { onSurfaceReady(s, viewWidth, viewHeight) }
            } else {
                surfaceTexture?.setDefaultBufferSize(hiW, hiH)
                post { onSurfaceSizeChanged(viewWidth, viewHeight) }
            }
        }

        override fun onDrawFrame(gl: GL10?) {
            val st = surfaceTexture ?: return
            val hasNewFrame = frameAvailable.compareAndSet(true, false)
            if (hasNewFrame) {
                runCatching { st.updateTexImage() }
            }
            st.getTransformMatrix(texMatrix)

            val mode = stereoMode
            // Only read back & run AI depth inference when a NEW video frame arrived in AI 3D / Depth mode.
            if (hasNewFrame && mode.needsDepthModel && estimator.isReady) {
                maybeDispatchDepthInference()
            }

            if (pendingDepthUpload.compareAndSet(true, false)) {
                synchronized(depthUploadBuffer) {
                    depthUploadBuffer.rewind()
                    GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTextureId)
                    GLES30.glTexSubImage2D(
                        GLES30.GL_TEXTURE_2D,
                        0,
                        0,
                        0,
                        readbackSize,
                        readbackSize,
                        GLES30.GL_RED,
                        GLES30.GL_UNSIGNED_BYTE,
                        depthUploadBuffer,
                    )
                }
            }

            queryRealBufferSize()
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glViewport(0, 0, bufferWidth, bufferHeight)

            GLES30.glUseProgram(program)
            GLES30.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)
            GLES30.glUniform1i(uModeLoc, mode.ordinal)
            GLES30.glUniform1f(uDisparityLoc, disparityStrength)
            GLES30.glUniform1f(uConvergenceLoc, convergence)
            if (uTexelSizeLoc >= 0) {
                GLES30.glUniform2f(
                    uTexelSizeLoc,
                    1f / renderWidth.coerceAtLeast(1).toFloat(),
                    1f / renderHeight.coerceAtLeast(1).toFloat(),
                )
            }

            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
            GLES30.glUniform1i(uVideoTexLoc, 0)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTextureId)
            GLES30.glUniform1i(uDepthTexLoc, 1)

            drawQuad()
        }

        private fun maybeDispatchDepthInference() {
            val now = System.currentTimeMillis()
            // Run depth updates up to ~30Hz for crisp motion tracking with low latency.
            if (now - lastCaptureTimeMs < 33L || !inferenceBusy.compareAndSet(false, true)) return
            lastCaptureTimeMs = now

            // Downsample current OES frame into the tiny 256x256 FBO (fast GPU pass)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, readbackFbo)
            GLES30.glViewport(0, 0, readbackSize, readbackSize)
            GLES30.glUseProgram(copyProgram)
            GLES30.glUniformMatrix4fv(copyTexMatrixLoc, 1, false, texMatrix, 0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
            GLES30.glUniform1i(copyVideoTexLoc, 0)
            drawQuad()

            readbackBuffer.rewind()
            GLES30.glReadPixels(
                0,
                0,
                readbackSize,
                readbackSize,
                GLES30.GL_RGBA,
                GLES30.GL_UNSIGNED_BYTE,
                readbackBuffer,
            )
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

            inferenceExecutor.execute {
                try {
                    // Direct RGBA ByteBuffer -> TFLite FloatBuffer (no Bitmap/IntArray round-trip)
                    if (estimator.estimateRgbaBottomUp(readbackBuffer, depthBytes)) {
                        synchronized(depthUploadBuffer) {
                            depthUploadBuffer.rewind()
                            depthUploadBuffer.put(depthBytes)
                        }
                        pendingDepthUpload.set(true)
                        requestRender()
                        post { onStatsUpdate(estimator.lastInferenceMs, estimator.backendLabel) }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Depth inference frame failed", e)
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

        private fun createOesTexture(): Int {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            val id = ids[0]
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            return id
        }

        private fun createDepthTexture(): Int {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            val id = ids[0]
            val neutral = ByteBuffer.allocateDirect(readbackSize * readbackSize)
            for (i in 0 until readbackSize * readbackSize) neutral.put(128.toByte())
            neutral.rewind()
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D,
                0,
                GLES30.GL_R8,
                readbackSize,
                readbackSize,
                0,
                GLES30.GL_RED,
                GLES30.GL_UNSIGNED_BYTE,
                neutral,
            )
            return id
        }

        private fun setupReadbackFbo() {
            val texIds = IntArray(1)
            GLES30.glGenTextures(1, texIds, 0)
            readbackTex = texIds[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, readbackTex)
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D,
                0,
                GLES30.GL_RGBA,
                readbackSize,
                readbackSize,
                0,
                GLES30.GL_RGBA,
                GLES30.GL_UNSIGNED_BYTE,
                null,
            )
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)

            val fboIds = IntArray(1)
            GLES30.glGenFramebuffers(1, fboIds, 0)
            readbackFbo = fboIds[0]
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, readbackFbo)
            GLES30.glFramebufferTexture2D(
                GLES30.GL_FRAMEBUFFER,
                GLES30.GL_COLOR_ATTACHMENT0,
                GLES30.GL_TEXTURE_2D,
                readbackTex,
                0,
            )
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        }

        private fun buildProgram(vsSource: String, fsSource: String): Int {
            val vs = compileShader(GLES30.GL_VERTEX_SHADER, vsSource)
            val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fsSource)
            val prog = GLES30.glCreateProgram()
            GLES30.glAttachShader(prog, vs)
            GLES30.glAttachShader(prog, fs)
            GLES30.glLinkProgram(prog)
            val status = IntArray(1)
            GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, status, 0)
            if (status[0] == 0) {
                Log.e(TAG, "Program link failed: ${GLES30.glGetProgramInfoLog(prog)}")
            }
            GLES30.glDeleteShader(vs)
            GLES30.glDeleteShader(fs)
            return prog
        }

        private fun compileShader(type: Int, src: String): Int {
            val shader = GLES30.glCreateShader(type)
            GLES30.glShaderSource(shader, src)
            GLES30.glCompileShader(shader)
            val status = IntArray(1)
            GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                Log.e(TAG, "Shader compile failed: ${GLES30.glGetShaderInfoLog(shader)}")
            }
            return shader
        }

        fun shutdownInference() {
            inferenceExecutor.shutdown()
        }

        fun release() {
            runCatching { inputSurface?.release() }
            inputSurface = null
            runCatching { surfaceTexture?.release() }
            surfaceTexture = null
            if (oesTextureId != 0) GLES30.glDeleteTextures(1, intArrayOf(oesTextureId), 0)
            if (depthTextureId != 0) GLES30.glDeleteTextures(1, intArrayOf(depthTextureId), 0)
            if (readbackTex != 0) GLES30.glDeleteTextures(1, intArrayOf(readbackTex), 0)
            if (readbackFbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(readbackFbo), 0)
            if (program != 0) GLES30.glDeleteProgram(program)
            if (copyProgram != 0) GLES30.glDeleteProgram(copyProgram)
            oesTextureId = 0
            depthTextureId = 0
            readbackTex = 0
            readbackFbo = 0
            program = 0
            copyProgram = 0
        }
    }

    companion object {
        private const val TAG = "VirtualStereoGl"

        // Reuses the exact HorizonOS native stereo API proven in HomeStereoRetreat.kt:
        // mode 1 = Side-by-Side (left half -> LEFT eye, right half -> RIGHT eye) inside a normal 2D window!
        private val setStereoCompositionMethod by lazy {
            sequenceOf("horizonos.view.SurfaceViewExt", "metavr.view.SurfaceViewExt")
                .mapNotNull { name ->
                    runCatching {
                        Class.forName(name).getMethod(
                            "setStereoComposition",
                            android.view.SurfaceView::class.java,
                            Integer.TYPE,
                        )
                    }.getOrNull()
                }
                .firstOrNull()
        }

        private const val VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;
out vec2 vUv;
void main() {
    vUv = aUv;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
"""

        private const val COPY_FRAGMENT_SHADER = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
in vec2 vUv;
uniform samplerExternalOES uVideoTex;
uniform mat4 uTexMatrix;
out vec4 fragColor;
void main() {
    vec2 uv = (uTexMatrix * vec4(vUv, 0.0, 1.0)).xy;
    fragColor = texture(uVideoTex, uv);
}
"""

        // iw3-inspired edge-aware depth warp shader supporting:
        // uMode == 0: 2D passthrough
        // uMode == 1: Side-by-Side (SBS) stereoscopic 3D
        // uMode == 2: Red-Cyan Anaglyph 3D preview (for direct inspection on 2D Quest panel)
        // uMode == 3: Live depth map visualization
        private const val STEREO_FRAGMENT_SHADER = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 vUv;
uniform samplerExternalOES uVideoTex;
uniform sampler2D uDepthTex;
uniform mat4 uTexMatrix;
uniform int uMode;
uniform float uDisparity;
uniform float uConvergence;
uniform vec2 uTexelSize;
out vec4 fragColor;

vec4 sampleRaw(vec2 uv) {
    vec2 clamped = clamp(uv, 0.0, 1.0);
    vec2 transformed = (uTexMatrix * vec4(clamped, 0.0, 1.0)).xy;
    return texture(uVideoTex, transformed);
}

float sampleDepthEdgeAware(vec2 uv) {
    // Joint bilateral upsampling: align 256x256 depth edges with the sharp RGB silhouette
    // to prevent foreground/background jelly warping around people and small objects.
    vec2 duv = vec2(uv.x, 1.0 - uv.y);
    vec3 c0 = sampleRaw(uv).rgb;
    float d0 = texture(uDepthTex, duv).r;
    vec2 e = vec2(1.0 / 256.0, 1.0 / 256.0);
    vec2 ce = vec2(1.0 / 256.0, 1.0 / 256.0);

    vec3 c1 = sampleRaw(uv + vec2(ce.x, 0.0)).rgb;
    vec3 c2 = sampleRaw(uv - vec2(ce.x, 0.0)).rgb;
    vec3 c3 = sampleRaw(uv + vec2(0.0, ce.y)).rgb;
    vec3 c4 = sampleRaw(uv - vec2(0.0, ce.y)).rgb;

    float d1 = texture(uDepthTex, duv + vec2(e.x, 0.0)).r;
    float d2 = texture(uDepthTex, duv - vec2(e.x, 0.0)).r;
    float d3 = texture(uDepthTex, duv + vec2(0.0, e.y)).r;
    float d4 = texture(uDepthTex, duv - vec2(0.0, e.y)).r;

    float w0 = 2.0;
    float w1 = exp(-dot(c1 - c0, c1 - c0) * 28.0);
    float w2 = exp(-dot(c2 - c0, c2 - c0) * 28.0);
    float w3 = exp(-dot(c3 - c0, c3 - c0) * 28.0);
    float w4 = exp(-dot(c4 - c0, c4 - c0) * 28.0);

    return (d0 * w0 + d1 * w1 + d2 * w2 + d3 * w3 + d4 * w4) / (w0 + w1 + w2 + w3 + w4);
}

vec4 sampleVideo(vec2 uv) {
    // Subtle contrast-adaptive sharpening (CAS-style unsharp mask) restores crisp text & 4K detail
    vec4 c = sampleRaw(uv);
    vec2 step = uTexelSize * 1.15;
    vec3 blur = (
        sampleRaw(uv + vec2(step.x, 0.0)).rgb +
        sampleRaw(uv - vec2(step.x, 0.0)).rgb +
        sampleRaw(uv + vec2(0.0, step.y)).rgb +
        sampleRaw(uv - vec2(0.0, step.y)).rgb
    ) * 0.25;
    vec3 sharp = clamp(c.rgb + (c.rgb - blur) * 0.42, 0.0, 1.0);
    return vec4(sharp, c.a);
}

vec2 warpUv(vec2 uv, float eyeSign) {
    // Smoothly taper disparity near left/right borders to eliminate window-edge clipping
    // WITHOUT zooming or cropping the top/bottom navigation bar.
    float edgeFade = smoothstep(0.0, 0.045, uv.x) * smoothstep(0.0, 0.045, 1.0 - uv.x);
    float d = sampleDepthEdgeAware(uv);
    float shift = (d - uConvergence) * uDisparity * eyeSign * edgeFade;
    vec2 uv1 = vec2(clamp(uv.x - shift, 0.0, 1.0), uv.y);
    float d2 = sampleDepthEdgeAware(uv1);
    // Clamp sudden depth jumps between iterations to prevent stretched jelly artifacts on thin objects.
    float dBlended = mix(d, d2, 0.55);
    float shift2 = (dBlended - uConvergence) * uDisparity * eyeSign * edgeFade;
    return vec2(clamp(uv.x - shift2, 0.0, 1.0), uv.y);
}

vec3 depthColor(float d) {
    vec3 far = vec3(0.08, 0.12, 0.38);
    vec3 mid = vec3(0.10, 0.72, 0.85);
    vec3 near = vec3(1.00, 0.90, 0.32);
    return d < 0.5 ? mix(far, mid, d * 2.0) : mix(mid, near, (d - 0.5) * 2.0);
}

void main() {
    float isRight = vUv.x >= 0.5 ? 1.0 : 0.0;
    vec2 eyeUv = vec2(isRight > 0.5 ? (vUv.x - 0.5) * 2.0 : vUv.x * 2.0, vUv.y);
    if (uMode == 0) {
        // Always output matching SBS halves so HorizonOS setStereoComposition(1) shows ONE crisp 2D image.
        fragColor = sampleVideo(eyeUv);
        return;
    }
    if (uMode == 2) {
        float d = sampleDepthEdgeAware(eyeUv);
        fragColor = vec4(depthColor(d), 1.0);
        return;
    }
    // uMode == 1: AI depth-warped SBS 3D
    // Crossed disparity: near objects (d > convergence) shift RIGHT in left eye (uv - positive)
    // and LEFT in right eye (uv + positive).
    float eyeSign = isRight > 0.5 ? -0.5 : 0.5;
    fragColor = sampleVideo(warpUv(eyeUv, eyeSign));
}
"""
    }
}
