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
import com.flipafk.hub.dexb.DexbEngineManager
import com.flipafk.hub.dexb.DexbRemote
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

    @Volatile
    private var externalDesktopActivityRef: WeakReference<Activity>? = null

    @Volatile
    private var externalDesktopActivityDisplayId: Int = Display.INVALID_DISPLAY

    fun registerForegroundActivity(activity: Activity?) {
        foregroundActivityRef = activity?.let { WeakReference(it) }
    }

    fun registerExternalDesktopActivity(activity: Activity?, displayId: Int) {
        if (activity == null || displayId == Display.INVALID_DISPLAY || displayId == Display.DEFAULT_DISPLAY) {
            externalDesktopActivityRef = null
            externalDesktopActivityDisplayId = Display.INVALID_DISPLAY
        } else {
            externalDesktopActivityRef = WeakReference(activity)
            externalDesktopActivityDisplayId = displayId
        }
    }

    fun getExternalDesktopActivity(displayId: Int): Activity? {
        if (displayId != externalDesktopActivityDisplayId) return null
        val live = externalDesktopActivityRef?.get()
        return if (live != null && !live.isFinishing && !live.isDestroyed) live else null
    }

    fun getForegroundActivity(): Activity? {
        val live = foregroundActivityRef?.get()
        return if (live != null && !live.isFinishing && !live.isDestroyed) live else null
    }

    /**
     * Xác định chính xác màn hình điện thoại ĐANG SÁNG (tuyệt đối tôn trọng trạng thái gập Z Flip 5!):
     * - Khi đang gập máy (Display #0 tắt & Màn ngoài Flex đang bật) -> trả về Cover Display ID (#1).
     * - Khi Activity đang chạy trên màn hình ngoài -> trả về đúng Display ID của màn ngoài.
     * - Chỉ trả về Display.DEFAULT_DISPLAY (#0) khi máy thực sự đang mở màn hình trong!
     */
    fun resolveActivePhoneDisplayId(context: Context): Int {
        val dm = runCatching { context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager }.getOrNull()
        val defDisp = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        val innerScreenAwake = defDisp != null && defDisp.state == Display.STATE_ON
        if (!innerScreenAwake && dm != null) {
            val activeCover = dm.displays.firstOrNull {
                it.state == Display.STATE_ON && com.flipafk.hub.model.DisplayProfile.isBuiltInCoverDisplay(it)
            }
            if (activeCover != null) return activeCover.displayId
        }
        val fg = getForegroundActivity()
        val fgDispId = if (fg != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { fg.display?.displayId }.getOrNull()
        } else null
        if (fgDispId != null && fgDispId != Display.INVALID_DISPLAY) {
            val disp = dm?.getDisplay(fgDispId)
            val isBuiltInOrDefault = fgDispId == Display.DEFAULT_DISPLAY ||
                (disp != null && com.flipafk.hub.model.DisplayProfile.isBuiltInCoverDisplay(disp))
            if (isBuiltInOrDefault) return fgDispId
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val ctxDispId = runCatching { context.display?.displayId }.getOrNull()
            if (ctxDispId != null && ctxDispId != Display.INVALID_DISPLAY) {
                val disp = dm?.getDisplay(ctxDispId)
                if (disp != null && com.flipafk.hub.model.DisplayProfile.isBuiltInCoverDisplay(disp)) {
                    return ctxDispId
                }
            }
        }
        return Display.DEFAULT_DISPLAY
    }

    private fun resolveLaunchContext(fallback: Context, preferredDisplayId: Int? = null): Context {
        if (preferredDisplayId != null && preferredDisplayId != Display.DEFAULT_DISPLAY) {
            val dexAct = getExternalDesktopActivity(preferredDisplayId)
            if (dexAct != null) return dexAct
        }
        if (fallback is Activity && !fallback.isFinishing && !fallback.isDestroyed) {
            val fbDispId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { fallback.display?.displayId }.getOrNull()
            } else null
            if (preferredDisplayId == null || fbDispId == null || fbDispId == preferredDisplayId) {
                return fallback
            }
        }
        val live = foregroundActivityRef?.get()
        if (live != null && !live.isFinishing && !live.isDestroyed) {
            val liveDispId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { live.display?.displayId }.getOrNull()
            } else null
            if (preferredDisplayId == null || liveDispId == null || liveDispId == preferredDisplayId) {
                return live
            }
        }
        return if (fallback is Activity && !fallback.isFinishing && !fallback.isDestroyed) fallback else live ?: fallback
    }

    /**
     * Tạo ActivityOptions chuẩn Open Android DeX (`shapeForDesktop`):
     * - Chỉ gắn `launchDisplayId` khi `displayId >= 0` (truyền `null` để làm bản `withoutLaunchDisplay` khi One UI chặn `Permission Denial: launchDisplayId`).
     * - Gắn `setLaunchBounds(bounds)` và gọi `setLaunchWindowingMode(5)` (WINDOWING_MODE_FREEFORM) qua reflection an toàn.
     */
    fun buildDesktopOptions(
        displayId: Int?,
        bounds: Rect? = null,
        freeform: Boolean = false
    ): ActivityOptions {
        val opts = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (displayId != null && displayId >= 0) {
                opts.launchDisplayId = displayId
            }
            if (bounds != null) opts.setLaunchBounds(bounds)
        }
        if (freeform) {
            runCatching {
                ActivityOptions::class.java
                    .getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
                    .invoke(opts, 5)
            }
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

    private fun buildDisplayOptions(displayId: Int, bounds: Rect? = null): ActivityOptions =
        buildDesktopOptions(displayId = displayId, bounds = bounds, freeform = bounds != null)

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
        val launcherCtx = resolveLaunchContext(context)
        val intent = Intent(launcherCtx, DexDesktopActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        }

        if (targetDisplayId != Display.DEFAULT_DISPLAY) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val opts = buildDisplayOptions(targetDisplayId, null)
                val bundle = opts.toBundle()
                // Ưu tiên gọi trực tiếp từ Foreground Activity (MainActivity/CoverActivity) để không bị BAL chặn!
                if (launcherCtx is Activity) {
                    if (runCatching { launcherCtx.startActivity(intent, bundle); true }.getOrDefault(false)) {
                        return true
                    }
                }
                // Dự phòng PendingIntent BAL-safe khi gọi từ CoverWorkspaceService
                val piOk = runCatching {
                    val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
                    val pi = PendingIntent.getActivity(launcherCtx, 8801, intent, piFlags, bundle)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        pi.send(launcherCtx, 0, null, null, null, null, bundle)
                    } else {
                        pi.send()
                    }
                    true
                }.getOrDefault(false)
                if (piOk) return true
                if (runCatching { launcherCtx.startActivity(intent, bundle); true }.getOrDefault(false)) {
                    return true
                }
            }
            if (WirelessAdbEngine.isConnected()) {
                WirelessAdbEngine.launchDexDesktopActivityOnDisplayAsync(targetDisplayId)
                return true
            }
            if (!allowFallbackToCurrent) return false
        }

        return runCatching {
            val localIntent = Intent(launcherCtx, DexDesktopActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            launcherCtx.startActivity(localIntent)
            true
        }.getOrDefault(false)
    }

    /**
     * Khởi chạy ứng dụng lên màn hình ngoài (DELL E2314H / HDMI / USB-C / Smart View) chuẩn V1.2.0:
     * - Ưu tiên gọi `startActivity(intent, options.toBundle())` từ Foreground Activity (`MainActivity`/`CoverActivity`) để KHÔNG bị BAL Android 14+ chặn.
     * - Gắn đầy đủ cờ `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_MULTIPLE_TASK | FLAG_ACTIVITY_RESET_TASK_IF_NEEDED`, đặt `options.launchDisplayId = externalDisplayId`.
     * - Tính `options.launchBounds` trừ đúng chiều cao thanh Taskbar cho cả 4 chế độ (`Toàn màn`, `Cửa sổ`, `Trái`, `Phải`), không dùng reflection ép windowing mode.
     * - Chỉ đi nhánh ADB khi socket đang kết nối thật (`isConnected()`), tránh bị treo chờ timeout khi chưa bật ADB!
     */
    fun launchAppOnExternalDisplay(
        context: Context,
        packageName: String,
        externalDisplayId: Int,
        placement: DexWindowPlacement = DexWindowPlacement.FULLSCREEN,
        activityName: String? = null,
        onResult: (LaunchResult) -> Unit = {}
    ) {
        launchAppIndependentOnDex(
            context = context,
            packageName = packageName,
            externalDisplayId = externalDisplayId,
            placement = placement,
            activityName = activityName,
            onResult = onResult
        )
    }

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
        val fullscreen = placement == DexWindowPlacement.FULLSCREEN
        if (resolvedActivity != null) {
            val sent = DexbEngineManager.get(context).launchOnDesktop(
                externalDisplayId,
                "$packageName/$resolvedActivity",
                fullscreen
            ) { result ->
                val desktopId = DexbRemote.desktopDisplayId
                if (result.isSuccess) snapToHalf(context, dm, packageName, desktopId, placement)
                onResult(
                    LaunchResult(
                        launched = result.isSuccess,
                        landedOnTargetDisplay = result.isSuccess,
                        effectiveDisplayId = if (result.isSuccess) desktopId else externalDisplayId,
                        message = result.exceptionOrNull()?.message
                    )
                )
            }
            if (sent) return
        }
        val isMirrorDisplay = isWirelessOrMirrorDisplay(extDisp)
        val targetBounds = computeDesktopPlacementBounds(
            display = extDisp,
            placement = placement,
            reserveTaskbar = true,
            context = context,
            packageName = packageName,
            activityName = resolvedActivity
        )

        AccessibilityGuardManager.prepareForSensitiveAppLaunch(context, packageName) {
            fun handleStrictExternalOnlyRun() {
                // KIẾN TRÚC DeX ĐỘC LẬP V1.2.2 (Tham khảo FlipEx + Open Android DeX + SmartDock):
                // 1. TUYỆT ĐỐI KHÔNG chặn trước bằng `isActivityStartAllowedOnDisplay()` (One UI Z Flip 5 trả false sai!).
                // 2. Thử mở trực tiếp từ `DexDesktopActivity` (nằm sẵn trên màn rời -> dùng `withoutLaunchDisplay` vượt Permission Denial!),
                //    sau đó `startActivity(launchDisplayId)` / `PendingIntent` / `LauncherApps`.
                // 3. Nếu `DexDesktopActivity` chưa nằm trên màn rời -> đẩy thẳng Intent trampoline sang `DexDesktopActivity`
                //    trên `externalDisplayId` để mở ứng dụng từ BÊN TRONG màn rời — KHÔNG phản chiếu về điện thoại!
                val nativeOk = tryStartStrictlyOnExternalDisplay(
                    context = context,
                    packageName = packageName,
                    resolvedActivity = resolvedActivity,
                    targetDisp = extDisp,
                    placement = placement,
                    requireDisplayAllowed = false
                )
                if (nativeOk) {
                    onResult(LaunchResult(true, true, externalDisplayId, mirroredOnExternal = false))
                    return
                }
                // Tầng 2.5 (Trampoline qua DexDesktopActivity trên chính externalDisplayId):
                if (launchViaExternalDesktopTrampoline(context, externalDisplayId, packageName, resolvedActivity, placement)) {
                    onResult(LaunchResult(true, true, externalDisplayId, mirroredOnExternal = false))
                    return
                }
                onResult(
                    LaunchResult(
                        launched = false,
                        landedOnTargetDisplay = false,
                        effectiveDisplayId = externalDisplayId,
                        message = "One UI yêu cầu ghép nối Gỡ lỗi Wi-Fi 1 lần (trong Pixdesk) để mở độc lập '$packageName' trên màn hình rời.",
                        mirroredOnExternal = false
                    )
                )
            }

            // Tầng 1 (Chuẩn FlipEx / SmartDock): Nếu Wireless ADB đang kết nối HOẶC đã ghép nối sẵn -> tự nối nhanh & mở bằng UID 2000!
            if (WirelessAdbEngine.isConnected() || WirelessAdbEngine.isPaired(context)) {
                val useFreeform = placement != DexWindowPlacement.FULLSCREEN && !BankingAppCompat.isBankingOrSensitiveApp(packageName)
                WirelessAdbEngine.launchAppOnExternalDisplayAsync(
                    packageName = packageName,
                    activityName = resolvedActivity,
                    displayId = externalDisplayId,
                    freeform = useFreeform,
                    boundsRect = targetBounds,
                    isMirrorDisplay = isMirrorDisplay
                ) { adbOk ->
                    if (adbOk) {
                        onResult(LaunchResult(true, true, externalDisplayId, mirroredOnExternal = false))
                    } else {
                        handleStrictExternalOnlyRun()
                    }
                }
                return@prepareForSensitiveAppLaunch
            }

            // Tầng 2: Native Multi-Display chuẩn Open Android DeX (0 chặn giả, 0 phản chiếu về điện thoại!)
            handleStrictExternalOnlyRun()
        }
    }

    /** Xếp cửa sổ vừa mở vào nửa trái/phải desktop; cửa sổ tự do và toàn màn hình để One UI tự đặt. */
    private fun snapToHalf(
        context: Context,
        displayManager: DisplayManager,
        packageName: String,
        desktopId: Int,
        placement: DexWindowPlacement
    ) {
        if (placement != DexWindowPlacement.LEFT_HALF && placement != DexWindowPlacement.RIGHT_HALF) return
        if (!WirelessAdbEngine.isConnected()) return
        val desktop = displayManager.getDisplay(desktopId) ?: return
        val bounds = computeDesktopPlacementBounds(
            display = desktop,
            placement = placement,
            reserveTaskbar = true,
            context = context,
            packageName = packageName
        )
        WirelessAdbEngine.reclaimTaskToDisplayAsync(packageName, desktopId, bounds)
    }

    /**
     * Trampoline chuẩn Open Android DeX: đẩy yêu cầu mở app sang `DexDesktopActivity` đang/sẽ chạy trên chính `externalDisplayId`,
     * để Activity trên màn rời tự mở ứng dụng con trực tiếp trên màn rời (không bị One UI chặn cross-display)!
     */
    private fun launchViaExternalDesktopTrampoline(
        context: Context,
        externalDisplayId: Int,
        packageName: String,
        activityName: String?,
        placement: DexWindowPlacement
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || externalDisplayId == Display.DEFAULT_DISPLAY) return false
        val launcherCtx = resolveLaunchContext(context)
        val intent = Intent(launcherCtx, DexDesktopActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                Intent.FLAG_ACTIVITY_NO_ANIMATION
            putExtra(DexDesktopActivity.EXTRA_TRAMPOLINE_PKG, packageName)
            if (!activityName.isNullOrBlank()) {
                putExtra(DexDesktopActivity.EXTRA_TRAMPOLINE_ACTIVITY, activityName)
            }
            putExtra(DexDesktopActivity.EXTRA_TRAMPOLINE_PLACEMENT, placement.name)
        }
        val opts = buildDisplayOptions(externalDisplayId, null).toBundle()
        if (launcherCtx is Activity && runCatching { launcherCtx.startActivity(intent, opts); true }.getOrDefault(false)) {
            return true
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        return runCatching {
            val pi = PendingIntent.getActivity(launcherCtx, 8899, intent, piFlags, opts)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                pi.send(launcherCtx, 0, null, null, null, null, opts)
            } else {
                pi.send()
            }
            true
        }.getOrDefault(false)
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
        // Ưu tiên Activity ĐANG CHẠY TRỰC TIẾP trên màn hình rời (DexDesktopActivity) -> vượt kiểm tra cross-display của Android 14/15/16 KHÔNG cần ADB!
        val dexActivityOnTarget = getExternalDesktopActivity(targetDisplayId)
        val launcherCtx = dexActivityOnTarget ?: resolveLaunchContext(context)
        val isSensitive = BankingAppCompat.isBankingOrSensitiveApp(packageName)
        val launchIntent = resolveLaunchIntent(launcherCtx, packageName, resolvedActivity) ?: return false
        val cleanIntent = Intent(launchIntent).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        }
        launchIntent.flags = if (isSensitive || placement == DexWindowPlacement.FULLSCREEN) {
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        } else {
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        }

        if (requireDisplayAllowed && !canStartActivityOnDisplay(launcherCtx, targetDisplayId, cleanIntent)) {
            return false
        }

        // Tính launchBounds trừ chiều cao Taskbar cho ĐỦ CẢ 4 CHẾ ĐỘ (Toàn màn / Cửa sổ / Trái / Phải), không dùng reflection!
        val bounds = if (isSensitive) null else computeDesktopPlacementBounds(
            display = targetDisp,
            placement = placement,
            reserveTaskbar = true,
            context = launcherCtx,
            packageName = packageName,
            activityName = resolvedActivity
        )
        val useFreeform = placement != DexWindowPlacement.FULLSCREEN && !isSensitive
        val optsWithBounds = buildDesktopOptions(targetDisplayId, bounds, freeform = useFreeform).toBundle()
        val optsPlain = buildDesktopOptions(targetDisplayId, null, freeform = false).toBundle()
        // Bản `withoutLaunchDisplay` chuẩn Open Android DeX (LauncherActivity.java:1105):
        // bỏ `launchDisplayId` khi gọi từ DexDesktopActivity đang nằm sẵn trên màn rời -> vượt lỗi `Permission Denial: launchDisplayId` trên Z Flip 5!
        val optsNoDisplayIdWithBounds = buildDesktopOptions(null, bounds, freeform = useFreeform).toBundle()
        val optsNoDisplayIdPlain = buildDesktopOptions(null, null, freeform = false).toBundle()

        // 1. Ưu tiên cao nhất (chuẩn Open Android DeX): Gọi trực tiếp từ DexDesktopActivity ĐANG NẰM TRÊN màn rời!
        // Khi gọi từ Activity đang chạy sẵn trên `targetDisplayId`, cả `withDisplayId` lẫn `withoutLaunchDisplay` đều mở lên ĐÚNG màn rời!
        if (dexActivityOnTarget != null) {
            if (runCatching { dexActivityOnTarget.startActivity(launchIntent, optsWithBounds); true }.getOrDefault(false)) {
                return true
            }
            if (bounds != null && runCatching { dexActivityOnTarget.startActivity(launchIntent, optsPlain); true }.getOrDefault(false)) {
                return true
            }
            if (runCatching { dexActivityOnTarget.startActivity(launchIntent, optsNoDisplayIdWithBounds); true }.getOrDefault(false)) {
                if (WirelessAdbEngine.isConnected()) {
                    WirelessAdbEngine.reclaimTaskToDisplayAsync(packageName, targetDisplayId, bounds)
                }
                return true
            }
            if (runCatching { dexActivityOnTarget.startActivity(cleanIntent, optsNoDisplayIdPlain); true }.getOrDefault(false)) {
                if (WirelessAdbEngine.isConnected()) {
                    WirelessAdbEngine.reclaimTaskToDisplayAsync(packageName, targetDisplayId, bounds)
                }
                return true
            }
        }

        // 1.2 Gọi startActivity() từ Foreground Activity trên điện thoại với explicit launchDisplayId
        if (launcherCtx is Activity && launcherCtx !== dexActivityOnTarget) {
            if (runCatching { launcherCtx.startActivity(launchIntent, optsWithBounds); true }.getOrDefault(false)) {
                return true
            }
            if (bounds != null && runCatching { launcherCtx.startActivity(launchIntent, optsPlain); true }.getOrDefault(false)) {
                return true
            }
            if (runCatching { launcherCtx.startActivity(cleanIntent, optsPlain); true }.getOrDefault(false)) {
                return true
            }
        }

        // 1.5 Dự phòng DisplayContext gắn trực tiếp vào targetDisp (luôn kèm launchDisplayId!)
        val dispCtx = runCatching { context.createDisplayContext(targetDisp) }.getOrNull()
        if (dispCtx != null) {
            if (runCatching { dispCtx.startActivity(cleanIntent, optsWithBounds); true }.getOrDefault(false)) {
                return true
            }
            if (runCatching { dispCtx.startActivity(cleanIntent, optsPlain); true }.getOrDefault(false)) {
                return true
            }
        }

        // 2. Đường chuẩn vượt BAL khi gọi từ Service / Taskbar: PendingIntent.send() kèm launchDisplayId + launchBounds!
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val piWithBoundsOk = runCatching {
            val pi = PendingIntent.getActivity(
                launcherCtx,
                (packageName.hashCode() and 0x7FFF) + 9000,
                launchIntent,
                piFlags,
                optsWithBounds
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                pi.send(launcherCtx, 0, null, null, null, null, optsWithBounds)
            } else {
                pi.send()
            }
            true
        }.getOrDefault(false)
        if (piWithBoundsOk) return true

        if (bounds != null) {
            val piPlainOk = runCatching {
                val pi = PendingIntent.getActivity(
                    launcherCtx,
                    (packageName.hashCode() and 0x7FFF) + 9500,
                    launchIntent,
                    piFlags,
                    optsPlain
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    pi.send(launcherCtx, 0, null, null, null, null, optsPlain)
                } else {
                    pi.send()
                }
                true
            }.getOrDefault(false)
            if (piPlainOk) return true
        }

        // 3. Dự phòng startActivity trực tiếp từ context + LauncherApps.startMainActivity
        if (runCatching { launcherCtx.startActivity(launchIntent, optsWithBounds); true }.getOrDefault(false)) {
            return true
        }
        if (bounds != null && runCatching { launcherCtx.startActivity(launchIntent, optsPlain); true }.getOrDefault(false)) {
            return true
        }
        val cn = resolveLauncherComponent(launcherCtx, packageName, resolvedActivity)
        if (cn != null) {
            val launcherApps = launcherCtx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            if (runCatching { launcherApps.startMainActivity(cn, Process.myUserHandle(), bounds, optsWithBounds); true }.getOrDefault(false)) {
                return true
            }
            if (bounds != null && runCatching { launcherApps.startMainActivity(cn, Process.myUserHandle(), null, optsPlain); true }.getOrDefault(false)) {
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
            if (isOnCoverDisplay && com.flipafk.hub.cover.CoverTaskGuard.shouldDebounceEvent("launch:$currentDisplayId:$packageName", 300L)) {
                return LaunchResult(true, true, currentDisplayId)
            }

            fun performCoverOrLocalStart() {
                if (isOnCoverDisplay) {
                    CoverSessionStore.recordCoverUserAppLaunch(packageName)
                    // V1.2.2 CHỐNG LẮC LƯ / CHUYỂN CẢNH KÉP TRÊN MÀN HÌNH NGOÀI:
                    // Mở TRỰC TIẾP 0ms từ chính Activity đang chạy trên màn hình ngoài (KHÔNG dùng `am start -S` async gây giựt 2 nhịp!),
                    // KHÔNG tắt animation hệ thống bất thường trừ khi cần thiết, và chỉ dự phòng ADB nếu startActivity native thất bại!
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        val launcherCtx = resolveLaunchContext(context, preferredDisplayId = currentDisplayId)
                        launchIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                        val coverOpts = ActivityOptions.makeBasic().apply {
                            launchDisplayId = currentDisplayId
                            setLaunchBounds(null)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                runCatching {
                                    setPendingIntentBackgroundActivityStartMode(
                                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                                    )
                                }
                            }
                        }
                        if (runCatching { launcherCtx.startActivity(launchIntent, coverOpts.toBundle()); true }.getOrDefault(false)) {
                            return
                        }
                        val cn = resolveLauncherComponent(launcherCtx, packageName, resolvedActivity)
                        if (cn != null) {
                            val launcherApps = launcherCtx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
                            if (runCatching { launcherApps.startMainActivity(cn, Process.myUserHandle(), null, coverOpts.toBundle()); true }.getOrDefault(false)) {
                                return
                            }
                        }
                        val piOk = runCatching {
                            val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
                            val pi = PendingIntent.getActivity(
                                launcherCtx,
                                (packageName.hashCode() and 0x7FFF) + 6000,
                                launchIntent,
                                piFlags
                            )
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                pi.send(launcherCtx, 0, null, null, null, null, coverOpts.toBundle())
                            } else {
                                pi.send()
                            }
                            true
                        }.getOrDefault(false)
                        if (piOk) return
                    }
                    if (WirelessAdbEngine.isConnected()) {
                        WirelessAdbEngine.launchAppOnCoverDisplayAsync(
                            packageName = packageName,
                            activityName = resolvedActivity,
                            coverDisplayId = currentDisplayId
                        )
                        return
                    }
                }

                // Khi mở app trên màn hình trong (DEFAULT_DISPLAY) hoặc màn ngoài -> LUÔN mở toàn màn hình chuẩn Android (bounds = null)
                val bounds = if (isBankingApp || isOnCoverDisplay || currentDisplayId == Display.DEFAULT_DISPLAY) {
                    null
                } else {
                    computeDesktopPlacementBounds(dm.getDisplay(currentDisplayId), placement)
                }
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

            // Mở app trên màn hình trong (DEFAULT_DISPLAY): luôn mở bình thường toàn màn hình chuẩn Android (không setLaunchBounds!)
            val bounds = if (isBankingApp || currentDisplayId == Display.DEFAULT_DISPLAY) {
                null
            } else {
                computeDesktopPlacementBounds(dm.getDisplay(currentDisplayId), placement)
            }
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
        val targetIsCoverDisplay = targetDisp != null && com.flipafk.hub.model.DisplayProfile.isBuiltInCoverDisplay(targetDisp)
        val effectiveAllowFallback = allowFallbackToPhone && (targetDisplayId == Display.DEFAULT_DISPLAY || targetIsCoverDisplay)
        if (targetDisp != null && targetDisp.state != Display.STATE_OFF) {
            val effectivePlacement = if (targetIsCoverDisplay) DexWindowPlacement.FULLSCREEN else placement
            if (tryStartStrictlyOnExternalDisplay(
                    context = context,
                    packageName = packageName,
                    resolvedActivity = resolvedActivity,
                    targetDisp = targetDisp,
                    placement = effectivePlacement,
                    requireDisplayAllowed = false
                )
            ) {
                return LaunchResult(true, true, targetDisplayId)
            }
        }

        // Nếu đang mở trên màn rời DeX -> TUYỆT ĐỐI KHÔNG ném app về màn điện thoại!
        if (!effectiveAllowFallback) {
            if (!targetIsCoverDisplay && targetDisplayId != Display.DEFAULT_DISPLAY &&
                launchViaExternalDesktopTrampoline(context, targetDisplayId, packageName, resolvedActivity, placement)
            ) {
                return LaunchResult(true, true, targetDisplayId)
            }
            return LaunchResult(
                launched = false,
                landedOnTargetDisplay = false,
                effectiveDisplayId = targetDisplayId,
                message = "Hãy kết nối Gỡ lỗi Wi-Fi 1 lần trong Pixdesk để mở độc lập mọi ứng dụng trên màn rời #$targetDisplayId."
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
        // TUYỆT ĐỐI KHÔNG ép Display.DEFAULT_DISPLAY khi đang gập máy trên màn ngoài Flex Window!
        val activeDisplayId = resolveActivePhoneDisplayId(launcherCtx)
        val balBundle = buildDisplayOptions(activeDisplayId, null).toBundle()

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

    private const val SMART_VIEW_DESKTOP_WINDOW_HINT =
        "Smart View TV đang chặn ứng dụng Android chạy trực tiếp trên màn rời — đang mở ngay trong cửa sổ PC DeX trên TV (điện thoại giữ nguyên làm Remote/Chuột)."

    @Suppress("DEPRECATION")
    private fun computeDesktopPlacementBounds(
        display: Display?,
        placement: DexWindowPlacement,
        reserveTaskbar: Boolean = true,
        context: Context? = null,
        packageName: String? = null,
        activityName: String? = null
    ): Rect? {
        if (display == null) return null
        if (placement == DexWindowPlacement.FULLSCREEN && !reserveTaskbar) return null
        val dm = DisplayMetrics()
        runCatching { display.getRealMetrics(dm) }
        val w = dm.widthPixels
        val h = dm.heightPixels
        if (w <= 0 || h <= 0) return null

        val taskScale = (AppRepository.settingsFlow.value.taskScalePercent / 100f).coerceIn(0.75f, 1.35f)
        val taskbarPx = if (reserveTaskbar) (48f * dm.density.coerceAtLeast(1f) * taskScale).toInt() else 0

        // Kiến trúc Open Android DeX: ở chế độ Cửa sổ nổi, khôi phục đúng vị trí/kích thước cũ của ứng dụng (WindowMemory)
        // hoặc xếp tầng (Cascade) tự động để không chồng khít các cửa sổ!
        if (placement == DexWindowPlacement.FLOATING && context != null && !packageName.isNullOrBlank()) {
            val key = com.flipafk.hub.dex.DexWindowMemory.keyFor(context, packageName, activityName)
            val recalled = com.flipafk.hub.dex.DexWindowMemory.recall(context, key, w, h, taskbarPx)
            if (recalled != null) return recalled
            return com.flipafk.hub.dex.DexWindowMemory.nextCascadeBounds(
                displayWidth = w,
                displayHeight = h,
                bottomInsetPx = taskbarPx,
                density = dm.density
            ).toAndroidRect()
        }

        val overscanPct = com.flipafk.hub.dex.ExternalDisplayManager.state.value.profile.overscanPercent
        return com.flipafk.hub.dex.ExternalDisplayManager.computeResponsiveLaunchBounds(
            widthPx = w,
            heightPx = h,
            taskbarHeightPx = taskbarPx,
            overscanPercent = overscanPct,
            placement = placement
        )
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
