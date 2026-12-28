package com.flipafk.hub.driving

/**
 * Xe có đang chạy hay không. GPS trong nhà hay nhảy vọt tốc độ một hai giây, nên chỉ đổi khi tốc độ giữ nguyên vài giây;
 * nếu không các bảng của màn lái xe vừa mở đã tự đóng.
 */
class MotionGate(private val startKmh: Int, private val stopKmh: Int = startKmh / 2) {
    var moving = false
        private set
    private var changedSinceMs = -1L

    fun onTick(nowMs: Long, speedKmh: Int): Boolean {
        val differs = if (moving) speedKmh < stopKmh else speedKmh >= startKmh
        if (!differs) {
            changedSinceMs = -1L
            return moving
        }
        if (changedSinceMs < 0) changedSinceMs = nowMs
        if (nowMs - changedSinceMs >= HOLD_MS) {
            moving = !moving
            changedSinceMs = -1L
        }
        return moving
    }

    private companion object {
        const val HOLD_MS = 4_000L
    }
}
