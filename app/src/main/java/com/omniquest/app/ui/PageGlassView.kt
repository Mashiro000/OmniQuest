package com.omniquest.app.ui

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import android.graphics.SurfaceTexture
import android.opengl.EGL14 as E
import android.opengl.GLES30 as G
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.TextureView
import com.omniquest.app.R

internal val glassIconIds = listOf(
    R.id.ic_glass_smart_overview, R.id.ic_glass_cleaner, R.id.ic_glass_cleaner_tools,
    R.id.ic_glass_space_lens, R.id.ic_glass_background_guard, R.id.ic_glass_startup,
    R.id.ic_glass_game_tuning, R.id.ic_glass_app_manager
)
private data class Pose(val id: Int, val yaw: Float, val key: Int)

// TextureView is the transparent Android output surface. The shader has no texture inputs.
internal class PageGlassView(context: Context, val failed: () -> Unit) :
    TextureView(context), TextureView.SurfaceTextureListener {
    private var renderer: GlassWindow? = null
    private var pose = Pose(1,0f,0)
    init { isOpaque = false; surfaceTextureListener = this }

    fun update(id: Int, yaw: Float, key: Int) {
        val next = Pose(glassIconIds.indexOf(id)+1,yaw.coerceIn(-15f,15f),key)
        if (pose == next) return
        pose = next
        renderer?.request(next)
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, w: Int, h: Int) {
        renderer = GlassWindow(context.applicationContext,surface) { window ->
            post { if (renderer === window) failed() }
        }.also { it.request(pose) }
    }
    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture,w: Int,h: Int) {
        renderer?.request(pose)
    }
    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        val old = renderer ?: return true
        renderer = null
        old.close()
        return false
    }
}

