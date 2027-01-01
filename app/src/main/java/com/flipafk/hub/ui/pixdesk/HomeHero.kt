package com.flipafk.hub.ui.pixdesk

enum class HeroAction { PAIR, RECONNECT, CAST, OPEN_DEX, CONTROL }

/** Việc quan trọng nhất lúc này. [stage] là số bước đã xong trong ba bước: ghép đôi, nối màn hình, mở DeX. */
data class HomeHero(
    val title: String,
    val detail: String,
    val stage: Int,
    val action: HeroAction,
    val actionLabel: String,
    val canStopDex: Boolean = false
)

/** DeX, nút nhanh và màn ngoài đều cần bộ điều khiển, nên mất kết nối luôn được báo trước mọi thứ khác. */
fun homeHero(
    connected: Boolean,
    paired: Boolean,
    needsRepair: Boolean,
    displayName: String?,
    dexRunning: Boolean,
    settling: Boolean = false
): HomeHero = when {
    !connected && settling -> HomeHero("Đang kết nối", "Chờ vài giây để Pixdesk nối lại với điện thoại.", 0, HeroAction.RECONNECT, "Đang kết nối")
    !connected && needsRepair -> HomeHero(
        "Cần ghép đôi lại",
        "Điện thoại đã quên Pixdesk. DeX và các nút nhanh chạy lại ngay sau khi ghép.",
        0, HeroAction.PAIR, "Ghép đôi lại"
    )
    !connected && !paired -> HomeHero(
        "Ghép đôi để bắt đầu",
        "Làm một lần, khoảng một phút, không cần máy tính.",
        0, HeroAction.PAIR, "Ghép đôi"
    )
    !connected -> HomeHero(
        "Đang mất kết nối",
        "Kiểm tra Wi-Fi của điện thoại rồi nối lại.",
        0, HeroAction.RECONNECT, "Kết nối lại"
    )
    dexRunning -> HomeHero(
        "DeX đang chạy",
        displayName ?: "Màn hình rời",
        3, HeroAction.CONTROL, "Điều khiển", canStopDex = true
    )
    displayName != null -> HomeHero("Đã nối $displayName", "Mở DeX để dùng ứng dụng trên màn hình lớn.", 2, HeroAction.OPEN_DEX, "Mở DeX")
    else -> HomeHero("Sẵn sàng", "Cắm cáp hoặc chiếu lên TV để dùng DeX.", 1, HeroAction.CAST, "Nối màn hình")
}
