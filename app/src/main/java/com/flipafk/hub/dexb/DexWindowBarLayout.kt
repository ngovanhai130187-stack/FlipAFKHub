package com.flipafk.hub.dexb

import vn.chrelay.dexbpersonal2.core.ipc.DesktopTask
import vn.chrelay.dexbpersonal2.core.ipc.DesktopTiling
import vn.chrelay.dexbpersonal2.core.ipc.PixelBox

/** Chỗ đặt cụm nút của từng cửa sổ trên desktop. Không đụng tới Android nên test được. */
object DexWindowBarLayout {

    /** [box] là chỗ của cụm nút, trong góc phải trên của cửa sổ; [compact] khi ứng dụng phủ kín cả màn hình. */
    data class Bar(val task: DesktopTask, val box: PixelBox, val compact: Boolean, val maximized: Boolean = compact)

    private const val MAX_BARS = 6

    /**
     * [tasks] có cửa sổ trên cùng đứng trước, [taskbar] là chiều cao thanh tác vụ (0 khi tự ẩn).
     * Cửa sổ bị cửa sổ khác che mất góc đó thì không có nút, để không bấm nhầm.
     */
    fun place(tasks: List<DesktopTask>, screenW: Int, screenH: Int, barW: Int, barH: Int, taskbar: Int): List<Bar> {
        val bars = ArrayList<Bar>()
        val above = ArrayList<PixelBox>()
        for (task in tasks) {
            if (!task.visible || task.bounds.isEmpty) continue
            val window = task.bounds
            val covers = task.fullscreen || (taskbar > 0 && DesktopTiling.isMaximized(window, screenW, screenH, 0))
            val x = (window.right - barW).coerceIn(0, (screenW - barW).coerceAtLeast(0))
            val y = window.top.coerceIn(0, (screenH - barH).coerceAtLeast(0))
            val box = if (covers) PixelBox(screenW - barW, 0, screenW, barH) else PixelBox(x, y, x + barW, y + barH)
            if (above.none { it.overlaps(box) } && bars.none { it.box.overlaps(box) }) bars.add(
                Bar(task, box, covers, covers || DesktopTiling.isMaximized(window, screenW, screenH, taskbar))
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
}
