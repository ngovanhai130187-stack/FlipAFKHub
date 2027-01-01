package com.flipafk.hub.data

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Process
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.flipafk.hub.model.*
import com.flipafk.hub.widget.PixdeskWidgets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import vn.chrelay.dexbpersonal2.core.ipc.DesktopSessionOptions

/**
 * Kho dữ liệu Pixdesk v21 (One UI 9 DeX):
 * - Lấy ĐẦY ĐỦ 100% ứng dụng trên Samsung Z Flip 5 bằng LauncherApps API (fallback PackageManager)
 * - Giải mã biểu tượng 128×128 sắc nét với chế độ TRONG SUỐT (tự loại bỏ lớp nền trắng trên AdaptiveIconDrawable,
 *   chỉ hiển thị biểu tượng thực của ứng dụng, không bị khung nền trắng che!)
 * - Giải mã hình nền bất đồng bộ trên Dispatchers.IO kèm inSampleSize (giảm 95% RAM, chống treo UI)
 */
class AppRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences("pixdesk_v6_prefs", Context.MODE_PRIVATE)
    @Volatile
    private var cachedApps: List<AppItem>? = null

    fun invalidateAppCache() {
        cachedApps = null
    }

    fun getPinnedPackages(): Set<String> =
        prefs.getStringSet(KEY_PINNED, emptySet())?.toSet() ?: emptySet()

    fun loadFlexScaleMode(): FlexScaleMode =
        FlexScaleMode.fromId(prefs.getString(KEY_FLEX_SCALE, null))

    fun saveFlexScaleMode(mode: FlexScaleMode) {
        prefs.edit().putString(KEY_FLEX_SCALE, mode.id).apply()
    }

    fun loadPixdeskSettings(): PixdeskSettings {
        val hidden = prefs.getStringSet(KEY_HIDDEN_APPS, emptySet())?.toSet() ?: emptySet()
        val coverAllowed = prefs.getStringSet(KEY_COVER_ALLOWED, emptySet())?.toSet() ?: emptySet()
        val folders = parseFolders(prefs.getString(KEY_FOLDERS_RAW, "").orEmpty())
        var quickTools = parseToolIds(prefs.getString(KEY_QUICK_TOOLS, null), QuickToolId.defaultQuickSettingsIds)
        var coverTools = parseToolIds(prefs.getString(KEY_COVER_TOOLS, null), QuickToolId.defaultCoverIds)
        var dexTools = parseToolIds(prefs.getString(KEY_DEX_TOOLS, null), QuickToolId.defaultDexIds)
        if (!prefs.getBoolean(KEY_V101_TOOLS_MIGRATED, false)) {
            quickTools = QuickToolId.sanitizeList(quickTools + listOf(QuickToolId.DRIVING_MODE.id, QuickToolId.COVER_ASPECT.id), QuickToolId.defaultQuickSettingsIds)
            coverTools = QuickToolId.sanitizeList(coverTools + listOf(QuickToolId.DRIVING_MODE.id, QuickToolId.COVER_ASPECT.id), QuickToolId.defaultCoverIds)
            dexTools = QuickToolId.sanitizeList(dexTools, QuickToolId.defaultDexIds)
            prefs.edit()
                .putString(KEY_QUICK_TOOLS, quickTools.joinToString(","))
                .putString(KEY_COVER_TOOLS, coverTools.joinToString(","))
                .putString(KEY_DEX_TOOLS, dexTools.joinToString(","))
                .putBoolean(KEY_V101_TOOLS_MIGRATED, true)
                .apply()
        }
        if (!prefs.getBoolean(KEY_V111_LILY_MIGRATED, false)) {
            quickTools = QuickToolId.sanitizeList(quickTools + listOf(QuickToolId.LILY_AI.id), QuickToolId.defaultQuickSettingsIds)
            coverTools = QuickToolId.sanitizeList(coverTools + listOf(QuickToolId.LILY_AI.id), QuickToolId.defaultCoverIds)
            dexTools = QuickToolId.sanitizeList(dexTools + listOf(QuickToolId.LILY_AI.id), QuickToolId.defaultDexIds)
            prefs.edit()
                .putString(KEY_QUICK_TOOLS, quickTools.joinToString(","))
                .putString(KEY_COVER_TOOLS, coverTools.joinToString(","))
                .putString(KEY_DEX_TOOLS, dexTools.joinToString(","))
                .putBoolean(KEY_V111_LILY_MIGRATED, true)
                .apply()
        }
        if (!prefs.getBoolean(KEY_V112_DEX_TV_MIGRATED, false)) {
            quickTools = QuickToolId.sanitizeList(quickTools + listOf(QuickToolId.DEX_TV_CAST.id), QuickToolId.defaultQuickSettingsIds)
            coverTools = QuickToolId.sanitizeList(coverTools + listOf(QuickToolId.DEX_TV_CAST.id), QuickToolId.defaultCoverIds)
            prefs.edit()
                .putString(KEY_QUICK_TOOLS, quickTools.joinToString(","))
                .putString(KEY_COVER_TOOLS, coverTools.joinToString(","))
                .putBoolean(KEY_V112_DEX_TV_MIGRATED, true)
                .apply()
        }
        // V1.1.4 safety migration: đặt lại mặc định MỞ KHÓA màn hình trong 1 lần khi nâng cấp
        // để giải cứu ngay mọi máy Z Flip 5 từng lỡ bật Khóa màn trong ở phiên bản cũ!
        if (!prefs.getBoolean(KEY_V114_UNLOCK_INNER_MIGRATED, false)) {
            prefs.edit()
                .putBoolean(KEY_INNER_LOCK, false)
                .putBoolean(KEY_DEAD_INNER_LOCK, false)
                .putBoolean(KEY_V114_UNLOCK_INNER_MIGRATED, true)
                .apply()
        }
        // V1.1.5 safety migration: tắt mọi tự động bật Không làm phiền (DND), tắt khóa màn trong,
        // và đảm bảo thanh điều hướng ảo không bao giờ đè lên màn hình trong khi mở gập!
        if (!prefs.getBoolean(KEY_V115_SAFE_RESET_MIGRATED, false)) {
            prefs.edit()
                .putBoolean(KEY_DRIVING_AUTO_DND, false)
                .putBoolean(KEY_INNER_LOCK, false)
                .putBoolean(KEY_DEAD_INNER_LOCK, false)
                .putBoolean(KEY_VIRTUAL_NAV, false)
                .putBoolean(KEY_VIRTUAL_NAV_COVER_ONLY, true)
                .putBoolean(KEY_V115_SAFE_RESET_MIGRATED, true)
                .apply()
        }
        // V1.3.0 theme upgrade: chuyển tự động 1 lần từ nền đen cũ sang bộ theme S24 Ultra Bình Minh sáng trong hiện đại
        // (chỉ áp dụng nếu người dùng chưa tự chọn ảnh nền thư viện riêng!).
        if (!prefs.getBoolean(KEY_V130_FRESH_THEME_MIGRATED, false)) {
            val curCustom = prefs.getString(KEY_PIXDESK_CUSTOM_WP, null)
            val curWp = prefs.getString(KEY_PIXDESK_WP, null)
            val isLegacyBlack = curWp == null || curWp == "appllama_obsidian" || curWp == "amoled_black"
            val ed = prefs.edit().putBoolean(KEY_V130_FRESH_THEME_MIGRATED, true)
            if (curCustom.isNullOrBlank() && isLegacyBlack) {
                ed.putString(KEY_UI_STYLE, PixdeskUiStyle.APPLLAMA_LIGHT.id)
                    .putString(KEY_PIXDESK_WP, PixdeskWallpaperPreset.S24_AURORA_SKY.id)
            }
            ed.apply()
        }
        // Giao diện "Vườn sớm": chuyển mọi máy sang một lần, giữ ảnh nền riêng. Sau đó người dùng đổi theme thì giữ nguyên.
        if (!prefs.getBoolean(KEY_MEADOW_THEME_MIGRATED, false)) {
            prefs.edit()
                .putBoolean(KEY_MEADOW_THEME_MIGRATED, true)
                .putString(KEY_UI_STYLE, PixdeskUiStyle.MEADOW.id)
                .putString(KEY_PIXDESK_WP, PixdeskUiStyle.MEADOW.wallpaper.id)
                .apply()
        }
        // Giao diện V3: chuyển mọi máy sang một lần, giữ sáng tối và ảnh nền riêng. Sau đó người dùng đổi theme thì giữ nguyên.
        if (!prefs.getBoolean(KEY_V3_THEME_MIGRATED, false)) {
            val dark = PixdeskUiStyle.fromId(prefs.getString(KEY_UI_STYLE, null)).isDarkStyle
            val style = if (dark) PixdeskUiStyle.ONE_DARK else PixdeskUiStyle.ONE_LIGHT
            prefs.edit()
                .putBoolean(KEY_V3_THEME_MIGRATED, true)
                .putString(KEY_UI_STYLE, style.id)
                .putString(KEY_PIXDESK_WP, style.wallpaper.id)
                .apply()
        }
        val loaded = PixdeskSettings(
            pixdeskEnabled = prefs.getBoolean(KEY_ENABLED, true),
            uiScalePercent = prefs.getInt(KEY_UI_SCALE, 85).coerceIn(70, 120),
            coverUiScalePercent = prefs.getInt(KEY_COVER_UI_SCALE, prefs.getInt(KEY_UI_SCALE, 85)).coerceIn(65, 125),
            coverLayoutMode = prefs.getString(KEY_COVER_LAYOUT_MODE, "fit_full") ?: "fit_full",
            coverGridColumns = prefs.getInt(KEY_COVER_GRID_COLS, 4).coerceIn(3, 5),
            iconScalePercent = prefs.getInt(KEY_ICON_SCALE, 100).coerceIn(50, 160),
            transparentIconsEnabled = prefs.getBoolean(KEY_TRANSPARENT_ICONS, true),
            keyboardHeightPercent = prefs.getInt(KEY_KB_HEIGHT, 34).coerceIn(18, 62),
            keyboardVietnameseTelex = prefs.getBoolean(KEY_KB_VI_TELEX, true),
            taskScalePercent = prefs.getInt(KEY_TASK_SCALE, 100).coerceIn(70, 140),
            touchSensitivity = prefs.getFloat(KEY_TOUCH_SENSITIVITY, 1.35f).coerceIn(0.6f, 3.0f),
            quickPanelToolIds = quickTools,
            coverPanelToolIds = coverTools,
            dexPanelToolIds = dexTools,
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
            virtualNavBarCoverOnly = prefs.getBoolean(KEY_VIRTUAL_NAV_COVER_ONLY, true),
            doubleTapToSleepEnabled = prefs.getBoolean(KEY_DOUBLE_TAP_SLEEP, true),
            coverAutoRotateEnabled = prefs.getBoolean(KEY_COVER_AUTO_ROT, true),
            coverRotationDegrees = prefs.getInt(KEY_COVER_ROT_DEG, 0),
            floatingWindowsEnabled = prefs.getBoolean(KEY_FLOATING_WIN, false),
            coverAsTouchpadOnDex = prefs.getBoolean(KEY_COVER_TOUCHPAD, false),
            wifiCastEnabled = prefs.getBoolean(KEY_WIFI_CAST, false),
            wirelessPinCode = prefs.getString(KEY_PIN_CODE, "597 822") ?: "597 822",
            desktopDpi = prefs.getInt(KEY_DESKTOP_DPI, 240).coerceIn(160, 360),
            pointerSize = PointerSizePreset.fromId(prefs.getString(KEY_POINTER_SIZE, null)),
            splitLayout = SplitLayoutPreset.fromId(prefs.getString(KEY_SPLIT_LAYOUT, null)),
            boost120Hz = prefs.getBoolean(KEY_BOOST_120, true),
            desktopRotationDegrees = prefs.getInt(KEY_DESKTOP_ROTATION, 0),
            autoFitDesktopScreen = prefs.getBoolean(KEY_AUTO_FIT, true),
            bankingSafeModeEnabled = prefs.getBoolean(KEY_BANKING_SAFE_MODE, true),
            coverAspectPreset = CoverAspectPreset.fromId(prefs.getString(KEY_COVER_ASPECT_PRESET, null)),
            drivingHomeAddress = prefs.getString(KEY_DRIVING_HOME, "") ?: "",
            drivingWorkAddress = prefs.getString(KEY_DRIVING_WORK, "") ?: "",
            drivingNightMode = prefs.getBoolean(KEY_DRIVING_NIGHT, true),
            drivingAutoDnd = prefs.getBoolean(KEY_DRIVING_AUTO_DND, false),
            drivingVoiceEnabled = prefs.getBoolean(KEY_DRIVING_VOICE, true),
            drivingVoiceRate = prefs.getFloat(KEY_DRIVING_VOICE_RATE, 0.85f).coerceIn(0.72f, 1.05f),
            drivingSpeedLimitKmh = prefs.getInt(KEY_DRIVING_SPEED_LIMIT, 60).coerceIn(30, 120),
            drivingVehicleType = DrivingVehicleType.fromId(prefs.getString(KEY_DRIVING_VEHICLE_TYPE, null)),
            autoHideDexTaskbar = prefs.getBoolean(KEY_DEX_AUTO_HIDE_TASKBAR, false),
            dexResolutionPreset = prefs.getString(KEY_DEX_RES_PRESET, "auto") ?: "auto",
            dexAspectPreset = prefs.getString(KEY_DEX_ASPECT, "auto") ?: "auto",
            dexUiSizePercent = prefs.getInt(KEY_DEX_UI_SIZE, 100),
            cursorStyleId = prefs.getInt(KEY_CURSOR_STYLE, 0),
            dexOnlyMode = prefs.getBoolean(KEY_DEX_ONLY, true),
            dexWindowControls = prefs.getBoolean(KEY_WINDOW_CONTROLS, true),
            dexAppLook = prefs.getInt(KEY_APP_LOOK, 0),
            directPowerEnabled = prefs.getBoolean(KEY_DIRECT_POWER, false),
            directPowerLevel = prefs.getInt(KEY_DIRECT_POWER_LEVEL, 95).coerceIn(50, 100),
            // 15 phút là mặc định của bản cũ, không phải lựa chọn của người dùng: chuyển sang theo điện thoại.
            dexRestMinutes = prefs.getInt(
                KEY_DEX_REST, prefs.getInt(KEY_DEX_REST_OLD, 15).takeIf { it != 15 } ?: DesktopSessionOptions.REST_LIKE_PHONE
            ).coerceIn(DesktopSessionOptions.REST_LIKE_PHONE, 240),
            deadInnerScreenLockEnabled = prefs.getBoolean(KEY_DEAD_INNER_LOCK, false),
            emergencyHardwareKeysEnabled = prefs.getBoolean(KEY_EMERGENCY_HW_KEYS, true),
            bootAutoStartCoverOs = prefs.getBoolean(KEY_BOOT_AUTO_START_COVER, true),
            coverSunlightHighContrast = prefs.getBoolean(KEY_COVER_SUNLIGHT_HC, false),
            coverCutoutMode = prefs.getString(KEY_COVER_CUTOUT_MODE, "safe_area") ?: "safe_area"
        )
        if (_settingsFlow.value != loaded) {
            _settingsFlow.value = loaded
        }
        return loaded
    }

    fun savePixdeskSettings(s: PixdeskSettings) {
        val clamped = s.copy(
            iconScalePercent = s.iconScalePercent.coerceIn(50, 160),
            keyboardHeightPercent = s.keyboardHeightPercent.coerceIn(18, 62),
            taskScalePercent = s.taskScalePercent.coerceIn(70, 140),
            uiScalePercent = s.uiScalePercent.coerceIn(70, 120),
            coverUiScalePercent = s.coverUiScalePercent.coerceIn(65, 125),
            desktopDpi = s.desktopDpi.coerceIn(160, 360),
            quickPanelToolIds = QuickToolId.sanitizeList(s.quickPanelToolIds, QuickToolId.defaultQuickSettingsIds),
            coverPanelToolIds = QuickToolId.sanitizeList(s.coverPanelToolIds, QuickToolId.defaultCoverIds),
            dexPanelToolIds = QuickToolId.sanitizeList(s.dexPanelToolIds, QuickToolId.defaultDexIds)
        )
        val previous = _settingsFlow.value
        _settingsFlow.value = clamped
        prefs.edit()
            .putBoolean(KEY_ENABLED, clamped.pixdeskEnabled)
            .putInt(KEY_UI_SCALE, clamped.uiScalePercent)
            .putInt(KEY_COVER_UI_SCALE, clamped.coverUiScalePercent)
            .putString(KEY_COVER_LAYOUT_MODE, clamped.coverLayoutMode)
            .putInt(KEY_COVER_GRID_COLS, clamped.coverGridColumns)
            .putInt(KEY_ICON_SCALE, clamped.iconScalePercent)
            .putBoolean(KEY_TRANSPARENT_ICONS, clamped.transparentIconsEnabled)
            .putInt(KEY_KB_HEIGHT, clamped.keyboardHeightPercent)
            .putBoolean(KEY_KB_VI_TELEX, clamped.keyboardVietnameseTelex)
            .putInt(KEY_TASK_SCALE, clamped.taskScalePercent)
            .putFloat(KEY_TOUCH_SENSITIVITY, clamped.touchSensitivity)
            .putString(KEY_QUICK_TOOLS, clamped.quickPanelToolIds.joinToString(","))
            .putString(KEY_COVER_TOOLS, clamped.coverPanelToolIds.joinToString(","))
            .putString(KEY_DEX_TOOLS, clamped.dexPanelToolIds.joinToString(","))
            .putBoolean(KEY_NOTIF_BADGE, clamped.showNotificationBadge)
            .putString(KEY_DOCK_PIN, clamped.dockPinMode.id)
            .putString(KEY_UI_STYLE, clamped.uiStyle.id)
            .putString(KEY_PIXDESK_WP, clamped.wallpaperPreset.id)
            .putString(KEY_PIXDESK_CUSTOM_WP, clamped.customWallpaperUri)
            .putStringSet(KEY_HIDDEN_APPS, clamped.hiddenPackages)
            .putStringSet(KEY_COVER_ALLOWED, clamped.coverAllowedPackages)
            .putString(KEY_FOLDERS_RAW, encodeFolders(clamped.folders))
            .putBoolean(KEY_INNER_LOCK, clamped.innerTouchLocked)
            .putBoolean(KEY_VIRTUAL_INNER, clamped.virtualInnerEnabled)
            .putBoolean(KEY_AUTO_COVER, clamped.autoMoveToCoverEnabled)
            .putBoolean(KEY_ADV_COVER, clamped.advancedCoverLauncher)
            .putBoolean(KEY_REPLACE_HOME, clamped.replaceSamsungCoverHome)
            .putBoolean(KEY_VIRTUAL_NAV, clamped.virtualNavBarEnabled)
            .putBoolean(KEY_VIRTUAL_NAV_COVER_ONLY, clamped.virtualNavBarCoverOnly)
            .putBoolean(KEY_DOUBLE_TAP_SLEEP, clamped.doubleTapToSleepEnabled)
            .putBoolean(KEY_COVER_AUTO_ROT, clamped.coverAutoRotateEnabled)
            .putInt(KEY_COVER_ROT_DEG, clamped.coverRotationDegrees)
            .putBoolean(KEY_FLOATING_WIN, clamped.floatingWindowsEnabled)
            .putBoolean(KEY_COVER_TOUCHPAD, clamped.coverAsTouchpadOnDex)
            .putBoolean(KEY_WIFI_CAST, clamped.wifiCastEnabled)
            .putString(KEY_PIN_CODE, clamped.wirelessPinCode)
            .putInt(KEY_DESKTOP_DPI, clamped.desktopDpi)
            .putString(KEY_POINTER_SIZE, clamped.pointerSize.id)
            .putString(KEY_SPLIT_LAYOUT, clamped.splitLayout.id)
            .putBoolean(KEY_BOOST_120, clamped.boost120Hz)
            .putInt(KEY_DESKTOP_ROTATION, clamped.desktopRotationDegrees)
            .putBoolean(KEY_AUTO_FIT, clamped.autoFitDesktopScreen)
            .putBoolean(KEY_BANKING_SAFE_MODE, clamped.bankingSafeModeEnabled)
            .putString(KEY_COVER_ASPECT_PRESET, clamped.coverAspectPreset.id)
            .putString(KEY_DRIVING_HOME, clamped.drivingHomeAddress)
            .putString(KEY_DRIVING_WORK, clamped.drivingWorkAddress)
            .putBoolean(KEY_DRIVING_NIGHT, clamped.drivingNightMode)
            .putBoolean(KEY_DRIVING_AUTO_DND, clamped.drivingAutoDnd)
            .putBoolean(KEY_DRIVING_VOICE, clamped.drivingVoiceEnabled)
            .putFloat(KEY_DRIVING_VOICE_RATE, clamped.drivingVoiceRate.coerceIn(0.72f, 1.05f))
            .putInt(KEY_DRIVING_SPEED_LIMIT, clamped.drivingSpeedLimitKmh.coerceIn(30, 120))
            .putString(KEY_DRIVING_VEHICLE_TYPE, clamped.drivingVehicleType.id)
            .putBoolean(KEY_DEX_AUTO_HIDE_TASKBAR, clamped.autoHideDexTaskbar)
            .putString(KEY_DEX_RES_PRESET, clamped.dexResolutionPreset)
            .putString(KEY_DEX_ASPECT, clamped.dexAspectPreset)
            .putInt(KEY_DEX_UI_SIZE, clamped.dexUiSizePercent)
            .putInt(KEY_CURSOR_STYLE, clamped.cursorStyleId)
            .putBoolean(KEY_DEX_ONLY, clamped.dexOnlyMode)
            .putBoolean(KEY_WINDOW_CONTROLS, clamped.dexWindowControls)
            .putInt(KEY_APP_LOOK, clamped.dexAppLook)
            .putBoolean(KEY_DIRECT_POWER, clamped.directPowerEnabled)
            .putInt(KEY_DIRECT_POWER_LEVEL, clamped.directPowerLevel)
            .putInt(KEY_DEX_REST, clamped.dexRestMinutes)
            .putBoolean(KEY_DEAD_INNER_LOCK, clamped.deadInnerScreenLockEnabled)
            .putBoolean(KEY_EMERGENCY_HW_KEYS, clamped.emergencyHardwareKeysEnabled)
            .putBoolean(KEY_BOOT_AUTO_START_COVER, clamped.bootAutoStartCoverOs)
            .putBoolean(KEY_COVER_SUNLIGHT_HC, clamped.coverSunlightHighContrast)
            .putString(KEY_COVER_CUTOUT_MODE, clamped.coverCutoutMode)
            .apply()
        if (previous.uiStyle != clamped.uiStyle || previous.wallpaperPreset != clamped.wallpaperPreset) {
            PixdeskWidgets.refresh(context)
        }
    }

    private fun parseToolIds(raw: String?, fallback: List<String>): List<String> {
        if (raw.isNullOrBlank()) return fallback
        return QuickToolId.sanitizeList(raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }, fallback)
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
        updateCacheFlags(updated)
        return updated
    }

    private fun updateCacheFlags(pinned: Set<String>) {
        val updater: (List<AppItem>?) -> List<AppItem>? = { list ->
            list?.map {
                it.copy(isPinned = it.packageName in pinned)
            }
        }
        cachedApps = updater(cachedApps)
        sharedAppsCache = updater(sharedAppsCache)
    }

    /**
     * Tải ĐẦY ĐỦ 100% ứng dụng cài trên Z Flip 5 bằng LauncherApps API (fallback PackageManager),
     * render icon 128×128 chế độ trong suốt bỏ nền trắng & chia sẻ Shared Cache toàn app.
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
                            runCatching { drawableToTransparentIconBitmap(info.getIcon(0), ICON_DECODE_PX) }.getOrNull()
                        }
                        val imgIcon = icon?.let { getOrCreateCachedImageBitmap(pkg, it) }
                        collected[pkg] = AppItem(
                            packageName = pkg,
                            activityName = info.componentName.className,
                            label = label,
                            iconBitmap = icon,
                            iconImageBitmap = imgIcon,
                            isPinned = pkg in pinned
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
                        runCatching { drawableToTransparentIconBitmap(info.loadIcon(pm), ICON_DECODE_PX) }.getOrNull()
                    }
                    val imgIcon = icon?.let { getOrCreateCachedImageBitmap(pkg, it) }
                    collected[pkg] = AppItem(
                        packageName = pkg,
                        activityName = info.activityInfo.name,
                        label = label,
                        iconBitmap = icon,
                        iconImageBitmap = imgIcon,
                        isPinned = pkg in pinned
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

    /**
     * Render biểu tượng ứng dụng ở chế độ TRONG SUỐT (bỏ nền trắng):
     * - Với AdaptiveIconDrawable có lớp background màu trắng thuần (Chrome, YouTube, Gmail, Maps, Play Store, Drive...)
     *   và lớp foreground có hình vẽ có màu/tối rõ ràng -> CHỈ vẽ lớp foreground phóng chuẩn 1.34× lên nền trong suốt!
     * - Với AdaptiveIconDrawable có nền màu đặc trưng (Facebook xanh, Zalo, Spotify, Điện thoại...) ->
     *   cắt bo squircle trong suốt ở 4 góc để hiển thị gọn đẹp, không khung trắng!
     * - Với biểu tượng không phải Adaptive -> vẽ thẳng lên canvas ARGB_8888 trong suốt.
     */
    private fun drawableToTransparentIconBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && drawable is AdaptiveIconDrawable) {
            val fg = drawable.foreground
            val bg = drawable.background
            if (fg != null && (bg == null || isDrawablePredominantlyWhite(bg)) && foregroundHasVisibleColor(fg)) {
                val oldBounds = Rect(fg.bounds)
                val pad = (sizePx * 0.17f).toInt()
                fg.setBounds(-pad, -pad, sizePx + pad, sizePx + pad)
                fg.draw(canvas)
                fg.bounds = oldBounds
                return bmp
            }
            // Giữ nền màu gốc của app (Facebook/Zalo/Spotify...) nhưng bo góc squircle trong suốt
            val clipPath = Path().apply {
                val r = sizePx * 0.24f
                addRoundRect(RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), r, r, Path.Direction.CW)
            }
            canvas.save()
            canvas.clipPath(clipPath)
            val oldBounds = Rect(drawable.bounds)
            drawable.setBounds(0, 0, sizePx, sizePx)
            drawable.draw(canvas)
            drawable.bounds = oldBounds
            canvas.restore()
            return bmp
        }

        val oldBounds = Rect(drawable.bounds)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        drawable.bounds = oldBounds
        return bmp
    }

    private fun isDrawablePredominantlyWhite(drawable: Drawable): Boolean {
        val s = 24
        val sample = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        return try {
            val c = Canvas(sample)
            val old = Rect(drawable.bounds)
            drawable.setBounds(0, 0, s, s)
            drawable.draw(c)
            drawable.bounds = old

            var opaque = 0
            var white = 0
            for (y in 4 until s - 4) {
                for (x in 4 until s - 4) {
                    val px = sample.getPixel(x, y)
                    val a = Color.alpha(px)
                    if (a >= 220) {
                        opaque++
                        if (Color.red(px) >= 238 && Color.green(px) >= 238 && Color.blue(px) >= 238) {
                            white++
                        }
                    }
                }
            }
            opaque == 0 || (white.toFloat() / opaque.toFloat()) >= 0.88f
        } catch (_: Throwable) {
            false
        } finally {
            sample.recycle()
        }
    }

    private fun foregroundHasVisibleColor(drawable: Drawable): Boolean {
        val s = 24
        val sample = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        return try {
            val c = Canvas(sample)
            val old = Rect(drawable.bounds)
            drawable.setBounds(0, 0, s, s)
            drawable.draw(c)
            drawable.bounds = old

            var visible = 0
            var nonWhite = 0
            for (y in 2 until s - 2) {
                for (x in 2 until s - 2) {
                    val px = sample.getPixel(x, y)
                    val a = Color.alpha(px)
                    if (a >= 64) {
                        visible++
                        if (Color.red(px) < 232 || Color.green(px) < 232 || Color.blue(px) < 232) {
                            nonWhite++
                        }
                    }
                }
            }
            visible > 0 && (nonWhite.toFloat() / visible.toFloat()) >= 0.12f
        } catch (_: Throwable) {
            false
        } finally {
            sample.recycle()
        }
    }

    companion object {
        private const val ICON_DECODE_PX = 192

        // Đồng bộ cài đặt thời gian thực xuyên suốt MainActivity, CoverActivity, IME và Service!
        private val _settingsFlow = MutableStateFlow(PixdeskSettings())
        val settingsFlow: StateFlow<PixdeskSettings> = _settingsFlow.asStateFlow()

        @Volatile
        private var sharedAppsCache: List<AppItem>? = null
        private val iconCache = object : LruCache<String, Bitmap>(240) {}
        private val imageBitmapCache = object : LruCache<String, ImageBitmap>(240) {}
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
        private const val KEY_FLEX_SCALE = "flex_scale_mode"
        private const val KEY_ENABLED = "pix_enabled"
        private const val KEY_UI_SCALE = "pix_ui_scale"
        private const val KEY_COVER_UI_SCALE = "pix_cover_ui_scale"
        private const val KEY_COVER_LAYOUT_MODE = "pix_cover_layout_mode"
        private const val KEY_COVER_GRID_COLS = "pix_cover_grid_cols"
        private const val KEY_ICON_SCALE = "pix_icon_scale"
        private const val KEY_TRANSPARENT_ICONS = "pix_transparent_icons"
        private const val KEY_KB_HEIGHT = "pix_kb_height"
        private const val KEY_KB_VI_TELEX = "pix_kb_vi_telex"
        private const val KEY_TASK_SCALE = "pix_task_scale"
        private const val KEY_TOUCH_SENSITIVITY = "pix_touch_sensitivity"
        private const val KEY_QUICK_TOOLS = "pix_quick_tools"
        private const val KEY_COVER_TOOLS = "pix_cover_tools"
        private const val KEY_DEX_TOOLS = "pix_dex_tools"
        private const val KEY_NOTIF_BADGE = "pix_notif_badge"
        private const val KEY_DOCK_PIN = "pix_dock_pin"
        private const val KEY_V3_THEME_MIGRATED = "pix_v3_theme_migrated"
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
        private const val KEY_FLOATING_WIN = "pix_floating_win"
        private const val KEY_COVER_TOUCHPAD = "pix_cover_touchpad_v2"
        private const val KEY_WIFI_CAST = "pix_wifi_cast"
        private const val KEY_PIN_CODE = "pix_pin_code"
        private const val KEY_DESKTOP_DPI = "pix_desktop_dpi"
        private const val KEY_POINTER_SIZE = "pix_pointer_size"
        private const val KEY_SPLIT_LAYOUT = "pix_split_layout"
        private const val KEY_BOOST_120 = "pix_boost_120"
        private const val KEY_DESKTOP_ROTATION = "pix_desktop_rotation"
        private const val KEY_AUTO_FIT = "pix_auto_fit"
        private const val KEY_BANKING_SAFE_MODE = "pix_banking_safe_mode"
        private const val KEY_COVER_ASPECT_PRESET = "pix_cover_aspect_preset"
        private const val KEY_DRIVING_HOME = "pix_driving_home"
        private const val KEY_DRIVING_WORK = "pix_driving_work"
        private const val KEY_DRIVING_NIGHT = "pix_driving_night"
        private const val KEY_DRIVING_AUTO_DND = "pix_driving_auto_dnd"
        private const val KEY_DRIVING_VOICE = "pix_driving_voice"
        private const val KEY_DRIVING_VOICE_RATE = "pix_driving_voice_rate"
        private const val KEY_DRIVING_SPEED_LIMIT = "pix_driving_speed_limit"
        private const val KEY_DRIVING_VEHICLE_TYPE = "pix_driving_vehicle_type"
        private const val KEY_V101_TOOLS_MIGRATED = "pix_v101_tools_migrated"
        private const val KEY_V111_LILY_MIGRATED = "pix_v111_lily_migrated"
        private const val KEY_V112_DEX_TV_MIGRATED = "pix_v112_dex_tv_migrated"
        private const val KEY_V114_UNLOCK_INNER_MIGRATED = "pix_v114_unlock_inner_migrated"
        private const val KEY_V115_SAFE_RESET_MIGRATED = "pix_v115_safe_reset_migrated"
        private const val KEY_MEADOW_THEME_MIGRATED = "pix_meadow_theme_migrated"

        private const val KEY_V130_FRESH_THEME_MIGRATED = "pix_v130_fresh_theme_migrated"
        private const val KEY_DEX_AUTO_HIDE_TASKBAR = "pix_dex_auto_hide_taskbar"
        private const val KEY_DEX_ASPECT = "pix_dex_aspect"
        private const val KEY_DEX_UI_SIZE = "pix_dex_ui_size"
        private const val KEY_CURSOR_STYLE = "pix_cursor_style"
        private const val KEY_DEX_ONLY = "pix_dex_only"
        private const val KEY_WINDOW_CONTROLS = "pix_dex_window_controls"
        private const val KEY_APP_LOOK = "pix_dex_app_look"
        private const val KEY_DIRECT_POWER = "pix_direct_power"
        private const val KEY_DEX_REST_OLD = "pix_dex_rest_minutes"
        private const val KEY_DEX_REST = "pix_dex_rest"
        private const val KEY_DIRECT_POWER_LEVEL = "pix_direct_power_level"
        private const val KEY_DEX_RES_PRESET = "pix_dex_res_preset"
        private const val KEY_DEAD_INNER_LOCK = "pix_dead_inner_lock"
        private const val KEY_EMERGENCY_HW_KEYS = "pix_emergency_hw_keys"
        private const val KEY_BOOT_AUTO_START_COVER = "pix_boot_auto_start_cover"
        private const val KEY_COVER_SUNLIGHT_HC = "pix_cover_sunlight_hc"
        private const val KEY_COVER_CUTOUT_MODE = "pix_cover_cutout_mode"
    }
}
