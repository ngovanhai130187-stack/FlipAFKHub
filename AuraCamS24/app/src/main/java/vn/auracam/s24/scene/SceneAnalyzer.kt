package vn.auracam.s24.scene

import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Ảnh RGBA 8 bit nằm trong bộ nhớ, hàng đầu là mép trên. */
class Pixels(val w: Int, val h: Int, val data: ByteBuffer) {
    fun linear(x: Int, y: Int): Rgb {
        val i = (y * w + x) * 4
        return Rgb(LUT[data.get(i).toInt() and 255], LUT[data.get(i + 1).toInt() and 255], LUT[data.get(i + 2).toInt() and 255])
    }

    companion object {
        private val LUT = FloatArray(256) { toLinear(it / 255f) }
        fun toLinear(c: Float) = if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
        fun toSrgb(c: Float) = if (c <= 0.0031308f) c * 12.92f else 1.055f * c.pow(1 / 2.4f) - 0.055f
    }
}

/** Đo hướng sáng, nhiệt độ màu, độ sáng và sắc vùng tối của ảnh nền. */
object SceneAnalyzer {
    fun analyze(p: Pixels): SceneLight {
        val n = p.w * p.h
        val lum = FloatArray(n); val px = Array(n) { p.linear(it % p.w, it / p.w).also { c -> lum[it] = c.luma } }
        val sorted = lum.copyOf().apply { sort() }
        fun q(t: Float) = sorted[(t * (n - 1)).roundToInt()]
        val hi = q(0.97f); val lo = q(0.20f); val mid = q(0.5f)

        // Nguồn sáng: tâm của phần sáng nhất, trọng số dồn vào chỗ chói hẳn lên.
        var sw = 0f; var su = 0f; var sv = 0f; var sr = 0f; var sg = 0f; var sb = 0f
        var dark = Rgb(0f, 0f, 0f); var dn = 0; var ar = 0f; var ag = 0f; var ab = 0f; var left = 0f; var right = 0f; var top = 0f; var bottom = 0f
        for (i in 0 until n) {
            val c = px[i]; val u = (i % p.w + 0.5f) / p.w; val v = (i / p.w + 0.5f) / p.h; val y = lum[i]
            // Trần sáng nằm ở nửa trên đáng tin hơn vệt phản chiếu dưới đất.
            val w = max(0f, y - hi * 0.85f).pow(1.5f) * (1.25f - v * 0.75f)
            sw += w; su += w * u; sv += w * v; sr += w * c.r; sg += w * c.g; sb += w * c.b
            if (y <= lo) { dark = Rgb(dark.r + c.r, dark.g + c.g, dark.b + c.b); dn++ }
            ar += c.r; ag += c.g; ab += c.b
            if (u < 0.5f) left += y else right += y
            if (v < 0.5f) top += y else bottom += y
        }
        val mean = Rgb(ar / n, ag / n, ab / n)
        val u = if (sw > 1e-6f) su / sw else 0.5f; val v = if (sw > 1e-6f) sv / sw else 0.1f
        // Trộn với chênh sáng hai nửa khung để không bị một đốm nhỏ đánh lừa.
        val x = 1.5f * (u - 0.5f) + 0.8f * (right - left) / max(right + left, 1e-4f)
        val y = 1.3f * (0.62f - v) + 0.5f * (top - bottom) / max(top + bottom, 1e-4f) + 0.15f
        // Nguồn lộ rõ trong ảnh thì nó ở phía sau người; ảnh sáng đều thì coi như sáng trước mặt.
        // Mặt trăng chỉ chiếm chừng 1% khung hình nên phải nhìn tới phần sáng nhất.
        val peak = q(0.99f) / max(mid, 1e-3f); val z = if (peak > 3f) -0.35f else if (peak > 1.8f) 0f else 0.5f
        val len = sqrt(x * x + y * y + z * z).coerceAtLeast(1e-3f)

        val lightColor = (if (sw > 1e-6f) Rgb(sr / sw, sg / sw, sb / sw) else mean).chroma()
        // Nguồn cháy trắng mất màu, nên pha thêm màu chung của cảnh.
        val tint = lightColor.mix(mean.chroma(), 0.35f)
        val shadow = (if (dn > 0) dark * (1f / dn) else dark)
        // Chỗ người đứng: nửa dưới, giữa khung.
        val around = ArrayList<Float>()
        for (yy in p.h * 35 / 100 until p.h * 95 / 100) for (xx in p.w / 6 until p.w * 5 / 6) around += lum[yy * p.w + xx]
        around.sort(); val key = (around[around.size / 2] * 0.6f + mean.luma * 0.4f).coerceIn(0.005f, 1f)
        val spread = Pixels.toSrgb(q(0.95f)) - Pixels.toSrgb(q(0.05f))
        return SceneLight(
            x / len, y / len, z / len, u, v, tint, mean.chroma() * 0.55f, shadow * min(1f, 0.03f / max(shadow.luma, 1e-4f)),
            key, (0.82f + 0.32f * spread).coerceIn(0.85f, 1.15f), (Pixels.toSrgb(q(0.02f)) * 0.35f).coerceIn(0f, 0.14f), kelvin(tint),
        )
    }

    /** Nhiệt độ màu tương quan theo McCamy. */
    fun kelvin(c: Rgb): Int {
        val x = 0.4124f * c.r + 0.3576f * c.g + 0.1805f * c.b; val y = 0.2126f * c.r + 0.7152f * c.g + 0.0722f * c.b; val z = 0.0193f * c.r + 0.1192f * c.g + 0.9505f * c.b
        val s = x + y + z; if (s < 1e-5f) return 6500
        val n = (x / s - 0.3320f) / (0.1858f - y / s)
        return (449 * n * n * n + 3525 * n * n + 6823.3f * n + 5520.33f).let { if (it.isFinite()) it else 6500f }.coerceIn(1500f, 20000f).roundToInt()
    }
}
