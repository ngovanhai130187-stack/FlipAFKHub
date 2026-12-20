package com.flipafk.hub.model

import androidx.compose.runtime.Immutable

enum class DockPinMode(val id: String, val label: String) {
    AUTO("auto", "Tự động"),
    ALWAYS("always", "Luôn ghim"),
    HIDDEN("hidden", "Ẩn");

    fun next(): DockPinMode = when (this) {
        AUTO -> ALWAYS
        ALWAYS -> HIDDEN
        HIDDEN -> AUTO
    }

    companion object {
        fun fromId(id: String?): DockPinMode =
            entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class PointerSizePreset(val id: String, val label: String, val scale: Float) {
    SMALL("small", "Nhỏ", 0.8f),
    MEDIUM("medium", "Vừa", 1.0f),
    LARGE("large", "Lớn", 1.3f);

    fun next(): PointerSizePreset = when (this) {
        SMALL -> MEDIUM
        MEDIUM -> LARGE
        LARGE -> SMALL
    }

    companion object {
        fun fromId(id: String?): PointerSizePreset =
            entries.firstOrNull { it.id == id } ?: MEDIUM
    }
}

enum class SplitLayoutPreset(val id: String, val label: String) {
    TWO("2", "2 cửa sổ"),
    THREE("3", "3 cửa sổ"),
    FOUR("4", "4 cửa sổ"),
    SIX("6", "6 cửa sổ");

    fun next(): SplitLayoutPreset = when (this) {
        TWO -> THREE
        THREE -> FOUR
        FOUR -> SIX
        SIX -> TWO
    }

    companion object {
        fun fromId(id: String?): SplitLayoutPreset =
            entries.firstOrNull { it.id == id } ?: TWO
    }
}

enum class PixdeskUiStyle(val id: String, val label: String) {
    APPLLAMA_DARK("appllama_dark", "Appllama Đen"),
    APPLLAMA_LIGHT("appllama_light", "Appllama Sáng"),
    PASTEL_CLASSIC("pastel_classic", "Pastel Cổ điển");

    val isAppllama: Boolean get() = this == APPLLAMA_DARK || this == APPLLAMA_LIGHT
    val isDarkStyle: Boolean get() = this == APPLLAMA_DARK

    fun next(): PixdeskUiStyle = when (this) {
        APPLLAMA_DARK -> APPLLAMA_LIGHT
        APPLLAMA_LIGHT -> PASTEL_CLASSIC
        PASTEL_CLASSIC -> APPLLAMA_DARK
    }

    companion object {
        fun fromId(id: String?): PixdeskUiStyle =
            entries.firstOrNull { it.id == id } ?: APPLLAMA_DARK
    }
}

enum class PixdeskWallpaperPreset(
    val id: String,
    val title: String,
    val topLeftHex: Long,
    val topRightHex: Long,
    val bottomLeftHex: Long,
    val bottomRightHex: Long,
    val isDark: Boolean = false
) {
    APPLLAMA_OBSIDIAN("appllama_obsidian", "Obsidian Đen", 0xFF141414, 0xFF1B1918, 0xFF0E0E0F, 0xFF231F1D, true),
    S24_ULTRA_TITANIUM("s24_ultra_titanium", "S24 Ultra Titanium", 0xFF090D18, 0xFF1A2942, 0xFF121826, 0xFF2B3548, true),
    CHAMPAGNE_DUSK("champagne_dusk", "Hoàng Hôn Champagne", 0xFF1B1410, 0xFF3E2C1E, 0xFF141114, 0xFF5C422A, true),
    MIDNIGHT_OCEAN("midnight_ocean", "Đại Dương Đêm", 0xFF0B1628, 0xFF13315C, 0xFF0A1F38, 0xFF1D4E89, true),
    FOREST_EMERALD("forest_emerald", "Rừng Ngọc Lục Bảo", 0xFF0B1E1A, 0xFF14453D, 0xFF071713, 0xFF1E5F51, true),
    ONE_UI_9_AURORA("aurora_dark", "Aurora Đêm Tím", 0xFF0A1024, 0xFF1E2B6B, 0xFF0A2A3B, 0xFF312E81, true),
    AMOLED_PURE("amoled_black", "AMOLED Đen Tuyền", 0xFF000000, 0xFF070A10, 0xFF000000, 0xFF0E1117, true),
    APPLLAMA_LIGHT("appllama_light", "Trắng Tối Giản", 0xFFFFFFFF, 0xFFFAFAFA, 0xFFF5F1EB, 0xFFEDE6DC, false),
    WARM_LINEN("warm_linen", "Kem Ấm Champagne", 0xFFFAF3EA, 0xFFF3E4D2, 0xFFEEDCC8, 0xFFF9EFE4, false),
    PASTEL_SKY_CREAM("pastel_sky", "Pastel Xanh Kem", 0xFFF4F7FE, 0xFFB8E6FE, 0xFFFFEAB5, 0xFFDADFFF, false),
    MINT_SUNSHINE("mint_sun", "Bạc Hà & Nắng", 0xFFE6FFF4, 0xFFC4F1FF, 0xFFFFF3C4, 0xFFE9D8FD, false),
    SAKURA_ROSE("sakura", "Hồng Phấn Sakura", 0xFFFFE4EC, 0xFFE0E7FF, 0xFFFFF1D6, 0xFFFBCFE8, false);

    companion object {
        fun fromId(id: String?): PixdeskWallpaperPreset =
            entries.firstOrNull { it.id == id } ?: APPLLAMA_OBSIDIAN
    }
}

@Immutable
data class AppFolder(
    val id: String,
    val name: String,
    val packageNames: List<String>
)

@Immutable
data class PixdeskSettings(
    // Cài đặt giao diện & tuỳ chỉnh (Ảnh 2 cũ)
    val pixdeskEnabled: Boolean = true,
    val uiScalePercent: Int = 85,
    val coverUiScalePercent: Int = 85,               // Cỡ giao diện riêng cho màn hình ngoài Flex Window (65%–125%)
    val coverLayoutMode: String = "fit_full",        // Tỷ lệ khung hình màn ngoài: fit_full / safe_4_3 / natural
    val coverGridColumns: Int = 4,                   // Số cột ứng dụng trên màn hình ngoài (3 / 4 / 5 cột)
    val iconScalePercent: Int = 100,                 // Tùy chỉnh tăng/giảm kích thước icon trong suốt (50%–160%)
    val transparentIconsEnabled: Boolean = true,     // Chế độ icon trong suốt (bỏ nền trắng, chỉ hiện icon app)
    val keyboardHeightPercent: Int = 34,             // Kích cỡ bàn phím nổi & DeX (20%–55%)
    val keyboardVietnameseTelex: Boolean = true,     // Ngôn ngữ bàn phím: true = Tiếng Việt (Telex), false = English
    val taskScalePercent: Int = 100,                 // Kích cỡ thanh tác vụ, điều hướng & thẻ đa nhiệm (70%–140%)
    val touchSensitivity: Float = 1.35f,             // Độ nhạy chạm & con trỏ bàn di chuột (0.6x–3.0x)
    val showNotificationBadge: Boolean = true,
    val dockPinMode: DockPinMode = DockPinMode.AUTO,
    val uiStyle: PixdeskUiStyle = PixdeskUiStyle.APPLLAMA_DARK,
    val wallpaperPreset: PixdeskWallpaperPreset = PixdeskWallpaperPreset.APPLLAMA_OBSIDIAN,
    val customWallpaperUri: String? = null,
    val hiddenPackages: Set<String> = emptySet(),
    val coverAllowedPackages: Set<String> = emptySet(), // Danh sách app chạy trên màn ngoài
    val folders: List<AppFolder> = emptyList(),

    // Cài đặt Màn trong & Màn ngoài nâng cao (Ảnh 1-5 mới)
    val innerTouchLocked: Boolean = false,           // Khoá cảm ứng màn trong (độc lập với AFK!)
    val virtualInnerEnabled: Boolean = false,        // Màn trong ảo
    val autoMoveToCoverEnabled: Boolean = true,      // Tự chuyển ra màn ngoài
    val advancedCoverLauncher: Boolean = true,       // Màn ngoài nâng cao (thanh mép trái)
    val replaceSamsungCoverHome: Boolean = true,     // Mặc định BẬT: thay thế Good Lock & tự khởi chạy Pixdesk khi gập Z Flip 5!
    val virtualNavBarEnabled: Boolean = false,       // Thanh điều hướng ảo
    val virtualNavBarCoverOnly: Boolean = false,     // false = hiện ngay trên màn đang dùng (cả màn trong & màn ngoài Flex!)
    val doubleTapToSleepEnabled: Boolean = true,     // Nhấp 2 lần vào màn hình để tắt/khoá màn hình
    val coverAutoRotateEnabled: Boolean = true,      // Tự xoay màn hình ngoài Flex Window theo cảm biến
    val coverRotationDegrees: Int = 0,               // Góc xoay thủ công màn ngoài (0, 90, 180, 270)

    // Cài đặt Desktop / DeX & Chuột (Ảnh 1, 2, 4, 5 mới)
    val autoStartDesktopOnPlug: Boolean = true,      // Tự bật khi cắm màn hình
    val floatingWindowsEnabled: Boolean = true,      // Cửa sổ nổi
    val turnOffPhoneScreenOnDex: Boolean = true,     // Tắt màn điện thoại sau 5s khi dùng desktop -> chuyển bàn di chuột
    val coverAsTouchpadOnDex: Boolean = true,        // Màn ngoài làm bàn di chuột khi kết nối DeX
    val wifiCastEnabled: Boolean = false,            // Phát desktop qua Wi-Fi
    val wirelessPinCode: String = "597 822",         // Mã kết nối 6 số
    val desktopDpi: Int = 248,                       // DPI trên Desktop
    val pointerSize: PointerSizePreset = PointerSizePreset.MEDIUM,
    val splitLayout: SplitLayoutPreset = SplitLayoutPreset.TWO,
    val boost120Hz: Boolean = true,                  // Ép xung 120 Hz khi màn rời hỗ trợ
    val desktopLandscape: Boolean = true,            // Hướng màn hình Ngang / Dọc
    val autoFitDesktopScreen: Boolean = true         // Tự động vừa màn hình
)

@Immutable
data class PixdeskNotificationItem(
    val key: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val postedAtMillis: Long,
    val actionLabel: String? = null,
    val isSystemFallback: Boolean = false
)

@Immutable
data class MediaPlaybackSnapshot(
    val title: String = "Không có nhạc đang phát",
    val artist: String = "Điện thoại",
    val outputLabel: String = "Điện thoại",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L
)

@Immutable
data class WindowSessionCard(
    val packageName: String,
    val label: String,
    val locationLabel: String
)
