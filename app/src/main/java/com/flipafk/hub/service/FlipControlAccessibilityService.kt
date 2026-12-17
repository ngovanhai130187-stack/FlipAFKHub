package com.flipafk.hub.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.TextView
import com.flipafk.hub.MainActivity
import java.lang.ref.WeakReference
import kotlin.math.abs

/**
 * Trung tâm Trợ năng Pixdesk v6.0 cho Galaxy Z Flip 5:
 * 1. Bật/tắt trực tiếp Quick Settings One UI không nhảy sang Cài đặt.
 * 2. Hỗ trợ đa màn hình thật (createDisplayContext):
 *    - Thanh mép trái Màn ngoài nâng cao gắn đúng lên Flex Window (chạm: mở Pixdesk, vuốt ra: Gần đây, giữ: Quay lại)
 *    - Khoá cảm ứng màn trong (gắn riêng lên màn trong DEFAULT_DISPLAY, tắt/bật dứt khoát không dính AFK!)
 * 3. Con trỏ Chuột Bay toàn hệ thống + hỗ trợ chỉnh kích cỡ con trỏ + phát cử chỉ thật (Click / Đúp / Giữ / Cuộn / 3 ngón).
 */
class FlipControlAccessibilityService : AccessibilityService() {

    private lateinit var defaultWindowManager: WindowManager
    private lateinit var displayManager: DisplayManager
    private val mainHandler = Handler(Looper.getMainLooper())

    // --- System-wide Mouse Cursor Overlay ---
    private var cursorView: DeXSystemCursorView? = null
    private var cursorParams: WindowManager.LayoutParams? = null
    private var screenW = 1080
    private var screenH = 2400
    private var cursorX = 540f
    private var cursorY = 1200f
    private var pointerScale = 1.0f
    private var isMouseOverlayVisible = false

    // --- Left-Edge Advanced Cover Handle (Màn ngoài nâng cao - Ảnh 3) ---
    private var edgePillView: View? = null
    private var edgePillWm: WindowManager? = null
    private var edgePillDisplayId: Int = Display.DEFAULT_DISPLAY

    // --- Inner Screen Touch Blocker Overlay (Khoá cảm ứng màn trong - Ảnh 2) ---
    private var innerLockView: View? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        defaultWindowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        refreshScreenMetrics()
        instanceRef = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Không xử lý nền liên tục để giữ 0% CPU khi AFK
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        hideMouseCursorInternal()
        hideFlexEdgePillInternal()
        hideInnerTouchLockInternal()
        mainHandler.removeCallbacksAndMessages(null)
        instanceRef?.clear()
        instanceRef = null
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun refreshScreenMetrics() {
        val dm = DisplayMetrics()
        runCatching { defaultWindowManager.defaultDisplay.getRealMetrics(dm) }
        if (dm.widthPixels > 0 && dm.heightPixels > 0) {
            screenW = dm.widthPixels
            screenH = dm.heightPixels
        }
    }

    @Suppress("DEPRECATION")
    private fun findBuiltInCoverDisplay(): Display? {
        return displayManager.displays.firstOrNull { disp ->
            if (disp.displayId == Display.DEFAULT_DISPLAY) return@firstOrNull false
            val m = DisplayMetrics()
            runCatching { disp.getRealMetrics(m) }
            val minPx = minOf(m.widthPixels, m.heightPixels)
            val maxPx = maxOf(m.widthPixels, m.heightPixels)
            val ratio = if (minPx > 0) maxPx.toFloat() / minPx.toFloat() else 1f
            maxPx in 360..1120 && ratio <= 1.38f
        }
    }

    // =========================================================================
    // 1. BẬT / TẮT TRỰC TIẾP QUICK SETTINGS ONE UI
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

