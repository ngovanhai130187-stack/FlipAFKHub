package com.flipafk.hub.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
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
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.TextView
import com.flipafk.hub.MainActivity
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Trung tâm Trợ năng Pixdesk v8.0 tối ưu chống giật lag & nóng máy:
 * 1. Bật/tắt Quick Settings One UI thông minh:
 *    - Hỗ trợ flagReportViewIds + stateDescription (API 30+)
 *    - Tự vuốt mở rộng Quick Panel One UI nếu ô nằm ở trang mở rộng (Điểm phát, Vị trí, Máy bay...)
 *    - Tự gạt Switch nếu One UI 7/8/9 bật hộp thoại phụ Wi-Fi/Bluetooth rồi tự đóng gọn về Pixdesk
 * 2. Con trỏ Chuột Bay đa màn hình dùng 1 Runnable duy nhất chống ngập hàng đợi WindowManager (0% lag/treo!)
 * 3. Thanh nhỏ mép trái gắn đúng Flex Window + Khoá cảm ứng màn trong riêng biệt
 */
class FlipControlAccessibilityService : AccessibilityService() {

    private lateinit var defaultWindowManager: WindowManager
    private lateinit var displayManager: DisplayManager
    private val mainHandler = Handler(Looper.getMainLooper())

    // --- Multi-Display System Mouse Cursor Overlay (Coalesced frame updates!) ---
    private var cursorView: DeXSystemCursorView? = null
    private var cursorParams: WindowManager.LayoutParams? = null
    private var cursorWindowManager: WindowManager? = null
    private var cursorDisplayId: Int = Display.DEFAULT_DISPLAY
    private var cursorScreenW = 1920
    private var cursorScreenH = 1080
    @Volatile private var cursorX = 960f
    @Volatile private var cursorY = 540f
    private var pointerScale = 1.0f
    private var isMouseOverlayVisible = false
    private val cursorUpdateScheduled = AtomicBoolean(false)

    private val cursorLayoutRunnable = Runnable {
        cursorUpdateScheduled.set(false)
        val view = cursorView ?: return@Runnable
        val lp = cursorParams ?: return@Runnable
        val wm = cursorWindowManager ?: defaultWindowManager
        val nx = cursorX.toInt()
        val ny = cursorY.toInt()
        if (lp.x != nx || lp.y != ny) {
            lp.x = nx
            lp.y = ny
            runCatching { wm.updateViewLayout(view, lp) }
        }
    }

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
        // 0% CPU overhead khi không thao tác
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        hideMouseCursorSync()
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
    // 1. BẬT / TẮT QUICK SETTINGS ONE UI (HỖ TRỢ EXPAND + POPUP SWITCH)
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

