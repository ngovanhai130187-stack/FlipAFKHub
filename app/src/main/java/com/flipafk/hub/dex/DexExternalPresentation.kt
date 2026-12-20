package com.flipafk.hub.dex

import android.app.Presentation
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DexCustomization
import java.util.Calendar

/**
 * Fallback Presentation chuẩn giao diện Samsung DeX Ảnh 1 (CHỈ dùng khi thiết bị chặn mở DexDesktopActivity
 * trực tiếp trên màn hình rời). Tự động ẩn khi người dùng click mở app để không che mất app trên màn hình rời!
 */
class DexExternalPresentation(
    private val hostContext: Context,
    private val externalDisplay: Display
) : Presentation(hostContext, externalDisplay) {

    private lateinit var rootLayout: FrameLayout
    private lateinit var wallpaperImage: ImageView
    private lateinit var centerDockRow: LinearLayout
    private lateinit var taskbarAppsRow: LinearLayout
    private lateinit var tempText: TextView
    private lateinit var batteryPill: TextView
    private lateinit var clockDateText: TextView
    private lateinit var cursorOverlay: MouseCursorOverlayView

    private var shownApps: List<AppItem> = emptyList()
    private var lastCursorXNorm = 0.5f
    private var lastCursorYNorm = 0.5f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        rootLayout = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.parseColor("#0F172A"))
        }

        // 1. Hình nền toàn màn hình HD
        wallpaperImage = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        rootLayout.addView(wallpaperImage)

        // 2. Hàng icon ứng dụng nổi giữa phía trên Taskbar (giống Ảnh 1)
        centerDockRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(24, 14, 24, 14)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#44000000"))
                cornerRadius = 36f
            }
        }
        rootLayout.addView(
            centerDockRow,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = 108 }
        )

        // 3. Thanh Taskbar mờ chuẩn Samsung DeX ở cạnh dưới (giống Ảnh 1)
        val taskbar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 8, 24, 8)
            setBackgroundColor(Color.parseColor("#CC1E242E"))
        }

        val leftNav = TextView(context).apply {
            text = "III    ○    <"
            textSize = 15f
            setTextColor(Color.WHITE)
        }
        taskbar.addView(leftNav)

        taskbarAppsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        taskbar.addView(taskbarAppsRow)

        val rightTray = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        tempText = TextView(context).apply {
            text = "36°C  "
            textSize = 13f
            setTextColor(Color.parseColor("#E2E8F0"))
        }
        rightTray.addView(tempText)

        batteryPill = TextView(context).apply {
            text = "95"
            textSize = 12f
            setTextColor(Color.parseColor("#111827"))
            setPadding(14, 4, 14, 4)
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = 20f
            }
        }
        rightTray.addView(batteryPill)

        clockDateText = TextView(context).apply {
            text = "  11:15 SA\n  Thứ 5, 17/12"
            textSize = 11f
            setTextColor(Color.WHITE)
            gravity = Gravity.END
            setPadding(14, 0, 0, 0)
        }
        rightTray.addView(clockDateText)

        taskbar.addView(rightTray)
        rootLayout.addView(
            taskbar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                84,
                Gravity.BOTTOM
            )
        )

        // 4. Lớp con trỏ chuột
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
        apps: List<AppItem>
    ) {
        if (!::rootLayout.isInitialized) return
        shownApps = apps

        // Tải ảnh nền thật nếu người dùng đã chọn, không thì dùng gradient tối sang
        val loadedUri = config.customWallpaperUri?.let { uriStr ->
            runCatching {
                hostContext.contentResolver.openInputStream(Uri.parse(uriStr))?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }.getOrNull()
        }
        if (loadedUri != null) {
            wallpaperImage.setImageBitmap(loadedUri)
            wallpaperImage.visibility = View.VISIBLE
        } else {
            wallpaperImage.visibility = View.GONE
            val colors = config.wallpaperPreset.colors.map { it.toInt() }.toIntArray()
            rootLayout.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors)
        }

        tempText.text = "${batteryTempC.toInt()}°C   "
        batteryPill.text = "$batteryPercent"

        val cal = Calendar.getInstance()
        val h24 = cal.get(Calendar.HOUR_OF_DAY)
        val h12 = if (h24 == 0) 12 else if (h24 > 12) h24 - 12 else h24
        val amPm = if (h24 < 12) "SA" else "CH"
        clockDateText.text = "%d:%02d %s\n%d/%d".format(
            h12,
            cal.get(Calendar.MINUTE),
            amPm,
            cal.get(Calendar.DAY_OF_MONTH),
            cal.get(Calendar.MONTH) + 1
        )

        centerDockRow.removeAllViews()
        taskbarAppsRow.removeAllViews()
        apps.take(7).forEach { app ->
            val dockIcon = ImageView(context).apply {
                app.iconBitmap?.let { setImageBitmap(it) }
                layoutParams = LinearLayout.LayoutParams(76, 76).apply { setMargins(14, 0, 14, 0) }
                tag = app.packageName
            }
            centerDockRow.addView(dockIcon)

            val barIcon = ImageView(context).apply {
                app.iconBitmap?.let { setImageBitmap(it) }
                layoutParams = LinearLayout.LayoutParams(44, 44).apply { setMargins(10, 0, 10, 0) }
                tag = app.packageName
            }
            taskbarAppsRow.addView(barIcon)
        }
    }

    fun updateCursorPosition(xNorm: Float, yNorm: Float) {
        lastCursorXNorm = xNorm.coerceIn(0f, 1f)
        lastCursorYNorm = yNorm.coerceIn(0f, 1f)
        if (::cursorOverlay.isInitialized) {
            cursorOverlay.setNormalizedPosition(lastCursorXNorm, lastCursorYNorm)
        }
    }

    fun performCursorClick(): String? {
        if (!::rootLayout.isInitialized) return null
        val px = lastCursorXNorm * rootLayout.width
        val py = lastCursorYNorm * rootLayout.height

        for (container in listOf(centerDockRow, taskbarAppsRow)) {
            for (i in 0 until container.childCount) {
                val child = container.getChildAt(i)
                val loc = IntArray(2)
                child.getLocationInWindow(loc)
                if (px >= loc[0] && px <= loc[0] + child.width && py >= loc[1] && py <= loc[1] + child.height) {
                    val pkg = child.tag as? String ?: continue
                    CoverAppLauncher.launchAppIndependentOnDex(
                        context = hostContext,
                        packageName = pkg,
                        externalDisplayId = externalDisplay.displayId,
                        placement = DexWindowPlacement.FLOATING
                    ) { res ->
                        if (res.launched && res.landedOnTargetDisplay) {
                            runCatching { hide() }
                        }
                    }
                    return shownApps.firstOrNull { it.packageName == pkg }?.label
                }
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
        pointerPath.lineTo(x, y + 36f)
        pointerPath.lineTo(x + 11f, y + 27f)
        pointerPath.lineTo(x + 25f, y + 25f)
        pointerPath.close()

        canvas.drawPath(pointerPath, fillPaint)
        canvas.drawPath(pointerPath, strokePaint)
    }
}
