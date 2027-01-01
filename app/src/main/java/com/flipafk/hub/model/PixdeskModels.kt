package com.flipafk.hub.model

import vn.chrelay.dexbpersonal2.core.ipc.AppLook
import vn.chrelay.dexbpersonal2.core.ipc.DesktopSessionOptions
import android.graphics.Bitmap
import androidx.compose.runtime.Immutable

/**
 * Mật độ hiển thị AN TOÀN cho Màn hình ngoài Flex Window (Z Flip 5 — 720×748):
 * - KHÔNG ghi đè `wm size` lệch tỉ lệ vuông (tránh lỗi chia đôi / cắt khung màn hình ngoài One UI).
 * - Giữ DPI >= 256 (nhỏ hơn ngưỡng 2-cột tablet `sw500dp`) giúp TẤT CẢ ứng dụng Ngân hàng & Game
 *   hiển thị toàn khung vừa khít, không bao giờ bị chia màn hình!
 */
enum class CoverAspectPreset(
    val id: String,
    val label: String,
    val shortLabel: String,
    val wmSizeSpec: String?,
    val dpi: Int?,
    val uiScalePct: Int
) {
    AUTO_FIT("auto_fit", "Vừa khít App", "Vừa App", null, 276, 88),
    BANKING_FIT("banking_fit", "Chuẩn Ngân hàng", "Ngân hàng", null, 260, 82),
    GAME_16_9("game_16_9", "Game Gọn Toàn Màn", "Game Gọn", null, 256, 78),
    GAME_4_3("game_4_3", "Game Cỡ Lớn", "Game Lớn", null, 290, 92),
    NATIVE("native", "Gốc One UI", "Gốc", null, null, 88);

    fun next(): CoverAspectPreset {
        val list = entries
        return list[(list.indexOf(this) + 1) % list.size]
    }

    companion object {
        fun fromId(id: String?): CoverAspectPreset =
            entries.firstOrNull { it.id == id } ?: AUTO_FIT
    }
}

/**
 * Danh mục 22 công cụ điều khiển nhanh có thể TÙY CHỈNH THÊM / BỚT trong thanh tác vụ & bảng điều khiển
 * (đồng bộ xuyên suốt Màn trong, Màn ngoài Flex Window và One UI 9 DeX — hoạt động ngầm không chuyển hướng Cài đặt!).
 */
enum class QuickToolId(
    val id: String,
    val label: String,
    val shortLabel: String,
    val defaultInQuickSettings: Boolean,
    val defaultInCover: Boolean,
    val defaultInDex: Boolean
) {
    WIFI("wifi", "Wi-Fi", "Wi-Fi", true, true, true),
    BLUETOOTH("bluetooth", "Bluetooth", "Bluetooth", true, true, true),
    MOBILE_DATA("mobile_data", "Dữ liệu 4G/5G", "Dữ liệu", true, true, true),
    HOTSPOT("hotspot", "Điểm truy cập", "Điểm phát", true, true, true),
    FLASHLIGHT("flashlight", "Đèn pin", "Đèn pin", true, true, true),
    AUTO_ROTATE("auto_rotate", "Tự xoay", "Tự xoay", true, true, false),
    SOUND("sound", "Âm thanh", "Âm thanh", true, true, true),
    DND("dnd", "Không làm phiền", "K.làm phiền", true, true, false),
    DRIVING_MODE("driving_mode", "Hỗ trợ Lái xe", "Lái xe", true, true, false),
    LILY_AI("lily_ai", "Lily AI Box", "Lily AI", true, true, true),
    DEX_TV_CAST("dex_tv_cast", "Chiếu TV DeX", "DeX TV", true, true, false),
    COVER_ASPECT("cover_aspect", "Tự động khung", "Tự động", false, false, false),
    LOCATION("location", "Vị trí", "Vị trí", true, false, false),
    AIRPLANE("airplane", "Chế độ máy bay", "Máy bay", true, false, false),
    POWER_SAVE("power_save", "Tiết kiệm pin", "T.kiệm pin", true, false, false),
    NFC("nfc", "NFC", "NFC", false, false, false),
    DARK_MODE("dark_mode", "Chế độ tối", "Tối/Sáng", false, false, true),
    SCREENSHOT("screenshot", "Chụp màn hình", "Chụp màn", false, false, true),
    LOCK_SCREEN("lock_screen", "Khoá màn hình", "Tắt màn", false, true, false),
    INNER_LOCK("inner_lock", "Khoá màn trong", "Khoá trong", true, false, false),
    VIRTUAL_NAV("virtual_nav", "Thanh điều hướng", "Đ.hướng", true, false, false),
    FLOATING_KB("floating_kb", "Bàn phím ảo", "Phím ảo", true, true, true),
    KB_LANG("kb_lang", "VI Telex / EN", "VI / EN", true, true, true),
    WIRELESS_ADB("wireless_adb", "Kết nối", "Kết nối", true, false, false);

    companion object {
        val defaultQuickSettingsIds: List<String> = entries.filter { it.defaultInQuickSettings }.map { it.id }
        val defaultCoverIds: List<String> = entries.filter { it.defaultInCover }.map { it.id }
        val defaultDexIds: List<String> = entries.filter { it.defaultInDex }.map { it.id }

        fun fromId(id: String): QuickToolId? = entries.firstOrNull { it.id == id }

        fun sanitizeList(raw: List<String>, fallback: List<String>): List<String> {
            val valid = raw.mapNotNull { fromId(it)?.id }.distinct()
            return valid.ifEmpty { fallback }
        }
    }
}

