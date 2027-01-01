package vn.auracam.s24.render

import android.opengl.EGL14
import android.opengl.EGL15
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.view.Surface
import vn.auracam.s24.gl.GlException

/** EGL context OpenGL ES 3 của riêng một luồng; có thể vẽ ra màn hình hoặc chạy ngầm. */
class Egl {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: EGLContext
    private val idle: EGLSurface
    private var window: EGLSurface? = null
    val hasWindow get() = window != null

    init {
        val v = IntArray(2); need(EGL14.eglInitialize(display, v, 0, v, 1), "khởi tạo")
        val c = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
        need(EGL14.eglChooseConfig(display, intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL15.EGL_OPENGL_ES3_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_NONE), 0, c, 0, 1, n, 0) && n[0] > 0, "chọn cấu hình")
        config = c[0]!!
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        need(context != EGL14.EGL_NO_CONTEXT, "tạo context")
        idle = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        current(idle)
    }

    fun attach(s: Surface) { detach(); window = EGL14.eglCreateWindowSurface(display, config, s, intArrayOf(EGL14.EGL_NONE), 0).also { need(it != EGL14.EGL_NO_SURFACE, "gắn màn hình"); current(it) } }
    fun detach() { val w = window ?: return; current(idle); EGL14.eglDestroySurface(display, w); window = null }
    /** false khi màn hình vừa mất, lần sau vẽ lại là được. */
    fun swap(): Boolean = window?.let { EGL14.eglSwapBuffers(display, it) } ?: false

    fun release() { detach(); EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); EGL14.eglDestroySurface(display, idle); EGL14.eglDestroyContext(display, context); EGL14.eglReleaseThread() }

    private fun current(s: EGLSurface) = need(EGL14.eglMakeCurrent(display, s, s, context), "chuyển context")
    private fun need(ok: Boolean, what: String) { if (!ok) throw GlException("EGL: không $what được (0x${EGL14.eglGetError().toString(16)})") }
}
