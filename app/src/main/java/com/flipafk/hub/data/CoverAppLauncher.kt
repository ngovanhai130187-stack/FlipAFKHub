package com.flipafk.hub.data

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Process
import android.util.DisplayMetrics
import android.view.Display
import android.widget.Toast
import com.flipafk.hub.MainActivity
import com.flipafk.hub.cover.CoverActivity
import com.flipafk.hub.dex.DexDesktopActivity
import com.flipafk.hub.service.FlipControlAccessibilityService
import java.lang.ref.WeakReference

enum class FlexScaleMode(val id: String, val label: String) {
    FIT_FLEX_FULL("fit_full", "Khớp Flex (720×748)"),
    SAFE_NOTCH_4_3("safe_4_3", "Gọn tránh Camera"),
    NATURAL_SYSTEM("natural", "Mặc định One UI");

    companion object {
        fun fromId(id: String?): FlexScaleMode =
            entries.firstOrNull { it.id == id } ?: NATURAL_SYSTEM
    }
}

enum class DexWindowPlacement(val label: String) {
    FULLSCREEN("Toàn màn"),
    FLOATING("Cửa sổ nổi"),
    LEFT_HALF("Nửa trái"),
    RIGHT_HALF("Nửa phải")
}

data class LaunchResult(
    val launched: Boolean,
    val landedOnTargetDisplay: Boolean,
    val effectiveDisplayId: Int,
    val message: String? = null,
    val mirroredOnExternal: Boolean = false
)

object CoverAppLauncher {

    @Volatile
    private var foregroundActivityRef: WeakReference<Activity>? = null

    fun registerForegroundActivity(activity: Activity?) {
        foregroundActivityRef = activity?.let { WeakReference(it) }
    }

    fun getForegroundActivity(): Activity? {
        val live = foregroundActivityRef?.get()
        return if (live != null && !live.isFinishing && !live.isDestroyed) live else null
    }

    private fun resolveLaunchContext(fallback: Context): Context {
        if (fallback is Activity && !fallback.isFinishing && !fallback.isDestroyed) return fallback
        val live = foregroundActivityRef?.get()
        if (live != null && !live.isFinishing && !live.isDestroyed) return live
        return fallback
    }

