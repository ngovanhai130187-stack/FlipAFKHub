package com.flipafk.hub.data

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

object CoverAppLauncher {

    /**
     * Khởi chạy màn hình Desktop PC Pixdesk (DexDesktopActivity) lên màn hình rời (HDMI / USB-C / TV)
     * hoặc trực tiếp trên màn hiện tại khi phản chiếu TV.
     */
    fun launchDexDesktopOnDisplay(context: Context, targetDisplayId: Int): Boolean {
        val intent = Intent(context, DexDesktopActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && targetDisplayId != Display.DEFAULT_DISPLAY) {
            val opts = ActivityOptions.makeBasic().apply { launchDisplayId = targetDisplayId }
            val ok = runCatching {
                context.startActivity(intent, opts.toBundle())
                true
            }.getOrDefault(false)
            if (ok) return true
        }
        if (targetDisplayId == Display.DEFAULT_DISPLAY) {
            return runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
        }
        return false
    }

    /**
     * Khởi chạy ứng dụng trên Màn hình rời DeX hoặc Flex Window bằng API chuẩn LauncherApps.startMainActivity
     * (chính xác từng ComponentName, hỗ trợ đầy đủ 100% app Samsung & app bên thứ 3), kèm fallback Intent an toàn.
     */
    @Suppress("DEPRECATION")
    fun launchAppOnDesktop(
        context: Context,
        packageName: String,
        targetDisplayId: Int,
        placement: DexWindowPlacement = DexWindowPlacement.FULLSCREEN,
        activityName: String? = null
    ): Boolean {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val disp = dm.getDisplay(targetDisplayId)
        val bounds = computeDesktopPlacementBounds(disp, placement)

        // 1. Ưu tiên LauncherApps.startMainActivity (chuẩn Android Launcher - hoạt động tốt nhất trên DeX & Flex!)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activityName.isNullOrBlank()) {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            val cn = ComponentName(packageName, activityName)
            val opts = ActivityOptions.makeBasic().apply {
                launchDisplayId = targetDisplayId
                if (bounds != null) setLaunchBounds(bounds)
            }
            val ok = runCatching {
                launcherApps.startMainActivity(cn, Process.myUserHandle(), null, opts.toBundle())
                true
            }.getOrDefault(false)
            if (ok) return true

            // Nếu bounds freeform bị hệ thống từ chối -> mở lại toàn màn trên đúng targetDisplayId
            if (bounds != null) {
                val plainOpts = ActivityOptions.makeBasic().apply { launchDisplayId = targetDisplayId }
                val plainOk = runCatching {
                    launcherApps.startMainActivity(cn, Process.myUserHandle(), null, plainOpts.toBundle())
                    true
                }.getOrDefault(false)
                if (plainOk) return true
            }
        }

        // 2. Fallback qua PackageManager launchIntent
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: if (!activityName.isNullOrBlank()) {
                Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    component = ComponentName(packageName, activityName)
                }
            } else {
                null
            }

        if (launchIntent == null) {
            Toast.makeText(context, "Không thể mở ứng dụng này", Toast.LENGTH_SHORT).show()
            return false
        }

        launchIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val options = ActivityOptions.makeBasic().apply {
                launchDisplayId = targetDisplayId
                if (bounds != null) setLaunchBounds(bounds)
            }
            if (runCatching { context.startActivity(launchIntent, options.toBundle()); true }.getOrDefault(false)) {
                return true
            }
            if (bounds != null) {
                val plainOpts = ActivityOptions.makeBasic().apply { launchDisplayId = targetDisplayId }
                if (runCatching { context.startActivity(launchIntent, plainOpts.toBundle()); true }.getOrDefault(false)) {
                    return true
                }
            }
        }

        return runCatching {
            context.startActivity(launchIntent)
            true
        }.getOrElse {
            Toast.makeText(
                context,
                "App bị One UI chặn trên màn phụ. Mở MultiStar → Launcher Widget để cấp phép.",
                Toast.LENGTH_LONG
            ).show()
            false
        }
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
        targetDisplayId: Int? = context.display?.displayId,
        flexScaleMode: FlexScaleMode = FlexScaleMode.NATURAL_SYSTEM,
        useFreeformPopup: Boolean = false,
        activityName: String? = null
    ): Boolean {
        val effectiveDisplayId = targetDisplayId ?: context.display?.displayId ?: Display.DEFAULT_DISPLAY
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
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val options = ActivityOptions.makeBasic().apply { launchDisplayId = targetDisplayId }
            runCatching {
                context.startActivity(intent, options.toBundle())
                true
            }.getOrDefault(false)
        } else {
            false
        }
    }
}
