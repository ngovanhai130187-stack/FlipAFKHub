package vn.auracam.s24.gl

import android.opengl.GLES30
import java.nio.Buffer

/** Ảnh trên GPU. */
class Tex(val id: Int, val w: Int, val h: Int, val target: Int = GLES30.GL_TEXTURE_2D) {
    fun release() = GLES30.glDeleteTextures(1, intArrayOf(id), 0)
}

/** Khung vẽ ra một hoặc nhiều ảnh cùng khổ. */
class Fbo(val id: Int, val tex: List<Tex>) {
    val w get() = tex[0].w
    val h get() = tex[0].h
    fun release() {
        GLES30.glDeleteFramebuffers(1, intArrayOf(id), 0)
        tex.forEach(Tex::release)
    }
}

enum class Fmt(val internal: Int, val format: Int, val type: Int) {
    RGBA8(GLES30.GL_RGBA8, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE),
    RGBA16F(GLES30.GL_RGBA16F, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT),
    RGBA32F(GLES30.GL_RGBA32F, GLES30.GL_RGBA, GLES30.GL_FLOAT),
}

class GlException(message: String) : RuntimeException(message)

/** Chương trình shader; uniform nào shader không dùng thì bỏ qua. */
class Shader(name: String, vert: String, frag: String) {
    private val id = GLES30.glCreateProgram()
    private val at = HashMap<String, Int>()
    private var unit = 0

    init {
        val v = compile(GLES30.GL_VERTEX_SHADER, vert, name)
        val f = compile(GLES30.GL_FRAGMENT_SHADER, frag, name)
        GLES30.glAttachShader(id, v); GLES30.glAttachShader(id, f); GLES30.glLinkProgram(id)
        val ok = IntArray(1); GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw GlException("$name: ${GLES30.glGetProgramInfoLog(id)}")
        GLES30.glDeleteShader(v); GLES30.glDeleteShader(f)
    }

    private fun compile(kind: Int, source: String, name: String): Int {
        val s = GLES30.glCreateShader(kind)
        GLES30.glShaderSource(s, source); GLES30.glCompileShader(s)
        val ok = IntArray(1); GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) throw GlException("$name: ${GLES30.glGetShaderInfoLog(s)}")
        return s
    }

    fun use(): Shader { GLES30.glUseProgram(id); unit = 0; return this }
    private fun loc(n: String) = at.getOrPut(n) { GLES30.glGetUniformLocation(id, n) }

    fun tex(n: String, t: Tex): Shader {
        val l = loc(n); if (l < 0) return this
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit); GLES30.glBindTexture(t.target, t.id); GLES30.glUniform1i(l, unit); unit++
        check(unit <= 15) { "Quá nhiều ảnh trong một shader" }
        return this
    }

    fun int(n: String, v: Int): Shader { GLES30.glUniform1i(loc(n), v); return this }
    fun int2(n: String, x: Int, y: Int): Shader { GLES30.glUniform2i(loc(n), x, y); return this }
    fun matrix(n: String, m: FloatArray): Shader { GLES30.glUniformMatrix4fv(loc(n), 1, false, m, 0); return this }

    /** Một tới bốn số thực; số lượng phải khớp kiểu trong shader. */
    fun f(n: String, vararg v: Float): Shader {
        val l = loc(n)
        when (v.size) {
            1 -> GLES30.glUniform1f(l, v[0])
            2 -> GLES30.glUniform2f(l, v[0], v[1])
            3 -> GLES30.glUniform3f(l, v[0], v[1], v[2])
            4 -> GLES30.glUniform4f(l, v[0], v[1], v[2], v[3])
            else -> throw IllegalArgumentException(n)
        }
        return this
    }

    fun release() = GLES30.glDeleteProgram(id)
}

/** Các thao tác GL dùng chung. Mọi hàm phải gọi trên luồng đang giữ EGL context. */
class Gl(private val source: (String) -> String) {
    private val quad = source("quad.vert")
    private val extensions = GLES30.glGetString(GLES30.GL_EXTENSIONS).orEmpty()
    private val vao = IntArray(1).also { GLES30.glGenVertexArrays(1, it, 0) }

