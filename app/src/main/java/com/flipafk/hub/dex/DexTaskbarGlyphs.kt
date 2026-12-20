package com.flipafk.hub.dex

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * Bộ biểu tượng vẽ vector sắc nét cho thanh tác vụ DeX (thay thế toàn bộ ký tự chữ / emoji cũ như "III", "○", "💬"...).
 * Vẽ trực tiếp bằng Canvas nên luôn nét ở mọi độ phân giải màn rời / TV, không tốn bộ nhớ ảnh.
 */
enum class DexGlyph {
    RECENTS, HOME, BACK, SEARCH, APPS, SCREENSHOT, VOLUME, NOTIFICATIONS,
    WIFI, SIGNAL, KEYBOARD, BLUETOOTH, AIRPLANE
}

class DexGlyphView(context: Context, glyph: DexGlyph) : View(context) {

    var glyph: DexGlyph = glyph
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var badgeCount: Int = 0
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    /** Số vạch sóng (0..4) cho biểu tượng SIGNAL. */
    var signalLevel: Int = 4
        set(value) {
            field = value.coerceIn(0, 4)
            invalidate()
        }

    /** Tỉ lệ kích thước biểu tượng so với ô chứa (0.3..0.8). */
    var glyphScale: Float = 0.46f
        set(value) {
            field = value.coerceIn(0.3f, 0.8f)
            invalidate()
        }

