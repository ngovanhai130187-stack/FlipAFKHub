package vn.chrelay.dexbpersonal2.core.ipc

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import android.view.SurfaceControl
import androidx.annotation.RequiresApi

/**
 * Con trỏ chuột của bàn di, vẽ thành một lớp riêng trên cùng của màn rời.
 *
 * Con trỏ dạng cửa sổ ứng dụng nằm dưới lớp hình desktop nên không bao giờ thấy được; lớp này nằm trên lớp hình đó.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class OutputCursor(private val outputId: Int, scale: Float) {

    private var geometry = OutputLayers.readGeometry(outputId)
        ?: throw IllegalStateException("Không đọc được thông tin màn hình #$outputId.")
    private var geometryReadAt = SystemClock.uptimeMillis()
    private val sizePx = cursorSizePx(geometry.width, geometry.height, scale)
    private val control = SurfaceControl.Builder()
        .setName("Pixdesk con trỏ")
        .setBufferSize(sizePx, sizePx)
        .setFormat(PixelFormat.TRANSLUCENT)
        .build()
    private val surface = Surface(control)
    private var visible = true

    init {
        try {
            draw()
            SurfaceControl.Transaction().use {
                OutputLayers.setLayerStack(it, control, geometry.layerStack)
                it.setLayer(control, OutputLayers.CURSOR_LAYER).setVisibility(control, true).apply()
            }
        } catch (e: Exception) {
            release()
            throw e
        }
    }

    /** Đặt đầu mũi tên tại ([xNorm], [yNorm]) của desktop có khổ [content] (null khi desktop phủ kín màn rời). */
    fun moveTo(xNorm: Float, yNorm: Float, content: Pair<Int, Int>?) {
        refreshGeometry()
        val area = geometry.fit(content?.first ?: geometry.width, content?.second ?: geometry.height)
        val x = area.left + xNorm.coerceIn(0f, 1f) * area.width
        val y = area.top + yNorm.coerceIn(0f, 1f) * area.height
        SurfaceControl.Transaction().use { it.setPosition(control, x, y).apply() }
    }

    fun setVisible(show: Boolean) {
        if (show == visible) return
        SurfaceControl.Transaction().use { it.setVisibility(control, show).apply() }
        visible = show
    }

    fun release() {
        surface.release()
        runCatching {
            SurfaceControl.Transaction().use { it.setVisibility(control, false).reparent(control, null).apply() }
        }
        control.release()
    }

    private fun refreshGeometry() {
        val now = SystemClock.uptimeMillis()
        if (now - geometryReadAt < GEOMETRY_TTL_MS) return
        geometryReadAt = now
        val next = OutputLayers.readGeometry(outputId) ?: return
        if (next.layerStack != geometry.layerStack) {
            SurfaceControl.Transaction().use { OutputLayers.setLayerStack(it, control, next.layerStack); it.apply() }
        }
        geometry = next
    }

    private fun draw() {
        val canvas = surface.lockCanvas(null)
        try {
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            val unit = sizePx / 24f
            val arrow = Path().apply {
                moveTo(1f, 1f)
                lineTo(1f, 18f)
                lineTo(5.2f, 14.2f)
                lineTo(8.2f, 21f)
                lineTo(11.4f, 19.6f)
                lineTo(8.4f, 13f)
                lineTo(14f, 13f)
                close()
            }
            canvas.scale(unit, unit)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND }
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            canvas.drawPath(arrow, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.4f
            paint.color = Color.BLACK
            canvas.drawPath(arrow, paint)
        } finally {
            surface.unlockCanvasAndPost(canvas)
        }
    }

    companion object {
        private const val GEOMETRY_TTL_MS = 1_000L

        /** Mũi tên cao khoảng 1/30 cạnh ngắn để nhìn rõ trên cả màn 720p, 1080p và 4K. */
        fun cursorSizePx(width: Int, height: Int, scale: Float): Int =
            (minOf(width, height) / 30f * scale.coerceIn(0.5f, 3f)).toInt().coerceIn(20, 256)
    }
}
