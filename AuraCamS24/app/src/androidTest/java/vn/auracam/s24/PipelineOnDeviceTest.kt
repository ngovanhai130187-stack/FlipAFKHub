package vn.auracam.s24

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import vn.auracam.s24.ml.SegmentationProcessor
import vn.auracam.s24.pipeline.Look
import vn.auracam.s24.render.PhotoProcessor
import vn.auracam.s24.storage.PackRepository
import vn.auracam.s24.storage.PhotoStore
import java.io.File

/** Chạy trọn đường ghép ảnh trên máy thật hoặc máy ảo: giải mã, mô hình, GPU, lưu vào thư viện. */
@RunWith(AndroidJUnit4::class)
class PipelineOnDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun everySceneProducesAPhoto() {
        val packs = PackRepository(context); val store = PhotoStore(context); val vision = SegmentationProcessor(context); val photos = PhotoProcessor(context, packs, store, vision)
        val f = File(context.cacheDir, "test.jpg"); f.outputStream().use { figure(900, 1200).compress(Bitmap.CompressFormat.JPEG, 95, it) }
        val all = packs.all(); assertEquals(PackRepository.BUILTIN.size, all.count { it.builtin })
        for (p in all.filter { it.builtin }) {
            val r = photos.process(f, Look(p.id, fx = p.fx, lut = p.lut, blur = p.blur), p, 0, false, "TEST_${p.id}")
            assertEquals(900, r.w); assertEquals(1200, r.h)
            val px = IntArray(r.after.width * r.after.height).also { r.after.getPixels(it, 0, r.after.width, 0, 0, r.after.width, r.after.height) }
            assertTrue("${p.id} ra ảnh một màu", px.toSet().size > 500)
            context.contentResolver.delete(r.composite, null, null)
        }
        photos.release(); vision.release()
    }

    /** Hình người vẽ tay, đủ để chạy hết đường xử lý; không đòi mô hình phải nhận ra. */
    private fun figure(w: Int, h: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
        val c = Canvas(it); c.drawColor(Color.rgb(205, 210, 215)); val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.rgb(40, 50, 90); c.drawRoundRect(w * .18f, h * .55f, w * .82f, h * 1.2f, 160f, 160f, p); p.color = Color.rgb(45, 30, 25); c.drawOval(w * .30f, h * .12f, w * .70f, h * .52f, p)
        p.shader = RadialGradient(w * .46f, h * .32f, w * .22f, Color.rgb(240, 200, 175), Color.rgb(205, 155, 130), Shader.TileMode.CLAMP); c.drawOval(w * .345f, h * .18f, w * .655f, h * .53f, p); c.drawRect(w * .43f, h * .48f, w * .57f, h * .6f, p); p.shader = null
        p.color = Color.rgb(40, 30, 30); c.drawOval(w * .41f, h * .33f, w * .46f, h * .35f, p); c.drawOval(w * .54f, h * .33f, w * .59f, h * .35f, p); p.color = Color.rgb(185, 85, 85); c.drawOval(w * .45f, h * .435f, w * .55f, h * .46f, p)
    }
}