enum class DrivingVehicleType(
    val id: String,
    val label: String,
    val shortLabel: String,
    val voiceLabel: String,
    val defaultUrbanLimitKmh: Int,
    val alertLeadMultiplier: Float
) {
    CAR("car", "Ô tô con", "Ô tô", "ô tô", 60, 1.0f),
    MOTORBIKE("motorbike", "Xe máy", "Xe máy", "xe máy", 50, 0.85f),
    TRUCK("truck", "Xe tải", "Xe tải", "xe tải", 50, 1.35f),
    SUV("suv", "Ô tô SUV", "SUV", "xe gầm cao", 60, 1.05f),
    ARROW("arrow", "Mũi tên Google Maps", "Mũi tên", "xe", 60, 1.0f);

    companion object {
        fun fromId(id: String?): DrivingVehicleType = when (id) {
            "sport" -> CAR
            "bus" -> TRUCK
            else -> entries.firstOrNull { it.id == id } ?: CAR
        }
    }
}

enum class DockPinMode(val id: String, val label: String) {
    AUTO("auto", "Tự động"),
    ALWAYS("always", "Luôn ghim"),
    HIDDEN("hidden", "Ẩn");

    companion object {
        fun fromId(id: String?): DockPinMode =
            entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class PointerSizePreset(val id: String, val label: String, val scale: Float) {
    TINY("tiny", "50%", 0.5f),
    SMALL("small", "75%", 0.75f),
    MEDIUM("medium", "100%", 1.0f),
    LARGE("large", "130%", 1.3f),
    HUGE("huge", "180%", 1.8f);

    fun next(): PointerSizePreset = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromId(id: String?): PointerSizePreset =
            entries.firstOrNull { it.id == id } ?: MEDIUM
    }
}

enum class SplitLayoutPreset(val id: String, val label: String, val windowCount: Int) {
    TWO("2", "2 cửa sổ", 2),
    THREE("3", "3 cửa sổ", 3),
    FOUR("4", "4 cửa sổ", 4),
    SIX("6", "6 cửa sổ", 6);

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

/** Theme của Pixdesk. Mỗi theme có bảng màu riêng (AppllamaTheme.paletteOf) và nền đi kèm. */
enum class PixdeskUiStyle(
    val id: String,
    val label: String,
    val wallpaper: PixdeskWallpaperPreset
) {
    ONE_LIGHT("one_light", "Ban ngày", PixdeskWallpaperPreset.PLAIN_DAY),
    ONE_DARK("one_dark", "Ban đêm", PixdeskWallpaperPreset.PLAIN_DEEP),
    MEADOW("meadow", "Vườn sớm", PixdeskWallpaperPreset.PLAIN_MEADOW),
    DUSK("dusk_hills", "Hoàng hôn", PixdeskWallpaperPreset.DUSK_HILLS),
    WHITE("white_minimal", "Trắng tối giản", PixdeskWallpaperPreset.PLAIN_WHITE),
    NIGHT("night_champagne", "Đêm champagne", PixdeskWallpaperPreset.PLAIN_NIGHT),
    COLORFUL("colorful", "Ô màu tươi", PixdeskWallpaperPreset.PLAIN_PAPER),
    APPLLAMA_LIGHT("appllama_light", "Kính sáng", PixdeskWallpaperPreset.S24_AURORA_SKY),
    APPLLAMA_DARK("appllama_dark", "Kính xanh đêm", PixdeskWallpaperPreset.S24_OCEAN_GLASS),
    PASTEL_CLASSIC("pastel_classic", "Pastel", PixdeskWallpaperPreset.PASTEL_SKY_CREAM);

    val isDarkStyle: Boolean get() = wallpaper.isDark

    companion object {
        fun fromId(id: String?): PixdeskUiStyle =
            entries.firstOrNull { it.id == id } ?: ONE_LIGHT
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
    PLAIN_DAY("plain_day", "Xám sáng", 0xFFF0F2F7, 0xFFF0F2F7, 0xFFF0F2F7, 0xFFF0F2F7, false),
    PLAIN_DEEP("plain_deep", "Xám đêm", 0xFF10141B, 0xFF10141B, 0xFF10141B, 0xFF10141B, true),
    PLAIN_MEADOW("plain_meadow", "Xanh sương", 0xFFF4F8F5, 0xFFF4F8F5, 0xFFF1F6F2, 0xFFEFF5F1, false),
    DUSK_HILLS("dusk_hills", "Đồi hoàng hôn", 0xFF20265A, 0xFF6A4687, 0xFFD9787B, 0xFF2A1B45, true),
    PLAIN_WHITE("plain_white", "Trắng phẳng", 0xFFF4F5F8, 0xFFF2F4F8, 0xFFEFF2F7, 0xFFEDF0F6, false),
    PLAIN_NIGHT("plain_night", "Đêm phẳng", 0xFF1D2536, 0xFF19202F, 0xFF151C2A, 0xFF121826, true),
    PLAIN_PAPER("plain_paper", "Trắng giấy", 0xFFFFFFFF, 0xFFFCFCFE, 0xFFFAFAFD, 0xFFF7F8FC, false),
    S24_AURORA_SKY("s24_aurora_sky", "Bình minh", 0xFFE6F1FF, 0xFFC8E1FF, 0xFFE7DFFF, 0xFFF4F8FF, false),
    S24_OCEAN_GLASS("s24_ocean_glass", "Đại dương", 0xFF134B8A, 0xFF1F78B4, 0xFF26A69A, 0xFF3949AB, true),
    S24_SUNSET_CORAL("s24_sunset_coral", "San hô", 0xFFFFE6D4, 0xFFFFD0DF, 0xFFE4D6FF, 0xFFFFF3E4, false),
    S24_MINT_BREEZE("s24_mint_breeze", "Ngọc bích", 0xFFDCFBF2, 0xFFC5EEFF, 0xFFE4EBFF, 0xFFF3FFFB, false),
    PASTEL_SKY_CREAM("pastel_sky", "Xanh kem", 0xFFF4F7FE, 0xFFB8E6FE, 0xFFFFEAB5, 0xFFDADFFF, false),
    MINT_SUNSHINE("mint_sun", "Bạc hà", 0xFFE6FFF4, 0xFFC4F1FF, 0xFFFFF3C4, 0xFFE9D8FD, false),
    SAKURA_ROSE("sakura", "Hồng phấn", 0xFFFFE4EC, 0xFFE0E7FF, 0xFFFFF1D6, 0xFFFBCFE8, false),
    WARM_LINEN("warm_linen", "Kem ấm", 0xFFFAF3EA, 0xFFF3E4D2, 0xFFEEDCC8, 0xFFF9EFE4, false),
    APPLLAMA_LIGHT("appllama_light", "Ngọc trai", 0xFFF8FAFF, 0xFFEFF4FF, 0xFFF4EFE8, 0xFFEBE4DA, false),
    S24_ULTRA_TITANIUM("s24_ultra_titanium", "Xanh thép", 0xFF16325B, 0xFF22577A, 0xFF2A4B7C, 0xFF3E5C76, true),
    MIDNIGHT_OCEAN("midnight_ocean", "Xanh thẳm", 0xFF103766, 0xFF1A5699, 0xFF144272, 0xFF2C74B3, true),
    ONE_UI_9_AURORA("aurora_dark", "Xanh tím", 0xFF1B2B65, 0xFF3546A6, 0xFF175B7A, 0xFF4F46E5, true),
    FOREST_EMERALD("forest_emerald", "Lục bảo", 0xFF114B42, 0xFF1B6B5C, 0xFF145349, 0xFF258570, true),
    CHAMPAGNE_DUSK("champagne_dusk", "Nâu ấm", 0xFF3C281E, 0xFF6B442A, 0xFF4A2E35, 0xFF8C5A34, true),
    APPLLAMA_OBSIDIAN("appllama_obsidian", "Xanh than", 0xFF1B2840, 0xFF263B5E, 0xFF1A2942, 0xFF2F4870, true),
    AMOLED_PURE("amoled_black", "Đêm sâu", 0xFF111E36, 0xFF1A2F52, 0xFF12223D, 0xFF203860, true);

    companion object {
        fun fromId(id: String?): PixdeskWallpaperPreset =
            entries.firstOrNull { it.id == id } ?: PLAIN_DAY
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
    val keyboardHeightPercent: Int = 34,             // Kích cỡ bàn phím nổi & DeX (18%–62%)
    val keyboardVietnameseTelex: Boolean = true,     // Ngôn ngữ bàn phím: true = Tiếng Việt (Telex), false = English
    val taskScalePercent: Int = 100,                 // Kích cỡ thanh tác vụ, điều hướng & thẻ đa nhiệm (70%–140%)
    val touchSensitivity: Float = 1.35f,             // Độ nhạy chạm & con trỏ bàn di chuột (0.6x–3.0x)
    val quickPanelToolIds: List<String> = QuickToolId.defaultQuickSettingsIds,
    val coverPanelToolIds: List<String> = QuickToolId.defaultCoverIds,
    val dexPanelToolIds: List<String> = QuickToolId.defaultDexIds,
    val showNotificationBadge: Boolean = true,
    val dockPinMode: DockPinMode = DockPinMode.AUTO,
    val uiStyle: PixdeskUiStyle = PixdeskUiStyle.ONE_LIGHT,
    val wallpaperPreset: PixdeskWallpaperPreset = PixdeskWallpaperPreset.PLAIN_DAY,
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
    val virtualNavBarCoverOnly: Boolean = true,      // Mặc định CHỈ màn ngoài (tuyệt đối không can thiệp thanh tác vụ màn trong!)
    val doubleTapToSleepEnabled: Boolean = true,     // Nhấp 2 lần vào màn hình để tắt/khoá màn hình
    val coverAutoRotateEnabled: Boolean = true,      // Tự xoay màn hình ngoài Flex Window theo cảm biến
    val coverRotationDegrees: Int = 0,               // Góc xoay thủ công màn ngoài (0, 90, 180, 270)

    // Cài đặt Desktop / DeX & Chuột (Ảnh 1, 2, 4, 5 mới)
    val floatingWindowsEnabled: Boolean = true,      // Cửa sổ nổi
    val coverAsTouchpadOnDex: Boolean = false,       // Tự mở bàn di chuột trên điện thoại khi DeX chạy
    val wifiCastEnabled: Boolean = false,            // Phát desktop qua Wi-Fi
    val wirelessPinCode: String = "597 822",         // Mã kết nối 6 số
    val desktopDpi: Int = 248,                       // DPI trên Desktop
    val pointerSize: PointerSizePreset = PointerSizePreset.MEDIUM,
    val splitLayout: SplitLayoutPreset = SplitLayoutPreset.TWO,
    val boost120Hz: Boolean = true,                  // Tần số quét cao nhất màn rời khai báo
    val desktopRotationDegrees: Int = 0,             // Hướng màn rời: 0 / 90 / 180 / 270 (0 = hướng gốc)
    val autoFitDesktopScreen: Boolean = true,        // Tự động vừa màn hình

    // Chế độ An toàn Ngân hàng / Tỉ lệ khung hình Game Màn ngoài & Chế độ Hỗ trợ Lái xe (Biển báo + Đèn + Giọng đọc TTS)
    val bankingSafeModeEnabled: Boolean = true,
    val coverAspectPreset: CoverAspectPreset = CoverAspectPreset.NATIVE,
    val drivingHomeAddress: String = "",
    val drivingWorkAddress: String = "",
    val drivingNightMode: Boolean = true,
    val drivingAutoDnd: Boolean = false,
    val drivingVoiceEnabled: Boolean = true,
    val drivingVoiceRate: Float = 0.85f,
    val drivingSpeedLimitKmh: Int = 60,
    val drivingVehicleType: DrivingVehicleType = DrivingVehicleType.CAR,

    // Nâng cấp toàn diện V1.1.1: Full Cover OS Mode + One UI 9 DeX Blur/Auto-Hide/2K
    val autoHideDexTaskbar: Boolean = false,
    val dexResolutionPreset: String = "auto",        // Số dòng của desktop: auto / 720 / 900 / 1080 / 1440
    val dexAspectPreset: String = "auto",            // Tỷ lệ desktop: auto / 16:9 / 16:10 / 21:9 / 4:3
    val dexUiSizePercent: Int = 100,                 // Cỡ hiển thị khi DPI tự động
    val cursorStyleId: Int = 0,
    val dexOnlyMode: Boolean = true,                 // DeX chạy thì app mở trên màn rời, điện thoại chỉ điều khiển
    val dexWindowControls: Boolean = true,           // Nút cửa sổ và thẻ Pixdesk ngay trên desktop
    val dexAppLook: Int = AppLook.AUTO,              // Khổ ứng dụng trên DeX: tự động / điện thoại / máy tính
    val directPowerEnabled: Boolean = false,         // Cấp điện thẳng, ngừng sạc pin khi đủ ngưỡng
    val directPowerLevel: Int = 95,
    /** Số phút không dùng DeX thì cho điện thoại nghỉ, 0 là không bao giờ, -1 là theo thời gian chờ màn hình của máy. */
    val dexRestMinutes: Int = DesktopSessionOptions.REST_LIKE_PHONE,
    val deadInnerScreenLockEnabled: Boolean = false,
    val emergencyHardwareKeysEnabled: Boolean = true,
    val bootAutoStartCoverOs: Boolean = true,
    val coverSunlightHighContrast: Boolean = false,
    val coverCutoutMode: String = "safe_area"
)

/** Phần cài đặt mà bộ điều khiển DeX tự áp dụng. */
fun PixdeskSettings.toSessionOptions() = DesktopSessionOptions(
    floatingWindows = floatingWindowsEnabled,
    autoHideTaskbar = autoHideDexTaskbar,
    highRefresh = boost120Hz,
    aspect = dexAspectPreset.split(':').mapNotNull { it.toFloatOrNull() }.takeIf { it.size == 2 }?.let { it[0] / it[1] } ?: 0f,
    lines = dexResolutionPreset.toIntOrNull() ?: 0,
    uiScalePercent = dexUiSizePercent,
    cursorStyle = cursorStyleId,
    directPowerLevel = if (directPowerEnabled) directPowerLevel else 0,
    restMinutes = dexRestMinutes,
    appLook = dexAppLook,
    cursorScale = pointerSize.scale,
    keepCoverOn = coverAsTouchpadOnDex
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
    val title: String = "Chưa có nhạc đang phát",
    val artist: String = "Mở ứng dụng nhạc trên điện thoại",
    val album: String = "",
    val packageName: String = "",
    val appName: String = "",
    val outputLabel: String = "Loa điện thoại",
    val isPlaying: Boolean = false,
    val hasActiveSession: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1f,
    val lastStateUpdateElapsedMs: Long = 0L,
    val artwork: Bitmap? = null,
    val accentColorHex: Long = 0xFF3B82F6L
)

@Immutable
data class WindowSessionCard(
    val packageName: String,
    val label: String,
    val locationLabel: String
)

// Tương phản cao phủ nền đen lên màn ngoài, nên chọn theme hay hình nền mới phải tắt nó thì mới thấy thay đổi.

/** Đổi theme, giữ nguyên ảnh nền riêng nếu người dùng đã chọn. */
fun PixdeskSettings.withTheme(style: PixdeskUiStyle): PixdeskSettings =
    copy(uiStyle = style, wallpaperPreset = style.wallpaper, coverSunlightHighContrast = false)

/** Đổi màu nền. Theme chỉ đổi theo khi nền mới khác độ sáng tối, để chữ luôn đọc được. */
fun PixdeskSettings.withWallpaper(wallpaper: PixdeskWallpaperPreset): PixdeskSettings {
    val style = when {
        uiStyle.isDarkStyle == wallpaper.isDark -> uiStyle
        wallpaper.isDark -> PixdeskUiStyle.ONE_DARK
        else -> PixdeskUiStyle.ONE_LIGHT
    }
    return copy(
        uiStyle = style,
        wallpaperPreset = wallpaper,
        customWallpaperUri = null,
        coverSunlightHighContrast = false
    )
}

/** Dùng ảnh riêng làm hình nền. */
fun PixdeskSettings.withWallpaperPhoto(uri: String): PixdeskSettings =
    copy(customWallpaperUri = uri, coverSunlightHighContrast = false)
