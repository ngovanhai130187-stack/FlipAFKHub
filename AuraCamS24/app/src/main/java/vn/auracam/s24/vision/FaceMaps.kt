package vn.auracam.s24.vision

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** 478 điểm của một khuôn mặt: x, y theo 0..1, z cùng thang với x (âm là gần máy ảnh). */
class Face(val p: FloatArray)

/**
 * Hai ảnh [SIZE]² phủ vùng [box] (x, y, rộng, cao theo 0..1):
 * [normals] là hướng bề mặt khuôn mặt để chiếu sáng lại, [features] là mắt, môi, viền hàm, bọng mắt.
 */
class FaceMap(val box: FloatArray, val normals: ByteBuffer, val features: ByteBuffer, val jaw: FloatArray, val axis: FloatArray) {
    companion object { const val SIZE = 256 }
}

class FaceMapper(private val triangles: IntArray) {
    fun map(faces: List<Face>, aspect: Float): FaceMap? {
        if (faces.isEmpty()) return null
        var x0 = 1f; var y0 = 1f; var x1 = 0f; var y1 = 0f
        for (f in faces) for (i in 0 until POINTS) { x0 = min(x0, f.p[i * 3]); x1 = max(x1, f.p[i * 3]); y0 = min(y0, f.p[i * 3 + 1]); y1 = max(y1, f.p[i * 3 + 1]) }
        val px = (x1 - x0) * 0.06f + 0.004f; val py = (y1 - y0) * 0.06f + 0.004f
        val box = floatArrayOf(x0 - px, y0 - py, x1 - x0 + 2 * px, y1 - y0 + 2 * py)
        val n = FloatArray(S * S * 4); val t = FloatArray(S * S * 4)
        faces.forEach { draw(it, box, aspect, n, t) }
        // Mép mắt, môi cần mềm để làm sáng không lộ viền.
        val soft = FloatArray(S * S)
        for (c in 0..1) { for (i in soft.indices) soft[i] = t[i * 4 + c]; val s = SubjectMask.box(SubjectMask.box(soft, S, S, 1), S, S, 1); for (i in soft.indices) t[i * 4 + c] = s[i] }

        // Khuôn mặt lớn nhất quyết định trục và khổ để chỉnh hàm.
        val f = faces.maxBy { width(it, aspect) }; val p = f.p
        fun x(i: Int) = p[i * 3] * aspect
        fun y(i: Int) = p[i * 3 + 1]
        val ax = x(263) - x(33); val ay = y(263) - y(33); val l = hypot(ax, ay).coerceAtLeast(1e-4f)
        val cx = (p[234 * 3] + p[454 * 3]) / 2; val cy = (p[234 * 3 + 1] + p[454 * 3 + 1]) / 2
        return FaceMap(box, pack(n) { v, c -> if (c < 3) v * 0.5f + 0.5f else v }, pack(t) { v, _ -> v }, floatArrayOf(cx, cy, width(f, aspect) / 2), floatArrayOf(ax / l, ay / l))
    }

    private fun draw(f: Face, box: FloatArray, aspect: Float, n: FloatArray, t: FloatArray) {
        val p = f.p; val nx = FloatArray(POINTS); val ny = FloatArray(POINTS); val nz = FloatArray(POINTS)
        for (k in triangles.indices step 3) {
            val a = triangles[k]; val b = triangles[k + 1]; val c = triangles[k + 2]
            val ux = (p[b * 3] - p[a * 3]) * aspect; val uy = p[b * 3 + 1] - p[a * 3 + 1]; val uz = -(p[b * 3 + 2] - p[a * 3 + 2]) * aspect
            val vx = (p[c * 3] - p[a * 3]) * aspect; val vy = p[c * 3 + 1] - p[a * 3 + 1]; val vz = -(p[c * 3 + 2] - p[a * 3 + 2]) * aspect
            var x = uy * vz - uz * vy; var y = uz * vx - ux * vz; var z = ux * vy - uy * vx
            if (z < 0) { x = -x; y = -y; z = -z } // mặt nào nhìn thấy cũng quay về máy ảnh
            for (i in intArrayOf(a, b, c)) { nx[i] += x; ny[i] += y; nz[i] += z }
        }
        for (i in 0 until POINTS) { val l = sqrt(nx[i] * nx[i] + ny[i] * ny[i] + nz[i] * nz[i]).coerceAtLeast(1e-9f); nx[i] /= l; ny[i] /= l; nz[i] /= l }
        fun sx(i: Int) = (p[i * 3] - box[0]) / box[2] * S
        fun sy(i: Int) = (p[i * 3 + 1] - box[1]) / box[3] * S
        for (k in triangles.indices step 3) {
            val a = triangles[k]; val b = triangles[k + 1]; val c = triangles[k + 2]
            val ax = sx(a); val ay = sy(a); val bx = sx(b); val by = sy(b); val cx = sx(c); val cy = sy(c)
            val area = (bx - ax) * (cy - ay) - (cx - ax) * (by - ay); if (abs(area) < 1e-4f) continue
            for (y in max(0, floor(min(ay, min(by, cy))).toInt())..min(S - 1, ceil(max(ay, max(by, cy))).toInt()))
                for (x in max(0, floor(min(ax, min(bx, cx))).toInt())..min(S - 1, ceil(max(ax, max(bx, cx))).toInt())) {
                    val qx = x + 0.5f; val qy = y + 0.5f
                    val u = ((bx - qx) * (cy - qy) - (cx - qx) * (by - qy)) / area; val v = ((cx - qx) * (ay - qy) - (ax - qx) * (cy - qy)) / area; val w = 1 - u - v
                    if (u < -0.001f || v < -0.001f || w < -0.001f) continue
                    val i = (y * S + x) * 4
                    n[i] = u * nx[a] + v * nx[b] + w * nx[c]; n[i + 1] = u * ny[a] + v * ny[b] + w * ny[c]; n[i + 2] = u * nz[a] + v * nz[b] + w * nz[c]
                    n[i + 3] = u * COVER[a] + v * COVER[b] + w * COVER[c]
                    t[i + 2] = u * JAW[a] + v * JAW[b] + w * JAW[c]; t[i + 3] = u * UNDER_EYE[a] + v * UNDER_EYE[b] + w * UNDER_EYE[c]
                }
        }
        for ((c, loop) in listOf(0 to EYE_R, 0 to EYE_L, 1 to LIPS)) fill(loop, ::sx, ::sy, t, c)
    }

