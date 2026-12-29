package vn.chrelay.dexbpersonal2.core.ipc

/**
 * Theo dõi một màn của Pixdesk vừa được mở có thật sự nằm trên desktop không.
 * One UI đôi khi đặt nó lên điện thoại, hoặc cho hiện trên desktop rồi đưa đi ngay.
 */
class LandingWatch(
    private val steadyMs: Long = 400L,
    private val strayMs: Long = 300L,
    private val maxPulls: Int = 3
) {
    enum class Step { WAIT, PULL, LANDED }

    private var landedAtMs = -1L
    private var strayAtMs = -1L
    var pulls = 0
        private set

    fun onSeen(nowMs: Long, onDesktop: Boolean, elsewhere: Boolean): Step {
        if (onDesktop) {
            strayAtMs = -1L
            if (landedAtMs < 0) landedAtMs = nowMs
            return if (nowMs - landedAtMs >= steadyMs) Step.LANDED else Step.WAIT
        }
        landedAtMs = -1L
        if (!elsewhere) {
            strayAtMs = -1L
            return Step.WAIT
        }
        if (strayAtMs < 0) strayAtMs = nowMs
        if (nowMs - strayAtMs < strayMs || pulls >= maxPulls) return Step.WAIT
        // Mỗi lần kéo cần thời gian để hệ thống chuyển cảnh.
        strayAtMs = nowMs + PULL_PAUSE_MS
        pulls++
        return Step.PULL
    }

    private companion object {
        const val PULL_PAUSE_MS = 500L
    }
}
