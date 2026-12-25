package com.flipafk.hub.model

import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.ui.pixdesk.AppllamaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
        assertEquals(AppllamaTheme.HighContrast, AppllamaTheme.coverPaletteFor(settings))
        assertEquals(AppllamaTheme.White, AppllamaTheme.paletteFor(settings))
    }

    @Test
    fun `chi may con theme mac dinh cu moi duoc chuyen sang trang toi gian`() {
        val old = PixdeskUiStyle.APPLLAMA_LIGHT.id
        val sky = PixdeskWallpaperPreset.S24_AURORA_SKY.id
        assertTrue(AppRepository.usesOldDefaultTheme(null, null, null))
        assertTrue(AppRepository.usesOldDefaultTheme(old, sky, null))
        assertFalse(AppRepository.usesOldDefaultTheme(PixdeskUiStyle.PASTEL_CLASSIC.id, sky, null))
        assertFalse(AppRepository.usesOldDefaultTheme(old, PixdeskWallpaperPreset.SAKURA_ROSE.id, null))
        assertFalse(AppRepository.usesOldDefaultTheme(old, sky, "file:///anh.jpg"))
    }
}
