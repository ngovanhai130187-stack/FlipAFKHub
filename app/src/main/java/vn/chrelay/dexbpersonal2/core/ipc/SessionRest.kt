package vn.chrelay.dexbpersonal2.core.ipc

/** Khi nào thì cho cả máy nghỉ dù DeX còn mở. Không đụng tới Android nên test được. */
internal object SessionRest {

    private val ACTIVITY = Regex("""[lL]astUserActivityTime[^\n=]*=\s*-?\d+ \((?:(\d+) ms ago|now|in \d+ ms)\)""")

    /** Số mili giây từ lần chạm, gõ phím hoặc di chuột gần nhất trong `dumpsys power`; `null` khi không đọc được. */
    fun idleMs(powerDump: String): Long? =
        ACTIVITY.findAll(powerDump).map { it.groupValues[1].toLongOrNull() ?: 0L }.minOrNull()

    /** Không biết lần dùng cuối, đang phát tiếng hoặc đang lái xe thì không nghỉ. */
    fun shouldRest(idleMs: Long?, afterMinutes: Int, playing: Boolean, driving: Boolean): Boolean =
        afterMinutes > 0 && idleMs != null && !playing && !driving && idleMs >= afterMinutes * 60_000L
}
