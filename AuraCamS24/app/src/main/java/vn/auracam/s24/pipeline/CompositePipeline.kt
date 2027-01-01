package vn.auracam.s24.pipeline

import vn.auracam.s24.gl.Fbo
import vn.auracam.s24.gl.Gl
import vn.auracam.s24.gl.Shader
import vn.auracam.s24.gl.Tex
import vn.auracam.s24.scene.Fx
import vn.auracam.s24.scene.Lut
import vn.auracam.s24.scene.Pixels
import vn.auracam.s24.scene.SceneLight
import vn.auracam.s24.vision.FaceMap
import vn.auracam.s24.vision.MaskImages
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Kết quả phân tích người của một khung hình. */
class Subject(val mask: MaskImages, val face: FaceMap?, val stats: SubjectStats, val bounds: FloatArray?)

/** Mức chất lượng: xem trước nhẹ máy, chụp thì làm đủ. */
enum class Quality(val work: Int, val matte: Int, val background: Int, val taps: Int) {
    HOT(512, 320, 720, 16), PREVIEW(720, 448, 1080, 28), PHOTO(1280, 1024, 2560, 72)
}

/**
 * Ghép người vào cảnh. Khung xem trước và ảnh chụp đi qua đúng cùng một chuỗi shader,
 * chỉ khác [Quality], nên ảnh lưu ra giống cái đã thấy trên màn hình.
 * Mọi hàm gọi trên luồng GL.
 */
class CompositePipeline(private val gl: Gl, initial: Quality) {
    private val copy = gl.shader("copy.frag"); private val stats = gl.shader("gf_stats.frag"); private val box = gl.shader("gf_box.frag"); private val solve = gl.shader("gf_solve.frag")
    private val blur = gl.shader("blur.frag"); private val skin = gl.shader("skin_blur.frag"); private val splitFb = gl.shader("split_fb.frag"); private val shape = gl.shader("shape.frag")
    private val backdrop = gl.shader("background.frag"); private val composite = gl.shader("beauty_and_relight.frag")
    private val pool = HashMap<String, Fbo>()
    private var mask: Tex? = null; private var parts: Tex? = null
    private val faceN = gl.texture(FaceMap.SIZE, FaceMap.SIZE); private val faceF = gl.texture(FaceMap.SIZE, FaceMap.SIZE)
    private var lut: Tex = gl.texture3d(2, Lut.builtin("none", 2).bytes())
    private var background: Tex? = null; private var ownsBackground = false; private var light: SceneLight? = null
    private var subject: Subject? = null
    private var backdropKey: Any? = null

    var quality = initial
        set(v) { if (field != v) { field = v; pool.values.forEach(Fbo::release); pool.clear(); backdropKey = null } }

    fun setSubject(s: Subject) {
        mask = upload(mask, s.mask.w, s.mask.h, s.mask.mask); parts = upload(parts, s.mask.w, s.mask.h, s.mask.parts)
        s.face?.let { gl.update(faceN, it.normals); gl.update(faceF, it.features) }
        subject = s
    }

    /** [tex] null là giữ nguyên nền thật. [owned] thì pipeline tự giải phóng khi đổi cảnh. */
    fun setScene(tex: Tex?, sceneLight: SceneLight?, owned: Boolean = true) {
        if (ownsBackground) background?.release()
        background = tex; light = sceneLight; ownsBackground = owned; backdropKey = null
    }

    /** Gọi khi khung video nền vừa đổi. */
    fun sceneChanged() { backdropKey = null }

    fun setLut(l: Lut) { lut.release(); lut = gl.texture3d(l.n, l.bytes()) }

    private fun upload(t: Tex?, w: Int, h: Int, b: ByteBuffer): Tex {
        if (t != null && t.w == w && t.h == h) { gl.update(t, b); return t }
        t?.release(); return gl.texture(w, h, pixels = b)
    }

    private fun fbo(name: String, w: Int, h: Int, float: Boolean = false, count: Int = 1, precise: Boolean = false): Fbo {
        pool[name]?.let { if (it.w == w && it.h == h) return it; it.release() }
        return gl.fbo(w, h, if (precise) gl.full else if (float) gl.half else vn.auracam.s24.gl.Fmt.RGBA8, count).also { pool[name] = it }
    }

    private fun gauss(src: Tex, name: String, w: Int, h: Int, sigma: Float, float: Boolean = true): Tex {
        // 25 mẫu phủ ±3 sigma; sigma tính theo điểm ảnh của khung đích.
        val step = max(sigma / 4f, 0.25f); val s = sigma / step
        val a = fbo("$name.h", w, h, float); val b = fbo(name, w, h, float)
        gl.draw(blur.use().tex("uTex", src).f("uStep", step / w, 0f).f("uSigma", s), a)
        gl.draw(blur.use().tex("uTex", a.tex[0]).f("uStep", 0f, step / h).f("uSigma", s), b)
        return b.tex[0]
    }

    private fun fit(w: Int, h: Int, long: Int): Pair<Int, Int> { val k = min(1f, long / max(w, h).toFloat()); return max(8, (w * k).roundToInt()) to max(8, (h * k).roundToInt()) }

