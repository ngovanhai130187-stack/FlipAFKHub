package com.flipafk.hub.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.flipafk.hub.data.SessionCloser
import kotlinx.coroutines.delay

class CloseAllButtonState(val label: String, val onClick: () -> Unit)

/**
 * Buộc dừng ứng dụng có thể làm mất dữ liệu chưa lưu, nên phải chạm hai lần: lần đầu nút đổi thành lời cảnh báo.
 * Không dùng hộp thoại vì nút này còn nằm trong Presentation và lớp phủ, nơi mở thêm cửa sổ dễ bị lỗi.
 * Khi chưa kết nối ADB, nút chỉ xóa danh sách nên chạy ngay.
 */
@Composable
fun rememberCloseAllButton(
    adbConnected: Boolean,
    label: String = SessionCloser.closeAllLabel(adbConnected),
    warningLabel: String = "Mất dữ liệu chưa lưu. Chạm lại để đóng",
    onWarn: () -> Unit = {},
    onConfirmed: () -> Unit
): CloseAllButtonState {
    var armed by remember(adbConnected) { mutableStateOf(false) }
    LaunchedEffect(armed) {
        if (armed) {
            delay(CONFIRM_WINDOW_MS)
            armed = false
        }
    }
    return CloseAllButtonState(if (armed) warningLabel else label) {
        if (adbConnected && !armed) {
            armed = true
            onWarn()
        } else {
            armed = false
            onConfirmed()
        }
    }
}

private const val CONFIRM_WINDOW_MS = 4_000L
