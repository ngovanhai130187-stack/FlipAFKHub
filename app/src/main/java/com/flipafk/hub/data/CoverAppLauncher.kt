package com.flipafk.hub.data

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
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
    val message: String? = null
)

object CoverAppLauncher {

    /**
     * Kiểm tra thực tế từ hệ điều hành Android (API 29+) xem một Display cụ thể có đang BẬT
     * và có CHO PHÉP mở Activity lên đó hay không (tránh gọi startActivity bị nuốt im lặng trên Z Flip 5!).
     */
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

    /**
     * Khởi chạy màn hình Desktop PC Pixdesk (DexDesktopActivity):
     * - Nếu targetDisplayId != DEFAULT_DISPLAY: chỉ trả về true khi Android THỰC SỰ cho phép chạy Activity trên màn rời đó!
     * - Nếu bị One UI hạn chế (Z Flip 5 HDMI mirror-only), trả về false để MainActivity lập tức bật DexComposePresentation full PC lên màn rời!
     */
    fun launchDexDesktopOnDisplay(context: Context, targetDisplayId: Int, allowFallbackToCurrent: Boolean = false): Boolean {
        val intent = Intent(context, DexDesktopActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                if (targetDisplayId != Display.DEFAULT_DISPLAY) Intent.FLAG_ACTIVITY_MULTIPLE_TASK else 0
        }

        if (targetDisplayId != Display.DEFAULT_DISPLAY) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && canStartActivityOnDisplay(context, targetDisplayId, intent)) {
                val opts = ActivityOptions.makeBasic().apply { launchDisplayId = targetDisplayId }
                val ok = runCatching {
                    context.startActivity(intent, opts.toBundle())
                    true
                }.getOrDefault(false)
                if (ok) return true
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
     * Khởi chạy ứng dụng cực ổn định trên cả Màn hình ngoài Flex Window, Màn hình rời DeX và Màn hình trong:
     * 1. Nếu đang mở trên CÙNG màn hình hiện tại (ví dụ: đang ở Flex Window mở app ngay trên Flex Window):
     *    dùng trực tiếp context.startActivity(launchIntent) KHÔNG ép launchDisplayId -> tránh bị Samsung One UI chặn!
     * 2. Nếu mở SANG MÀN HÌNH KHÁC:
     *    kiểm tra canStartActivityOnDisplay() trước; nếu màn đích đang bật & cho phép -> mở đúng lên màn đích!
     *    Nếu màn đích đang TẮT hoặc bị One UI chặn -> tự fallback mở ngay trên màn hiện tại kèm thông báo rõ ràng (KHÔNG BAO GIỜ bấm im re!).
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

        // Trường hợp 1: Mở ứng dụng trên CHÍNH màn hình hiện tại (Màn trong / Màn hình ngoài Flex Window)
        // TỐI ƯU v20.1 (100% tương thích mọi app màn ngoài + chống giật lag/nóng máy):
        // Dùng 4 tầng dự phòng: startActivity -> LauncherApps.startMainActivity -> explicit Component -> Wireless ADB!
        if (targetDisplayId == currentDisplayId) {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val bounds = computeDesktopPlacementBounds(dm.getDisplay(currentDisplayId), placement)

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

            if (currentDisplayId != Display.DEFAULT_DISPLAY && WirelessAdbEngine.isConnected()) {
                WirelessAdbEngine.launchAppOnExternalDisplayAsync(
                    packageName = packageName,
                    activityName = resolvedActivity,
                    displayId = currentDisplayId,
                    freeform = false
                )
                return LaunchResult(true, true, currentDisplayId)
            }

            return LaunchResult(false, false, currentDisplayId, "Hệ thống không cho phép mở ứng dụng này lúc này.")
        }

        // Trường hợp 2: Mở ứng dụng XUYÊN MÀN HÌNH sang targetDisplayId khác (Màn rời DeX hoặc Flex Window)
        // TỐI ƯU v20.1: Chạy lệnh ADB trên IO thread bất đồng bộ (KHÔNG BAO GIỜ chặn Main Thread gây đơ/giật UI!)
        if (WirelessAdbEngine.isConnected()) {
            val useFreeform = placement != DexWindowPlacement.FULLSCREEN
            WirelessAdbEngine.launchAppOnExternalDisplayAsync(
                packageName = packageName,
                activityName = resolvedActivity,
                displayId = targetDisplayId,
                freeform = useFreeform
            )
            return LaunchResult(true, true, targetDisplayId)
        }

        launchIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or
            Intent.FLAG_ACTIVITY_MULTIPLE_TASK

        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val targetDisp = dm.getDisplay(targetDisplayId)
        val targetReady = targetDisp != null && targetDisp.state != Display.STATE_OFF
        val allowedOnTarget = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            targetReady &&
            canStartActivityOnDisplay(context, targetDisplayId, launchIntent)

        if (targetReady && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (allowedOnTarget) {
                val bounds = computeDesktopPlacementBounds(targetDisp, placement)
                val opts = ActivityOptions.makeBasic().apply {
                    launchDisplayId = targetDisplayId
                    if (bounds != null) setLaunchBounds(bounds)
                }
                if (runCatching { context.startActivity(launchIntent, opts.toBundle()); true }.getOrDefault(false)) {
                    return LaunchResult(true, true, targetDisplayId)
                }
                if (bounds != null) {
                    val plainOpts = ActivityOptions.makeBasic().apply { launchDisplayId = targetDisplayId }
                    if (runCatching { context.startActivity(launchIntent, plainOpts.toBundle()); true }.getOrDefault(false)) {
                        return LaunchResult(true, true, targetDisplayId)
                    }
                }
            }
            // Dự phòng mạnh trên Samsung One UI: LauncherApps.startMainActivity đôi khi vượt qua giới hạn màn hình ngoài tốt hơn startActivity!
            val cn = resolveLauncherComponent(context, packageName, resolvedActivity)
            if (cn != null) {
                val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
                val plainOpts = ActivityOptions.makeBasic().apply { launchDisplayId = targetDisplayId }
                if (runCatching { launcherApps.startMainActivity(cn, Process.myUserHandle(), null, plainOpts.toBundle()); true }.getOrDefault(false)) {
                    return LaunchResult(true, true, targetDisplayId)
                }
            }
        }

        // Nếu đang mở trên màn rời DeX mà allowFallbackToPhone == false -> TUYỆT ĐỐI KHÔNG ném app về màn điện thoại!
        if (!allowFallbackToPhone) {
            return LaunchResult(
                launched = false,
                landedOnTargetDisplay = false,
                effectiveDisplayId = targetDisplayId,
                message = "One UI chặn mở app trên màn rời #$targetDisplayId. Hãy ghép nối Gỡ lỗi Wi-Fi 1 lần trong Pixdesk để mở MỌI ứng dụng trực tiếp trên màn DeX!"
            )
        }

        // Fallback an toàn cho Flex Window / Màn trong: mở ngay trên màn hiện tại bằng bộ 3 tầng chống lỗi!
        val reason = when {
            targetDisp == null -> "Không tìm thấy màn hình #$targetDisplayId — đã mở trên màn hiện tại."
            targetDisp.state == Display.STATE_OFF -> "Màn hình #$targetDisplayId đang tắt — đã mở trên màn hiện tại."
            else -> "One UI hạn chế mở trực tiếp lên màn #$targetDisplayId (ghép Gỡ lỗi Wi-Fi 1 lần để mở 100% app không giới hạn) — đã mở ngay trên màn hiện tại."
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
        if (runCatching { context.startActivity(primaryIntent); true }.getOrDefault(false)) {
            return true
        }
        val cn = resolveLauncherComponent(context, packageName, activityName)
        if (cn != null) {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            if (runCatching { launcherApps.startMainActivity(cn, Process.myUserHandle(), null, null); true }.getOrDefault(false)) {
                return true
            }
            val explicit = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                component = cn
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            }
            if (runCatching { context.startActivity(explicit); true }.getOrDefault(false)) {
                return true
            }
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
        activityName: String? = null
    ): Boolean {
        val result = launchAppDetailed(context, packageName, targetDisplayId, placement, activityName)
        if (result.launched && !result.landedOnTargetDisplay && !result.message.isNullOrBlank()) {
            CoverSessionStore.setSystemBlockMessage(result.message)
        }
        return result.launched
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

    @Suppress("DEPRECATION")
    private fun computeDesktopPlacementBounds(display: Display?, placement: DexWindowPlacement): Rect? {
        if (display == null || placement == DexWindowPlacement.FULLSCREEN) return null
        val dm = DisplayMetrics()
        runCatching { display.getRealMetrics(dm) }
        val w = dm.widthPixels
        val h = dm.heightPixels
        if (w <= 0 || h <= 0 || maxOf(w, h) <= 1150) return null

        val usableH = (h - 84).coerceAtLeast(h / 2)
        return when (placement) {
            DexWindowPlacement.FULLSCREEN -> null
            DexWindowPlacement.FLOATING -> Rect((w * 0.12f).toInt(), (usableH * 0.06f).toInt(), (w * 0.88f).toInt(), (usableH * 0.94f).toInt())
            DexWindowPlacement.LEFT_HALF -> Rect(12, 12, (w / 2) - 6, usableH - 8)
            DexWindowPlacement.RIGHT_HALF -> Rect((w / 2) + 6, 12, w - 12, usableH - 8)
        }
    }

    fun launchApp(
        context: Context,
        packageName: String,
        targetDisplayId: Int? = null,
        flexScaleMode: FlexScaleMode = FlexScaleMode.NATURAL_SYSTEM,
        useFreeformPopup: Boolean = false,
        activityName: String? = null
    ): Boolean {
        val fallbackId = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) context.display?.displayId else null
        }.getOrNull() ?: Display.DEFAULT_DISPLAY
        val effectiveDisplayId = targetDisplayId ?: fallbackId
        val placement = if (useFreeformPopup && effectiveDisplayId != Display.DEFAULT_DISPLAY) {
            DexWindowPlacement.FLOATING
        } else {
            DexWindowPlacement.FULLSCREEN
        }
        return launchAppOnDesktop(
            context = context,
            packageName = packageName,
            targetDisplayId = effectiveDisplayId,
            placement = placement,
            activityName = activityName
        )
    }

    fun moveHubToDisplay(context: Context, targetDisplayId: Int): Boolean {
        val targetCls = if (targetDisplayId != Display.DEFAULT_DISPLAY) CoverActivity::class.java else MainActivity::class.java
        val intent = Intent(context, targetCls).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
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
