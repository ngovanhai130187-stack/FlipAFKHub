package com.flipafk.hub.dex

import android.content.Context
import android.content.pm.ActivityInfo
import android.view.Display
import com.flipafk.hub.model.AppItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Bộ lọc ứng dụng cho Samsung DeX (V1.2.2 — Khắc phục triệt để lỗi V1.2.1 ẩn nhầm ứng dụng!):
 * - TUYỆT ĐỐI KHÔNG dùng `ActivityManager.isActivityStartAllowedOnDisplay()` để ẩn ứng dụng người dùng
 *   (trên One UI Galaxy Z Flip 5 API này trả về `false` với hầu hết app dù `DexDesktopActivity` hoặc ADB mở chạy bình thường!).
 * - CHỈ lọc bỏ các gói hệ thống nội bộ vốn chỉ chạy trên màn hình điện thoại/màn phụ (Pixdesk, Good Lock,
 *   MultiStar, One UI Home, AOD, SIM Toolkit, SetupWizard, Activity không exported).
 * - Tự động dọn sạch danh sách chặn cũ từng bị lưu nhầm ở V1.2.1 để 100% ứng dụng của người dùng xuất hiện lại ngay!
 */
object DexAppCompatibilityFilter {

    private const val PREFS_NAME = "pixdesk_dex_compat_filter"
    private const val KEY_MIGRATED_V122 = "migrated_clear_false_blocks_v122"
    private const val KEY_BLOCKED_PREFIX = "blocked_pkgs_d_"

    private val _revisionFlow = MutableStateFlow(0L)
    val revisionFlow: StateFlow<Long> = _revisionFlow.asStateFlow()

    @Volatile
    private var migratedV122Once: Boolean = false

    private val intrinsicPhoneOnlyExact = setOf(
        "com.flipafk.hub",
        "com.sec.android.app.launcher",
        "com.android.launcher",
        "com.android.launcher3",
        "com.google.android.apps.nexuslauncher",
        "com.samsung.android.app.aodservice",
        "com.samsung.android.app.dressroom",
        "com.samsung.android.themestore",
        "com.samsung.android.themecenter",
        "com.samsung.android.dynamiclock",
        "com.samsung.android.goodlock",
        "com.samsung.android.multistar",
        "com.samsung.systemui.lockstar",
        "com.samsung.android.pluginrecents",
        "com.samsung.android.sidegesturepad",
        "com.samsung.android.onehandoperation",
        "com.samsung.android.bixbyvision.framework",
        "com.samsung.android.visionintelligence",
        "com.samsung.android.app.cameraassistant",
        "com.android.stk",
        "com.android.stk2",
        "com.android.emergency",
        "com.android.systemui",
        "com.google.android.setupwizard",
        "com.sec.android.app.SecSetupWizard",
        "com.samsung.android.app.subscreen",
        "com.samsung.android.biometrics.app.setting",
        "com.android.wallpaper.livepicker"
    )

    private val intrinsicPhoneOnlyKeywords = listOf(
        "goodlock",
        "multistar",
        "lockstar",
        "navstar",
        "quickstar",
        "clockface",
        "homeup",
        "themepark",
        "wonderland",
        "keys_cafe",
        "keyscafe",
        "coverlauncher",
        "coverscreen",
        "subscreen",
        "aodservice",
        "livewallpaper",
        "simtoolkit",
        "setupwizard"
    )

    /** Hàm thuần (JVM testable): kiểm tra gói hệ thống vốn chỉ dành riêng cho màn hình điện thoại / màn ngoài Flex. */
    fun isIntrinsicPhoneOnlyPackage(packageName: String): Boolean {
        val pkg = packageName.trim().lowercase()
        if (pkg.isBlank()) return true
        if (pkg in intrinsicPhoneOnlyExact) return true
        return intrinsicPhoneOnlyKeywords.any { pkg.contains(it) }
    }

