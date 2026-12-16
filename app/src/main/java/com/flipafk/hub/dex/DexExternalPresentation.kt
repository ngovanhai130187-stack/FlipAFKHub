package com.flipafk.hub.dex

import android.app.Presentation
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.flipafk.hub.R
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DexCustomization
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Màn hình DeX độc lập chạy trực tiếp trên TV / Màn hình rời (USB-C / HDMI / Miracast Presentation):
 * - Đồng bộ Hình nền & Tiện ích từ Cài đặt DeX
 * - Hiển thị con trỏ chuột thực di chuyển theo Touchpad của Z Flip 5
 * - Cho phép click trực tiếp các app ghim để chạy ngay lên màn hình rời
 */
class DexExternalPresentation(
    private val hostContext: Context,
    private val externalDisplay: Display
) : Presentation(hostContext, externalDisplay) {

    private lateinit var rootLayout: FrameLayout
    private lateinit var clockText: TextView
    private lateinit var statusText: TextView
    private lateinit var noteText: TextView
    private lateinit var appsRow: LinearLayout
    private lateinit var cursorOverlay: MouseCursorOverlayView

    private var pinnedApps: List<AppItem> = emptyList()
    private var lastCursorXNorm = 0.5f
    private var lastCursorYNorm = 0.5f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        rootLayout = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val contentCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 36, 48, 36)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        // Header với Avatar + Tiêu đề One UI 9 DeX
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val avatarView = ImageView(context).apply {
            setImageResource(R.drawable.app_avatar)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(56, 56).apply { marginEnd = 16 }
        }
        headerRow.addView(avatarView)

        statusText = TextView(context).apply {
            text = "FlipAFK Hub • One UI 9 DeX External"
            textSize = 18f
            setTextColor(Color.WHITE)
        }
        headerRow.addView(statusText)
        contentCol.addView(headerRow)

        // Đồng hồ lớn kiểu One UI 9
        clockText = TextView(context).apply {
            text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            textSize = 56f
            setTextColor(Color.WHITE)
            setPadding(0, 28, 0, 8)
        }
        contentCol.addView(clockText)

        // Ghi chú nhanh
        noteText = TextView(context).apply {
            textSize = 16f
            setTextColor(Color.parseColor("#FDE68A"))
            visibility = View.GONE
            setPadding(0, 4, 0, 16)
        }
        contentCol.addView(noteText)

        // Spacer đẩy thanh Dock xuống đáy
        val spacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        contentCol.addView(spacer)

        // Thanh Dock chứa các app đã ghim trên màn hình rời
        appsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 16, 24, 16)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC0F172A"))
                cornerRadius = 32f
            }
        }
        contentCol.addView(appsRow)

        rootLayout.addView(contentCol)

        // Lớp vẽ con trỏ chuột trực tiếp trên màn hình rời
        cursorOverlay = MouseCursorOverlayView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        rootLayout.addView(cursorOverlay)

        setContentView(rootLayout)
    }

    fun updateVisuals(
        config: DexCustomization,
        batteryPercent: Int,
        batteryTempC: Float,
        afkLabel: String,
        apps: List<AppItem>
    ) {
        if (!::rootLayout.isInitialized) return
        pinnedApps = apps

        val colors = config.wallpaperPreset.colors.map { it.toInt() }.toIntArray()
        rootLayout.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors)

        clockText.visibility = if (config.showClockWidget) View.VISIBLE else View.GONE
        clockText.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

        val statusParts = mutableListOf("One UI 9 DeX")
        if (config.showBatteryTempWidget) {
            statusParts += "${batteryPercent}% • ${"%.1f".format(batteryTempC)}°C"
        }
        if (config.showAfkWidget) {
            statusParts += afkLabel
        }
        statusText.text = statusParts.joinToString("  |  ")

        if (config.showStickyNoteWidget && config.stickyNoteText.isNotBlank()) {
            noteText.visibility = View.VISIBLE
            noteText.text = config.stickyNoteText
        } else {
            noteText.visibility = View.GONE
        }

        appsRow.removeAllViews()
        apps.take(8).forEach { app ->
            val iconBtn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(18, 8, 18, 8)
                tag = app.packageName
            }
            val iv = ImageView(context).apply {
                app.iconBitmap?.let { setImageBitmap(it) }
                layoutParams = LinearLayout.LayoutParams(64, 64)
            }
            val tv = TextView(context).apply {
                text = app.label
                textSize = 12f
                maxLines = 1
                setTextColor(Color.WHITE)
            }
            iconBtn.addView(iv)
            iconBtn.addView(tv)
            appsRow.addView(iconBtn)
        }
    }

    fun updateCursorPosition(xNorm: Float, yNorm: Float) {
        lastCursorXNorm = xNorm.coerceIn(0f, 1f)
        lastCursorYNorm = yNorm.coerceIn(0f, 1f)
        if (::cursorOverlay.isInitialized) {
            cursorOverlay.setNormalizedPosition(lastCursorXNorm, lastCursorYNorm)
        }
    }

    /**
     * Khi người dùng Click trái trên Touchpad Z Flip 5:
     * Kiểm tra xem con trỏ có đang trỏ lên app nào trên Dock màn hình rời không -> mở thẳng app đó lên màn hình rời!
     */
    fun performCursorClick(): String? {
        if (!::rootLayout.isInitialized) return null
        val px = lastCursorXNorm * rootLayout.width
        val py = lastCursorYNorm * rootLayout.height

        val dockLocation = IntArray(2)
        appsRow.getLocationInWindow(dockLocation)
        for (i in 0 until appsRow.childCount) {
            val child = appsRow.getChildAt(i)
            val loc = IntArray(2)
            child.getLocationInWindow(loc)
            if (px >= loc[0] && px <= loc[0] + child.width && py >= loc[1] && py <= loc[1] + child.height) {
                val pkg = child.tag as? String ?: continue
                CoverAppLauncher.launchApp(
                    context = hostContext,
                    packageName = pkg,
                    targetDisplayId = externalDisplay.displayId,
                    useFreeformPopup = true
                )
                return pinnedApps.firstOrNull { it.packageName == pkg }?.label
            }
        }
        return null
    }
}

private class MouseCursorOverlayView(context: Context) : View(context) {
    private var normX = 0.5f
    private var normY = 0.5f

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0F172A")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val pointerPath = Path()

    fun setNormalizedPosition(x: Float, y: Float) {
        normX = x
        normY = y
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val x = normX * width
        val y = normY * height
        pointerPath.reset()
        pointerPath.moveTo(x, y)
        pointerPath.lineTo(x, y + 34f)
        pointerPath.lineTo(x + 10f, y + 26f)
        pointerPath.lineTo(x + 24f, y + 24f)
        pointerPath.close()

        canvas.drawPath(pointerPath, fillPaint)
        canvas.drawPath(pointerPath, strokePaint)
    }
}
