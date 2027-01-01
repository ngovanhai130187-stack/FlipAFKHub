package vn.auracam.s24.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.opengl.GLES30
import android.opengl.GLUtils
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import vn.auracam.s24.gl.Gl
import vn.auracam.s24.gl.GlException
import vn.auracam.s24.gl.Tex
import vn.auracam.s24.ml.SegmentationProcessor
import vn.auracam.s24.pipeline.CompositePipeline
import vn.auracam.s24.pipeline.Look
import vn.auracam.s24.pipeline.Quality
import vn.auracam.s24.scene.ScenePack
import vn.auracam.s24.storage.PackRepository
import vn.auracam.s24.storage.PhotoStore
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.sqrt

/** [before] và [after] là bản thu nhỏ để xem lại. */
class PhotoResult(val composite: Uri, val original: Uri?, val before: Bitmap, val after: Bitmap, val personFound: Boolean, val w: Int, val h: Int, val ms: Long)

fun Gl.upload(b: Bitmap): Tex = create(GLES30.GL_TEXTURE_2D, b.width, b.height, mip = true).also { GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, b, 0); check("nạp ảnh"); mipmap(it) }

fun shaderSource(context: Context): (String) -> String = { context.assets.open("shaders/$it").bufferedReader().use { r -> r.readText() } }

/**
 * Xử lý ảnh chụp ở độ phân giải cao, trên luồng và EGL context riêng nên khung xem trước vẫn chạy.
 * Mỗi lúc chỉ một tấm, để bộ nhớ không dồn lên.
 */
class PhotoProcessor(private val context: Context, private val packs: PackRepository, private val store: PhotoStore, private val vision: SegmentationProcessor) {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "ghep-anh") }

    /** [file] là ảnh vừa chụp; [keepOriginal] thì lưu thêm bản gốc. Chạy chờ, gọi từ luồng nền. */
    fun process(file: File, look: Look, pack: ScenePack?, videoMs: Long, keepOriginal: Boolean, name: String): PhotoResult = try {
        thread.submit(Callable {
            val original = if (keepOriginal) store.saveOriginal(file, name + "_goc") else null
            var last: Throwable? = null
            for (long in SIZES) try { return@Callable run(file, long, look, pack, videoMs, original, name) } catch (e: OutOfMemoryError) { last = e; Log.w(TAG, "Thiếu bộ nhớ ở cạnh $long, thử khổ nhỏ hơn", e) } catch (e: GlException) { last = e; Log.w(TAG, "GPU lỗi ở cạnh $long, thử khổ nhỏ hơn", e) }
            throw last!!
        }).get()
    } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }

    private fun run(file: File, long: Int, look: Look, pack: ScenePack?, videoMs: Long, original: Uri?, name: String): PhotoResult {
        val t0 = System.nanoTime(); var source: Bitmap? = PackRepository.decode(ImageDecoder.createSource(file), long); val w = source!!.width; val h = source.height
        val before = thumb(source); val iso = runCatching { ExifInterface(file).getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 200) }.getOrDefault(200)
        val egl = Egl()
        try {
            val gl = Gl(shaderSource(context)); val pipe = CompositePipeline(gl, Quality.PHOTO)
            val src = gl.upload(source); source.recycle(); source = null // từ đây ảnh gốc chỉ còn trên GPU
            val s = vision.photo(w, h) { r, a, b -> pipe.readSmall(src, "$a×$b", a, b, r) }; pipe.setSubject(s)
            if (pack != null) { val bg = packs.image(pack, Quality.PHOTO.background, videoMs); pipe.setScene(gl.upload(bg), packs.light(pack, bg)); bg.recycle() }
            pipe.setLut(packs.lut(pack, look.lut))
            val out = gl.fbo(w, h)
            pipe.render(src, look, (System.currentTimeMillis() % 100_000) / 1000f, 0f, out, 0, 0, w, h, strips = 16, noise = (0.005f + 0.011f * sqrt(iso / 1600f)).coerceAtMost(0.03f))
            gl.check("ghép ảnh")
            val px = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder()); gl.read(out, px); out.release(); src.release(); pipe.release(); gl.release(); px.rewind()
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); b.copyPixelsFromBuffer(px)
            val uri = store.saveComposite(b, name, file); val after = thumb(b); b.recycle()
            return PhotoResult(uri, original, before, after, s.stats.found, w, h, (System.nanoTime() - t0) / 1_000_000)
        } finally { source?.recycle(); egl.release() }
    }

    private fun thumb(b: Bitmap): Bitmap { val k = 1600f / max(b.width, b.height); return if (k >= 1f) b.copy(Bitmap.Config.ARGB_8888, false) else Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true) }

    fun release() = thread.shutdown()

    private companion object { val SIZES = intArrayOf(4080, 3072, 2048); const val TAG = "PhotoProcessor" }
}