    /** Hàm thuần (JVM testable): lọc danh sách package tương thích trên DeX. */
    fun filterCompatiblePackagesPure(
        packages: List<String>,
        hiddenPackages: Set<String> = emptySet(),
        runtimeBlockedPackages: Set<String> = emptySet()
    ): List<String> {
        return packages.filter { pkg ->
            pkg !in hiddenPackages &&
                pkg !in runtimeBlockedPackages &&
                !isIntrinsicPhoneOnlyPackage(pkg)
        }
    }

    private fun ensureClearedLegacyV121FalseBlocks(context: Context) {
        if (migratedV122Once) return
        migratedV122Once = true
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_MIGRATED_V122, false)) {
            prefs.edit().clear().putBoolean(KEY_MIGRATED_V122, true).apply()
            _revisionFlow.value = _revisionFlow.value + 1L
        }
    }

    fun getBlockedPackagesForDisplay(context: Context, displayId: Int): Set<String> {
        ensureClearedLegacyV121FalseBlocks(context)
        if (displayId == Display.DEFAULT_DISPLAY || displayId == Display.INVALID_DISPLAY) return emptySet()
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getStringSet("$KEY_BLOCKED_PREFIX$displayId", emptySet())?.toSet() ?: emptySet()
    }

    /** Giữ chữ ký tương thích nhưng KHÔNG tự ẩn nhầm ứng dụng người dùng chỉ vì 1 lần chưa có ADB. */
    fun recordBlockedOnDisplay(context: Context, displayId: Int, packageName: String) {
        ensureClearedLegacyV121FalseBlocks(context)
        if (isIntrinsicPhoneOnlyPackage(packageName)) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val key = "$KEY_BLOCKED_PREFIX$displayId"
            val updated = (prefs.getStringSet(key, emptySet()) ?: emptySet()).toMutableSet()
            if (updated.add(packageName)) {
                prefs.edit().putStringSet(key, updated).apply()
                _revisionFlow.value = _revisionFlow.value + 1L
            }
        }
    }

    fun clearBlockedForDisplay(context: Context, displayId: Int) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove("$KEY_BLOCKED_PREFIX$displayId").apply()
        _revisionFlow.value = _revisionFlow.value + 1L
    }

    fun clearAllBlocked(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putBoolean(KEY_MIGRATED_V122, true).apply()
        _revisionFlow.value = _revisionFlow.value + 1L
    }

    /**
     * Lọc danh sách ứng dụng hiển thị trên Samsung DeX:
     * - Bỏ app ẩn, app nội bộ điện thoại/Good Lock/Launcher và Activity không exported.
     * - KHÔNG dùng `isActivityStartAllowedOnDisplay()` để ẩn nhầm ứng dụng hợp lệ của người dùng!
     */
    fun filterAppsForExternalDex(
        context: Context,
        apps: List<AppItem>,
        externalDisplayId: Int,
        hiddenPackages: Set<String> = emptySet()
    ): List<AppItem> {
        ensureClearedLegacyV121FalseBlocks(context)
        if (apps.isEmpty()) return emptyList()
        val pm = context.packageManager

        return apps.filter { app ->
            val pkg = app.packageName
            if (pkg in hiddenPackages || isIntrinsicPhoneOnlyPackage(pkg)) {
                return@filter false
            }
            val launchIntent = pm.getLaunchIntentForPackage(pkg) ?: return@filter false
            val actInfo = runCatching { pm.resolveActivity(launchIntent, 0)?.activityInfo }.getOrNull()
                ?: return@filter false
            if (!actInfo.exported) return@filter false
            // Cho phép mọi ứng dụng thực sự khởi chạy được (chỉ loại Activity hệ thống không có giao diện)
            actInfo.launchMode != ActivityInfo.LAUNCH_SINGLE_INSTANCE ||
                !pkg.startsWith("com.samsung.android.app.")
        }
    }
}