    private var tint: Int = Color.WHITE

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#3E91FF")
    }
    private val badgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val path = Path()
    private val rect = RectF()

    fun setTintColor(color: Int) {
        if (tint != color) {
            tint = color
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val box = min(width, height).toFloat()
        if (box <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        val u = box * glyphScale
        val l = cx - u / 2f
        val t = cy - u / 2f
        val r = cx + u / 2f
        val b = cy + u / 2f
        stroke.color = tint
        fill.color = tint
        stroke.strokeWidth = max(1.6f, box * 0.052f)
        path.reset()

        when (glyph) {
            DexGlyph.RECENTS -> {
                for (i in -1..1) {
                    val x = cx + i * u * 0.32f
                    canvas.drawLine(x, t + u * 0.12f, x, b - u * 0.12f, stroke)
                }
            }
            DexGlyph.HOME -> {
                rect.set(l + u * 0.1f, t + u * 0.1f, r - u * 0.1f, b - u * 0.1f)
                canvas.drawRoundRect(rect, u * 0.3f, u * 0.3f, stroke)
            }
            DexGlyph.BACK -> {
                path.moveTo(cx + u * 0.14f, t + u * 0.08f)
                path.lineTo(cx - u * 0.24f, cy)
                path.lineTo(cx + u * 0.14f, b - u * 0.08f)
                canvas.drawPath(path, stroke)
            }
            DexGlyph.SEARCH -> {
                val rr = u * 0.3f
                canvas.drawCircle(cx - u * 0.08f, cy - u * 0.08f, rr, stroke)
                canvas.drawLine(cx + u * 0.15f, cy + u * 0.15f, cx + u * 0.42f, cy + u * 0.42f, stroke)
            }
            DexGlyph.APPS -> {
                val gap = u * 0.38f
                val dot = max(1.6f, box * 0.045f)
                for (row in -1..1) for (col in -1..1) {
                    canvas.drawCircle(cx + col * gap, cy + row * gap, dot, fill)
                }
            }
            DexGlyph.SCREENSHOT -> {
                val c = u * 0.28f
                // 4 góc khung chụp
                canvas.drawLine(l, t + c, l, t, stroke); canvas.drawLine(l, t, l + c, t, stroke)
                canvas.drawLine(r - c, t, r, t, stroke); canvas.drawLine(r, t, r, t + c, stroke)
                canvas.drawLine(l, b - c, l, b, stroke); canvas.drawLine(l, b, l + c, b, stroke)
                canvas.drawLine(r - c, b, r, b, stroke); canvas.drawLine(r, b, r, b - c, stroke)
                rect.set(cx - u * 0.17f, cy - u * 0.13f, cx + u * 0.17f, cy + u * 0.13f)
                canvas.drawRoundRect(rect, u * 0.05f, u * 0.05f, stroke)
            }
            DexGlyph.VOLUME -> {
                path.moveTo(l + u * 0.02f, cy - u * 0.14f)
                path.lineTo(l + u * 0.2f, cy - u * 0.14f)
                path.lineTo(l + u * 0.44f, t + u * 0.1f)
                path.lineTo(l + u * 0.44f, b - u * 0.1f)
                path.lineTo(l + u * 0.2f, cy + u * 0.14f)
                path.lineTo(l + u * 0.02f, cy + u * 0.14f)
                path.close()
                canvas.drawPath(path, stroke)
                rect.set(cx - u * 0.12f, cy - u * 0.2f, cx + u * 0.22f, cy + u * 0.2f)
                canvas.drawArc(rect, -55f, 110f, false, stroke)
                rect.set(cx - u * 0.12f, cy - u * 0.4f, cx + u * 0.46f, cy + u * 0.4f)
                canvas.drawArc(rect, -55f, 110f, false, stroke)
            }
            DexGlyph.NOTIFICATIONS -> {
                rect.set(l, t + u * 0.06f, r, b - u * 0.24f)
                canvas.drawRoundRect(rect, u * 0.26f, u * 0.26f, stroke)
                path.moveTo(l + u * 0.26f, b - u * 0.24f)
                path.lineTo(l + u * 0.18f, b)
                path.lineTo(l + u * 0.48f, b - u * 0.24f)
                canvas.drawPath(path, stroke)
            }
            DexGlyph.WIFI -> {
                val baseY = b - u * 0.06f
                for (i in 1..3) {
                    val rr = u * 0.3f * i
                    rect.set(cx - rr, baseY - rr, cx + rr, baseY + rr)
                    canvas.drawArc(rect, -135f, 90f, false, stroke)
                }
                canvas.drawCircle(cx, baseY - u * 0.02f, max(1.6f, box * 0.04f), fill)
            }
            DexGlyph.SIGNAL -> {
                val barW = u * 0.16f
                val gap = u * 0.1f
                val total = barW * 4 + gap * 3
                var x = cx - total / 2f
                for (i in 0 until 4) {
                    val h = u * (0.3f + 0.23f * i)
                    rect.set(x, b - h, x + barW, b)
                    fill.alpha = if (i < signalLevel) 255 else 80
                    canvas.drawRoundRect(rect, barW * 0.3f, barW * 0.3f, fill)
                    x += barW + gap
                }
                fill.alpha = 255
            }
            DexGlyph.KEYBOARD -> {
                rect.set(l - u * 0.06f, t + u * 0.16f, r + u * 0.06f, b - u * 0.16f)
                canvas.drawRoundRect(rect, u * 0.1f, u * 0.1f, stroke)
                val dot = max(1.2f, box * 0.03f)
                for (col in 0 until 4) {
                    val x = l + u * 0.16f + col * u * 0.22f
                    canvas.drawCircle(x, cy - u * 0.08f, dot, fill)
                }
                canvas.drawLine(cx - u * 0.24f, cy + u * 0.13f, cx + u * 0.24f, cy + u * 0.13f, stroke)
            }
            DexGlyph.BLUETOOTH -> {
                path.moveTo(cx - u * 0.24f, cy - u * 0.2f)
                path.lineTo(cx + u * 0.22f, cy + u * 0.2f)
                path.lineTo(cx, b - u * 0.02f)
                path.lineTo(cx, t + u * 0.02f)
                path.lineTo(cx + u * 0.22f, cy - u * 0.2f)
                path.lineTo(cx - u * 0.24f, cy + u * 0.2f)
                canvas.drawPath(path, stroke)
            }
            DexGlyph.AIRPLANE -> {
                path.moveTo(cx, t)
                path.lineTo(cx + u * 0.06f, cy - u * 0.08f)
                path.lineTo(r, cy + u * 0.1f)
                path.lineTo(cx + u * 0.06f, cy + u * 0.04f)
                path.lineTo(cx + u * 0.04f, b - u * 0.12f)
                path.lineTo(cx + u * 0.18f, b)
                path.lineTo(cx - u * 0.18f, b)
                path.lineTo(cx - u * 0.04f, b - u * 0.12f)
                path.lineTo(cx - u * 0.06f, cy + u * 0.04f)
                path.lineTo(l, cy + u * 0.1f)
                path.lineTo(cx - u * 0.06f, cy - u * 0.08f)
                path.close()
                canvas.drawPath(path, fill)
            }
        }

        if (badgeCount > 0) {
            val br = box * 0.17f
            val bx = r + u * 0.05f
            val by = t + u * 0.02f
            canvas.drawCircle(bx, by, br, badgePaint)
            badgeText.textSize = br * 1.25f
            val label = if (badgeCount > 9) "9+" else badgeCount.toString()
            canvas.drawText(label, bx, by + badgeText.textSize * 0.36f, badgeText)
        }
    }

    companion object {
        /** Nền phản hồi khi rê chuột / chạm (bo tròn kiểu One UI 9 DeX). */
        fun pressableBackground(cornerPx: Float, pressedColor: Int = Color.parseColor("#33FFFFFF")): RippleDrawable {
            val mask = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = cornerPx
            }
            return RippleDrawable(ColorStateList.valueOf(pressedColor), ColorDrawable(Color.TRANSPARENT), mask)
        }
    }
}
