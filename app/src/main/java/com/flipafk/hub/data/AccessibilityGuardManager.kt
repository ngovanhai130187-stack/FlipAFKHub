package com.flipafk.hub.data

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.flipafk.hub.service.FlipControlAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AccessibilityGuardState(
    val isTemporarilySuspended: Boolean = false,
    val suspendedForPackage: String? = null,
    val hasAutoRestorePrivilege: Boolean = false,
    val statusNote: String = ""
)

/**
 * Bộ bảo vệ Trợ năng Tự động (Pixdesk V1.0.8):
 * Khắc phục hoàn toàn lỗi các ứng dụng Ngân hàng (VCB, TCB, MB, BIDV, ACB, VNeID, MoMo...) & Game Anti-Cheat
 * chặn người dùng và yêu cầu tắt Trợ năng khi đang mở Pixdesk Quick Control:
 *
 * 1. Tầng 1 (Luôn chạy — không cần ADB):
 *    - Ẩn sạch 100% lớp phủ overlay của Pixdesk trước khi app nhạy cảm hiển thị.
 *    - Thu gọn tối thiểu cờ `AccessibilityServiceInfo` (không đọc cây UI / không giữ flag báo ViewId).
 * 2. Tầng 2 (Tự động 100% qua quyền `WRITE_SECURE_SETTINGS` đã được cấp 1 lần qua Gỡ lỗi Wi-Fi — giữ bền cả sau khởi động lại máy!):
 *    - Tạm gỡ riêng thành phần `FlipControlAccessibilityService` khỏi `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES`
 *      (giữ nguyên mọi dịch vụ Trợ năng khác của người dùng) trước khi mở app nhạy cảm -> Android tắt sạch service,
 *      100% app Ngân hàng / VNeID / Game chạy mượt không còn báo "Vui lòng tắt Trợ năng"!
 *    - Ngay khi người dùng thoát app nhạy cảm quay lại Pixdesk / Màn hình ngoài / Màn hình chính,
 *      tự động bật lại `FlipControlAccessibilityService` tức thì không cần vào Cài đặt!
 */
object AccessibilityGuardManager {

