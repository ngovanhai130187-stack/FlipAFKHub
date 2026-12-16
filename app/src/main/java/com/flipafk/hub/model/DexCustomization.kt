package com.flipafk.hub.model

import androidx.compose.runtime.Immutable

enum class DexWallpaperPreset(val id: String, val title: String, val colors: List<Long>) {
    ONE_UI_9_AURORA("oneui9_aurora", "One UI 9 Aurora", listOf(0xFF0A1024, 0xFF162C5B, 0xFF0A2A3B)),
    OBSIDIAN_AMOLED("obsidian", "AMOLED Đen Tuyền", listOf(0xFF000000, 0xFF090D16, 0xFF000000)),
    GALAXY_NEBULA("nebula", "Galaxy Nebula", listOf(0xFF1A0B2E, 0xFF3B1D5E, 0xFF0F172A)),
    OCEAN_GLASS("ocean", "Ocean Glass", listOf(0xFF042F2E, 0xFF0F4C5C, 0xFF091E3A)),
    SUNSET_FOLD("sunset", "Sunset Fold", listOf(0xFF2B0F1A, 0xFF5C1D2E, 0xFF1E1B4B));

    companion object {
        fun fromId(id: String?): DexWallpaperPreset =
            entries.firstOrNull { it.id == id } ?: ONE_UI_9_AURORA
    }
}

@Immutable
data class DexCustomization(
    val wallpaperPreset: DexWallpaperPreset = DexWallpaperPreset.ONE_UI_9_AURORA,
    val customWallpaperUri: String? = null,
    val showClockWidget: Boolean = true,
    val showBatteryTempWidget: Boolean = true,
    val showQuickTogglesWidget: Boolean = true,
    val showAfkWidget: Boolean = true,
    val showStickyNoteWidget: Boolean = false,
    val stickyNoteText: String = "FlipAFK Hub • One UI 9 DeX",
    val autoMouseAfter5s: Boolean = true
)
