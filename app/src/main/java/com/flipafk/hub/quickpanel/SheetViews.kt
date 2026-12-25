package com.flipafk.hub.quickpanel

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import com.flipafk.hub.model.PixdeskNotificationItem
import com.flipafk.hub.ui.pixdesk.AppllamaPalette
import com.flipafk.hub.ui.pixdesk.cardFill

internal class NativeTile(val label: String, val icon: ImageVector, val active: Boolean = false, val onClick: () -> Unit)

/** Các mảnh ghép bằng View của bảng kéo hiện trên ứng dụng khác, theo màu của theme. */
internal class SheetViews(private val ctx: Context, val palette: AppllamaPalette) {
    private val density = ctx.resources.displayMetrics.density.coerceAtLeast(1f)

    fun dp(value: Int): Int = (value * density).toInt().coerceAtLeast(1)

    fun rounded(color: Color, radiusDp: Int): Drawable = GradientDrawable().apply {
        setColor(color.toArgb())
        cornerRadius = dp(radiusDp).toFloat()
    }

    fun row() = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun column() = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

    fun weighted() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)

    fun below(marginDp: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(marginDp) }

    fun card(content: LinearLayout.() -> Unit): LinearLayout = column().apply {
        background = rounded(palette.cardFill, 20)
        setPadding(dp(10), dp(8), dp(10), dp(8))
        content()
    }

    fun text(value: String, sizeSp: Float, color: Color, medium: Boolean = false) = TextView(ctx).apply {
        text = value
        textSize = sizeSp
        typeface = Typeface.create(Typeface.DEFAULT, if (medium) 500 else 400, false)
        setTextColor(color.toArgb())
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    fun pill(label: String, active: Boolean, onClick: () -> Unit): View =
        text(label, 13f, if (active) palette.accentInk else palette.labelPrimary, medium = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(8))
            background = rounded(if (active) palette.accent else palette.surfaceRaised, 18)
            setOnClickListener { onClick() }
        }

    fun twoLines(title: String, body: String): View = column().apply {
        addView(text(title, 13f, palette.labelPrimary, medium = true))
        addView(text(body, 12f, palette.labelTertiary))
    }

    fun notification(item: PixdeskNotificationItem): View = twoLines("${item.appName}: ${item.title}", item.text)

    fun roundButton(icon: ImageVector, description: String, active: Boolean = false, onClick: (() -> Unit)? = null): View =
        FrameLayout(ctx).apply {
            background = rounded(if (active) palette.accent else palette.surfaceRaised, 22)
            contentDescription = description
            addView(
                icon(icon, if (active) palette.accentInk else palette.labelPrimary),
                FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER)
            )
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(6) }
            onClick?.let { action -> setOnClickListener { action() } }
        }

    fun tileRow(tiles: List<NativeTile>): View = row().apply {
        tiles.forEach { tile ->
            addView(column().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(roundButton(tile.icon, tile.label, tile.active), LinearLayout.LayoutParams(dp(44), dp(44)))
                addView(text(tile.label, 11.5f, palette.labelPrimary).apply { gravity = Gravity.CENTER }, below(3))
                setOnClickListener { tile.onClick() }
            }, weighted())
        }
        repeat(4 - tiles.size) { addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f)) }
    }

    fun slider(icon: ImageVector, label: String, fraction: Float, onChange: (Float) -> Unit): View = row().apply {
        addView(icon(icon, palette.labelSecondary), LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(4) })
        addView(SeekBar(ctx).apply {
            max = 100
            progress = (fraction * 100).toInt().coerceIn(0, 100)
            contentDescription = label
            thumbTintList = ColorStateList.valueOf(palette.accent.toArgb())
            progressTintList = ColorStateList.valueOf(palette.accent.toArgb())
            progressBackgroundTintList = ColorStateList.valueOf(palette.labelTertiary.toArgb())
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    if (fromUser) onChange(value / 100f)
                }

                override fun onStartTrackingTouch(bar: SeekBar?) = Unit

                override fun onStopTrackingTouch(bar: SeekBar?) = Unit
            })
        }, LinearLayout.LayoutParams(0, dp(40), 1f))
    }

    private fun icon(vector: ImageVector, color: Color) = ImageView(ctx).apply {
        setImageDrawable(ImageVectorDrawable(vector, color.toArgb()))
        scaleType = ImageView.ScaleType.FIT_XY
    }
}
