package com.flipafk.hub.dex

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.view.Display
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.model.AppItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Bộ lọc tương thích ứng dụng Samsung DeX độc lập (V1.2.1):
 * - Loại bỏ tuyệt đối các ứng dụng hệ thống chỉ chạy màn điện thoại / màn ngoài Flex / Good Lock / lớp phủ.
 * - Khi chưa kết nối Gỡ lỗi Wi-Fi (ADB), tự kiểm tra `ActivityManager.isActivityStartAllowedOnDisplay` (API 29+)
 *   và bỏ qua các ứng dụng bị One UI khóa chạy trên màn hình rời -> 100% app hiển thị trên DeX đều mở độc lập được!
 * - Tự ghi nhớ và ẩn ngay lập tức bất kỳ app nào thất bại/bị chặn trên `displayId` rời (tự xóa cache khi kết nối ADB).
 */
object DexAppCompatibilityFilter {

    private const val PREFS_NAME = "pixdesk_dex_compat_filter"
    private const val KEY_BLOCKED_PREFIX = "blocked_pkgs_d_"

    private val _revisionFlow = MutableStateFlow(0L)
    val revisionFlow: StateFlow<Long> = _revisionFlow.asStateFlow()

    @Volatile
    private var lastAdbConnectedState: Boolean = false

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

    /** Hàm thuần (JVM testable): kiểm tra gói app vốn chỉ thiết kế cho màn hình điện thoại / màn phụ / hệ thống. */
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

    fun getBlockedPackagesForDisplay(context: Context, displayId: Int): Set<String> {
        if (displayId == Display.DEFAULT_DISPLAY || displayId == Display.INVALID_DISPLAY) return emptySet()
        // Nếu người dùng vừa kết nối Gỡ lỗi Wi-Fi (ADB) -> mở lại toàn bộ danh sách để tận dụng quyền ADB!
        val adbNow = WirelessAdbEngine.isConnected()
        if (adbNow && !lastAdbConnectedState) {
            clearAllBlocked(context)
        }
        lastAdbConnectedState = adbNow
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getStringSet("$KEY_BLOCKED_PREFIX$displayId", emptySet())?.toSet() ?: emptySet()
    }

    fun recordBlockedOnDisplay(context: Context, displayId: Int, packageName: String) {
        if (displayId == Display.DEFAULT_DISPLAY || displayId == Display.INVALID_DISPLAY || packageName.isBlank()) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = "$KEY_BLOCKED_PREFIX$displayId"
        val updated = (prefs.getStringSet(key, emptySet()) ?: emptySet()).toMutableSet()
        if (updated.add(packageName)) {
            prefs.edit().putStringSet(key, updated).apply()
            _revisionFlow.value = _revisionFlow.value + 1L
        }
    }

    fun clearBlockedForDisplay(context: Context, displayId: Int) {
        if (displayId == Display.DEFAULT_DISPLAY || displayId == Display.INVALID_DISPLAY) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove("$KEY_BLOCKED_PREFIX$displayId").apply()
        _revisionFlow.value = _revisionFlow.value + 1L
    }

    fun clearAllBlocked(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().apply()
        _revisionFlow.value = _revisionFlow.value + 1L
    }

    /**
     * Lọc danh sách ứng dụng CHỈ giữ lại các app có thể khởi chạy 100% độc lập trên màn hình rời DeX [externalDisplayId].
     */
    fun filterAppsForExternalDex(
        context: Context,
        apps: List<AppItem>,
        externalDisplayId: Int,
        hiddenPackages: Set<String> = emptySet()
    ): List<AppItem> {
        if (apps.isEmpty()) return emptyList()
        val blockedSet = getBlockedPackagesForDisplay(context, externalDisplayId)
        val adbReady = WirelessAdbEngine.isConnected()
        val pm = context.packageManager

        return apps.filter { app ->
            val pkg = app.packageName
            if (pkg in hiddenPackages || pkg in blockedSet || isIntrinsicPhoneOnlyPackage(pkg)) {
                return@filter false
            }

            // Kiểm tra Activity có thực sự khởi chạy được & tương thích đa màn hình hay không
            val launchIntent = pm.getLaunchIntentForPackage(pkg) ?: return@filter false
            val resolveInfo = runCatching { pm.resolveActivity(launchIntent, 0) }.getOrNull()
            val actInfo = resolveInfo?.activityInfo ?: return@filter false
            if (!actInfo.exported) return@filter false

            // Loại bỏ các app khai báo khóa hoàn toàn vào màn hình gốc (singleInstance / không cho hiển thị trên display phụ)
            if (!adbReady && externalDisplayId != Display.DEFAULT_DISPLAY && externalDisplayId != Display.INVALID_DISPLAY) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val allowed = CoverAppLauncher.canStartActivityOnDisplay(context, externalDisplayId, launchIntent)
                    if (!allowed) return@filter false
                }
                if (actInfo.launchMode == ActivityInfo.LAUNCH_SINGLE_INSTANCE &&
                    !actInfo.packageName.startsWith("com.google.") &&
                    !actInfo.packageName.startsWith("com.android.")
                ) {
                    return@filter false
                }
            }
            true
        }
    }
}
