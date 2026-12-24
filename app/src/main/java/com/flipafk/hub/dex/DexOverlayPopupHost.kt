package com.flipafk.hub.dex

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.DisplayMetrics
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.perf.SnapdragonThermalRamGovernor
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PixdeskNotificationListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class DexPopupKind {
    NONE,
    APPS_DRAWER,
    SEARCH,
    QUICK_PANEL,
    NOTIFICATIONS,
    APP_WINDOW
}

/**
 * Hệ thống Popup & Cửa sổ PC nổi chuẩn Samsung Galaxy S24 Ultra (One UI 9 DeX):
 * - Gắn trực tiếp lên màn hình rời qua `createDisplayContext(externalDisplay).createWindowContext(TYPE_APPLICATION_OVERLAY)`.
 * - App Drawer kính lỏng với icon 64dp sắc nét + bộ chọn chế độ cửa sổ (Cửa sổ / Trái / Phải / Toàn màn) + Finder Search.
 * - Quick Panel chuẩn S24 Ultra: 2 viên thuốc lớn Wi-Fi & Bluetooth + Lưới nút tròn phát sáng + Âm lượng / DPI / Overscan.
 * - Cửa sổ ứng dụng PC tích hợp (`APP_WINDOW`): khi firmware chưa cấp phép mở app gốc trên màn rời, mở ứng dụng
 *   ngay trên màn hình rời (Web/PC Window hoặc thẻ hướng dẫn) — TUYỆT ĐỐI KHÔNG mở ngược lên màn hình điện thoại!
 */
