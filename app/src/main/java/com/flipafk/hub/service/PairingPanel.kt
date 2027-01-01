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
 * hộp mã không bị đóng. Lúc đầu chỉ là một dải mỏng ở đầu màn hình; phím số hiện ra khi người dùng cần bấm mã,
 * để không che hộp mã trên màn ngoài.
 */
class PairingPanel(private val app: Context, private val displayId: Int) {

    private var manager: WindowManager? = null
    private var params: WindowManager.LayoutParams? = null
    private var root: LinearLayout? = null
    private var context: Context = app
    private val typed = StringBuilder()
    private var step: PairingStep? = null
    private var codeView: TextView? = null
    private var keypadOpen = false
    private var last = PairingUi()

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
                setPadding(dp(14), dp(8), dp(8), dp(8))
                elevation = dp(8).toFloat()
            }
            val layout = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP
                horizontalMargin = 0.02f
                verticalMargin = 0.01f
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
        // Bước đổi là hộp mã có thể đã đổi mã: thu bảng lại để nhìn thấy mã mới trước khi bấm.
        if (step != ui.step) {
            typed.clear()
            keypadOpen = false
        }
        step = ui.step
        last = ui
        panel.removeAllViews()
        codeView = null

        val typing = keypadOpen && ui.acceptsCode
        val color = when (ui.step) {
            PairingStep.DONE -> "#7CE7B0"
            PairingStep.FAILED -> "#FFB4A8"
            else -> "#FFFFFF"
        }
        panel.addView(row().apply {
            val label = if (typing) {
                text(shownCode(), 22f, Color.WHITE, bold = true).apply {
                    letterSpacing = 0.18f
                    codeView = this
                }
            } else {
                text(ui.message, 13f, Color.parseColor(color))
            }
            addView(label, LinearLayout.LayoutParams(0, -2, 1f))
            when {
                typing -> addButton(key("⌫", 15f, "Xoá số vừa bấm") { erase() }, 40)
                ui.acceptsCode -> addButton(key("Bấm mã", 13f, null, primary = true) { openKeypad() }, 76)
                ui.step == PairingStep.DONE -> addButton(key("Về Pixdesk", 13f, null, primary = true) { PairingAssistant.returnToPixdesk(app) }, 96)
            }
            addButton(key("⇅", 15f, "Đổi chỗ bảng") { flip() }, 36)
            addButton(key("✕", 15f, "Dừng ghép đôi") { PairingAssistant.stop(app) }, 36)
        })
        if (typing) addKeypad(panel)
    }

    private fun LinearLayout.addButton(button: View, widthDp: Int) =
        addView(button, LinearLayout.LayoutParams(dp(widthDp), dp(36)).apply { marginStart = dp(6) })

    private fun openKeypad() {
        keypadOpen = true
        render(last)
    }

    private fun erase() {
        if (typed.isNotEmpty()) typed.deleteCharAt(typed.length - 1)
        codeView?.text = shownCode()
    }

    /** Màn ngoài thấp nên mười số nằm một hàng; màn trong có chỗ cho hai hàng phím to. */
    private fun addKeypad(panel: LinearLayout) {
        val metrics = context.resources.displayMetrics
        val rows = if (metrics.heightPixels / metrics.density < 520f) listOf("1234567890") else listOf("12345", "67890")
        for (digits in rows) {
            panel.addView(
                row().apply {
                    digits.forEach { digit ->
                        addView(key("$digit", 18f, null) { type(digit) }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
                    }
                },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
            )
        }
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
