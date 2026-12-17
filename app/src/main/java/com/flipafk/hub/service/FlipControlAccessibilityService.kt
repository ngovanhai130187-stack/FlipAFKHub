package com.flipafk.hub.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import com.flipafk.hub.MainActivity
import java.lang.ref.WeakReference
import kotlin.math.abs

/**
 * Trung tâm Trợ năng của FlipAFK Hub v4.0:
 * 1. Bật/tắt TRỰC TIẾP các ô Tác vụ nhanh One UI (Wi-Fi, Bluetooth, 4G/5G, Hotspot, GPS, Pin eco, NFC, Máy bay)
 *    không nhảy vào màn hình Cài đặt hệ thống.
 * 2. Con trỏ chuột bay toàn hệ thống (TYPE_ACCESSIBILITY_OVERLAY) + phát cử chỉ thật (dispatchGesture):
 *    Click trái, Double-click, Click phải (Long-press / Back), Cuộn 2 ngón, Kéo thả trên MỌI ỨNG DỤNG.
 * 3. Thanh kéo nổi siêu gọn (Floating Flex Edge Pill) giúp chuyển app / quay về FlipAFK Hub ngay trên màn hình ngoài.
 */
class FlipControlAccessibilityService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    // --- System-wide Mouse Cursor Overlay ---
    private var cursorView: DeXSystemCursorView? = null
    private var cursorParams: WindowManager.LayoutParams? = null
    private var screenW = 1080
    private var screenH = 2400
    private var cursorX = 540f
    private var cursorY = 1200f
    private var isMouseOverlayVisible = false

    // --- Floating Flex Edge Handle ---
    private var edgePillView: View? = null
    private var edgePillParams: WindowManager.LayoutParams? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        refreshScreenMetrics()
        instanceRef = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Giữ 0% tải CPU khi nhàn rỗi; chỉ đọc cây UI theo yêu cầu khi bấm nút Quick Toggle
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        hideMouseCursorInternal()
        hideFlexEdgePillInternal()
        mainHandler.removeCallbacksAndMessages(null)
        instanceRef?.clear()
        instanceRef = null
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun refreshScreenMetrics() {
        val dm = DisplayMetrics()
        runCatching { windowManager.defaultDisplay.getRealMetrics(dm) }
        if (dm.widthPixels > 0 && dm.heightPixels > 0) {
            screenW = dm.widthPixels
            screenH = dm.heightPixels
        }
    }

    // =========================================================================
    // 1. BẬT / TẮT TRỰC TIẾP Ô TÁC VỤ NHANH ONE UI (KHÔNG NHẢY SANG CÀI ĐẶT)
    // =========================================================================

    private fun toggleOneUiQuickTileInternal(
        keywords: List<String>,
        onFinished: (Boolean) -> Unit
    ) {
        mainHandler.post {
            val opened = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            if (!opened) {
                onFinished(false)
                return@post
            }

            // Đợi One UI mở bảng Quick Panel (~260ms), tìm đúng ô tile và nhấn
            mainHandler.postDelayed({
                val clicked = findAndClickQuickTile(keywords)
                if (clicked) {
                    // Đóng bảng Quick Panel ngay sau 170ms để ở nguyên trong FlipAFK Hub
                    mainHandler.postDelayed({
                        collapseQuickPanel()
                        onFinished(true)
                    }, 170L)
                } else {
                    // Thử lại lần 2 sau 240ms (trường hợp One UI animation mở hơi chậm)
                    mainHandler.postDelayed({
                        val retryClicked = findAndClickQuickTile(keywords)
                        mainHandler.postDelayed({
                            collapseQuickPanel()
                            onFinished(retryClicked)
                        }, 160L)
                    }, 240L)
                }
            }, 260L)
        }
    }

    private fun collapseQuickPanel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)) return
        }
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    private fun findAndClickQuickTile(keywords: List<String>): Boolean {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        runCatching {
            windows?.forEach { win ->
                win.root?.let { roots.add(it) }
            }
        }
        rootInActiveWindow?.let { roots.add(it) }

        val loweredKeys = keywords.map { it.lowercase() }

        for (root in roots) {
            val target = findMatchingTileNode(root, loweredKeys)
            if (target != null) {
                val ok = clickNodeOrClickableParent(target)
                if (ok) return true
            }
        }
        return false
    }

    private fun findMatchingTileNode(
        node: AccessibilityNodeInfo?,
        keywords: List<String>
    ): AccessibilityNodeInfo? {
        if (node == null) return null

        val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
        val text = node.text?.toString()?.lowercase().orEmpty()
        val viewId = node.viewIdResourceName?.lowercase().orEmpty()

        val matches = keywords.any { kw ->
            desc.contains(kw) || text == kw || text.startsWith(kw)
        }

        // Ưu tiên node nút bật/tắt (Switch / Button / tile_icon) của One UI thay vì chữ mở sub-menu
        if (matches) {
            val isSwitchOrButton = node.isClickable && (
                node.className?.toString()?.contains("Switch", true) == true ||
                    node.className?.toString()?.contains("Button", true) == true ||
                    viewId.contains("tile") ||
                    viewId.contains("icon") ||
                    desc.contains("bật") || desc.contains("tắt") ||
                    desc.contains("on") || desc.contains("off") ||
                    desc.contains("button") || desc.contains("nút")
                )
            if (isSwitchOrButton) return node
        }

        for (i in 0 until node.childCount) {
            val found = findMatchingTileNode(node.getChild(i), keywords)
            if (found != null) return found
        }

        if (matches) return node
        return null
    }

    private fun clickNodeOrClickableParent(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur.isClickable) {
                if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
            cur = cur.parent
            depth++
        }
        return false
    }

    // =========================================================================
    // 2. CON TRỎ CHUỘT BAY TOÀN HỆ THỐNG + BẮN CỬ CHỈ THẬT (SAMSUNG DeX STYLE)
    // =========================================================================

    private fun showMouseCursorInternal() {
        mainHandler.post {
            refreshScreenMetrics()
            if (isMouseOverlayVisible && cursorView != null) return@post

            cursorX = screenW * 0.5f
            cursorY = screenH * 0.5f

            val view = DeXSystemCursorView(this)
            val params = WindowManager.LayoutParams(
                96,
                96,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = cursorX.toInt()
                y = cursorY.toInt()
            }

            runCatching {
                windowManager.addView(view, params)
                cursorView = view
                cursorParams = params
                isMouseOverlayVisible = true
            }
        }
    }

    private fun hideMouseCursorInternal() {
        mainHandler.post {
            cursorView?.let { runCatching { windowManager.removeView(it) } }
            cursorView = null
            cursorParams = null
            isMouseOverlayVisible = false
        }
    }

    private fun moveCursorByInternal(dx: Float, dy: Float): Pair<Float, Float> {
        refreshScreenMetrics()
        cursorX = (cursorX + dx).coerceIn(4f, (screenW - 8).toFloat())
        cursorY = (cursorY + dy).coerceIn(4f, (screenH - 8).toFloat())

        mainHandler.post {
            val view = cursorView ?: return@post
            val lp = cursorParams ?: return@post
            lp.x = cursorX.toInt()
            lp.y = cursorY.toInt()
            runCatching { windowManager.updateViewLayout(view, lp) }
        }
        return (cursorX / screenW.coerceAtLeast(1)) to (cursorY / screenH.coerceAtLeast(1))
    }

    private fun recenterCursorInternal(): Pair<Float, Float> {
        refreshScreenMetrics()
        cursorX = screenW * 0.5f
        cursorY = screenH * 0.5f
        mainHandler.post {
            val view = cursorView ?: return@post
            val lp = cursorParams ?: return@post
            lp.x = cursorX.toInt()
            lp.y = cursorY.toInt()
            runCatching { windowManager.updateViewLayout(view, lp) }
        }
        return 0.5f to 0.5f
    }

    private fun dispatchTapAtCursorInternal(durationMs: Long = 45L) {
        val x = cursorX
        val y = cursorY
        mainHandler.post { cursorView?.triggerClickPulse() }

        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()
        runCatching { dispatchGesture(gesture, null, null) }
    }

    private fun dispatchDoubleClickAtCursorInternal() {
        dispatchTapAtCursorInternal(38L)
        mainHandler.postDelayed({ dispatchTapAtCursorInternal(38L) }, 95L)
    }

    private fun dispatchScrollAtCursorInternal(deltaX: Float, deltaY: Float) {
        val startX = cursorX.coerceIn(40f, (screenW - 40).toFloat())
        val startY = cursorY.coerceIn(80f, (screenH - 80).toFloat())
        val endX = (startX + deltaX).coerceIn(20f, (screenW - 20).toFloat())
        val endY = (startY + deltaY).coerceIn(40f, (screenH - 40).toFloat())

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 180L))
            .build()
        runCatching { dispatchGesture(gesture, null, null) }
    }

    // =========================================================================
    // 3. THANH KÉO NỔI FLEX EDGE PILL (CHUYỂN APP NHANH TRÊN MÀN HÌNH NGOÀI)
    // =========================================================================

    private fun showFlexEdgePillInternal() {
        mainHandler.post {
            if (edgePillView != null) return@post
            refreshScreenMetrics()

            val pill = TextView(this).apply {
                text = "≡"
                textSize = 15f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#CC2563EB"))
                    cornerRadius = 40f
                    setStroke(2, Color.parseColor("#93C5FD"))
                }
            }

            val params = WindowManager.LayoutParams(
                74,
                74,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = 12
                y = (screenH * 0.35f).toInt()
            }

            var initialY = 0
            var initialTouchY = 0f
            var moved = false

            pill.setOnTouchListener { _, ev ->
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialY = params.y
                        initialTouchY = ev.rawY
                        moved = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dy = (ev.rawY - initialTouchY).toInt()
                        if (abs(dy) > 10) moved = true
                        params.y = (initialY + dy).coerceIn(20, (screenH - 120).coerceAtLeast(100))
                        runCatching { windowManager.updateViewLayout(pill, params) }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) {
                            // Bấm 1 chạm -> đưa FlipAFK Hub quay lại ngay trên màn hình hiện tại
                            val intent = Intent(this, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            }
                            runCatching { startActivity(intent) }
                        }
                        true
                    }
                    else -> false
                }
            }

            runCatching {
                windowManager.addView(pill, params)
                edgePillView = pill
                edgePillParams = params
            }
        }
    }

    private fun hideFlexEdgePillInternal() {
        mainHandler.post {
            edgePillView?.let { runCatching { windowManager.removeView(it) } }
            edgePillView = null
            edgePillParams = null
        }
    }

    companion object {
        private var instanceRef: WeakReference<FlipControlAccessibilityService>? = null

        val isEnabled: Boolean get() = instanceRef?.get() != null
        val isFlexEdgePillActive: Boolean get() = instanceRef?.get()?.edgePillView != null
        val isSystemCursorActive: Boolean get() = instanceRef?.get()?.isMouseOverlayVisible == true

        fun performBack(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_BACK) ?: false

        fun performHome(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_HOME) ?: false

        fun performRecents(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_RECENTS) ?: false

        fun performQuickSettings(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS) ?: false

        fun performNotifications(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) ?: false

        fun performPowerDialog(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG) ?: false

        fun performTakeScreenshot(): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) ?: false
            } else {
                false
            }

        fun performLockScreen(): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) ?: false
            } else {
                false
            }

        fun toggleOneUiQuickTile(keywords: List<String>, onFinished: (Boolean) -> Unit): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.toggleOneUiQuickTileInternal(keywords, onFinished)
            return true
        }

        fun setSystemMouseVisible(visible: Boolean): Boolean {
            val svc = instanceRef?.get() ?: return false
            if (visible) svc.showMouseCursorInternal() else svc.hideMouseCursorInternal()
            return true
        }

        fun moveSystemCursorBy(dxPx: Float, dyPx: Float): Pair<Float, Float>? =
            instanceRef?.get()?.moveCursorByInternal(dxPx, dyPx)

        fun recenterSystemCursor(): Pair<Float, Float>? =
            instanceRef?.get()?.recenterCursorInternal()

        fun clickAtSystemCursor(): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.dispatchTapAtCursorInternal(45L)
            return true
        }

        fun doubleClickAtSystemCursor(): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.dispatchDoubleClickAtCursorInternal()
            return true
        }

        fun longPressAtSystemCursor(): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.dispatchTapAtCursorInternal(560L)
            return true
        }

        fun scrollAtSystemCursor(deltaX: Float, deltaY: Float): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.dispatchScrollAtCursorInternal(deltaX, deltaY)
            return true
        }

        fun setFlexEdgePillVisible(visible: Boolean): Boolean {
            val svc = instanceRef?.get() ?: return false
            if (visible) svc.showFlexEdgePillInternal() else svc.hideFlexEdgePillInternal()
            return true
        }
    }
}

/**
 * Hình vẽ con trỏ chuột Samsung DeX sắc nét có hiệu ứng vòng sáng khi click.
 */
private class DeXSystemCursorView(context: Context) : View(context) {
    private var pulseAlpha = 0

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0F172A")
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3B82F6")
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val arrowPath = Path().apply {
        moveTo(8f, 8f)
        lineTo(8f, 52f)
        lineTo(20f, 40f)
        lineTo(31f, 58f)
        lineTo(38f, 54f)
        lineTo(27f, 36f)
        lineTo(44f, 36f)
        close()
    }

    fun triggerClickPulse() {
        pulseAlpha = 220
        invalidate()
        postDelayed({
            pulseAlpha = 0
            invalidate()
        }, 160L)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (pulseAlpha > 0) {
            ripplePaint.alpha = pulseAlpha
            canvas.drawCircle(12f, 12f, 18f, ripplePaint)
        }
        canvas.drawPath(arrowPath, fillPaint)
        canvas.drawPath(arrowPath, strokePaint)
    }
}