    /** Tô đa giác kín theo luật chẵn lẻ. */
    private fun fill(loop: IntArray, sx: (Int) -> Float, sy: (Int) -> Float, t: FloatArray, channel: Int) {
        val xs = FloatArray(loop.size) { sx(loop[it]) }; val ys = FloatArray(loop.size) { sy(loop[it]) }
        for (y in max(0, ys.min().toInt())..min(S - 1, ys.max().toInt())) for (x in max(0, xs.min().toInt())..min(S - 1, xs.max().toInt())) {
            var inside = false; var j = loop.size - 1
            for (i in loop.indices) { val cy = y + 0.5f; if (ys[i] > cy != ys[j] > cy && x + 0.5f < (xs[j] - xs[i]) * (cy - ys[i]) / (ys[j] - ys[i]) + xs[i]) inside = !inside; j = i }
            if (inside) t[(y * S + x) * 4 + channel] = 1f
        }
    }

    private fun pack(a: FloatArray, f: (Float, Int) -> Float): ByteBuffer {
        val b = ByteBuffer.allocateDirect(a.size).order(ByteOrder.nativeOrder())
        for (i in a.indices) b.put((f(a[i], i and 3).coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte())
        b.flip(); return b
    }

    companion object {
        const val POINTS = 478
        private const val S = FaceMap.SIZE
        private val OVAL = intArrayOf(10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288, 397, 365, 379, 378, 400, 377, 152, 148, 176, 149, 150, 136, 172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109)
        private val EYE_R = intArrayOf(33, 7, 163, 144, 145, 153, 154, 155, 133, 173, 157, 158, 159, 160, 161, 246)
        private val EYE_L = intArrayOf(263, 249, 390, 373, 374, 380, 381, 382, 362, 398, 384, 385, 386, 387, 388, 466)
        private val LIPS = intArrayOf(61, 146, 91, 181, 84, 17, 314, 405, 321, 375, 291, 409, 270, 269, 267, 0, 37, 39, 40, 185)
        /** Mờ dần ở đường viền mặt để không thấy ranh giữa mặt và cổ, tóc. */
        private val COVER = FloatArray(POINTS) { 1f }.also { for (i in OVAL) it[i] = 0f }
        private val JAW = FloatArray(POINTS).also { for (i in intArrayOf(132, 58, 172, 136, 150, 149, 176, 361, 288, 397, 365, 379, 378, 400)) it[i] = 1f; for (i in intArrayOf(215, 138, 135, 169, 435, 367, 364, 394)) it[i] = 0.35f }
        private val UNDER_EYE = FloatArray(POINTS).also { for (i in intArrayOf(229, 230, 231, 118, 119, 120, 449, 450, 451, 347, 348, 349)) it[i] = 1f }

        fun width(f: Face, aspect: Float) = hypot((f.p[454 * 3] - f.p[234 * 3]) * aspect, f.p[454 * 3 + 1] - f.p[234 * 3 + 1])
        fun parseTriangles(s: String): IntArray = s.trim().split(' ').map(String::toInt).toIntArray()
    }
}
