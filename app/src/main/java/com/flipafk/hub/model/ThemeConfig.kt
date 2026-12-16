package com.flipafk.hub.model

import androidx.compose.runtime.Immutable

enum class AppColorPalette(
    val id: String,
    val title: String,
    val primaryHex: Long,
    val secondaryHex: Long,
    val tertiaryHex: Long
) {
    ONE_UI_SAPPHIRE("sapphire", "One UI 9 Xanh", 0xFF3E8BFF, 0xFF34D399, 0xFFA78BFA),
    ROSE_AVATAR("rose", "Hồng Avatar", 0xFFF43F5E, 0xFFFB7185, 0xFFFDA4AF),
    DYNAMIC_YOU("dynamic", "Material You (Tự động)", 0xFF60A5FA, 0xFF34D399, 0xFFC084FC),
    GALAXY_LAVENDER("lavender", "Z Flip Tím", 0xFFA855F7, 0xFF38BDF8, 0xFFE879F9),
    AMOLED_EMERALD("emerald", "Ngọc Lục Bảo", 0xFF10B981, 0xFF22D3EE, 0xFF6EE7B7),
    SUNSET_AMBER("amber", "Hoàng Hôn Cam", 0xFFF59E0B, 0xFFFB7185, 0xFFFBBF24),
    CRIMSON_PRO("crimson", "Đỏ Gaming", 0xFFEF4444, 0xFFF97316, 0xFFFCA5A5);

    companion object {
        fun fromId(id: String?): AppColorPalette =
            entries.firstOrNull { it.id == id } ?: ONE_UI_SAPPHIRE
    }
}

enum class AppSurfaceMode(val id: String, val title: String) {
    AMOLED_BLACK("amoled", "AMOLED Đen"),
    ONE_UI_DARK("dark", "Tối One UI 9"),
    ONE_UI_LIGHT("light", "Sáng One UI 9");

    companion object {
        fun fromId(id: String?): AppSurfaceMode =
            entries.firstOrNull { it.id == id } ?: AMOLED_BLACK
    }
}

enum class QuickTileId(val id: String, val label: String) {
    WIFI("wifi", "Wi-Fi"),
    BLUETOOTH("bluetooth", "Bluetooth"),
    MOBILE_DATA("mobile_data", "Dữ liệu"),
    HOTSPOT("hotspot", "Điểm phát"),
    FLASHLIGHT("flashlight", "Đèn pin"),
    SOUND_MODE("sound_mode", "Âm thanh"),
    AUTO_ROTATE("auto_rotate", "Tự xoay"),
    LOCATION("location", "Vị trí"),
    POWER_SAVING("power_saving", "Pin eco"),
    DND("dnd", "K.làm phiền"),
    NFC("nfc", "NFC"),
    AIRPLANE("airplane", "Máy bay"),
    SCREENSHOT("screenshot", "Chụp MH"),
    CAMERA_FLEX("camera_flex", "Camera"),
    SMART_VIEW("smart_view", "Smart View"),
    GOOD_LOCK("good_lock", "MultiStar"),
    DISPLAY_SETTINGS("display", "Hiển thị"),
    POWER_MENU("power_menu", "Nguồn");

    companion object {
        val defaultEnabled: Set<String> = entries.map { it.id }.toSet()
    }
}

@Immutable
data class ThemeConfig(
    val palette: AppColorPalette = AppColorPalette.ONE_UI_SAPPHIRE,
    val surfaceMode: AppSurfaceMode = AppSurfaceMode.AMOLED_BLACK,
    val enabledQuickTiles: Set<String> = QuickTileId.defaultEnabled
)
