package com.flipafk.hub.dex

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.perf.SnapdragonThermalRamGovernor
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PixdeskNotificationListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Calendar

/** Các thao tác của thanh tác vụ hệ thống DeX (do dịch vụ chủ quản cung cấp). */
class DexTaskbarActions(
    val onHome: () -> Unit,
    val onSearch: () -> Unit,
    val onAppsDrawer: () -> Unit,
    val onBack: () -> Unit,
    val onRecents: () -> Unit,
    val onLaunchApp: (AppItem) -> Unit,
    val onQuickPanel: () -> Unit,
    val onNotifications: () -> Unit,
    val onScreenshot: () -> Unit,
    val onKeyboard: () -> Unit,
    val onAlilyAi: () -> Unit = {}
)

/**
 * Thanh tác vụ DeX cố định ở đáy màn hình rời / TV, LUÔN nằm trên các cửa sổ ứng dụng
 * (giống hệt Samsung DeX trên Galaxy S24 Ultra One UI 9):
 *  - Trái: Đa nhiệm · Trang chủ (về Desktop) · Quay lại
 *  - Giữa: Tìm kiếm · Ngăn kéo ứng dụng · Ứng dụng ghim · Ứng dụng đang chạy (có chấm sáng)
 *  - Phải: Chụp màn hình · Âm lượng · Thông báo | Wi-Fi / 5G / Bluetooth · Pin | Giờ + Ngày
 * Biểu tượng vẽ vector sắc nét, nhẹ (cập nhật 20 giây/lần), không làm nóng máy.
 */
