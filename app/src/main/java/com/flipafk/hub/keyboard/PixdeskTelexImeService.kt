package com.flipafk.hub.keyboard

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import com.flipafk.hub.data.AppRepository

/**
 * Bàn phím hệ thống Pixdesk (InputMethodService — chuẩn One UI 9):
 * - Chuyển nhanh Tiếng Việt (Telex) ↔ Tiếng Anh (EN) chỉ 1 chạm (hoặc Ctrl+Space trên bàn phím USB/BT)
 * - Gõ trực tiếp siêu mượt vào mọi app trên điện thoại, màn ngoài Flex Window & màn hình rời DeX!
 * - Hỗ trợ cả gõ cảm ứng (QWERTY / ?123 / Shift / Caps Lock) lẫn bàn phím vật lý USB Hub / Bluetooth!
 */
class PixdeskTelexImeService : InputMethodService() {

    private lateinit var appRepository: AppRepository
    private var vietnameseTelex = true
    private var shiftState = 0 // 0 = off, 1 = shift once, 2 = caps lock
    private var symbolMode = false
    private var composingWord = ""
    private var lastShiftTapMs = 0L

    private var rootContainer: LinearLayout? = null
    private var previewText: TextView? = null
    private var langPillText: TextView? = null
    private var keysContainer: LinearLayout? = null

    override fun onCreate() {
        super.onCreate()
        appRepository = AppRepository(applicationContext)
        vietnameseTelex = appRepository.loadPixdeskSettings().keyboardVietnameseTelex
    }

    override fun onCreateInputView(): View {
        val s = appRepository.loadPixdeskSettings()
        vietnameseTelex = s.keyboardVietnameseTelex
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val screenH = resources.displayMetrics.heightPixels.coerceAtLeast(640)
        val kbPct = s.keyboardHeightPercent.coerceIn(18, 62)
        val minImePx = (screenH * 0.18f).toInt().coerceAtLeast((110 * density).toInt())
        val maxImePx = (screenH * 0.62f).toInt().coerceAtLeast(minImePx + 40)
        val totalHeight = (screenH * (kbPct / 100f)).toInt().coerceIn(minImePx, maxImePx)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, totalHeight)
            setPadding((6 * density).toInt(), (6 * density).toInt(), (6 * density).toInt(), (10 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F5121620"))
                setStroke((1 * density).toInt(), Color.parseColor("#2AFFFFFF"))
            }
        }

