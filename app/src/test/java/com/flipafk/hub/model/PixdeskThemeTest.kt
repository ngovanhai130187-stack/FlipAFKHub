package com.flipafk.hub.model

import com.flipafk.hub.ui.pixdesk.AppllamaTheme
import com.flipafk.hub.ui.pixdesk.PixLayout
import org.junit.Assert.assertEquals
import org.junit.Test

class PixdeskThemeTest {
    @Test
    fun `doi theme keo theo hinh nen cua theme`() {
        val night = PixdeskSettings().withTheme(PixdeskUiStyle.NIGHT)
        assertEquals(PixdeskWallpaperPreset.PLAIN_NIGHT, night.wallpaperPreset)
        assertEquals(AppllamaTheme.Night, AppllamaTheme.paletteFor(night))
    }

    @Test
    fun `doi theme giu lai anh nen rieng`() {
        val themed = PixdeskSettings(customWallpaperUri = "file:///anh.jpg").withTheme(PixdeskUiStyle.NIGHT)
        assertEquals("file:///anh.jpg", themed.customWallpaperUri)
    }

    @Test
    fun `moi hinh nen deu cho bang mau cung do sang toi`() {
        PixdeskUiStyle.entries.forEach { style ->
            PixdeskWallpaperPreset.entries.forEach { wallpaper ->
                val settings = PixdeskSettings().withTheme(style).withWallpaper(wallpaper)
                assertEquals("$style tren $wallpaper", wallpaper.isDark, AppllamaTheme.paletteFor(settings).isDark)
            }
        }
    }

    @Test
    fun `tuong phan cao chi doi mau man ngoai`() {
        val settings = PixdeskSettings(coverSunlightHighContrast = true)
        assertEquals(AppllamaTheme.HighContrast.copy(layout = PixLayout.LIST), AppllamaTheme.coverPaletteFor(settings))
        assertEquals(AppllamaTheme.Meadow, AppllamaTheme.paletteFor(settings))
    }

    @Test
    fun `theme mac dinh la vuon som voi bo cuc danh sach`() {
        val defaults = PixdeskSettings()
        assertEquals(PixdeskUiStyle.MEADOW, defaults.uiStyle)
        assertEquals(PixdeskUiStyle.MEADOW.wallpaper, defaults.wallpaperPreset)
        assertEquals(PixLayout.LIST, AppllamaTheme.paletteFor(defaults).layout)
    }

    @Test
    fun `chon hinh nen hay theme thi tat tuong phan cao de thay doi hien ra`() {
        val sunny = PixdeskSettings(coverSunlightHighContrast = true)
        listOf(
            sunny.withTheme(PixdeskUiStyle.DUSK),
            sunny.withWallpaper(PixdeskWallpaperPreset.PLAIN_WHITE),
            sunny.withWallpaperPhoto("file:///anh.jpg")
        ).forEach { assertEquals(false, it.coverSunlightHighContrast) }
    }
}
