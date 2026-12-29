package com.flipafk.hub.dexb

import vn.chrelay.dexbpersonal2.core.ipc.DesktopTask
import vn.chrelay.dexbpersonal2.core.ipc.DesktopTiling
import vn.chrelay.dexbpersonal2.core.ipc.PixelBox

/** Chỗ đặt cụm nút của từng cửa sổ trên desktop. Không đụng tới Android nên test được. */
object DexWindowBarLayout {

    /** [box] là thanh kéo sát mép trên cửa sổ, ba nút nằm ở đầu bên phải; [compact] khi ứng dụng phủ kín cả màn hình. */
    data class Bar(val task: DesktopTask, val box: PixelBox, val compact: Boolean, val maximized: Boolean = compact)

    private const val MAX_BARS = 6

    /**
     * [tasks] có cửa sổ trên cùng đứng trước, [taskbar] là chiều cao thanh tác vụ (0 khi tự ẩn).
     * Mép trên bị cửa sổ khác che một phần thì thanh chỉ nằm ở đoạn còn thấy; còn hẹp hơn [barW] thì không có.
     */
    fun place(tasks: List<DesktopTask>, screenW: Int, screenH: Int, barW: Int, barH: Int, taskbar: Int): List<Bar> {
        val bars = ArrayList<Bar>()
        val above = ArrayList<PixelBox>()
        for (task in tasks) {
            if (!task.visible || task.bounds.isEmpty) continue
            val window = task.bounds
            val covers = task.fullscreen || (taskbar > 0 && DesktopTiling.isMaximized(window, screenW, screenH, 0))
            val y = window.top.coerceIn(0, (screenH - barH).coerceAtLeast(0))
            val edge = if (covers) PixelBox(0, 0, screenW, barH) else PixelBox(
                window.left.coerceAtLeast(0), y, window.right.coerceAtMost(screenW), y + barH
            )
            val box = widestFree(edge, above + bars.map { it.box })
            if (box != null && box.width >= barW) bars.add(
                Bar(task, box, covers, covers || DesktopTiling.isMaximized(window, screenW, screenH, taskbar))
            )
            if (covers || bars.size >= MAX_BARS) break
            above.add(window)
        }
        return bars
    }

    /** Đoạn dài nhất của [edge] không bị khung nào trong [covers] đè lên; dài bằng nhau thì lấy đoạn bên phải. */
    private fun widestFree(edge: PixelBox, covers: List<PixelBox>): PixelBox? {
        var best: PixelBox? = null
        var x = edge.left
        fun offer(until: Int) {
            if (until - x > 0 && until - x >= (best?.width ?: 0)) best = edge.copy(left = x, right = until)
        }
        for (cover in covers.filter { it.overlaps(edge) }.sortedBy { it.left }) {
            offer(cover.left)
            x = maxOf(x, cover.right)
        }
        offer(edge.right)
        return best
    }

    /**
     * Khung mới sau khi kéo từ [grabX] một đoạn [dx], [dy]. Cửa sổ đang phóng to thì thu về cỡ thường mà chỗ đang cầm vẫn
     * nằm dưới con trỏ. Luôn chừa lại [keep] điểm ảnh trong màn để còn kéo về được.
     */
    fun dragged(from: PixelBox, maximized: Boolean, grabX: Int, dx: Int, dy: Int, screenW: Int, screenH: Int, keep: Int): PixelBox {
        val width = if (maximized) from.width * 62 / 100 else from.width
        val height = if (maximized) from.height * 80 / 100 else from.height
        val held = (grabX - from.left).toLong() * width / from.width.coerceAtLeast(1)
        val left = (grabX + dx - held.toInt()).coerceIn(keep - width, screenW - keep)
        val top = (from.top + dy).coerceIn(0, screenH - keep)
        return PixelBox(left, top, left + width, top + height)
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
