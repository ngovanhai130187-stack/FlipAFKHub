package vn.chrelay.dexbpersonal2.core.ipc

/**
 * Hướng của màn rời (0 / 90 / 180 / 270 độ).
 *
 * Android bỏ qua cảm biến và khóa xoay của điện thoại trên màn hình phụ: hướng của màn hình phụ chỉ theo
 * `user rotation` riêng của nó. Lớp này đặt giá trị đó bằng `wm user-rotation -d <id>` rồi đọc lại để chắc chắn
 * màn rời đã xoay thật. Không đụng tới hướng của điện thoại.
 */
class OutputRotation(
    private val runShell: (Array<String>) -> String,
    private val rotationOf: (displayId: Int) -> Int?,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) }
) {
    private var requestedDisplayId = -1
    private var requestedDegrees = 0
    private var changedDisplayId = -1

    /** Đặt hướng và xác minh. Ném lỗi (đã trả về hướng gốc) nếu One UI không áp dụng. */
    fun apply(displayId: Int, degrees: Int) {
        require(displayId > 0) { "Chỉ xoay được màn rời." }
        require(degrees in SUPPORTED_DEGREES) { "Góc xoay không hợp lệ: $degrees" }
        requestedDisplayId = displayId
        requestedDegrees = degrees
        val target = degrees / 90
        if (degrees != 0) changedDisplayId = displayId
        if (rotationOf(displayId) == target) return
        if (degrees == 0) {
            reset(displayId)
        } else {
            lock(displayId, target)
        }
        if (awaitRotation(displayId, target)) return
        if (degrees != 0) restore()
        throw IllegalStateException("One UI không cho xoay màn rời #$displayId sang $degrees°.")
    }

    /** Áp dụng lại hướng đã yêu cầu cho màn này, ví dụ khi phiên desktop mở lại bằng cách khác. */
    fun reapply(displayId: Int) {
        if (displayId == requestedDisplayId && requestedDegrees != 0) apply(displayId, requestedDegrees)
    }

    /** Trả màn rời về hướng gốc khi hết phiên. Không làm gì nếu app chưa từng xoay màn đó. */
    fun restore() {
        val id = changedDisplayId
        if (id <= 0) return
        changedDisplayId = -1
        runCatching { reset(id) }
    }

    private fun reset(displayId: Int) {
        lock(displayId, 0)
        runShell(arrayOf(WM, "user-rotation", "-d", displayId.toString(), "free"))
    }

    private fun lock(displayId: Int, rotation: Int) {
        runShell(arrayOf(WM, "user-rotation", "-d", displayId.toString(), "lock", rotation.toString()))
    }

    private fun awaitRotation(displayId: Int, target: Int): Boolean {
        repeat(VERIFY_ATTEMPTS) {
            if (rotationOf(displayId) == target) return true
            sleep(VERIFY_INTERVAL_MS)
        }
        return rotationOf(displayId) == target
    }

    private companion object {
        const val WM = "/system/bin/wm"
        const val VERIFY_ATTEMPTS = 15
        const val VERIFY_INTERVAL_MS = 100L
        val SUPPORTED_DEGREES = setOf(0, 90, 180, 270)
    }
}