            mainHandler.postDelayed({
                val clicked = findAndClickQuickTile(keywords)
                if (clicked) {
                    mainHandler.postDelayed({
                        collapseQuickPanel()
                        onFinished(true)
                    }, 170L)
                } else {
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
        runCatching { windows?.forEach { win -> win.root?.let { roots.add(it) } } }
        rootInActiveWindow?.let { roots.add(it) }

        val loweredKeys = keywords.map { it.lowercase() }
        for (root in roots) {
            val target = findMatchingTileNode(root, loweredKeys)
            if (target != null && clickNodeOrClickableParent(target)) return true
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

        val matches = keywords.any { kw -> desc.contains(kw) || text == kw || text.startsWith(kw) }
        if (matches) {
            val isSwitchOrButton = node.isClickable && (
                node.className?.toString()?.contains("Switch", true) == true ||
                    node.className?.toString()?.contains("Button", true) == true ||
                    viewId.contains("tile") || viewId.contains("icon") ||
                    desc.contains("bật") || desc.contains("tắt") ||
                    desc.contains("on") || desc.contains("off")
                )
            if (isSwitchOrButton) return node
        }

        for (i in 0 until node.childCount) {
            val found = findMatchingTileNode(node.getChild(i), keywords)
            if (found != null) return found
        }
        return if (matches) node else null
    }

    private fun clickNodeOrClickableParent(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            cur = cur.parent
            depth++
        }
        return false
    }

    // =========================================================================
    // 2. KHOÁ CẢM ỨNG MÀN TRONG (TÁCH RIÊNG, BẬT/TẮT DỨT KHOÁT - ẢNH 2)
    // =========================================================================

    private fun showInnerTouchLockInternal(onUnlockedByUser: () -> Unit) {
        mainHandler.post {
            if (innerLockView != null) return@post
            val container = FrameLayout(this).apply {
                setBackgroundColor(Color.parseColor("#E6000000"))
            }
            val hint = TextView(this).apply {
                text = "Đang khoá cảm ứng màn trong\nNhấn GIỮ vào đây để mở khoá"
                textSize = 14f
                setTextColor(Color.parseColor("#94A3B8"))
                gravity = Gravity.CENTER
                setPadding(36, 24, 36, 24)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#FF111827"))
                    cornerRadius = 40f
                    setStroke(2, Color.parseColor("#334155"))
                }
            }
            val lpHint = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
            container.addView(hint, lpHint)

            // Nuốt toàn bộ chạm thường trên màn trong; chỉ mở khi nhấn giữ lên nút giữa
            container.setOnTouchListener { _, _ -> true }
            hint.setOnLongClickListener {
                hideInnerTouchLockInternal()
                onUnlockedByUser()
                true
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )

            runCatching {
                defaultWindowManager.addView(container, params)
                innerLockView = container
            }
        }
    }

    private fun hideInnerTouchLockInternal() {
        mainHandler.post {
            innerLockView?.let { runCatching { defaultWindowManager.removeView(it) } }
            innerLockView = null
        }
    }

    // =========================================================================
    // 3. CON TRỎ CHUỘT BAY TOÀN HỆ THỐNG + BẮN CỬ CHỈ THẬT
    // =========================================================================

    private fun showMouseCursorInternal(scale: Float) {
        mainHandler.post {
            pointerScale = scale
            refreshScreenMetrics()
            if (isMouseOverlayVisible && cursorView != null) {
                cursorView?.updateScale(scale)
                return@post
            }

            cursorX = screenW * 0.5f
            cursorY = screenH * 0.5f

            val view = DeXSystemCursorView(this).apply { updateScale(scale) }
            val boxPx = (96 * scale).toInt().coerceIn(72, 160)
            val params = WindowManager.LayoutParams(
                boxPx,
                boxPx,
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
                defaultWindowManager.addView(view, params)
                cursorView = view
                cursorParams = params
                isMouseOverlayVisible = true
            }
        }
    }

    private fun hideMouseCursorInternal() {
        mainHandler.post {
            cursorView?.let { runCatching { defaultWindowManager.removeView(it) } }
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
            runCatching { defaultWindowManager.updateViewLayout(view, lp) }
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
            runCatching { defaultWindowManager.updateViewLayout(view, lp) }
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
    // 4. THANH NHỎ MÉP TRÁI MÀN NGOÀI NÂNG CAO (ẢNH 3):
    //    Chạm -> Mở Pixdesk trên màn ngoài | Vuốt ra -> Gần đây | Giữ -> Quay lại
    // =========================================================================

    private fun showFlexEdgePillInternal() {
        mainHandler.post {
            if (edgePillView != null) return@post

            val coverDisp = findBuiltInCoverDisplay()
            val targetCtx = if (coverDisp != null) createDisplayContext(coverDisp) else this
            val targetWm = targetCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            edgePillDisplayId = coverDisp?.displayId ?: Display.DEFAULT_DISPLAY

            val pill = View(targetCtx).apply {
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#CCFACC15")) // Thanh nhỏ vàng pastel nổi bật ở mép trái
                    cornerRadii = floatArrayOf(0f, 0f, 22f, 22f, 22f, 22f, 0f, 0f)
                    setStroke(2, Color.parseColor("#FFFFFF"))
                }
            }

            val params = WindowManager.LayoutParams(
                22,
                148,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                x = 0
                y = 0
            }

            var startX = 0f
            var startTime = 0L

            pill.setOnTouchListener { _, ev ->
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = ev.rawX
                        startTime = System.currentTimeMillis()
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val dx = ev.rawX - startX
                        val elapsed = System.currentTimeMillis() - startTime
                        when {
                            dx > 55f -> performGlobalAction(GLOBAL_ACTION_RECENTS) // Vuốt ra xem gần đây
                            elapsed >= 450L -> performGlobalAction(GLOBAL_ACTION_BACK) // Giữ để quay lại
                            else -> launchPixdeskOnDisplay(edgePillDisplayId) // Chạm để mở Pixdesk trên màn ngoài
                        }
                        true
                    }
                    else -> false
                }
            }

            val added = runCatching {
                targetWm.addView(pill, params)
                edgePillView = pill
                edgePillWm = targetWm
                true
            }.getOrDefault(false)

            // Fallback về màn hình mặc định nếu cover display đang tắt
            if (!added && targetWm !== defaultWindowManager) {
                runCatching {
                    defaultWindowManager.addView(pill, params)
                    edgePillView = pill
                    edgePillWm = defaultWindowManager
                    edgePillDisplayId = Display.DEFAULT_DISPLAY
                }
            }
        }
    }

