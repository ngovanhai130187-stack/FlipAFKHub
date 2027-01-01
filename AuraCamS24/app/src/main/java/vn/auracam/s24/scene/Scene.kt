package vn.auracam.s24.scene

import org.json.JSONArray
import org.json.JSONObject

data class Rgb(val r: Float, val g: Float, val b: Float) {
    val luma get() = 0.2126f * r + 0.7152f * g + 0.0722f * b
    operator fun times(k: Float) = Rgb(r * k, g * k, b * k)
    /** Cùng sắc, độ sáng bằng 1. */
    fun chroma(): Rgb = if (luma > 1e-4f) this * (1 / luma) else WHITE
    fun mix(o: Rgb, t: Float) = Rgb(r + (o.r - r) * t, g + (o.g - g) * t, b + (o.b - b) * t)
    companion object { val WHITE = Rgb(1f, 1f, 1f) }
}

/**
 * Ánh sáng của một cảnh, mọi màu ở không gian tuyến tính.
 * [x] sang phải, [y] hướng lên, [z] về phía máy ảnh: z âm là nguồn sáng nằm sau lưng người.
 */
data class SceneLight(
    val x: Float, val y: Float, val z: Float,
    /** Vị trí nguồn sáng trên ảnh, 0..1 tính từ góc trên bên trái; có thể nằm ngoài khung. */
    val u: Float, val v: Float,
    val color: Rgb, val ambient: Rgb, val shadow: Rgb,
    /** Độ sáng trung bình quanh chỗ người đứng. */
    val key: Float,
    /** 1 là tương phản bình thường. */
    val contrast: Float,
    val haze: Float,
    val kelvin: Int,
)

enum class Fx(val key: String, val label: String) {
    DUST("dust", "Bụi sáng"), BOKEH("bokeh", "Bokeh"), BEAM("beam", "Vệt sáng"), MIST("mist", "Sương"), PETAL("petal", "Cánh hoa")
}

/** Một gói cảnh: phông nền, ánh sáng, hiệu ứng và màu gợi ý. */
data class ScenePack(
    val id: String,
    val name: String,
    val background: String,
    val video: Boolean = false,
    /** null là để ứng dụng tự đo từ ảnh nền. */
    val light: SceneLight? = null,
    val fx: Map<Fx, Float> = emptyMap(),
    /** Tên LUT có sẵn hoặc tên tệp .cube trong gói. */
    val lut: String = "none",
    val lutAmount: Float = 0.6f,
    val blur: Float = 0.25f,
    val builtin: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("format", 1).put("id", id).put("name", name).put("background", background).put("video", video)
        .put("lut", lut).put("lutAmount", lutAmount.toDouble()).put("blur", blur.toDouble())
        .put("fx", JSONObject().also { o -> fx.forEach { (k, v) -> o.put(k.key, v.toDouble()) } })
        .also { o -> light?.let { o.put("light", it.toJson()) } }

    companion object {
        val FILE = Regex("""[A-Za-z0-9_][A-Za-z0-9_.\-]{0,80}""")

        /** Đọc pack.json. Tên tệp lạ (có đường dẫn) bị từ chối. */
        fun fromJson(o: JSONObject, id: String = o.getString("id"), builtin: Boolean = false): ScenePack {
            val bg = o.getString("background"); val lut = o.optString("lut", "none")
            require(FILE.matches(bg)) { "Tên ảnh nền không hợp lệ" }
            require(FILE.matches(lut)) { "Tên LUT không hợp lệ" }
            val fx = o.optJSONObject("fx")
            return ScenePack(
                id, o.optString("name", id).take(40), bg, o.optBoolean("video"),
                o.optJSONObject("light")?.let(::lightFrom),
                Fx.entries.mapNotNull { k -> fx?.optDouble(k.key, 0.0)?.toFloat()?.takeIf { it > 0f }?.let { k to it.coerceAtMost(1f) } }.toMap(),
                lut, o.unit("lutAmount", 0.6f), o.unit("blur", 0.25f), builtin,
            )
        }

        private fun JSONObject.unit(k: String, d: Float) = num(k, d).coerceIn(0f, 1f)
        private fun JSONObject.num(k: String, d: Float) = optDouble(k, d.toDouble()).toFloat().let { if (it.isFinite()) it else d }
        private fun JSONObject.rgb(k: String, d: Rgb): Rgb {
            val a = optJSONArray(k) ?: return d
            require(a.length() == 3) { "$k phải có 3 số" }
            fun c(i: Int) = a.getDouble(i).toFloat().also { require(it.isFinite()) }.coerceIn(0f, 8f)
            return Rgb(c(0), c(1), c(2))
        }

        private fun lightFrom(o: JSONObject) = SceneLight(
            o.num("x", 0f), o.num("y", 0.7f), o.num("z", 0.2f), o.num("u", 0.5f), o.num("v", 0f),
            o.rgb("color", Rgb.WHITE), o.rgb("ambient", Rgb(0.5f, 0.5f, 0.5f)), o.rgb("shadow", Rgb(0f, 0f, 0f)),
            o.num("key", 0.18f).coerceIn(0.005f, 1f), o.num("contrast", 1f).coerceIn(0.6f, 1.6f), o.num("haze", 0f).coerceIn(0f, 0.5f), o.optInt("kelvin", 5500),
        )
    }
}

private fun SceneLight.toJson(): JSONObject {
    fun a(c: Rgb) = JSONArray().put(c.r.toDouble()).put(c.g.toDouble()).put(c.b.toDouble())
    return JSONObject().put("x", x.toDouble()).put("y", y.toDouble()).put("z", z.toDouble()).put("u", u.toDouble()).put("v", v.toDouble())
        .put("color", a(color)).put("ambient", a(ambient)).put("shadow", a(shadow))
        .put("key", key.toDouble()).put("contrast", contrast.toDouble()).put("haze", haze.toDouble()).put("kelvin", kelvin)
}
