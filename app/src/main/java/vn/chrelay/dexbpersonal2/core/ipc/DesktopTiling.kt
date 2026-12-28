package vn.chrelay.dexbpersonal2.core.ipc

/** Khung cửa sổ tính bằng điểm ảnh của desktop. */
data class PixelBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val isEmpty: Boolean get() = width <= 0 || height <= 0

    fun overlaps(other: PixelBox): Boolean =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom
}

/** Chia desktop thành 2, 3 hoặc 4 ô và quyết định ứng dụng nào nằm ở ô nào. Không đụng tới Android nên test được. */
object DesktopTiling {

    const val MAX_WINDOWS = 4

    /** Chiều cao dải nút của Pixdesk ở trên mỗi cửa sổ, tính bằng dp. Hai phía cùng dùng nên phải khớp nhau. */
    const val BAR_DP = 32

    /** Chiều cao thanh tác vụ của One UI Desktop, tính bằng dp. */
    const val TASKBAR_DP = 56

    /** Vùng đặt cửa sổ: chừa [bar] ở đầu cho dải nút và [taskbar] ở đáy. */
    fun work(width: Int, height: Int, bar: Int, taskbar: Int) = PixelBox(0, bar, width, height - taskbar)

    /** Đưa cửa sổ vào trọn trong [work]: lớn quá thì thu lại, lệch ra ngoài thì kéo vào. */
    fun fit(box: PixelBox, work: PixelBox): PixelBox {
        val w = box.width.coerceIn(1, work.width)
        val h = box.height.coerceIn(1, work.height)
        val x = box.left.coerceIn(work.left, work.right - w)
        val y = box.top.coerceIn(work.top, work.bottom - h)
        return PixelBox(x, y, x + w, y + h)
    }

    /** Khung cho cửa sổ chưa từng mở, [index] làm các cửa sổ lệch nhau để không đè kín lên nhau. */
    fun initial(work: PixelBox, index: Int): PixelBox {
        val w = work.width * 62 / 100
        val h = work.height * 80 / 100
        val step = index.mod(4) - 1
        val x = work.left + (work.width - w) / 2 + step * work.width / 24
        val y = work.top + (work.height - h) / 2 + step * work.height / 24
        return fit(PixelBox(x, y, x + w, y + h), work)
    }

    /** Khung hẹp sát mép phải, cho Lily và điều khiển TV. */
    fun side(work: PixelBox, width: Int): PixelBox {
        val w = width.coerceAtMost(work.width)
        val h = work.height * 86 / 100
        return PixelBox(work.right - w, work.bottom - h, work.right, work.bottom)
    }

    fun near(a: PixelBox, b: PixelBox, slack: Int = 2): Boolean =
        kotlin.math.abs(a.left - b.left) <= slack && kotlin.math.abs(a.top - b.top) <= slack &&
            kotlin.math.abs(a.right - b.right) <= slack && kotlin.math.abs(a.bottom - b.bottom) <= slack

    /** Cửa sổ đang phủ hết vùng đặt cửa sổ. */
    fun isMaximized(box: PixelBox, width: Int, height: Int, bar: Int): Boolean =
        !box.isEmpty && box.left <= 2 && box.right >= width - 2 && box.top <= bar + 2 && box.bottom >= height - bar * 2

    /**
     * Các ô của desktop [width]×[height], chừa [taskbar] ở đáy và [bar] ở đầu mỗi ô cho nút cửa sổ.
     * Ba ô: một ô lớn và hai ô nhỏ. Màn dọc thì xếp theo chiều cao.
     */
    fun cells(width: Int, height: Int, count: Int, bar: Int, taskbar: Int, gap: Int): List<PixelBox> {
        val usable = height - taskbar
        if (width <= 0 || usable <= 0 || count <= 0) return emptyList()
        val wide = width >= usable
        val halfW = width / 2
        val halfH = usable / 2
        val raw = when (count.coerceAtMost(MAX_WINDOWS)) {
            1 -> listOf(PixelBox(0, 0, width, usable))
            2 -> if (wide) {
                listOf(PixelBox(0, 0, halfW, usable), PixelBox(halfW, 0, width, usable))
            } else {
                listOf(PixelBox(0, 0, width, halfH), PixelBox(0, halfH, width, usable))
            }
            3 -> if (wide) {
                listOf(
                    PixelBox(0, 0, halfW, usable),
                    PixelBox(halfW, 0, width, halfH),
                    PixelBox(halfW, halfH, width, usable)
                )
            } else {
                listOf(
                    PixelBox(0, 0, width, halfH),
                    PixelBox(0, halfH, halfW, usable),
                    PixelBox(halfW, halfH, width, usable)
                )
            }
            else -> listOf(
                PixelBox(0, 0, halfW, halfH), PixelBox(halfW, 0, width, halfH),
                PixelBox(0, halfH, halfW, usable), PixelBox(halfW, halfH, width, usable)
            )
        }
        val half = gap.coerceAtLeast(0) / 2
        return raw.map { PixelBox(it.left + half, it.top + bar + half, it.right - half, it.bottom - half) }
    }

    /**
     * Thứ tự ô mới khi danh sách cửa sổ đang hiện [visible] (trên cùng đứng trước) thay đổi. Cửa sổ còn mở giữ nguyên
     * chỗ; cửa sổ mới vào ô trống, hết ô thì thay cửa sổ nằm dưới cùng.
     */
    fun assign(current: List<Int>, visible: List<Int>, count: Int): List<Int> {
        val slots = current.filter { it in visible }.take(count).toMutableList()
        // Xét từ dưới lên để cửa sổ vừa mở được chọn sau cùng, nên không bị cửa sổ cũ đẩy ra.
        for (id in visible.filterNot { it in slots }.take(count).asReversed()) {
            if (slots.size < count) {
                slots.add(id)
            } else {
                val oldest = slots.maxBy { visible.indexOf(it) }
                if (visible.indexOf(oldest) > visible.indexOf(id)) slots[slots.indexOf(oldest)] = id
            }
        }
        return slots
    }
}
