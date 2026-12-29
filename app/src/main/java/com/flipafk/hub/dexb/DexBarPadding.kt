package com.flipafk.hub.dexb

import android.view.Display
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp

/** Chiều cao thanh kéo của mỗi cửa sổ trên desktop, tính bằng dp. */
const val DEX_BAR_DP = 32

/** Lề an toàn cho màn của Pixdesk; trên màn rời chừa thêm chỗ ở đầu để thanh cửa sổ không che tiêu đề. */
@Composable
fun dexSafeInsets(): WindowInsets {
    // Đọc cấu hình để tính lại khi cửa sổ chuyển từ điện thoại sang desktop.
    LocalConfiguration.current
    val id = LocalView.current.display?.displayId ?: Display.DEFAULT_DISPLAY
    val base = WindowInsets.safeDrawing
    return if (id > COVER_DISPLAY) base.union(WindowInsets(top = DEX_BAR_DP.dp)) else base
}

private const val COVER_DISPLAY = 1
