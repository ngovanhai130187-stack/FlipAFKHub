package com.flipafk.hub.widget

import android.app.ActivityOptions
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import android.widget.RemoteViews
import com.flipafk.hub.R
import com.flipafk.hub.cover.CoverActivity

/**
 * Widget hỗ trợ màn hình chính & màn hình ngoài Flex Window (Galaxy Z Flip 5):
 * Bấm 1 chạm để khởi chạy trực tiếp CoverActivity (Pixdesk Cover Workspace) đúng lên màn hình ngoài Flex Window.
 */
class FlipCoverWidgetProvider : AppWidgetProvider() {

    @Suppress("DEPRECATION")
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val coverDisplay = dm.displays.firstOrNull { disp ->
            if (disp.displayId == Display.DEFAULT_DISPLAY) return@firstOrNull false
            val metrics = DisplayMetrics()
            runCatching { disp.getRealMetrics(metrics) }
            val minPx = minOf(metrics.widthPixels, metrics.heightPixels)
            val maxPx = maxOf(metrics.widthPixels, metrics.heightPixels)
            val ratio = if (minPx > 0) maxPx.toFloat() / minPx.toFloat() else 1f
            val nameLower = disp.name.lowercase()
            (maxPx in 360..1120 && ratio <= 1.38f) ||
                nameLower.contains("cover") ||
                nameLower.contains("built-in") ||
                nameLower.contains("sub")
        }

        val launchIntent = Intent(context, CoverActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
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
