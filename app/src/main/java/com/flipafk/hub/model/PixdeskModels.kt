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

enum class PixdeskWallpaperPreset(
    val id: String,
    val title: String,
    val topLeftHex: Long,
    val topRightHex: Long,
    val bottomLeftHex: Long,
    val bottomRightHex: Long,
    val isDark: Boolean = false
) {
    PASTEL_SKY_CREAM("pastel_sky", "Pixdesk Sáng Pastel", 0xFFF7F7FA, 0xFFB8E6FE, 0xFFFFEAB5, 0xFFDADFFF, false),
    MINT_SUNSHINE("mint_sun", "Bạc Hà & Nắng", 0xFFE6FFF4, 0xFFC4F1FF, 0xFFFFF3C4, 0xFFE9D8FD, false),
    SAKURA_ROSE("sakura", "Hồng Phấn Avatar", 0xFFFFE4EC, 0xFFE0E7FF, 0xFFFFF1D6, 0xFFFBCFE8, false),
    ONE_UI_9_AURORA("aurora_dark", "One UI 9 Đêm Xanh", 0xFF0A1024, 0xFF162C5B, 0xFF0A2A3B, 0xFF1E1B4B, true),
    AMOLED_PURE("amoled_black", "AMOLED Đen Tuyền", 0xFF000000, 0xFF070A10, 0xFF000000, 0xFF0A0F1A, true);

    companion object {
        fun fromId(id: String?): PixdeskWallpaperPreset =
            entries.firstOrNull { it.id == id } ?: PASTEL_SKY_CREAM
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
    val uiScalePercent: Int = 85,             // 70%..120% (ảnh mẫu: 85%)
    val iconScalePercent: Int = 90,           // 70%..130% (ảnh mẫu: 90%)
    val keyboardHeightPercent: Int = 32,      // 20%..50% (ảnh mẫu: 32%)
    val showNotificationBadge: Boolean = true,// Chấm đếm thông báo: Đang bật
    val dockPinMode: DockPinMode = DockPinMode.AUTO,
    val wallpaperPreset: PixdeskWallpaperPreset = PixdeskWallpaperPreset.PASTEL_SKY_CREAM,
    val customWallpaperUri: String? = null,
    val hiddenPackages: Set<String> = emptySet(),
    val folders: List<AppFolder> = emptyList(),
    val autoMouseAfter5s: Boolean = true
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
    val locationLabel: String // Ví dụ: "Ở màn trong", "Ở màn ngoài Flex", "Ở màn rời DeX"
)
