package com.flipafk.hub.widget

import android.app.ActivityOptions
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.widget.RemoteViews
import com.flipafk.hub.R
import com.flipafk.hub.cover.CoverActivity
import com.flipafk.hub.model.DisplayProfile

/**
 * Widget gốc hỗ trợ trực tiếp Màn hình ngoài Flex Window (display="sub_screen" trên Z Flip 5) & Màn hình chính:
 * Bấm 1 chạm để khởi chạy thẳng CoverActivity (Pixdesk Cover Workspace) đúng lên màn hình ngoài Flex Window.
 */
class FlipCoverWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val coverDisplay = dm.displays.firstOrNull { disp ->
            DisplayProfile.isBuiltInCoverDisplay(disp)
        }

        val launchIntent = Intent(context, CoverActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(CoverActivity.EXTRA_RESET_DEFAULT, true)
        }

        val pendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && coverDisplay != null) {
            val opts = ActivityOptions.makeBasic().apply {
                launchDisplayId = coverDisplay.displayId
            }
            PendingIntent.getActivity(
                context,
                2001,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                opts.toBundle()
            )
        } else {
            PendingIntent.getActivity(
                context,
                2001,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        appWidgetIds.forEach { widgetId ->
            val views = RemoteViews(context.packageName, R.layout.widget_flip_cover).apply {
                setOnClickPendingIntent(R.id.widget_root, pendingIntent)
            }
            appWidgetManager.updateAppWidget(widgetId, views)
        }
    }
}