private class GlassWindow(
    private val context: Context, private val output: SurfaceTexture,
    private val failed: (GlassWindow) -> Unit
) {
    // EGL calls and shared program uniforms are serialized on one worker. Keep
    // the linked program warm across route changes, never retain a View.
    companion object {
        private val queue = Handler(HandlerThread("OmniQuestGlass").apply { start() }.looper)
        private val display = E.eglGetDisplay(E.EGL_DEFAULT_DISPLAY)
        private var egl = E.EGL_NO_CONTEXT
        private var program = 0
        private val meshes = mutableMapOf<Int, Mesh>()
        private var windows = 0
        private val idle = Runnable {
            if (windows == 0 && egl != E.EGL_NO_CONTEXT) {
                E.eglDestroyContext(display,egl)
                E.eglReleaseThread()
                egl = E.EGL_NO_CONTEXT
                program=0
                meshes.clear()
            }
        }
    }
    init {
        queue.post {
            queue.removeCallbacks(idle)
            windows++
        }
    }
    private var window = E.EGL_NO_SURFACE
    private data class Mesh(val vertices: Int, val indices: Int, val count: Int)
    private fun asset(name: String) = context.assets.open("lite_glass/$name").bufferedReader().use { it.readText() }
    @Volatile private var latest = Pose(1,0f,0)
    @Volatile private var closed = false
    private var broken = false
    private val quick = Runnable { render() }

    fun request(pose: Pose) {
        if (closed) return
        latest = pose
        queue.removeCallbacks(quick)
        queue.post(quick)
    }
    fun close() {
        closed = true
        queue.removeCallbacks(quick)
        queue.post {
            E.eglMakeCurrent(display,E.EGL_NO_SURFACE,E.EGL_NO_SURFACE,E.EGL_NO_CONTEXT)
            if (window!=E.EGL_NO_SURFACE) E.eglDestroySurface(display,window)
            output.release()
            if (--windows == 0) queue.postDelayed(idle, 60000)
        }
    }

    private fun initialize() {
        check(E.eglInitialize(display,null,0,null,0))
        val options = intArrayOf(E.EGL_SURFACE_TYPE,E.EGL_WINDOW_BIT,E.EGL_RENDERABLE_TYPE,0x40,
            E.EGL_RED_SIZE,8,E.EGL_GREEN_SIZE,8,E.EGL_BLUE_SIZE,8,E.EGL_ALPHA_SIZE,8,E.EGL_DEPTH_SIZE,16,E.EGL_NONE)
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val msaa = options.copyOf(options.size-1) + intArrayOf(E.EGL_SAMPLE_BUFFERS,1,E.EGL_SAMPLES,4,E.EGL_NONE)
        fun choose(attrs:IntArray):Boolean {
            val found=IntArray(1)
            return E.eglChooseConfig(display,attrs,0,configs,0,1,found,0) && found[0]>0
        }
        check(choose(msaa) || choose(options))
        if (egl == E.EGL_NO_CONTEXT) egl = E.eglCreateContext(display,configs[0],E.EGL_NO_CONTEXT,intArrayOf(E.EGL_CONTEXT_CLIENT_VERSION,3,E.EGL_NONE),0)
        window = E.eglCreateWindowSurface(display,configs[0],output,intArrayOf(E.EGL_NONE),0)
        check(window != E.EGL_NO_SURFACE && egl != E.EGL_NO_CONTEXT)
    }

    private fun u(key:String) = G.glGetUniformLocation(program,key)
    private fun bindProgram() {
        if (program==0) {
            val candidate=G.glCreateProgram()
            val status=IntArray(1)
            fun attach(type:Int,file:String) {
                val shader=G.glCreateShader(type)
                G.glShaderSource(shader,asset(file))
                G.glCompileShader(shader)
                G.glGetShaderiv(shader,G.GL_COMPILE_STATUS,status,0)
                check(status[0]!=0) { G.glGetShaderInfoLog(shader) }
                G.glAttachShader(candidate,shader)
                G.glDeleteShader(shader)
            }
            attach(G.GL_VERTEX_SHADER,"glass.vert")
            attach(G.GL_FRAGMENT_SHADER,"glass.frag")
            G.glLinkProgram(candidate)
            G.glGetProgramiv(candidate,G.GL_LINK_STATUS,status,0)
            check(status[0]!=0) { G.glGetProgramInfoLog(candidate) }
            program=candidate
        }
        G.glUseProgram(program)
    }

    // Header: two little-endian uint32 counts. Interleaved int16 position and
    // signed normalized normal, followed by unsigned 16-bit triangle indices.
    private fun upload(id: Int): Mesh {
        val bytes=context.assets.open("lite_glass/$id.bin").use { it.readBytes() }
        val data=ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.LITTLE_ENDIAN)
        data.put(bytes).rewind()
        val vertices=data.int
        val count=data.int
        require(vertices in 1..65535 && count>0 && count%3==0 && data.remaining()==vertices*12+count*2)
        val names=IntArray(2)
        G.glGenBuffers(2,names,0)
        G.glBindBuffer(G.GL_ARRAY_BUFFER,names[0])
        G.glBufferData(G.GL_ARRAY_BUFFER,vertices*12,data,G.GL_STATIC_DRAW)
        data.position(8+vertices*12)
        G.glBindBuffer(G.GL_ELEMENT_ARRAY_BUFFER,names[1])
        G.glBufferData(G.GL_ELEMENT_ARRAY_BUFFER,count*2,data,G.GL_STATIC_DRAW)
        return Mesh(names[0],names[1],count)
    }

    private fun render() {
        if (closed || broken) return
        try {
            if (window==E.EGL_NO_SURFACE) initialize()
            check(E.eglMakeCurrent(display,window,window,egl))
            val pose=latest
            bindProgram()
            val mesh=meshes.getOrPut(pose.id) { upload(pose.id) }
            G.glBindBuffer(G.GL_ARRAY_BUFFER,mesh.vertices)
            G.glBindBuffer(G.GL_ELEMENT_ARRAY_BUFFER,mesh.indices)
            G.glEnableVertexAttribArray(0)
            G.glEnableVertexAttribArray(1)
            G.glVertexAttribPointer(0,3,G.GL_SHORT,false,12,0)
            G.glVertexAttribPointer(1,3,G.GL_SHORT,true,12,6)
            G.glEnable(G.GL_DEPTH_TEST)
            G.glEnable(G.GL_CULL_FACE)
            // Surface dimensions can change after Compose reattaches a layer.
            val dimensions=IntArray(2)
            check(E.eglQuerySurface(display,window,E.EGL_WIDTH,dimensions,0))
            check(E.eglQuerySurface(display,window,E.EGL_HEIGHT,dimensions,1))
            G.glViewport(0,0,dimensions[0],dimensions[1])
            G.glClearColor(0f,0f,0f,0f)
            G.glClear(G.GL_COLOR_BUFFER_BIT or G.GL_DEPTH_BUFFER_BIT)
            val color=android.graphics.Color.valueOf(pose.key)
            val lo=minOf(color.red(),color.green(),color.blue())
            val span=(maxOf(color.red(),color.green(),color.blue())-lo).coerceAtLeast(.001f)
            val sat=if(pose.id==3) .65f else 1f
            fun channel(x:Float)=1f-sat+sat*(x-lo)/span
            G.glUniform3f(u("hue"),channel(color.red()),channel(color.green()),channel(color.blue()))
            G.glUniform1f(u("yaw"),pose.yaw*(Math.PI/180).toFloat())
            G.glDrawElements(G.GL_TRIANGLES,mesh.count,G.GL_UNSIGNED_SHORT,0)
            check(G.glGetError()==G.GL_NO_ERROR)
            check(E.eglSwapBuffers(display,window))
        } catch(e:Exception) {
            broken=true
            Log.e("PageGlass","Unable to draw icon",e)
            failed(this)
        }
    }
}
