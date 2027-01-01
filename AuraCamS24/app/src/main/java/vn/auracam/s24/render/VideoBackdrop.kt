package vn.auracam.s24.render

import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.opengl.GLES11Ext
import android.os.Handler
import android.view.Surface
import vn.auracam.s24.gl.Fbo
import vn.auracam.s24.gl.Gl
import vn.auracam.s24.gl.Shader
import vn.auracam.s24.gl.Tex
import java.io.File
import kotlin.math.max

/** Phông nền là video: phát lặp, không tiếng, mỗi khung chép sang ảnh thường cho pipeline. */
class VideoBackdrop(private val gl: Gl, private val shader: Shader, file: File, handler: Handler) {
    private val oes: Tex = gl.create(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 1, 1)
    private val texture = SurfaceTexture(oes.id); private val surface = Surface(texture)
    private val frame: Fbo
    private val matrix = FloatArray(16)
    private var fresh = false
    private val player = MediaPlayer()
    val tex get() = frame.tex[0]
    val positionMs get() = runCatching { player.currentPosition.toLong() }.getOrDefault(0)

    init {
        val r = MediaMetadataRetriever(); r.setDataSource(file.path)
        fun n(k: Int) = r.extractMetadata(k)?.toIntOrNull() ?: 0
        val turned = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0; var w = max(2, n(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)); var h = max(2, n(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)); r.release()
        if (turned) { val t = w; w = h; h = t }
        val k = (1440f / max(w, h)).coerceAtMost(1f); frame = gl.fbo(max(2, (w * k).toInt()), max(2, (h * k).toInt()), mip = true)
        texture.setOnFrameAvailableListener({ fresh = true }, handler)
        player.setDataSource(file.path); player.setSurface(surface); player.isLooping = true; player.setVolume(0f, 0f)
        player.setOnPreparedListener { it.start() }; player.prepareAsync()
    }

    /** true nếu vừa có khung mới. */
    fun update(): Boolean {
        if (!fresh) return false
        fresh = false; texture.updateTexImage(); texture.getTransformMatrix(matrix)
        gl.draw(shader.use().tex("uTex", oes).matrix("uMatrix", matrix), frame); gl.mipmap(tex); return true
    }

    fun pause(on: Boolean) { runCatching { if (on) player.pause() else player.start() } }
    fun release() { player.release(); surface.release(); texture.release(); oes.release(); frame.release() }
}
