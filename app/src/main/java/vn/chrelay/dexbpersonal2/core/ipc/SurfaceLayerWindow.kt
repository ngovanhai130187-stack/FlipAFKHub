package vn.chrelay.dexbpersonal2.core.ipc

import android.annotation.SuppressLint
import android.os.Build
import android.os.IBinder
import android.view.Surface
import android.view.SurfaceControl
import androidx.annotation.RequiresApi

/** Phần thông tin màn hình cần để đặt lớp hình lên màn rời. */
data class OutputGeometry(val layerStack: Int, val width: Int, val height: Int) {

    /** Vùng giữa màn rời mà nội dung khổ [contentWidth]×[contentHeight] chiếm khi phóng vừa màn, giữ đúng tỉ lệ. */
    fun fit(contentWidth: Int, contentHeight: Int): FittedArea {
        val scale = minOf(width / contentWidth.toFloat(), height / contentHeight.toFloat())
        val fittedWidth = contentWidth * scale
        val fittedHeight = contentHeight * scale
        return FittedArea((width - fittedWidth) / 2f, (height - fittedHeight) / 2f, fittedWidth, fittedHeight, scale)
    }
}

data class FittedArea(val left: Float, val top: Float, val width: Float, val height: Float, val scale: Float)

/** Những gì các lớp hình trên màn rời dùng chung. */
@SuppressLint("PrivateApi", "BlockedPrivateApi")
internal object OutputLayers {
    const val CURSOR_LAYER = Int.MAX_VALUE
    const val DESKTOP_LAYER = CURSOR_LAYER - 1

    fun setLayerStack(transaction: SurfaceControl.Transaction, control: SurfaceControl, layerStack: Int) {
        SurfaceControl.Transaction::class.java
            .getMethod("setLayerStack", SurfaceControl::class.java, Int::class.javaPrimitiveType)
            .invoke(transaction, control, layerStack)
    }

    fun readGeometry(displayId: Int): OutputGeometry? {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
            .invoke(null, "display") as IBinder
        val manager = Class.forName("android.hardware.display.IDisplayManager\$Stub")
            .getMethod("asInterface", IBinder::class.java)
            .invoke(null, binder)!!
        val info = Class.forName("android.hardware.display.IDisplayManager")
            .getMethod("getDisplayInfo", Int::class.javaPrimitiveType)
            .invoke(manager, displayId) ?: return null
        fun field(name: String) = info.javaClass.getField(name).getInt(info)
        return OutputGeometry(field("layerStack"), field("logicalWidth"), field("logicalHeight"))
            .takeIf { it.layerStack >= 0 && it.width > 0 && it.height > 0 }
    }
}

/**
 * Lớp hình của desktop trên màn rời, do tiến trình UID 2000 tạo thẳng trong SurfaceFlinger.
 *
 * Khác cửa sổ của ứng dụng, lớp này không bị One UI ẩn khi mở Cài đặt hoặc hộp xin quyền và nằm trên hình phản chiếu.
 * Khi tiến trình UID 2000 mất, SurfaceFlinger tự gỡ lớp và màn rời trở lại phản chiếu.
 */
@SuppressLint("PrivateApi", "BlockedPrivateApi")
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class SurfaceLayerWindow(private val outputId: Int, private val width: Int, private val height: Int, private val frameRate: Float) {

    private val control: SurfaceControl
    val surface: Surface
    private var placed: OutputGeometry
    private var visible = true

    init {
        val geometry = OutputLayers.readGeometry(outputId) ?: throw IllegalStateException("Không đọc được thông tin màn hình #$outputId.")
        control = SurfaceControl.Builder()
            .setName("Pixdesk DeX")
            .setBufferSize(width, height)
            .setOpaque(true)
            .build()
        surface = Surface(control)
        placed = geometry
        try {
            place(geometry)
        } catch (e: Exception) {
            release()
            throw e
        }
    }

    /** Đặt lại lớp khi màn rời đổi độ phân giải; trả về false khi màn rời không còn. */
    fun refreshPlacement(): Boolean {
        val geometry = OutputLayers.readGeometry(outputId) ?: return false
        if (geometry != placed) {
            place(geometry)
            placed = geometry
        }
        return true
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

    private fun place(target: OutputGeometry) {
        val area = target.fit(width, height)
        SurfaceControl.Transaction().use { transaction ->
            OutputLayers.setLayerStack(transaction, control, target.layerStack)
            transaction
                .setLayer(control, OutputLayers.DESKTOP_LAYER)
                .setScale(control, area.scale, area.scale)
                .setPosition(control, area.left, area.top)
                .setVisibility(control, visible)
                .setFrameRate(control, frameRate, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
                .apply()
        }
    }
}