    private const val PREFS_NAME = "pixdesk_a11y_guard_prefs"
    private const val KEY_SUSPENDED = "guard_suspended"
    private const val KEY_SUSPENDED_PKG = "guard_suspended_pkg"
    private const val KEY_SUSPENDED_AT = "guard_suspended_at"
    private const val KEY_LEARNED_SENSITIVE = "guard_learned_sensitive_pkgs"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(AccessibilityGuardState())
    val state: StateFlow<AccessibilityGuardState> = _state.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        // Tự động dọn sạch các gói hệ thống/Cài đặt nếu phiên bản cũ từng học nhầm (chống lỗi vừa bật Trợ năng đã tự tắt!)
        val learned = prefs.getStringSet(KEY_LEARNED_SENSITIVE, null)
        if (!learned.isNullOrEmpty()) {
            val cleaned = learned.filterNot { BankingAppCompat.isSystemOrSettingsPackage(it) }.toSet()
            if (cleaned.size != learned.size) {
                prefs.edit().putStringSet(KEY_LEARNED_SENSITIVE, cleaned).apply()
            }
        }
        val suspended = prefs.getBoolean(KEY_SUSPENDED, false)
        val pkg = prefs.getString(KEY_SUSPENDED_PKG, null)
        // Nếu cờ tạm ẩn bị kẹt bởi gói hệ thống -> xóa ngay!
        if (suspended && BankingAppCompat.isSystemOrSettingsPackage(pkg)) {
            clearSuspendedState(ctx)
            return
        }
        _state.value = AccessibilityGuardState(
            isTemporarilySuspended = suspended,
            suspendedForPackage = pkg,
            hasAutoRestorePrivilege = hasSecureSettingsPrivilege(ctx) || WirelessAdbEngine.isConnected(),
            statusNote = if (suspended && !pkg.isNullOrBlank()) {
                "Đang tạm ẩn Trợ năng cho $pkg (tự bật lại khi thoát)"
            } else {
                ""
            }
        )
    }

    /**
     * Gọi ngay khi người dùng bật Trợ năng 'Pixdesk Quick Control' thành công để xóa sạch mọi trạng thái tạm ẩn cũ.
     */
    fun onServiceConnectedClearSuspend(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        clearSuspendedState(ctx)
    }

    /**
     * Bật trực tiếp dịch vụ Trợ năng 'Pixdesk Quick Control' trong 1 chạm nếu đã có WRITE_SECURE_SETTINGS hoặc Gỡ lỗi Wi-Fi
     * (đồng thời tự động mở khoá 'Cài đặt bị hạn chế' ACCESS_RESTRICTED_SETTINGS qua ADB!).
     */
    fun enableAccessibilityDirectlyAsync(
        context: Context,
        onResult: (Boolean) -> Unit
    ) {
        val ctx = context.applicationContext
        appContext = ctx
        if (FlipControlAccessibilityService.isServiceActive(ctx)) {
            clearSuspendedState(ctx)
            mainHandler.post { onResult(true) }
            return
        }
        if (hasSecureSettingsPrivilege(ctx)) {
            val ok = setPixdeskAccessibilityEnabledViaSecureSettings(ctx, enabled = true)
            if (ok) clearSuspendedState(ctx)
            mainHandler.post { onResult(ok) }
            return
        }
        if (WirelessAdbEngine.isConnected()) {
            ioScope.launch {
                WirelessAdbEngine.execShell("appops set ${ctx.packageName} ACCESS_RESTRICTED_SETTINGS allow")
                WirelessAdbEngine.execShell("pm grant ${ctx.packageName} android.permission.WRITE_SECURE_SETTINGS")
                val ok = setPixdeskAccessibilityEnabledViaAdb(ctx, enabled = true)
                if (ok) clearSuspendedState(ctx)
                mainHandler.post { onResult(ok) }
            }
            return
        }
        mainHandler.post { onResult(false) }
    }

    fun hasSecureSettingsPrivilege(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_SECURE_SETTINGS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun canAutoToggleAccessibility(context: Context): Boolean {
        return hasSecureSettingsPrivilege(context) || WirelessAdbEngine.isConnected()
    }

    fun isLearnedSensitivePackage(context: Context, packageName: String): Boolean {
        val set = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_LEARNED_SENSITIVE, emptySet())
        return set != null && packageName in set
    }

    fun markLearnedSensitivePackage(context: Context, packageName: String) {
        if (packageName.isBlank() || packageName == context.packageName) return
        if (BankingAppCompat.isSystemOrSettingsPackage(packageName)) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cur = prefs.getStringSet(KEY_LEARNED_SENSITIVE, emptySet())?.toMutableSet() ?: mutableSetOf()
        if (cur.add(packageName)) {
            prefs.edit().putStringSet(KEY_LEARNED_SENSITIVE, cur).apply()
        }
    }

    fun shouldProtectPackage(context: Context, packageName: String?): Boolean {
        if (packageName.isNullOrBlank() || packageName == context.packageName) return false
        if (BankingAppCompat.isSystemOrSettingsPackage(packageName)) return false
        if (!AppRepository.settingsFlow.value.bankingSafeModeEnabled) return false
        return BankingAppCompat.isAccessibilitySensitiveApp(packageName) ||
            isLearnedSensitivePackage(context, packageName)
    }

    private fun componentFlatName(context: Context): String {
        return ComponentName(context.packageName, FlipControlAccessibilityService::class.java.name)
            .flattenToString()
    }

    private fun componentShortName(context: Context): String {
        return ComponentName(context.packageName, FlipControlAccessibilityService::class.java.name)
            .flattenToShortString()
    }

    private fun matchesPixdeskA11yComponent(context: Context, entry: String): Boolean {
        val trimmed = entry.trim()
        if (trimmed.isEmpty()) return false
        val flat = componentFlatName(context)
        val short = componentShortName(context)
        return trimmed.equals(flat, ignoreCase = true) ||
            trimmed.equals(short, ignoreCase = true) ||
            (trimmed.startsWith("${context.packageName}/") && trimmed.contains("FlipControlAccessibilityService"))
    }

    /**
     * Tạm ẩn Trợ năng Pixdesk SẠCH 100% trước khi mở ứng dụng nhạy cảm [packageName],
     * sau đó gọi [onReady] trên Main Thread để khởi chạy ứng dụng không bao giờ bị chặn "Tắt Trợ năng"!
     */
    fun prepareForSensitiveAppLaunch(
        context: Context,
        packageName: String,
        onReady: () -> Unit
    ) {
        val ctx = context.applicationContext
        appContext = ctx
        if (!shouldProtectPackage(ctx, packageName)) {
            onReady()
            return
        }

        // Tầng 1: Ẩn ngay toàn bộ overlay & thu gọn cờ AccessibilityServiceInfo tức thì!
        FlipControlAccessibilityService.enterBankingSafeMode(packageName)

        val a11yRunningNow = FlipControlAccessibilityService.isServiceActive(ctx)
        if (!a11yRunningNow) {
            onReady()
            return
        }

        // Tầng 2: Nếu có WRITE_SECURE_SETTINGS (hoặc ADB đang kết nối) -> tạm gỡ sạch component Trợ năng Pixdesk!
        if (hasSecureSettingsPrivilege(ctx)) {
            val suspendedOk = setPixdeskAccessibilityEnabledViaSecureSettings(ctx, enabled = false)
            if (suspendedOk) {
                recordSuspendedState(ctx, packageName)
                // Chờ 170ms để Android AccessibilityManager phát xong sự kiện tắt trước khi app ngân hàng kiểm tra!
                mainHandler.postDelayed({ onReady() }, 170L)
                return
            }
        }

        if (WirelessAdbEngine.isConnected()) {
            ioScope.launch {
                val ok = setPixdeskAccessibilityEnabledViaAdb(ctx, enabled = false)
                if (ok) {
                    recordSuspendedState(ctx, packageName)
                    try { Thread.sleep(170L) } catch (_: InterruptedException) {}
                }
                mainHandler.post { onReady() }
            }
            return
        }

        // Tầng dự phòng khi chưa cấp WRITE_SECURE_SETTINGS:
        // Giữ Banking Safe Mode (0 overlay + thu gọn AccessibilityServiceInfo); chạy ngay app!
        onReady()
    }

    /**
     * Khẩn cấp: Khi phát hiện một app ĐANG CHẠY hiển thị hộp thoại yêu cầu tắt Trợ năng ->
     * tự học gói app đó & tạm tắt sạch Trợ năng Pixdesk ngay lập tức (tự bật lại khi quay về Pixdesk)!
     */
    fun suspendImmediatelyForDetectedBlock(context: Context, packageName: String) {
        if (BankingAppCompat.isSystemOrSettingsPackage(packageName)) return
        val ctx = context.applicationContext
        appContext = ctx
        markLearnedSensitivePackage(ctx, packageName)
        FlipControlAccessibilityService.enterBankingSafeMode(packageName)

        if (hasSecureSettingsPrivilege(ctx)) {
            if (setPixdeskAccessibilityEnabledViaSecureSettings(ctx, enabled = false)) {
                recordSuspendedState(ctx, packageName)
                return
            }
        }
        if (WirelessAdbEngine.isConnected()) {
            ioScope.launch {
                if (setPixdeskAccessibilityEnabledViaAdb(ctx, enabled = false)) {
                    recordSuspendedState(ctx, packageName)
                }
            }
            return
        }
        // Không tự gọi disableSelf() khi chưa có quyền tự bật lại (WRITE_SECURE_SETTINGS / ADB),
        // tránh việc tắt vĩnh viễn Trợ năng khiến người dùng tưởng không bật được Trợ năng!
        // Giữ Banking Safe Mode (ẩn sạch 100% lớp phủ + thu gọn AccessibilityServiceInfo).
    }

    /**
     * Tự động khôi phục lại Trợ năng Pixdesk ngay khi người dùng thoát app Ngân hàng/Game hoặc quay về Pixdesk!
     */
    fun restoreIfSuspended(context: Context? = appContext): Boolean {
        val ctx = context?.applicationContext ?: appContext ?: return false
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val wasSuspended = prefs.getBoolean(KEY_SUSPENDED, false)
        if (!wasSuspended) {
            FlipControlAccessibilityService.exitBankingSafeMode()
            return false
        }

        if (hasSecureSettingsPrivilege(ctx)) {
            val restored = setPixdeskAccessibilityEnabledViaSecureSettings(ctx, enabled = true)
            if (restored) {
                clearSuspendedState(ctx)
                FlipControlAccessibilityService.exitBankingSafeMode()
                return true
            }
        }

        if (WirelessAdbEngine.isConnected()) {
            ioScope.launch {
                val restored = setPixdeskAccessibilityEnabledViaAdb(ctx, enabled = true)
                if (restored) {
                    clearSuspendedState(ctx)
                    mainHandler.post { FlipControlAccessibilityService.exitBankingSafeMode() }
                }
            }
            return true
        }

        // Nếu dịch vụ đã được bật lại thủ công bởi người dùng -> xóa cờ tạm ẩn
        if (FlipControlAccessibilityService.isServiceActive(ctx)) {
            clearSuspendedState(ctx)
            FlipControlAccessibilityService.exitBankingSafeMode()
            return true
        }
        return false
    }

    /**
     * Kiểm tra định kỳ (gọi từ CoverWorkspaceService khi đang ở trạng thái tạm ẩn Trợ năng)
     * để tự động khôi phục Trợ năng ngay khi app nhạy cảm không còn hiển thị trên màn hình!
     */
    fun checkAndAutoRestoreWhenAppLeftAsync(context: Context) {
        val ctx = context.applicationContext
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_SUSPENDED, false)) return
        val targetPkg = prefs.getString(KEY_SUSPENDED_PKG, null) ?: return
        val suspendedAt = prefs.getLong(KEY_SUSPENDED_AT, 0L)
        // Đợi tối thiểu 4 giây sau khi mở app để app khởi động hoàn chỉnh
        if (System.currentTimeMillis() - suspendedAt < 4_000L) return

        if (WirelessAdbEngine.isConnected()) {
            ioScope.launch {
                val stillVisible = WirelessAdbEngine.isPackageCurrentlyResumedAnywhere(targetPkg)
                if (!stillVisible) {
                    restoreIfSuspended(ctx)
                }
            }
        }
    }

    private fun recordSuspendedState(ctx: Context, packageName: String) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_SUSPENDED, true)
            .putString(KEY_SUSPENDED_PKG, packageName)
            .putLong(KEY_SUSPENDED_AT, System.currentTimeMillis())
            .apply()
        _state.value = AccessibilityGuardState(
            isTemporarilySuspended = true,
            suspendedForPackage = packageName,
            hasAutoRestorePrivilege = canAutoToggleAccessibility(ctx),
            statusNote = "Đã tự tạm ẩn Trợ năng để $packageName chạy mượt (sẽ tự bật lại)"
        )
    }

    private fun clearSuspendedState(ctx: Context) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_SUSPENDED, false)
            .remove(KEY_SUSPENDED_PKG)
            .remove(KEY_SUSPENDED_AT)
            .apply()
        _state.value = AccessibilityGuardState(
            isTemporarilySuspended = false,
            suspendedForPackage = null,
            hasAutoRestorePrivilege = canAutoToggleAccessibility(ctx),
            statusNote = ""
        )
    }

    private fun setPixdeskAccessibilityEnabledViaSecureSettings(ctx: Context, enabled: Boolean): Boolean {
        return runCatching {
            val cr = ctx.contentResolver
            val raw = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            val others = raw.split(':')
                .map { it.trim() }
                .filter { it.isNotEmpty() && !matchesPixdeskA11yComponent(ctx, it) }
            val nextList = if (enabled) {
                others + componentFlatName(ctx)
            } else {
                others
            }
            val nextStr = nextList.joinToString(":")
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, nextStr)
            Settings.Secure.putInt(
                cr,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                if (nextList.isNotEmpty()) 1 else 0
            )
            true
        }.getOrDefault(false)
    }

    private fun setPixdeskAccessibilityEnabledViaAdb(ctx: Context, enabled: Boolean): Boolean {
        if (!WirelessAdbEngine.isConnected()) return false
        val raw = WirelessAdbEngine.execShell("settings get secure enabled_accessibility_services")
            ?.trim()
            ?.takeIf { it != "null" }
            .orEmpty()
        val others = raw.split(':')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !matchesPixdeskA11yComponent(ctx, it) }
        val nextList = if (enabled) {
            others + componentFlatName(ctx)
        } else {
            others
        }
        val nextStr = nextList.joinToString(":")
        val ok1 = if (nextStr.isEmpty()) {
            WirelessAdbEngine.execShellOk("settings put secure enabled_accessibility_services \"\"")
        } else {
            WirelessAdbEngine.execShellOk("settings put secure enabled_accessibility_services \"$nextStr\"")
        }
        val ok2 = WirelessAdbEngine.execShellOk(
            "settings put secure accessibility_enabled ${if (nextList.isNotEmpty()) 1 else 0}"
        )
        return ok1 && ok2
    }
}
