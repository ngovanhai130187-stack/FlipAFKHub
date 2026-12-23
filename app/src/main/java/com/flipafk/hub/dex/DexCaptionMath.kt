package com.flipafk.hub.dex

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Toán học thanh tiêu đề cửa sổ & tỷ lệ Điện thoại / Máy tính bảng
 * (chuyển ngữ chuẩn xác từ `CaptionMath.java` của Open Android DeX — thuần Kotlin, test được trên JVM):
 * - Chuyển đổi 1 chạm giữa kích thước **Điện thoại (412×915 dp)** và **Máy tính bảng (1280×800 dp)**.
 * - Tự động phóng to nếu màn hình chỉ đạt `sw600dp` khi phóng toàn phần.
 * - Tính vị trí mở menu popup (`menuAt`) luôn nằm trong màn hình và không đè lên Taskbar.
 * - Tính danh sách nút hiển thị co giãn (`shownButtons`) khi cửa sổ hẹp, luôn giữ nút Back & Đóng (✕).
 */
object DexCaptionMath {

    const val PHONE_W_DP = 412
    const val PHONE_H_DP = 915
    const val TABLET_W_DP = 1280
    const val TABLET_H_DP = 800
    const val TABLET_FROM_DP = 600
    const val LEAST_DP = 160

    sealed interface FormFactorResult {
        data class Bounds(val rect: WindowBoundsPx) : FormFactorResult
        data object Maximise : FormFactorResult
        data object NoOp : FormFactorResult
    }

    fun sizeFor(
        tablet: Boolean,
        window: WindowBoundsPx,
        maxArea: WindowBoundsPx,
        barHeightPx: Int,
        density: Float,
        maximised: Boolean
    ): FormFactorResult {
        val d = density.coerceAtLeast(0.5f)
        val roomW = maxArea.width
        val roomH = maxArea.height
        val wantW = ((if (tablet) TABLET_W_DP else PHONE_W_DP) * d).roundToInt().toFloat()
        val wantH = ((if (tablet) TABLET_H_DP else PHONE_H_DP) * d).roundToInt().toFloat()
        val k = max(
            0f,
            min(
                1f,
                min((roomH * 0.9f - barHeightPx) / wantH, (roomW * 0.95f) / wantW)
            )
        )
        val w = (wantW * k).roundToInt()
        val h = (wantH * k).roundToInt()
        val tabletFrom = (TABLET_FROM_DP * d).roundToInt()
        if (tablet && min(w, h) < tabletFrom && min(roomW, roomH - barHeightPx) >= tabletFrom) {
            return FormFactorResult.Maximise
        }
        val least = (LEAST_DP * d).roundToInt()
        if (w < least || h < least) return FormFactorResult.NoOp
        val left: Int
        val top: Int
        if (maximised) {
            left = maxArea.left + (roomW - w) / 2
            top = maxArea.top + (roomH - h - barHeightPx) / 2
        } else {
            left = max(maxArea.left, min(window.left, maxArea.right - w))
            top = max(maxArea.top, min(window.top, maxArea.bottom - h - barHeightPx))
        }
        return FormFactorResult.Bounds(WindowBoundsPx(left, top, left + w, top + h + barHeightPx))
    }

    fun isTabletSized(window: WindowBoundsPx, barHeightPx: Int, density: Float): Boolean {
        val d = density.coerceAtLeast(0.5f)
        val w = window.width
        val h = (window.height - barHeightPx).coerceAtLeast(0)
        return min(w, h) >= (TABLET_FROM_DP * d).roundToInt()
    }

    fun menuAt(
        button: WindowBoundsPx,
        menuW: Int,
        menuH: Int,
        margin: Int,
        displayW: Int,
        displayH: Int,
        bottomInset: Int
    ): Pair<Int, Int> {
        val x = max(-margin, min(button.left - margin, displayW - menuW + margin))
        var y = button.bottom - margin
        if (y + menuH - margin > displayH - bottomInset) {
            val above = button.top - menuH + margin
            y = if (above >= -margin) above else max(-margin, displayH - bottomInset - menuH + margin)
        }
        return x to y
    }

    fun shownButtons(fixedPx: Int, yieldingWidthsPx: IntArray, titleRoomPx: Int, totalWidthPx: Int): BooleanArray {
        val shown = BooleanArray(yieldingWidthsPx.size)
        var need = fixedPx + titleRoomPx
        for (i in yieldingWidthsPx.indices) {
            shown[i] = need <= totalWidthPx
            if (!shown[i]) need -= yieldingWidthsPx[i]
        }
        return shown
    }
}
