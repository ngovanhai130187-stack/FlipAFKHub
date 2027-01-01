package vn.auracam.s24.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONObject
import vn.auracam.s24.scene.Lut
import vn.auracam.s24.scene.Pixels
import vn.auracam.s24.scene.SceneAnalyzer
import vn.auracam.s24.scene.SceneLight
import vn.auracam.s24.scene.ScenePack
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.max

/** Cảnh có sẵn trong APK và các gói cảnh người dùng thêm vào. */
class PackRepository(private val context: Context) {
    private val dir = File(context.filesDir, "packs")

    fun all(): List<ScenePack> = BUILTIN.map { ScenePack.fromJson(JSONObject(context.assets.open("scenes/$it/pack.json").bufferedReader().readText()), it, true) } +
        dir.listFiles().orEmpty().filter { File(it, JSON).exists() }.sortedBy { it.lastModified() }.mapNotNull { runCatching { read(it) }.getOrNull() }

    private fun read(d: File) = ScenePack.fromJson(JSONObject(File(d, JSON).readText()), d.name).also { require(File(d, it.background).exists()) { "Gói thiếu ảnh nền" } }

    fun file(p: ScenePack, name: String = p.background) = File(File(dir, p.id), name)
    private fun open(p: ScenePack, name: String): InputStream = if (p.builtin) context.assets.open("scenes/${p.id}/$name") else file(p, name).inputStream()

    /** Ảnh nền, cạnh dài không quá [long]. Với video là khung hình tại [atMs]. */
    fun image(p: ScenePack, long: Int, atMs: Long = 0): Bitmap {
        if (p.video) return frame(file(p), atMs, long)
        val src = if (p.builtin) ImageDecoder.createSource(context.assets, "scenes/${p.id}/${p.background}") else ImageDecoder.createSource(file(p))
        return decode(src, long)
    }

    fun light(p: ScenePack, image: Bitmap): SceneLight = p.light ?: analyze(image)

    fun lut(p: ScenePack?, name: String): Lut =
        if (name in Lut.BUILTIN || p == null) Lut.builtin(name) else open(p, name).bufferedReader().use(Lut::parseCube)

    /** Thêm ảnh, video hoặc gói .zip. Trả về gói vừa thêm. */
    fun import(uri: Uri): ScenePack {
        val type = context.contentResolver.getType(uri).orEmpty(); val label = name(uri)
        val d = File(dir, "u" + System.currentTimeMillis().toString(36)); d.mkdirs()
        try {
            when {
                type.startsWith("video/") -> {
                    input(uri).use { copy(it, File(d, "bg.mp4"), MAX_BYTES) }
                    val first = frame(File(d, "bg.mp4"), 0, 512); write(d, ScenePack(d.name, label, "bg.mp4", true, analyze(first)))
                }
                type.startsWith("image/") -> {
                    val b = decode(ImageDecoder.createSource(context.contentResolver, uri), 3072)
                    File(d, "bg.jpg").outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 94, it) }; write(d, ScenePack(d.name, label, "bg.jpg", light = analyze(b)))
                }
                else -> { unzip(input(uri), d); check(d) }
            }
            return read(d)
        } catch (e: Exception) { d.deleteRecursively(); throw e }
    }

    /** Gói tải về phải đọc được trọn vẹn rồi mới giữ lại. */
    private fun check(d: File) {
        require(File(d, JSON).exists()) { "Tệp này không phải gói cảnh AuraCam" }
        val p = read(d); if (p.video) frame(File(d, p.background), 0, 64) else decode(ImageDecoder.createSource(File(d, p.background)), 64)
        lut(p, p.lut)
    }

    fun export(p: ScenePack, to: Uri) {
        (context.contentResolver.openOutputStream(to) ?: throw IOException("Không ghi được tệp")).use { o ->
            ZipOutputStream(o).use { z ->
                val files = listOf(p.background) + listOfNotNull(p.lut.takeIf { it !in Lut.BUILTIN })
                z.putNextEntry(ZipEntry(JSON)); z.write(p.toJson().toString(1).toByteArray()); z.closeEntry()
                for (f in files) { z.putNextEntry(ZipEntry(f)); open(p, f).use { it.copyTo(z) }; z.closeEntry() }
            }
        }
    }

    fun delete(p: ScenePack) { if (!p.builtin) File(dir, p.id).deleteRecursively() }

    private fun write(d: File, p: ScenePack) = File(d, JSON).writeText(p.toJson().toString(1))

    private fun unzip(from: InputStream, d: File) {
        ZipInputStream(from).use { z ->
            var total = 0L; var n = 0
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                // Chỉ nhận tệp nằm ngay ở gốc gói, nên tên dạng ../ không thoát ra ngoài được.
                require(ScenePack.FILE.matches(e.name)) { "Gói có tên tệp lạ" }
                require(++n <= 12) { "Gói có quá nhiều tệp" }
                total += copy(z, File(d, e.name), MAX_BYTES - total)
            }
        }
    }

    private fun copy(i: InputStream, to: File, limit: Long): Long {
        var got = 0L; val b = ByteArray(64 * 1024)
        to.outputStream().use { o -> while (true) { val n = i.read(b); if (n < 0) break; got += n; if (got > limit) throw IOException("Tệp lớn quá 300 MB"); o.write(b, 0, n) } }
        return got
    }

    private fun input(u: Uri) = context.contentResolver.openInputStream(u) ?: throw IOException("Không mở được tệp")
    private fun name(u: Uri): String = runCatching { context.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()?.substringBeforeLast('.')?.take(24) ?: "Cảnh của tôi"

    companion object {
        val BUILTIN = listOf("fairy_glade", "moonlit_lake", "biolume_forest", "starry_ruin", "misty_forest", "blossom_sunset")
        private const val JSON = "pack.json"
        private const val MAX_BYTES = 300L shl 20

        fun decode(src: ImageDecoder.Source, long: Int): Bitmap = ImageDecoder.decodeBitmap(src) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; d.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB))
            val k = long.toFloat() / max(info.size.width, info.size.height); if (k < 1f) d.setTargetSize(max(1, (info.size.width * k).toInt()), max(1, (info.size.height * k).toInt()))
        }

        fun frame(f: File, atMs: Long, long: Int): Bitmap {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(f.path)
                val b = r.getScaledFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST, long, long) ?: throw IOException("Không đọc được video")
                return if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)
            } finally { r.release() }
        }

        fun analyze(b: Bitmap): SceneLight {
            val w = 96; val h = (96f * b.height / b.width).toInt().coerceIn(48, 192); var s = b
            // Thu dần từng nửa để không bỏ sót đốm sáng nhỏ như mặt trăng.
            while (s.width > w * 2 && s.height > h * 2) s = Bitmap.createScaledBitmap(s, s.width / 2, s.height / 2, true)
            s = Bitmap.createScaledBitmap(s, w, h, true); val d = ByteBuffer.allocateDirect(s.byteCount).order(ByteOrder.nativeOrder()); s.copyPixelsToBuffer(d); d.rewind()
            return SceneAnalyzer.analyze(Pixels(w, h, d))
        }
    }
}
