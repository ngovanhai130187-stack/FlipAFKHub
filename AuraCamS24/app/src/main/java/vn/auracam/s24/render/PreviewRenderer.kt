package vn.auracam.s24.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.camera.core.SurfaceRequest
import vn.auracam.s24.gl.Fbo
import vn.auracam.s24.gl.Gl
import vn.auracam.s24.gl.Shader
import vn.auracam.s24.gl.Tex
import vn.auracam.s24.ml.SegmentationProcessor
import vn.auracam.s24.pipeline.CompositePipeline
import vn.auracam.s24.pipeline.Look
import vn.auracam.s24.pipeline.Quality
import vn.auracam.s24.scene.Lut
import vn.auracam.s24.scene.SceneLight
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

/** Độ nóng của máy, từ mát tới rất nóng. */
enum class Heat { COOL, WARM, HOT }

class PreviewStatus(val fps: Int, val person: Boolean)

/**
 * Khung xem trước. Máy ảnh đổ thẳng vào GPU, bản thu nhỏ của cùng khung đó được đưa đi nhận diện,
 * nên không cần luồng ImageAnalysis và máy ảnh còn nguyên băng thông cho ảnh chụp.
 */
class PreviewRenderer(private val context: Context, private val vision: SegmentationProcessor, private val onStatus: (PreviewStatus) -> Unit, private val onError: (Throwable) -> Unit) {
    private val thread = HandlerThread("xem-truoc").apply { start() }
    private val handler = Handler(thread.looper)
    private val executor = Executor { handler.post(it) }

    private var egl: Egl? = null
    private lateinit var gl: Gl; private lateinit var pipe: CompositePipeline; private lateinit var camera: Shader
    private var input: Input? = null; private var upright: Fbo? = null; private val matrix = FloatArray(16)
    private var outW = 0; private var outH = 0
    private var video: VideoBackdrop? = null
    private var look = Look(); private var split = 0f; private var heat = Heat.COOL
    private var lastVision = 0L; private val start = SystemClock.elapsedRealtime(); private var frames = 0; private var fpsAt = 0L; private var person = false; private var subjectAt = 0L

    private class Input(val texture: SurfaceTexture, val surface: Surface, val oes: Tex, val w: Int, val h: Int)

    init { on { egl = Egl(); gl = Gl(shaderSource(context)); pipe = CompositePipeline(gl, Quality.PREVIEW); camera = gl.shader("camera.frag") } }

    private fun on(f: () -> Unit) { handler.post { try { f() } catch (e: Exception) { Log.e(TAG, "Lỗi vẽ", e); onError(e) } } }

    fun setLook(l: Look) = on { look = l }
    fun setSplit(v: Float) = on { split = v }
    fun setLut(l: Lut) = on { pipe.setLut(l) }
    fun setHeat(h: Heat) = on { if (h != heat) { heat = h; pipe.quality = if (h == Heat.HOT) Quality.HOT else Quality.PREVIEW } }

    fun setScene(image: Bitmap?, light: SceneLight?) = on { dropVideo(); pipe.setScene(image?.let(gl::upload), light); image?.recycle() }
    fun setVideoScene(file: File, light: SceneLight) = on { dropVideo(); video = VideoBackdrop(gl, camera, file, handler).also { pipe.setScene(it.tex, light, owned = false) } }
    private fun dropVideo() { video?.let { pipe.setScene(null, null); it.release() }; video = null }
    fun videoPosition(): Long { var ms = 0L; val l = CountDownLatch(1); handler.post { ms = video?.positionMs ?: 0; l.countDown() }; l.await(500, TimeUnit.MILLISECONDS); return ms }

    fun attach(s: Surface, w: Int, h: Int) = on { egl?.attach(s); outW = w; outH = h }
    fun resize(w: Int, h: Int) = on { outW = w; outH = h }

    /** Chờ luồng GL buông màn hình rồi mới trả về, vì hệ thống hủy Surface ngay sau đó. */
    fun detach() { val l = CountDownLatch(1); handler.post { runCatching { egl?.detach() }; l.countDown() }; l.await(1, TimeUnit.SECONDS) }

    fun pause(on: Boolean) = on { video?.pause(on) }

    /** CameraX xin chỗ đổ hình. */
    fun provide(request: SurfaceRequest) = on {
        val size = request.resolution; val oes = gl.create(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, size.width, size.height)
        val texture = SurfaceTexture(oes.id).apply { setDefaultBufferSize(size.width, size.height) }; val now = Input(texture, Surface(texture), oes, size.width, size.height)
        texture.setOnFrameAvailableListener({ runCatching { frame(now) }.onFailure { Log.e(TAG, "Lỗi vẽ khung", it); onError(it) } }, handler)
        input = now; subjectAt = 0
        request.provideSurface(now.surface, executor) { // máy ảnh dùng xong
            if (input === now) input = null
            texture.setOnFrameAvailableListener(null); now.surface.release(); texture.release(); oes.release()
        }
    }

    private fun frame(i: Input) {
        if (input !== i) return
        i.texture.updateTexImage()
        if (egl?.hasWindow != true || outW == 0) return
        // Ma trận của SurfaceTexture đã gồm góc xoay cảm biến và phép lật của máy ảnh trước.
        i.texture.getTransformMatrix(matrix)
        val w = min(i.w, i.h); val h = max(i.w, i.h)
        val u = upright?.takeIf { it.w == w && it.h == h } ?: gl.fbo(w, h, mip = true).also { upright?.release(); upright = it }
        gl.draw(camera.use().tex("uTex", i.oes).matrix("uMatrix", matrix), u); gl.mipmap(u.tex[0])

        val now = SystemClock.elapsedRealtime(); val gap = when (heat) { Heat.COOL -> 0L; Heat.WARM -> 66L; Heat.HOT -> 125L }
        if (vision.idle && now - lastVision >= gap) { lastVision = now; look(u.tex[0], i) }
        if (video?.update() == true) pipe.sceneChanged()
        val shown = if (heat == Heat.HOT) look.copy(fx = emptyMap()) else look
        pipe.render(u.tex[0], shown, (now - start) / 1000f, split, null, 0, 0, outW, outH)
        egl?.swap()

        frames++
        if (now - fpsAt >= 1000) { onStatus(PreviewStatus((frames * 1000 / max(1, now - fpsAt)).toInt(), person && now - subjectAt < 1500)); frames = 0; fpsAt = now }
    }

    private fun look(src: Tex, from: Input) {
        val body = pipe.readSmall(src, "body", SegmentationProcessor.SIDE, SegmentationProcessor.SIDE); val face = pipe.readSmall(src, "face", 288, 384)
        vision.live(body, face, { s -> handler.post { if (input === from) { person = s.stats.found; subjectAt = SystemClock.elapsedRealtime(); pipe.setSubject(s) } } }, onError)
    }

    fun release() { on { dropVideo(); pipe.release(); gl.release(); egl?.release(); egl = null }; thread.quitSafely() }

    private companion object { const val TAG = "PreviewRenderer" }
}