    /** Ảnh số thực cho tính toán. Máy không vẽ được vào ảnh số thực thì lùi về 8 bit. */
    val half = if ("color_buffer_float" in extensions || "color_buffer_half_float" in extensions) Fmt.RGBA16F else Fmt.RGBA8
    val full = if ("color_buffer_float" in extensions) Fmt.RGBA32F else half
    val maxSize = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, it, 0) }[0]

    fun shader(frag: String) = Shader(frag, quad, expand(source(frag)))

    private fun expand(s: String): String = INCLUDE.replace(s) { source(it.groupValues[1]) }

    fun texture(w: Int, h: Int, fmt: Fmt = Fmt.RGBA8, pixels: Buffer? = null, mip: Boolean = false): Tex {
        val t = create(GLES30.GL_TEXTURE_2D, w, h, if (fmt == Fmt.RGBA32F) GLES30.GL_NEAREST else GLES30.GL_LINEAR, mip)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, fmt.internal, w, h, 0, fmt.format, fmt.type, pixels)
        if (mip && pixels != null) GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        check("texture $w×$h")
        return t
    }

    /** Ảnh rỗng, chưa cấp bộ nhớ, để nơi khác tự nạp điểm ảnh (GLUtils, SurfaceTexture). */
    fun create(target: Int, w: Int, h: Int, filter: Int = GLES30.GL_LINEAR, mip: Boolean = false): Tex {
        val id = IntArray(1); GLES30.glGenTextures(1, id, 0); bindScratch(target, id[0])
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MIN_FILTER, if (mip) GLES30.GL_LINEAR_MIPMAP_LINEAR else filter)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MAG_FILTER, filter)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return Tex(id[0], w, h, target)
    }

    fun texture3d(n: Int, pixels: Buffer): Tex {
        val t = create(GLES30.GL_TEXTURE_3D, n, n)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA8, n, n, n, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
        check("lut")
        return t
    }

    /** Nạp và tạo ảnh ở ô riêng, để không đè lên ảnh mà shader đang dùng vừa gắn. */
    fun bindScratch(target: Int, id: Int) { GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + SCRATCH); GLES30.glBindTexture(target, id) }

    fun update(t: Tex, pixels: Buffer) {
        bindScratch(t.target, t.id)
        GLES30.glTexSubImage2D(t.target, 0, 0, 0, t.w, t.h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
    }

    fun mipmap(t: Tex) { bindScratch(t.target, t.id); GLES30.glGenerateMipmap(t.target) }

    fun fbo(w: Int, h: Int, fmt: Fmt = Fmt.RGBA8, count: Int = 1, mip: Boolean = false): Fbo {
        val t = List(count) { texture(w, h, fmt, mip = mip) }
        val id = IntArray(1); GLES30.glGenFramebuffers(1, id, 0); GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, id[0])
        t.forEachIndexed { i, x -> GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0 + i, x.target, x.id, 0) }
        if (count > 1) GLES30.glDrawBuffers(count, IntArray(count) { GLES30.GL_COLOR_ATTACHMENT0 + it }, 0)
        val s = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (s != GLES30.GL_FRAMEBUFFER_COMPLETE) throw GlException("Khung vẽ $w×$h $fmt lỗi 0x${s.toString(16)}")
        return Fbo(id[0], t)
    }

    /** Vẽ phủ kín [to]; null là màn hình khổ [w]×[h]. Shader phải được use() và đặt uniform trước. */
    fun draw(shader: Shader, to: Fbo?, w: Int = to!!.w, h: Int = to!!.h, x: Int = 0, y: Int = 0) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, to?.id ?: 0)
        GLES30.glViewport(x, y, w, h); shader.f("uFlip", if (to == null) 1f else 0f)
        GLES30.glBindVertexArray(vao[0]); GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
    }

    /** Chia ảnh lớn thành dải để GPU không bị giữ quá lâu, khung xem trước vẫn chạy. */
    fun drawInStrips(shader: Shader, to: Fbo, strips: Int) {
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
        for (i in 0 until strips) {
            val y0 = to.h * i / strips; val y1 = to.h * (i + 1) / strips
            GLES30.glScissor(0, y0, to.w, y1 - y0); draw(shader, to); GLES30.glFlush()
        }
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
    }

    fun read(from: Fbo, into: Buffer) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, from.id)
        GLES30.glReadPixels(0, 0, from.w, from.h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, into); check("đọc ảnh")
    }

    fun check(where: String) {
        val e = GLES30.glGetError()
        if (e != GLES30.GL_NO_ERROR) throw GlException("$where: lỗi GL 0x${e.toString(16)}")
    }

    fun release() = GLES30.glDeleteVertexArrays(1, vao, 0)

    private companion object {
        val INCLUDE = Regex("""#include (\S+)""")
        const val SCRATCH = 15
    }
}
