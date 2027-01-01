package vn.auracam.s24.vision

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Xác suất từng vùng, 0..1, khổ [w]×[h]. Thứ tự lớp như mô hình selfie_multiclass. */
class BodyParts(val w: Int, val h: Int, val hair: FloatArray, val body: FloatArray, val face: FloatArray, val clothes: FloatArray, val other: FloatArray) {
    fun person(i: Int) = (hair[i] + body[i] + face[i] + clothes[i] + other[i]).coerceIn(0f, 1f)
    val planes get() = listOf(hair, body, face, clothes, other)

    /** Làm mượt theo thời gian cho khung xem trước, chỗ đổi mạnh thì theo ngay. */
    fun smoothed(prev: BodyParts?): BodyParts {
        if (prev == null || prev.w != w || prev.h != h) return this
        planes.zip(prev.planes).forEach { (now, old) ->
            for (i in now.indices) { val d = now[i] - old[i]; val k = 0.55f + 0.45f * min(1f, kotlin.math.abs(d) * 2.5f); now[i] = old[i] + d * k }
        }
        return this
    }

    /** Khung bao người (trái, trên, phải, dưới) theo 0..1, null nếu không có ai. */
    fun bounds(level: Float = 0.5f): FloatArray? {
        var x0 = w; var y0 = h; var x1 = -1; var y1 = -1; var n = 0
        for (y in 0 until h) for (x in 0 until w) if (person(y * w + x) > level) { n++; x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y) }
        if (n < w * h / 400) return null
        return floatArrayOf(x0 / w.toFloat(), y0 / h.toFloat(), (x1 + 1f) / w, (y1 + 1f) / h)
    }
}

/** Mặt nạ sẵn sàng đưa lên GPU. */
class MaskImages(val w: Int, val h: Int, val mask: ByteBuffer, val parts: ByteBuffer)

object SubjectMask {
    /** r: người, g: người đã nhòe (vùng chắc chắn trong/ngoài); parts: tóc, da thân, da mặt, áo. */
    fun images(p: BodyParts): MaskImages {
        val n = p.w * p.h; val a = FloatArray(n) { p.person(it) }; val soft = box(box(a, p.w, p.h, max(1, p.w / 64)), p.w, p.h, max(1, p.w / 64))
        val m = direct(n); val q = direct(n)
        for (i in 0 until n) {
            m.put(b(a[i])).put(b(soft[i])).put(0).put(-1)
            q.put(b(p.hair[i])).put(b(p.body[i])).put(b(p.face[i])).put(b(p.clothes[i]))
        }
        m.flip(); q.flip(); return MaskImages(p.w, p.h, m, q)
    }

    /**
     * Đặt kết quả tách ở vùng cắt [box] (trái, trên, phải, dưới) lên kết quả của cả ảnh, mép hòa dần.
     * Mô hình chỉ nhìn 256×256 điểm, nên cắt riêng vùng đầu cho thấy tóc rõ gấp vài lần.
     */
    fun refine(whole: BodyParts, crop: BodyParts, box: FloatArray, w: Int, h: Int): BodyParts {
        val out = BodyParts(w, h, FloatArray(w * h), FloatArray(w * h), FloatArray(w * h), FloatArray(w * h), FloatArray(w * h))
        val bw = box[2] - box[0]; val bh = box[3] - box[1]
        for (y in 0 until h) for (x in 0 until w) {
            val u = (x + 0.5f) / w; val v = (y + 0.5f) / h; val cu = (u - box[0]) / bw; val cv = (v - box[1]) / bh
            // Mép vùng cắt trùng mép ảnh thì không cần hòa.
            val dl = if (box[0] <= 0f) 1f else cu; val dr = if (box[2] >= 1f) 1f else 1 - cu; val dt = if (box[1] <= 0f) 1f else cv; val db = if (box[3] >= 1f) 1f else 1 - cv
            val k = if (cu < 0 || cu > 1 || cv < 0 || cv > 1) 0f else (min(min(dl, dr), min(dt, db)) / 0.14f).coerceIn(0f, 1f)
            val i = y * w + x
            for (c in 0..4) {
                val s = if (k < 1f) sample(whole.planes[c], whole.w, whole.h, u, v) else 0f
                out.planes[c][i] = if (k > 0f) s * (1 - k) + k * sample(crop.planes[c], crop.w, crop.h, cu, cv) else s
            }
        }
        return out
    }

    fun sample(a: FloatArray, w: Int, h: Int, u: Float, v: Float): Float {
        val x = (u * w - 0.5f).coerceIn(0f, w - 1f); val y = (v * h - 0.5f).coerceIn(0f, h - 1f); val x0 = x.toInt(); val y0 = y.toInt()
        val x1 = min(x0 + 1, w - 1); val y1 = min(y0 + 1, h - 1); val fx = x - x0; val fy = y - y0
        return (a[y0 * w + x0] * (1 - fx) + a[y0 * w + x1] * fx) * (1 - fy) + (a[y1 * w + x0] * (1 - fx) + a[y1 * w + x1] * fx) * fy
    }

    /** Trung bình cửa sổ vuông bán kính [r], thời gian không phụ thuộc r. */
    fun box(a: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val t = FloatArray(a.size); val o = FloatArray(a.size); val k = 1f / (2 * r + 1)
        for (y in 0 until h) { var s = 0f; for (i in -r..r) s += a[y * w + i.coerceIn(0, w - 1)]
            for (x in 0 until w) { t[y * w + x] = s * k; s += a[y * w + min(x + r + 1, w - 1)] - a[y * w + max(x - r, 0)] } }
        for (x in 0 until w) { var s = 0f; for (i in -r..r) s += t[i.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) { o[y * w + x] = s * k; s += t[min(y + r + 1, h - 1) * w + x] - t[max(y - r, 0) * w + x] } }
        return o
    }

    /** Vùng quanh đầu để soi kỹ tóc; [aspect] là rộng chia cao của ảnh. */
    fun headBox(f: Face, aspect: Float): FloatArray {
        val xs = (0 until FaceMapper.POINTS).map { f.p[it * 3] }; val ys = (0 until FaceMapper.POINTS).map { f.p[it * 3 + 1] }
        val x0 = xs.min(); val x1 = xs.max(); val y0 = ys.min(); val y1 = ys.max(); val cx = (x0 + x1) / 2; val cy = (y0 + y1) / 2
        val s = max((x1 - x0) * aspect, y1 - y0) * 1.35f
        return floatArrayOf(max(0f, cx - s / aspect), max(0f, cy - s), min(1f, cx + s / aspect), min(1f, cy + s))
    }

    private fun b(v: Float) = (v.coerceIn(0f, 1f) * 255f).roundToInt().toByte()
    private fun direct(n: Int) = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder())
}
