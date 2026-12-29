package vn.chrelay.dexbpersonal2.core.ipc

/**
 * Khổ và mật độ của ứng dụng trên desktop. Desktop vẽ ở mật độ thấp nên YouTube, Facebook, TikTok... hiện bản máy tính bảng
 * với chữ rất nhỏ. Lớp này cho chúng cửa sổ dọc như điện thoại, và phóng nút, chữ lên như trên TV khi phủ màn hình.
 * Không đụng tới Android nên test được.
 */
object AppLook {
    /** Mạng xã hội và xem phim theo kiểu điện thoại, ứng dụng khác giữ kiểu máy tính. */
    const val AUTO = 0
    /** Mọi ứng dụng theo kiểu điện thoại. */
    const val PHONE = 1
    /** Không đổi gì. */
    const val DESKTOP = 2

    /** Bề rộng điện thoại thường gặp, tính bằng dp. */
    private const val PHONE_WIDTH_DP = 400
    private const val TV_PERCENT = 150
    private const val WINDOW_PERCENT = 125
    private const val MAX_PERCENT = 220

    private val feedApps = setOf(
        "com.google.android.youtube", "com.google.android.apps.youtube.music", "com.facebook.katana", "com.facebook.lite",
        "com.facebook.orca", "com.instagram.android", "com.instagram.barcelona", "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill", "com.zing.zalo", "com.twitter.android", "com.pinterest", "com.shopee.vn"
    )

    /** Ứng dụng nhắn tin, gọi, nghe nhạc không nằm ở đây: đóng chúng có thể làm rớt cuộc gọi hoặc tắt nhạc. */
    private val restartable = setOf(
        "com.google.android.youtube", "com.facebook.katana", "com.facebook.lite", "com.instagram.android", "com.instagram.barcelona",
        "com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.twitter.android", "com.pinterest"
    )

    /** Được tự mở lại khi mang từ điện thoại sang, để cỡ chữ không còn theo điện thoại. */
    fun restartsFromPhone(packageName: String): Boolean = packageName in restartable

    fun isFeedApp(packageName: String): Boolean = packageName in feedApps

    fun applies(mode: Int, feedApp: Boolean): Boolean = mode == PHONE || mode == AUTO && feedApp

    /** Cửa sổ dọc cao gần hết màn; [index] cho các cửa sổ nằm cạnh nhau thay vì chồng lên nhau. */
    fun phoneBox(work: PixelBox, index: Int): PixelBox {
        val h = work.height * 94 / 100
        val w = (h * 10 / 19).coerceAtMost(work.width)
        val center = work.left + (work.width - w) / 2
        val step = w + work.width / 60
        val x = center + when (index.mod(3)) { 1 -> step; 2 -> -step; else -> 0 }
        return DesktopTiling.fit(PixelBox(x, work.top + (work.height - h) / 2, x + w, work.top + (work.height - h) / 2 + h), work)
    }

    /** Mật độ cho ứng dụng nằm trong khung [box] trên desktop có mật độ [base]. */
    fun density(box: PixelBox, base: Int, fillsScreen: Boolean): Int {
        if (box.isEmpty || base <= 0) return base
        val wanted = when {
            fillsScreen -> base * TV_PERCENT / 100
            box.width * 10 < box.height * 8 -> box.width * 160 / PHONE_WIDTH_DP
            else -> base * WINDOW_PERCENT / 100
        }
        return wanted.coerceIn(base, base * MAX_PERCENT / 100)
    }

    /** Đổi mật độ làm ứng dụng vẽ lại, nên chênh ít thì để yên. */
    fun worthChanging(now: Int, wanted: Int): Boolean = wanted > 0 && kotlin.math.abs(now - wanted) * 100 > wanted * 8
}
