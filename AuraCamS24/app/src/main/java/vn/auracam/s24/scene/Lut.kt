package vn.auracam.s24.scene

import java.io.BufferedReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow

/** Bảng màu 3D khổ [n]³, đỏ đổi nhanh nhất như tệp .cube. */
class Lut(val n: Int, val rgb: FloatArray) {
    fun bytes(): ByteBuffer {
        val b = ByteBuffer.allocateDirect(n * n * n * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until n * n * n) { for (c in 0..2) b.put((rgb[i * 3 + c].coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()); b.put(-1) }
        b.flip(); return b
    }

    companion object {
        val BUILTIN = linkedMapOf("none" to "Gốc", "moon_silver" to "Trăng bạc", "fairy_gold" to "Vàng cổ tích", "teal_glow" to "Xanh ngọc", "soft_film" to "Phim dịu", "rose_dusk" to "Hồng chiều")

        /** Các bảng màu có sẵn, tính bằng công thức nên không cần tệp kèm theo. */
        fun builtin(name: String, n: Int = 24): Lut = build(n) { r, g, b ->
            val y = 0.2126f * r + 0.7152f * g + 0.0722f * b
            fun tone(c: Float, sat: Float, contrast: Float) = ((y + (c - y) * sat) - 0.5f) * contrast + 0.5f
            val dark = (1 - y).pow(2); val lit = y * y
            when (name) {
                "moon_silver" -> floatArrayOf(tone(r, 0.78f, 1.06f) - 0.035f * dark - 0.02f * lit, tone(g, 0.82f, 1.06f) + 0.002f * dark + 0.005f * lit, tone(b, 0.95f, 1.03f) + 0.050f * dark + 0.03f * lit)
                "fairy_gold" -> floatArrayOf(tone(r, 1.10f, 1.02f) + 0.045f * lit + 0.02f * dark, tone(g, 1.06f, 1.02f) + 0.020f * lit + 0.014f * dark, tone(b, 0.92f, 0.98f) - 0.045f * lit + 0.01f * dark)
                "teal_glow" -> floatArrayOf(tone(r, 1.05f, 1.06f) - 0.045f * dark + 0.015f * lit, tone(g, 1.05f, 1.04f) + 0.028f * dark, tone(b, 1.08f, 1.03f) + 0.045f * dark - 0.01f * lit)
                "soft_film" -> floatArrayOf(0.035f + 0.935f * tone(r, 0.90f, 1.03f), 0.033f + 0.935f * tone(g, 0.90f, 1.03f), 0.045f + 0.905f * tone(b, 0.88f, 1.02f))
                "rose_dusk" -> floatArrayOf(tone(r, 1.06f, 1.02f) + 0.035f * lit + 0.022f * dark, tone(g, 0.98f, 1.02f) - 0.008f, tone(b, 1.02f, 0.98f) + 0.035f * dark - 0.005f * lit)
                else -> floatArrayOf(r, g, b)
            }
        }

        fun build(n: Int, f: (Float, Float, Float) -> FloatArray): Lut {
            val out = FloatArray(n * n * n * 3); var i = 0; val m = (n - 1).toFloat()
            for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) { val c = f(r / m, g / m, b / m); for (k in 0..2) out[i++] = c[k].coerceIn(0f, 1f) }
            return Lut(n, out)
        }

        /** Đọc tệp .cube 3D của Lightroom, DaVinci, Photoshop... */
        fun parseCube(reader: BufferedReader): Lut {
            var n = 0; var out = FloatArray(0); var i = 0
            reader.forEachLine { raw ->
                val s = raw.trim()
                when {
                    s.isEmpty() || s.startsWith("#") || s.startsWith("TITLE") -> Unit
                    s.startsWith("LUT_1D_SIZE") -> throw IllegalArgumentException("Chỉ hỗ trợ LUT 3D")
                    s.startsWith("LUT_3D_SIZE") -> { n = s.substringAfter("LUT_3D_SIZE").trim().toInt(); require(n in 2..65) { "Khổ LUT $n không hỗ trợ" }; out = FloatArray(n * n * n * 3) }
                    s.startsWith("DOMAIN_MIN") -> require(s.split(SPACE).drop(1).all { it.toFloat() == 0f }) { "Chỉ hỗ trợ miền 0..1" }
                    s.startsWith("DOMAIN_MAX") -> require(s.split(SPACE).drop(1).all { it.toFloat() == 1f }) { "Chỉ hỗ trợ miền 0..1" }
                    s[0].isDigit() || s[0] == '-' || s[0] == '.' -> {
                        val v = s.split(SPACE); require(n > 0 && v.size >= 3 && i + 3 <= out.size) { "Tệp LUT sai định dạng" }
                        for (k in 0..2) out[i++] = v[k].toFloat().also { require(it.isFinite()) }
                    }
                }
            }
            require(n > 0 && i == out.size) { "Tệp LUT thiếu dữ liệu" }
            return Lut(n, out)
        }

        private val SPACE = Regex("\\s+")
    }
}