    /**
     * Ghép [src] (ảnh thẳng đứng, đã có mipmap) ra [to], null là màn hình vùng [x],[y],[w],[h].
     * [split] 0..1: bên trái vạch là ảnh gốc.
     */
    fun render(src: Tex, look: Look, time: Float, split: Float, to: Fbo?, x: Int, y: Int, w: Int, h: Int, strips: Int = 1, noise: Float = 0.012f) {
        val s = subject; val m = mask; val q = parts
        if (s == null || m == null || q == null) { gl.draw(copyOf(src), to, w, h, x, y); return }
        val aspect = src.w.toFloat() / src.h
        val scene = background != null && light != null && look.sceneId != Look.NO_SCENE && s.stats.found
        val (ww, wh) = fit(src.w, src.h, quality.work)
        val small = fbo("small", ww, wh).also { gl.draw(copyOf(src), it) }.tex[0]

        val ab = matteModel(src, m)
        val face = s.face; val faceW = (face?.jaw?.get(2) ?: 0.09f) * 2 * wh // bề rộng mặt theo điểm ảnh khung làm việc
        val skinS = gauss(small, "skinS", ww, wh, (faceW * 0.010f).coerceIn(0.5f, 6f), false)
        val skinL = skinBlur(small, q, ww, wh, (faceW * 0.060f).coerceIn(1.5f, 36f))

        val (fw, fh) = fit(ww, wh, quality.work / 2)
        fun side(name: String, v: Float): Tex {
            val p = fbo("$name.p", fw, fh, true); gl.draw(splitFb.use().tex("uSrc", small).tex("uAb", ab).tex("uMask", m).f("uSide", v), p)
            return gauss(p.tex[0], name, fw, fh, fh * 0.011f)
        }
        val fg = side("fg", 1f); val old = side("old", 0f)
        val sh = fbo("shape.p", fw, fh, true); gl.draw(shape.use().tex("uSrc", small).tex("uAb", ab).tex("uMask", m), sh)
        val narrow = gauss(sh.tex[0], "shape", fw, fh, fh * 0.0045f); val wide = gauss(sh.tex[0], "wide", fw / 2, fh / 2, fh / 2 * 0.030f)

        var bg = src; var env = src
        if (scene) {
            val plate = background!!; val (bw, bh) = fit(w, h, quality.background)
            val key = listOf(plate.id, bw, bh, look.blur, quality)
            val sharp = fbo("bg", bw, bh)
            if (key != backdropKey) {
                drawBackdrop(plate, sharp, look.blur); backdropKey = key
                val ew = 96; val eh = (ew / aspect).roundToInt()
                val e = fbo("env.p", ew, eh, true); drawBackdrop(plate, e, 0f); gauss(e.tex[0], "env", ew, eh, eh * 0.045f)
            }
            bg = sharp.tex[0]; env = pool.getValue("env").tex[0]
        }

        val c = composite.use()
        c.tex("uSrc", src).tex("uAb", ab).tex("uMask", m).tex("uParts", q).tex("uFg", fg).tex("uOldBg", old).tex("uShape", narrow).tex("uWide", wide)
            .tex("uSkinS", skinS).tex("uSkinL", skinL).tex("uFaceN", faceN).tex("uFaceF", faceF).tex("uBg", bg).tex("uEnv", env).tex("uLut", lut)
        uniforms(c, s, look, aspect, scene, time, split, w, h, noise)
        if (to != null && strips > 1) gl.drawInStrips(c, to, strips) else gl.draw(c, to, w, h, x, y)
    }

    private fun matteModel(src: Tex, m: Tex): Tex {
        val (gw, gh) = fit(src.w, src.h, quality.matte); val r = max(3, (gh * 0.014f).roundToInt())
        val a = fbo("gf.a", gw, gh, count = 4, precise = true); val b = fbo("gf.b", gw, gh, count = 4, precise = true)
        gl.draw(stats.use().tex("uSrc", src).tex("uMask", m), a)
        fun pass(from: Fbo, to: Fbo, dx: Int, dy: Int) { box.use(); from.tex.forEachIndexed { i, t -> box.tex("uT$i", t) }; gl.draw(box.int2("uDir", dx, dy).int("uRadius", r), to) }
        pass(a, b, 1, 0); pass(b, a, 0, 1)
        solve.use(); a.tex.forEachIndexed { i, t -> solve.tex("uT$i", t) }
        val k = fbo("gf.k", gw, gh, true); gl.draw(solve.f("uEps", 0.0006f), k)
        return gauss(k.tex[0], "gf.ab", gw, gh, r * 0.55f)
    }

    private fun skinBlur(small: Tex, q: Tex, w: Int, h: Int, sigma: Float): Tex {
        val step = max(sigma / 4f, 0.5f); val a = fbo("skinL.h", w, h); val b = fbo("skinL", w, h)
        gl.draw(skin.use().tex("uTex", small).tex("uParts", q).f("uStep", step / w, 0f).f("uSigma", sigma / step).f("uRange", 0.11f), a)
        gl.draw(skin.use().tex("uTex", a.tex[0]).tex("uParts", q).f("uStep", 0f, step / h).f("uSigma", sigma / step).f("uRange", 0.11f), b)
        return b.tex[0]
    }