    private fun launchPixdeskOnDisplay(displayId: Int) {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val opts = ActivityOptions.makeBasic().apply { launchDisplayId = displayId }
            val ok = runCatching { startActivity(intent, opts.toBundle()); true }.getOrDefault(false)
            if (ok) return
        }
        runCatching { startActivity(intent) }
    }

    private fun hideFlexEdgePillInternal() {
        mainHandler.post {
            val v = edgePillView
            val wm = edgePillWm
            if (v != null && wm != null) {
                runCatching { wm.removeView(v) }
            }
            edgePillView = null
            edgePillWm = null
        }
    }

    companion object {
        private var instanceRef: WeakReference<FlipControlAccessibilityService>? = null

        val isEnabled: Boolean get() = instanceRef?.get() != null
        val isFlexEdgePillActive: Boolean get() = instanceRef?.get()?.edgePillView != null
        val isInnerTouchLockOverlayActive: Boolean get() = instanceRef?.get()?.innerLockView != null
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

        fun setInnerTouchLockOverlay(enabled: Boolean, onUnlockedByUser: () -> Unit = {}): Boolean {
            val svc = instanceRef?.get() ?: return false
            if (enabled) svc.showInnerTouchLockInternal(onUnlockedByUser) else svc.hideInnerTouchLockInternal()
            return true
        }

        fun setSystemMouseVisible(visible: Boolean, scale: Float = 1.0f): Boolean {
            val svc = instanceRef?.get() ?: return false
            if (visible) svc.showMouseCursorInternal(scale) else svc.hideMouseCursorInternal()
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

private class DeXSystemCursorView(context: Context) : View(context) {
    private var pulseAlpha = 0
    private var scaleFactor = 1.0f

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

    fun updateScale(scale: Float) {
        scaleFactor = scale.coerceIn(0.75f, 1.5f)
        invalidate()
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
        canvas.save()
        canvas.scale(scaleFactor, scaleFactor)
        if (pulseAlpha > 0) {
            ripplePaint.alpha = pulseAlpha
            canvas.drawCircle(12f, 12f, 18f, ripplePaint)
        }
        canvas.drawPath(arrowPath, fillPaint)
        canvas.drawPath(arrowPath, strokePaint)
        canvas.restore()
    }
}