            // Bước 1: Đợi One UI mở bảng nhanh (380ms) rồi tìm ô tile
            mainHandler.postDelayed({
                if (findAndClickQuickTile(keywords)) {
                    finishQuickTileToggle(onFinished)
                } else {
                    // Bước 2: Nếu ô nằm ở Quick Panel mở rộng -> vuốt xuống 1 lần để bung đủ toàn bộ ô One UI
                    expandQuickSettingsShadeSwipe()
                    mainHandler.postDelayed({
                        val expandedClick = findAndClickQuickTile(keywords)
                        if (expandedClick) {
                            finishQuickTileToggle(onFinished)
                        } else {
                            collapseQuickPanel()
                            onFinished(false)
                        }
                    }, 420L)
                }
            }, 380L)
        }
    }

    private fun finishQuickTileToggle(onFinished: (Boolean) -> Unit) {
        // Kiểm tra xem One UI có bật sub-popup (Wi-Fi / Bluetooth detail) chứa Switch hay không
        mainHandler.postDelayed({
            clickSystemUiDetailSwitchIfVisible()
            mainHandler.postDelayed({
                collapseQuickPanel()
                onFinished(true)
            }, 160L)
        }, 230L)
    }

    private fun expandQuickSettingsShadeSwipe() {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        runCatching { defaultWindowManager.defaultDisplay.getRealMetrics(dm) }
        val cx = (dm.widthPixels.takeIf { it > 0 } ?: 720) * 0.5f
        val startY = (dm.heightPixels.takeIf { it > 0 } ?: 1000) * 0.25f
        val endY = (dm.heightPixels.takeIf { it > 0 } ?: 1000) * 0.72f

        val path = Path().apply {
            moveTo(cx, startY)
            lineTo(cx, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 180L))
            .build()
        runCatching { dispatchGesture(gesture, null, null) }
    }

    private fun clickSystemUiDetailSwitchIfVisible() {
        val roots = collectActiveRoots()
        for (root in roots) {
            if (root.packageName?.toString() != "com.android.systemui") continue
            val switchNode = findFirstClickableSwitch(root)
            if (switchNode != null) {
                switchNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return
            }
        }
    }

    private fun findFirstClickableSwitch(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        val cls = node.className?.toString().orEmpty()
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        if ((cls.contains("Switch", true) || id.contains("switch") || id.contains("toggle")) && node.isClickable) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findFirstClickableSwitch(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    private fun collapseQuickPanel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)) return
        }
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    private fun collectActiveRoots(): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        runCatching { windows?.forEach { win -> win.root?.let { roots.add(it) } } }
        rootInActiveWindow?.let { if (it !in roots) roots.add(it) }
        return roots
    }

    private fun findAndClickQuickTile(keywords: List<String>): Boolean {
        val roots = collectActiveRoots()
        val loweredKeys = keywords.map { it.lowercase() }

        // Ưu tiên tìm trong cửa sổ SystemUI trước để không bấm nhầm chữ trong chính Pixdesk!
        val orderedRoots = roots.sortedByDescending { it.packageName?.toString() == "com.android.systemui" }
        for (root in orderedRoots) {
            if (root.packageName?.toString() == packageName) continue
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
        val stateDesc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            node.stateDescription?.toString()?.lowercase().orEmpty()
        } else {
            ""
        }
        val viewId = node.viewIdResourceName?.lowercase().orEmpty()

        val matches = keywords.any { kw ->
            desc.contains(kw) || text == kw || text.startsWith(kw)
        }

        if (matches) {
            val isDirectToggle = node.isClickable && (
                node.isCheckable ||
                    stateDesc.isNotEmpty() ||
                    viewId.contains("tile") ||
                    viewId.contains("icon") ||
                    viewId.contains("button") ||
                    desc.contains("bật") || desc.contains("tắt") ||
                    desc.contains("on") || desc.contains("off")
                )
            if (isDirectToggle) return node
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
        while (cur != null && depth < 6) {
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
    // 3. CON TRỎ CHUỘT BAY ĐA MÀN HÌNH (CHỐNG NGẬP LOOPER, 60FPS MƯỢT)
    // =========================================================================

    private fun showMouseCursorInternal(scale: Float, targetDisplayId: Int) {
        mainHandler.post {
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
        mainHandler.removeCallbacks(cursorLayoutRunnable)
        cursorUpdateScheduled.set(false)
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

        if (cursorUpdateScheduled.compareAndSet(false, true)) {
            mainHandler.post(cursorLayoutRunnable)
        }
        return (cursorX / cursorScreenW.coerceAtLeast(1)) to (cursorY / cursorScreenH.coerceAtLeast(1))
    }

    private fun recenterCursorInternal(): Pair<Float, Float> {
        refreshCursorDisplayMetrics(cursorDisplayId)
        cursorX = cursorScreenW * 0.5f
        cursorY = cursorScreenH * 0.5f
        if (cursorUpdateScheduled.compareAndSet(false, true)) {
            mainHandler.post(cursorLayoutRunnable)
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

        /**
         * Kiểm tra chính xác trạng thái Trợ năng từ cả live instance lẫn AccessibilityManager của Android.
         */
        fun isServiceActive(context: Context): Boolean {
            if (instanceRef?.get() != null) return true
            return runCatching {
                val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
                am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                    .any { it.resolveInfo?.serviceInfo?.packageName == context.packageName }
            }.getOrDefault(false)
        }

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
