package vn.chrelay.dexbpersonal2.core.ipc

/** Đọc `/proc/<pid>/stat` để biết tiến trình đã chạy bao lâu. */
internal object ProcessAge {
    /** Android luôn đếm 100 nhịp mỗi giây trong tệp này. */
    private const val MS_PER_TICK = 10L

    fun fromStat(stat: String, nowMs: Long): Long? {
        // Tên tiến trình nằm trong ngoặc và có thể chứa dấu cách; thời điểm chạy là trường 22, tức thứ 20 sau dấu ngoặc.
        val ticks = stat.substringAfterLast(')', "").trim().split(' ').getOrNull(19)?.toLongOrNull() ?: return null
        return (nowMs - ticks * MS_PER_TICK).coerceAtLeast(0L)
    }
}
