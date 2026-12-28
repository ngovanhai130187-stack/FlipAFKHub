package vn.chrelay.dexbpersonal2.core.ipc

/** Khi nào thì cho cả máy nghỉ dù DeX còn mở. Không đụng tới Android nên test được. */
internal object SessionRest {

    private val ACTIVITY = Regex("""[lL]astUserActivityTime[^\n=]*=\s*-?\d+ \((?:(\d+) ms ago|now|in \d+ ms)\)""")

    /** Số mili giây từ lần chạm, gõ phím hoặc di chuột gần nhất trong `dumpsys power`; `null` khi không đọc được. */
    fun idleMs(powerDump: String): Long? =
        ACTIVITY.findAll(powerDump).map { it.groupValues[1].toLongOrNull() ?: 0L }.minOrNull()

    private val SCREEN_LOCK = Regex("""(?:SCREEN_BRIGHT|SCREEN_DIM|FULL)_WAKE_LOCK\s+'([^']*)'(.*)""")

    /** Có ứng dụng đang xin giữ màn hình sáng (phim, dẫn đường, cuộc gọi video), không tính chính [ownTag]. */
    fun screenHeldByApp(powerDump: String, ownTag: String): Boolean =
        SCREEN_LOCK.findAll(powerDump).any { it.groupValues[1] != ownTag && "DISABLED" !in it.groupValues[2] }

    /** Bao lâu không dùng thì nghỉ theo số phút đã chọn; `null` là không tự cho nghỉ. */
    fun limitMs(minutes: Int): Long? = if (minutes > 0) minutes * 60_000L else null

    /** Uid của các ứng dụng đang xin giữ màn hình sáng. */
    fun screenHolderUids(powerDump: String): Set<Int> = SCREEN_LOCK.findAll(powerDump)
        .filter { "DISABLED" !in it.groupValues[2] }
        .mapNotNull { lock ->
            // Cửa sổ của ứng dụng do hệ thống giữ hộ, ứng dụng thật nằm trong WorkSource.
            val detail = lock.groupValues[2]
            (WORK_SOURCE.find(detail) ?: OWNER.find(detail))?.groupValues?.get(1)?.toIntOrNull()
        }.toSet()

    private val WORK_SOURCE = Regex("""WorkSource\{(\d+)""")
    private val OWNER = Regex("""uid=(\d+)""")

    /** Không biết lần dùng cuối, đang phát tiếng hoặc có ứng dụng giữ màn sáng thì không nghỉ. */
    fun shouldRest(idleMs: Long?, limitMs: Long?, playing: Boolean, held: Boolean): Boolean =
        limitMs != null && idleMs != null && !playing && !held && idleMs >= limitMs
}
