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
            entries.firstOrNull { it.id == id } ?: FIT_FLEX_FULL
    }
}

object CoverAppLauncher {

    /**
     * Đưa ứng dụng từ màn hình trong ra màn hình ngoài (Flex Window) hoặc màn hình rời (DeX/TV)
     * với khung kích thước khớp màn hình ngoài thực tế từ DisplayMetrics + fallback an toàn.
     */
    @Suppress("DEPRECATION")
    fun launchApp(
        context: Context,
        packageName: String,
        targetDisplayId: Int? = context.display?.displayId,
        flexScaleMode: FlexScaleMode = FlexScaleMode.FIT_FLEX_FULL,
        useFreeformPopup: Boolean = false
    ): Boolean {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent == null) {
            Toast.makeText(context, "Không thể mở ứng dụng này", Toast.LENGTH_SHORT).show()
            return false
        }

        launchIntent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or
                Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && targetDisplayId != null) {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val targetDisplay = dm.getDisplay(targetDisplayId)
            val bounds = computeTargetBounds(targetDisplay, targetDisplayId, flexScaleMode, useFreeformPopup)

            val options = ActivityOptions.makeBasic().apply {
                launchDisplayId = targetDisplayId
                if (bounds != null) {
                    setLaunchBounds(bounds)
                }
            }

            val directSuccess = runCatching {
                context.startActivity(launchIntent, options.toBundle())
                true
            }.getOrDefault(false)

            if (directSuccess) return true
        }

        // Fallback an toàn không ép bounds nếu app hoặc One UI từ chối bounds tùy chỉnh
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && targetDisplayId != null) {
            val plainOptions = ActivityOptions.makeBasic().apply { launchDisplayId = targetDisplayId }
            val plainOk = runCatching {
                context.startActivity(launchIntent, plainOptions.toBundle())
                true
            }.getOrDefault(false)
            if (plainOk) return true
        }

        return runCatching {
            val fallbackIntent = Intent(launchIntent).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            context.startActivity(fallbackIntent)
            true
        }.getOrElse {
            Toast.makeText(
                context,
                "App bị One UI chặn trên màn hình ngoài. Mở MultiStar → Launcher Widget để thêm app này.",
                Toast.LENGTH_LONG
            ).show()
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun computeTargetBounds(
        display: Display?,
        displayId: Int,
        scaleMode: FlexScaleMode,
        useFreeformPopup: Boolean
    ): Rect? {
        if (display == null) return null
        val dm = DisplayMetrics()
        runCatching { display.getRealMetrics(dm) }
        val w = dm.widthPixels
        val h = dm.heightPixels
        if (w <= 0 || h <= 0) return null

        if (useFreeformPopup && displayId != Display.DEFAULT_DISPLAY && maxOf(w, h) > 1100) {
            val padX = (w * 0.08f).toInt()
            val padY = (h * 0.08f).toInt()
            return Rect(padX, padY, w - padX, h - padY)
        }

        val isCoverSquare = maxOf(w, h) <= 1100
        if (!isCoverSquare) return null

        return when (scaleMode) {
            FlexScaleMode.NATURAL_SYSTEM -> null
            // Khớp toàn màn hình Flex 720x748, chừa đúng phần khuyết cụm camera dưới
            FlexScaleMode.FIT_FLEX_FULL -> Rect(0, 0, w, (h * 0.94f).toInt())
            // Thu gọn nhẹ giúp app/game dọc không bị mất nút góc camera Z Flip 5
            FlexScaleMode.SAFE_NOTCH_4_3 -> Rect(16, 12, w - 16, (h * 0.84f).toInt())
        }
    }

    fun moveHubToDisplay(context: Context, targetDisplayId: Int): Boolean {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val options = ActivityOptions.makeBasic().apply {
                launchDisplayId = targetDisplayId
            }
            runCatching {
                context.startActivity(intent, options.toBundle())
                true
            }.getOrDefault(false)
        } else {
            false
        }
    }
}
