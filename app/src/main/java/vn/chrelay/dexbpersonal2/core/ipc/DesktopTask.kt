package vn.chrelay.dexbpersonal2.core.ipc

/** Việc làm được với một ứng dụng đang mở trên desktop. Mã số đi qua IPC nên không đổi. */
enum class DesktopTaskAction(val code: Int) {
    FOCUS(1),
    MINIMIZE(2),
    MAXIMIZE(3),
    WINDOW(4),
    CLOSE(5),
    /** Hai việc này áp dụng cho cả desktop, không cần mã task. */
    SHOW_DESKTOP(6),
    CLOSE_ALL(7),
    /** Đóng hẳn rồi mở lại trên desktop, cho ứng dụng còn giữ cỡ chữ của điện thoại. */
    RESTART(8),
    /** Cửa sổ dọc như điện thoại, và phủ màn với nút, chữ lớn như trên TV. */
    PHONE_LOOK(9),
    TV_LOOK(10);

    companion object {
        fun fromCode(code: Int): DesktopTaskAction? = entries.firstOrNull { it.code == code }
    }
}

/** Một ứng dụng đang mở trên desktop, đứng đầu danh sách là ứng dụng trên cùng. */
data class DesktopTask(
    val taskId: Int,
    val packageName: String,
    val visible: Boolean,
    val focused: Boolean,
    val fullscreen: Boolean,
    /** Khung cửa sổ trên desktop; rỗng khi bộ điều khiển không đọc được. */
    val bounds: PixelBox = PixelBox(0, 0, 0, 0),
    /** Tên lớp của màn đang mở; rỗng khi bộ điều khiển bản cũ không gửi. */
    val activity: String = ""
) {
    companion object {
        /** Thay cho mã task: ứng dụng trên cùng của desktop. */
        const val TOP = -1

        fun encode(tasks: List<DesktopTask>): String = tasks.joinToString("\n") {
            "${it.taskId} ${it.packageName} ${flag(it.visible)} ${flag(it.focused)} ${flag(it.fullscreen)} " +
                "${it.bounds.left} ${it.bounds.top} ${it.bounds.right} ${it.bounds.bottom} ${it.activity}".trimEnd()
        }

        fun decode(text: String): List<DesktopTask> = text.lineSequence().mapNotNull { line ->
            val parts = line.trim().split(' ')
            val id = parts.firstOrNull()?.toIntOrNull()
            if (id == null || parts.size < 5) {
                null
            } else {
                val box = parts.drop(5).take(4).mapNotNull { it.toIntOrNull() }
                DesktopTask(
                    id, parts[1], parts[2] == "1", parts[3] == "1", parts[4] == "1",
                    if (box.size == 4) PixelBox(box[0], box[1], box[2], box[3]) else PixelBox(0, 0, 0, 0),
                    parts.getOrNull(9).orEmpty()
                )
            }
        }.toList()

        private fun flag(value: Boolean) = if (value) 1 else 0
    }
}