class DexOverlayPopupHost(
    private val hostContext: Context,
    val display: Display,
    private val appRepository: AppRepository,
    private val quickActions: QuickActionsController,
    private val getPlacement: () -> DexWindowPlacement,
    private val onPlacementChanged: (DexWindowPlacement) -> Unit,
    private val onLaunchApp: (AppItem, DexWindowPlacement) -> Unit,
    private val onExitDesktop: () -> Unit,
    private val onOverscanChanged: (Int) -> Unit = {},
    private val onEnsureCursorOnTop: () -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val ctx: Context = run {
        val dispCtx = hostContext.createDisplayContext(display)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                dispCtx.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
            }.getOrDefault(dispCtx)
        } else {
            dispCtx
        }
    }
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = ctx.resources.displayMetrics.density.coerceAtLeast(1f)

    private var popupRoot: FrameLayout? = null
    private var popupLp: WindowManager.LayoutParams? = null
    private var activeScrollView: ScrollView? = null
    private var activeWebView: WebView? = null
    private var appsGridContainer: LinearLayout? = null
    private var searchInput: EditText? = null
    private var modeButtons = mutableMapOf<DexWindowPlacement, TextView>()
    private var cachedApps: List<AppItem> = emptyList()
    private var currentKind: DexPopupKind = DexPopupKind.NONE
    private var currentQuery: String = ""
    private var isTempFocusable: Boolean = false
    private var popupBoundsOnScreen = Rect()

    val isShowing: Boolean get() = popupRoot?.isAttachedToWindow == true && currentKind != DexPopupKind.NONE
    val activeKind: DexPopupKind get() = currentKind

    private fun dp(v: Int): Int = (v * density).toInt().coerceAtLeast(1)

    @Suppress("DEPRECATION")
    private fun displaySizePx(): Pair<Int, Int> {
        val dm = DisplayMetrics()
        runCatching { display.getRealMetrics(dm) }
        val w = dm.widthPixels.takeIf { it > 0 } ?: 1920
        val h = dm.heightPixels.takeIf { it > 0 } ?: 1080
        return w to h
    }

    fun toggleAppsDrawer() {
        mainHandler.post {
            if (currentKind == DexPopupKind.APPS_DRAWER && isShowing) {
                hide()
            } else {
                showAppsOrSearch(focusSearch = false)
            }
        }
    }

    fun toggleSearch() {
        mainHandler.post {
            if (currentKind == DexPopupKind.SEARCH && isShowing) {
                hide()
            } else {
                showAppsOrSearch(focusSearch = true)
            }
        }
    }

    fun toggleQuickPanel() {
        mainHandler.post {
            if (currentKind == DexPopupKind.QUICK_PANEL && isShowing) {
                hide()
            } else {
                showQuickPanel()
            }
        }
    }

    fun toggleNotifications() {
        mainHandler.post {
            if (currentKind == DexPopupKind.NOTIFICATIONS && isShowing) {
                hide()
            } else {
                showNotifications()
            }
        }
    }

    fun openInDexAppWindow(app: AppItem, blockReason: String?) {
        mainHandler.post {
            val p = app.packageName.lowercase()
            if (p == "com.android.settings" || p.contains("settings")) {
                showQuickPanel()
                return@post
            }
            val webUrl = resolveWebAppUrlForPackage(app)
            if (webUrl != null) {
                showWebWindow(webUrl, "${app.label} · Samsung DeX", app)
            } else {
                showBlockedAppCardWindow(app, blockReason)
            }
        }
    }

    fun openWebUrlInDexWindow(url: String, title: String, app: AppItem?) {
        mainHandler.post {
            showWebWindow(url, title, app)
        }
    }

    fun hide() {
        val runHide = Runnable {
            isTempFocusable = false
            searchInput?.let { et ->
                runCatching {
                    val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    imm?.hideSoftInputFromWindow(et.windowToken, 0)
                }
            }
            activeWebView?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.loadUrl("about:blank")
                    wv.destroy()
                }
            }
            activeWebView = null
            val v = popupRoot
            popupRoot = null
            popupLp = null
            activeScrollView = null
            appsGridContainer = null
            searchInput = null
            modeButtons.clear()
            currentKind = DexPopupKind.NONE
            currentQuery = ""
            popupBoundsOnScreen.setEmpty()
            if (v != null) runCatching { wm.removeViewImmediate(v) }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) runHide.run()
        else mainHandler.postAtFrontOfQueue(runHide)
    }

    fun dispose() {
        hide()
        scope.cancel()
    }

    fun setTempFocusable(focusable: Boolean) {
        val root = popupRoot ?: return
        val lp = popupLp ?: return
        if (isTempFocusable == focusable) return
        isTempFocusable = focusable
        if (focusable) {
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        } else {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        }
        runCatching { wm.updateViewLayout(root, lp) }
    }

    fun isPointInsidePopup(screenX: Float, screenY: Float): Boolean {
        if (!isShowing) return false
        return popupBoundsOnScreen.contains(screenX.toInt(), screenY.toInt())
    }

    /**
     * Bắn click từ chuột Bàn di chuột vào đúng View bên trong popup/cửa sổ.
     * Nếu bấm ra ngoài popup (không phải APP_WINDOW) -> tự đóng popup và trả `false`.
     */
    fun hitTestAndClick(screenX: Float, screenY: Float): Boolean {
        if (!isShowing) return false
        val root = popupRoot ?: return false
        if (!popupBoundsOnScreen.contains(screenX.toInt(), screenY.toInt())) {
            if (currentKind != DexPopupKind.APP_WINDOW) {
                hide()
            }
            return false
        }
        val localX = (screenX - popupBoundsOnScreen.left).coerceIn(0f, popupBoundsOnScreen.width().toFloat())
        val localY = (screenY - popupBoundsOnScreen.top).coerceIn(0f, popupBoundsOnScreen.height().toFloat())
        mainHandler.post {
            val hit = findClickableAt(root, localX, localY)
            when {
                hit is EditText -> {
                    setTempFocusable(true)
                    hit.requestFocus()
                    runCatching {
                        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                        imm?.showSoftInput(hit, InputMethodManager.SHOW_IMPLICIT)
                    }
                }
                hit != null && hit !is WebView -> {
                    hit.performClick()
                }
                activeWebView != null -> {
                    val wv = activeWebView ?: return@post
                    val rootLoc = IntArray(2)
                    val wvLoc = IntArray(2)
                    root.getLocationOnScreen(rootLoc)
                    wv.getLocationOnScreen(wvLoc)
                    val wx = (localX - (wvLoc[0] - rootLoc[0])).coerceIn(0f, wv.width.toFloat())
                    val wy = (localY - (wvLoc[1] - rootLoc[1])).coerceIn(0f, wv.height.toFloat())
                    val now = android.os.SystemClock.uptimeMillis()
                    val down = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, wx, wy, 0)
                    val up = android.view.MotionEvent.obtain(now, now + 24L, android.view.MotionEvent.ACTION_UP, wx, wy, 0)
                    wv.dispatchTouchEvent(down)
                    wv.dispatchTouchEvent(up)
                    down.recycle()
                    up.recycle()
                }
            }
        }
        return true
    }

    fun dispatchScroll(screenX: Float, screenY: Float, deltaY: Float): Boolean {
        if (!isShowing) return false
        if (!popupBoundsOnScreen.contains(screenX.toInt(), screenY.toInt())) return false
        val wv = activeWebView
        if (wv != null && wv.visibility == View.VISIBLE) {
            mainHandler.post { wv.scrollBy(0, (-deltaY * 1.6f).toInt()) }
            return true
        }
        val sv = activeScrollView ?: return true
        mainHandler.post {
            sv.smoothScrollBy(0, (-deltaY * 1.8f).toInt())
        }
        return true
    }

    private fun findClickableAt(view: View, xInRoot: Float, yInRoot: Float): View? {
        if (view.visibility != View.VISIBLE) return null
        val root = popupRoot ?: return null
        val rootLoc = IntArray(2)
        val viewLoc = IntArray(2)
        root.getLocationOnScreen(rootLoc)
        view.getLocationOnScreen(viewLoc)
        val relX = (viewLoc[0] - rootLoc[0]).toFloat()
        val relY = (viewLoc[1] - rootLoc[1]).toFloat()
        if (xInRoot < relX || xInRoot > relX + view.width || yInRoot < relY || yInRoot > relY + view.height) {
            return null
        }
        if (view is ViewGroup && view !is WebView) {
            for (i in view.childCount - 1 downTo 0) {
                val childHit = findClickableAt(view.getChildAt(i), xInRoot, yInRoot)
                if (childHit != null) return childHit
            }
        }
        return if ((view.isClickable || view is EditText || view is WebView) && view.isEnabled && view !== root) view else null
    }

    // =========================================================================
    // 1. NGĂN KÉO ỨNG DỤNG & TÌM KIẾM FINDER CHUẨN SAMSUNG GALAXY S24 ULTRA
    // =========================================================================

    private fun showAppsOrSearch(focusSearch: Boolean) {
        hide()
        currentKind = if (focusSearch) DexPopupKind.SEARCH else DexPopupKind.APPS_DRAWER
        currentQuery = ""

        val (screenW, screenH) = displaySizePx()
        val isPortrait = screenH > screenW
        val overscanPct = ExternalDisplayManager.state.value.profile.overscanPercent
        val (padX, padY) = ExternalDisplayManager.computeOverscanInsetsPx(screenW, screenH, overscanPct)
        val widthRatio = if (isPortrait) 0.92f else if (screenW.toFloat() / screenH.coerceAtLeast(1) > 2.0f) 0.54f else 0.68f
        val popupW = ((screenW - padX * 2) * widthRatio).toInt().coerceIn(dp(340), (screenW - padX * 2 - dp(16)).coerceAtLeast(dp(340)))
        val popupH = ((screenH - padY * 2) * if (isPortrait) 0.66f else 0.74f).toInt().coerceIn(dp(320), (screenH - padY * 2 - dp(80)).coerceAtLeast(dp(300)))
        val taskbarGap = dp(68) + padY

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            background = buildGlassPanelBg()
        }

        // Tiêu đề Samsung DeX + 4 nút chế độ cửa sổ + Đóng
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        val titleCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(ctx).apply {
            text = if (focusSearch) "Finder · Tìm kiếm Samsung DeX" else "Tất cả ứng dụng"
            textSize = 15.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        titleCol.addView(TextView(ctx).apply {
            text = "Galaxy S24 Ultra · One UI 9 DeX"
            textSize = 10.5f
            setTextColor(Color.parseColor("#7DD3FC"))
        })
        header.addView(titleCol)

        modeButtons.clear()
        val modes = listOf(
            DexWindowPlacement.FLOATING to "Cửa sổ",
            DexWindowPlacement.LEFT_HALF to if (isPortrait) "Trên" else "Trái",
            DexWindowPlacement.RIGHT_HALF to if (isPortrait) "Dưới" else "Phải",
            DexWindowPlacement.FULLSCREEN to "Toàn màn"
        )
        modes.forEach { (mode, label) ->
            val btn = TextView(ctx).apply {
                text = label
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(11), dp(6), dp(11), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                isClickable = true
                setOnClickListener {
                    onPlacementChanged(mode)
                    refreshModeButtons()
                }
            }
            modeButtons[mode] = btn
            header.addView(btn)
        }
        refreshModeButtons()

        header.addView(TextView(ctx).apply {
            text = "✕"
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = pillBg("#2EFFFFFF", 16)
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginStart = dp(4) }
            isClickable = true
            setOnClickListener { hide() }
        })
        card.addView(header)

        // Lưới ứng dụng cuộn dọc (icon lớn 64dp siêu sắc nét chuẩn One UI 9)
        val gridContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }
        appsGridContainer = gridContainer
        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(gridContainer)
        }
        activeScrollView = scroll
        card.addView(scroll)

        // Thanh Finder Search viên thuốc đáy ngăn kéo (chuẩn S24 Ultra One UI DeX)
        val searchRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(4), dp(12), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#24FFFFFF"))
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.parseColor("#38FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply { topMargin = dp(12) }
        }
        val edit = EditText(ctx).apply {
            hint = "Tìm kiếm ứng dụng trên Samsung DeX..."
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.WHITE)
            textSize = 13f
            background = null
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            setOnClickListener {
                setTempFocusable(true)
                requestFocus()
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    currentQuery = s?.toString().orEmpty()
                    renderAppsGrid()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        searchInput = edit
        searchRow.addView(edit)
        searchRow.addView(TextView(ctx).apply {
            text = "Xóa"
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#7DD3FC"))
            setPadding(dp(10), dp(4), dp(6), dp(4))
            isClickable = true
            setOnClickListener {
                edit.setText("")
                setTempFocusable(false)
            }
        })
        card.addView(searchRow)

        val xPos = ((screenW - popupW) / 2).coerceAtLeast(0)
        val yPos = (screenH - taskbarGap - popupH).coerceAtLeast(dp(14))
        attachPopupWindow(card, popupW, popupH, xPos, yPos, initialFocusable = focusSearch)

        if (focusSearch) {
            mainHandler.postDelayed({
                edit.requestFocus()
                runCatching {
                    val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    imm?.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT)
                }
            }, 80L)
        }

        if (cachedApps.isNotEmpty()) {
            renderAppsGrid()
        }
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val raw = runCatching { appRepository.loadInstalledApps() }.getOrDefault(emptyList())
                DexAppCompatibilityFilter.filterAppsForExternalDex(
                    context = hostContext,
                    apps = raw,
                    externalDisplayId = display.displayId,
                    hiddenPackages = AppRepository.settingsFlow.value.hiddenPackages
                )
            }
            cachedApps = loaded
            if (isShowing && (currentKind == DexPopupKind.APPS_DRAWER || currentKind == DexPopupKind.SEARCH)) {
                renderAppsGrid()
            }
        }
    }

    private fun refreshModeButtons() {
        val active = getPlacement()
        modeButtons.forEach { (mode, tv) ->
            val selected = mode == active
            tv.background = GradientDrawable().apply {
                setColor(Color.parseColor(if (selected) "#2563EB" else "#20FFFFFF"))
                cornerRadius = dp(14).toFloat()
                if (selected) setStroke(dp(1), Color.parseColor("#93C5FD"))
            }
            tv.setTextColor(if (selected) Color.WHITE else Color.parseColor("#CBD5E1"))
        }
    }

    private fun renderAppsGrid() {
        val container = appsGridContainer ?: return
        container.removeAllViews()
        val settings = AppRepository.settingsFlow.value
        val blocked = DexAppCompatibilityFilter.getBlockedPackagesForDisplay(hostContext, display.displayId)
        val q = currentQuery.trim().lowercase()
        val filtered = cachedApps.filter { app ->
            app.packageName !in settings.hiddenPackages &&
                app.packageName !in blocked &&
                !DexAppCompatibilityFilter.isIntrinsicPhoneOnlyPackage(app.packageName) &&
                (q.isBlank() || app.label.lowercase().contains(q) || app.packageName.lowercase().contains(q))
        }
        if (filtered.isEmpty()) {
            container.addView(TextView(ctx).apply {
                text = if (cachedApps.isEmpty()) "Đang tải ứng dụng..." else "Không tìm thấy ứng dụng phù hợp"
                textSize = 13f
                setTextColor(Color.parseColor("#94A3B8"))
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(40), dp(12), dp(40))
            })
            return
        }

        val (screenW, screenH) = displaySizePx()
        val cols = when {
            screenH > screenW -> 3
            screenW.toFloat() / screenH.coerceAtLeast(1) >= 2.0f -> 6
            screenW / density < 780f -> 4
            else -> 5
        }
        filtered.chunked(cols).forEach { rowApps ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            }
            rowApps.forEach { app ->
                val cell = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(6), dp(10), dp(6), dp(10))
                    background = DexGlyphView.pressableBackground(dp(22).toFloat())
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    isClickable = true
                    setOnClickListener {
                        val placement = getPlacement()
                        hide()
                        onLaunchApp(app, placement)
                    }
                }
                val iconWrap = FrameLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(66), dp(66))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#2AFFFFFF"))
                        cornerRadius = dp(20).toFloat()
                        setStroke(dp(1), Color.parseColor("#42FFFFFF"))
                    }
                }
                val icon = ImageView(ctx).apply {
                    app.iconBitmap?.let { setImageBitmap(it) }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
                iconWrap.addView(icon, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))
                val label = TextView(ctx).apply {
                    text = app.label
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(7) }
                }
                cell.addView(iconWrap)
                cell.addView(label)
                row.addView(cell)
            }
            repeat(cols - rowApps.size) {
                row.addView(View(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                })
            }
            container.addView(row)
        }
    }

    // =========================================================================
    // 2. BẢNG CÀI ĐẶT NHANH CHUẨN SAMSUNG GALAXY S24 ULTRA (ONE UI 9 QUICK PANEL)
    // =========================================================================

    private fun showQuickPanel() {
        hide()
        currentKind = DexPopupKind.QUICK_PANEL
        val (screenW, screenH) = displaySizePx()
        val extSnap = ExternalDisplayManager.state.value
        val profile = extSnap.profile
        val telemetry = extSnap.activeDisplay
        val watchdog = extSnap.watchdog
        val (padX, padY) = ExternalDisplayManager.computeOverscanInsetsPx(screenW, screenH, profile.overscanPercent)
        val popupW = dp(400).coerceAtMost((screenW - padX * 2 - dp(16)).coerceAtLeast(dp(320)))
        val popupH = dp(560).coerceAtMost((screenH - padY * 2 - dp(84)).coerceAtLeast(dp(340)))
        val taskbarGap = dp(68) + padY

        val st = QuickActionsController.stateFlow.value
        val peripherals = DexPeripheralManager.state.value
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = buildGlassPanelBg()
        }

        // Header S24 Ultra: Màn hình kết nối + Pin viên thuốc + Nút đóng
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        }
        val hdrText = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        hdrText.addView(TextView(ctx).apply {
            text = "Bảng điều khiển Samsung DeX"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        hdrText.addView(TextView(ctx).apply {
            text = "${telemetry.statusBadgeText()} · Pin ${st.batteryPercent}%"
            textSize = 11f
            setTextColor(Color.parseColor("#7DD3FC"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        header.addView(hdrText)
        header.addView(TextView(ctx).apply {
            text = "✕"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = pillBg("#2CFFFFFF", 16)
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
            isClickable = true
            setOnClickListener { hide() }
        })
        card.addView(header)

        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        // Banner Watchdog 15s khi vừa áp wm size / wm density
        if (watchdog.active) {
            val wdBox = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = pillBg("#402563EB", 18)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
            }
            wdBox.addView(TextView(ctx).apply {
                text = "Đã áp ${watchdog.summaryText} · Tự hoàn tác sau ${watchdog.secondsRemaining}s"
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#E0F2FE"))
            })
            val wdBtns = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8)
                }
            }
            wdBtns.addView(TextView(ctx).apply {
                text = "✓ Giữ cấu hình"
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = pillBg("#16A34A", 14)
                layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(8) }
                isClickable = true
                setOnClickListener {
                    ExternalDisplayManager.confirmKeepGeometry()
                    showQuickPanel()
                }
            })
            wdBtns.addView(TextView(ctx).apply {
                text = "↺ Hoàn tác"
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = pillBg("#DC2626", 14)
                layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f)
                isClickable = true
                setOnClickListener {
                    ExternalDisplayManager.revertGeometryImmediately("quick_panel_revert")
                    showQuickPanel()
                }
            })
            wdBox.addView(wdBtns)
            body.addView(wdBox)
        }

        // HÀNG 1 CHUẨN S24 ULTRA: 2 thẻ viên thuốc lớn Wi-Fi & Bluetooth
        val heroRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        }
        fun makeS24HeroPill(glyph: String, title: String, subtitle: String, active: Boolean, marginEndDp: Int, onClick: () -> Unit): LinearLayout {
            val pill = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(if (active) "#363B82F6" else "#22FFFFFF"))
                    cornerRadius = dp(24).toFloat()
                    setStroke(dp(1), Color.parseColor(if (active) "#7060A5FA" else "#24FFFFFF"))
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (marginEndDp > 0) marginEnd = dp(marginEndDp)
                }
                isClickable = true
                setOnClickListener {
                    onClick()
                    mainHandler.postDelayed({ if (currentKind == DexPopupKind.QUICK_PANEL) showQuickPanel() }, 240L)
                }
            }
            pill.addView(TextView(ctx).apply {
                text = glyph
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setTextColor(if (active) Color.parseColor("#0B1120") else Color.WHITE)
                background = pillBg(if (active) "#F8FAFC" else "#38FFFFFF", 19)
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(10) }
            })
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(ctx).apply {
                text = title
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                maxLines = 1
            })
            col.addView(TextView(ctx).apply {
                text = subtitle
                textSize = 10.5f
                setTextColor(Color.parseColor(if (active) "#BAE6FD" else "#94A3B8"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            pill.addView(col)
            return pill
        }
        heroRow.addView(
            makeS24HeroPill(
                glyph = "◔",
                title = "Wi-Fi",
                subtitle = if (st.wifiConnected) "Đã kết nối" else "Đang tắt",
                active = st.wifiConnected,
                marginEndDp = 8
            ) { quickActions.toggleWifiDirect(onRefreshed = {}) }
        )
        val btSub = when {
            peripherals.hasAnyExternalInput -> peripherals.shortSummaryVi()
            st.bluetoothEnabled -> "Đang bật"
            else -> "Đang tắt"
        }
        heroRow.addView(
            makeS24HeroPill(
                glyph = "ᛒ",
                title = "Bluetooth",
                subtitle = btSub,
                active = st.bluetoothEnabled,
                marginEndDp = 0
            ) { quickActions.toggleBluetoothDirect(onRefreshed = {}) }
        )
        body.addView(heroRow)

        // HÀNG 2 CHUẨN S24 ULTRA: Thẻ bo tròn chứa 8 nút tròn (2 hàng × 4 cột)
        val circleCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(12), dp(10), dp(10))
            background = pillBg("#1CFFFFFF", 24)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        }
        val circleToggles = listOf(
            S24CircleToggle("🔊", "Âm thanh", st.ringerMode != AudioManager.RINGER_MODE_SILENT) { quickActions.cycleSoundMode() },
            S24CircleToggle("⊘", "K.làm phiền", st.dndEnabled) { quickActions.toggleDnd() },
            S24CircleToggle("⌨", "Phím ảo", FlipControlAccessibilityService.isFloatingKeyboardActive) {
                hide()
                FlipControlAccessibilityService.toggleFloatingKeyboard(display.displayId)
            },
            S24CircleToggle("⊞", "Chụp màn", false) {
                hide()
                mainHandler.postDelayed({ FlipControlAccessibilityService.performTakeScreenshot() }, 160L)
            },
            S24CircleToggle("DeX+", "DeX Gốc", WirelessAdbEngine.isConnected()) {
                hide()
                WirelessAdbEngine.launchNativeSamsungDexLauncherAsync(display.displayId) { _, msg ->
                    android.widget.Toast.makeText(hostContext, msg, android.widget.Toast.LENGTH_LONG).show()
                }
            },
            S24CircleToggle("ADB", if (WirelessAdbEngine.isConnected()) "ADB ✓" else "Gỡ lỗi Wi-Fi", WirelessAdbEngine.isConnected()) {
                hide()
                WirelessAdbEngine.openDeveloperWirelessDebugging(hostContext)
            },
            S24CircleToggle("↺", "Reset màn", false) {
                ExternalDisplayManager.saveProfileForActiveDisplay(hostContext) {
                    PerDisplayDexProfile(displayKey = it.displayKey)
                }
                ExternalDisplayManager.revertGeometryImmediately("quick_panel_reset")
                onOverscanChanged(0)
            },
            S24CircleToggle("DeX", "Thoát DeX", true) {
                hide()
                onExitDesktop()
            }
        )
        circleToggles.chunked(4).forEachIndexed { idx, rowItems ->
            val r = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) topMargin = dp(10)
                }
            }
            rowItems.forEach { item ->
                val col = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    isClickable = true
                    setOnClickListener {
                        item.onTap()
                        mainHandler.postDelayed({ if (currentKind == DexPopupKind.QUICK_PANEL) showQuickPanel() }, 240L)
                    }
                }
                col.addView(TextView(ctx).apply {
                    text = item.glyph
                    textSize = if (item.glyph.length > 2) 10.5f else 14f
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setTextColor(if (item.active) Color.parseColor("#0B1120") else Color.WHITE)
                    background = pillBg(if (item.active) "#F8FAFC" else "#2EFFFFFF", 22)
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                })
                col.addView(TextView(ctx).apply {
                    text = item.label
                    textSize = 10f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#E2E8F0"))
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(5)
                    }
                })
                r.addView(col)
            }
            circleCard.addView(r)
        }
        body.addView(circleCard)

        // HÀNG 3: Thanh trượt Âm lượng, DPI & Lề Tivi trong thẻ kính S24 Ultra
        val slidersCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = pillBg("#1CFFFFFF", 22)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        }

        // Âm lượng
        val volRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36))
        }
        volRow.addView(TextView(ctx).apply {
            text = "🔊 Âm lượng"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(dp(86), LinearLayout.LayoutParams.WRAP_CONTENT)
        })
        volRow.addView(SeekBar(ctx).apply {
            max = 100
            progress = (st.mediaVolumeFraction * 100f).toInt().coerceIn(0, 100)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) quickActions.setMediaVolumeFraction(p / 100f)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })
        slidersCard.addView(volRow)

        // DPI
        val activeDpi = if (profile.customDpi in 120..440) profile.customDpi else telemetry.recommendedAutoDpi
        val dpiLabel = TextView(ctx).apply {
            text = if (profile.customDpi == 0) "DPI Auto ($activeDpi)" else "DPI $activeDpi"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(dp(86), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val dpiRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36))
            addView(dpiLabel)
            addView(SeekBar(ctx).apply {
                max = 26
                progress = ((activeDpi - 140) / 10).coerceIn(0, 26)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) dpiLabel.text = "DPI ${140 + p * 10}"
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {
                        val chosen = 140 + (sb?.progress ?: 4) * 10
                        val saved = ExternalDisplayManager.saveProfileForActiveDisplay(hostContext) { it.copy(customDpi = chosen) }
                        ExternalDisplayManager.applyProfileWithWatchdogAsync(hostContext, saved) { _, msg ->
                            android.widget.Toast.makeText(hostContext, msg, android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                })
            })
        }
        slidersCard.addView(dpiRow)

        // Lề Tivi (TV Overscan 0% - 8%)
        val ovLabel = TextView(ctx).apply {
            text = "Lề Tivi ${profile.overscanPercent}%"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(dp(86), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val ovRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36))
            addView(ovLabel)
            addView(SeekBar(ctx).apply {
                max = 8
                progress = profile.overscanPercent.coerceIn(0, 8)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) {
                            ovLabel.text = "Lề Tivi $p%"
                            ExternalDisplayManager.saveProfileForActiveDisplay(hostContext) { it.copy(overscanPercent = p) }
                            onOverscanChanged(p)
                        }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            })
        }
        slidersCard.addView(ovRow)
        body.addView(slidersCard)

        // HÀNG 4: Tỉ lệ khung hình & Độ phân giải (Tự hoàn tác 15s)
        fun chipRow(title: String, items: List<Triple<String, Boolean, () -> Unit>>) {
            body.addView(TextView(ctx).apply {
                text = title
                textSize = 10.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(dp(4), dp(2), 0, dp(5))
            })
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            }
            items.forEach { (label, active, onTap) ->
                row.addView(TextView(ctx).apply {
                    text = label
                    textSize = 10.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = pillBg(if (active) "#2563EB" else "#22FFFFFF", 13)
                    layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply { setMargins(dp(2), 0, dp(2), 0) }
                    isClickable = true
                    setOnClickListener {
                        onTap()
                        mainHandler.postDelayed({ if (currentKind == DexPopupKind.QUICK_PANEL) showQuickPanel() }, 240L)
                    }
                })
            }
            body.addView(row)
        }

        chipRow("Tỉ lệ khung hình", DexAspectPreset.entries.map { preset ->
            Triple(preset.labelVi, profile.aspectPreset == preset) {
                val saved = ExternalDisplayManager.saveProfileForActiveDisplay(hostContext) {
                    it.copy(aspectPreset = preset)
                }
                ExternalDisplayManager.applyProfileWithWatchdogAsync(hostContext, saved) { _, msg ->
                    android.widget.Toast.makeText(hostContext, msg, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        })

        chipRow("Độ phân giải (Auto-DPI: ${telemetry.recommendedAutoDpi})", DexResolutionOption.entries.map { resOpt ->
            Triple(resOpt.labelVi, profile.resolutionOption == resOpt) {
                val saved = ExternalDisplayManager.saveProfileForActiveDisplay(hostContext) {
                    it.copy(resolutionOption = resOpt)
                }
                ExternalDisplayManager.applyProfileWithWatchdogAsync(hostContext, saved) { _, msg ->
                    android.widget.Toast.makeText(hostContext, msg, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        })

        val scroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(body)
        }
        activeScrollView = scroll
        card.addView(scroll)

        val xPos = (screenW - padX - popupW - dp(12)).coerceAtLeast(padX)
        val yPos = (screenH - taskbarGap - popupH).coerceAtLeast(padY + dp(8))
        attachPopupWindow(card, popupW, popupH, xPos, yPos, initialFocusable = false)
    }

    // =========================================================================
    // 3. TRUNG TÂM THÔNG BÁO CHUẨN SAMSUNG GALAXY S24 ULTRA
    // =========================================================================

    private fun showNotifications() {
        hide()
        currentKind = DexPopupKind.NOTIFICATIONS
        val (screenW, screenH) = displaySizePx()
        val popupW = dp(380).coerceAtMost(screenW - dp(24))
        val popupH = dp(420).coerceAtMost(screenH - dp(92))
        val taskbarGap = dp(68)

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = buildGlassPanelBg()
        }
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        }
        header.addView(TextView(ctx).apply {
            text = "Thông báo Samsung DeX"
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(ctx).apply {
            text = "✕"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = pillBg("#2CFFFFFF", 16)
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
            isClickable = true
            setOnClickListener { hide() }
        })
        card.addView(header)

        val listCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val items = runCatching { PixdeskNotificationListenerService.notifications.value }.getOrDefault(emptyList())
        if (items.isEmpty()) {
            listCol.addView(TextView(ctx).apply {
                text = "Không có thông báo mới"
                textSize = 12.5f
                setTextColor(Color.parseColor("#94A3B8"))
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(48), dp(12), dp(48))
            })
        } else {
            items.take(12).forEach { n ->
                val itemCard = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = pillBg("#22FFFFFF", 16)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(8)
                    }
                    isClickable = true
                    setOnClickListener {
                        val app = cachedApps.firstOrNull { it.packageName == n.packageName }
                        hide()
                        if (app != null) onLaunchApp(app, getPlacement())
                    }
                }
                itemCard.addView(TextView(ctx).apply {
                    text = "${n.appName} · ${n.title}".trim()
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                if (n.text.isNotBlank()) {
                    itemCard.addView(TextView(ctx).apply {
                        text = n.text
                        textSize = 11.5f
                        setTextColor(Color.parseColor("#CBD5E1"))
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }
                listCol.addView(itemCard)
            }
        }

        val scroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(listCol)
        }
        activeScrollView = scroll
        card.addView(scroll)

        val xPos = (screenW - popupW - dp(12)).coerceAtLeast(0)
        val yPos = (screenH - taskbarGap - popupH).coerceAtLeast(dp(14))
        attachPopupWindow(card, popupW, popupH, xPos, yPos, initialFocusable = false)
    }

    // =========================================================================
    // 4. CỬA SỔ ỨNG DỤNG PC TÍCH HỢP NGAY TRÊN MÀN HÌNH RỜI (KHÔNG MỞ VỀ ĐIỆN THOẠI!)
    // =========================================================================

    @Suppress("SetJavaScriptEnabled")
    private fun showWebWindow(url: String, title: String, app: AppItem?) {
        hide()
        currentKind = DexPopupKind.APP_WINDOW
        val (screenW, screenH) = displaySizePx()
        val overscanPct = ExternalDisplayManager.state.value.profile.overscanPercent
        val (padX, padY) = ExternalDisplayManager.computeOverscanInsetsPx(screenW, screenH, overscanPct)
        val taskbarGap = dp(66) + padY
        val placement = getPlacement()
        val availW = (screenW - padX * 2 - dp(16)).coerceAtLeast(dp(360))
        val availH = (screenH - taskbarGap - padY - dp(14)).coerceAtLeast(dp(280))

        val (winW, winH, xPos, yPos) = when (placement) {
            DexWindowPlacement.LEFT_HALF -> Quad(availW / 2 - dp(4), availH, padX + dp(8), padY + dp(8))
            DexWindowPlacement.RIGHT_HALF -> Quad(availW / 2 - dp(4), availH, padX + dp(8) + availW / 2 + dp(4), padY + dp(8))
            DexWindowPlacement.FULLSCREEN -> Quad(availW, availH, padX + dp(8), padY + dp(8))
            DexWindowPlacement.FLOATING -> {
                val w = (availW * 0.84f).toInt().coerceAtLeast(dp(420))
                val h = (availH * 0.88f).toInt().coerceAtLeast(dp(320))
                Quad(w, h, (screenW - w) / 2, padY + dp(18))
            }
        }

        val frame = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FA0D1322"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#667DD3FC"))
            }
        }

        val titleBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(10), dp(6))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#FF162036"), Color.parseColor("#FF0F172A"))
            ).apply {
                cornerRadii = floatArrayOf(dp(18).toFloat(), dp(18).toFloat(), dp(18).toFloat(), dp(18).toFloat(), 0f, 0f, 0f, 0f)
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44))
        }

        if (app?.iconBitmap != null) {
            titleBar.addView(ImageView(ctx).apply {
                setImageBitmap(app.iconBitmap)
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(8) }
            })
        }

        titleBar.addView(TextView(ctx).apply {
            text = title
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(10)
            }
        })

        fun barBtn(glyph: String, bgHex: String = "#26FFFFFF", onTap: () -> Unit): TextView = TextView(ctx).apply {
            text = glyph
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = pillBg(bgHex, 10)
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(28)).apply { marginEnd = dp(6) }
            isClickable = true
            setOnClickListener { onTap() }
        }

        val wv = runCatching {
            val themed = ContextThemeWrapper(ctx, android.R.style.Theme_Material_NoActionBar)
            WebView(themed)
        }.getOrElse {
            runCatching { WebView(hostContext.applicationContext) }.getOrNull()
        }

        titleBar.addView(barBtn("←") { if (wv?.canGoBack() == true) wv.goBack() })
        titleBar.addView(barBtn("→") { if (wv?.canGoForward() == true) wv.goForward() })
        titleBar.addView(barBtn("↻") { wv?.reload() })

        val urlBarView = TextView(ctx).apply {
            text = url
            textSize = 11f
            setTextColor(Color.parseColor("#CBD5E1"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(12), dp(5), dp(12), dp(5))
            background = pillBg("#1CFFFFFF", 14)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
                marginEnd = dp(8)
            }
            isClickable = true
            setOnClickListener { wv?.loadUrl("https://www.google.com/?hl=vi") }
        }
        titleBar.addView(urlBarView)
        titleBar.addView(barBtn("✕", "#CCDC2626") { hide() })
        frame.addView(titleBar)

        if (wv != null) {
            wv.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
                setBackgroundColor(Color.WHITE)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.mediaPlaybackRequiresUserGesture = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                settings.userAgentString =
                    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val u = request?.url?.toString().orEmpty()
                        if (u.startsWith("http://") || u.startsWith("https://")) {
                            mainHandler.post { urlBarView.text = u }
                            return false
                        }
                        return true
                    }
                    override fun onPageFinished(view: WebView?, pageUrl: String?) {
                        super.onPageFinished(view, pageUrl)
                        if (!pageUrl.isNullOrBlank() && pageUrl != "about:blank") {
                            mainHandler.post { urlBarView.text = pageUrl }
                        }
                    }
                }
                loadUrl(url)
            }
            activeWebView = wv
            frame.addView(wv)
        }

        attachPopupWindow(frame, winW, winH, xPos, yPos, initialFocusable = true)
    }

    private fun showBlockedAppCardWindow(app: AppItem, blockReason: String?) {
        hide()
        currentKind = DexPopupKind.APP_WINDOW
        val (screenW, screenH) = displaySizePx()
        val popupW = dp(520).coerceAtMost(screenW - dp(32))
        val popupH = dp(310).coerceAtMost(screenH - dp(100))
        val xPos = ((screenW - popupW) / 2).coerceAtLeast(0)
        val yPos = ((screenH - dp(68) - popupH) / 2).coerceAtLeast(dp(20))

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(20), dp(24), dp(20))
            background = buildGlassPanelBg()
        }
        val topRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        }
        if (app.iconBitmap != null) {
            topRow.addView(ImageView(ctx).apply {
                setImageBitmap(app.iconBitmap)
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(12) }
            })
        }
        topRow.addView(TextView(ctx).apply {
            text = "${app.label} · Samsung DeX"
            textSize = 15.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        topRow.addView(TextView(ctx).apply {
            text = "✕"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = pillBg("#2CFFFFFF", 16)
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
            isClickable = true
            setOnClickListener { hide() }
        })
        card.addView(topRow)

        val adbStatus = if (WirelessAdbEngine.isConnected()) "Đã kết nối" else "Chưa ghép nối"
        card.addView(TextView(ctx).apply {
            text = buildString {
                append("Pixdesk đã giữ '${app.label}' KHÔNG phản chiếu hay mở trên màn hình điện thoại.\n\n")
                append("• Trạng thái Gỡ lỗi Wi-Fi (ADB): $adbStatus · Màn rời #${display.displayId}\n")
                append("• Ứng dụng này đã được tự động ẩn khỏi danh sách DeX cho tới khi kết nối Gỡ lỗi Wi-Fi.")
                if (!blockReason.isNullOrBlank()) append("\n$blockReason")
            }
            textSize = 12.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            setLineSpacing(dp(4).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        })

        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            }
        }
        fun btn(label: String, bgHex: String, onTap: () -> Unit): TextView = TextView(ctx).apply {
            text = label
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = pillBg(bgHex, 14)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(4), 0, dp(4), 0)
            }
            isClickable = true
            setOnClickListener { onTap() }
        }
        btnRow.addView(btn("🌐 Trình duyệt DeX", "#2563EB") {
            showWebWindow("https://www.google.com/search?q=${android.net.Uri.encode(app.label)}", "${app.label} · Web DeX", app)
        })
        btnRow.addView(btn("↺ Thử lại màn rời", "#0EA5E9") {
            hide()
            onLaunchApp(app, getPlacement())
        })
        btnRow.addView(btn("Đóng", "#334155") { hide() })
        card.addView(btnRow)

        attachPopupWindow(card, popupW, popupH, xPos, yPos, initialFocusable = false)
    }

    private fun resolveWebAppUrlForPackage(app: AppItem): String? {
        val p = app.packageName.lowercase()
        val l = app.label.lowercase()
        return when {
            p.contains("chrome") || p.contains("sbrowser") || p.contains("browser") || p.contains("firefox") ||
                p.contains("opera") || p.contains("edge") || p.contains("coccoc") || p == "com.google.android.googlequicksearchbox" ->
                "https://www.google.com/?hl=vi"
            p == "com.android.vending" || l.contains("ch play") || l.contains("play store") ->
                "https://play.google.com/store/apps?hl=vi"
            p.contains("youtube") -> "https://www.youtube.com"
            p.contains("facebook.katana") || p.contains("facebook.lite") -> "https://www.facebook.com"
            p.contains("facebook.orca") -> "https://www.messenger.com"
            p.contains("tiktok") || p.contains("musically") -> "https://www.tiktok.com"
            p.contains("zalo") -> "https://chat.zalo.me"
            p.contains("maps") -> "https://www.google.com/maps?hl=vi"
            p.contains("gm") && p.contains("google") -> "https://mail.google.com"
            p.contains("docs") && p.contains("google") -> "https://docs.google.com"
            p.contains("sheets") && p.contains("google") -> "https://sheets.google.com"
            p.contains("slides") && p.contains("google") -> "https://slides.google.com"
            p.contains("drive") -> "https://drive.google.com"
            p.contains("photos") && p.contains("google") -> "https://photos.google.com"
            p.contains("calendar") -> "https://calendar.google.com"
            p.contains("keep") -> "https://keep.google.com"
            p.contains("translate") -> "https://translate.google.com/?sl=auto&tl=vi"
            p.contains("openai") || l.contains("chatgpt") -> "https://chatgpt.com"
            p.contains("bard") || l.contains("gemini") -> "https://gemini.google.com"
            p.contains("anthropic") || l.contains("claude") -> "https://claude.ai"
            p.contains("perplexity") -> "https://www.perplexity.ai"
            p.contains("canva") -> "https://www.canva.com"
            p.contains("notion") -> "https://www.notion.so"
            p.contains("instagram") -> "https://www.instagram.com"
            p.contains("barcelona") || l.contains("threads") -> "https://www.threads.net"
            p.contains("telegram") -> "https://web.telegram.org"
            p.contains("whatsapp") -> "https://web.whatsapp.com"
            p.contains("discord") -> "https://discord.com/app"
            p.contains("shopee") -> "https://shopee.vn"
            p.contains("lazada") -> "https://www.lazada.vn"
            p.contains("tiki") -> "https://tiki.vn"
            p.contains("chotot") || l.contains("chợ tốt") -> "https://www.chotot.com"
            p.contains("netflix") -> "https://www.netflix.com"
            p.contains("fptplay") || l.contains("fpt play") -> "https://fptplay.vn"
            p.contains("vieon") -> "https://vieon.vn"
            p.contains("tv360") -> "https://tv360.vn"
            p.contains("vtvgo") -> "https://vtvgo.vn"
            p.contains("spotify") -> "https://open.spotify.com"
            p.contains("zing") && p.contains("mp3") -> "https://zingmp3.vn"
            p.contains("nhaccuatui") -> "https://www.nhaccuatui.com"
            p.contains("office") || p.contains("word") || p.contains("excel") -> "https://www.office.com"
            p.contains("teams") -> "https://teams.microsoft.com"
            p.contains("zoom") -> "https://app.zoom.us/wc"
            p.contains("meet") -> "https://meet.google.com"
            p.contains("github") -> "https://github.com"
            p.contains("twitter") -> "https://x.com"
            p.contains("reddit") -> "https://www.reddit.com"
            p.contains("wikipedia") -> "https://vi.wikipedia.org"
            p.contains("vnexpress") -> "https://vnexpress.net"
            p.contains("tuoitre") -> "https://tuoitre.vn"
            p.contains("thanhnien") -> "https://thanhnien.vn"
            p.contains("dantri") -> "https://dantri.com.vn"
            p.contains("baomoi") -> "https://baomoi.com"
            else -> null
        }
    }

    private data class Quad(val a: Int, val b: Int, val c: Int, val d: Int)
    private data class S24CircleToggle(val glyph: String, val label: String, val active: Boolean, val onTap: () -> Unit)

    private fun attachPopupWindow(
        content: View,
        widthPx: Int,
        heightPx: Int,
        xPos: Int,
        yPos: Int,
        initialFocusable: Boolean
    ) {
        val thermal = SnapdragonThermalRamGovernor.state.value
        val blurAllowed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !thermal.reducedEffects &&
            thermal.blurRadiusPx > 0 &&
            runCatching { wm.isCrossWindowBlurEnabled }.getOrDefault(false)

        val wrapper = FrameLayout(ctx).apply {
            addView(content, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }

        var flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        if (!initialFocusable) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        if (blurAllowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
        }

        val lp = WindowManager.LayoutParams(
            widthPx,
            heightPx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = xPos
            y = yPos
            windowAnimations = 0
            setTitle("PixdeskDexPopup")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                blurBehindRadius = if (blurAllowed) thermal.blurRadiusPx else 0
            }
        }

        runCatching {
            wm.addView(wrapper, lp)
            popupRoot = wrapper
            popupLp = lp
            isTempFocusable = initialFocusable
            popupBoundsOnScreen.set(xPos, yPos, xPos + widthPx, yPos + heightPx)
            onEnsureCursorOnTop()
        }
    }

    private fun buildGlassPanelBg(): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(Color.parseColor("#EC0D162A"), Color.parseColor("#F5070C18"))
    ).apply {
        cornerRadius = dp(28).toFloat()
        setStroke(dp(1), Color.parseColor("#58FFFFFF"))
    }

    private fun pillBg(hex: String, radiusDp: Int): GradientDrawable = GradientDrawable().apply {
        setColor(Color.parseColor(hex))
        cornerRadius = dp(radiusDp).toFloat()
    }
}
