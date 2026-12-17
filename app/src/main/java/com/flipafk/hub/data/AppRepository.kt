package com.flipafk.hub.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import com.flipafk.hub.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AppRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences("pixdesk_v6_prefs", Context.MODE_PRIVATE)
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

    fun loadPixdeskSettings(): PixdeskSettings {
        val hidden = prefs.getStringSet(KEY_HIDDEN_APPS, emptySet())?.toSet() ?: emptySet()
        val coverAllowed = prefs.getStringSet(KEY_COVER_ALLOWED, emptySet())?.toSet() ?: emptySet()
        val folders = parseFolders(prefs.getString(KEY_FOLDERS_RAW, "").orEmpty())
        return PixdeskSettings(
            pixdeskEnabled = prefs.getBoolean(KEY_ENABLED, true),
            uiScalePercent = prefs.getInt(KEY_UI_SCALE, 85).coerceIn(70, 120),
            iconScalePercent = prefs.getInt(KEY_ICON_SCALE, 90).coerceIn(70, 130),
            keyboardHeightPercent = prefs.getInt(KEY_KB_HEIGHT, 32).coerceIn(20, 50),
            showNotificationBadge = prefs.getBoolean(KEY_NOTIF_BADGE, true),
            dockPinMode = DockPinMode.fromId(prefs.getString(KEY_DOCK_PIN, null)),
            wallpaperPreset = PixdeskWallpaperPreset.fromId(prefs.getString(KEY_PIXDESK_WP, null)),
            customWallpaperUri = prefs.getString(KEY_PIXDESK_CUSTOM_WP, null),
            hiddenPackages = hidden,
            coverAllowedPackages = coverAllowed,
            folders = folders,
            innerTouchLocked = prefs.getBoolean(KEY_INNER_LOCK, false),
            virtualInnerEnabled = prefs.getBoolean(KEY_VIRTUAL_INNER, false),
            autoMoveToCoverEnabled = prefs.getBoolean(KEY_AUTO_COVER, true),
            advancedCoverLauncher = prefs.getBoolean(KEY_ADV_COVER, true),
            replaceSamsungCoverHome = prefs.getBoolean(KEY_REPLACE_HOME, false),
            virtualNavBarEnabled = prefs.getBoolean(KEY_VIRTUAL_NAV, false),
            autoStartDesktopOnPlug = prefs.getBoolean(KEY_AUTO_DEX, true),
            floatingWindowsEnabled = prefs.getBoolean(KEY_FLOATING_WIN, true),
            turnOffPhoneScreenOnDex = prefs.getBoolean(KEY_OFF_SCREEN_DEX, true),
            coverAsTouchpadOnDex = prefs.getBoolean(KEY_COVER_TOUCHPAD, true),
            wifiCastEnabled = prefs.getBoolean(KEY_WIFI_CAST, false),
            wirelessPinCode = prefs.getString(KEY_PIN_CODE, "597 822") ?: "597 822",
            desktopDpi = prefs.getInt(KEY_DESKTOP_DPI, 248),
            pointerSize = PointerSizePreset.fromId(prefs.getString(KEY_POINTER_SIZE, null)),
            splitLayout = SplitLayoutPreset.fromId(prefs.getString(KEY_SPLIT_LAYOUT, null)),
            boost120Hz = prefs.getBoolean(KEY_BOOST_120, true),
            desktopLandscape = prefs.getBoolean(KEY_LANDSCAPE, true),
            autoFitDesktopScreen = prefs.getBoolean(KEY_AUTO_FIT, true)
        )
    }

    fun savePixdeskSettings(s: PixdeskSettings) {
        prefs.edit()
            .putBoolean(KEY_ENABLED, s.pixdeskEnabled)
            .putInt(KEY_UI_SCALE, s.uiScalePercent)
            .putInt(KEY_ICON_SCALE, s.iconScalePercent)
            .putInt(KEY_KB_HEIGHT, s.keyboardHeightPercent)
            .putBoolean(KEY_NOTIF_BADGE, s.showNotificationBadge)
            .putString(KEY_DOCK_PIN, s.dockPinMode.id)
            .putString(KEY_PIXDESK_WP, s.wallpaperPreset.id)
            .putString(KEY_PIXDESK_CUSTOM_WP, s.customWallpaperUri)
            .putStringSet(KEY_HIDDEN_APPS, s.hiddenPackages)
            .putStringSet(KEY_COVER_ALLOWED, s.coverAllowedPackages)
            .putString(KEY_FOLDERS_RAW, encodeFolders(s.folders))
            .putBoolean(KEY_INNER_LOCK, s.innerTouchLocked)
            .putBoolean(KEY_VIRTUAL_INNER, s.virtualInnerEnabled)
            .putBoolean(KEY_AUTO_COVER, s.autoMoveToCoverEnabled)
            .putBoolean(KEY_ADV_COVER, s.advancedCoverLauncher)
            .putBoolean(KEY_REPLACE_HOME, s.replaceSamsungCoverHome)
            .putBoolean(KEY_VIRTUAL_NAV, s.virtualNavBarEnabled)
            .putBoolean(KEY_AUTO_DEX, s.autoStartDesktopOnPlug)
            .putBoolean(KEY_FLOATING_WIN, s.floatingWindowsEnabled)
            .putBoolean(KEY_OFF_SCREEN_DEX, s.turnOffPhoneScreenOnDex)
            .putBoolean(KEY_COVER_TOUCHPAD, s.coverAsTouchpadOnDex)
            .putBoolean(KEY_WIFI_CAST, s.wifiCastEnabled)
            .putString(KEY_PIN_CODE, s.wirelessPinCode)
            .putInt(KEY_DESKTOP_DPI, s.desktopDpi)
            .putString(KEY_POINTER_SIZE, s.pointerSize.id)
            .putString(KEY_SPLIT_LAYOUT, s.splitLayout.id)
            .putBoolean(KEY_BOOST_120, s.boost120Hz)
            .putBoolean(KEY_LANDSCAPE, s.desktopLandscape)
            .putBoolean(KEY_AUTO_FIT, s.autoFitDesktopScreen)
            .apply()
    }

    private fun encodeFolders(folders: List<AppFolder>): String =
        folders.joinToString("\n") { f ->
            "${f.id}|${f.name.replace("|", " ").replace("\n", " ")}|${f.packageNames.joinToString(",")}"
        }

    private fun parseFolders(raw: String): List<AppFolder> {
        if (raw.isBlank()) return emptyList()
        return raw.lines().mapNotNull { line ->
            val parts = line.split("|")
            if (parts.size < 3) return@mapNotNull null
            AppFolder(parts[0], parts[1], parts[2].split(",").filter { it.isNotBlank() })
        }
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

    private fun updateCacheFlags(pinned: Set<String>, afk: Set<String>) {
        cachedApps = cachedApps?.map {
            it.copy(isPinned = it.packageName in pinned, isAfkTagged = it.packageName in afk)
        }
    }

    suspend fun loadInstalledApps(forceRefresh: Boolean = false): List<AppItem> =
        withContext(Dispatchers.IO) {
            if (!forceRefresh && cachedApps != null) return@withContext cachedApps!!

            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
            val pinned = getPinnedPackages()
            val afk = getAfkPackages()

            val apps = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
                .asSequence()
                .filter { it.activityInfo.packageName != context.packageName }
                .distinctBy { it.activityInfo.packageName }
                .map { info ->
                    val pkg = info.activityInfo.packageName
                    val label = info.loadLabel(pm).toString()
                    val bitmap = runCatching { drawableToSmallBitmap(info.loadIcon(pm), 84) }.getOrNull()
                    AppItem(pkg, label, bitmap, pkg in pinned, pkg in afk)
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
        private const val KEY_ENABLED = "pix_enabled"
        private const val KEY_UI_SCALE = "pix_ui_scale"
        private const val KEY_ICON_SCALE = "pix_icon_scale"
        private const val KEY_KB_HEIGHT = "pix_kb_height"
        private const val KEY_NOTIF_BADGE = "pix_notif_badge"
        private const val KEY_DOCK_PIN = "pix_dock_pin"
        private const val KEY_PIXDESK_WP = "pix_wp"
        private const val KEY_PIXDESK_CUSTOM_WP = "pix_custom_wp"
        private const val KEY_HIDDEN_APPS = "pix_hidden"
        private const val KEY_COVER_ALLOWED = "pix_cover_allowed"
        private const val KEY_FOLDERS_RAW = "pix_folders"
        private const val KEY_INNER_LOCK = "pix_inner_lock"
        private const val KEY_VIRTUAL_INNER = "pix_virtual_inner"
        private const val KEY_AUTO_COVER = "pix_auto_cover"
        private const val KEY_ADV_COVER = "pix_adv_cover"
        private const val KEY_REPLACE_HOME = "pix_replace_home"
        private const val KEY_VIRTUAL_NAV = "pix_virtual_nav"
        private const val KEY_AUTO_DEX = "pix_auto_dex"
        private const val KEY_FLOATING_WIN = "pix_floating_win"
        private const val KEY_OFF_SCREEN_DEX = "pix_off_screen_dex"
        private const val KEY_COVER_TOUCHPAD = "pix_cover_touchpad"
        private const val KEY_WIFI_CAST = "pix_wifi_cast"
        private const val KEY_PIN_CODE = "pix_pin_code"
        private const val KEY_DESKTOP_DPI = "pix_desktop_dpi"
        private const val KEY_POINTER_SIZE = "pix_pointer_size"
        private const val KEY_SPLIT_LAYOUT = "pix_split_layout"
        private const val KEY_BOOST_120 = "pix_boost_120"
        private const val KEY_LANDSCAPE = "pix_landscape"
        private const val KEY_AUTO_FIT = "pix_auto_fit"
    }
}