    private fun drawBackdrop(plate: Tex, to: Fbo, amount: Float) {
        // Cắt ảnh nền cho vừa khung mà không kéo méo.
        val k = (plate.w.toFloat() / plate.h) / (to.w.toFloat() / to.h); val sx = min(1f, 1f / k); val sy = min(1f, k)
        val r = amount * amount * 0.028f
        gl.draw(backdrop.use().tex("uTex", plate).f("uScale", sx, sy).f("uOffset", (1 - sx) / 2, (1 - sy) / 2)
            .f("uRadius", r * sy * plate.h / plate.w, r * sy).int("uTaps", quality.taps), to)
    }

    private fun uniforms(c: Shader, s: Subject, look: Look, aspect: Float, scene: Boolean, time: Float, split: Float, w: Int, h: Int, noise: Float) {
        val l = light ?: NEUTRAL; val k = look.realism; val match = Harmonizer.match(s.stats, l, k); val f = s.face
        c.f("uScene", if (scene) 1f else 0f).f("uAspect", aspect).f("uOut", w.toFloat(), h.toFloat()).f("uTime", time).f("uSplit", split).f("uSeed", (time * 24f) % 61f)
        if (f != null) c.f("uFaceBox", f.box[0], f.box[1], f.box[2], f.box[3]).f("uJaw", f.jaw[0], f.jaw[1], f.jaw[2], look.jaw * 0.075f).f("uJawAxis", f.axis[0], f.axis[1])
        else c.f("uFaceBox", 0f, 0f, 0f, 0f).f("uJaw", 0f, 0f, 1f, 0f).f("uJawAxis", 1f, 0f)
        c.f("uBeauty", look.smooth, look.eyes, look.tone, look.sculpt)
        val sk = s.stats.skin; c.f("uSkinMean", Pixels.toSrgb(sk.r), Pixels.toSrgb(sk.g), Pixels.toSrgb(sk.b))
        c.f("uGain", match.gain.r, match.gain.g, match.gain.b).f("uGamma", match.gamma).f("uSat", match.sat)
        c.f("uLightDir", l.x, -l.y, l.z).f("uLightColor", l.color.r, l.color.g, l.color.b).f("uAmbient", l.ambient.r, l.ambient.g, l.ambient.b).f("uShadowTint", l.shadow.r, l.shadow.g, l.shadow.b)
        c.f("uRelight", 0.95f * k, look.rim * 1.9f, 0.55f * k, l.haze * k).f("uLightPos", l.u, l.v).f("uFall", 0.45f * k * (1f - l.key / 0.14f).coerceIn(0f, 1f))
        fun fx(x: Fx) = look.fx[x] ?: 0f
        c.f("uFx", fx(Fx.DUST), fx(Fx.BOKEH), fx(Fx.BEAM), fx(Fx.MIST)).f("uPetal", fx(Fx.PETAL))
        val b = s.bounds
        if (b != null && b[3] < 0.97f && b[3] - b[1] > 0.35f) c.f("uFeet", (b[0] + b[2]) / 2, b[3] - 0.006f, min((b[2] - b[0]) * 0.5f, 0.24f), 0.45f * k) else c.f("uFeet", 0f, 0f, 1f, 0f)
        c.f("uGrain", 0.012f + 0.05f * look.grain * if (look.grain > 0f) 1f else 0f).f("uBgNoise", if (scene) noise else 0f).f("uLutMix", if (look.lut == "none") 0f else look.lutAmount)
    }

    private fun copyOf(t: Tex, rect: FloatArray = FULL) = copy.use().tex("uTex", t).f("uRect", rect[0], rect[1], rect[2] - rect[0], rect[3] - rect[1])

    /** Thu vùng [rect] (trái, trên, phải, dưới) của [src] về [w]×[h] và đọc ra bộ nhớ, dùng cho phần nhận diện. */
    fun readSmall(src: Tex, name: String, w: Int, h: Int, rect: FloatArray = FULL, into: ByteBuffer = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())): Pixels {
        val f = fbo("read.$name", w, h); gl.draw(copyOf(src, rect), f); into.clear(); gl.read(f, into); into.rewind(); return Pixels(w, h, into)
    }

    fun release() {
        pool.values.forEach(Fbo::release); pool.clear(); setScene(null, null); listOfNotNull(mask, parts, faceN, faceF, lut).forEach(Tex::release)
        listOf(copy, stats, box, solve, blur, skin, splitFb, shape, backdrop, composite).forEach(Shader::release)
    }

    private companion object {
        val FULL = floatArrayOf(0f, 0f, 1f, 1f)
        val NEUTRAL = SceneLight(0f, 0.6f, 0.8f, 0.5f, 0f, vn.auracam.s24.scene.Rgb.WHITE, vn.auracam.s24.scene.Rgb.WHITE * 0.6f, vn.auracam.s24.scene.Rgb(0f, 0f, 0f), 0.18f, 1f, 0f, 5500)
    }
}
