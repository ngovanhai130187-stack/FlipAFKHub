package vn.chrelay.dexbpersonal2.core.ipc

import org.json.JSONObject

/** Các mục trong phần cài đặt DeX mà bộ điều khiển UID 2000 phải tự áp dụng. Đi qua IPC dưới dạng JSON. */
data class DesktopSessionOptions(
    /** App mới mở luôn thành cửa sổ; tắt thì giữ nguyên chế độ của app. */
    val floatingWindows: Boolean = true,
    val autoHideTaskbar: Boolean = false,
    val highRefresh: Boolean = true,
    /** Tỷ lệ rộng/cao của desktop, 0 là theo màn rời. */
    val aspect: Float = 0f,
    /** Số dòng của desktop, 0 là tự chọn. */
    val lines: Int = 0,
    /** Phần trăm phóng chữ và nút khi mật độ để tự động. */
    val uiScalePercent: Int = 100,
    val cursorStyle: Int = 0,
    /** Mức pin bắt đầu cấp điện thẳng, 0 là không dùng. */
    val directPowerLevel: Int = 0,
    /** Màn ngoài đang làm bàn di chuột: chỉ tắt màn trong. */
    val keepCoverOn: Boolean = false,
    /** Số phút không dùng thì cho máy nghỉ, 0 là không bao giờ, [REST_LIKE_PHONE] là theo cài đặt điện thoại. */
    val restMinutes: Int = 0,
    /** Khổ ứng dụng trên desktop, xem [AppLook]. */
    val appLook: Int = AppLook.AUTO,
    /** Cỡ con trỏ của chuột rời, 1 là cỡ gốc. */
    val cursorScale: Float = 1f
) {
    fun encode(): String = JSONObject()
        .put("floating", floatingWindows)
        .put("hideTaskbar", autoHideTaskbar)
        .put("highRefresh", highRefresh)
        .put("aspect", aspect.toDouble())
        .put("lines", lines)
        .put("uiScale", uiScalePercent)
        .put("cursor", cursorStyle)
        .put("directPower", directPowerLevel)
        .put("keepCover", keepCoverOn)
        .put("rest", restMinutes)
        .put("look", appLook)
        .put("cursorScale", cursorScale.toDouble())
        .toString()

    companion object {
        const val REST_LIKE_PHONE = -1

        fun decode(text: String): DesktopSessionOptions {
            val o = runCatching { JSONObject(text) }.getOrNull() ?: return DesktopSessionOptions()
            val d = DesktopSessionOptions()
            return DesktopSessionOptions(
                floatingWindows = o.optBoolean("floating", d.floatingWindows),
                autoHideTaskbar = o.optBoolean("hideTaskbar", d.autoHideTaskbar),
                highRefresh = o.optBoolean("highRefresh", d.highRefresh),
                aspect = o.optDouble("aspect", 0.0).toFloat().takeIf { it in 0.4f..4f } ?: 0f,
                lines = o.optInt("lines", 0).takeIf { it in 480..2160 } ?: 0,
                uiScalePercent = o.optInt("uiScale", 100).coerceIn(70, 150),
                cursorStyle = o.optInt("cursor", 0),
                directPowerLevel = o.optInt("directPower", 0).takeIf { it in 20..100 } ?: 0,
                keepCoverOn = o.optBoolean("keepCover", false),
                restMinutes = o.optInt("rest", 0).coerceIn(REST_LIKE_PHONE, 240),
                appLook = o.optInt("look", d.appLook).takeIf { it in AppLook.AUTO..AppLook.DESKTOP } ?: d.appLook,
                cursorScale = o.optDouble("cursorScale", 1.0).toFloat().takeIf { it in 0.5f..3f } ?: 1f
            )
        }
    }
}

/** Khổ desktop lớn nhất nằm trọn trong màn [width]×[height] với tỷ lệ [aspect] (0 = giữ nguyên) và tối đa [maxLines] dòng. */
internal fun DesktopDumps.chosenSize(width: Int, height: Int, aspect: Float, maxLines: Int): DesktopSize {
    if (aspect <= 0f || width <= 0 || height <= 0) return desktopSize(width, height, maxLines)
    // Màn dọc thì tỷ lệ cũng xoay theo.
    val wanted = if (width >= height) aspect else 1f / aspect
    val (w, h) = if (width.toFloat() / height > wanted) (height * wanted).toInt() to height else width to (width / wanted).toInt()
    return desktopSize(w, h, maxLines)
}

/** Kết quả `dumpsys battery` cần cho cấp điện thẳng. */
internal data class PowerReading(val level: Int, val plugged: Boolean) {
    companion object {
        fun parse(dump: String): PowerReading? {
            val lines = dump.lines().map { it.trim() }
            val level = lines.firstOrNull { it.startsWith("level:") }?.substringAfter(':')?.trim()?.toIntOrNull() ?: return null
            return PowerReading(level, lines.any { it.endsWith("powered: true") })
        }
    }
}

/** Bật từ [threshold] %, chỉ tắt khi tụt quá 3 % để không bật tắt liên tục quanh ngưỡng. */
internal fun wantsDirectPower(reading: PowerReading?, threshold: Int, active: Boolean): Boolean {
    if (reading == null || threshold <= 0 || !reading.plugged) return false
    return reading.level >= if (active) threshold - 3 else threshold
}
