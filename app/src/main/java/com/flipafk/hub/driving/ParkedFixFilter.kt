package com.flipafk.hub.driving

/**
 * Xe đỗ yên mà GPS vẫn nhảy vài mét mỗi giây. Mỗi lần nhảy là một lần vẽ lại cả cảnh đường và tính lại biển báo,
 * nên bỏ qua cho tới khi xe thật sự rời chỗ. Vẫn cho qua mỗi [refreshMs] để dữ liệu quanh xe không bị cũ.
 */
class ParkedFixFilter(private val refreshMs: Long = 60_000L) {
    private var lat = 0.0
    private var lon = 0.0
    private var acceptedAtMs = -1L

    /** Lần sau nhận ngay, ví dụ vừa chạy thử xong nên vị trí đang hiện không phải vị trí thật. */
    fun reset() {
        acceptedAtMs = -1L
    }

    fun accepts(nowMs: Long, nextLat: Double, nextLon: Double, speedKmh: Int, accuracyMeters: Float): Boolean {
        val noise = accuracyMeters.coerceIn(MIN_MOVE_M, MAX_MOVE_M)
        val same = acceptedAtMs >= 0 && speedKmh < CRAWL_KMH && nowMs - acceptedAtMs < refreshMs &&
            VietnamTrafficRadarEngine.haversineMeters(lat, lon, nextLat, nextLon) < noise
        if (same) return false
        lat = nextLat
        lon = nextLon
        acceptedAtMs = nowMs
        return true
    }

    private companion object {
        const val CRAWL_KMH = 3
        const val MIN_MOVE_M = 8f
        const val MAX_MOVE_M = 25f
    }
}
