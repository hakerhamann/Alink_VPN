package io.nekohasekai.sagernet.alink

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20.*
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.TextureView
import io.nekohasekai.sagernet.R
import kotlin.math.min

internal data class CorePose(
    val x: Float = 0f,
    val y: Float = 0f,
    val time: Float = 0f,
    val light: Float = 0f,
    val touchX: Float = 0f,
    val touchY: Float = 0f,
    val pulse: Float = 0f,
    val age: Float = 0f,
    val quality: LiquidQuality = LiquidQuality.BALANCED,
)

/** The native button owns input and accessibility. This child owns a transparent EGL render target only. */
internal class LiquidCoreSurface(context: Context, private val showFallback: (Boolean) -> Unit) :
    TextureView(context), TextureView.SurfaceTextureListener {
    private var pose = CorePose()
    private var renderer: Renderer? = null

    init {
        isOpaque = false
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        surfaceTextureListener = this
    }

    fun submit(pose: CorePose) {
        if (this.pose == pose) return
        this.pose = pose
        renderer?.update(pose, width, height)
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        showFallback(true)
        renderer = Renderer(surface) { result ->
            post { if (surfaceTexture === surface) showFallback(!result) }
        }.also { it.update(pose, width, height) }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        renderer?.update(pose, width, height)
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        val running = renderer ?: return true
        renderer = null
        running.release()
        return false
    }

    private inner class Renderer(private val texture: SurfaceTexture, private val ready: (Boolean) -> Unit) {
        private val thread = HandlerThread("ALink Liquid GLES", android.os.Process.THREAD_PRIORITY_DISPLAY).apply { start() }
        private val worker = Handler(thread.looper)
        private val lock = Any()
        private var pending: Draw? = null
        private var queued = false
        private var released = false
        private var display = EGL14.EGL_NO_DISPLAY
        private var surface = EGL14.EGL_NO_SURFACE
        private var egl = EGL14.EGL_NO_CONTEXT
        private var program = 0
        private var poseUniform = 0
        private var touchUniform = 0
        private var aspectUniform = 0
        private val buffers = IntArray(2)
        private var count = 0
        private var lod: LiquidQuality? = null
        private var first = true
        private var failed = false

        fun update(pose: CorePose, width: Int, height: Int) = synchronized(lock) {
            if (released || width <= 0 || height <= 0) return@synchronized
            pending = Draw(pose, width, height)
            if (!queued) {
                queued = true
                worker.post(::render)
            }
        }

        private fun render() {
            val next = synchronized(lock) {
                queued = false
                pending.also { pending = null }
            } ?: return
            if (failed) return
            try {
                if (program == 0) setup()
                val pose = next.pose
                if (lod != pose.quality) upload(pose.quality)
                val size = min(next.width, next.height)
                glViewport((next.width-size)/2,(next.height-size)/2,size,size)
                glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
                glUniform4f(poseUniform, pose.x, pose.y, pose.time, pose.light)
                glUniform4f(touchUniform, pose.touchX, pose.touchY, pose.pulse, pose.age)
                glUniform1f(aspectUniform, 1f)
                glDrawElements(GL_TRIANGLES, count, GL_UNSIGNED_SHORT, 0)
                check(EGL14.eglSwapBuffers(display, surface)) { "Liquid EGL swap failed" }
                if (first) {
                    first = false
                    ready(true)
                }
            } catch (error: Exception) {
                failed = true
                Log.w("ALinkLiquid", "GLES renderer unavailable", error)
                releaseEgl()
                ready(false)
            }
        }

        private fun setup() {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(display != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(display, null, 0, null, 0))
            val configs = arrayOfNulls<EGLConfig>(1)
            val matches = IntArray(1)
            val attributes = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_DEPTH_SIZE, 16, EGL14.EGL_NONE)
            check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, matches, 0) && matches[0] > 0)
            val config = checkNotNull(configs[0])
            egl = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            surface = EGL14.eglCreateWindowSurface(display, config, texture, intArrayOf(EGL14.EGL_NONE), 0)
            check(egl != EGL14.EGL_NO_CONTEXT && surface != EGL14.EGL_NO_SURFACE &&
                EGL14.eglMakeCurrent(display, surface, surface, egl))
            val vertex = shader(GL_VERTEX_SHADER, R.raw.liquid_core_vertex)
            val fragment = shader(GL_FRAGMENT_SHADER, R.raw.liquid_core_fragment)
            program = glCreateProgram()
            glAttachShader(program, vertex)
            glAttachShader(program, fragment)
            glBindAttribLocation(program, 0, "aPosition")
            glBindAttribLocation(program, 1, "aNormal")
            glBindAttribLocation(program, 2, "aMaterial")
            glLinkProgram(program)
            val linked = IntArray(1)
            glGetProgramiv(program, GL_LINK_STATUS, linked, 0)
            glDeleteShader(vertex)
            glDeleteShader(fragment)
            check(linked[0] == GL_TRUE) { glGetProgramInfoLog(program) }
            glUseProgram(program)
            poseUniform = glGetUniformLocation(program, "uPose")
            touchUniform = glGetUniformLocation(program, "uTouch")
            aspectUniform = glGetUniformLocation(program, "uAspect")
            glGenBuffers(2, buffers, 0)
            glEnable(GL_DEPTH_TEST)
            glEnable(GL_CULL_FACE)
            glEnable(GL_BLEND)
            glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
            glClearColor(0f,0f,0f,0f)
            Log.i("ALinkLiquid", "GLES ${glGetString(GL_VERSION)} · ${glGetString(GL_RENDERER)}")
        }

        private fun shader(type: Int, resource: Int): Int {
            val id = glCreateShader(type)
            val source = resources.openRawResource(resource).bufferedReader().use { it.readText() }
            glShaderSource(id, source)
            glCompileShader(id)
            val compiled = IntArray(1)
            glGetShaderiv(id, GL_COMPILE_STATUS, compiled, 0)
            check(compiled[0] == GL_TRUE) { glGetShaderInfoLog(id) }
            return id
        }

        private fun upload(quality: LiquidQuality) {
            val mesh = when (quality) {
                LiquidQuality.ULTRA -> LiquidCoreGeometry.mesh(128, 22)
                LiquidQuality.ECO -> LiquidCoreGeometry.mesh(40, 8)
                else -> LiquidCoreGeometry.mesh(82, 14)
            }
            glBindBuffer(GL_ARRAY_BUFFER, buffers[0])
            glBufferData(GL_ARRAY_BUFFER, mesh.vertices.remaining()*4, mesh.vertices, GL_STATIC_DRAW)
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, buffers[1])
            glBufferData(GL_ELEMENT_ARRAY_BUFFER, mesh.elements.remaining()*2, mesh.elements, GL_STATIC_DRAW)
            for (i in 0..2) {
                glEnableVertexAttribArray(i)
                glVertexAttribPointer(i, 3, GL_FLOAT, false, 36, i*12)
            }
            count = mesh.count
            lod = quality
        }

        fun release() {
            synchronized(lock) {
                released = true
                pending = null
            }
            worker.post {
                releaseEgl()
                texture.release()
                thread.quitSafely()
            }
        }

        private fun releaseEgl() {
            if (display == EGL14.EGL_NO_DISPLAY) return
            if (program != 0 && EGL14.eglGetCurrentContext() == egl) {
                glDeleteBuffers(2, buffers, 0)
                glDeleteProgram(program)
            }
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (egl != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, egl)
            EGL14.eglTerminate(display)
            EGL14.eglReleaseThread()
            display = EGL14.EGL_NO_DISPLAY
        }
    }

    private data class Draw(val pose: CorePose, val width: Int, val height: Int)
}
