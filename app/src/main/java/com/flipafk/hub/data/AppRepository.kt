package com.flipafk.hub.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import com.flipafk.hub.model.AppColorPalette
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.AppSurfaceMode
import com.flipafk.hub.model.DexCustomization
import com.flipafk.hub.model.DexWallpaperPreset
import com.flipafk.hub.model.QuickTileId
import com.flipafk.hub.model.ThemeConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AppRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences("flip_afk_oneui9_v4_prefs", Context.MODE_PRIVATE)
    private var cachedApps: List<AppItem>? = null

    fun getPinnedPackages(): Set<String> =
        prefs.getStringSet(KEY_PINNED, emptySet())?.toSet() ?: emptySet()

    fun getAfkPackages(): Set<String> =
        prefs.getStringSet(KEY_AFK, emptySet())?.toSet() ?: emptySet()

    fun loadFlexScaleMode(): FlexScaleMode =
        FlexScaleMode.fromId(prefs.getString(KEY_FLEX_SCALE, null))

    fun saveFlexScaleMode(mode: FlexScaleMode) {
        prefs.edit().putString(KEY_FLEX_SCALE, mode.id).apply()
    }

    fun togglePinned(packageName: String): Set<String> {
        val updated = getPinnedPackages().toMutableSet()
        if (!updated.add(packageName)) updated.remove(packageName)
        prefs.edit().putStringSet(KEY_PINNED, updated).apply()
        updateCacheFlags(updated, getAfkPackages())
        return updated
    }

    fun toggleAfkTag(packageName: String): Set<String> {
        val updated = getAfkPackages().toMutableSet()
        if (!updated.add(packageName)) updated.remove(packageName)
        prefs.edit().putStringSet(KEY_AFK, updated).apply()
        updateCacheFlags(getPinnedPackages(), updated)
        return updated
    }

    fun loadThemeConfig(): ThemeConfig {
        val savedTiles = prefs.getStringSet(KEY_QUICK_TILES, null)?.toSet() ?: QuickTileId.defaultEnabled
        return ThemeConfig(
            palette = AppColorPalette.fromId(prefs.getString(KEY_THEME_PALETTE, null)),
            surfaceMode = AppSurfaceMode.fromId(prefs.getString(KEY_THEME_SURFACE, null)),
            enabledQuickTiles = savedTiles
        )
    }

    fun saveThemeConfig(config: ThemeConfig) {
        prefs.edit()
            .putString(KEY_THEME_PALETTE, config.palette.id)
            .putString(KEY_THEME_SURFACE, config.surfaceMode.id)
            .putStringSet(KEY_QUICK_TILES, config.enabledQuickTiles)
            .apply()
    }

    fun loadDexCustomization(): DexCustomization {
        return DexCustomization(
            wallpaperPreset = DexWallpaperPreset.fromId(prefs.getString(KEY_DEX_WALLPAPER, null)),
            customWallpaperUri = prefs.getString(KEY_DEX_CUSTOM_URI, null),
            showClockWidget = prefs.getBoolean(KEY_W_CLOCK, true),
            showBatteryTempWidget = prefs.getBoolean(KEY_W_BATTERY, true),
            showQuickTogglesWidget = prefs.getBoolean(KEY_W_TOGGLES, true),
            showAfkWidget = prefs.getBoolean(KEY_W_AFK, true),
            showStickyNoteWidget = prefs.getBoolean(KEY_W_NOTE, false),
            stickyNoteText = prefs.getString(KEY_NOTE_TEXT, "FlipAFK Hub v4 • One UI 9 DeX") ?: "",
            autoMouseAfter5s = prefs.getBoolean(KEY_AUTO_MOUSE_5S, true)
        )
    }

    fun saveDexCustomization(config: DexCustomization) {
        prefs.edit()
            .putString(KEY_DEX_WALLPAPER, config.wallpaperPreset.id)
            .putString(KEY_DEX_CUSTOM_URI, config.customWallpaperUri)
            .putBoolean(KEY_W_CLOCK, config.showClockWidget)
            .putBoolean(KEY_W_BATTERY, config.showBatteryTempWidget)
            .putBoolean(KEY_W_TOGGLES, config.showQuickTogglesWidget)
            .putBoolean(KEY_W_AFK, config.showAfkWidget)
            .putBoolean(KEY_W_NOTE, config.showStickyNoteWidget)
            .putString(KEY_NOTE_TEXT, config.stickyNoteText)
            .putBoolean(KEY_AUTO_MOUSE_5S, config.autoMouseAfter5s)
            .apply()
    }

    private fun updateCacheFlags(pinned: Set<String>, afk: Set<String>) {
        cachedApps = cachedApps?.map {
            it.copy(
                isPinned = it.packageName in pinned,
                isAfkTagged = it.packageName in afk
            )
        }
    }

    suspend fun loadInstalledApps(forceRefresh: Boolean = false): List<AppItem> =
        withContext(Dispatchers.IO) {
            if (!forceRefresh && cachedApps != null) return@withContext cachedApps!!

            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val pinned = getPinnedPackages()
            val afk = getAfkPackages()

            val resolveInfos = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            val apps = resolveInfos
                .asSequence()
                .filter { it.activityInfo.packageName != context.packageName }
                .distinctBy { it.activityInfo.packageName }
                .map { info ->
                    val pkg = info.activityInfo.packageName
                    val label = info.loadLabel(pm).toString()
                    val bitmap = runCatching { drawableToSmallBitmap(info.loadIcon(pm), 72) }.getOrNull()
                    AppItem(
                        packageName = pkg,
                        label = label,
                        iconBitmap = bitmap,
                        isPinned = pkg in pinned,
                        isAfkTagged = pkg in afk
                    )
                }
                .sortedWith(compareByDescending<AppItem> { it.isPinned }.thenBy { it.label.lowercase() })
                .toList()

            cachedApps = apps
            apps
        }

    private fun drawableToSmallBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        return bmp
    }

    companion object {
        private const val KEY_PINNED = "pinned_packages"
        private const val KEY_AFK = "afk_packages"
        private const val KEY_FLEX_SCALE = "flex_scale_mode"
        private const val KEY_THEME_PALETTE = "theme_palette"
        private const val KEY_THEME_SURFACE = "theme_surface"
        private const val KEY_QUICK_TILES = "enabled_quick_tiles"
        private const val KEY_DEX_WALLPAPER = "dex_wallpaper_id"
        private const val KEY_DEX_CUSTOM_URI = "dex_custom_uri"
        private const val KEY_W_CLOCK = "dex_w_clock"
        private const val KEY_W_BATTERY = "dex_w_battery"
        private const val KEY_W_TOGGLES = "dex_w_toggles"
        private const val KEY_W_AFK = "dex_w_afk"
        private const val KEY_W_NOTE = "dex_w_note"
        private const val KEY_NOTE_TEXT = "dex_note_text"
        private const val KEY_AUTO_MOUSE_5S = "dex_auto_mouse_5s"
    }
}