        // Thanh công cụ trên cùng: Xem trước Telex + Nút chuyển VI (Telex) ↔ EN + Thu gọn
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((6 * density).toInt(), (2 * density).toInt(), (6 * density).toInt(), (6 * density).toInt())
        }

        previewText = TextView(this).apply {
            text = if (vietnameseTelex) "Pixdesk · Tiếng Việt (Telex)" else "Pixdesk · English"
            textSize = 12f
            setTextColor(Color.parseColor("#93C5FD"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { commitComposingIfAny() }
        }

        langPillText = TextView(this).apply {
            text = if (vietnameseTelex) "VI · Telex" else "EN"
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding((12 * density).toInt(), (4 * density).toInt(), (12 * density).toInt(), (4 * density).toInt())
            background = makeKeyBg(if (vietnameseTelex) "#2563EB" else "#334155", 14f * density)
            setOnClickListener { toggleLanguage() }
        }

        val hideBtn = TextView(this).apply {
            text = "⌄"
            textSize = 16f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding((12 * density).toInt(), (2 * density).toInt(), (6 * density).toInt(), (2 * density).toInt())
            setOnClickListener { requestHideSelf(0) }
        }

        topBar.addView(previewText)
        topBar.addView(langPillText)
        topBar.addView(hideBtn)
        root.addView(topBar)

        keysContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(keysContainer)
        rootContainer = root

        rebuildKeyRows()
        return root
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        composingWord = ""
        vietnameseTelex = appRepository.loadPixdeskSettings().keyboardVietnameseTelex
        updateHeaderVisual()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        composingWord = ""
        val latest = appRepository.loadPixdeskSettings().keyboardVietnameseTelex
        if (latest != vietnameseTelex) {
            vietnameseTelex = latest
            rebuildKeyRows()
        }
        updateHeaderVisual()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (composingWord.isNotEmpty() && candidatesStart == -1 && candidatesEnd == -1) {
            composingWord = ""
            updateHeaderVisual()
        }
    }

    override fun onFinishInput() {
        composingWord = ""
        super.onFinishInput()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // Phím tắt chuyển ngôn ngữ nhanh trên bàn phím USB / Bluetooth: Ctrl+Space hoặc Shift+Space
        if (keyCode == KeyEvent.KEYCODE_SPACE && (event.isCtrlPressed || event.isShiftPressed)) {
            toggleLanguage()
            return true
        }
        if (currentInputConnection == null) return super.onKeyDown(keyCode, event)

        if (vietnameseTelex && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed) {
            if (keyCode == KeyEvent.KEYCODE_DEL && composingWord.isNotEmpty()) {
                handleBackspace()
                return true
            }
            if (keyCode == KeyEvent.KEYCODE_SPACE) {
                commitComposingIfAny()
                currentInputConnection?.commitText(" ", 1)
                return true
            }
            if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                commitComposingIfAny()
                return super.onKeyDown(keyCode, event)
            }
            val unicode = event.unicodeChar
            if (unicode != 0) {
                val ch = unicode.toChar()
                if (ch.isLetter()) {
                    handleLetterKey(ch)
                    return true
                } else if (!ch.isISOControl()) {
                    commitComposingIfAny()
                    currentInputConnection?.commitText(ch.toString(), 1)
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun toggleLanguage() {
        commitComposingIfAny()
        vietnameseTelex = !vietnameseTelex
        val cur = appRepository.loadPixdeskSettings()
        appRepository.savePixdeskSettings(cur.copy(keyboardVietnameseTelex = vietnameseTelex))
        updateHeaderVisual()
        rebuildKeyRows()
    }

    private fun updateHeaderVisual() {
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        previewText?.text = when {
            composingWord.isNotEmpty() -> composingWord
            vietnameseTelex -> "Pixdesk · Tiếng Việt (Telex)"
            else -> "Pixdesk · English"
        }
        langPillText?.apply {
            text = if (vietnameseTelex) "VI · Telex" else "EN"
            background = makeKeyBg(if (vietnameseTelex) "#2563EB" else "#334155", 14f * density)
        }
    }

    private fun rebuildKeyRows() {
        val container = keysContainer ?: return
        container.removeAllViews()
        val density = resources.displayMetrics.density.coerceAtLeast(1f)

        val rows: List<List<String>> = if (symbolMode) {
            listOf(
                listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
                listOf("@", "#", "$", "_", "&", "-", "+", "(", ")", "/"),
                listOf("*", "\"", "'", ":", ";", "!", "?", "%", "⌫"),
                listOf("ABC", "LANG", ",", "SPACE", ".", "↵")
            )
        } else {
            listOf(
                listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
                listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
                listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
                listOf("SHIFT", "z", "x", "c", "v", "b", "n", "m", "⌫"),
                listOf("?123", "LANG", ",", "SPACE", ".", "↵")
            )
        }

        rows.forEachIndexed { rowIdx, keys ->
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                    topMargin = (4 * density).toInt()
                }
            }
            keys.forEach { key ->
                val weight = when (key) {
                    "SPACE" -> 3.8f
                    "SHIFT", "⌫", "↵", "?123", "ABC", "LANG" -> 1.45f
                    else -> 1f
                }
                val label = when (key) {
                    "SPACE" -> if (vietnameseTelex) "Tiếng Việt (Telex)" else "English"
                    "LANG" -> if (vietnameseTelex) "🌐 VI" else "🌐 EN"
                    "SHIFT" -> when (shiftState) {
                        2 -> "⇪"
                        1 -> "⇧"
                        else -> "⇧"
                    }
                    else -> if (!symbolMode && shiftState > 0 && key.length == 1 && key[0].isLetter()) key.uppercase() else key
                }
                val bgHex = when {
                    key == "↵" -> "#2563EB"
                    key == "LANG" && vietnameseTelex -> "#1D4ED8"
                    key == "SHIFT" && shiftState > 0 -> "#3B82F6"
                    key in setOf("SHIFT", "⌫", "?123", "ABC", "LANG", ",", ".") -> "#252B3B"
                    else -> "#1A202E"
                }
                val btn = TextView(this).apply {
                    text = label
                    textSize = if (key == "SPACE" || key == "LANG" || key == "?123" || key == "ABC") 12f else 15.5f
                    if (key == "LANG" || key == "↵") setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    background = makeKeyBg(bgHex, 9f * density)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, weight).apply {
                        setMargins((2.5f * density).toInt(), 0, (2.5f * density).toInt(), 0)
                    }
                    setOnClickListener { handleVirtualKeyTap(key) }
                }
                rowLayout.addView(btn)
            }
            if (!symbolMode && rowIdx == 2) {
                rowLayout.setPadding((14 * density).toInt(), 0, (14 * density).toInt(), 0)
            }
            container.addView(rowLayout)
        }
    }

    private fun handleVirtualKeyTap(key: String) {
        when (key) {
            "SHIFT" -> {
                val now = System.currentTimeMillis()
                shiftState = when {
                    shiftState == 1 && now - lastShiftTapMs < 350L -> 2
                    shiftState > 0 -> 0
                    else -> 1
                }
                lastShiftTapMs = now
                rebuildKeyRows()
            }
            "?123", "ABC" -> {
                commitComposingIfAny()
                symbolMode = !symbolMode
                rebuildKeyRows()
            }
            "LANG" -> toggleLanguage()
            "⌫" -> handleBackspace()
            "SPACE" -> {
                commitComposingIfAny()
                currentInputConnection?.commitText(" ", 1)
                updateHeaderVisual()
            }
            "↵" -> {
                commitComposingIfAny()
                val ic = currentInputConnection
                if (ic != null) {
                    val actionId = currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: EditorInfo.IME_ACTION_NONE
                    if (actionId != EditorInfo.IME_ACTION_NONE && actionId != EditorInfo.IME_ACTION_UNSPECIFIED) {
                        ic.performEditorAction(actionId)
                    } else {
                        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                    }
                }
                updateHeaderVisual()
            }
            else -> {
                val outCh = if (!symbolMode && shiftState > 0 && key.length == 1 && key[0].isLetter()) {
                    key[0].uppercaseChar()
                } else {
                    key[0]
                }
                if (outCh.isLetter()) {
                    handleLetterKey(outCh)
                } else {
                    commitComposingIfAny()
                    currentInputConnection?.commitText(outCh.toString(), 1)
                    updateHeaderVisual()
                }
                if (shiftState == 1) {
                    shiftState = 0
                    rebuildKeyRows()
                }
            }
        }
    }

    private fun handleLetterKey(ch: Char) {
        val ic = currentInputConnection ?: return
        if (!vietnameseTelex) {
            commitComposingIfAny()
            ic.commitText(ch.toString(), 1)
            updateHeaderVisual()
            return
        }
        composingWord = VietnameseTelexEngine.processChar(composingWord, ch, vietnameseTelex = true)
        ic.setComposingText(composingWord, 1)
        updateHeaderVisual()
    }

    private fun handleBackspace() {
        val ic = currentInputConnection ?: return
        if (composingWord.isNotEmpty()) {
            composingWord = composingWord.dropLast(1)
            if (composingWord.isEmpty()) {
                ic.setComposingText("", 1)
                ic.finishComposingText()
            } else {
                ic.setComposingText(composingWord, 1)
            }
            updateHeaderVisual()
        } else {
            ic.deleteSurroundingText(1, 0)
        }
    }

    private fun commitComposingIfAny() {
        if (composingWord.isNotEmpty()) {
            currentInputConnection?.commitText(composingWord, 1)
            composingWord = ""
            updateHeaderVisual()
        }
    }

    private fun makeKeyBg(hex: String, radiusPx: Float): GradientDrawable = GradientDrawable().apply {
        setColor(Color.parseColor(hex))
        cornerRadius = radiusPx
    }
}
