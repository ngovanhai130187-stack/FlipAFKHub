package vn.chrelay.dexbpersonal2.core.ipc

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.View
import android.view.WindowManager

/**
 * Cửa sổ đen nằm dưới lớp hình desktop trên màn rời.
 *
 * Màn rời không có cửa sổ nào thì Android nối thẳng nó vào hình của điện thoại (hay gặp trên TV không dây),
 * khi đó lớp hình đặt trên màn rời sẽ không hiện. Cửa sổ này giữ màn rời ở nội dung riêng và giữ màn hình sáng.
 */
class OutputBackdrop private constructor(context: Context, display: Display, overlay: Boolean) :
    Presentation(context, display, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen) {

    init {
        if (overlay) window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        )
        setContentView(View(context).apply { setBackgroundColor(Color.BLACK) })
    }

    companion object {
        /** Gọi trên main thread. Trả về lỗi khi One UI không cho cả hai loại cửa sổ. */
        fun show(context: Context, display: Display): Result<OutputBackdrop> {
            val plain = runCatching { OutputBackdrop(context, display, overlay = false).also { it.show() } }
            if (plain.isSuccess || !Settings.canDrawOverlays(context)) return plain
            return runCatching { OutputBackdrop(context, display, overlay = true).also { it.show() } }
        }
    }
}
