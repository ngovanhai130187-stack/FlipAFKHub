package com.flipafk.hub.service

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.flipafk.hub.data.PairingAssistant
import com.flipafk.hub.data.PairingStep
import com.flipafk.hub.data.PairingUi

/**
 * Bảng nhỏ nổi trên trang Cài đặt trong lúc ghép đôi. Cửa sổ không nhận tiêu điểm nên trang Cài đặt vẫn đang mở,
 * hộp mã không bị đóng. Có phím số riêng vì bàn phím của máy sẽ che mất mã.
 */
class PairingPanel(private val app: Context, private val displayId: Int) {

    private var manager: WindowManager? = null
    private var params: WindowManager.LayoutParams? = null
    private var root: LinearLayout? = null
    private var context: Context = app
    private val typed = StringBuilder()
    private var step: PairingStep? = null
    private var codeView: TextView? = null

    fun show(ui: PairingUi) {
        val service = FlipControlAccessibilityService.current
        val type = when {
            service != null -> WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            Settings.canDrawOverlays(app) -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else -> return
        }
        val base: Context = service ?: app
        val display = app.getSystemService(DisplayManager::class.java)?.getDisplay(displayId) ?: return
        runCatching {
            context = base.createDisplayContext(display).let {
                if (service == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) it.createWindowContext(type, null) else it
            }
            val panel = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(Color.parseColor("#F7101828"), 26)
                setPadding(dp(16), dp(12), dp(16), dp(14))
                elevation = dp(8).toFloat()
            }
            val layout = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM
                horizontalMargin = 0.02f
                verticalMargin = 0.02f
                title = "Pixdesk ghép đôi"
            }
            val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            windowManager.addView(panel, layout)
            manager = windowManager
            params = layout
            root = panel
        }
        render(ui)
    }

    fun render(ui: PairingUi) {
        val panel = root ?: return
        if (step != ui.step) typed.clear()
        step = ui.step
        panel.removeAllViews()
        codeView = null

        panel.addView(row().apply {
            addView(text("Ghép đôi Pixdesk", 15f, Color.WHITE, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(key("⇅", 15f, "Đổi chỗ bảng") { flip() }, LinearLayout.LayoutParams(dp(44), dp(36)))
            addView(key("✕", 15f, "Dừng ghép đôi") { PairingAssistant.stop(app) }, LinearLayout.LayoutParams(dp(44), dp(36)).apply { marginStart = dp(8) })
        })
        val color = when (ui.step) {
            PairingStep.DONE -> "#7CE7B0"
            PairingStep.FAILED -> "#FFB4A8"
            else -> "#D5DEED"
        }
        panel.addView(text(ui.message, 13f, Color.parseColor(color)), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        if (ui.acceptsCode) addKeypad(panel)
        if (ui.step == PairingStep.DONE) {
            panel.addView(
                key("Về Pixdesk", 15f, null, primary = true) { PairingAssistant.returnToPixdesk(app) },
                LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(10) }
            )
        }
    }

    private fun addKeypad(panel: LinearLayout) {
        panel.addView(
            text(shownCode(), 26f, Color.WHITE, bold = true).apply {
                gravity = Gravity.CENTER
                letterSpacing = 0.18f
                codeView = this
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
        )
        for (digits in listOf("12345", "67890")) {
            panel.addView(
                row().apply {
                    digits.forEach { digit ->
                        addView(key("$digit", 19f, null) { type(digit) }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
                    }
                },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
            )
        }
        panel.addView(
            key("Xoá số vừa bấm", 13f, null) {
                if (typed.isNotEmpty()) typed.deleteCharAt(typed.length - 1)
                codeView?.text = shownCode()
            },
            LinearLayout.LayoutParams(-1, dp(36)).apply { topMargin = dp(6) }
        )
    }

    /** Đủ sáu số là ghép luôn, không cần thêm nút xác nhận. */
    private fun type(digit: Char) {
        if (typed.length >= 6) return
        typed.append(digit)
        codeView?.text = shownCode()
        if (typed.length == 6) PairingAssistant.submitAsync(app, typed.toString())
    }

    private fun shownCode(): String = typed.toString().padEnd(6, '•')

    /** Bảng che mất hộp mã thì đẩy lên đầu hoặc xuống cuối màn hình. */
    private fun flip() {
        val layout = params ?: return
        layout.gravity = if (layout.gravity == Gravity.BOTTOM) Gravity.TOP else Gravity.BOTTOM
        runCatching { manager?.updateViewLayout(root, layout) }
    }

    fun hide() {
        root?.let { view -> runCatching { manager?.removeView(view) } }
        root = null
    }

    private fun row() = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun text(value: String, sizeSp: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        text = value
        textSize = sizeSp
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun key(label: String, sizeSp: Float, description: String?, primary: Boolean = false, onClick: () -> Unit) =
        text(label, sizeSp, if (primary) Color.parseColor("#0B1B33") else Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            background = rounded(Color.parseColor(if (primary) "#A9C7FF" else "#2B374D"), 16)
            contentDescription = description
            setOnClickListener { view: View ->
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onClick()
            }
        }

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()
}
