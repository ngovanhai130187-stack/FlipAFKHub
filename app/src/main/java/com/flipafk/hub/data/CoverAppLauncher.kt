package com.flipafk.hub.data

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import android.widget.Toast
import com.flipafk.hub.MainActivity

enum class FlexScaleMode(val id: String, val label: String) {
    FIT_FLEX_FULL("fit_full", "Khớp Flex (720×748)"),
    SAFE_NOTCH_4_3("safe_4_3", "Gọn tránh Camera"),
    NATURAL_SYSTEM("natural", "Mặc định One UI");

    companion object {
        fun fromId(id: String?): FlexScaleMode =
            entries.firstOrNull { it.id == id } ?: NATURAL_SYSTEM
    }
}

object CoverAppLauncher {

    /**
     * Khởi chạy ứng dụng trên đúng màn hình đích (Flex Window 720x748 hoặc Màn rời DeX):
     * - KHÔNG gắn FLAG_ACTIVITY_LAUNCH_ADJACENT trên màn hình ngoài (tránh bị One UI đẩy về màn trong!)
     * - KHÔNG ép launchBounds khi mở trên Flex Window không phải Freeform (tránh bị SecurityException rồi rơi về màn trong)
     * - Chỉ áp dụng launchBounds khi mở dạng Cửa sổ nổi (Freeform) trên màn hình rời rộng (> 1150px)
     */
    @Suppress("DEPRECATION")
    fun launchApp(
        context: Context,
        packageName: String,
        targetDisplayId: Int? = context.display?.displayId,
        flexScaleMode: FlexScaleMode = FlexScaleMode.NATURAL_SYSTEM,
        useFreeformPopup: Boolean = false
    ): Boolean {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent == null) {
            Toast.makeText(context, "Không thể mở ứng dụng này", Toast.LENGTH_SHORT).show()
            return false
        }

        // Luôn giữ cờ sạch cho màn ngoài Flex Window (tránh LAUNCH_ADJACENT gây nhảy vào màn hình trong)
        launchIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED

        val effectiveDisplayId = targetDisplayId ?: context.display?.displayId ?: Display.DEFAULT_DISPLAY

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val targetDisplay = dm.getDisplay(effectiveDisplayId)
            val bounds = computeExternalFreeformBounds(targetDisplay, effectiveDisplayId, useFreeformPopup)

            // Thử 1: Mở trực tiếp bằng launchDisplayId (+ freeform bounds chỉ cho màn hình rời DeX lớn)
            val options = ActivityOptions.makeBasic().apply {
                launchDisplayId = effectiveDisplayId
                if (bounds != null) {
                    setLaunchBounds(bounds)
                }
            }
            val directOk = runCatching {
                context.startActivity(launchIntent, options.toBundle())
                true
            }.getOrDefault(false)
            if (directOk) return true

            // Thử 2: Nếu freeform bounds bị từ chối -> mở lại thuần launchDisplayId
            if (bounds != null) {
                val plainOpts = ActivityOptions.makeBasic().apply { launchDisplayId = effectiveDisplayId }
                val plainOk = runCatching {
                    context.startActivity(launchIntent, plainOpts.toBundle())
                    true
                }.getOrDefault(false)
                if (plainOk) return true
            }
        }

        // Thử 3: Fallback thừa kế màn hình hiện tại (nếu Pixdesk đang mở trên Flex Window thì app mở ngay trên Flex Window)
        return runCatching {
            context.startActivity(launchIntent)
            true
        }.getOrElse {
            Toast.makeText(
                context,
                "One UI chặn app này trên màn ngoài. Hãy thêm app vào Good Lock > MultiStar > Launcher Widget.",
                Toast.LENGTH_LONG
            ).show()
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun computeExternalFreeformBounds(
        display: Display?,
        displayId: Int,
        useFreeformPopup: Boolean
    ): Rect? {
        if (!useFreeformPopup || display == null || displayId == Display.DEFAULT_DISPLAY) return null
        val dm = DisplayMetrics()
        runCatching { display.getRealMetrics(dm) }
        val w = dm.widthPixels
        val h = dm.heightPixels
        // Chỉ áp dụng cửa sổ nổi trên màn hình rời lớn (DeX/TV), KHÔNG ép bounds lên Flex Window 720x748
        if (maxOf(w, h) <= 1150) return null
        val padX = (w * 0.08f).toInt()
        val padY = (h * 0.08f).toInt()
        return Rect(padX, padY, w - padX, h - padY)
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
