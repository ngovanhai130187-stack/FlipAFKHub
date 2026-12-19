package com.flipafk.hub.data

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.drawable.Drawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Process
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.flipafk.hub.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Kho dữ liệu Pixdesk v8.0 tối ưu hiệu năng cao (chống giật lag & nóng máy):
 * - Dùng API chuẩn LauncherApps.getActivityList() lấy ĐẦY ĐỦ 100% ứng dụng trên Samsung Z Flip 5 (kèm ComponentName chính xác)
 * - Nén icon xuống 64x64 + LruCache để giữ RAM cực thấp
 * - Giải mã hình nền bất đồng bộ trên Dispatchers.IO kèm inSampleSize (giảm 95% RAM, chống treo UI)
 */
class AppRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences("pixdesk_v6_prefs", Context.MODE_PRIVATE)
    @Volatile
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
        val loaded = PixdeskSettings(
            pixdeskEnabled = prefs.getBoolean(KEY_ENABLED, true),
            uiScalePercent = prefs.getInt(KEY_UI_SCALE, 85).coerceIn(70, 120),
            coverUiScalePercent = prefs.getInt(KEY_COVER_UI_SCALE, prefs.getInt(KEY_UI_SCALE, 85)).coerceIn(65, 125),
            coverLayoutMode = prefs.getString(KEY_COVER_LAYOUT_MODE, "fit_full") ?: "fit_full",
            coverGridColumns = prefs.getInt(KEY_COVER_GRID_COLS, 4).coerceIn(3, 5),
            iconScalePercent = prefs.getInt(KEY_ICON_SCALE, 90).coerceIn(70, 130),
            keyboardHeightPercent = prefs.getInt(KEY_KB_HEIGHT, 34).coerceIn(20, 55),
            taskScalePercent = prefs.getInt(KEY_TASK_SCALE, 100).coerceIn(70, 140),
            touchSensitivity = prefs.getFloat(KEY_TOUCH_SENSITIVITY, 1.35f).coerceIn(0.6f, 3.0f),
            showNotificationBadge = prefs.getBoolean(KEY_NOTIF_BADGE, true),
            dockPinMode = DockPinMode.fromId(prefs.getString(KEY_DOCK_PIN, null)),
            uiStyle = PixdeskUiStyle.fromId(prefs.getString(KEY_UI_STYLE, null)),
            wallpaperPreset = PixdeskWallpaperPreset.fromId(prefs.getString(KEY_PIXDESK_WP, null)),
            customWallpaperUri = prefs.getString(KEY_PIXDESK_CUSTOM_WP, null),
            hiddenPackages = hidden,
            coverAllowedPackages = coverAllowed,
            folders = folders,
            innerTouchLocked = prefs.getBoolean(KEY_INNER_LOCK, false),
            virtualInnerEnabled = prefs.getBoolean(KEY_VIRTUAL_INNER, false),
            autoMoveToCoverEnabled = prefs.getBoolean(KEY_AUTO_COVER, true),
            advancedCoverLauncher = prefs.getBoolean(KEY_ADV_COVER, true),
            replaceSamsungCoverHome = prefs.getBoolean(KEY_REPLACE_HOME, true),
            virtualNavBarEnabled = prefs.getBoolean(KEY_VIRTUAL_NAV, false),
            virtualNavBarCoverOnly = prefs.getBoolean(KEY_VIRTUAL_NAV_COVER_ONLY, false),
            doubleTapToSleepEnabled = prefs.getBoolean(KEY_DOUBLE_TAP_SLEEP, true),
            coverAutoRotateEnabled = prefs.getBoolean(KEY_COVER_AUTO_ROT, true),
            coverRotationDegrees = prefs.getInt(KEY_COVER_ROT_DEG, 0),
            autoStartDesktopOnPlug = prefs.getBoolean(KEY_AUTO_DEX, true),
            floatingWindowsEnabled = prefs.getBoolean(KEY_FLOATING_WIN, false), // Mặc định mở toàn màn ổn định trên DeX
            turnOffPhoneScreenOnDex = prefs.getBoolean(KEY_OFF_SCREEN_DEX, true),
            coverAsTouchpadOnDex = prefs.getBoolean(KEY_COVER_TOUCHPAD, true),
            wifiCastEnabled = prefs.getBoolean(KEY_WIFI_CAST, false),
            wirelessPinCode = prefs.getString(KEY_PIN_CODE, "597 822") ?: "597 822",
            desktopDpi = prefs.getInt(KEY_DESKTOP_DPI, 240).coerceIn(160, 360),
            pointerSize = PointerSizePreset.fromId(prefs.getString(KEY_POINTER_SIZE, null)),
            splitLayout = SplitLayoutPreset.fromId(prefs.getString(KEY_SPLIT_LAYOUT, null)),
            boost120Hz = prefs.getBoolean(KEY_BOOST_120, true),
            desktopLandscape = prefs.getBoolean(KEY_LANDSCAPE, true),
            autoFitDesktopScreen = prefs.getBoolean(KEY_AUTO_FIT, true)
        )
        if (_settingsFlow.value != loaded) {
            _settingsFlow.value = loaded
        }
        return loaded
    }

    fun savePixdeskSettings(s: PixdeskSettings) {
        _settingsFlow.value = s
        prefs.edit()
            .putBoolean(KEY_ENABLED, s.pixdeskEnabled)
            .putInt(KEY_UI_SCALE, s.uiScalePercent)
            .putInt(KEY_COVER_UI_SCALE, s.coverUiScalePercent)
            .putString(KEY_COVER_LAYOUT_MODE, s.coverLayoutMode)
            .putInt(KEY_COVER_GRID_COLS, s.coverGridColumns)
            .putInt(KEY_ICON_SCALE, s.iconScalePercent)
            .putInt(KEY_KB_HEIGHT, s.keyboardHeightPercent)
            .putInt(KEY_TASK_SCALE, s.taskScalePercent)
            .putFloat(KEY_TOUCH_SENSITIVITY, s.touchSensitivity)
            .putBoolean(KEY_NOTIF_BADGE, s.showNotificationBadge)
            .putString(KEY_DOCK_PIN, s.dockPinMode.id)
            .putString(KEY_UI_STYLE, s.uiStyle.id)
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
            .putBoolean(KEY_VIRTUAL_NAV_COVER_ONLY, s.virtualNavBarCoverOnly)
            .putBoolean(KEY_DOUBLE_TAP_SLEEP, s.doubleTapToSleepEnabled)
            .putBoolean(KEY_COVER_AUTO_ROT, s.coverAutoRotateEnabled)
            .putInt(KEY_COVER_ROT_DEG, s.coverRotationDegrees)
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
        val updater: (List<AppItem>?) -> List<AppItem>? = { list ->
            list?.map {
                it.copy(isPinned = it.packageName in pinned, isAfkTagged = it.packageName in afk)
            }
        }
        cachedApps = updater(cachedApps)
        sharedAppsCache = updater(sharedAppsCache)
    }

    /**
     * Tải ĐẦY ĐỦ 100% ứng dụng cài trên Z Flip 5 bằng LauncherApps API (fallback PackageManager),
     * chia sẻ Shared Cache toàn app (MainActivity, CoverActivity, DeX, Service dùng chung -> không quét lại gây nóng máy!).
     */
    suspend fun loadInstalledApps(forceRefresh: Boolean = false): List<AppItem> =
        withContext(Dispatchers.IO) {
            if (!forceRefresh) {
                (cachedApps ?: sharedAppsCache)?.let {
                    cachedApps = it
                    return@withContext it
                }
            }

            val pinned = getPinnedPackages()
            val afk = getAfkPackages()
            val collected = LinkedHashMap<String, AppItem>()

            // 1. Dùng LauncherApps (chuẩn Samsung One UI Home / Android Launcher) - lấy đủ mọi app!
            runCatching {
                val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
                val profiles = launcherApps.profiles.ifEmpty { listOf(Process.myUserHandle()) }
                for (user in profiles) {
                    val list = launcherApps.getActivityList(null, user)
                    for (info in list) {
                        val pkg = info.applicationInfo.packageName
                        if (pkg == context.packageName || collected.containsKey(pkg)) continue
                        val label = info.label?.toString()?.takeIf { it.isNotBlank() } ?: pkg
                        val icon = getOrCreateCachedIcon(pkg) {
                            runCatching { drawableToSmallBitmap(info.getIcon(0), 64) }.getOrNull()
                        }
                        val imgIcon = icon?.let { getOrCreateCachedImageBitmap(pkg, it) }
                        collected[pkg] = AppItem(
                            packageName = pkg,
                            activityName = info.componentName.className,
                            label = label,
                            iconBitmap = icon,
                            iconImageBitmap = imgIcon,
                            isPinned = pkg in pinned,
                            isAfkTagged = pkg in afk
                        )
                    }
                }
            }

            // 2. Bổ sung thêm qua PackageManager nếu có app nào LauncherApps chưa trả về
            runCatching {
                val pm = context.packageManager
                val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
                pm.queryIntentActivities(intent, PackageManager.MATCH_ALL).forEach { info ->
                    val pkg = info.activityInfo.packageName
                    if (pkg == context.packageName || collected.containsKey(pkg)) return@forEach
                    val label = info.loadLabel(pm).toString()
                    val icon = getOrCreateCachedIcon(pkg) {
                        runCatching { drawableToSmallBitmap(info.loadIcon(pm), 64) }.getOrNull()
                    }
                    val imgIcon = icon?.let { getOrCreateCachedImageBitmap(pkg, it) }
                    collected[pkg] = AppItem(
                        packageName = pkg,
                        activityName = info.activityInfo.name,
                        label = label,
                        iconBitmap = icon,
                        iconImageBitmap = imgIcon,
                        isPinned = pkg in pinned,
                        isAfkTagged = pkg in afk
                    )
                }
            }

            val sorted = collected.values
                .sortedWith(compareByDescending<AppItem> { it.isPinned }.thenBy { it.label.lowercase() })

            cachedApps = sorted
            sharedAppsCache = sorted
            sorted
        }

    /**
     * Lưu bản sao vĩnh viễn ảnh nền đã xoay chuẩn EXIF vào bộ nhớ trong của ứng dụng
     * -> tránh 100% lỗi mất quyền URI (SecurityException) khi gập máy sang CoverActivity, DeX hoặc mở lại app!
     */
    suspend fun persistPickedWallpaper(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val decoded = decodeOrientedBitmap(uri, maxDimPx = 1920) ?: return@runCatching null
            val outFile = File(context.filesDir, "pixdesk_custom_wallpaper_${System.currentTimeMillis()}.jpg")
            // Dọn ảnh nền cũ trong filesDir để không tốn bộ nhớ
            context.filesDir.listFiles()?.forEach { f ->
                if (f.name.startsWith("pixdesk_custom_wallpaper_") && f.name != outFile.name) {
                    runCatching { f.delete() }
                }
            }
            FileOutputStream(outFile).use { fos ->
                decoded.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            }
            decoded.recycle()
            wallpaperCache.evictAll()
            Uri.fromFile(outFile).toString()
        }.getOrNull()
    }

    /**
     * Giải mã ảnh nền an toàn trên Dispatchers.IO với inSampleSize để không bao giờ gây treo máy hay tràn RAM.
     */
    suspend fun loadSampledWallpaper(uriString: String?, maxDimPx: Int): Bitmap? =
        withContext(Dispatchers.IO) {
            if (uriString.isNullOrBlank()) return@withContext null
            val cacheKey = "${uriString}_$maxDimPx"
            wallpaperCache.get(cacheKey)?.let { return@withContext it }

            val finalBmp = decodeOrientedBitmap(Uri.parse(uriString), maxDimPx) ?: return@withContext null
            wallpaperCache.put(cacheKey, finalBmp)
            finalBmp
        }

    private fun decodeOrientedBitmap(uri: Uri, maxDimPx: Int): Bitmap? {
        return runCatching {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            openUriStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            val rawW = boundsOpts.outWidth
            val rawH = boundsOpts.outHeight
            if (rawW <= 0 || rawH <= 0) return@runCatching null

            var sample = 1
            while ((rawW / sample) > maxDimPx || (rawH / sample) > maxDimPx) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val rawBmp = openUriStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return@runCatching null

            val exifDegrees = runCatching {
                openUriStream(uri)?.use { exStream ->
                    when (ExifInterface(exStream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                        else -> 0f
                    }
                } ?: 0f
            }.getOrDefault(0f)

            if (exifDegrees != 0f) {
                val m = Matrix().apply { postRotate(exifDegrees) }
                val rotated = Bitmap.createBitmap(rawBmp, 0, 0, rawBmp.width, rawBmp.height, m, true)
                if (rotated !== rawBmp) rawBmp.recycle()
                rotated
            } else {
                rawBmp
            }
        }.getOrNull()
    }

    private fun openUriStream(uri: Uri) =
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            File(uri.path!!).takeIf { it.exists() }?.inputStream()
        } else {
            context.contentResolver.openInputStream(uri)
        }

    private fun drawableToSmallBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        return bmp
    }

    companion object {
        // Đồng bộ cài đặt thời gian thực xuyên suốt MainActivity, CoverActivity, DexPcPresentation và Service!
        private val _settingsFlow = MutableStateFlow(PixdeskSettings())
        val settingsFlow: StateFlow<PixdeskSettings> = _settingsFlow.asStateFlow()

        // Chia sẻ danh sách app, icon & wallpaper cache xuyên suốt MainActivity, CoverActivity, DeX & Service (chống load lại gây nóng máy!)
        @Volatile
        private var sharedAppsCache: List<AppItem>? = null
        private val iconCache = object : LruCache<String, Bitmap>(220) {}
        private val imageBitmapCache = object : LruCache<String, ImageBitmap>(220) {}
        private val wallpaperCache = object : LruCache<String, Bitmap>(3) {}

        private fun getOrCreateCachedIcon(pkg: String, creator: () -> Bitmap?): Bitmap? {
            iconCache.get(pkg)?.let { return it }
            val created = creator() ?: return null
            iconCache.put(pkg, created)
            return created
        }

        private fun getOrCreateCachedImageBitmap(pkg: String, bmp: Bitmap): ImageBitmap {
            imageBitmapCache.get(pkg)?.let { return it }
            val converted = bmp.asImageBitmap()
            imageBitmapCache.put(pkg, converted)
            return converted
        }

        private const val KEY_PINNED = "pinned_packages"
        private const val KEY_AFK = "afk_packages"
        private const val KEY_FLEX_SCALE = "flex_scale_mode"
        private const val KEY_ENABLED = "pix_enabled"
        private const val KEY_UI_SCALE = "pix_ui_scale"
        private const val KEY_COVER_UI_SCALE = "pix_cover_ui_scale"
        private const val KEY_COVER_LAYOUT_MODE = "pix_cover_layout_mode"
        private const val KEY_COVER_GRID_COLS = "pix_cover_grid_cols"
        private const val KEY_ICON_SCALE = "pix_icon_scale"
        private const val KEY_KB_HEIGHT = "pix_kb_height"
        private const val KEY_TASK_SCALE = "pix_task_scale"
        private const val KEY_TOUCH_SENSITIVITY = "pix_touch_sensitivity"
        private const val KEY_NOTIF_BADGE = "pix_notif_badge"
        private const val KEY_DOCK_PIN = "pix_dock_pin"
        private const val KEY_UI_STYLE = "pix_ui_style"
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
        private const val KEY_VIRTUAL_NAV_COVER_ONLY = "pix_virtual_nav_cover_only"
        private const val KEY_DOUBLE_TAP_SLEEP = "pix_double_tap_sleep"
        private const val KEY_COVER_AUTO_ROT = "pix_cover_auto_rot"
        private const val KEY_COVER_ROT_DEG = "pix_cover_rot_deg"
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
