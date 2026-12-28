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

    /** Bao lâu không dùng thì nghỉ: theo [phoneTimeoutMs] của điện thoại, theo số phút đã chọn, hoặc `null` là không bao giờ. */
    fun limitMs(minutes: Int, phoneTimeoutMs: Long?): Long? = when {
        minutes > 0 -> minutes * 60_000L
        minutes < 0 -> (phoneTimeoutMs?.takeIf { it > 0 } ?: DEFAULT_LIMIT_MS).coerceAtLeast(MIN_LIMIT_MS)
        else -> null
    }

    /** Không biết lần dùng cuối, đang phát tiếng hoặc có ứng dụng giữ màn sáng thì không nghỉ. */
    fun shouldRest(idleMs: Long?, limitMs: Long?, playing: Boolean, held: Boolean): Boolean =
        limitMs != null && idleMs != null && !playing && !held && idleMs >= limitMs

    /** Không đọc được cài đặt của máy. */
    private const val DEFAULT_LIMIT_MS = 5 * 60_000L
    private const val MIN_LIMIT_MS = 15_000L
}
