package com.flipafk.hub.dexb

import vn.chrelay.dexbpersonal2.core.ipc.DesktopTask
import vn.chrelay.dexbpersonal2.core.ipc.DesktopTiling
import vn.chrelay.dexbpersonal2.core.ipc.PixelBox

/** Chỗ đặt dải nút của từng cửa sổ trên desktop. Không đụng tới Android nên test được. */
object DexWindowBarLayout {

    /** [box] là chỗ của dải nút; [compact] khi ứng dụng phủ kín màn hình nên dải nút phải tự thu nhỏ. */
    data class Bar(val task: DesktopTask, val box: PixelBox, val compact: Boolean, val maximized: Boolean = compact)

    private const val MAX_BARS = 6

    /**
     * [tasks] có cửa sổ trên cùng đứng trước. Dải nút nằm sát góc trái, ngay trên cửa sổ; hết chỗ thì nằm trong cửa sổ.
     * Cửa sổ bị cửa sổ khác che mất góc đó thì không có nút, để không bấm nhầm.
     */
    fun place(tasks: List<DesktopTask>, screenW: Int, screenH: Int, barW: Int, barH: Int): List<Bar> {
        val bars = ArrayList<Bar>()
        val above = ArrayList<PixelBox>()
        for (task in tasks) {
            if (!task.visible || task.bounds.isEmpty) continue
            val window = task.bounds
            val covers = task.fullscreen ||
                (window.left <= 0 && window.top <= 0 && window.right >= screenW && window.bottom >= screenH - barH * 2)
            val x = window.left.coerceIn(0, (screenW - barW).coerceAtLeast(0))
            val y = if (covers) 0 else (window.top - barH).takeIf { it >= 0 } ?: window.top.coerceIn(0, (screenH - barH).coerceAtLeast(0))
            val box = PixelBox(x, y, x + barW, y + barH)
            if (above.none { it.overlaps(box) } && bars.none { it.box.overlaps(box) }) bars.add(
                Bar(task, box, covers, covers || DesktopTiling.isMaximized(window, screenW, screenH, barH))
            )
            if (covers || bars.size >= MAX_BARS) break
            above.add(window)
        }
        return bars
    }

    /**
     * Mép trái của khoảng trống gần góc phải nhất trên thanh tác vụ mà đặt vừa [width]; `null` khi không còn chỗ.
     * [occupied] là các biểu tượng và đồng hồ đang nằm trên thanh.
     */
    fun freeSlot(taskbar: PixelBox, occupied: List<PixelBox>, width: Int, gap: Int): Int? {
        var right = taskbar.right
        for (item in occupied.filter { it.overlaps(taskbar) }.sortedByDescending { it.right }) {
            if (right - item.right >= width + gap * 2) break
            right = minOf(right, item.left)
        }
        return (right - gap - width).takeIf { it >= taskbar.left + gap }
    }

    private val NAV_IDS = setOf("back", "home", "recent_apps", "back_button", "home_button", "recents_button", "recent_button", "recents", "overview_button")
    private val NAV_LABELS = setOf("back", "home", "recents", "recent apps", "overview", "quay lại", "trang chủ", "màn hình chính", "gần đây", "ứng dụng gần đây", "các ứng dụng gần đây", "trở về")

    fun isNavButton(viewId: String?, label: String?): Boolean =
        viewId?.substringAfterLast('/')?.lowercase() in NAV_IDS || label?.trim()?.lowercase() in NAV_LABELS

    /** Khung bao các nút điều hướng; `null` khi chưa thấy đủ, hoặc chúng nằm rải rác nên không chắc là một cụm. */
    fun navArea(buttons: List<PixelBox>, taskbarWidth: Int): PixelBox? {
        if (buttons.distinct().size < 2) return null
        val area = PixelBox(buttons.minOf { it.left }, buttons.minOf { it.top }, buttons.maxOf { it.right }, buttons.maxOf { it.bottom })
        return area.takeIf { it.width <= taskbarWidth / 4 }
    }
}
