package com.flipafk.hub.dex

import kotlin.math.abs

/** Một chế độ hiển thị của màn rời (bản rút gọn của `Display.Mode`, test được trên JVM). */
data class DisplayModeSpec(
    val modeId: Int,
    val width: Int,
    val height: Int,
    val refreshRate: Float
)

/**
 * Các phép tính cho nhóm cài đặt "Desktop": tần số quét, DPI và lưới chia màn hình.
 * Thuần Kotlin, không gọi API Android.
 */
object DexDisplayTuning {

    /** Nhịp cao nhất của tấm nền Z Flip 5. */
    const val MAX_REFRESH_HZ = 120f
    /** Nhịp cao nhất xin ở màn rời. */
    const val MAX_OUTPUT_HZ = 165f
    const val MIN_MANUAL_DPI = 160
    const val MAX_MANUAL_DPI = 360

    private const val HZ_TOLERANCE = 0.5f

    /**
     * Chọn chế độ có tần số quét cao nhất (tối đa 165 Hz) ở ĐÚNG độ phân giải đang dùng.
     * Trả về null nếu chế độ hiện tại đã là tốt nhất, để không đổi chế độ khi không cần.
     */
    fun pickHighRefreshMode(modes: List<DisplayModeSpec>, current: DisplayModeSpec): DisplayModeSpec? =
        modes
            .filter {
                it.width == current.width &&
                    it.height == current.height &&
                    it.refreshRate <= MAX_OUTPUT_HZ + HZ_TOLERANCE
            }
            .maxByOrNull { it.refreshRate }
            ?.takeIf { it.refreshRate > current.refreshRate + HZ_TOLERANCE }

    /** DPI của desktop: tự động theo màn rời, hoặc đúng số người dùng đã chỉnh tay. */
    fun resolveDesktopDpi(autoFit: Boolean, manualDpi: Int, systemDpi: Int, width: Int, height: Int): Int {
        if (!autoFit) return manualDpi.coerceIn(MIN_MANUAL_DPI, MAX_MANUAL_DPI)
        return when {
            systemDpi in 120..360 -> systemDpi
            width >= 3200 || height >= 2000 -> 320
            width >= 2400 || height >= 1400 -> 240
            else -> 180
        }
    }

    /**
     * Chia vùng dùng được (đã trừ taskbar) thành [count] ô đều nhau, theo thứ tự trái sang phải, trên xuống dưới.
     * Màn dọc thì đảo hàng và cột.
     */
    fun splitCells(width: Int, height: Int, taskbarPx: Int, count: Int, gapPx: Int): List<WindowBoundsPx> {
        val usableH = height - taskbarPx
        if (width <= 0 || usableH <= 0 || count <= 0) return emptyList()
        val (longSide, shortSide) = when (count) {
            1 -> 1 to 1
            2 -> 2 to 1
            3 -> 3 to 1
            4 -> 2 to 2
            else -> 3 to 2
        }
        val landscape = width >= usableH
        val cols = if (landscape) longSide else shortSide
        val rows = if (landscape) shortSide else longSide
        val half = gapPx.coerceAtLeast(0) / 2
        return (0 until rows).flatMap { r ->
            (0 until cols).map { c ->
                WindowBoundsPx(
                    left = width * c / cols + half,
                    top = usableH * r / rows + half,
                    right = width * (c + 1) / cols - half,
                    bottom = usableH * (r + 1) / rows - half
                )
            }
        }
    }

    /** Tên hướng màn rời để hiển thị. */
    fun rotationLabel(degrees: Int): String = when (degrees) {
        90 -> "Dọc (xoay 90°)"
        180 -> "Ngang, lật ngược (180°)"
        270 -> "Dọc, chiều ngược lại (270°)"
        else -> "Ngang (hướng gốc)"
    }

    /** Nhịp hình của điện thoại trong phiên DeX: đúng nhịp của màn rời nhanh (tới 120 Hz), còn lại là 60 Hz. */
    fun steadyRefreshRate(outputRate: Float): Float =
        if (isHighRefresh(outputRate)) outputRate.coerceAtMost(MAX_REFRESH_HZ) else 60f

    fun isHighRefresh(rate: Float): Boolean = rate > 60f && abs(rate - 60f) > 1f
}
