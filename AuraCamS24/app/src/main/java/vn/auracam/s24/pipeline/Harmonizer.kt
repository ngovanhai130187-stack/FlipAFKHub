package vn.auracam.s24.pipeline

import vn.auracam.s24.scene.Pixels
import vn.auracam.s24.scene.Rgb
import vn.auracam.s24.scene.SceneLight
import vn.auracam.s24.vision.BodyParts
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow

/** Số đo của người trong ảnh gốc, màu tuyến tính. */
data class SubjectStats(
    val skin: Rgb, val skinLuma: Float, val person: Float,
    /** Sắc ánh sáng nơi chụp, đoán từ phần nền thật phía sau. */
    val illuminant: Rgb,
    val contrast: Float,
    val found: Boolean,
) {
    fun smoothed(prev: SubjectStats?, k: Float = 0.15f): SubjectStats {
        if (prev == null || !prev.found || !found) return this
        fun m(a: Float, b: Float) = a + (b - a) * k
        return SubjectStats(prev.skin.mix(skin, k), m(prev.skinLuma, skinLuma), m(prev.person, person), prev.illuminant.mix(illuminant, k), m(prev.contrast, contrast), true)
    }

    companion object {
        fun measure(img: Pixels, parts: BodyParts): SubjectStats {
            var sr = 0f; var sg = 0f; var sb = 0f; var sn = 0f; var pl = 0f; var pl2 = 0f; var pn = 0f; var br = 0f; var bg = 0f; var bb = 0f; var bn = 0f
            for (y in 0 until img.h) for (x in 0 until img.w) {
                val i = (y * parts.h / img.h) * parts.w + x * parts.w / img.w; val c = img.linear(x, y); val a = parts.person(i); val l = ln(c.luma + 0.002f)
                // Da mặt đáng tin nhất; bỏ điểm quá tối hoặc cháy.
                val s = if (c.luma in 0.01f..0.92f) max(parts.face[i], parts.body[i] * 0.4f) else 0f
                if (s > 0.35f) { sr += c.r * s; sg += c.g * s; sb += c.b * s; sn += s }
                if (a > 0.9f) { pl += l; pl2 += l * l; pn++ }
                if (a < 0.05f && c.luma < 0.95f) { br += c.r; bg += c.g; bb += c.b; bn++ }
            }
            val m = if (pn > 0) pl / pn else ln(0.18f); val person = exp(m)
            val skin = if (sn > 4f) Rgb(sr / sn, sg / sn, sb / sn) else Rgb(1.25f, 0.95f, 0.75f) * person
            return SubjectStats(skin, skin.luma, person, if (bn > 50) Rgb(br / bn, bg / bn, bb / bn).chroma() else Rgb.WHITE, if (pn > 1) kotlin.math.sqrt(max(pl2 / pn - m * m, 0f)) else 0.8f, pn > img.w * img.h * 0.004f)
        }
    }
}

/** Hệ số đưa người về đúng ánh sáng của cảnh. */
data class Match(val gain: Rgb, val gamma: Float, val sat: Float)

object Harmonizer {
    /** [realism] 0 là giữ nguyên người, 1 là theo hẳn cảnh. */
    fun match(s: SubjectStats, light: SceneLight, realism: Float): Match {
        // Da trong cảnh tối vẫn sáng hơn nền, như ảnh chân dung chụp đêm thật.
        val want = (0.25f * (light.key / 0.18f).pow(0.34f)).coerceIn(0.07f, 0.42f)
        val ev = (ln(want / max(s.skinLuma, 0.01f)) * (0.15f + 0.75f * realism)).coerceIn(ln(0.22f), ln(2.4f)) * if (realism <= 0f) 0f else 1f
        val from = Rgb.WHITE.mix(s.illuminant, 0.45f).chroma(); val to = light.color.chroma().mix(light.ambient.chroma(), 0.45f).chroma()
        val k = 0.42f * realism
        fun ch(a: Float, b: Float) = (b / max(a, 0.15f)).coerceIn(0.25f, 4f).pow(k)
        val wb = Rgb(ch(from.r, to.r), ch(from.g, to.g), ch(from.b, to.b)); val norm = exp(ev) / max((Rgb(wb.r * s.skin.r, wb.g * s.skin.g, wb.b * s.skin.b)).luma / max(s.skinLuma, 1e-4f), 0.1f)
        val gamma = 1f + (light.contrast - 1f) * realism + (0.75f - s.contrast).coerceIn(-0.12f, 0.12f) * 0.5f * realism
        // Cảnh tối mắt người thấy màu nhạt đi.
        val sat = 1f - 0.22f * realism * (1f - (light.key / 0.10f).coerceIn(0f, 1f))
        return Match(wb * norm, gamma, sat)
    }

    /** Lệch sắc giữa hai màu, 0 là cùng sắc. Dùng trong kiểm thử. */
    fun hueGap(a: Rgb, b: Rgb): Float { val x = a.chroma(); val y = b.chroma(); return abs(x.r - y.r) + abs(x.g - y.g) + abs(x.b - y.b) }
}
