package vn.chrelay.dexbpersonal2.core.ipc

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.View
import android.view.WindowManager

/**
 * Cửa sổ đen nằm dưới lớp hình desktop trên màn rời.
 *
 * Màn rời không có cửa sổ nào thì Android nối thẳng nó vào hình của điện thoại (hay gặp trên TV không dây),
 * khi đó lớp hình đặt trên màn rời sẽ không hiện. Cửa sổ này giữ màn rời ở nội dung riêng. Việc giữ máy thức do bộ điều khiển lo, để máy vẫn nghỉ được khi bỏ quên.
 */
class OutputBackdrop private constructor(val display: Display, private val close: () -> Unit) {

    fun dismiss() = close()

    private class Plain(context: Context, display: Display) :
        Presentation(context, display, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen) {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            window?.addFlags(PASS_THROUGH)
            setContentView(View(context).apply { setBackgroundColor(Color.BLACK) })
        }
    }

    companion object {
        private const val PASS_THROUGH =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE

        /** Gọi trên main thread. Trả về lỗi khi One UI không cho cả hai loại cửa sổ. */
        fun show(context: Context, display: Display): Result<OutputBackdrop> {
            val plain = runCatching {
                val shown = Plain(context, display).also { it.show() }
                OutputBackdrop(display) { shown.dismiss() }
            }
            if (plain.isSuccess || !Settings.canDrawOverlays(context)) return plain
            return runCatching { overlay(context, display) }.onFailure { error -> plain.exceptionOrNull()?.let(error::addSuppressed) }
        }

        /** Từ Android 12, ngữ cảnh vẽ phải được tạo đúng cho loại cửa sổ nên không dùng lại `Presentation` được. */
        private fun overlay(context: Context, display: Display): OutputBackdrop {
            val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            val ui = context.createDisplayContext(display).let {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) it.createWindowContext(type, null) else it
            }
            val windows = ui.getSystemService(WindowManager::class.java)
            val cover = View(ui).apply { setBackgroundColor(Color.BLACK) }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, type,
                PASS_THROUGH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.OPAQUE
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) lp.fitInsetsTypes = 0
            windows.addView(cover, lp)
            return OutputBackdrop(display) { runCatching { windows.removeViewImmediate(cover) } }
        }
    }
}
