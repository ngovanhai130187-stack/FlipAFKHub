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

/**
 * Trung tâm Trợ năng Pixdesk v7.0 cho Galaxy Z Flip 5 + Samsung DeX PC:
 * 1. Bật/tắt trực tiếp Quick Settings One UI không nhảy sang Cài đặt.
 * 2. Con trỏ Chuột Bay đa màn hình THẬT (gắn trực tiếp lên Màn hình rời DeX qua createDisplayContext)
 *    + phát thao tác thật (Click / Đúp / Giữ / Cuộn) lên ĐÚNG displayId bằng GestureDescription.Builder.setDisplayId (API 30+)!
 * 3. Thanh mép trái Màn ngoài nâng cao gắn đúng lên Flex Window (chạm: mở Pixdesk, vuốt ra: Gần đây, giữ: Quay lại).
 * 4. Khoá cảm ứng màn trong riêng biệt trên DEFAULT_DISPLAY.
 */
class FlipControlAccessibilityService : AccessibilityService() {

    private lateinit var defaultWindowManager: WindowManager
    private lateinit var displayManager: DisplayManager
    private val mainHandler = Handler(Looper.getMainLooper())

    // --- Multi-Display System Mouse Cursor Overlay ---
    private var cursorView: DeXSystemCursorView? = null
    private var cursorParams: WindowManager.LayoutParams? = null
    private var cursorWindowManager: WindowManager? = null
    private var cursorDisplayId: Int = Display.DEFAULT_DISPLAY
    private var cursorScreenW = 1920
    private var cursorScreenH = 1080
    private var cursorX = 960f
    private var cursorY = 540f
    private var pointerScale = 1.0f
    private var isMouseOverlayVisible = false

    // --- Left-Edge Advanced Cover Handle ---
    private var edgePillView: View? = null
    private var edgePillWm: WindowManager? = null
    private var edgePillDisplayId: Int = Display.DEFAULT_DISPLAY

