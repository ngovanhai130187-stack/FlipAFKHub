package com.flipafk.hub.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import com.flipafk.hub.MainActivity
import com.flipafk.hub.R
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.dexb.DexSettingsActivity
import com.flipafk.hub.ui.pixdesk.AppllamaPalette
import com.flipafk.hub.ui.pixdesk.AppllamaTheme

/** Dải bốn nút cho màn hình chính: màn ngoài, DeX, lái xe và cài đặt DeX. */
class PanelWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, PixdeskWidgets.panelViews(context))
    }
}

/** Một nút bật hoặc tắt DeX. */
class DexWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, PixdeskWidgets.dexViews(context))
    }
}

/** Dựng hình và làm mới các widget của Pixdesk theo theme đang chọn. */
object PixdeskWidgets {
    @Volatile
    private var dexRunning = false

    fun onDexRunningChanged(context: Context, running: Boolean) {
        dexRunning = running
        refresh(context)
    }

    fun refresh(context: Context) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        listOf(PanelWidgetProvider::class.java, DexWidgetProvider::class.java, FlipCoverWidgetProvider::class.java).forEach { provider ->
            val ids = manager.getAppWidgetIds(ComponentName(context, provider))
            if (ids.isNotEmpty()) {
                context.sendBroadcast(
                    Intent(context, provider)
                        .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                )
            }
        }
    }

    internal fun panelViews(context: Context): RemoteViews = views(context, R.layout.widget_row) { palette ->
        addButton(context, palette, 0, R.drawable.ic_widget_cover, "Màn ngoài", mainIntent(context, MainActivity.ACTION_OPEN_COVER))
        addDexButton(context, palette)
        addButton(context, palette, 2, R.drawable.ic_widget_driving, "Lái xe", mainIntent(context, MainActivity.ACTION_OPEN_DRIVING))
        addButton(context, palette, 3, R.drawable.ic_widget_settings, "Cài đặt DeX", screenIntent(context, DexSettingsActivity::class.java))
    }

    internal fun dexViews(context: Context): RemoteViews = views(context, R.layout.widget_row) { palette ->
        addDexButton(context, palette)
    }

    internal fun views(context: Context, layout: Int, content: RemoteViews.(AppllamaPalette) -> Unit): RemoteViews {
        val settings = AppRepository(context).loadPixdeskSettings()
        val palette = AppllamaTheme.paletteFor(settings)
        return RemoteViews(context.packageName, layout).apply {
            setInt(R.id.widget_background, "setColorFilter", background(palette).toArgb())
            removeAllViews(R.id.widget_buttons)
            content(palette)
        }
    }

    /** [slot] là thứ tự ô tính năng, dùng chung màu với ô cùng tên trên Trang chủ. */
    internal fun RemoteViews.addButton(
        context: Context,
        palette: AppllamaPalette,
        slot: Int,
        @DrawableRes icon: Int,
        label: String,
        onClick: PendingIntent,
        active: Boolean = false
    ) {
        val background = background(palette)
        val tint = palette.tileTints.getOrNull(slot)
        val circle = when {
            active -> palette.accent
            else -> palette.tileFills.getOrNull(slot) ?: tint?.copy(alpha = 0.13f) ?: palette.surfaceRaised
        }
        val button = RemoteViews(context.packageName, R.layout.widget_button).apply {
            setInt(R.id.widget_button_circle, "setColorFilter", circle.compositeOver(background).toArgb())
            setImageViewResource(R.id.widget_button_icon, icon)
            setInt(R.id.widget_button_icon, "setColorFilter", (if (active) palette.accentInk else tint ?: palette.accent).toArgb())
            setTextViewText(R.id.widget_button_label, label)
            setTextColor(R.id.widget_button_label, palette.labelPrimary.toArgb())
            setOnClickPendingIntent(R.id.widget_button, onClick)
        }
        addView(R.id.widget_buttons, button)
    }

    private fun RemoteViews.addDexButton(context: Context, palette: AppllamaPalette) {
        addButton(
            context, palette, 1, R.drawable.ic_dexb_desktop,
            if (dexRunning) "Tắt DeX" else "DeX",
            mainIntent(context, MainActivity.ACTION_DEXB_TILE),
            active = dexRunning
        )
    }

    private fun background(palette: AppllamaPalette): Color =
        if (palette.tileFills.isEmpty()) palette.lensCard.compositeOver(palette.ink) else Color.White

    private fun screenIntent(context: Context, activity: Class<*>): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun mainIntent(context: Context, action: String): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java)
            .setAction(action)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}
