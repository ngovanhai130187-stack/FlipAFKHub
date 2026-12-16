package com.flipafk.hub.data

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.Display
import android.widget.Toast

object CoverAppLauncher {

    fun launchApp(
        context: Context,
        packageName: String,
        targetDisplayId: Int? = context.display?.displayId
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

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            targetDisplayId != null &&
            targetDisplayId != Display.DEFAULT_DISPLAY
        ) {
            val options = ActivityOptions.makeBasic().apply {
                launchDisplayId = targetDisplayId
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
}
