package com.flipafk.hub.widget

import android.app.ActivityOptions
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.flipafk.hub.remote.RemoteControlActivity
import android.hardware.display.DisplayManager
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import com.flipafk.hub.R
import com.flipafk.hub.cover.CoverActivity
import com.flipafk.hub.data.PixdeskFeature
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.ui.pixdesk.AppllamaPalette
import com.flipafk.hub.widget.PixdeskWidgets.addButton

/**
 * Widget toàn màn hình ngoài (Flex Window): đồng hồ, ngày và ba nút mở Pixdesk ngay trên màn ngoài.
 */
class FlipCoverWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, coverViews(context))
    }

    internal companion object {
        fun coverViews(context: Context): RemoteViews =
            PixdeskWidgets.views(context, R.layout.widget_flip_cover) { palette -> bind(context, palette) }

        private fun RemoteViews.bind(context: Context, palette: AppllamaPalette) {
            setTextColor(R.id.widget_clock, palette.labelPrimary.toArgb())
            setTextColor(R.id.widget_date, palette.labelTertiary.toArgb())
            setOnClickPendingIntent(R.id.widget_root, coverIntent(context, null))
            addButton(context, palette, 0, R.drawable.ic_widget_apps, "Ứng dụng", coverIntent(context, null))
            addButton(context, palette, 2, R.drawable.ic_widget_driving, "Lái xe", coverIntent(context, PixdeskFeature.DRIVING))
            addButton(context, palette, 3, R.drawable.ic_widget_remote, "Điều khiển TV", remoteIntent(context))
        }

        private fun remoteIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, RemoteControlActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            coverOptions(context)
        )

        private fun coverOptions(context: Context): Bundle? = (context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
            .displays.firstOrNull { DisplayProfile.isBuiltInCoverDisplay(it) }
            ?.let { ActivityOptions.makeBasic().setLaunchDisplayId(it.displayId).toBundle() }

        private fun coverIntent(context: Context, feature: PixdeskFeature?): PendingIntent {
            val intent = Intent(context, CoverActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(CoverActivity.EXTRA_RESET_DEFAULT, true)
                .putExtra(CoverActivity.EXTRA_FEATURE, feature?.name)
            return PendingIntent.getActivity(
                context,
                2001 + (feature?.ordinal ?: -1) + 1,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                coverOptions(context)
            )
        }
    }
}