class DexSystemTaskbar(
    hostContext: Context,
    val display: Display,
    private val windowType: Int,
    private val appRepository: AppRepository,
    private val taskScalePercent: Int,
    private val actions: DexTaskbarActions
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val ctx: Context = run {
        val dispCtx = hostContext.createDisplayContext(display)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            windowType == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        ) {
            runCatching { dispCtx.createWindowContext(windowType, null) }.getOrDefault(dispCtx)
        } else {
            dispCtx
        }
    }
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = ctx.resources.displayMetrics.density.coerceAtLeast(1f)
    private val scale = (taskScalePercent / 100f).coerceIn(0.75f, 1.35f)
    private val widthDp = ctx.resources.displayMetrics.widthPixels / density
    private val compact = widthDp < 720f

    private var root: FrameLayout? = null
    private var rootLayoutParams: WindowManager.LayoutParams? = null
    private var contentRow: FrameLayout? = null
    private var autoHideHandle: View? = null
    private var isCollapsedAutoHide = false
    private var overscanPadX: Int = 0
    private var overscanPadY: Int = 0
    private lateinit var appsRow: LinearLayout
    private lateinit var netGlyph: DexGlyphView
    private lateinit var btGlyph: DexGlyphView
    private lateinit var netText: TextView
    private lateinit var batteryPill: TextView
    private lateinit var clockText: TextView
    private var notifGlyph: DexGlyphView? = null
    private var kbGlyph: DexGlyphView? = null

    private var allApps: List<AppItem> = emptyList()
    private var lastAppsSignature = ""
    private var timeReceiverRegistered = false
    @Volatile private var isPausedForScreenOff = false

    private val timeTickReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!isPausedForScreenOff && root != null) {
                refresh()
            }
        }
    }

    val heightPx: Int get() = sdp(64)
    val rootView: View? get() = root
    val isShowing: Boolean get() = root?.isAttachedToWindow == true

    private fun sdp(v: Int): Int = (v * density * scale).toInt().coerceAtLeast(1)
    private fun dp(v: Int): Int = (v * density).toInt().coerceAtLeast(1)

    private val autoHideCollapseRunnable = Runnable {
        if (AppRepository.settingsFlow.value.autoHideDexTaskbar && !isCollapsedAutoHide) {
            setAutoHideCollapsed(true)
        }
    }

    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (isPausedForScreenOff || root == null) return
            SnapdragonThermalRamGovernor.refreshNow()
            refresh()
            val pollMs = SnapdragonThermalRamGovernor.state.value.tier.statusPollMs.coerceAtLeast(60_000L)
            mainHandler.postDelayed(this, pollMs)
        }
    }

    fun setScreenPaused(paused: Boolean) {
        isPausedForScreenOff = paused
        mainHandler.removeCallbacks(refreshRunnable)
        if (!paused && root != null) {
            refresh()
            val pollMs = SnapdragonThermalRamGovernor.state.value.tier.statusPollMs.coerceAtLeast(60_000L)
            mainHandler.postDelayed(refreshRunnable, pollMs)
        }
    }

    private fun scheduleAutoHideIfEnabled() {
        mainHandler.removeCallbacks(autoHideCollapseRunnable)
        if (AppRepository.settingsFlow.value.autoHideDexTaskbar) {
            mainHandler.postDelayed(autoHideCollapseRunnable, 6_500L)
        } else if (isCollapsedAutoHide) {
            setAutoHideCollapsed(false)
        }
    }

    private fun setAutoHideCollapsed(collapsed: Boolean) {
        val bar = root ?: return
        val lp = rootLayoutParams ?: return
        isCollapsedAutoHide = collapsed
        contentRow?.visibility = if (collapsed) View.GONE else View.VISIBLE
        autoHideHandle?.visibility = if (collapsed) View.VISIBLE else View.GONE
        lp.height = if (collapsed) dp(10) else heightPx
        runCatching { wm.updateViewLayout(bar, lp) }
    }

    private fun buildGlassBackground(blurActive: Boolean): GradientDrawable {
        // V1.3.0: Thanh Taskbar Kính Lỏng S24 Ultra Xanh Sapphire sang trọng (không nền đen thui!)
        val topHex = if (blurActive) "#D81D427A" else "#EB1B3D70"
        val botHex = if (blurActive) "#E8132D58" else "#F2132B52"
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor(topHex), Color.parseColor(botHex))
        ).apply {
            cornerRadius = sdp(24).toFloat()
            setStroke(dp(1), Color.parseColor("#7893C5FD"))
        }
    }

    fun show(): Boolean {
        if (root != null) return true
        val thermal = SnapdragonThermalRamGovernor.state.value
        val blurAllowed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            thermal.blurRadiusPx > 0 &&
            runCatching { wm.isCrossWindowBlurEnabled }.getOrDefault(false)

        val initOverscan = ExternalDisplayManager.state.value.profile.overscanPercent
        val dmMetrics = ctx.resources.displayMetrics
        val (initPadX, initPadY) = ExternalDisplayManager.computeOverscanInsetsPx(
            dmMetrics.widthPixels,
            dmMetrics.heightPixels,
            initOverscan
        )
        overscanPadX = initPadX
        overscanPadY = initPadY

        val container = FrameLayout(ctx).apply {
            setPadding(sdp(10) + initPadX, sdp(2), sdp(10) + initPadX, sdp(4))
        }
        val bar = FrameLayout(ctx).apply {
            setPadding(sdp(10), 0, sdp(12), 0)
            background = buildGlassBackground(blurAllowed)
        }

        // 1. TRÁI CHUẨN SAMSUNG GALAXY S24 ULTRA DeX: Ứng dụng (9 chấm) · Tìm kiếm · | · Đa nhiệm · Trang chủ · Quay lại
        val left = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        left.addView(glyphButton(DexGlyph.APPS, "Tất cả ứng dụng") { actions.onAppsDrawer() })
        left.addView(glyphButton(DexGlyph.SEARCH, "Tìm kiếm Finder") { actions.onSearch() })
        if (!compact) {
            left.addView(divider())
            left.addView(glyphButton(DexGlyph.RECENTS, "Đa nhiệm") { actions.onRecents() })
            left.addView(glyphButton(DexGlyph.HOME, "Màn hình chính DeX") { actions.onHome() })
            left.addView(glyphButton(DexGlyph.BACK, "Quay lại") { actions.onBack() })
        }
        bar.addView(left, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START or Gravity.CENTER_VERTICAL))

        // 2. GIỮA: Ứng dụng ghim & đang chạy (icon 42dp to rõ chuẩn S24 Ultra, vạch sáng cyan dưới app đang chạy)
        val center = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        appsRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        center.addView(appsRow)
        bar.addView(center, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))

        // 3. PHẢI: Công cụ · Trạng thái · Đồng hồ
        val right = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (!compact) {
            // Nút Alily AI kính lỏng phát sáng ngay trên Taskbar One UI 9!
            val alilyBtn = TextView(ctx).apply {
                text = "✦"
                textSize = 14f * scale
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#7DD3FC"))
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#332563EB"))
                    cornerRadius = sdp(14).toFloat()
                    setStroke(dp(1), Color.parseColor("#6638BDF8"))
                }
                layoutParams = LinearLayout.LayoutParams(sdp(34), sdp(32)).apply { marginEnd = sdp(4) }
                contentDescription = "Alily AI"
                setOnClickListener {
                    scheduleAutoHideIfEnabled()
                    actions.onAlilyAi()
                }
            }
            right.addView(alilyBtn)
            right.addView(glyphButton(DexGlyph.SCREENSHOT, "Chụp màn hình") { actions.onScreenshot() })
            if (FlipControlAccessibilityService.isEnabled) {
                kbGlyph = glyphButton(DexGlyph.KEYBOARD, "Bàn phím ảo") { actions.onKeyboard() }
                right.addView(kbGlyph)
            }
            right.addView(glyphButton(DexGlyph.VOLUME, "Bảng điều khiển nhanh") { actions.onQuickPanel() })
            notifGlyph = glyphButton(DexGlyph.NOTIFICATIONS, "Thông báo") { actions.onNotifications() }
            right.addView(notifGlyph)
            right.addView(divider())
        }

        val status = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(sdp(6), 0, sdp(6), 0)
            background = DexGlyphView.pressableBackground(sdp(14).toFloat())
            isClickable = true
            setOnClickListener { actions.onQuickPanel() }
        }
        btGlyph = DexGlyphView(ctx, DexGlyph.BLUETOOTH).apply {
            glyphScale = 0.6f
            layoutParams = LinearLayout.LayoutParams(sdp(18), sdp(26))
            visibility = View.GONE
        }
        netGlyph = DexGlyphView(ctx, DexGlyph.WIFI).apply {
            glyphScale = 0.62f
            layoutParams = LinearLayout.LayoutParams(sdp(22), sdp(26))
        }
        netText = TextView(ctx).apply {
            textSize = 10.5f * scale
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(sdp(2), 0, sdp(6), 0)
        }
        batteryPill = TextView(ctx).apply {
            textSize = 10f * scale
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#111216"))
            gravity = Gravity.CENTER
            setPadding(sdp(7), sdp(1), sdp(7), sdp(1))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F5F6F8"))
                cornerRadius = sdp(10).toFloat()
            }
        }
        status.addView(btGlyph)
        status.addView(netGlyph)
        status.addView(netText)
        status.addView(batteryPill)
        right.addView(status)
        right.addView(divider())

        clockText = TextView(ctx).apply {
            textSize = 12f * scale
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setLineSpacing(0f, 1.05f)
            setPadding(sdp(6), 0, sdp(6), 0)
            background = DexGlyphView.pressableBackground(sdp(14).toFloat())
            isClickable = true
            setOnClickListener { actions.onNotifications() }
        }
        right.addView(clockText)
        bar.addView(right, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END or Gravity.CENTER_VERTICAL))

        container.addView(bar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        // Dải kéo mỏng lộ ra khi bật "Tự động ẩn Taskbar One UI 9" — chạm hoặc rê chuột xuống cạnh đáy để bung lại!
        val peekHandle = FrameLayout(ctx).apply {
            visibility = View.GONE
            setBackgroundColor(Color.TRANSPARENT)
            addView(
                View(ctx).apply {
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#B338BDF8"))
                        cornerRadius = dp(4).toFloat()
                    }
                },
                FrameLayout.LayoutParams(dp(120), dp(4), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                    bottomMargin = dp(2)
                }
            )
            setOnClickListener {
                setAutoHideCollapsed(false)
                scheduleAutoHideIfEnabled()
            }
            setOnHoverListener { _, _ ->
                if (isCollapsedAutoHide) {
                    setAutoHideCollapsed(false)
                    scheduleAutoHideIfEnabled()
                }
                false
            }
        }
        container.addView(peekHandle, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, dp(10), Gravity.BOTTOM
        ))
        contentRow = bar
        autoHideHandle = peekHandle

        val lpFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
            if (blurAllowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) WindowManager.LayoutParams.FLAG_BLUR_BEHIND else 0

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            heightPx,
            windowType,
            lpFlags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM
            y = overscanPadY
            windowAnimations = 0
            title = "PixdeskDexTaskbar"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                blurBehindRadius = if (blurAllowed) thermal.blurRadiusPx else 0
            }
        }

        val added = runCatching { wm.addView(container, lp); true }.getOrDefault(false)
        if (!added) return false
        root = container
        rootLayoutParams = lp
        if (!timeReceiverRegistered) {
            val f = IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ctx.registerReceiver(timeTickReceiver, f, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    ctx.registerReceiver(timeTickReceiver, f)
                }
                timeReceiverRegistered = true
            }
        }
        refresh()
        scheduleAutoHideIfEnabled()
        mainHandler.removeCallbacks(refreshRunnable)
        mainHandler.postDelayed(refreshRunnable, thermal.tier.statusPollMs.coerceAtLeast(60_000L))
        scope.launch {
            val raw = runCatching { appRepository.loadInstalledApps() }.getOrDefault(emptyList())
            allApps = DexAppCompatibilityFilter.filterAppsForExternalDex(
                context = ctx,
                apps = raw,
                externalDisplayId = display.displayId,
                hiddenPackages = AppRepository.settingsFlow.value.hiddenPackages
            )
            renderApps(force = true)
        }
        return true
    }

    fun dismiss() {
        mainHandler.removeCallbacks(refreshRunnable)
        mainHandler.removeCallbacks(autoHideCollapseRunnable)
        if (timeReceiverRegistered) {
            runCatching { ctx.unregisterReceiver(timeTickReceiver) }
            timeReceiverRegistered = false
        }
        scope.cancel()
        val v = root ?: return
        root = null
        rootLayoutParams = null
        contentRow = null
        autoHideHandle = null
        runCatching { wm.removeViewImmediate(v) }
    }

    /** Cập nhật đồng hồ, pin, mạng, thông báo và danh sách ứng dụng đang chạy. */
    fun refresh() {
        if (root == null) return
        val st = QuickActionsController.lastKnownState
        when {
            st.airplaneModeOn -> {
                netGlyph.glyph = DexGlyph.AIRPLANE
                netText.text = ""
            }
            st.wifiConnected -> {
                netGlyph.glyph = DexGlyph.WIFI
                netText.text = ""
            }
            st.mobileDataConnected -> {
                netGlyph.glyph = DexGlyph.SIGNAL
                netText.text = st.mobileNetworkType.ifBlank { "4G" }
            }
            else -> {
                netGlyph.glyph = DexGlyph.SIGNAL
                netGlyph.signalLevel = 0
                netText.text = ""
            }
        }
        if (netGlyph.glyph == DexGlyph.SIGNAL && st.mobileDataConnected) netGlyph.signalLevel = 4
        btGlyph.visibility = if (st.bluetoothEnabled) View.VISIBLE else View.GONE
        batteryPill.text = if (st.isCharging) "⚡${st.batteryPercent}" else "${st.batteryPercent}"
        batteryPill.setTextColor(if (st.batteryPercent <= 15 && !st.isCharging) Color.parseColor("#E5484D") else Color.parseColor("#111216"))

        val notifCount = runCatching { PixdeskNotificationListenerService.notifications.value.size }.getOrDefault(0)
        notifGlyph?.badgeCount = notifCount
        kbGlyph?.setTintColor(if (FlipControlAccessibilityService.isFloatingKeyboardActive) Color.parseColor("#5EA2FF") else Color.WHITE)

        val cal = Calendar.getInstance()
        val time = String.format("%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
        val dow = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.SUNDAY -> "CN"
            Calendar.MONDAY -> "T2"
            Calendar.TUESDAY -> "T3"
            Calendar.WEDNESDAY -> "T4"
            Calendar.THURSDAY -> "T5"
            Calendar.FRIDAY -> "T6"
            else -> "T7"
        }
        clockText.text = if (compact) time else "$time\n$dow, ${cal.get(Calendar.DAY_OF_MONTH)}/${cal.get(Calendar.MONTH) + 1}"
        // Đồng bộ Hardware Blur One UI 9 theo trạng thái nhiệt độ Snapdragon 8 Gen 2!
        val lp = rootLayoutParams
        val barContainer = root
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && lp != null && barContainer != null) {
            val blurR = if (runCatching { wm.isCrossWindowBlurEnabled }.getOrDefault(false)) {
                SnapdragonThermalRamGovernor.state.value.blurRadiusPx
            } else 0
            if (lp.blurBehindRadius != blurR) {
                lp.blurBehindRadius = blurR
                lp.flags = if (blurR > 0) lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                else lp.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
                contentRow?.background = buildGlassBackground(blurR > 0)
                runCatching { wm.updateViewLayout(barContainer, lp) }
            }
        }
        if (!AppRepository.settingsFlow.value.autoHideDexTaskbar && isCollapsedAutoHide) {
            setAutoHideCollapsed(false)
        }
        renderApps(force = false)
    }

    private fun renderApps(force: Boolean) {
        if (root == null || allApps.isEmpty()) return
        val blocked = DexAppCompatibilityFilter.getBlockedPackagesForDisplay(ctx, display.displayId)
        val hidden = AppRepository.settingsFlow.value.hiddenPackages
        val eligibleApps = allApps.filter {
            it.packageName !in blocked &&
                it.packageName !in hidden &&
                !DexAppCompatibilityFilter.isIntrinsicPhoneOnlyPackage(it.packageName)
        }
        val byPkg = eligibleApps.associateBy { it.packageName }
        val running = CoverSessionStore.state.value.sessions
            .map { it.packageName }
            .filter { it != ctx.packageName && it !in blocked }
            .mapNotNull { byPkg[it] }
            .take(if (compact) 2 else 6)
        val pinned = eligibleApps.filter { it.isPinned }.ifEmpty { defaultPinned(byPkg) }
            .filterNot { p -> running.any { it.packageName == p.packageName } }
            .take(if (compact) 3 else 7)
        val signature = pinned.joinToString(",") { it.packageName } + "|" + running.joinToString(",") { it.packageName }
        if (!force && signature == lastAppsSignature) return
        lastAppsSignature = signature

        appsRow.removeAllViews()
        if (pinned.isNotEmpty() || running.isNotEmpty()) appsRow.addView(divider())
        pinned.forEach { appsRow.addView(appIcon(it, isRunning = false)) }
        if (pinned.isNotEmpty() && running.isNotEmpty()) appsRow.addView(divider())
        running.forEach { appsRow.addView(appIcon(it, isRunning = true)) }
    }

    private fun defaultPinned(byPkg: Map<String, AppItem>): List<AppItem> {
        val preferred = listOf(
            "com.samsung.android.dialer", "com.android.chrome", "com.sec.android.gallery3d",
            "com.sec.android.app.myfiles", "com.samsung.android.messaging", "com.google.android.youtube",
            "com.sec.android.app.camera", "com.android.settings"
        )
        val picked = preferred.mapNotNull { byPkg[it] }
        return picked.ifEmpty { allApps.take(5) }
    }

    private fun appIcon(app: AppItem, isRunning: Boolean): View {
        val cell = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(sdp(54), sdp(54)).apply {
                marginStart = sdp(3)
                marginEnd = sdp(3)
            }
            background = DexGlyphView.pressableBackground(sdp(16).toFloat())
            isClickable = true
            contentDescription = app.label
            setOnClickListener { actions.onLaunchApp(app) }
        }
        val icon = ImageView(ctx).apply {
            app.iconBitmap?.let { setImageBitmap(it) }
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        cell.addView(icon, FrameLayout.LayoutParams(sdp(42), sdp(42), Gravity.CENTER))
        if (isRunning) {
            cell.addView(View(ctx).apply {
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#38BDF8"))
                    cornerRadius = sdp(3).toFloat()
                }
            }, FrameLayout.LayoutParams(sdp(20), sdp(4), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = sdp(2)
            })
        }
        return cell
    }

    private fun glyphButton(glyph: DexGlyph, label: String, onClick: () -> Unit): DexGlyphView =
        DexGlyphView(ctx, glyph).apply {
            layoutParams = LinearLayout.LayoutParams(sdp(46), sdp(46))
            background = DexGlyphView.pressableBackground(sdp(14).toFloat())
            isClickable = true
            contentDescription = label
            setOnClickListener { onClick() }
        }

    private fun divider(): View = View(ctx).apply {
        setBackgroundColor(Color.parseColor("#33FFFFFF"))
        layoutParams = LinearLayout.LayoutParams(dp(1), sdp(20)).apply {
            marginStart = sdp(6)
            marginEnd = sdp(6)
        }
    }

    /** Cập nhật trực tiếp lề an toàn TV Overscan (0%–8%) không cần tạo lại cửa sổ Taskbar. */
    fun applyOverscanMargin(overscanPercent: Int) {
        mainHandler.post {
            val dmMetrics = ctx.resources.displayMetrics
            val (px, py) = ExternalDisplayManager.computeOverscanInsetsPx(
                dmMetrics.widthPixels,
                dmMetrics.heightPixels,
                overscanPercent
            )
            overscanPadX = px
            overscanPadY = py
            contentRow?.setPadding(sdp(8) + px, 0, sdp(10) + px, 0)
            val lp = rootLayoutParams
            val bar = root
            if (lp != null && bar != null && bar.isAttachedToWindow) {
                lp.y = py
                runCatching { wm.updateViewLayout(bar, lp) }
            }
        }
    }

    /** Kiểm tra tọa độ con trỏ (pixel trên Display rời) có nằm trong vùng Thanh Taskbar đáy không. */
    fun isPointInsideTaskbar(screenX: Float, screenY: Float, displayHeightPx: Int): Boolean {
        val bar = root ?: return false
        if (!bar.isAttachedToWindow) return false
        val activeH = if (isCollapsedAutoHide) dp(12) else bar.height.takeIf { it > 0 } ?: heightPx
        val bottomY = (displayHeightPx - overscanPadY).coerceAtLeast(activeH)
        val topY = (bottomY - activeH).coerceAtLeast(0)
        return screenY in topY.toFloat()..bottomY.toFloat() && screenX >= 0f
    }

    /**
     * Hit-test & click trực tiếp vào nút tương ứng trên Thanh Taskbar (hoạt động 100% với Bàn di chuột trên điện thoại
     * ngay cả khi app bên thứ 3 đang mở hoặc chưa bật ADB!).
     */
    fun hitTestAndClick(screenX: Float, screenY: Float, displayHeightPx: Int): Boolean {
        val bar = root ?: return false
        if (!bar.isAttachedToWindow) return false
        val activeH = if (isCollapsedAutoHide) dp(12) else bar.height.takeIf { it > 0 } ?: heightPx
        val bottomY = (displayHeightPx - overscanPadY).coerceAtLeast(activeH)
        val topY = (bottomY - activeH).coerceAtLeast(0)
        if (screenY < topY || screenY > bottomY) return false
        val localX = screenX
        val localY = (screenY - topY).coerceIn(0f, activeH.toFloat())
        mainHandler.post {
            if (isCollapsedAutoHide) {
                setAutoHideCollapsed(false)
                scheduleAutoHideIfEnabled()
                return@post
            }
            val hit = findClickableAt(bar, localX, localY)
            hit?.performClick()
        }
        return true
    }

    private fun findClickableAt(view: View, xInRoot: Float, yInRoot: Float): View? {
        if (view.visibility != View.VISIBLE) return null
        val bar = root ?: return null
        val rootLoc = IntArray(2)
        val viewLoc = IntArray(2)
        bar.getLocationOnScreen(rootLoc)
        view.getLocationOnScreen(viewLoc)
        val relX = (viewLoc[0] - rootLoc[0]).toFloat()
        val relY = (viewLoc[1] - rootLoc[1]).toFloat()
        if (xInRoot < relX || xInRoot > relX + view.width || yInRoot < relY || yInRoot > relY + view.height) {
            return null
        }
        if (view is android.view.ViewGroup) {
            for (i in view.childCount - 1 downTo 0) {
                val childHit = findClickableAt(view.getChildAt(i), xInRoot, yInRoot)
                if (childHit != null) return childHit
            }
        }
        return if (view.isClickable && view.isEnabled && view !== bar) view else null
    }

    @Suppress("unused")
    private fun ellipsize(tv: TextView) {
        tv.maxLines = 1
        tv.ellipsize = TextUtils.TruncateAt.END
    }
}
