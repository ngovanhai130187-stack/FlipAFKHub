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
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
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
    NOTIFICATIONS
}

/**
 * Popup nổi gọn nhẹ cho màn hình ngoài One UI 9 DeX (App Drawer, Tìm kiếm, Cài đặt nhanh, Thông báo):
 * - Gắn qua `createDisplayContext(externalDisplay).createWindowContext(TYPE_APPLICATION_OVERLAY)` với cờ
 *   `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL` (KHÔNG phủ kín màn hình, KHÔNG che khuất các cửa sổ app bên thứ 3!).
 * - Chỉ bật focus tạm khi người dùng bấm vào ô "Tìm kiếm ứng dụng" để gõ phím, tự trả về `FLAG_NOT_FOCUSABLE` khi đóng.
 * - Có đủ 4 nút chế độ cửa sổ (`Toàn màn` · `Cửa sổ` · `Trái` · `Phải`) đồng bộ trực tiếp với launcher.
 * - Hỗ trợ hit-test click và cuộn trực tiếp từ Bàn di chuột trên điện thoại (hoạt động 100% không cần ADB).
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

    fun hide() {
        val runHide = Runnable {
            isTempFocusable = false
            searchInput?.let { et ->
                runCatching {
                    val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    imm?.hideSoftInputFromWindow(et.windowToken, 0)
                }
            }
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
     * Bắn click từ chuột Bàn di chuột vào đúng View bên trong popup.
     * Nếu bấm ra ngoài popup -> tự đóng popup và trả `false` để người dùng điều khiển app bên dưới ngay!
     */
    fun hitTestAndClick(screenX: Float, screenY: Float): Boolean {
        if (!isShowing) return false
        val root = popupRoot ?: return false
        if (!popupBoundsOnScreen.contains(screenX.toInt(), screenY.toInt())) {
            hide()
            return false
        }
        val localX = (screenX - popupBoundsOnScreen.left).coerceIn(0f, popupBoundsOnScreen.width().toFloat())
        val localY = (screenY - popupBoundsOnScreen.top).coerceIn(0f, popupBoundsOnScreen.height().toFloat())
        mainHandler.post {
            val hit = findClickableAt(root, localX, localY)
            if (hit is EditText) {
                setTempFocusable(true)
                hit.requestFocus()
                runCatching {
                    val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    imm?.showSoftInput(hit, InputMethodManager.SHOW_IMPLICIT)
                }
            } else {
                hit?.performClick()
            }
        }
        return true
    }

    fun dispatchScroll(screenX: Float, screenY: Float, deltaY: Float): Boolean {
        if (!isShowing) return false
        if (!popupBoundsOnScreen.contains(screenX.toInt(), screenY.toInt())) return false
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
        if (view is ViewGroup) {
            for (i in view.childCount - 1 downTo 0) {
                val childHit = findClickableAt(view.getChildAt(i), xInRoot, yInRoot)
                if (childHit != null) return childHit
            }
        }
        return if ((view.isClickable || view is EditText) && view.isEnabled && view !== root) view else null
    }

    private fun showAppsOrSearch(focusSearch: Boolean) {
        hide()
        currentKind = if (focusSearch) DexPopupKind.SEARCH else DexPopupKind.APPS_DRAWER
        currentQuery = ""

        val (screenW, screenH) = displaySizePx()
        val isPortrait = screenH > screenW
        val overscanPct = ExternalDisplayManager.state.value.profile.overscanPercent
        val (padX, padY) = ExternalDisplayManager.computeOverscanInsetsPx(screenW, screenH, overscanPct)
        val widthRatio = if (isPortrait) 0.90f else if (screenW.toFloat() / screenH.coerceAtLeast(1) > 2.0f) 0.50f else 0.64f
        val popupW = ((screenW - padX * 2) * widthRatio).toInt().coerceIn(dp(300), (screenW - padX * 2 - dp(16)).coerceAtLeast(dp(300)))
        val popupH = ((screenH - padY * 2) * if (isPortrait) 0.64f else 0.72f).toInt().coerceIn(dp(300), (screenH - padY * 2 - dp(76)).coerceAtLeast(dp(280)))
        val taskbarGap = dp(58) + padY

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = buildGlassPanelBg()
        }

        // 1. Tiêu đề + 4 nút chế độ cửa sổ (Toàn màn · Cửa sổ · Trái · Phải) + Nút đóng
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        header.addView(TextView(ctx).apply {
            text = if (focusSearch) "Tìm kiếm ứng dụng DeX" else "Ứng dụng One UI 9 DeX"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })

        modeButtons.clear()
        val modes = listOf(
            DexWindowPlacement.FULLSCREEN to "Toàn màn",
            DexWindowPlacement.FLOATING to "Cửa sổ",
            DexWindowPlacement.LEFT_HALF to if (isPortrait) "Trên" else "Trái",
            DexWindowPlacement.RIGHT_HALF to if (isPortrait) "Dưới" else "Phải"
        )
        modes.forEach { (mode, label) ->
            val btn = TextView(ctx).apply {
                text = label
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(5) }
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
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = pillBg("#33FFFFFF", 14)
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginStart = dp(4) }
            isClickable = true
            setOnClickListener { hide() }
        })
        card.addView(header)

        // 2. Lưới ứng dụng cuộn dọc (mở bằng 1 chạm / 1 click chuột trái!)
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

        // 3. Thanh tìm kiếm ứng dụng ở đáy (chỉ bật focus tạm khi người dùng bấm vào gõ!)
        val searchRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(4), dp(10), dp(4))
            background = pillBg("#26FFFFFF", 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            ).apply { topMargin = dp(10) }
        }
        val edit = EditText(ctx).apply {
            hint = "Tìm kiếm ứng dụng..."
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.WHITE)
            textSize = 12.5f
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
            textSize = 11f
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(dp(8), dp(4), dp(4), dp(4))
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
                runCatching { appRepository.loadInstalledApps() }.getOrDefault(emptyList())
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
            tv.background = pillBg(if (selected) "#2563EB" else "#24FFFFFF", 12)
            tv.setTextColor(if (selected) Color.WHITE else Color.parseColor("#CBD5E1"))
        }
    }

    private fun renderAppsGrid() {
        val container = appsGridContainer ?: return
        container.removeAllViews()
        val settings = AppRepository.settingsFlow.value
        val q = currentQuery.trim().lowercase()
        val filtered = cachedApps.filter { app ->
            app.packageName !in settings.hiddenPackages &&
                (q.isBlank() || app.label.lowercase().contains(q) || app.packageName.lowercase().contains(q))
        }
        if (filtered.isEmpty()) {
            container.addView(TextView(ctx).apply {
                text = if (cachedApps.isEmpty()) "Đang tải danh sách ứng dụng..." else "Không tìm thấy ứng dụng phù hợp"
                textSize = 12.5f
                setTextColor(Color.parseColor("#94A3B8"))
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(36), dp(12), dp(36))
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
                    background = DexGlyphView.pressableBackground(dp(20).toFloat())
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    isClickable = true
                    setOnClickListener {
                        val placement = getPlacement()
                        hide()
                        onLaunchApp(app, placement)
                    }
                }
                val iconWrap = FrameLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#2EFFFFFF"))
                        cornerRadius = dp(18).toFloat()
                        setStroke(dp(1), Color.parseColor("#3DFFFFFF"))
                    }
                }
                val icon = ImageView(ctx).apply {
                    app.iconBitmap?.let { setImageBitmap(it) }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
                iconWrap.addView(icon, FrameLayout.LayoutParams(dp(54), dp(54), Gravity.CENTER))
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

    private fun showQuickPanel() {
        hide()
        currentKind = DexPopupKind.QUICK_PANEL
        val (screenW, screenH) = displaySizePx()
        val extSnap = ExternalDisplayManager.state.value
        val profile = extSnap.profile
        val telemetry = extSnap.activeDisplay
        val watchdog = extSnap.watchdog
        val (padX, padY) = ExternalDisplayManager.computeOverscanInsetsPx(screenW, screenH, profile.overscanPercent)
        val popupW = dp(410).coerceAtMost((screenW - padX * 2 - dp(16)).coerceAtLeast(dp(300)))
        val popupH = dp(540).coerceAtMost((screenH - padY * 2 - dp(76)).coerceAtLeast(dp(320)))
        val taskbarGap = dp(58) + padY

        val st = QuickActionsController.stateFlow.value
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = buildGlassPanelBg()
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        }
        header.addView(TextView(ctx).apply {
            text = "${telemetry.statusBadgeText()} · Pin ${st.batteryPercent}%"
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(ctx).apply {
            text = "✕"
            textSize = 12f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = pillBg("#33FFFFFF", 12)
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            isClickable = true
            setOnClickListener { hide() }
        })
        card.addView(header)

        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        // Banner Watchdog 15s khi vừa áp wm size / wm density
        if (watchdog.active) {
            val wdBox = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = pillBg("#3D2563EB", 14)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            }
            wdBox.addView(TextView(ctx).apply {
                text = "Đã áp ${watchdog.summaryText} — Tự hoàn tác sau ${watchdog.secondsRemaining}s"
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#BAE6FD"))
            })
            val wdBtns = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(6)
                }
            }
            wdBtns.addView(TextView(ctx).apply {
                text = "✓ Giữ cấu hình"
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = pillBg("#16A34A", 12)
                layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(6) }
                isClickable = true
                setOnClickListener {
                    ExternalDisplayManager.confirmKeepGeometry()
                    showQuickPanel()
                }
            })
            wdBtns.addView(TextView(ctx).apply {
                text = "↺ Hoàn tác ngay"
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = pillBg("#DC2626", 12)
                layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
                isClickable = true
                setOnClickListener {
                    ExternalDisplayManager.revertGeometryImmediately("quick_panel_revert")
                    showQuickPanel()
                }
            })
            wdBox.addView(wdBtns)
            body.addView(wdBox)
        }

        fun tileRow(items: List<Triple<String, Boolean, () -> Unit>>) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(7)
                }
            }
            items.forEach { (label, active, onTap) ->
                row.addView(TextView(ctx).apply {
                    text = label
                    textSize = 10.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = pillBg(if (active) "#2563EB" else "#24FFFFFF", 12)
                    layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply { setMargins(dp(2), 0, dp(2), 0) }
                    isClickable = true
                    setOnClickListener {
                        onTap()
                        mainHandler.postDelayed({ if (currentKind == DexPopupKind.QUICK_PANEL) showQuickPanel() }, 240L)
                    }
                })
            }
            body.addView(row)
        }

        tileRow(listOf(
            Triple(if (st.wifiConnected) "Wi-Fi · Bật" else "Wi-Fi", st.wifiConnected) { quickActions.toggleWifiDirect(onRefreshed = {}) },
            Triple(if (st.bluetoothEnabled) "BT · Bật" else "Bluetooth", st.bluetoothEnabled) { quickActions.toggleBluetoothDirect(onRefreshed = {}) },
            Triple("K.làm phiền", st.dndEnabled) { quickActions.toggleDnd() }
        ))
        tileRow(listOf(
            Triple("Âm thanh", st.ringerMode != AudioManager.RINGER_MODE_SILENT) { quickActions.cycleSoundMode() },
            Triple("Phím ảo", FlipControlAccessibilityService.isFloatingKeyboardActive) {
                hide()
                FlipControlAccessibilityService.toggleFloatingKeyboard(display.displayId)
            },
            Triple(if (WirelessAdbEngine.isConnected()) "ADB ✓" else "Bật ADB", WirelessAdbEngine.isConnected()) {
                hide()
                WirelessAdbEngine.openDeveloperWirelessDebugging(hostContext)
            }
        ))

        // Tỉ lệ khung hình (Auto / 16:9 / 16:10 / 21:9 / 4:3)
        body.addView(TextView(ctx).apply {
            text = "Tỉ lệ màn hình (Auto Aspect · Tự hoàn tác 15s)"
            textSize = 10.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(2), dp(4), 0, dp(4))
        })
        tileRow(DexAspectPreset.entries.map { preset ->
            Triple(preset.labelVi, profile.aspectPreset == preset) {
                val saved = ExternalDisplayManager.saveProfileForActiveDisplay(hostContext) {
                    it.copy(aspectPreset = preset)
                }
                ExternalDisplayManager.applyProfileWithWatchdogAsync(hostContext, saved) { _, msg ->
                    android.widget.Toast.makeText(hostContext, msg, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        })

        // Độ phân giải đích (Auto / 4K / 2K / 1080p / 720p)
        body.addView(TextView(ctx).apply {
            text = "Độ phân giải (Tự tính Auto-DPI: ${telemetry.recommendedAutoDpi} dpi)"
            textSize = 10.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(2), dp(2), 0, dp(4))
        })
        tileRow(DexResolutionOption.entries.map { resOpt ->
            Triple(resOpt.labelVi, profile.resolutionOption == resOpt) {
                val saved = ExternalDisplayManager.saveProfileForActiveDisplay(hostContext) {
                    it.copy(resolutionOption = resOpt)
                }
                ExternalDisplayManager.applyProfileWithWatchdogAsync(hostContext, saved) { _, msg ->
                    android.widget.Toast.makeText(hostContext, msg, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        })

        // Thanh trượt Tỉ lệ hiển thị / DPI (Auto = 0 hoặc 140..380 dpi)
        val activeDpi = if (profile.customDpi in 120..440) profile.customDpi else telemetry.recommendedAutoDpi
        val dpiLabel = TextView(ctx).apply {
            text = if (profile.customDpi == 0) "DPI: Auto ($activeDpi)" else "DPI: $activeDpi"
            textSize = 10.5f
            setTextColor(Color.WHITE)
        }
        val dpiRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = pillBg("#20FFFFFF", 12)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)).apply { bottomMargin = dp(6) }
            addView(dpiLabel)
            addView(SeekBar(ctx).apply {
                max = 26 // 140..400 bước 10
                progress = ((activeDpi - 140) / 10).coerceIn(0, 26)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) }
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) dpiLabel.text = "DPI: ${140 + p * 10}"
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
        body.addView(dpiRow)

        // Thanh trượt Lề an toàn Tivi (TV Overscan 0% – 8%) lưu riêng theo tên Tivi/Màn hình!
        val ovLabel = TextView(ctx).apply {
            text = "Lề Tivi: ${profile.overscanPercent}%"
            textSize = 10.5f
            setTextColor(Color.WHITE)
        }
        val ovRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = pillBg("#20FFFFFF", 12)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)).apply { bottomMargin = dp(6) }
            addView(ovLabel)
            addView(SeekBar(ctx).apply {
                max = 8
                progress = profile.overscanPercent.coerceIn(0, 8)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) }
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) {
                            ovLabel.text = "Lề Tivi: $p%"
                            ExternalDisplayManager.saveProfileForActiveDisplay(hostContext) { it.copy(overscanPercent = p) }
                            onOverscanChanged(p)
                        }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            })
        }
        body.addView(ovRow)

        // Thanh trượt âm lượng
        val volRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = pillBg("#20FFFFFF", 12)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)).apply {
                bottomMargin = dp(8)
            }
        }
        volRow.addView(TextView(ctx).apply {
            text = "Âm lượng"
            textSize = 10.5f
            setTextColor(Color.WHITE)
        })
        volRow.addView(SeekBar(ctx).apply {
            max = 100
            progress = (st.mediaVolumeFraction * 100f).toInt().coerceIn(0, 100)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) quickActions.setMediaVolumeFraction(p / 100f)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })
        body.addView(volRow)

        tileRow(listOf(
            Triple("↺ Reset gốc", false) {
                ExternalDisplayManager.saveProfileForActiveDisplay(hostContext) {
                    PerDisplayDexProfile(displayKey = it.displayKey)
                }
                ExternalDisplayManager.revertGeometryImmediately("quick_panel_reset")
                onOverscanChanged(0)
            },
            Triple("Thoát DeX", false) {
                hide()
                onExitDesktop()
            }
        ))

        val scroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(body)
        }
        activeScrollView = scroll
        card.addView(scroll)

        val xPos = (screenW - padX - popupW - dp(10)).coerceAtLeast(padX)
        val yPos = (screenH - taskbarGap - popupH).coerceAtLeast(padY + dp(8))
        attachPopupWindow(card, popupW, popupH, xPos, yPos, initialFocusable = false)
    }

    private fun showNotifications() {
        hide()
        currentKind = DexPopupKind.NOTIFICATIONS
        val (screenW, screenH) = displaySizePx()
        val popupW = dp(370).coerceAtMost(screenW - dp(24))
        val popupH = dp(400).coerceAtMost(screenH - dp(84))
        val taskbarGap = dp(58)

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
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
            text = "Thông báo DeX"
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(ctx).apply {
            text = "✕"
            textSize = 12f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = pillBg("#33FFFFFF", 12)
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            isClickable = true
            setOnClickListener { hide() }
        })
        card.addView(header)

        val listCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val items = runCatching { PixdeskNotificationListenerService.notifications.value }.getOrDefault(emptyList())
        if (items.isEmpty()) {
            listCol.addView(TextView(ctx).apply {
                text = "Không có thông báo mới"
                textSize = 12f
                setTextColor(Color.parseColor("#94A3B8"))
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(40), dp(12), dp(40))
            })
        } else {
            items.take(12).forEach { n ->
                val itemCard = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    background = pillBg("#22FFFFFF", 14)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(6)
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
                    textSize = 11.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                if (n.text.isNotBlank()) {
                    itemCard.addView(TextView(ctx).apply {
                        text = n.text
                        textSize = 11f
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
            title = "PixdeskDexPopup"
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
        intArrayOf(Color.parseColor("#E810192D"), Color.parseColor("#F4080E1B"))
    ).apply {
        cornerRadius = dp(28).toFloat()
        setStroke(dp(1), Color.parseColor("#52FFFFFF"))
    }

    private fun pillBg(hex: String, radiusDp: Int): GradientDrawable = GradientDrawable().apply {
        setColor(Color.parseColor(hex))
        cornerRadius = dp(radiusDp).toFloat()
    }
}