    // --- Inner Screen Touch Blocker Overlay ---
    private var innerLockView: View? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        defaultWindowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        refreshCursorDisplayMetrics(Display.DEFAULT_DISPLAY)
        instanceRef = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Không xử lý nền liên tục để tiêu thụ 0% CPU khi nhàn rỗi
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
    private fun refreshCursorDisplayMetrics(targetDisplayId: Int) {
        val disp = displayManager.getDisplay(targetDisplayId) ?: defaultWindowManager.defaultDisplay
        val dm = DisplayMetrics()
        runCatching { disp.getRealMetrics(dm) }
        if (dm.widthPixels > 0 && dm.heightPixels > 0) {
            cursorScreenW = dm.widthPixels
            cursorScreenH = dm.heightPixels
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
    // 2. KHOÁ CẢM ỨNG MÀN TRONG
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
            container.addView(
                hint,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )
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
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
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
    // 3. CON TRỎ CHUỘT BAY ĐA MÀN HÌNH THẬT + setDisplayId (API 30+)
    // =========================================================================

    private fun showMouseCursorInternal(scale: Float, targetDisplayId: Int) {
        mainHandler.post {
            // Nếu đổi màn hình đích (ví dụ từ điện thoại sang màn rời Dell 1920x1080) thì tạo lại overlay trên màn đó
            if (isMouseOverlayVisible && cursorDisplayId != targetDisplayId) {
                hideMouseCursorSync()
            }

            pointerScale = scale
            cursorDisplayId = targetDisplayId
            refreshCursorDisplayMetrics(targetDisplayId)

            if (isMouseOverlayVisible && cursorView != null) {
                cursorView?.updateScale(scale)
                return@post
            }

            val targetDisplay = displayManager.getDisplay(targetDisplayId)
            val targetCtx = if (targetDisplay != null && targetDisplayId != Display.DEFAULT_DISPLAY) {
                createDisplayContext(targetDisplay)
            } else {
                this
            }
            val targetWm = targetCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager

            cursorX = cursorScreenW * 0.5f
            cursorY = cursorScreenH * 0.5f

            val view = DeXSystemCursorView(targetCtx).apply { updateScale(scale) }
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

            val added = runCatching {
                targetWm.addView(view, params)
                cursorView = view
                cursorParams = params
                cursorWindowManager = targetWm
                isMouseOverlayVisible = true
                true
            }.getOrDefault(false)

            // Fallback về defaultWindowManager nếu display context không nhận overlay
            if (!added && targetWm !== defaultWindowManager) {
                cursorDisplayId = Display.DEFAULT_DISPLAY
                refreshCursorDisplayMetrics(Display.DEFAULT_DISPLAY)
                val fallbackView = DeXSystemCursorView(this).apply { updateScale(scale) }
                runCatching {
                    defaultWindowManager.addView(fallbackView, params)
                    cursorView = fallbackView
                    cursorParams = params
                    cursorWindowManager = defaultWindowManager
                    isMouseOverlayVisible = true
                }
            }
        }
    }

    private fun hideMouseCursorSync() {
        val v = cursorView
        val wm = cursorWindowManager ?: defaultWindowManager
        if (v != null) runCatching { wm.removeView(v) }
        cursorView = null
        cursorParams = null
        cursorWindowManager = null
        isMouseOverlayVisible = false
    }

    private fun hideMouseCursorInternal() {
        mainHandler.post { hideMouseCursorSync() }
    }

    private fun moveCursorByInternal(dx: Float, dy: Float): Pair<Float, Float> {
        cursorX = (cursorX + dx).coerceIn(4f, (cursorScreenW - 8).toFloat())
        cursorY = (cursorY + dy).coerceIn(4f, (cursorScreenH - 8).toFloat())

        mainHandler.post {
            val view = cursorView ?: return@post
            val lp = cursorParams ?: return@post
            val wm = cursorWindowManager ?: defaultWindowManager
            lp.x = cursorX.toInt()
            lp.y = cursorY.toInt()
            runCatching { wm.updateViewLayout(view, lp) }
        }
        return (cursorX / cursorScreenW.coerceAtLeast(1)) to (cursorY / cursorScreenH.coerceAtLeast(1))
    }

    private fun recenterCursorInternal(): Pair<Float, Float> {
        refreshCursorDisplayMetrics(cursorDisplayId)
        cursorX = cursorScreenW * 0.5f
        cursorY = cursorScreenH * 0.5f
        mainHandler.post {
            val view = cursorView ?: return@post
            val lp = cursorParams ?: return@post
            val wm = cursorWindowManager ?: defaultWindowManager
            lp.x = cursorX.toInt()
            lp.y = cursorY.toInt()
            runCatching { wm.updateViewLayout(view, lp) }
        }
        return 0.5f to 0.5f
    }

    private fun buildGestureForCursorDisplay(stroke: GestureDescription.StrokeDescription): GestureDescription {
        val builder = GestureDescription.Builder()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setDisplayId(cursorDisplayId)
        }
        builder.addStroke(stroke)
        return builder.build()
    }

    private fun dispatchTapAtCursorInternal(durationMs: Long = 45L) {
        val x = cursorX
        val y = cursorY
        mainHandler.post { cursorView?.triggerClickPulse() }

        val path = Path().apply { moveTo(x, y) }
        val gesture = buildGestureForCursorDisplay(GestureDescription.StrokeDescription(path, 0L, durationMs))
        runCatching { dispatchGesture(gesture, null, null) }
    }

    private fun dispatchDoubleClickAtCursorInternal() {
        dispatchTapAtCursorInternal(38L)
        mainHandler.postDelayed({ dispatchTapAtCursorInternal(38L) }, 95L)
    }

    private fun dispatchScrollAtCursorInternal(deltaX: Float, deltaY: Float) {
        val startX = cursorX.coerceIn(40f, (cursorScreenW - 40).toFloat())
        val startY = cursorY.coerceIn(80f, (cursorScreenH - 80).toFloat())
        val endX = (startX + deltaX).coerceIn(20f, (cursorScreenW - 20).toFloat())
        val endY = (startY + deltaY).coerceIn(40f, (cursorScreenH - 40).toFloat())

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val gesture = buildGestureForCursorDisplay(GestureDescription.StrokeDescription(path, 0L, 180L))
        runCatching { dispatchGesture(gesture, null, null) }
    }

    // =========================================================================
    // 4. THANH NHỎ MÉP TRÁI MÀN NGOÀI NÂNG CAO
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
                    setColor(Color.parseColor("#CCFACC15"))
                    cornerRadii = floatArrayOf(0f, 0f, 22f, 22f, 22f, 22f, 0f, 0f)
                    setStroke(2, Color.parseColor("#FFFFFF"))
                }
            }

            val params = WindowManager.LayoutParams(
                22,
                148,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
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
                            dx > 55f -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                            elapsed >= 450L -> performGlobalAction(GLOBAL_ACTION_BACK)
                            else -> launchPixdeskOnDisplay(edgePillDisplayId)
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
            if (runCatching { startActivity(intent, opts.toBundle()); true }.getOrDefault(false)) return
        }
        runCatching { startActivity(intent) }
    }

    private fun hideFlexEdgePillInternal() {
        mainHandler.post {
            val v = edgePillView
            val wm = edgePillWm
            if (v != null && wm != null) runCatching { wm.removeView(v) }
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

        fun setSystemMouseVisible(
            visible: Boolean,
            scale: Float = 1.0f,
            targetDisplayId: Int = Display.DEFAULT_DISPLAY
        ): Boolean {
            val svc = instanceRef?.get() ?: return false
            if (visible) svc.showMouseCursorInternal(scale, targetDisplayId) else svc.hideMouseCursorInternal()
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
