package com.flipafk.hub.data

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.view.Display
import android.widget.Toast
import com.flipafk.hub.MainActivity

object CoverAppLauncher {

    /**
     * Khởi chạy app mục tiêu lên màn hình được chỉ định (Flex Window / Màn hình rời TV-DeX / Màn hình chính).
     * Hỗ trợ mở dạng cửa sổ tự do (freeform bounds) trên màn hình rời nếu hệ thống cho phép, kèm fallback an toàn.
     */
    fun launchApp(
        context: Context,
        packageName: String,
        targetDisplayId: Int? = context.display?.displayId,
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
            val options = ActivityOptions.makeBasic().apply {
                launchDisplayId = targetDisplayId
                if (useFreeformPopup && targetDisplayId != Display.DEFAULT_DISPLAY) {
                    setLaunchBounds(Rect(80, 70, 960, 640))
                }
            }
            val directSuccess = runCatching {
                context.startActivity(launchIntent, options.toBundle())
                true
            }.getOrDefault(false)

            if (directSuccess) return true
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
                "App bị One UI giới hạn trên màn hình ngoài. Hãy bật trong Good Lock > MultiStar.",
                Toast.LENGTH_LONG
            ).show()
            false
        }
    }

    /**
     * Chuyển chính FlipAFK Hub sang màn hình chỉ định (ví dụ chuyển ra Flex Window hoặc màn hình rời).
     */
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