    private fun buildDisplayOptions(displayId: Int, bounds: Rect? = null): ActivityOptions {
        val opts = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            opts.launchDisplayId = displayId
            if (bounds != null) opts.setLaunchBounds(bounds)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                opts.setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                )
            }
        }
        return opts
    }

    fun canStartActivityOnDisplay(context: Context, displayId: Int, intent: Intent): Boolean {
        if (displayId == Display.DEFAULT_DISPLAY) return true
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val disp = dm.getDisplay(displayId) ?: return false
        if (disp.state == Display.STATE_OFF) return false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            return runCatching {
                am.isActivityStartAllowedOnDisplay(context, displayId, intent)
            }.getOrDefault(false)
        }
        return true
    }

    fun launchDexDesktopOnDisplay(context: Context, targetDisplayId: Int, allowFallbackToCurrent: Boolean = false): Boolean {
        val intent = Intent(context, DexDesktopActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                if (targetDisplayId != Display.DEFAULT_DISPLAY) Intent.FLAG_ACTIVITY_MULTIPLE_TASK else 0
        }

        if (targetDisplayId != Display.DEFAULT_DISPLAY) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val opts = buildDisplayOptions(targetDisplayId, null)
                val ok = runCatching {
                    context.startActivity(intent, opts.toBundle())
                    true
                }.getOrDefault(false)
                if (ok) return true
            }
            if (WirelessAdbEngine.isConnected() || WirelessAdbEngine.isPaired(context)) {
                WirelessAdbEngine.launchDexDesktopActivityOnDisplayAsync(targetDisplayId)
                return true
            }
            if (!allowFallbackToCurrent) return false
        }

        return runCatching {
            val localIntent = Intent(context, DexDesktopActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            context.startActivity(localIntent)
            true
        }.getOrDefault(false)
    }

    /**
     * Khởi chạy ứng dụng ĐỘC LẬP 100% TRÊN MÀN HÌNH RỜI ONE UI 9 DeX:
     * - TUYỆT ĐỐI KHÔNG BAO GIỜ mở ngược ứng dụng về màn hình điện thoại kết nối (Display.DEFAULT_DISPLAY)!
     * - Ưu tiên Wireless ADB (am start --display <id> với FLAG_ACTIVITY_MULTIPLE_TASK), trả kết quả qua callback [onResult]
     *   để DeX chỉ ẩn lớp nền khi app THỰC SỰ đã lên màn hình rời (chống màn đen).
     * - Nếu chưa có Wireless ADB, tự thử trực tiếp ActivityOptions.launchDisplayId & LauncherApps.startMainActivity trên đúng màn DeX.
     */
    fun launchAppIndependentOnDex(
        context: Context,
        packageName: String,
        externalDisplayId: Int,
        placement: DexWindowPlacement = DexWindowPlacement.FULLSCREEN,
        activityName: String? = null,
        onResult: (LaunchResult) -> Unit
    ) {
        if (externalDisplayId == Display.DEFAULT_DISPLAY) {
            onResult(
                LaunchResult(
                    launched = false,
                    landedOnTargetDisplay = false,
                    effectiveDisplayId = externalDisplayId,
                    message = "Chưa phát hiện màn hình rời DeX (HDMI / USB-C / Smart View)."
                )
            )
            return
        }

        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val extDisp = dm.getDisplay(externalDisplayId)
        if (extDisp == null || extDisp.state == Display.STATE_OFF) {
            onResult(
                LaunchResult(
                    launched = false,
                    landedOnTargetDisplay = false,
                    effectiveDisplayId = externalDisplayId,
                    message = "Màn hình rời #$externalDisplayId đang tắt hoặc đã ngắt kết nối."
                )
            )
            return
        }

        val resolvedActivity = activityName?.takeIf { it.isNotBlank() }
            ?: resolveLauncherComponent(context, packageName)?.className

        // Nếu là ứng dụng Ngân hàng / Ví điện tử / VNeID / Game Anti-Cheat ->
        // tự ẩn lớp phủ & tạm ẩn sạch Trợ năng Pixdesk (sẽ tự bật lại khi quay về Pixdesk) TRƯỚC khi khởi chạy!
        val isWired = !isWirelessOrMirrorDisplay(extDisp)
        AccessibilityGuardManager.prepareForSensitiveAppLaunch(context, packageName) {
            // Tầng 1 (Ưu tiên cao nhất cho CẢ màn rời có dây HDMI lẫn không dây):
            // Wireless ADB (am start -W --user 0 --display <id> + xử lý singleTask bị kẹt ở màn điện thoại)
            if (WirelessAdbEngine.isConnected() || WirelessAdbEngine.isPaired(context)) {
                val useFreeform = placement != DexWindowPlacement.FULLSCREEN && !BankingAppCompat.isBankingOrSensitiveApp(packageName)
                WirelessAdbEngine.launchAppOnExternalDisplayAsync(
                    packageName = packageName,
                    activityName = resolvedActivity,
                    displayId = externalDisplayId,
                    freeform = useFreeform
                ) { adbOk ->
                    if (adbOk) {
                        onResult(LaunchResult(true, true, externalDisplayId, mirroredOnExternal = false))
                    } else {
                        val nativeOk = tryStartStrictlyOnExternalDisplay(
                            context = context,
                            packageName = packageName,
                            resolvedActivity = resolvedActivity,
                            targetDisp = extDisp,
                            placement = placement,
                            requireDisplayAllowed = isWired
                        )
                        if (nativeOk) {
                            onResult(LaunchResult(true, true, externalDisplayId, mirroredOnExternal = false))
                        } else if (isWired) {
                            onResult(
                                LaunchResult(
                                    launched = false,
                                    landedOnTargetDisplay = false,
                                    effectiveDisplayId = externalDisplayId,
                                    message = WIRED_BLOCKED_MESSAGE
                                )
                            )
                        } else {
                            launchSmartViewMirrorFallback(context, packageName, resolvedActivity, externalDisplayId, placement, onResult)
                        }
                    }
                }
                return@prepareForSensitiveAppLaunch
            }

            // Tầng 2: Native Multi-Display (ActivityOptions.launchDisplayId + LauncherApps)
            val nativeOk = tryStartStrictlyOnExternalDisplay(
                context = context,
                packageName = packageName,
                resolvedActivity = resolvedActivity,
                targetDisp = extDisp,
                placement = placement,
                requireDisplayAllowed = isWired
            )
            if (nativeOk) {
                onResult(LaunchResult(true, true, externalDisplayId, mirroredOnExternal = false))
            } else if (isWired) {
                onResult(
                    LaunchResult(
                        launched = false,
                        landedOnTargetDisplay = false,
                        effectiveDisplayId = externalDisplayId,
                        message = WIRED_BLOCKED_MESSAGE
                    )
                )
            } else {
                launchSmartViewMirrorFallback(context, packageName, resolvedActivity, externalDisplayId, placement, onResult)
            }
        }
    }

    private fun launchSmartViewMirrorFallback(
        context: Context,
        packageName: String,
        resolvedActivity: String?,
        externalDisplayId: Int,
        placement: DexWindowPlacement,
        onResult: (LaunchResult) -> Unit
    ) {
        val launcherCtx = resolveLaunchContext(context)
        val useFreeform = placement != DexWindowPlacement.FULLSCREEN && !BankingAppCompat.isBankingOrSensitiveApp(packageName)
        if (WirelessAdbEngine.isConnected() || WirelessAdbEngine.isPaired(context)) {
            WirelessAdbEngine.launchAppForSmartViewMirrorAsync(
                packageName = packageName,
                activityName = resolvedActivity,
                freeform = useFreeform
            ) { adbMirrorOk ->
                if (adbMirrorOk) {
                    CoverSessionStore.notifyMirroredAppLaunched()
                    onResult(
                        LaunchResult(
                            launched = true,
                            landedOnTargetDisplay = true,
                            effectiveDisplayId = Display.DEFAULT_DISPLAY,
                            message = MIRROR_MODE_MESSAGE,
                            mirroredOnExternal = true
                        )
                    )
                } else {
                    val localIntent = resolveLaunchIntent(launcherCtx, packageName, resolvedActivity)?.apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                    }
                    val localOk = localIntent != null && tryStartLocallyBulletproof(launcherCtx, packageName, resolvedActivity, localIntent)
                    if (localOk) CoverSessionStore.notifyMirroredAppLaunched()
                    onResult(
                        LaunchResult(
                            launched = localOk,
                            landedOnTargetDisplay = localOk,
                            effectiveDisplayId = Display.DEFAULT_DISPLAY,
                            message = if (localOk) "Đang chiếu trực tiếp lên màn rời #$externalDisplayId — bấm DeX để quay lại" else "Không thể mở ứng dụng này lúc này.",
                            mirroredOnExternal = localOk
                        )
                    )
                }
            }
            return
        }

        val localIntent = resolveLaunchIntent(launcherCtx, packageName, resolvedActivity)?.apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        }
        val localOk = localIntent != null && tryStartLocallyBulletproof(launcherCtx, packageName, resolvedActivity, localIntent)
        if (localOk) CoverSessionStore.notifyMirroredAppLaunched()
        onResult(
            LaunchResult(
                launched = localOk,
                landedOnTargetDisplay = localOk,
                effectiveDisplayId = Display.DEFAULT_DISPLAY,
                message = if (localOk) "Đang chiếu trực tiếp lên màn rời #$externalDisplayId — bấm DeX để quay lại" else "Không thể mở ứng dụng này lúc này.",
                mirroredOnExternal = localOk
            )
        )
    }

    private fun prepareBankingSafeModeIfNeeded(packageName: String) {
        if (AppRepository.settingsFlow.value.bankingSafeModeEnabled &&
            BankingAppCompat.isBankingOrSensitiveApp(packageName)
        ) {
            FlipControlAccessibilityService.enterBankingSafeMode(packageName)
        }
    }

    @Suppress("DEPRECATION")
    private fun tryStartStrictlyOnExternalDisplay(
        context: Context,
        packageName: String,
        resolvedActivity: String?,
        targetDisp: Display,
        placement: DexWindowPlacement,
        requireDisplayAllowed: Boolean = false
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val targetDisplayId = targetDisp.displayId
        val launcherCtx = resolveLaunchContext(context)
        val isSensitive = BankingAppCompat.isBankingOrSensitiveApp(packageName)
        val launchIntent = resolveLaunchIntent(launcherCtx, packageName, resolvedActivity) ?: return false
        launchIntent.flags = if (isSensitive) {
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        } else {
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        }

        // Tránh báo thành công giả trên màn rời có dây khi One UI chặn khởi chạy đa màn hình từ tiến trình app.
        if (requireDisplayAllowed && !canStartActivityOnDisplay(launcherCtx, targetDisplayId, launchIntent)) {
            return false
        }

        // Không ép launchBounds khi placement == FULLSCREEN để tránh lỗi từ chối khởi chạy trên One UI / trước khi khởi động lại.
        val bounds = if (isSensitive || placement == DexWindowPlacement.FULLSCREEN) null else computeDesktopPlacementBounds(
            targetDisp,
            placement,
            reserveTaskbar = isDesktopWindowingEnabled(launcherCtx)
        )
        val cn = resolveLauncherComponent(launcherCtx, packageName, resolvedActivity)
        if (cn != null) {
            val launcherApps = launcherCtx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            val opts = buildDisplayOptions(targetDisplayId, bounds)
            if (runCatching { launcherApps.startMainActivity(cn, Process.myUserHandle(), bounds, opts.toBundle()); true }.getOrDefault(false)) {
                return true
            }
            if (bounds != null) {
                val plainOpts = buildDisplayOptions(targetDisplayId, null)
                if (runCatching { launcherApps.startMainActivity(cn, Process.myUserHandle(), null, plainOpts.toBundle()); true }.getOrDefault(false)) {
                    return true
                }
            }
        }

        val opts = buildDisplayOptions(targetDisplayId, bounds)
        if (runCatching { launcherCtx.startActivity(launchIntent, opts.toBundle()); true }.getOrDefault(false)) {
            return true
        }
        if (bounds != null) {
            val plainOpts = buildDisplayOptions(targetDisplayId, null)
            if (runCatching { launcherCtx.startActivity(launchIntent, plainOpts.toBundle()); true }.getOrDefault(false)) {
                return true
            }
        }
        if (!isSensitive) {
            val singleIntent = resolveLaunchIntent(launcherCtx, packageName, resolvedActivity)?.apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            }
            val plainOpts = buildDisplayOptions(targetDisplayId, null)
            if (singleIntent != null && runCatching { launcherCtx.startActivity(singleIntent, plainOpts.toBundle()); true }.getOrDefault(false)) {
                return true
            }
        }
        return false
    }

    /**
     * Khởi chạy ứng dụng cực ổn định trên cả Màn hình ngoài Flex Window, Màn hình rời DeX và Màn hình trong.
     */
    @Suppress("DEPRECATION")
    fun launchAppDetailed(
        context: Context,
        packageName: String,
        targetDisplayId: Int,
        placement: DexWindowPlacement = DexWindowPlacement.FULLSCREEN,
        activityName: String? = null,
        allowFallbackToPhone: Boolean = true
    ): LaunchResult {
        val currentDisplayId = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) context.display?.displayId else null
        }.getOrNull() ?: Display.DEFAULT_DISPLAY
        val resolvedActivity = activityName?.takeIf { it.isNotBlank() }
            ?: resolveLauncherComponent(context, packageName)?.className
        val launchIntent = resolveLaunchIntent(context, packageName, resolvedActivity)
            ?: return LaunchResult(
                launched = false,
                landedOnTargetDisplay = false,
                effectiveDisplayId = currentDisplayId,
                message = "Không tìm thấy điểm khởi chạy cho ứng dụng $packageName"
            )

        // Chế độ An toàn Trợ năng: tự ẩn lớp phủ & tạm ẩn sạch Trợ năng Pixdesk (sẽ tự bật lại khi quay về Pixdesk!)
        val isBankingApp = BankingAppCompat.isBankingOrSensitiveApp(packageName)
        val isA11ySensitive = AccessibilityGuardManager.shouldProtectPackage(context, packageName)
        if (isA11ySensitive) {
            prepareBankingSafeModeIfNeeded(packageName)
        }

        // Trường hợp 1: Mở ứng dụng trên CHÍNH màn hình hiện tại (Màn trong / Màn hình ngoài Flex Window)
        if (targetDisplayId == currentDisplayId) {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val isOnCoverDisplay = currentDisplayId != Display.DEFAULT_DISPLAY

            fun performCoverOrLocalStart() {
                if (isOnCoverDisplay) {
                    CoverSessionStore.recordCoverUserAppLaunch(packageName)
                    if (WirelessAdbEngine.isConnected() || WirelessAdbEngine.isPaired(context)) {
                        // KHÔNG ghi đè wm density màn ngoài để giữ chuẩn Good Lock & Samsung Cover Home mặc định 100%!
                        WirelessAdbEngine.launchAppOnCoverDisplayAsync(
                            packageName = packageName,
                            activityName = resolvedActivity,
                            coverDisplayId = currentDisplayId
                        ) { adbOk ->
                            if (!adbOk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                launchIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                                val coverOpts = buildDisplayOptions(currentDisplayId, null)
                                val ok = runCatching { context.startActivity(launchIntent, coverOpts.toBundle()); true }.getOrDefault(false)
                                if (!ok) {
                                    val cn = resolveLauncherComponent(context, packageName, resolvedActivity)
                                    if (cn != null) {
                                        val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
                                        runCatching { launcherApps.startMainActivity(cn, Process.myUserHandle(), null, coverOpts.toBundle()) }
                                    }
                                }
                            }
                        }
                        return
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        launchIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                        val coverOpts = buildDisplayOptions(currentDisplayId, null)
                        val cn = resolveLauncherComponent(context, packageName, resolvedActivity)
                        if (cn != null) {
                            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
                            if (runCatching { launcherApps.startMainActivity(cn, Process.myUserHandle(), null, coverOpts.toBundle()); true }.getOrDefault(false)) {
                                return
                            }
                        }
                        if (runCatching { context.startActivity(launchIntent, coverOpts.toBundle()); true }.getOrDefault(false)) {
                            return
                        }
                    }
                }

                val bounds = if (isBankingApp || isOnCoverDisplay) null else computeDesktopPlacementBounds(dm.getDisplay(currentDisplayId), placement)
                launchIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                if (bounds != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val opts = ActivityOptions.makeBasic().apply { setLaunchBounds(bounds) }
                    if (runCatching { context.startActivity(launchIntent, opts.toBundle()); true }.getOrDefault(false)) {
                        return
                    }
                }
                tryStartLocallyBulletproof(context, packageName, resolvedActivity, launchIntent)
            }

            if (isA11ySensitive) {
                AccessibilityGuardManager.prepareForSensitiveAppLaunch(context, packageName) {
                    performCoverOrLocalStart()
                }
                return LaunchResult(true, true, currentDisplayId)
            }

            if (isOnCoverDisplay) {
                performCoverOrLocalStart()
                return LaunchResult(true, true, currentDisplayId)
            }

            val bounds = if (isBankingApp) null else computeDesktopPlacementBounds(dm.getDisplay(currentDisplayId), placement)
            launchIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            if (bounds != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val opts = ActivityOptions.makeBasic().apply { setLaunchBounds(bounds) }
                if (runCatching { context.startActivity(launchIntent, opts.toBundle()); true }.getOrDefault(false)) {
                    return LaunchResult(true, true, currentDisplayId)
                }
            }
            if (tryStartLocallyBulletproof(context, packageName, resolvedActivity, launchIntent)) {
                return LaunchResult(true, true, currentDisplayId)
            }
            return LaunchResult(false, false, currentDisplayId, "Hệ thống không cho phép mở ứng dụng này lúc này.")
        }

        // Trường hợp 2: Mở ứng dụng XUYÊN MÀN HÌNH sang targetDisplayId khác (Màn rời DeX hoặc Flex Window)
        if (WirelessAdbEngine.isConnected() || WirelessAdbEngine.isPaired(context)) {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val targetIsCover = dm.getDisplay(targetDisplayId)?.let { com.flipafk.hub.model.DisplayProfile.isBuiltInCoverDisplay(it) } == true
            val runLaunch: () -> Unit = {
                if (targetIsCover) {
                    CoverSessionStore.recordCoverUserAppLaunch(packageName)
                    WirelessAdbEngine.launchAppOnCoverDisplayAsync(
                        packageName = packageName,
                        activityName = resolvedActivity,
                        coverDisplayId = targetDisplayId
                    )
                } else if (isBankingApp) {
                    WirelessAdbEngine.launchAppOnCoverDisplayAsync(
                        packageName = packageName,
                        activityName = resolvedActivity,
                        coverDisplayId = targetDisplayId
                    )
                } else {
                    val useFreeform = placement != DexWindowPlacement.FULLSCREEN
                    WirelessAdbEngine.launchAppOnExternalDisplayAsync(
                        packageName = packageName,
                        activityName = resolvedActivity,
                        displayId = targetDisplayId,
                        freeform = useFreeform
                    )
                }
            }
            if (isA11ySensitive) {
                AccessibilityGuardManager.prepareForSensitiveAppLaunch(context, packageName, runLaunch)
            } else {
                runLaunch()
            }
            return LaunchResult(true, true, targetDisplayId)
        }

        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val targetDisp = dm.getDisplay(targetDisplayId)
        if (targetDisp != null && targetDisp.state != Display.STATE_OFF) {
            if (tryStartStrictlyOnExternalDisplay(context, packageName, resolvedActivity, targetDisp, placement)) {
                return LaunchResult(true, true, targetDisplayId)
            }
        }

        // Nếu đang mở trên màn rời DeX mà allowFallbackToPhone == false -> TUYỆT ĐỐI KHÔNG ném app về màn điện thoại!
        if (!allowFallbackToPhone) {
            return LaunchResult(
                launched = false,
                landedOnTargetDisplay = false,
                effectiveDisplayId = targetDisplayId,
                message = "One UI chặn mở app độc lập trên màn rời #$targetDisplayId. Hãy ghép nối Gỡ lỗi Wi-Fi 1 lần trong Pixdesk để mở 100% ứng dụng độc lập trên DeX!"
            )
        }

        val reason = when {
            targetDisp == null -> "Không tìm thấy màn hình #$targetDisplayId — đã mở trên màn hiện tại."
            targetDisp.state == Display.STATE_OFF -> "Màn hình #$targetDisplayId đang tắt — đã mở trên màn hiện tại."
            else -> "One UI hạn chế mở trực tiếp lên màn #$targetDisplayId — đã mở ngay trên màn hiện tại."
        }

        val fallbackIntent = resolveLaunchIntent(context, packageName, resolvedActivity)?.apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        }
        val fallbackOk = fallbackIntent != null &&
            tryStartLocallyBulletproof(context, packageName, resolvedActivity, fallbackIntent)

        if (!fallbackOk) {
            Toast.makeText(context, "Không thể mở ứng dụng này", Toast.LENGTH_SHORT).show()
        }
        return LaunchResult(
            launched = fallbackOk,
            landedOnTargetDisplay = false,
            effectiveDisplayId = currentDisplayId,
            message = reason
        )
    }

    private fun tryStartLocallyBulletproof(
        context: Context,
        packageName: String,
        activityName: String?,
        primaryIntent: Intent
    ): Boolean {
        val launcherCtx = resolveLaunchContext(context)
        val balBundle = buildDisplayOptions(Display.DEFAULT_DISPLAY, null).toBundle()

        // 1. Nếu có Foreground Activity đang mở -> gọi startActivity trực tiếp (không bao giờ bị BAL chặn!)
        if (launcherCtx is Activity) {
            if (runCatching { launcherCtx.startActivity(primaryIntent, balBundle); true }.getOrDefault(false)) {
                return true
            }
        }

        // 2. Đường chuẩn Android 14/15 (targetSdk 35) cho Service giữ SYSTEM_ALERT_WINDOW:
        // PendingIntent.send() kèm MODE_BACKGROUND_ACTIVITY_START_ALLOWED vượt BAL hợp lệ 100%!
        val piLaunched = runCatching {
            val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            val pi = PendingIntent.getActivity(
                launcherCtx,
                (packageName.hashCode() and 0x7FFF) + 4000,
                primaryIntent,
                piFlags
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                pi.send(launcherCtx, 0, null, null, null, null, balBundle)
            } else {
                pi.send()
            }
            true
        }.getOrDefault(false)
        if (piLaunched) return true

        // 3. Dự phòng LauncherApps.startMainActivity kèm balBundle
        val cn = resolveLauncherComponent(launcherCtx, packageName, activityName)
        if (cn != null) {
            val launcherApps = launcherCtx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            if (runCatching { launcherApps.startMainActivity(cn, Process.myUserHandle(), null, balBundle); true }.getOrDefault(false)) {
                return true
            }
            val explicit = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                component = cn
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            }
            if (runCatching { launcherCtx.startActivity(explicit, balBundle); true }.getOrDefault(false)) {
                return true
            }
        }
        if (runCatching { launcherCtx.startActivity(primaryIntent, balBundle); true }.getOrDefault(false)) {
            return true
        }
        return false
    }

    private fun resolveLauncherComponent(
        context: Context,
        packageName: String,
        activityName: String? = null
    ): ComponentName? {
        if (!activityName.isNullOrBlank()) return ComponentName(packageName, activityName)
        return runCatching {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            launcherApps.getActivityList(packageName, Process.myUserHandle()).firstOrNull()?.componentName
        }.getOrNull()
    }

    fun launchAppOnDesktop(
        context: Context,
        packageName: String,
        targetDisplayId: Int,
        placement: DexWindowPlacement = DexWindowPlacement.FULLSCREEN,
        activityName: String? = null,
        allowFallbackToPhone: Boolean = targetDisplayId == Display.DEFAULT_DISPLAY
    ): Boolean {
        val result = launchAppDetailed(
            context = context,
            packageName = packageName,
            targetDisplayId = targetDisplayId,
            placement = placement,
            activityName = activityName,
            allowFallbackToPhone = allowFallbackToPhone
        )
        if (!result.landedOnTargetDisplay && !result.message.isNullOrBlank()) {
            CoverSessionStore.setSystemBlockMessage(result.message)
        }
        return result.launched && result.landedOnTargetDisplay
    }

    private fun isLikelyGamePackage(context: Context, packageName: String): Boolean {
        val info = runCatching { context.packageManager.getApplicationInfo(packageName, 0) }.getOrNull()
        if (info != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (info.category == android.content.pm.ApplicationInfo.CATEGORY_GAME) return true
        }
        val lower = packageName.lowercase()
        return lower.contains("game") || lower.contains("garena") || lower.contains("mihoyo") ||
            lower.contains("roblox") || lower.contains("pubg") || lower.contains("freefire") ||
            lower.contains("supercell") || lower.contains("vng.") || lower.contains("mobile.legends")
    }

    private fun resolveLaunchIntent(context: Context, packageName: String, activityName: String?): Intent? {
        val pmIntent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (pmIntent != null) return pmIntent
        if (!activityName.isNullOrBlank()) {
            return Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                component = ComponentName(packageName, activityName)
            }
        }
        return null
    }

    /**
     * Phân biệt chính xác màn chiếu không dây (Smart View / Miracast / Virtual) với màn rời vật lý có dây (HDMI / USB-C DP / DELL / LG / ASUS / SAMSUNG Monitor):
     * - Chỉ coi là màn chiếu không dây khi thực sự có kiểu TYPE_WIFI/OVERLAY/VIRTUAL hoặc tên chứa từ khóa không dây/ảo!
     * - Màn hình rời có dây mang tên hãng (VD: "DELL U2419H", "LG FULL HD", "SAMSUNG") luôn được nhận là màn vật lý độc lập!
     */
    fun isWirelessOrMirrorDisplay(display: Display): Boolean {
        val type = runCatching {
            Display::class.java.getMethod("getType").invoke(display) as Int
        }.getOrNull()
        // Display.TYPE_EXTERNAL = 2 (HDMI / USB-C DisplayPort), TYPE_WIFI = 3, TYPE_OVERLAY = 4, TYPE_VIRTUAL = 5
        if (type == 2) return false
        if (type != null && type in 3..5) return true

        val name = display.name.orEmpty().lowercase()
        val hasWirelessKeyword = name.contains("wifi") ||
            name.contains("wi-fi") ||
            name.contains("wfd") ||
            name.contains("miracast") ||
            name.contains("smart view") ||
            name.contains("smartview") ||
            name.contains("wireless") ||
            name.contains("cast") ||
            name.contains("virtual") ||
            name.contains("overlay") ||
            name.contains("mirror") ||
            name.contains("scrcpy") ||
            name.contains("airplay")
        if (hasWirelessKeyword) return true

        // Display.FLAG_TRUSTED (1 << 7) hoặc FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS (1 << 6) -> màn vật lý tin cậy
        if ((display.flags and ((1 shl 7) or (1 shl 6))) != 0) return false
        if (name.contains("hdmi") || name.contains("displayport") || name.contains("usb") ||
            name.contains("monitor") || name.contains("dell") || name.contains("asus") ||
            name.contains("benq") || name.contains("viewsonic") || name.contains("aoc") ||
            name.contains("philips") || name.contains("acer") || name.contains("hp")
        ) {
            return false
        }
        // Mặc định màn rời ngoài không có từ khóa không dây được xử lý như màn vật lý hỗ trợ chạy ứng dụng độc lập!
        return false
    }

    /** Đã bật chế độ cửa sổ Desktop (freeform) cho màn rời qua Gỡ lỗi Wi-Fi hay chưa. */
    fun isDesktopWindowingEnabled(context: Context): Boolean = runCatching {
        val cr = context.contentResolver
        android.provider.Settings.Global.getInt(cr, "enable_freeform_support", 0) == 1 ||
            android.provider.Settings.Global.getInt(cr, "force_desktop_mode_on_external_displays", 0) == 1
    }.getOrDefault(false)

    private const val WIRED_BLOCKED_MESSAGE =
        "Màn hình rời chưa cho phép mở ứng dụng độc lập. Hãy ghép nối Gỡ lỗi Wi-Fi 1 lần trong Pixdesk (tự bật chế độ Desktop), sau đó khởi động lại điện thoại."

    private const val MIRROR_MODE_MESSAGE =
        "Phản chiếu không dây (Smart View) chỉ chiếu lại màn hình điện thoại. Để ứng dụng chạy độc lập như máy tính, hãy cắm cáp USB-C → HDMI."

    @Suppress("DEPRECATION")
    private fun computeDesktopPlacementBounds(
        display: Display?,
        placement: DexWindowPlacement,
        reserveTaskbar: Boolean = false
    ): Rect? {
        if (display == null) return null
        if (placement == DexWindowPlacement.FULLSCREEN && !reserveTaskbar) return null
        val dm = DisplayMetrics()
        runCatching { display.getRealMetrics(dm) }
        val w = dm.widthPixels
        val h = dm.heightPixels
        if (w <= 0 || h <= 0 || maxOf(w, h) <= 1150) return null

        val taskScale = (AppRepository.settingsFlow.value.taskScalePercent / 100f).coerceIn(0.75f, 1.35f)
        val taskbarPx = (48f * dm.density.coerceAtLeast(1f) * taskScale).toInt()
        val usableH = (h - taskbarPx).coerceAtLeast(h / 2)
        return when (placement) {
            DexWindowPlacement.FULLSCREEN -> Rect(0, 0, w, usableH)
            DexWindowPlacement.FLOATING -> Rect((w * 0.12f).toInt(), (usableH * 0.06f).toInt(), (w * 0.88f).toInt(), (usableH * 0.94f).toInt())
            DexWindowPlacement.LEFT_HALF -> Rect(12, 12, (w / 2) - 6, usableH - 8)
            DexWindowPlacement.RIGHT_HALF -> Rect((w / 2) + 6, 12, w - 12, usableH - 8)
        }
    }

    fun moveHubToDisplay(context: Context, targetDisplayId: Int): Boolean {
        val targetCls = if (targetDisplayId != Display.DEFAULT_DISPLAY) CoverActivity::class.java else MainActivity::class.java
        val intent = Intent(context, targetCls).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (targetDisplayId != Display.DEFAULT_DISPLAY) {
                putExtra(CoverActivity.EXTRA_RESET_DEFAULT, true)
            }
        }
        if (targetDisplayId == Display.DEFAULT_DISPLAY) {
            return runCatching { context.startActivity(intent); true }.getOrDefault(false)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && canStartActivityOnDisplay(context, targetDisplayId, intent)) {
            val options = ActivityOptions.makeBasic().apply { launchDisplayId = targetDisplayId }
            return runCatching {
                context.startActivity(intent, options.toBundle())
                true
            }.getOrDefault(false)
        }
        return false
    }
}
