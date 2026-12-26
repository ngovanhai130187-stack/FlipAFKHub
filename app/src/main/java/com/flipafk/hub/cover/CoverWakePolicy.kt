package com.flipafk.hub.cover

/**
 * Màn ngoài vừa sáng lại mà không đọc được ứng dụng trên cùng: có đưa Pixdesk lên hay không.
 * Giống điện thoại: tắt màn lúc đang dùng ứng dụng nào thì bật lại vẫn ở ứng dụng đó, dù đã bao lâu.
 */
internal object CoverWakePolicy {
    /** Vừa dùng màn trong xong thì lần nhớ cũ chỉ còn đáng tin trong chừng này. */
    private const val STALE_AFTER_MS = 180_000L

    /**
     * @param userAppOnCover câu trả lời của hệ thống; `null` khi chưa có bộ điều khiển để hỏi.
     * @param lastUserApp ứng dụng mở gần nhất trên màn ngoài mà người dùng chưa rời về trang chính.
     * @param unfoldedAt lần gần nhất chuyển sang dùng màn trong.
     */
    fun keepUserApp(userAppOnCover: Boolean?, lastUserApp: String?, lastSeenAt: Long, unfoldedAt: Long, now: Long): Boolean {
        if (userAppOnCover != null) return userAppOnCover
        if (lastUserApp.isNullOrBlank()) return false
        return unfoldedAt <= lastSeenAt || now - lastSeenAt < STALE_AFTER_MS
    }

    private val focusLine = Regex("""m(?:CurrentFocus|FocusedApp)=.*?([a-zA-Z0-9_]+\.[a-zA-Z0-9_.]+)/""")

    /**
     * Đọc `dumpsys window displays`: `true` khi ứng dụng người dùng đang nhận thao tác trên [displayId],
     * `false` khi đó là Pixdesk hoặc trang chính của One UI, `null` khi không đọc được.
     */
    fun focusedOnUserApp(dump: String, displayId: Int, ownPackage: String): Boolean? {
        var inDisplay = false
        for (line in dump.lineSequence()) {
            if (line.contains("mDisplayId=")) {
                inDisplay = Regex("""mDisplayId=(\d+)""").find(line)?.groupValues?.get(1) == displayId.toString()
                continue
            }
            if (!inDisplay) continue
            val pkg = focusLine.find(line)?.groupValues?.get(1) ?: continue
            if (pkg.contains("systemui")) continue
            return pkg != ownPackage && !pkg.contains("launcher")
        }
        return null
    }
}
