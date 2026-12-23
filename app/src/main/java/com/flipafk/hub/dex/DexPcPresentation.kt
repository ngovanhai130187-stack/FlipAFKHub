package com.flipafk.hub.dex

import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.AppUpdateUiState
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.data.PixdeskAutoUpdater
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.keyboard.VietnameseTelexEngine
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.PixdeskNotificationItem
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.PixdeskWallpaperPreset
import com.flipafk.hub.model.QuickToolId
import com.flipafk.hub.perf.SnapdragonThermalRamGovernor
import com.flipafk.hub.quickpanel.QuickTileOrderStore
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.service.DexVirtualKeyboardConsumer
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PixdeskNotificationListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

/**
 * Giao diện chung cho cả 2 chế độ xuất màn hình rời One UI 8 Samsung DeX:
 * 1. DexPcPresentation (android.app.Presentation — hỗ trợ trực tiếp chuột/phím USB Hub & Bluetooth)
 * 2. DexWindowOverlayHost (WindowManager.addView trực tiếp — dự phòng tuyệt đối chống màn hình đen!)
 */
interface DexDesktopHost {
    val isHostShowing: Boolean
    val targetDisplayId: Int
    fun updateCursorPosition(xNorm: Float, yNorm: Float)
    fun dispatchLeftClick(): Boolean
    fun dispatchDoubleClick(): Boolean
    fun dispatchRightClickContextMenu(): Boolean
    fun dispatchScroll(deltaX: Float, deltaY: Float): Boolean
    fun setDragHold(active: Boolean): Boolean
    fun dispatchPhysicalKeyEvent(event: KeyEvent): Boolean
    fun toggleStartMenuFromTouchpad()
    fun toggleSearchFromTouchpad()
    fun showDesktopFromTouchpad()
    fun toggleQuickPanelFromTouchpad()
    fun toggleNotificationsFromTouchpad()
    fun handleBackFromRemote(): Boolean
    fun launchAppFromRemote(app: AppItem)
    fun openAlilyAiFromRemote()
    fun dismiss()
}

/**
 * Tier 1: Presentation chuẩn trên màn hình rời HDMI/USB-C Hub & TV Smart View / Miracast.
 * Hỗ trợ trực tiếp chuột vật lý (hover, chuột trái/phải, cuộn con lăn) & bàn phím vật lý (USB Hub / Bluetooth).
 */
class DexPcPresentation(
    private val hostContext: Context,
    private val externalDisplay: Display,
    private val appRepository: AppRepository,
    private val quickActions: QuickActionsController,
    private val useOverlayWindowType: Boolean = false,
    private val onAppLaunchedHidePresentation: () -> Unit = {},
    private val onExitDesktop: () -> Unit = {}
) : Presentation(hostContext, externalDisplay), DexDesktopHost {

    private var surface: DexDesktopSurface? = null

    override val isHostShowing: Boolean get() = isShowing
    override val targetDisplayId: Int get() = externalDisplay.displayId

    init {
        if (useOverlayWindowType && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Settings.canDrawOverlays(hostContext)) {
            runCatching { window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) }
        }
        runCatching {
            window?.addFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
            )
            window?.setDimAmount(0f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window?.attributes = window?.attributes?.apply {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DexPeripheralManager.start(hostContext)
        SnapdragonThermalRamGovernor.start(hostContext)
        QuickTileOrderStore.init(hostContext)
        val built = DexDesktopSurface(
            uiContext = context,
            hostContext = hostContext,
            externalDisplay = externalDisplay,
            appRepository = appRepository,
            quickActions = quickActions,
            isShowingProvider = { isShowing },
            onAppLaunchedHide = onAppLaunchedHidePresentation,
            onExitDesktop = onExitDesktop
        )
        surface = built
        setContentView(built.rootLayout)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            built.rootLayout.post {
                runCatching {
                    window?.insetsController?.let { c ->
                        c.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                        c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    }
                }
            }
        }
        built.startDataSyncLoop()
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        val s = surface
        if (s != null && (ev.source and InputDevice.SOURCE_CLASS_POINTER) != 0) {
            if (s.handleDirectHardwareMouseMotion(ev)) return true
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val s = surface
        if (s != null && ev.actionMasked == MotionEvent.ACTION_DOWN &&
            (ev.buttonState and MotionEvent.BUTTON_SECONDARY) != 0
        ) {
            s.updateCursorFromRawPx(ev.x, ev.y)
            s.dispatchRightClickContextMenu()
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (surface?.handlePhysicalKeyEvent(event) == true) return true
        return super.dispatchKeyEvent(event)
    }

    override fun updateCursorPosition(xNorm: Float, yNorm: Float) {
        surface?.updateCursorPosition(xNorm, yNorm)
    }

    override fun dispatchLeftClick(): Boolean = surface?.dispatchLeftClick() == true
    override fun dispatchDoubleClick(): Boolean = surface?.dispatchDoubleClick() == true
    override fun dispatchRightClickContextMenu(): Boolean = surface?.dispatchRightClickContextMenu() == true
    override fun dispatchScroll(deltaX: Float, deltaY: Float): Boolean = surface?.dispatchScroll(deltaX, deltaY) == true
    override fun setDragHold(active: Boolean): Boolean = surface?.setDragHold(active) == true
    override fun dispatchPhysicalKeyEvent(event: KeyEvent): Boolean = surface?.handlePhysicalKeyEvent(event) == true
    override fun toggleStartMenuFromTouchpad() { surface?.toggleStartMenuFromTouchpad() }
    override fun toggleSearchFromTouchpad() { surface?.toggleSearchFromTouchpad() }
    override fun showDesktopFromTouchpad() { surface?.showDesktopFromTouchpad() }
    override fun toggleQuickPanelFromTouchpad() { surface?.toggleQuickPanelFromTouchpad() }
    override fun toggleNotificationsFromTouchpad() { surface?.toggleNotificationsFromTouchpad() }
    override fun handleBackFromRemote(): Boolean = surface?.handleBackFromRemote() == true
    override fun launchAppFromRemote(app: AppItem) { surface?.launchAppFromRemote(app) }
    override fun openAlilyAiFromRemote() { surface?.openAlilyAiOnDex() }

    override fun dismiss() {
        surface?.dispose()
        surface = null
        runCatching { super.dismiss() }
    }
}

/**
 * Tier 2 (Chống màn hình đen 100%): Gắn thẳng giao diện One UI 8 Samsung DeX lên màn hình rời bằng WindowManager.addView().
 */
class DexWindowOverlayHost(
    private val hostContext: Context,
    private val externalDisplay: Display,
    private val appRepository: AppRepository,
    private val quickActions: QuickActionsController,
    private val onAppLaunchedHidePresentation: () -> Unit = {},
    private val onExitDesktop: () -> Unit = {}
) : DexDesktopHost {

    private var windowManager: WindowManager? = null
    private var surface: DexDesktopSurface? = null
    @Volatile private var showing = false

    override val isHostShowing: Boolean get() = showing
    override val targetDisplayId: Int get() = externalDisplay.displayId

    fun show() {
        if (showing) return
        DexPeripheralManager.start(hostContext)
        SnapdragonThermalRamGovernor.start(hostContext)
        QuickTileOrderStore.init(hostContext)
        val displayCtx = hostContext.createDisplayContext(externalDisplay)
        val overlayCtx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                displayCtx.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
            }.getOrDefault(displayCtx)
        } else {
            displayCtx
        }
        val wm = overlayCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val built = DexDesktopSurface(
            uiContext = overlayCtx,
            hostContext = hostContext,
            externalDisplay = externalDisplay,
            appRepository = appRepository,
            quickActions = quickActions,
            isShowingProvider = { showing },
            onAppLaunchedHide = onAppLaunchedHidePresentation,
            onExitDesktop = onExitDesktop
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            windowAnimations = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        built.rootLayout.isFocusable = true
        built.rootLayout.isFocusableInTouchMode = true
        built.rootLayout.setOnGenericMotionListener { _, ev ->
            if ((ev.source and InputDevice.SOURCE_CLASS_POINTER) != 0) {
                built.handleDirectHardwareMouseMotion(ev)
            } else {
                false
            }
        }
        built.rootLayout.setOnKeyListener { _, _, ev ->
            built.handlePhysicalKeyEvent(ev)
        }

        wm.addView(built.rootLayout, params)
        built.rootLayout.requestFocus()
        windowManager = wm
        surface = built
        showing = true
        built.startDataSyncLoop()
    }

    override fun updateCursorPosition(xNorm: Float, yNorm: Float) {
        surface?.updateCursorPosition(xNorm, yNorm)
    }

    override fun dispatchLeftClick(): Boolean = surface?.dispatchLeftClick() == true
    override fun dispatchDoubleClick(): Boolean = surface?.dispatchDoubleClick() == true
    override fun dispatchRightClickContextMenu(): Boolean = surface?.dispatchRightClickContextMenu() == true
    override fun dispatchScroll(deltaX: Float, deltaY: Float): Boolean = surface?.dispatchScroll(deltaX, deltaY) == true
    override fun setDragHold(active: Boolean): Boolean = surface?.setDragHold(active) == true
    override fun dispatchPhysicalKeyEvent(event: KeyEvent): Boolean = surface?.handlePhysicalKeyEvent(event) == true
    override fun toggleStartMenuFromTouchpad() { surface?.toggleStartMenuFromTouchpad() }
    override fun toggleSearchFromTouchpad() { surface?.toggleSearchFromTouchpad() }
    override fun showDesktopFromTouchpad() { surface?.showDesktopFromTouchpad() }
    override fun toggleQuickPanelFromTouchpad() { surface?.toggleQuickPanelFromTouchpad() }
    override fun toggleNotificationsFromTouchpad() { surface?.toggleNotificationsFromTouchpad() }
    override fun handleBackFromRemote(): Boolean = surface?.handleBackFromRemote() == true
    override fun launchAppFromRemote(app: AppItem) { surface?.launchAppFromRemote(app) }
    override fun openAlilyAiFromRemote() { surface?.openAlilyAiOnDex() }

    override fun dismiss() {
        val view = surface?.rootLayout
        surface?.dispose()
        surface = null
        if (view != null && windowManager != null) {
            runCatching { windowManager?.removeViewImmediate(view) }
        }
        windowManager = null
        showing = false
    }
}

/**
 * Lõi giao diện Native Android View chuẩn ONE UI 8 SAMSUNG DeX (khớp 100% 5 ảnh mẫu):
 * - Taskbar đáy 3 vùng:
 *   • Trái: [III] [○] [<]
 *   • Giữa: [🔍] [⋮⋮⋮ 9 chấm] [App ghim | App đang chạy có vạch sáng trên đầu]
 *   • Phải: [Chụp màn hình] [Loa] [Thông báo] | [Thiết bị USB/BT] [Wi-Fi] [Viên thuốc Pin trắng 96] | [Giờ / Ngày 2 dòng]
 * - Popup Tìm kiếm (Finder) căn giữa phía trên Taskbar: Ứng dụng đề xuất + Chủ đề cài đặt + Tải xuống/Ảnh chụp + Ô tìm kiếm gõ trực tiếp bằng phím USB/Bluetooth!
 * - Ngăn kéo Ứng dụng (Apps Drawer) căn giữa phía trên Taskbar: Tab Cá nhân / Đã ghim + lưới 7 cột squircle + Ô tìm kiếm ở đáy!
 * - Bảng Cài đặt nhanh One UI 8 góc dưới phải: 2 thẻ viên thuốc Wi-Fi & Bluetooth + Lưới icon tròn (Âm thanh, Dữ liệu, DeX, Chế độ tối, Chụp màn, Điểm phát, Bàn phím, Hình nền) + Thanh âm lượng + Ngõ ra âm thanh + Bộ chỉnh DPI/Taskbar + Trạng thái Chuột/Phím USB & Bluetooth!
 * - Tối ưu siêu mượt 120fps, 0% giật lag, không vòng lặp shader -> cực mát máy trên Galaxy Z Flip 5!
 */
private class DexDesktopSurface(
    private val uiContext: Context,
    private val hostContext: Context,
    private val externalDisplay: Display,
    private val appRepository: AppRepository,
    private val quickActions: QuickActionsController,
    private val isShowingProvider: () -> Boolean,
    private val onAppLaunchedHide: () -> Unit,
    private val onExitDesktop: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var refreshJob: Job? = null

    val rootLayout: FrameLayout
    private val wallpaperImage: ImageView
    private val peripheralBadgeTop: TextView
    private lateinit var desktopShortcutsGrid: LinearLayout
    private lateinit var desktopClockTime: TextView
    private lateinit var desktopClockDate: TextView

    private lateinit var taskbarContainer: FrameLayout
    private lateinit var taskbarAppsRow: LinearLayout
    private lateinit var taskbarSearchBtn: SearchLensIconView
    private lateinit var taskbarAppsBtn: NineDotsIconView
    private lateinit var taskbarKbBtn: DexGlyphView
    private lateinit var taskbarPeripheralIcon: TextView
    private lateinit var taskbarNetGlyph: DexGlyphView
    private lateinit var taskbarBtGlyph: DexGlyphView
    private lateinit var taskbarWifiText: TextView
    private lateinit var taskbarBatteryPill: TextView
    private lateinit var taskbarNotifDot: DexGlyphView
    private lateinit var taskbarClockDate: TextView

    // Built-in One UI 9 DeX PC Window (chạy 100% độc lập ngay trên TV/Smart View mà KHÔNG đẩy app về điện thoại!)
    private lateinit var dexPcWindowOverlay: LinearLayout
    private lateinit var dexWinIconView: ImageView
    private lateinit var dexWinTitleView: TextView
    private lateinit var dexWinUrlView: TextView
    private lateinit var dexWinMaximizeBtn: TextView
    private lateinit var dexWinBodyContainer: FrameLayout
    private var dexWebView: WebView? = null
    private var dexActiveWindowApp: AppItem? = null
    private var dexWindowMaximized: Boolean = true
    private var dexWinInfoScroll: ScrollView? = null
    private var dexWinInfoTitle: TextView? = null
    private var dexWinInfoDesc: TextView? = null
    private var dexWinCurrentUrl: String = ""

    // Centered One UI 9 Search / Finder Popup
    private lateinit var searchPopupOverlay: LinearLayout
    private lateinit var searchSuggestedRow: LinearLayout
    private lateinit var searchInputText: TextView
    private lateinit var searchClearBtn: TextView
    private lateinit var searchResultsLabel: TextView

    // Centered One UI 9 Apps Drawer Popup
    private lateinit var appsDrawerOverlay: LinearLayout
    private lateinit var appsDrawerGrid: LinearLayout
    private lateinit var drawerTabPersonal: TextView
    private lateinit var drawerTabPinned: TextView
    private lateinit var drawerSearchDisplay: TextView
    private val placementChipMap = mutableMapOf<DexWindowPlacement, TextView>()

    // Bottom-Right One UI 9 Quick Settings Popup
    private lateinit var quickPanelOverlay: LinearLayout
    private lateinit var qsWifiPill: LinearLayout
    private lateinit var qsWifiSub: TextView
    private lateinit var qsBtPill: LinearLayout
    private lateinit var qsBtSub: TextView
    private lateinit var qsDynamicGridContainer: LinearLayout
    private lateinit var qsEditToolsContainer: LinearLayout
    private lateinit var qsEditToolsBtn: TextView
    private var qsEditingTools: Boolean = false
    private lateinit var qsVolLabel: TextView
    private lateinit var qsDpiLabel: TextView
    private lateinit var qsTaskLabel: TextView
    private lateinit var qsIconSizeLabel: TextView
    private lateinit var qsPeripheralsChip: TextView
    private lateinit var qsUpdateBtn: TextView

    // Notification Panel & Right-click Context Menu
    private lateinit var notifPanelOverlay: LinearLayout
    private lateinit var notifListContainer: LinearLayout
    private lateinit var rightClickMenuOverlay: LinearLayout
    private val cursorOverlay: PcCursorView

    private var currentSettings: PixdeskSettings = AppRepository.settingsFlow.value
    private var allApps: List<AppItem> = emptyList()
    private val runningApps: MutableList<AppItem> = mutableListOf()
    private var currentToggleState: SystemToggleState = QuickActionsController.lastKnownState
    private var currentPeripherals: ExternalPeripheralsState = DexPeripheralManager.state.value
    private var currentPlacement: DexWindowPlacement = DexWindowPlacement.FLOATING
    private var filterPinnedOnly: Boolean = false
    private var darkPanelMode: Boolean = true
    private var liveSearchQuery: String = ""
    private var physicalComposingWord: String = ""

    private val virtualKbConsumer = object : DexVirtualKeyboardConsumer {
        override fun isAcceptingText(): Boolean =
            isShowingProvider() && (searchPopupOverlay.visibility == View.VISIBLE || appsDrawerOverlay.visibility == View.VISIBLE)

        override fun onVirtualTextCommitted(text: String) {
            mainHandler.post {
                liveSearchQuery += text
                updateSearchQueryUi()
            }
        }

        override fun onVirtualWordUpdated(previousLen: Int, newWord: String) {
            mainHandler.post {
                val base = if (previousLen > 0 && liveSearchQuery.length >= previousLen) {
                    liveSearchQuery.dropLast(previousLen)
                } else {
                    liveSearchQuery
                }
                liveSearchQuery = base + newWord
                updateSearchQueryUi()
            }
        }

        override fun onVirtualBackspace() {
            mainHandler.post {
                if (liveSearchQuery.isNotEmpty()) {
                    liveSearchQuery = liveSearchQuery.dropLast(1)
                    updateSearchQueryUi()
                }
            }
        }

        override fun onVirtualEnter() {
            mainHandler.post {
                val first = getFilteredAppsForQuery().firstOrNull()
                if (first != null) {
                    liveSearchQuery = ""
                    updateSearchQueryUi()
                    launchAppFromDex(first)
                }
            }
        }
    }

    private var cursorNormX = 0.5f
    private var cursorNormY = 0.5f
    private var isDragging = false
    private var dragDownTime = 0L

    init {
        darkPanelMode = currentSettings.wallpaperPreset.isDark
        currentPlacement = if (currentSettings.floatingWindowsEnabled) DexWindowPlacement.FLOATING else DexWindowPlacement.FULLSCREEN

        rootLayout = FrameLayout(uiContext).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            background = buildOneUi8DefaultWallpaper()
            isFocusable = true
            isFocusableInTouchMode = true
            setOnClickListener { hideAllPopups() }
        }

        // 1. Hình nền toàn màn hình mượt (0% animation nặng -> cực mát máy!)
        wallpaperImage = ImageView(uiContext).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        rootLayout.addView(wallpaperImage)

        // 1.2. Lớp Desktop Samsung Galaxy S24 Ultra One UI 9 (Lưới icon 60dp bên trái + Widget Đồng hồ Kính lỏng góc trên phải!)
        val desktopLayer = FrameLayout(uiContext).apply {
            setPadding(dp(28), dp(24), dp(28), taskDp(76))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        desktopShortcutsGrid = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
        }
        desktopLayer.addView(
            desktopShortcutsGrid,
            FrameLayout.LayoutParams(dp(360), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
        )

        val s24ClockCard = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            setPadding(dp(24), dp(16), dp(24), dp(16))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#B80F182D"), Color.parseColor("#CC080E1C"))
            ).apply {
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), Color.parseColor("#58FFFFFF"))
            }
            setOnClickListener { toggleQuickPanel() }
        }
        s24ClockCard.addView(TextView(uiContext).apply {
            text = "SAMSUNG DeX · S24 ULTRA"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#7DD3FC"))
            letterSpacing = 0.14f
        })
        desktopClockTime = TextView(uiContext).apply {
            text = "12:00"
            textSize = 48f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setTextColor(Color.WHITE)
        }
        s24ClockCard.addView(desktopClockTime)
        desktopClockDate = TextView(uiContext).apply {
            text = "One UI 9 Desktop · TV / Màn hình rời"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E2E8F0"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        s24ClockCard.addView(desktopClockDate)
        val widgetQuickRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        fun widgetChip(label: String, bgHex: String, onTap: () -> Unit): TextView = TextView(uiContext).apply {
            text = label
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#48FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
            setOnClickListener { onTap() }
        }
        widgetQuickRow.addView(widgetChip("⊞ Ứng dụng", "#38FFFFFF") { toggleAppsDrawer() })
        widgetQuickRow.addView(widgetChip("✦ Alily AI", "#552563EB") { openAlilyAiOnDex() })
        widgetQuickRow.addView(widgetChip("⚙ Bảng nhanh", "#38FFFFFF") { toggleQuickPanel() })
        s24ClockCard.addView(widgetQuickRow)
        desktopLayer.addView(
            s24ClockCard,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            )
        )
        rootLayout.addView(desktopLayer)

        // 1.5. Cửa sổ Ứng dụng PC tích hợp chạy 100% trên màn hình Samsung DeX TV (giữ nguyên điện thoại làm Remote/Chuột!)
        buildDexPcWindowOverlay()
        rootLayout.addView(
            dexPcWindowOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ).apply {
                bottomMargin = taskDp(64)
            }
        )

        // 2. Huy hiệu thiết bị ngoại vi tối giản góc trên phải (CHỈ hiện khi cắm Chuột/Phím USB Hub hoặc Bluetooth!)
        peripheralBadgeTop = TextView(uiContext).apply {
            text = ""
            textSize = 11f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#B816181D"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#2BFFFFFF"))
            }
            visibility = View.GONE
            setOnClickListener { toggleQuickPanel() }
        }
        rootLayout.addView(
            peripheralBadgeTop,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = dp(18)
                rightMargin = dp(20)
            }
        )

        // 3. Bỏ hàng lối tắt dư thừa trên màn nền Desktop để giao diện One UI 9 DeX sạch đẹp, tập trung toàn diện vào Taskbar & Ngăn kéo!
        // 4. Popup Tìm kiếm (S24 Ultra One UI 9 Finder)
        buildSearchPopupOverlay()
        rootLayout.addView(
            searchPopupOverlay,
            FrameLayout.LayoutParams(
                dp(520),
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = taskDp(72)
            }
        )

        // 5. Ngăn kéo Ứng dụng căn giữa (Samsung S24 Ultra One UI 9 Apps Drawer)
        buildAppsDrawerOverlay()
        rootLayout.addView(
            appsDrawerOverlay,
            FrameLayout.LayoutParams(
                dp(620),
                dp(460),
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = taskDp(72)
            }
        )

        // 6. Bảng Cài đặt nhanh Samsung Galaxy S24 Ultra (One UI 9 Liquid Glass) góc dưới phải
        buildQuickPanelOverlay()
        rootLayout.addView(
            quickPanelOverlay,
            FrameLayout.LayoutParams(
                dp(384),
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply {
                rightMargin = dp(14)
                bottomMargin = taskDp(68)
            }
        )

        // 7. Bảng Thông báo góc dưới phải
        buildNotificationPanelOverlay()
        rootLayout.addView(
            notifPanelOverlay,
            FrameLayout.LayoutParams(
                dp(340),
                dp(380),
                Gravity.BOTTOM or Gravity.END
            ).apply {
                rightMargin = dp(14)
                bottomMargin = taskDp(72)
            }
        )

        // 8. Menu Chuột phải ngữ cảnh chuẩn PC
        buildRightClickMenuOverlay()
        rootLayout.addView(
            rightClickMenuOverlay,
            FrameLayout.LayoutParams(dp(236), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
        )

        // 9. Thanh Taskbar Samsung Galaxy S24 Ultra (One UI 9 Liquid Glass) nổi ở cạnh đáy
        taskbarContainer = buildOneUi8Taskbar()
        rootLayout.addView(
            taskbarContainer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                taskDp(62),
                Gravity.BOTTOM
            ).apply {
                leftMargin = dp(10)
                rightMargin = dp(10)
                bottomMargin = dp(5)
            }
        )

        // 10. Lớp con trỏ Chuột PC chuẩn mũi tên đen viền trắng
        cursorOverlay = PcCursorView(uiContext).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        rootLayout.addView(cursorOverlay)
        FlipControlAccessibilityService.setDexDirectTextConsumer(virtualKbConsumer)
    }

    private fun buildOneUi8DefaultWallpaper(): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(
            Color.parseColor("#060914"),
            Color.parseColor("#0F1D3D"),
            Color.parseColor("#0B253B"),
            Color.parseColor("#171230")
        )
    )

    private fun hideAllPopups() {
        searchPopupOverlay.visibility = View.GONE
        appsDrawerOverlay.visibility = View.GONE
        quickPanelOverlay.visibility = View.GONE
        notifPanelOverlay.visibility = View.GONE
        rightClickMenuOverlay.visibility = View.GONE
    }

    // =========================================================================
    // POPUP 1: ONE UI 8 FINDER / SEARCH CĂN GIỮA (KHỚP ẢNH MẪU 1!)
    // =========================================================================

    private fun buildSearchPopupOverlay() {
        searchPopupOverlay = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener { /* Giữ popup mở */ }
        }

        // Thẻ thông báo trên cùng + nút Đóng (Close)
        val topCard = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            tag = "inner_card"
        }
        val infoTxt = TextView(uiContext).apply {
            text = "Tìm kiếm ứng dụng, cài đặt nhanh và tệp trên thiết bị."
            textSize = 11.5f
            tag = "text_primary"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeTxt = TextView(uiContext).apply {
            text = "Đóng"
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            tag = "text_primary"
            setPadding(dp(12), dp(5), dp(4), dp(5))
            setOnClickListener { searchPopupOverlay.visibility = View.GONE }
        }
        topCard.addView(infoTxt)
        topCard.addView(closeTxt)
        searchPopupOverlay.addView(topCard)

        // Thẻ Ứng dụng đề xuất / Kết quả tìm kiếm
        val suggestedCard = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            tag = "inner_card"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        searchResultsLabel = TextView(uiContext).apply {
            text = "Ứng dụng đề xuất"
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            tag = "text_primary"
        }
        suggestedCard.addView(searchResultsLabel)

        val suggestedScroll = HorizontalScrollView(uiContext).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        searchSuggestedRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        suggestedScroll.addView(searchSuggestedRow)
        suggestedCard.addView(suggestedScroll)
        searchPopupOverlay.addView(suggestedCard)

        // Thẻ Chủ đề cài đặt (Settings topics — giống ảnh mẫu 1!)
        val topicsCard = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            tag = "inner_card"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        topicsCard.addView(TextView(uiContext).apply {
            text = "Chủ đề cài đặt nhanh"
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            tag = "text_primary"
        })
        val chipRow1 = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        fun topicChip(label: String, onTap: () -> Unit): TextView = TextView(uiContext).apply {
            text = label
            textSize = 10.5f
            tag = "topic_chip"
            setPadding(dp(11), dp(6), dp(11), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            setOnClickListener { onTap() }
        }
        chipRow1.addView(topicChip("☾ Tối / Sáng") { toggleDexDarkMode() })
        chipRow1.addView(topicChip("⚙ DPI & Bố cục") { toggleQuickPanel() })
        chipRow1.addView(topicChip("🖱 Chuột / Phím BT") { quickActions.openBluetoothDetail() })
        chipRow1.addView(topicChip("🖼 Đổi hình nền") { cycleDexWallpaper() })
        topicsCard.addView(chipRow1)
        searchPopupOverlay.addView(topicsCard)

        // Hàng 2 thẻ nhanh: Tải xuống (Downloads) | Ảnh chụp màn hình (Screenshots) — khớp ảnh 1!
        val folderRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        fun quickFolderCard(label: String, keywords: List<String>): TextView = TextView(uiContext).apply {
            text = label
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            tag = "inner_card_text"
            setPadding(dp(14), dp(11), dp(14), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(3), 0, dp(3), 0)
            }
            setOnClickListener {
                val found = allApps.firstOrNull { app ->
                    val p = app.packageName.lowercase()
                    val l = app.label.lowercase()
                    keywords.any { p.contains(it) || l.contains(it) }
                }
                if (found != null) launchAppFromDex(found)
                else Toast.makeText(hostContext, "Mở ngăn kéo ứng dụng để chọn $label", Toast.LENGTH_SHORT).show()
            }
        }
        folderRow.addView(quickFolderCard("📂  Tải xuống / Tệp", listOf("myfiles", "files", "documentsui", "tệp")))
        folderRow.addView(quickFolderCard("🖼  Bộ sưu tập / Ảnh chụp", listOf("gallery", "photos", "bộ sưu tập")))
        searchPopupOverlay.addView(folderRow)

        // Thanh nhập Tìm kiếm viên thuốc ở đáy (gõ trực tiếp từ bàn phím USB/Bluetooth hoặc bấm mở bàn phím nổi!)
        val searchBar = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            tag = "search_bar"
            setPadding(dp(16), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            setOnClickListener {
                if (!currentPeripherals.hasKeyboard) {
                    FlipControlAccessibilityService.toggleFloatingKeyboard(externalDisplay.displayId)
                }
            }
        }
        searchInputText = TextView(uiContext).apply {
            text = "Tìm kiếm ứng dụng... (gõ phím USB / Bluetooth)"
            textSize = 13f
            tag = "search_hint"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        searchClearBtn = TextView(uiContext).apply {
            text = "✕"
            textSize = 13f
            tag = "text_primary"
            visibility = View.GONE
            setPadding(dp(8), dp(2), dp(4), dp(2))
            setOnClickListener {
                liveSearchQuery = ""
                updateSearchQueryUi()
            }
        }
        searchBar.addView(searchInputText)
        searchBar.addView(searchClearBtn)
        searchPopupOverlay.addView(searchBar)

        applyThemeToDynamicPopups()
    }

    // =========================================================================
    // POPUP 2: NGĂN KÉO ỨNG DỤNG CĂN GIỮA ONE UI 8 (KHỚP ẢNH MẪU 2 & 5!)
    // =========================================================================

    private fun buildAppsDrawerOverlay() {
        appsDrawerOverlay = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(18), dp(14), dp(18), dp(14))
            setOnClickListener { /* Giữ menu mở */ }
        }

        // Hàng tab trên cùng: Cá nhân | Đã ghim + Chế độ cửa sổ gọn
        val topBar = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val tabsGroup = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        drawerTabPersonal = TextView(uiContext).apply {
            text = "Cá nhân"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(12), dp(5), dp(12), dp(6))
            setOnClickListener {
                filterPinnedOnly = false
                updateDrawerTabsVisual()
                renderAppsDrawerGrid()
            }
        }
        drawerTabPinned = TextView(uiContext).apply {
            text = "Đã ghim"
            textSize = 13f
            setPadding(dp(12), dp(5), dp(12), dp(6))
            setOnClickListener {
                filterPinnedOnly = true
                updateDrawerTabsVisual()
                renderAppsDrawerGrid()
            }
        }
        tabsGroup.addView(drawerTabPersonal)
        tabsGroup.addView(drawerTabPinned)
        topBar.addView(tabsGroup)

        // Các nút chọn chế độ cửa sổ (Toàn màn / Cửa sổ nổi / Trái / Phải) ngay góc trên phải ngăn kéo!
        placementChipMap.clear()
        DexWindowPlacement.entries.forEach { mode ->
            val shortLabel = when (mode) {
                DexWindowPlacement.FULLSCREEN -> "Toàn màn"
                DexWindowPlacement.FLOATING -> "Cửa sổ"
                DexWindowPlacement.LEFT_HALF -> "Trái"
                DexWindowPlacement.RIGHT_HALF -> "Phải"
            }
            val chip = TextView(uiContext).apply {
                text = shortLabel
                textSize = 10f
                setTextColor(Color.WHITE)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(4) }
                background = pillBg(if (mode == currentPlacement) "#2563EB" else "#334155", 12)
                setOnClickListener {
                    currentPlacement = mode
                    placementChipMap.forEach { (m, v) ->
                        v.background = pillBg(if (m == currentPlacement) "#2563EB" else "#334155", 12)
                    }
                    Toast.makeText(hostContext, "Kiểu cửa sổ DeX: ${mode.label}", Toast.LENGTH_SHORT).show()
                }
            }
            placementChipMap[mode] = chip
            topBar.addView(chip)
        }
        appsDrawerOverlay.addView(topBar)

        // Lưới ứng dụng cuộn dọc 7 cột chuẩn One UI 8 DeX (Images 2 & 5!)
        val appsScroll = ScrollView(uiContext).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        appsDrawerGrid = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
        }
        appsScroll.addView(appsDrawerGrid)
        appsDrawerOverlay.addView(appsScroll)

        // Thanh Search nằm ở cạnh ĐÁY của Ngăn kéo Ứng dụng (khớp chính xác Ảnh 2 & Ảnh 5!)
        val bottomSearch = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            tag = "search_bar"
            setPadding(dp(16), dp(9), dp(14), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            setOnClickListener {
                if (!currentPeripherals.hasKeyboard) {
                    FlipControlAccessibilityService.toggleFloatingKeyboard(externalDisplay.displayId)
                }
            }
        }
        drawerSearchDisplay = TextView(uiContext).apply {
            text = "Tìm kiếm ứng dụng..."
            textSize = 12.5f
            tag = "search_hint"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val kbShortcut = TextView(uiContext).apply {
            text = "⌨"
            textSize = 13f
            tag = "text_primary"
            setPadding(dp(8), 0, 0, 0)
            setOnClickListener { FlipControlAccessibilityService.toggleFloatingKeyboard(externalDisplay.displayId) }
        }
        bottomSearch.addView(drawerSearchDisplay)
        bottomSearch.addView(kbShortcut)
        appsDrawerOverlay.addView(bottomSearch)

        updateDrawerTabsVisual()
        applyThemeToDynamicPopups()
    }

    private fun updateDrawerTabsVisual() {
        val activeColor = if (darkPanelMode) Color.WHITE else Color.parseColor("#111827")
        val inactiveColor = if (darkPanelMode) Color.parseColor("#94A3B8") else Color.parseColor("#64748B")
        drawerTabPersonal.setTextColor(if (!filterPinnedOnly) activeColor else inactiveColor)
        drawerTabPersonal.setTypeface(null, if (!filterPinnedOnly) Typeface.BOLD else Typeface.NORMAL)
        drawerTabPinned.setTextColor(if (filterPinnedOnly) activeColor else inactiveColor)
        drawerTabPinned.setTypeface(null, if (filterPinnedOnly) Typeface.BOLD else Typeface.NORMAL)
    }

    // =========================================================================
    // POPUP 3: ONE UI 8 QUICK SETTINGS GÓC DƯỚI PHẢI (KHỚP ẢNH MẪU 4!)
    // =========================================================================

    private fun buildQuickPanelOverlay() {
        quickPanelOverlay = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F51C1E22"))
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), Color.parseColor("#28FFFFFF"))
            }
            setOnClickListener { /* Nuốt click */ }
        }

        // HÀNG 1: 2 thẻ viên thuốc lớn Wi-Fi & Bluetooth (exact match Ảnh 4!)
        val topPillsRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        fun makeWideTogglePill(
            glyph: String,
            title: String,
            subRef: (TextView) -> Unit,
            onClick: () -> Unit
        ): LinearLayout {
            val pill = LinearLayout(uiContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(9), dp(10), dp(9))
                background = pillBg("#2A2D33", 26)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(4), 0, dp(4), 0)
                }
                setOnClickListener { onClick() }
            }
            val iconCircle = TextView(uiContext).apply {
                text = glyph
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#111827"))
                background = pillBg("#F8FAFC", 18)
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(8) }
            }
            val textCol = LinearLayout(uiContext).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(TextView(uiContext).apply {
                text = title
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                maxLines = 1
            })
            val sub = TextView(uiContext).apply {
                text = "Đang kiểm tra"
                textSize = 9.5f
                setTextColor(Color.parseColor("#9CA3AF"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            subRef(sub)
            textCol.addView(sub)
            pill.addView(iconCircle)
            pill.addView(textCol)
            return pill
        }

        qsWifiPill = makeWideTogglePill("◔", "Wi-Fi", { qsWifiSub = it }) {
            quickActions.toggleWifiDirect(onRefreshed = { refreshStatusAsync() })
        }
        qsBtPill = makeWideTogglePill("ᛒ", "Bluetooth", { qsBtSub = it }) {
            quickActions.toggleBluetoothDirect(onRefreshed = { refreshStatusAsync() })
        }
        topPillsRow.addView(qsWifiPill)
        topPillsRow.addView(qsBtPill)
        quickPanelOverlay.addView(topPillsRow)

        // HÀNG 2: Khối bo tròn chứa lưới nút tròn TUỲ CHỈNH THÊM/BỚT công cụ One UI 9 (hoạt động ngầm, không chuyển Cài đặt!)
        val gridCard = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(10))
            background = pillBg("#26292E", 24)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        val gridHeader = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(6))
        }
        gridHeader.addView(TextView(uiContext).apply {
            text = "Công cụ thanh tác vụ DeX"
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#9CA3AF"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        qsEditToolsBtn = TextView(uiContext).apply {
            text = "+ / − Công cụ"
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = pillBg("#313744", 12)
            setOnClickListener {
                qsEditingTools = !qsEditingTools
                qsEditToolsBtn.text = if (qsEditingTools) "Xong ✓" else "+ / − Công cụ"
                qsEditToolsBtn.background = pillBg(if (qsEditingTools) "#2563EB" else "#313744", 12)
                qsEditToolsBtn.setTextColor(Color.WHITE)
                qsEditToolsContainer.visibility = if (qsEditingTools) View.VISIBLE else View.GONE
                if (qsEditingTools) renderDexToolsEditor()
            }
        }
        gridHeader.addView(qsEditToolsBtn)
        gridCard.addView(gridHeader)

        qsEditToolsContainer = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(2), dp(2), dp(2), dp(8))
        }
        gridCard.addView(qsEditToolsContainer)

        qsDynamicGridContainer = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
        }
        gridCard.addView(qsDynamicGridContainer)
        quickPanelOverlay.addView(gridCard)
        renderDexQuickTilesGrid()

        // HÀNG 3: Chỉnh Âm lượng bằng nút Tăng/Giảm (− / +) siêu gọn, dễ bấm chuẩn chuột PC!
        val volCard = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(10), dp(8))
            background = pillBg("#26292E", 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        qsVolLabel = TextView(uiContext).apply {
            text = "🔊 Âm lượng: ${(currentToggleState.mediaVolumeFraction * 100).toInt()}%"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E5E7EB"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        fun volStepBtn(label: String, delta: Float): TextView = TextView(uiContext).apply {
            text = label
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = pillBg("#3A3F49", 15)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(30)).apply { marginStart = dp(16) }
            setOnClickListener {
                val nextFrac = (currentToggleState.mediaVolumeFraction + delta).coerceIn(0f, 1f)
                quickActions.setMediaVolumeFraction(nextFrac)
                currentToggleState = currentToggleState.copy(mediaVolumeFraction = nextFrac)
                qsVolLabel.text = "🔊 Âm lượng: ${(nextFrac * 100).toInt()}%"
            }
        }
        volCard.addView(qsVolLabel)
        volCard.addView(volStepBtn("−", -0.1f))
        volCard.addView(volStepBtn("+", 0.1f))
        quickPanelOverlay.addView(volCard)

        // HÀNG 4: Chỉnh nhanh DPI & Cỡ Taskbar gọn đẹp (bấm − / + tức thì!)
        val tuneRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = pillBg("#26292E", 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        fun stepBtn(t: String, onTap: () -> Unit): TextView = TextView(uiContext).apply {
            text = t
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = pillBg("#3A3F49", 14)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(28)).apply { setMargins(dp(8), 0, dp(8), 0) }
            setOnClickListener { onTap() }
        }
        qsDpiLabel = TextView(uiContext).apply {
            text = "DPI ${currentSettings.desktopDpi}"
            textSize = 10.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        tuneRow.addView(qsDpiLabel)
        tuneRow.addView(stepBtn("−") { adjustDexDpi(-16) })
        tuneRow.addView(stepBtn("+") { adjustDexDpi(16) })
        quickPanelOverlay.addView(tuneRow)

        val taskTuneRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = pillBg("#26292E", 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        qsTaskLabel = TextView(uiContext).apply {
            text = "Cỡ Taskbar: ${currentSettings.taskScalePercent}%"
            textSize = 10.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        taskTuneRow.addView(qsTaskLabel)
        taskTuneRow.addView(stepBtn("−") { adjustTaskScale(-8) })
        taskTuneRow.addView(stepBtn("+") { adjustTaskScale(8) })
        quickPanelOverlay.addView(taskTuneRow)

        // HÀNG 4.5: Tăng/giảm kích thước Icon trong suốt trực tiếp trên DeX + đổi hình nền One UI 9!
        val iconTuneRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = pillBg("#26292E", 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        qsIconSizeLabel = TextView(uiContext).apply {
            text = "Cỡ Icon: ${currentSettings.iconScalePercent}%"
            textSize = 10f
            setTextColor(Color.parseColor("#CBD5E1"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val wpChip = TextView(uiContext).apply {
            text = "🖼 Hình nền"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = pillBg("#313744", 12)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
            setOnClickListener { cycleDexWallpaper() }
        }
        iconTuneRow.addView(qsIconSizeLabel)
        iconTuneRow.addView(stepBtn("−") { adjustIconScale(-10) })
        iconTuneRow.addView(stepBtn("+") { adjustIconScale(10) })
        iconTuneRow.addView(wpChip)
        quickPanelOverlay.addView(iconTuneRow)

        // HÀNG 5: Ngõ ra âm thanh (Media output — giống ảnh 4!) + Chuột/Phím USB & Bluetooth
        val bottomRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val mediaOutBtn = TextView(uiContext).apply {
            text = "◎ Ngõ ra âm thanh"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(9), dp(8), dp(9))
            background = pillBg("#2A2D33", 20)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) }
            setOnClickListener { quickActions.openSoundOutputSettings() }
        }
        qsPeripheralsChip = TextView(uiContext).apply {
            text = "🖱 ${currentPeripherals.shortSummaryVi()}"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#93C5FD"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8), dp(9), dp(8), dp(9))
            background = pillBg("#2A2D33", 20)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f).apply { marginStart = dp(4) }
            setOnClickListener { quickActions.openBluetoothDetail() }
        }
        bottomRow.addView(mediaOutBtn)
        bottomRow.addView(qsPeripheralsChip)
        quickPanelOverlay.addView(bottomRow)

        // HÀNG 5.5 (V1.1.1): One UI 9 DeX Pro — Nhiệt/RAM SD 8 Gen 2, 1080p/2K, Chia cửa sổ Freeform & Tự ẩn Taskbar!
        val proDexCard = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = pillBg("#20242E", 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val thermalSnap = SnapdragonThermalRamGovernor.state.value
        val proHeader = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        proHeader.addView(TextView(uiContext).apply {
            text = "SD8G2: ${thermalSnap.shortBadgeVi}"
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (thermalSnap.reducedEffects) Color.parseColor("#FDE047") else Color.parseColor("#6EE7B7"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        lateinit var autoHideChip: TextView
        autoHideChip = TextView(uiContext).apply {
            fun syncLabel() {
                val on = currentSettings.autoHideDexTaskbar
                text = if (on) "Ẩn Bar: BẬT" else "Ẩn Bar: TẮT"
                setTextColor(if (on) Color.parseColor("#052E16") else Color.parseColor("#CBD5E1"))
                background = pillBg(if (on) "#34D399" else "#333A4A", 12)
            }
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            syncLabel()
            setOnClickListener {
                val next = currentSettings.copy(autoHideDexTaskbar = !currentSettings.autoHideDexTaskbar)
                currentSettings = next
                appRepository.savePixdeskSettings(next)
                syncLabel()
                Toast.makeText(
                    hostContext,
                    if (next.autoHideDexTaskbar) "Đã BẬT Tự động ẩn Taskbar One UI 9" else "Đã TẮT Tự động ẩn Taskbar",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        proHeader.addView(autoHideChip)
        proDexCard.addView(proHeader)

        fun miniProChip(label: String, bgHex: String, onTap: () -> Unit): TextView = TextView(uiContext).apply {
            text = label
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(6), dp(4), dp(6))
            background = pillBg(bgHex, 12)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(4)
            }
            setOnClickListener { onTap() }
        }

        // Dòng độ phân giải 1080p / 2K / Gốc EDID
        val resRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        }
        DexResolutionPreset.entries.forEach { preset ->
            val selected = currentSettings.dexResolutionPreset == preset.id
            resRow.addView(miniProChip(preset.label, if (selected) "#2563EB" else "#2F3545") {
                val next = currentSettings.copy(dexResolutionPreset = preset.id)
                currentSettings = next
                appRepository.savePixdeskSettings(next)
                DexFreeformWindowManager.applyExternalResolutionAsync(hostContext, externalDisplay.displayId, preset) { _, msg ->
                    Toast.makeText(hostContext, msg, Toast.LENGTH_SHORT).show()
                }
            })
        }
        proDexCard.addView(resRow)

        // Dòng chia cửa sổ Freeform & Chế độ làm việc 1 chạm
        val snapRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        }
        snapRow.addView(miniProChip("◧ Trái", "#1E3A5F") {
            hideAllPopups()
            DexFreeformWindowManager.snapTopTaskOnExternalAsync(hostContext, externalDisplay.displayId, OneUi9SnapMode.SNAP_LEFT_HALF) { _, m ->
                Toast.makeText(hostContext, m, Toast.LENGTH_SHORT).show()
            }
        })
        snapRow.addView(miniProChip("◨ Phải", "#1E3A5F") {
            hideAllPopups()
            DexFreeformWindowManager.snapTopTaskOnExternalAsync(hostContext, externalDisplay.displayId, OneUi9SnapMode.SNAP_RIGHT_HALF) { _, m ->
                Toast.makeText(hostContext, m, Toast.LENGTH_SHORT).show()
            }
        })
        snapRow.addView(miniProChip("⬜ Full", "#1E3A5F") {
            hideAllPopups()
            DexFreeformWindowManager.snapTopTaskOnExternalAsync(hostContext, externalDisplay.displayId, OneUi9SnapMode.MAXIMIZE_ABOVE_TASKBAR) { _, m ->
                Toast.makeText(hostContext, m, Toast.LENGTH_SHORT).show()
            }
        })
        snapRow.addView(miniProChip("✦ Làm việc", "#4C1D95") {
            hideAllPopups()
            DexFreeformWindowManager.runMultiStepWorkflowAsync(hostContext, externalDisplay.displayId, "work_mode", quickActions) { _, m ->
                Toast.makeText(hostContext, m, Toast.LENGTH_LONG).show()
            }
        })
        proDexCard.addView(snapRow)
        quickPanelOverlay.addView(proDexCard)

        // HÀNG 6: Cập nhật tự động Pixdesk & Thoát DeX
        val footerRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        qsUpdateBtn = TextView(uiContext).apply {
            text = "Cập nhật Pixdesk"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = pillBg("#2A2D33", 18)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f).apply { marginEnd = dp(4) }
            setOnClickListener { handleDexUpdateButtonClick() }
        }
        val exitBtn = TextView(uiContext).apply {
            text = "Thoát DeX"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#FCA5A5"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = pillBg("#3F181C", 18)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.85f).apply { marginStart = dp(4) }
            setOnClickListener { hideAllPopups(); onExitDesktop() }
        }
        footerRow.addView(qsUpdateBtn)
        footerRow.addView(exitBtn)
        quickPanelOverlay.addView(footerRow)
    }

    private fun adjustDexDpi(delta: Int) {
        val nextDpi = (currentSettings.desktopDpi + delta).coerceIn(160, 360)
        val next = currentSettings.copy(desktopDpi = nextDpi)
        currentSettings = next
        appRepository.savePixdeskSettings(next)
        qsDpiLabel.text = "DPI $nextDpi"
        applyLiveScaleUpdates()
        WirelessAdbEngine.applyDisplayDensityAsync(externalDisplay.displayId, nextDpi)
    }

    private fun adjustTaskScale(delta: Int) {
        val nextTask = (currentSettings.taskScalePercent + delta).coerceIn(70, 140)
        val next = currentSettings.copy(taskScalePercent = nextTask)
        currentSettings = next
        appRepository.savePixdeskSettings(next)
        qsTaskLabel.text = "Bar $nextTask%"
        applyLiveScaleUpdates()
        FlipControlAccessibilityService.syncCoverConfig()
    }

    private fun adjustIconScale(delta: Int) {
        val nextIcon = (currentSettings.iconScalePercent + delta).coerceIn(50, 160)
        val next = currentSettings.copy(iconScalePercent = nextIcon)
        currentSettings = next
        appRepository.savePixdeskSettings(next)
        if (::qsIconSizeLabel.isInitialized) {
            qsIconSizeLabel.text = "Cỡ Icon: $nextIcon%"
        }
        applyLiveScaleUpdates()
        FlipControlAccessibilityService.syncCoverConfig()
    }

    private fun toggleDexDarkMode() {
        darkPanelMode = !darkPanelMode
        applyThemeToDynamicPopups()
        updateDrawerTabsVisual()
        renderAppsDrawerGrid()
        renderSearchSuggestedApps()
        applyStatusState(currentToggleState)
    }

    private fun applyThemeToDynamicPopups() {
        val sheetBg = if (darkPanelMode) "#F41E2024" else "#F2E4E6EB"
        val sheetStroke = if (darkPanelMode) "#2EFFFFFF" else "#1F000000"
        val innerCardBg = if (darkPanelMode) "#2A2D33" else "#F2F3F6"
        val searchBg = if (darkPanelMode) "#343840" else "#FFFFFF"
        val chipBg = if (darkPanelMode) "#373B44" else "#E2E4EA"
        val primaryText = if (darkPanelMode) Color.WHITE else Color.parseColor("#111827")
        val hintText = if (darkPanelMode) Color.parseColor("#9CA3AF") else Color.parseColor("#6B7280")

        if (::searchPopupOverlay.isInitialized) {
            searchPopupOverlay.background = GradientDrawable().apply {
                setColor(Color.parseColor(sheetBg))
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), Color.parseColor(sheetStroke))
            }
            applyStyleTree(searchPopupOverlay, innerCardBg, searchBg, chipBg, primaryText, hintText)
        }
        if (::appsDrawerOverlay.isInitialized) {
            appsDrawerOverlay.background = GradientDrawable().apply {
                setColor(Color.parseColor(sheetBg))
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), Color.parseColor(sheetStroke))
            }
            applyStyleTree(appsDrawerOverlay, innerCardBg, searchBg, chipBg, primaryText, hintText)
        }
    }

    private fun applyStyleTree(
        view: View,
        innerCardBg: String,
        searchBg: String,
        chipBg: String,
        primaryText: Int,
        hintText: Int
    ) {
        when (view.tag) {
            "inner_card" -> view.background = pillBg(innerCardBg, 20)
            "inner_card_text" -> {
                view.background = pillBg(innerCardBg, 18)
                (view as? TextView)?.setTextColor(primaryText)
            }
            "search_bar" -> view.background = pillBg(searchBg, 24)
            "topic_chip" -> {
                view.background = pillBg(chipBg, 16)
                (view as? TextView)?.setTextColor(primaryText)
            }
            "text_primary" -> (view as? TextView)?.setTextColor(primaryText)
            "search_hint" -> (view as? TextView)?.setTextColor(if (liveSearchQuery.isBlank()) hintText else primaryText)
        }
        if (view is LinearLayout) {
            for (i in 0 until view.childCount) {
                applyStyleTree(view.getChildAt(i), innerCardBg, searchBg, chipBg, primaryText, hintText)
            }
        }
    }

    private fun buildNotificationPanelOverlay() {
        notifPanelOverlay = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F51C1E22"))
                cornerRadius = dp(26).toFloat()
                setStroke(dp(1), Color.parseColor("#2AFFFFFF"))
            }
            setOnClickListener { /* Nuốt click */ }
        }
        val header = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        header.addView(TextView(uiContext).apply {
            text = "Thông báo"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(uiContext).apply {
            text = "Xoá tất cả"
            textSize = 11f
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(dp(8), dp(4), dp(4), dp(4))
            setOnClickListener { PixdeskNotificationListenerService.dismissAllNotifications() }
        })
        notifPanelOverlay.addView(header)

        val scroll = ScrollView(uiContext).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        notifListContainer = LinearLayout(uiContext).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(notifListContainer)
        notifPanelOverlay.addView(scroll)
    }

    private fun renderNotificationsPanel(items: List<PixdeskNotificationItem>) {
        if (!::notifListContainer.isInitialized) return
        if (::taskbarNotifDot.isInitialized) {
            taskbarNotifDot.badgeCount = items.size
        }
        notifListContainer.removeAllViews()
        if (items.isEmpty()) {
            notifListContainer.addView(TextView(uiContext).apply {
                text = "Không có thông báo mới"
                textSize = 12f
                setTextColor(Color.parseColor("#9CA3AF"))
                gravity = Gravity.CENTER
                setPadding(0, dp(36), 0, dp(36))
            })
            return
        }
        items.take(10).forEach { n ->
            val card = LinearLayout(uiContext).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(9), dp(12), dp(9))
                background = pillBg("#2A2D33", 16)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener { PixdeskNotificationListenerService.dismissNotification(n.key) }
            }
            card.addView(TextView(uiContext).apply {
                text = "${n.appName} · ${n.title}"
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            if (n.text.isNotBlank()) {
                card.addView(TextView(uiContext).apply {
                    text = n.text
                    textSize = 10.5f
                    setTextColor(Color.parseColor("#CBD5E1"))
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            notifListContainer.addView(card)
        }
    }

    // =========================================================================
    // THANH TASKBAR ONE UI 8 SAMSUNG DeX (KHỚP 100% 5 ẢNH MẪU!)
    // Trái: [III ○ <] · Giữa: [🔍 ⋮⋮⋮ App ghim | App mở] · Phải: [📷 🔊 💬 | Wi-Fi Pin 96 | Giờ/Ngày]
    // =========================================================================

    private fun buildOneUi8Taskbar(): FrameLayout {
        val bar = FrameLayout(uiContext).apply {
            setPadding(dp(12), 0, dp(14), 0)
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#EB0E1628"), Color.parseColor("#F5070B16"))
            ).apply {
                cornerRadius = taskDp(24).toFloat()
                setStroke(dp(1), Color.parseColor("#58FFFFFF"))
            }
        }

        // Nút biểu tượng vector sắc nét chuẩn Samsung Galaxy S24 Ultra One UI 9 DeX
        fun glyphBtn(glyph: DexGlyph, label: String, onClick: () -> Unit): DexGlyphView = DexGlyphView(uiContext, glyph).apply {
            layoutParams = LinearLayout.LayoutParams(taskDp(44), taskDp(44))
            background = DexGlyphView.pressableBackground(taskDp(14).toFloat())
            isClickable = true
            contentDescription = label
            setOnClickListener { onClick() }
        }

        // 1. BÊN TRÁI CHUẨN S24 ULTRA: [9 chấm Ứng dụng] [Tìm kiếm] | [Đa nhiệm] [Trang chủ] [Quay lại]
        val leftCluster = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        taskbarAppsBtn = NineDotsIconView(uiContext).apply {
            layoutParams = LinearLayout.LayoutParams(taskDp(38), taskDp(38)).apply { marginEnd = dp(4) }
            setOnClickListener { toggleAppsDrawer() }
        }
        taskbarSearchBtn = SearchLensIconView(uiContext).apply {
            layoutParams = LinearLayout.LayoutParams(taskDp(38), taskDp(38)).apply { marginEnd = dp(4) }
            setOnClickListener { toggleSearchPopup() }
        }
        leftCluster.addView(taskbarAppsBtn)
        leftCluster.addView(taskbarSearchBtn)
        leftCluster.addView(View(uiContext).apply {
            setBackgroundColor(Color.parseColor("#33FFFFFF"))
            layoutParams = LinearLayout.LayoutParams(dp(1), taskDp(20)).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
        })
        leftCluster.addView(glyphBtn(DexGlyph.RECENTS, "Đa nhiệm") { FlipControlAccessibilityService.performRecents(externalDisplay.displayId) })
        leftCluster.addView(glyphBtn(DexGlyph.HOME, "Màn hình chính") { showDesktopFromTouchpad() })
        leftCluster.addView(glyphBtn(DexGlyph.BACK, "Quay lại") { handleBackFromRemote() })
        bar.addView(
            leftCluster,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.START or Gravity.CENTER_VERTICAL
            )
        )

        // 2. CHÍNH GIỮA: App ghim + App đang chạy to rõ 40dp với vạch sáng cyan S24 Ultra!
        val centerCluster = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val appsScroll = HorizontalScrollView(uiContext).apply {
            isHorizontalScrollBarEnabled = false
        }
        taskbarAppsRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        appsScroll.addView(taskbarAppsRow)
        centerCluster.addView(appsScroll)

        bar.addView(
            centerCluster,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        // 3. BÊN PHẢI: [✦ Alily AI] [Chụp màn] [Phím ảo] [Loa] [Thông báo] | [Wi-Fi Pin 96] | [Giờ / Ngày]
        val rightCluster = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun vDivider(): View = View(uiContext).apply {
            setBackgroundColor(Color.parseColor("#33FFFFFF"))
            layoutParams = LinearLayout.LayoutParams(dp(1), taskDp(20)).apply {
                marginStart = dp(5)
                marginEnd = dp(5)
            }
        }

        val alilyPill = TextView(uiContext).apply {
            text = "✦"
            textSize = 14f * taskScaleFactor()
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#7DD3FC"))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#382563EB"))
                cornerRadius = taskDp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#6638BDF8"))
            }
            layoutParams = LinearLayout.LayoutParams(taskDp(36), taskDp(34)).apply { marginEnd = dp(4) }
            setOnClickListener { openAlilyAiOnDex() }
        }
        rightCluster.addView(alilyPill)

        rightCluster.addView(glyphBtn(DexGlyph.SCREENSHOT, "Chụp màn hình") {
            hideAllPopups()
            mainHandler.postDelayed({ FlipControlAccessibilityService.performTakeScreenshot() }, 160L)
        })
        taskbarKbBtn = glyphBtn(DexGlyph.KEYBOARD, "Bàn phím ảo") {
            FlipControlAccessibilityService.toggleFloatingKeyboard(externalDisplay.displayId)
        }
        rightCluster.addView(taskbarKbBtn)
        rightCluster.addView(glyphBtn(DexGlyph.VOLUME, "Bảng điều khiển nhanh") { toggleQuickPanel() })
        taskbarNotifDot = glyphBtn(DexGlyph.NOTIFICATIONS, "Thông báo") { toggleNotificationPanel() }
        rightCluster.addView(taskbarNotifDot)
        rightCluster.addView(vDivider())

        val statusBox = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(2), dp(6), dp(2))
            background = DexGlyphView.pressableBackground(taskDp(14).toFloat())
            isClickable = true
            setOnClickListener { toggleQuickPanel() }
        }
        taskbarBtGlyph = DexGlyphView(uiContext, DexGlyph.BLUETOOTH).apply {
            glyphScale = 0.6f
            layoutParams = LinearLayout.LayoutParams(taskDp(18), taskDp(26))
            visibility = View.GONE
        }
        taskbarNetGlyph = DexGlyphView(uiContext, DexGlyph.WIFI).apply {
            glyphScale = 0.62f
            layoutParams = LinearLayout.LayoutParams(taskDp(22), taskDp(26))
        }
        taskbarPeripheralIcon = TextView(uiContext).apply {
            text = ""
            textSize = 11.5f * taskScaleFactor()
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(0, 0, dp(5), 0)
            visibility = View.GONE
        }
        taskbarWifiText = TextView(uiContext).apply {
            text = ""
            textSize = 10.5f * taskScaleFactor()
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(2), 0, dp(6), 0)
        }
        // Biểu tượng Pin viên thuốc trắng đặc trưng One UI 7/8 (exact match Images 1–4!)
        taskbarBatteryPill = TextView(uiContext).apply {
            text = "96"
            textSize = 10f * taskScaleFactor()
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setPadding(dp(7), dp(1), dp(7), dp(1))
            background = pillBg("#F8FAFC", 10)
        }
        statusBox.addView(taskbarPeripheralIcon)
        statusBox.addView(taskbarBtGlyph)
        statusBox.addView(taskbarNetGlyph)
        statusBox.addView(taskbarWifiText)
        statusBox.addView(taskbarBatteryPill)
        rightCluster.addView(statusBox)
        rightCluster.addView(vDivider())

        taskbarClockDate = TextView(uiContext).apply {
            text = "11:57\nCN, 19/12"
            textSize = 10f * taskScaleFactor()
            setTextColor(Color.WHITE)
            gravity = Gravity.END
            setPadding(dp(3), 0, dp(2), 0)
            setOnClickListener { toggleQuickPanel() }
        }
        rightCluster.addView(taskbarClockDate)

        bar.addView(
            rightCluster,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.END or Gravity.CENTER_VERTICAL
            )
        )

        return bar
    }

    private fun buildRightClickMenuOverlay() {
        rightClickMenuOverlay = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F51C1E22"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#32FFFFFF"))
            }
            setOnClickListener { /* Giữ menu mở */ }
        }

        fun menuItem(label: String, danger: Boolean = false, onClick: () -> Unit): TextView = TextView(uiContext).apply {
            text = label
            textSize = 12f
            setTextColor(if (danger) Color.parseColor("#FCA5A5") else Color.WHITE)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setOnClickListener {
                rightClickMenuOverlay.visibility = View.GONE
                onClick()
            }
        }

        rightClickMenuOverlay.addView(menuItem("🔍 Tìm kiếm nhanh (Win+S)") { toggleSearchPopup() })
        rightClickMenuOverlay.addView(menuItem("⋮⋮⋮ Tất cả ứng dụng (Win)") { toggleAppsDrawer() })
        rightClickMenuOverlay.addView(menuItem("⚙ Cài đặt nhanh One UI 9") { toggleQuickPanel() })
        rightClickMenuOverlay.addView(menuItem("🖱 Ghép chuột / bàn phím Bluetooth") { quickActions.openBluetoothDetail() })
        rightClickMenuOverlay.addView(menuItem("⌨ Bật/tắt Bàn phím ảo (EN/VI Telex)") {
            FlipControlAccessibilityService.toggleFloatingKeyboard(externalDisplay.displayId)
        })
        rightClickMenuOverlay.addView(menuItem("🖼 Đổi hình nền One UI 9 DeX") { cycleDexWallpaper() })
        rightClickMenuOverlay.addView(menuItem("✕ Thoát chế độ DeX", danger = true) { onExitDesktop() })
    }

    private fun isAnyPopupOpen(): Boolean =
        searchPopupOverlay.visibility == View.VISIBLE ||
            appsDrawerOverlay.visibility == View.VISIBLE ||
            quickPanelOverlay.visibility == View.VISIBLE ||
            notifPanelOverlay.visibility == View.VISIBLE ||
            rightClickMenuOverlay.visibility == View.VISIBLE

    private fun cycleDexWallpaper() {
        val cur = appRepository.loadPixdeskSettings()
        val list = PixdeskWallpaperPreset.entries
        val nextPreset = list[(list.indexOf(cur.wallpaperPreset) + 1) % list.size]
        val updated = cur.copy(wallpaperPreset = nextPreset, customWallpaperUri = null)
        currentSettings = updated
        appRepository.savePixdeskSettings(updated)
        loadWallpaperAsync()
    }

    private fun toggleSearchPopup() {
        val opening = searchPopupOverlay.visibility != View.VISIBLE
        hideAllPopups()
        if (opening) {
            searchPopupOverlay.visibility = View.VISIBLE
            renderSearchSuggestedApps()
            rootLayout.requestFocus()
        }
    }

    private fun toggleAppsDrawer() {
        val opening = appsDrawerOverlay.visibility != View.VISIBLE
        hideAllPopups()
        if (opening) {
            appsDrawerOverlay.visibility = View.VISIBLE
            renderAppsDrawerGrid()
            rootLayout.requestFocus()
        }
    }

    private fun toggleQuickPanel() {
        val opening = quickPanelOverlay.visibility != View.VISIBLE
        hideAllPopups()
        if (opening) {
            quickPanelOverlay.visibility = View.VISIBLE
            quickPanelOverlay.alpha = 0f
            quickPanelOverlay.translationY = dp(36).toFloat()
            quickPanelOverlay.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(180L)
                .start()
        }
    }

    private fun toggleNotificationPanel() {
        val opening = notifPanelOverlay.visibility != View.VISIBLE
        hideAllPopups()
        if (opening) notifPanelOverlay.visibility = View.VISIBLE
    }

    fun toggleStartMenuFromTouchpad() {
        if (!isShowingProvider()) return
        mainHandler.post { toggleAppsDrawer() }
    }

    fun toggleSearchFromTouchpad() {
        if (!isShowingProvider()) return
        mainHandler.post { toggleSearchPopup() }
    }

    fun showDesktopFromTouchpad() {
        if (!isShowingProvider()) return
        mainHandler.post {
            hideAllPopups()
            if (::dexPcWindowOverlay.isInitialized) {
                dexPcWindowOverlay.visibility = View.GONE
            }
        }
    }

    fun toggleQuickPanelFromTouchpad() {
        if (!isShowingProvider()) return
        mainHandler.post { toggleQuickPanel() }
    }

    fun toggleNotificationsFromTouchpad() {
        if (!isShowingProvider()) return
        mainHandler.post { toggleNotificationPanel() }
    }

    fun handleBackFromRemote(): Boolean {
        if (!isShowingProvider()) return false
        mainHandler.post {
            when {
                isAnyPopupOpen() -> hideAllPopups()
                ::dexPcWindowOverlay.isInitialized && dexPcWindowOverlay.visibility == View.VISIBLE -> {
                    val wv = dexWebView
                    if (wv != null && wv.visibility == View.VISIBLE && wv.canGoBack()) {
                        wv.goBack()
                    } else {
                        dexPcWindowOverlay.visibility = View.GONE
                    }
                }
                else -> FlipControlAccessibilityService.performBack(externalDisplay.displayId)
            }
        }
        return true
    }

    fun openAlilyAiOnDex() {
        hideAllPopups()
        openWebUrlInDexWindow("https://gemini.google.com", "Alily AI · One UI 9 DeX", null)
    }

    fun launchAppFromRemote(app: AppItem) {
        if (!isShowingProvider()) return
        mainHandler.post { launchAppFromDex(app) }
    }

    // =========================================================================
    // CỬA SỔ ỨNG DỤNG PC TÍCH HỢP CHẠY TRỰC TIẾP TRÊN GIAO DIỆN SAMSUNG DeX TV!
    // =========================================================================

    private fun buildDexPcWindowOverlay() {
        dexPcWindowOverlay = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FA0D1322"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#667DD3FC"))
            }
            setOnClickListener { /* Giữ cửa sổ PC đang mở */ }
        }

        // Thanh tiêu đề cửa sổ PC chuẩn Samsung Galaxy S24 Ultra DeX
        val titleBar = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#FF162036"), Color.parseColor("#FF0F172A"))
            ).apply {
                cornerRadii = floatArrayOf(dp(18).toFloat(), dp(18).toFloat(), dp(18).toFloat(), dp(18).toFloat(), 0f, 0f, 0f, 0f)
            }
            setPadding(dp(12), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44))
        }

        dexWinIconView = ImageView(uiContext).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) }
        }
        titleBar.addView(dexWinIconView)

        dexWinTitleView = TextView(uiContext).apply {
            text = "Pixdesk DeX"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(10)
            }
        }
        titleBar.addView(dexWinTitleView)

        fun navIconBtn(label: String, bgHex: String = "#26FFFFFF", onTap: () -> Unit): TextView = TextView(uiContext).apply {
            text = label
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = pillBg(bgHex, 8)
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(26)).apply { marginEnd = dp(5) }
            setOnClickListener { onTap() }
        }

        titleBar.addView(navIconBtn("←") {
            val wv = dexWebView
            if (wv != null && wv.canGoBack()) wv.goBack()
        })
        titleBar.addView(navIconBtn("→") {
            val wv = dexWebView
            if (wv != null && wv.canGoForward()) wv.goForward()
        })
        titleBar.addView(navIconBtn("↻") { dexWebView?.reload() })

        dexWinUrlView = TextView(uiContext).apply {
            text = "https://www.google.com"
            textSize = 11f
            setTextColor(Color.parseColor("#CBD5E1"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = pillBg("#1CFFFFFF", 12)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
                marginEnd = dp(8)
            }
            setOnClickListener { openWebUrlInDexWindow("https://www.google.com", "Google Tìm kiếm", null) }
        }
        titleBar.addView(dexWinUrlView)

        // Nút Ẩn xuống Taskbar
        titleBar.addView(navIconBtn("—") { dexPcWindowOverlay.visibility = View.GONE })
        // Nút Phóng to / Cửa sổ nổi
        dexWinMaximizeBtn = navIconBtn("❐") {
            dexWindowMaximized = !dexWindowMaximized
            applyDexWindowLayoutSize()
        }
        titleBar.addView(dexWinMaximizeBtn)
        // Nút Đóng cửa sổ
        titleBar.addView(navIconBtn("✕", "#CCDC2626") {
            dexPcWindowOverlay.visibility = View.GONE
            dexWebView?.loadUrl("about:blank")
            dexActiveWindowApp?.let { active -> runningApps.removeAll { it.packageName == active.packageName } }
            dexActiveWindowApp = null
            renderTaskbarApps(pickTaskbarPinnedApps())
        })

        dexPcWindowOverlay.addView(titleBar)

        dexWinBodyContainer = FrameLayout(uiContext).apply {
            setBackgroundColor(Color.parseColor("#FF0F131C"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        dexPcWindowOverlay.addView(dexWinBodyContainer)
    }

    private fun applyDexWindowLayoutSize() {
        val lp = dexPcWindowOverlay.layoutParams as? FrameLayout.LayoutParams ?: return
        if (dexWindowMaximized) {
            lp.width = FrameLayout.LayoutParams.MATCH_PARENT
            lp.height = FrameLayout.LayoutParams.MATCH_PARENT
            lp.gravity = Gravity.TOP or Gravity.START
            lp.setMargins(dp(8), dp(8), dp(8), taskDp(70))
            if (::dexWinMaximizeBtn.isInitialized) dexWinMaximizeBtn.text = "❐"
        } else {
            val w = (rootLayout.width * 0.82f).toInt().coerceAtLeast(dp(560))
            val h = ((rootLayout.height - taskDp(70)) * 0.84f).toInt().coerceAtLeast(dp(360))
            lp.width = w
            lp.height = h
            lp.gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
            lp.setMargins(0, dp(24), 0, taskDp(72))
            if (::dexWinMaximizeBtn.isInitialized) dexWinMaximizeBtn.text = "□"
        }
        dexPcWindowOverlay.layoutParams = lp
    }

    @Suppress("SetJavaScriptEnabled")
    private fun ensureDexWebView(): WebView? {
        dexWebView?.let { return it }
        val created = runCatching {
            val themed = ContextThemeWrapper(uiContext, android.R.style.Theme_Material_NoActionBar)
            WebView(themed)
        }.getOrElse {
            runCatching { WebView(hostContext.applicationContext) }.getOrNull()
        } ?: return null

        created.apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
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
                        dexWinCurrentUrl = u
                        mainHandler.post { if (::dexWinUrlView.isInitialized) dexWinUrlView.text = u }
                        return false // Giữ 100% bên trong cửa sổ DeX trên TV, KHÔNG mở sang điện thoại!
                    }
                    return true
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (!url.isNullOrBlank() && url != "about:blank") {
                        dexWinCurrentUrl = url
                        mainHandler.post { if (::dexWinUrlView.isInitialized) dexWinUrlView.text = url }
                    }
                }
            }
        }
        dexWebView = created
        dexWinBodyContainer.addView(created)
        return created
    }

    private fun openWebUrlInDexWindow(url: String, title: String, app: AppItem?) {
        hideAllPopups()
        dexActiveWindowApp = app
        dexWinTitleView.text = title
        dexWinUrlView.text = url
        dexWinCurrentUrl = url
        if (app?.iconBitmap != null) {
            dexWinIconView.setImageBitmap(app.iconBitmap)
            dexWinIconView.visibility = View.VISIBLE
        } else {
            dexWinIconView.visibility = View.GONE
        }
        dexWinInfoScroll?.visibility = View.GONE
        val wv = ensureDexWebView()
        if (wv != null) {
            wv.visibility = View.VISIBLE
            wv.loadUrl(url)
        }
        dexWindowMaximized = (currentPlacement == DexWindowPlacement.FULLSCREEN)
        applyDexWindowLayoutSize()
        dexPcWindowOverlay.visibility = View.VISIBLE
        if (app != null) {
            runningApps.removeAll { it.packageName == app.packageName }
            runningApps.add(0, app)
            renderTaskbarApps(pickTaskbarPinnedApps())
        }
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

    private fun openDexPcWindowForApp(app: AppItem, blockReason: String?) {
        val p = app.packageName.lowercase()
        if (p == "com.android.settings" || p.contains("settings")) {
            hideAllPopups()
            quickPanelOverlay.visibility = View.VISIBLE
            return
        }
        val webUrl = resolveWebAppUrlForPackage(app)
        if (webUrl != null) {
            openWebUrlInDexWindow(webUrl, "${app.label} · DeX PC", app)
            return
        }

        // App gốc thuần Android bị Smart View TV chặn Activity trên Display rời -> hiện thẻ PC ngay trên TV DeX (KHÔNG mở về điện thoại!)
        hideAllPopups()
        dexActiveWindowApp = app
        dexWinTitleView.text = "${app.label} · Samsung DeX"
        dexWinUrlView.text = "Chế độ độc lập trên Màn rời #${externalDisplay.displayId}"
        if (app.iconBitmap != null) {
            dexWinIconView.setImageBitmap(app.iconBitmap)
            dexWinIconView.visibility = View.VISIBLE
        } else {
            dexWinIconView.visibility = View.GONE
        }
        dexWebView?.visibility = View.GONE

        if (dexWinInfoScroll == null) {
            val col = LinearLayout(uiContext).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(28), dp(28), dp(28), dp(28))
            }
            val titleTv = TextView(uiContext).apply {
                textSize = 18f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(12)
                }
            }
            val descTv = TextView(uiContext).apply {
                textSize = 13f
                setTextColor(Color.parseColor("#CBD5E1"))
                gravity = Gravity.CENTER
                setLineSpacing(dp(4).toFloat(), 1f)
                layoutParams = LinearLayout.LayoutParams(dp(560), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(20)
                }
            }
            val btnRow = LinearLayout(uiContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            fun actionChip(label: String, hex: String, onTap: () -> Unit): TextView = TextView(uiContext).apply {
                text = label
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                setPadding(dp(16), dp(10), dp(16), dp(10))
                background = pillBg(hex, 14)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(10)
                }
                setOnClickListener { onTap() }
            }
            btnRow.addView(actionChip("🌐 Mở trên Trình duyệt DeX", "#2563EB") {
                val targetApp = dexActiveWindowApp
                val q = targetApp?.label ?: ""
                val url = if (q.isNotBlank()) "https://www.google.com/search?q=${android.net.Uri.encode(q)}" else "https://www.google.com/?hl=vi"
                openWebUrlInDexWindow(url, "${targetApp?.label ?: "Trình duyệt"} · DeX", targetApp)
            })
            btnRow.addView(actionChip("↺ Thử mở lại trên màn rời", "#0EA5E9") {
                val targetApp = dexActiveWindowApp ?: return@actionChip
                dexPcWindowOverlay.visibility = View.GONE
                launchAppFromDex(targetApp)
            })
            btnRow.addView(actionChip("✕ Đóng cửa sổ", "#334155") {
                dexPcWindowOverlay.visibility = View.GONE
            })
            col.addView(titleTv)
            col.addView(descTv)
            col.addView(btnRow)
            dexWinInfoTitle = titleTv
            dexWinInfoDesc = descTv
            dexWinInfoScroll = ScrollView(uiContext).apply {
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                addView(col)
            }
            dexWinBodyContainer.addView(dexWinInfoScroll)
        }

        val adbStatus = if (WirelessAdbEngine.isConnected()) "Đã kết nối" else "Chưa kết nối"
        dexWinInfoTitle?.text = "${app.label} không thể tự mở trực tiếp trên Smart View TV"
        dexWinInfoDesc?.text = buildString {
            append("Pixdesk đã CHẶN việc mở '${app.label}' ngược về màn hình điện thoại để giữ điện thoại luôn làm Remote/Chuột điều khiển.\n\n")
            append("• Trạng thái Gỡ lỗi Wi-Fi (ADB): $adbStatus · Màn hình rời #${externalDisplay.displayId}\n")
            append("• Để chạy 100% ứng dụng Android gốc độc lập trên TV/Màn hình rời:\n")
            append("  1) Ghép nối Gỡ lỗi Wi-Fi 1 lần trong Pixdesk (tự bật chế độ Desktop) rồi khởi động lại máy 1 lần.\n")
            append("  2) Khuyên dùng cáp USB-C → HDMI nếu Smart View của Samsung khóa ứng dụng bên thứ 3.\n")
            if (!blockReason.isNullOrBlank()) append("\nChi tiết: $blockReason")
        }
        dexWinInfoScroll?.visibility = View.VISIBLE
        dexWindowMaximized = false
        applyDexWindowLayoutSize()
        dexPcWindowOverlay.visibility = View.VISIBLE
        runningApps.removeAll { it.packageName == app.packageName }
        runningApps.add(0, app)
        renderTaskbarApps(pickTaskbarPinnedApps())
    }

    // =========================================================================
    // XỬ LÝ CHUỘT & BÀN PHÍM VẬT LÝ (USB HUB + BLUETOOTH) SIÊU MƯỢT 120HZ!
    // =========================================================================

    fun updateCursorFromRawPx(rawX: Float, rawY: Float) {
        if (rootLayout.width <= 0 || rootLayout.height <= 0) return
        val nx = (rawX / rootLayout.width.toFloat()).coerceIn(0f, 1f)
        val ny = (rawY / rootLayout.height.toFloat()).coerceIn(0f, 1f)
        updateCursorPosition(nx, ny)
    }

    fun handleDirectHardwareMouseMotion(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE -> {
                updateCursorFromRawPx(ev.x, ev.y)
                return false
            }
            MotionEvent.ACTION_SCROLL -> {
                val vScroll = ev.getAxisValue(MotionEvent.AXIS_VSCROLL)
                val hScroll = ev.getAxisValue(MotionEvent.AXIS_HSCROLL)
                if (vScroll != 0f || hScroll != 0f) {
                    dispatchScroll(hScroll * 120f, vScroll * 140f)
                    return true
                }
            }
            MotionEvent.ACTION_BUTTON_PRESS -> {
                if ((ev.actionButton and MotionEvent.BUTTON_SECONDARY) != 0) {
                    updateCursorFromRawPx(ev.x, ev.y)
                    dispatchRightClickContextMenu()
                    return true
                }
            }
        }
        return false
    }

    fun handlePhysicalKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val keyCode = event.keyCode

        // Alt + Space hoặc Ctrl + Shift + A: Gọi nhanh Trợ lý Alily AI ngay trên màn hình DeX!
        if ((keyCode == KeyEvent.KEYCODE_SPACE && event.isAltPressed) ||
            (keyCode == KeyEvent.KEYCODE_A && event.isCtrlPressed && event.isShiftPressed)
        ) {
            mainHandler.post { openAlilyAiOnDex() }
            return true
        }
        // Win + Trái / Phải / Lên: Chia đôi 50/50 hoặc Phóng to cửa sổ Freeform tức thì chuẩn PC!
        if (event.isMetaPressed && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            DexFreeformWindowManager.snapTopTaskOnExternalAsync(hostContext, externalDisplay.displayId, OneUi9SnapMode.SNAP_LEFT_HALF)
            return true
        }
        if (event.isMetaPressed && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            DexFreeformWindowManager.snapTopTaskOnExternalAsync(hostContext, externalDisplay.displayId, OneUi9SnapMode.SNAP_RIGHT_HALF)
            return true
        }
        if (event.isMetaPressed && keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            DexFreeformWindowManager.snapTopTaskOnExternalAsync(hostContext, externalDisplay.displayId, OneUi9SnapMode.MAXIMIZE_ABOVE_TASKBAR)
            return true
        }
        // Phím Windows / Meta: Mở hoặc đóng Ngăn kéo ứng dụng One UI 8 DeX
        if (keyCode == KeyEvent.KEYCODE_META_LEFT || keyCode == KeyEvent.KEYCODE_META_RIGHT) {
            mainHandler.post { toggleAppsDrawer() }
            return true
        }
        // Win + S hoặc Ctrl + F hoặc phím Search: Mở Finder Tìm kiếm
        if (keyCode == KeyEvent.KEYCODE_SEARCH ||
            (keyCode == KeyEvent.KEYCODE_S && event.isMetaPressed) ||
            (keyCode == KeyEvent.KEYCODE_F && event.isCtrlPressed)
        ) {
            mainHandler.post { toggleSearchPopup() }
            return true
        }
        // Win + D hoặc Home: Hiện Desktop sạch
        if ((keyCode == KeyEvent.KEYCODE_D && event.isMetaPressed) || keyCode == KeyEvent.KEYCODE_HOME) {
            mainHandler.post { hideAllPopups() }
            return true
        }
        // Ctrl+Space hoặc Shift+Space: Chuyển nhanh ngôn ngữ bàn phím Tiếng Việt (Telex) ↔ Tiếng Anh!
        if (keyCode == KeyEvent.KEYCODE_SPACE && (event.isCtrlPressed || event.isShiftPressed)) {
            physicalComposingWord = ""
            val nextVi = !currentSettings.keyboardVietnameseTelex
            val updated = currentSettings.copy(keyboardVietnameseTelex = nextVi)
            currentSettings = updated
            appRepository.savePixdeskSettings(updated)
            FlipControlAccessibilityService.syncCoverConfig()
            mainHandler.post {
                applyStatusState(currentToggleState)
                Toast.makeText(
                    hostContext,
                    if (nextVi) "Bàn phím DeX: Tiếng Việt (Telex)" else "Bàn phím DeX: English",
                    Toast.LENGTH_SHORT
                ).show()
            }
            return true
        }
        // Alt + Tab: Chuyển ứng dụng gần đây ĐỘC LẬP trên màn hình rời DeX
        if (keyCode == KeyEvent.KEYCODE_TAB && event.isAltPressed) {
            FlipControlAccessibilityService.performRecents(externalDisplay.displayId)
            return true
        }
        // PrintScreen: Chụp màn hình
        if (keyCode == KeyEvent.KEYCODE_SYSRQ) {
            mainHandler.post {
                hideAllPopups()
                mainHandler.postDelayed({ FlipControlAccessibilityService.performTakeScreenshot() }, 160L)
            }
            return true
        }
        // Esc: Đóng popup hoặc Quay lại trên màn hình rời DeX
        if (keyCode == KeyEvent.KEYCODE_ESCAPE) {
            physicalComposingWord = ""
            mainHandler.post {
                if (liveSearchQuery.isNotEmpty()) {
                    liveSearchQuery = ""
                    updateSearchQueryUi()
                } else if (isAnyPopupOpen()) {
                    hideAllPopups()
                } else {
                    FlipControlAccessibilityService.performBack(externalDisplay.displayId)
                }
            }
            return true
        }
        // Backspace khi đang gõ tìm kiếm
        if (keyCode == KeyEvent.KEYCODE_DEL && (searchPopupOverlay.visibility == View.VISIBLE || appsDrawerOverlay.visibility == View.VISIBLE)) {
            if (liveSearchQuery.isNotEmpty()) {
                liveSearchQuery = liveSearchQuery.dropLast(1)
                if (physicalComposingWord.isNotEmpty()) physicalComposingWord = physicalComposingWord.dropLast(1)
                mainHandler.post { updateSearchQueryUi() }
                return true
            }
        }
        // Enter: Khởi chạy ngay ứng dụng đầu tiên khớp từ khoá tìm kiếm!
        if ((keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) &&
            (searchPopupOverlay.visibility == View.VISIBLE || appsDrawerOverlay.visibility == View.VISIBLE)
        ) {
            physicalComposingWord = ""
            val matches = getFilteredAppsForQuery()
            val first = matches.firstOrNull()
            if (first != null) {
                mainHandler.post {
                    liveSearchQuery = ""
                    updateSearchQueryUi()
                    launchAppFromDex(first)
                }
                return true
            }
        }

        // Gõ ký tự chữ/số trực tiếp bằng Bàn phím USB hoặc Bluetooth (hỗ trợ chuẩn Tiếng Việt Telex ↔ English!)
        val unicode = event.unicodeChar
        if (unicode != 0 && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed) {
            val ch = unicode.toChar()
            if (!ch.isISOControl()) {
                if (currentSettings.keyboardVietnameseTelex && ch.isLetter()) {
                    val prevLen = physicalComposingWord.length
                    val nextWord = VietnameseTelexEngine.processChar(physicalComposingWord, ch, vietnameseTelex = true)
                    val base = if (prevLen > 0 && liveSearchQuery.length >= prevLen) liveSearchQuery.dropLast(prevLen) else liveSearchQuery
                    physicalComposingWord = nextWord
                    liveSearchQuery = base + nextWord
                } else {
                    physicalComposingWord = ""
                    liveSearchQuery += ch
                }
                mainHandler.post {
                    if (searchPopupOverlay.visibility != View.VISIBLE && appsDrawerOverlay.visibility != View.VISIBLE) {
                        hideAllPopups()
                        searchPopupOverlay.visibility = View.VISIBLE
                    }
                    updateSearchQueryUi()
                }
                return true
            }
        }
        return false
    }

    private fun updateSearchQueryUi() {
        val hintColor = if (darkPanelMode) Color.parseColor("#9CA3AF") else Color.parseColor("#6B7280")
        val textColor = if (darkPanelMode) Color.WHITE else Color.parseColor("#111827")
        if (::searchInputText.isInitialized) {
            if (liveSearchQuery.isBlank()) {
                searchInputText.text = "Tìm kiếm ứng dụng... (gõ phím USB / Bluetooth)"
                searchInputText.setTextColor(hintColor)
                searchClearBtn.visibility = View.GONE
                searchResultsLabel.text = "Ứng dụng đề xuất"
            } else {
                searchInputText.text = liveSearchQuery
                searchInputText.setTextColor(textColor)
                searchClearBtn.visibility = View.VISIBLE
                searchResultsLabel.text = "Kết quả cho \"$liveSearchQuery\""
            }
        }
        if (::drawerSearchDisplay.isInitialized) {
            if (liveSearchQuery.isBlank()) {
                drawerSearchDisplay.text = "Tìm kiếm ứng dụng..."
                drawerSearchDisplay.setTextColor(hintColor)
            } else {
                drawerSearchDisplay.text = liveSearchQuery
                drawerSearchDisplay.setTextColor(textColor)
            }
        }
        renderSearchSuggestedApps()
        renderAppsDrawerGrid()
    }

    private fun getFilteredAppsForQuery(): List<AppItem> {
        val base = if (filterPinnedOnly) allApps.filter { it.isPinned }.ifEmpty { allApps } else allApps
        return if (liveSearchQuery.isBlank()) base
        else base.filter { it.label.contains(liveSearchQuery, ignoreCase = true) || it.packageName.contains(liveSearchQuery, ignoreCase = true) }
    }

    private fun handleDexUpdateButtonClick() {
        val st = PixdeskAutoUpdater.state.value
        if (st.downloading || st.checking) return
        val upd = st.availableUpdate
        if (upd != null) {
            scope.launch {
                val landed = PixdeskAutoUpdater.downloadAndInstallUpdate(
                    context = hostContext,
                    info = upd,
                    targetDisplayId = externalDisplay.displayId
                )
                if (landed) {
                    withContext(Dispatchers.Main) {
                        hideAllPopups()
                        onAppLaunchedHide()
                    }
                }
            }
        } else {
            scope.launch {
                PixdeskAutoUpdater.checkForUpdates(force = true)
                val msg = PixdeskAutoUpdater.state.value.statusMessage
                if (!msg.isNullOrBlank()) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(hostContext, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun applyUpdateButtonState(st: AppUpdateUiState) {
        if (!::qsUpdateBtn.isInitialized) return
        when {
            st.downloading -> {
                qsUpdateBtn.text = "Đang tải ${(st.downloadProgress * 100).toInt()}%..."
                qsUpdateBtn.background = pillBg("#0284C7", 18)
            }
            st.checking -> {
                qsUpdateBtn.text = "Đang tìm bản mới..."
                qsUpdateBtn.background = pillBg("#334155", 18)
            }
            st.downloadedReadyToInstall && st.availableUpdate != null -> {
                qsUpdateBtn.text = "Cài ngay ${st.availableUpdate.tagName}"
                qsUpdateBtn.background = pillBg("#10B981", 18)
            }
            st.availableUpdate != null -> {
                qsUpdateBtn.text = "Cài ${st.availableUpdate.tagName}"
                qsUpdateBtn.background = pillBg("#16A34A", 18)
            }
            else -> {
                qsUpdateBtn.text = "Cập nhật Pixdesk"
                qsUpdateBtn.background = pillBg("#2A2D33", 18)
            }
        }
    }

    private fun applyPeripheralsState(p: ExternalPeripheralsState) {
        currentPeripherals = p
        if (p.hasAnyExternalInput) {
            val summary = p.shortSummaryVi()
            peripheralBadgeTop.text = "🖱 $summary"
            peripheralBadgeTop.visibility = View.VISIBLE
            if (::taskbarPeripheralIcon.isInitialized) {
                taskbarPeripheralIcon.text = buildString {
                    if (p.hasMouse) append("🖱")
                    if (p.hasKeyboard) append("⌨")
                }
                taskbarPeripheralIcon.visibility = View.VISIBLE
            }
        } else {
            peripheralBadgeTop.visibility = View.GONE
            if (::taskbarPeripheralIcon.isInitialized) {
                taskbarPeripheralIcon.visibility = View.GONE
            }
        }
        if (::qsPeripheralsChip.isInitialized) {
            qsPeripheralsChip.text = "🖱 ${p.shortSummaryVi()}"
        }
        if (::qsBtSub.isInitialized) {
            val btCount = p.btMouseNames.size + p.btKeyboardNames.size
            qsBtSub.text = when {
                btCount > 0 -> "$btCount thiết bị HID"
                currentToggleState.bluetoothEnabled -> "Đang bật"
                else -> "Đang tắt"
            }
        }
    }

    private fun applyLiveScaleUpdates() {
        (taskbarContainer.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            lp.height = taskDp(62)
            taskbarContainer.layoutParams = lp
        }
        renderAppViews()
    }

    fun startDataSyncLoop() {
        currentSettings = appRepository.loadPixdeskSettings()
        loadWallpaperAsync()
        applyPeripheralsState(DexPeripheralManager.state.value)

        scope.launch {
            DexPeripheralManager.state.collect { p ->
                withContext(Dispatchers.Main) { applyPeripheralsState(p) }
            }
        }

        scope.launch {
            AppRepository.settingsFlow.collect { latest ->
                val prev = currentSettings
                currentSettings = latest
                withContext(Dispatchers.Main) {
                    if (prev.wallpaperPreset != latest.wallpaperPreset || prev.customWallpaperUri != latest.customWallpaperUri) {
                        loadWallpaperAsync()
                    }
                    if (prev.desktopDpi != latest.desktopDpi ||
                        prev.taskScalePercent != latest.taskScalePercent ||
                        prev.iconScalePercent != latest.iconScalePercent ||
                        prev.keyboardVietnameseTelex != latest.keyboardVietnameseTelex ||
                        prev.dexPanelToolIds != latest.dexPanelToolIds
                    ) {
                        if (::qsDpiLabel.isInitialized) {
                            qsDpiLabel.text = "DPI ${latest.desktopDpi}"
                            qsTaskLabel.text = "Bar ${latest.taskScalePercent}%"
                        }
                        if (::qsIconSizeLabel.isInitialized) {
                            qsIconSizeLabel.text = "Cỡ Icon: ${latest.iconScalePercent}%"
                        }
                        applyStatusState(currentToggleState)
                        applyLiveScaleUpdates()
                    }
                }
            }
        }

        // Thu nhận trạng thái công cụ điều khiển TỨC THÌ 0ms (Wi-Fi, Bluetooth, 4G, Điểm phát, Âm thanh, Bàn phím ảo!)
        scope.launch {
            QuickActionsController.stateFlow.collect { st ->
                withContext(Dispatchers.Main) { applyStatusState(st) }
            }
        }

        scope.launch {
            FlipControlAccessibilityService.floatingKeyboardActiveFlow.collect {
                withContext(Dispatchers.Main) { applyStatusState(currentToggleState) }
            }
        }

        scope.launch {
            PixdeskNotificationListenerService.notifications.collect { list ->
                withContext(Dispatchers.Main) { renderNotificationsPanel(list) }
            }
        }

        scope.launch {
            PixdeskAutoUpdater.state.collect { updState ->
                withContext(Dispatchers.Main) { applyUpdateButtonState(updState) }
            }
        }
        scope.launch { PixdeskAutoUpdater.checkForUpdates(force = false) }

        scope.launch {
            val loaded = runCatching { appRepository.loadInstalledApps() }.getOrDefault(emptyList())
            val visible = loaded.filterNot { it.packageName in currentSettings.hiddenPackages }
            withContext(Dispatchers.Main) {
                allApps = visible
                renderAppViews()
            }
        }

        refreshJob?.cancel()
        refreshJob = scope.launch {
            while (isActive) {
                val st = runCatching { quickActions.readState() }.getOrDefault(SystemToggleState())
                withContext(Dispatchers.Main) { applyStatusState(st) }
                delay(15_000L)
            }
        }
    }

    private fun refreshStatusAsync() {
        quickActions.refreshNowAsync()
    }

    private fun loadWallpaperAsync() {
        val settings = currentSettings
        scope.launch {
            val bmp: Bitmap? = appRepository.loadSampledWallpaper(settings.customWallpaperUri, maxDimPx = 1920)
            withContext(Dispatchers.Main) {
                if (bmp != null) {
                    wallpaperImage.setImageBitmap(bmp)
                    wallpaperImage.visibility = View.VISIBLE
                } else {
                    wallpaperImage.visibility = View.GONE
                    val wp = settings.wallpaperPreset
                    rootLayout.background = if (wp == PixdeskWallpaperPreset.AMOLED_PURE || wp == PixdeskWallpaperPreset.APPLLAMA_OBSIDIAN) {
                        buildOneUi8DefaultWallpaper()
                    } else {
                        GradientDrawable(
                            GradientDrawable.Orientation.TL_BR,
                            intArrayOf(
                                wp.topLeftHex.toInt(),
                                wp.topRightHex.toInt(),
                                wp.bottomLeftHex.toInt(),
                                wp.bottomRightHex.toInt()
                            )
                        )
                    }
                }
            }
        }
    }

    private fun applyStatusState(st: SystemToggleState) {
        currentToggleState = st
        when {
            st.airplaneModeOn -> taskbarNetGlyph.glyph = DexGlyph.AIRPLANE
            st.wifiConnected -> taskbarNetGlyph.glyph = DexGlyph.WIFI
            else -> {
                taskbarNetGlyph.glyph = DexGlyph.SIGNAL
                taskbarNetGlyph.signalLevel = if (st.mobileDataConnected) 4 else 0
            }
        }
        taskbarBtGlyph.visibility = if (st.bluetoothEnabled) View.VISIBLE else View.GONE
        val netText = buildString {
            if (!st.airplaneModeOn && !st.wifiConnected && st.mobileDataConnected) append(st.mobileNetworkType.ifBlank { "4G" })
            if (st.hotspotEnabled) append(if (isEmpty()) "AP" else " · AP")
        }
        taskbarWifiText.text = netText
        taskbarBatteryPill.text = if (st.isCharging) "⚡${st.batteryPercent}" else "${st.batteryPercent}"
        if (::qsWifiSub.isInitialized) {
            qsWifiSub.text = if (st.wifiConnected) "Đã kết nối" else "Đang tắt"
            qsWifiPill.background = pillBg(if (st.wifiConnected) "#323742" else "#26292E", 26)
            val btCount = currentPeripherals.btMouseNames.size + currentPeripherals.btKeyboardNames.size
            qsBtSub.text = when {
                btCount > 0 -> "$btCount thiết bị HID"
                st.bluetoothEnabled -> "Đang bật"
                else -> "Đang tắt"
            }
            qsBtPill.background = pillBg(if (st.bluetoothEnabled) "#323742" else "#26292E", 26)
        }
        val kbOn = FlipControlAccessibilityService.isFloatingKeyboardActive
        if (::taskbarKbBtn.isInitialized) {
            taskbarKbBtn.setTintColor(if (kbOn) Color.parseColor("#5EA2FF") else Color.WHITE)
        }
        if (::qsDynamicGridContainer.isInitialized) {
            renderDexQuickTilesGrid()
        }
        if (::qsVolLabel.isInitialized) {
            val pct = (st.mediaVolumeFraction * 100).toInt().coerceIn(0, 100)
            qsVolLabel.text = "🔊 Âm lượng: $pct%"
        }

        val cal = Calendar.getInstance()
        val h24 = cal.get(Calendar.HOUR_OF_DAY)
        val minute = cal.get(Calendar.MINUTE)
        val dowShort = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.SUNDAY -> "CN"
            Calendar.MONDAY -> "T2"
            Calendar.TUESDAY -> "T3"
            Calendar.WEDNESDAY -> "T4"
            Calendar.THURSDAY -> "T5"
            Calendar.FRIDAY -> "T6"
            Calendar.SATURDAY -> "T7"
            else -> ""
        }
        val time24 = "%02d:%02d".format(h24, minute)
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val month = cal.get(Calendar.MONTH) + 1
        taskbarClockDate.text = "$time24\n$dowShort, $day/$month"
        if (::desktopClockTime.isInitialized) {
            desktopClockTime.text = time24
            desktopClockDate.text = "$dowShort, $day/$month · ${externalDisplay.name ?: "Samsung DeX"}"
        }
    }

    private fun renderDexToolsEditor() {
        if (!::qsEditToolsContainer.isInitialized) return
        qsEditToolsContainer.removeAllViews()
        val editableTools = QuickToolId.entries.filter {
            it != QuickToolId.WIFI && it != QuickToolId.BLUETOOTH && it != QuickToolId.INNER_LOCK && it != QuickToolId.VIRTUAL_NAV && it != QuickToolId.WIRELESS_ADB && it != QuickToolId.DEX_TV_CAST
        }
        editableTools.chunked(3).forEach { rowTools ->
            val row = LinearLayout(uiContext).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(4) }
            }
            rowTools.forEach { tool ->
                val active = tool.id in currentSettings.dexPanelToolIds
                val chip = TextView(uiContext).apply {
                    text = "${if (active) "✓ " else "+ "}${tool.shortLabel}"
                    textSize = 9f
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setTextColor(if (active) Color.parseColor("#111827") else Color.parseColor("#E5E7EB"))
                    background = pillBg(if (active) "#F59E0B" else "#363A42", 12)
                    setPadding(dp(4), dp(5), dp(4), dp(5))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(dp(2), 0, dp(2), 0)
                    }
                    setOnClickListener {
                        val cur = currentSettings.dexPanelToolIds.toMutableList()
                        if (active) {
                            if (cur.size > 3) cur.remove(tool.id)
                        } else {
                            cur.add(tool.id)
                        }
                        val updated = currentSettings.copy(dexPanelToolIds = cur)
                        currentSettings = updated
                        appRepository.savePixdeskSettings(updated)
                        renderDexToolsEditor()
                        renderDexQuickTilesGrid()
                    }
                }
                row.addView(chip)
            }
            repeat(3 - rowTools.size) {
                row.addView(View(uiContext).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
            }
            qsEditToolsContainer.addView(row)
        }
    }

    private data class DexTileSpec(val glyph: String, val label: String, val active: Boolean, val onClick: () -> Unit)

    private fun renderDexQuickTilesGrid() {
        if (!::qsDynamicGridContainer.isInitialized) return
        qsDynamicGridContainer.removeAllViews()
        val st = currentToggleState
        val kbOn = FlipControlAccessibilityService.isFloatingKeyboardActive
        val qpOrder = QuickTileOrderStore.config.value
        val selectedIds = currentSettings.dexPanelToolIds
            .filter { it != QuickToolId.WIFI.id && it != QuickToolId.BLUETOOTH.id && it !in qpOrder.hiddenTileIds }
            .sortedBy { id ->
                val idx = qpOrder.orderedTileIds.indexOf(id)
                if (idx >= 0) idx else Int.MAX_VALUE
            }

        val tileList = mutableListOf<DexTileSpec>()
        selectedIds.forEach { id ->
            val spec = when (id) {
                QuickToolId.SOUND.id -> DexTileSpec("🔊", "Âm thanh", st.ringerMode == android.media.AudioManager.RINGER_MODE_NORMAL) {
                    quickActions.cycleSoundMode(); refreshStatusAsync()
                }
                QuickToolId.MOBILE_DATA.id -> DexTileSpec("⇅", "Dữ liệu", st.mobileDataConnected) {
                    quickActions.toggleMobileDataDirect(onRefreshed = { refreshStatusAsync() })
                }
                QuickToolId.HOTSPOT.id -> DexTileSpec("◎", "Điểm phát", st.hotspotEnabled) {
                    quickActions.toggleHotspotDirect(onRefreshed = { refreshStatusAsync() })
                }
                QuickToolId.FLASHLIGHT.id -> DexTileSpec("🔦", "Đèn pin", st.flashlightOn) {
                    quickActions.toggleFlashlight(); refreshStatusAsync()
                }
                QuickToolId.DND.id -> DexTileSpec("⊘", "K.làm phiền", st.dndEnabled) {
                    quickActions.toggleDnd(); refreshStatusAsync()
                }
                QuickToolId.LOCATION.id -> DexTileSpec("⌖", "Vị trí", st.locationEnabled) {
                    quickActions.toggleLocationDirect(onRefreshed = { refreshStatusAsync() })
                }
                QuickToolId.AIRPLANE.id -> DexTileSpec("✈", "Máy bay", st.airplaneModeOn) {
                    quickActions.toggleAirplaneDirect(onRefreshed = { refreshStatusAsync() })
                }
                QuickToolId.POWER_SAVE.id -> DexTileSpec("⚡", "T.kiệm pin", st.powerSaveEnabled) {
                    quickActions.togglePowerSavingDirect(onRefreshed = { refreshStatusAsync() })
                }
                QuickToolId.NFC.id -> DexTileSpec("N", "NFC", st.nfcEnabled) {
                    quickActions.toggleNfcDirect(onRefreshed = { refreshStatusAsync() })
                }
                QuickToolId.DARK_MODE.id -> DexTileSpec("☾", "Chế độ tối", darkPanelMode) {
                    toggleDexDarkMode()
                }
                QuickToolId.SCREENSHOT.id -> DexTileSpec("⊞", "Chụp màn", false) {
                    hideAllPopups()
                    mainHandler.postDelayed({ FlipControlAccessibilityService.performTakeScreenshot() }, 160L)
                }
                QuickToolId.LOCK_SCREEN.id -> DexTileSpec("⏻", "Khoá màn", false) {
                    hideAllPopups()
                    FlipControlAccessibilityService.performLockScreen()
                }
                QuickToolId.AUTO_ROTATE.id -> DexTileSpec("⟳", "Tự xoay", st.autoRotateEnabled) {
                    quickActions.toggleAutoRotate(); refreshStatusAsync()
                }
                QuickToolId.FLOATING_KB.id -> DexTileSpec("⌨", "Phím ảo", kbOn) {
                    FlipControlAccessibilityService.toggleFloatingKeyboard(externalDisplay.displayId)
                }
                QuickToolId.LILY_AI.id -> DexTileSpec("✦", "Alily AI", false) {
                    openAlilyAiOnDex()
                }
                QuickToolId.KB_LANG.id -> DexTileSpec(
                    if (currentSettings.keyboardVietnameseTelex) "VI" else "EN",
                    if (currentSettings.keyboardVietnameseTelex) "VI Telex" else "English",
                    currentSettings.keyboardVietnameseTelex
                ) {
                    val nextVi = !currentSettings.keyboardVietnameseTelex
                    val updated = currentSettings.copy(keyboardVietnameseTelex = nextVi)
                    currentSettings = updated
                    appRepository.savePixdeskSettings(updated)
                    FlipControlAccessibilityService.syncCoverConfig()
                    applyStatusState(currentToggleState)
                    Toast.makeText(
                        hostContext,
                        if (nextVi) "Ngôn ngữ phím DeX: Tiếng Việt (Telex)" else "Ngôn ngữ phím DeX: English",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                else -> null
            }
            if (spec != null) tileList.add(spec)
        }
        // Luôn giữ nút Thoát DeX ở cuối
        tileList.add(DexTileSpec("DeX", "Thoát DeX", true) { hideAllPopups(); onExitDesktop() })

        tileList.chunked(4).forEachIndexed { rIdx, rowSpecs ->
            val row = LinearLayout(uiContext).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { if (rIdx > 0) topMargin = dp(8) }
            }
            rowSpecs.forEach { spec ->
                val col = LinearLayout(uiContext).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener { spec.onClick() }
                }
                val circle = TextView(uiContext).apply {
                    text = spec.glyph
                    textSize = 12.5f
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setTextColor(if (spec.active) Color.parseColor("#111827") else Color.WHITE)
                    background = pillBg(if (spec.active) "#F8FAFC" else "#363A42", 20)
                    layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
                }
                val txt = TextView(uiContext).apply {
                    text = spec.label
                    textSize = 9.2f
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(3) }
                }
                col.addView(circle)
                col.addView(txt)
                row.addView(col)
            }
            repeat(4 - rowSpecs.size) {
                row.addView(View(uiContext).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
            }
            qsDynamicGridContainer.addView(row)
        }
    }

    private fun renderAppViews() {
        // 1. Lưới lối tắt ứng dụng to rõ 58dp ngay trên Desktop S24 Ultra (cho Smart View TV & Màn rời!)
        renderDesktopShortcutsGrid()

        // 2. Hàng App căn giữa trên Taskbar Samsung S24 Ultra One UI 9
        renderTaskbarApps(pickTaskbarPinnedApps())

        // 3. Nội dung Popup Tìm kiếm & Ngăn kéo Ứng dụng
        renderSearchSuggestedApps()
        renderAppsDrawerGrid()
    }

    private fun renderDesktopShortcutsGrid() {
        if (!::desktopShortcutsGrid.isInitialized) return
        desktopShortcutsGrid.removeAllViews()
        val shortcuts = pickTaskbarPinnedApps().plus(allApps).distinctBy { it.packageName }.take(12)
        shortcuts.chunked(3).forEach { rowApps ->
            val row = LinearLayout(uiContext).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(14) }
            }
            rowApps.forEach { app ->
                val cell = LinearLayout(uiContext).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(8), dp(10), dp(8), dp(10))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#2A0F182D"))
                        cornerRadius = dp(20).toFloat()
                        setStroke(dp(1), Color.parseColor("#32FFFFFF"))
                    }
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(10)
                    }
                    isClickable = true
                    setOnClickListener { launchAppFromDex(app) }
                }
                val iconWrap = FrameLayout(uiContext).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(60), dp(60))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#2EFFFFFF"))
                        cornerRadius = dp(18).toFloat()
                        setStroke(dp(1), Color.parseColor("#42FFFFFF"))
                    }
                }
                iconWrap.addView(ImageView(uiContext).apply {
                    app.iconBitmap?.let { setImageBitmap(it) }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER))
                cell.addView(iconWrap)
                cell.addView(TextView(uiContext).apply {
                    text = app.label
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setShadowLayer(4f, 0f, 1.5f, Color.BLACK)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                })
                row.addView(cell)
            }
            repeat(3 - rowApps.size) {
                row.addView(View(uiContext).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
            }
            desktopShortcutsGrid.addView(row)
        }
    }

    private fun renderSearchSuggestedApps() {
        if (!::searchSuggestedRow.isInitialized) return
        searchSuggestedRow.removeAllViews()
        val source = if (liveSearchQuery.isBlank()) pickTaskbarPinnedApps().take(8) else getFilteredAppsForQuery().take(8)
        val iconDpVal = (42f * (currentSettings.iconScalePercent / 100f)).toInt().coerceIn(24, 78)
        val iconPx = dp(iconDpVal)
        val tileW = dp((iconDpVal + 24).coerceAtLeast(64))
        source.forEach { app ->
            val tile = LinearLayout(uiContext).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setBackgroundColor(Color.TRANSPARENT)
                setPadding(dp(5), dp(4), dp(5), dp(4))
                layoutParams = LinearLayout.LayoutParams(tileW, LinearLayout.LayoutParams.WRAP_CONTENT)
                setOnClickListener {
                    liveSearchQuery = ""
                    physicalComposingWord = ""
                    updateSearchQueryUi()
                    launchAppFromDex(app)
                }
            }
            tile.addView(ImageView(uiContext).apply {
                app.iconBitmap?.let { setImageBitmap(it) }
                setBackgroundColor(Color.TRANSPARENT)
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(iconPx, iconPx)
            })
            tile.addView(TextView(uiContext).apply {
                text = app.label
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setShadowLayer(4f, 0f, 1.5f, Color.BLACK)
                setPadding(dp(6), dp(2), dp(6), dp(2))
                background = pillBg("#C2090E1A", 8)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
            })
            searchSuggestedRow.addView(tile)
        }
    }

    private fun renderAppsDrawerGrid() {
        if (!::appsDrawerGrid.isInitialized) return
        appsDrawerGrid.removeAllViews()
        val list = getFilteredAppsForQuery()
        val iconDpVal = (60f * dexScaleFactor() * (currentSettings.iconScalePercent / 100f)).toInt().coerceIn(44, 92)
        val iconPx = dp(iconDpVal)
        // Tự điều chỉnh số cột theo kích thước icon để tăng/giảm size icon hoạt động rõ rệt không bị khung cột ép lại!
        val cols = (580 / (iconDpVal + 32).coerceAtLeast(64)).coerceIn(4, 6)
        val labelSp = (12.5f + (currentSettings.iconScalePercent - 80) * 0.03f).coerceIn(11.5f, 15f) * dexScaleFactor()
        list.chunked(cols).forEach { rowApps ->
            val row = LinearLayout(uiContext).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            rowApps.forEach { app ->
                val cell = LinearLayout(uiContext).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setBackgroundColor(Color.TRANSPARENT)
                    setPadding(dp(3), dp(4), dp(3), dp(4))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        liveSearchQuery = ""
                        physicalComposingWord = ""
                        updateSearchQueryUi()
                        launchAppFromDex(app)
                    }
                }
                cell.addView(ImageView(uiContext).apply {
                    app.iconBitmap?.let { setImageBitmap(it) }
                    setBackgroundColor(Color.TRANSPARENT)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(iconPx, iconPx)
                })
                cell.addView(TextView(uiContext).apply {
                    text = app.label
                    textSize = labelSp
                    setTypeface(null, Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    setShadowLayer(4f, 0f, 1.5f, Color.BLACK)
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                    background = pillBg("#C2090E1A", 8)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(5) }
                })
                row.addView(cell)
            }
            repeat(cols - rowApps.size) {
                row.addView(View(uiContext).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
            }
            appsDrawerGrid.addView(row)
        }
    }

    private fun renderTaskbarApps(pinnedList: List<AppItem>) {
        taskbarAppsRow.removeAllViews()
        val pinnedTop = pinnedList.take(5)
        val pinnedPkgs = pinnedTop.map { it.packageName }.toSet()
        val extraRunning = runningApps.filterNot { it.packageName in pinnedPkgs }.take(4)
        val iconPx = (taskDp(40) * (currentSettings.iconScalePercent / 100f)).toInt().coerceIn(taskDp(32), taskDp(48))

        fun addTaskbarIcon(app: AppItem, isRunning: Boolean) {
            val wrap = LinearLayout(uiContext).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setBackgroundColor(Color.TRANSPARENT)
                setPadding(taskDp(6), taskDp(3), taskDp(6), taskDp(2))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(3) }
                setOnClickListener { launchAppFromDex(app) }
            }
            wrap.addView(ImageView(uiContext).apply {
                app.iconBitmap?.let { setImageBitmap(it) }
                setBackgroundColor(Color.TRANSPARENT)
                layoutParams = LinearLayout.LayoutParams(iconPx, iconPx)
            })
            // Vạch sáng cyan S24 Ultra PHÍA DƯỚI icon đang chạy
            wrap.addView(View(uiContext).apply {
                layoutParams = LinearLayout.LayoutParams(taskDp(18), dp(3)).apply { topMargin = dp(3) }
                background = pillBg(if (isRunning) "#38BDF8" else "#00000000", 3)
            })
            taskbarAppsRow.addView(wrap)
        }

        pinnedTop.forEach { app ->
            addTaskbarIcon(app, runningApps.any { it.packageName == app.packageName })
        }

        if (extraRunning.isNotEmpty()) {
            taskbarAppsRow.addView(View(uiContext).apply {
                setBackgroundColor(Color.parseColor("#33FFFFFF"))
                layoutParams = LinearLayout.LayoutParams(dp(1), taskDp(18)).apply {
                    marginStart = dp(4)
                    marginEnd = dp(6)
                }
            })
            extraRunning.forEach { app -> addTaskbarIcon(app, true) }
        }
    }

    private fun pickTaskbarPinnedApps(): List<AppItem> {
        val pinned = allApps.filter { it.isPinned }
        if (pinned.size >= 5) return pinned.take(7)
        val kw = listOf("dialer", "phone", "gallery", "bộ sưu tập", "internet", "chrome", "camera", "settings", "cài đặt", "vending", "youtube")
        val picked = allApps.filter { a ->
            val p = a.packageName.lowercase()
            val l = a.label.lowercase()
            kw.any { p.contains(it) || l.contains(it) }
        }
        return (pinned + picked + allApps).distinctBy { it.packageName }.take(7)
    }

    private fun launchAppFromDex(app: AppItem) {
        hideAllPopups()
        // Nếu app đang mở sẵn trong Cửa sổ PC DeX trên TV -> hiện lại ngay tức thì!
        if (dexActiveWindowApp?.packageName == app.packageName && ::dexPcWindowOverlay.isInitialized) {
            dexPcWindowOverlay.visibility = View.VISIBLE
            return
        }
        CoverAppLauncher.launchAppIndependentOnDex(
            context = hostContext,
            packageName = app.packageName,
            externalDisplayId = externalDisplay.displayId,
            placement = currentPlacement,
            activityName = app.activityName
        ) { res ->
            if (res.launched && res.landedOnTargetDisplay) {
                mainHandler.post {
                    runningApps.removeAll { it.packageName == app.packageName }
                    runningApps.add(0, app)
                    renderTaskbarApps(pickTaskbarPinnedApps())
                    if (res.mirroredOnExternal) {
                        CoverSessionStore.notifyMirroredAppLaunched()
                    }
                    // Ẩn lớp phủ Desktop 0ms để ứng dụng hiển thị mượt ngay trên TV/Màn rời, giữ thanh Taskbar S24 Ultra DeX luôn nổi!
                    onAppLaunchedHide()
                    CoverWorkspaceService.notifyDexAppLaunched(externalDisplay, mirroredOnDefault = res.mirroredOnExternal)
                }
            } else {
                // Dự phòng cuối: thử mở trực tiếp để KHÔNG BAO GIỜ chặn ứng dụng!
                mainHandler.post {
                    val webUrl = resolveWebAppUrlForPackage(app)
                    if (webUrl != null) {
                        openWebUrlInDexWindow(webUrl, "${app.label} · Samsung DeX", app)
                    } else {
                        val activePhoneDisplayId = CoverAppLauncher.resolveActivePhoneDisplayId(hostContext)
                        val direct = CoverAppLauncher.launchAppDetailed(
                            context = hostContext,
                            packageName = app.packageName,
                            targetDisplayId = activePhoneDisplayId,
                            placement = DexWindowPlacement.FULLSCREEN,
                            activityName = app.activityName,
                            allowFallbackToPhone = true
                        )
                        if (direct.launched) {
                            runningApps.removeAll { it.packageName == app.packageName }
                            runningApps.add(0, app)
                            renderTaskbarApps(pickTaskbarPinnedApps())
                            CoverSessionStore.notifyMirroredAppLaunched()
                            onAppLaunchedHide()
                            CoverWorkspaceService.notifyDexAppLaunched(externalDisplay, mirroredOnDefault = true)
                        } else {
                            Toast.makeText(hostContext, "Không thể mở ${app.label}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }

    fun updateCursorPosition(xNorm: Float, yNorm: Float) {
        cursorNormX = xNorm.coerceIn(0f, 1f)
        cursorNormY = yNorm.coerceIn(0f, 1f)
        val hasExternalCursor = FlipControlAccessibilityService.isSystemCursorActive || CoverWorkspaceService.isOverlayCursorActive
        cursorOverlay.visibility = if (hasExternalCursor) View.GONE else View.VISIBLE
        if (cursorOverlay.visibility == View.VISIBLE) {
            cursorOverlay.setNormalizedPosition(cursorNormX, cursorNormY)
        }
        if (isDragging) {
            dispatchMotion(MotionEvent.ACTION_MOVE, dragDownTime, SystemClock.uptimeMillis())
        }
    }

    fun dispatchLeftClick(): Boolean {
        if (!isShowingProvider()) return false
        val runClick = Runnable {
            cursorOverlay.triggerClickPulse()
            CoverWorkspaceService.pulseOverlayCursorClick()
            if (rootLayout.width > 0 && rootLayout.height > 0) {
                val x = (cursorNormX * rootLayout.width).coerceIn(2f, (rootLayout.width - 2).toFloat())
                val y = (cursorNormY * rootLayout.height).coerceIn(2f, (rootLayout.height - 2).toFloat())
                // Hit-test trực tiếp View bấm được (nhưng với WebView phải gửi MotionEvent chạm thật để click trúng link/nút bên trong trang web!)
                val directTarget = findClickableChildAt(rootLayout, x, y)
                if (directTarget != null && directTarget !== rootLayout && directTarget !is WebView) {
                    directTarget.performClick()
                    return@Runnable
                }
            }
            val downTime = SystemClock.uptimeMillis()
            dispatchMotion(MotionEvent.ACTION_DOWN, downTime, downTime)
            mainHandler.postDelayed({
                dispatchMotion(MotionEvent.ACTION_UP, downTime, SystemClock.uptimeMillis())
            }, 24L)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) runClick.run() else mainHandler.post(runClick)
        return true
    }

    private fun findClickableChildAt(root: android.view.ViewGroup, xInRoot: Float, yInRoot: Float): View? {
        val rootLoc = IntArray(2)
        root.getLocationInWindow(rootLoc)
        val winX = rootLoc[0] + xInRoot
        val winY = rootLoc[1] + yInRoot
        return hitTestClickableRecursive(root, winX, winY)
    }

    private fun hitTestClickableRecursive(view: View, winX: Float, winY: Float): View? {
        if (view.visibility != View.VISIBLE || view === cursorOverlay) return null
        val loc = IntArray(2)
        view.getLocationInWindow(loc)
        val left = loc[0].toFloat()
        val top = loc[1].toFloat()
        val right = left + view.width
        val bottom = top + view.height
        if (winX < left || winX > right || winY < top || winY > bottom) return null

        if (view is android.view.ViewGroup) {
            for (i in view.childCount - 1 downTo 0) {
                val hit = hitTestClickableRecursive(view.getChildAt(i), winX, winY)
                if (hit != null) return hit
            }
        }
        return if (view.isClickable && view.isEnabled && view !== rootLayout) view else null
    }

    fun dispatchDoubleClick(): Boolean {
        if (!isShowingProvider()) return false
        dispatchLeftClick()
        mainHandler.postDelayed({ dispatchLeftClick() }, 100L)
        return true
    }

    fun dispatchRightClickContextMenu(): Boolean {
        if (!isShowingProvider()) return false
        mainHandler.post {
            cursorOverlay.triggerClickPulse()
            val x = (cursorNormX * rootLayout.width).toInt().coerceIn(dp(12), (rootLayout.width - dp(248)).coerceAtLeast(dp(12)))
            val y = (cursorNormY * rootLayout.height).toInt().coerceIn(dp(12), (rootLayout.height - dp(280)).coerceAtLeast(dp(12)))
            val lp = rightClickMenuOverlay.layoutParams as FrameLayout.LayoutParams
            lp.leftMargin = x
            lp.topMargin = y
            rightClickMenuOverlay.layoutParams = lp
            rightClickMenuOverlay.visibility = View.VISIBLE
        }
        return true
    }

    fun dispatchScroll(deltaX: Float, deltaY: Float): Boolean {
        if (!isShowingProvider() || rootLayout.width <= 0) return false
        mainHandler.post {
            val wv = dexWebView
            if (wv != null && ::dexPcWindowOverlay.isInitialized &&
                dexPcWindowOverlay.visibility == View.VISIBLE && wv.visibility == View.VISIBLE
            ) {
                wv.scrollBy((-deltaX * 1.4f).toInt(), (-deltaY * 1.8f).toInt())
                return@post
            }
            val startX = (cursorNormX * rootLayout.width).coerceIn(20f, (rootLayout.width - 20).toFloat())
            val startY = (cursorNormY * rootLayout.height).coerceIn(20f, (rootLayout.height - 20).toFloat())
            val steps = 5
            val downTime = SystemClock.uptimeMillis()
            sendTouch(MotionEvent.ACTION_DOWN, downTime, downTime, startX, startY)
            for (step in 1..steps) {
                val frac = step / steps.toFloat()
                val cx = (startX + deltaX * frac).coerceIn(8f, (rootLayout.width - 8).toFloat())
                val cy = (startY + deltaY * frac).coerceIn(8f, (rootLayout.height - 8).toFloat())
                mainHandler.postDelayed({
                    sendTouch(MotionEvent.ACTION_MOVE, downTime, SystemClock.uptimeMillis(), cx, cy)
                }, step * 20L)
            }
            mainHandler.postDelayed({
                val ex = (startX + deltaX).coerceIn(8f, (rootLayout.width - 8).toFloat())
                val ey = (startY + deltaY).coerceIn(8f, (rootLayout.height - 8).toFloat())
                sendTouch(MotionEvent.ACTION_UP, downTime, SystemClock.uptimeMillis(), ex, ey)
            }, (steps + 1) * 20L)
        }
        return true
    }

    fun setDragHold(active: Boolean): Boolean {
        if (!isShowingProvider()) return false
        mainHandler.post {
            if (active && !isDragging) {
                isDragging = true
                dragDownTime = SystemClock.uptimeMillis()
                dispatchMotion(MotionEvent.ACTION_DOWN, dragDownTime, dragDownTime)
            } else if (!active && isDragging) {
                isDragging = false
                dispatchMotion(MotionEvent.ACTION_UP, dragDownTime, SystemClock.uptimeMillis())
            }
        }
        return true
    }

    private fun dispatchMotion(action: Int, downTime: Long, eventTime: Long) {
        if (rootLayout.width <= 0 || rootLayout.height <= 0) return
        val x = (cursorNormX * rootLayout.width).coerceIn(2f, (rootLayout.width - 2).toFloat())
        val y = (cursorNormY * rootLayout.height).coerceIn(2f, (rootLayout.height - 2).toFloat())
        sendTouch(action, downTime, eventTime, x, y)
    }

    private fun sendTouch(action: Int, downTime: Long, eventTime: Long, x: Float, y: Float) {
        val ev = MotionEvent.obtain(downTime, eventTime, action, x, y, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        runCatching { rootLayout.dispatchTouchEvent(ev) }
        ev.recycle()
    }

    private fun pillBg(hex: String, radiusDp: Int): GradientDrawable = GradientDrawable().apply {
        setColor(Color.parseColor(hex))
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun dexScaleFactor(): Float = (currentSettings.desktopDpi / 240f).coerceIn(0.70f, 1.45f)

    private fun taskScaleFactor(): Float = (currentSettings.taskScalePercent / 100f).coerceIn(0.75f, 1.35f)

    private fun dp(v: Int): Int {
        val density = uiContext.resources?.displayMetrics?.density?.takeIf { it > 0f } ?: 1f
        return (v * density).toInt().coerceAtLeast(1)
    }

    private fun taskDp(v: Int): Int = (dp(v) * taskScaleFactor()).toInt().coerceAtLeast(1)

    fun dispose() {
        FlipControlAccessibilityService.setDexDirectTextConsumer(null)
        runCatching {
            dexWebView?.stopLoading()
            dexWebView?.destroy()
        }
        dexWebView = null
        refreshJob?.cancel()
        scope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        isDragging = false
    }
}

/**
 * Biểu tượng Kính lúp tìm kiếm sắc nét trên Taskbar One UI 8 DeX (Images 1–5)
 */
private class SearchLensIconView(context: Context) : View(context) {
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = minOf(width, height).toFloat()
        strokePaint.strokeWidth = s * 0.08f
        val r = s * 0.21f
        val cx = width * 0.45f
        val cy = height * 0.45f
        canvas.drawCircle(cx, cy, r, strokePaint)
        canvas.drawLine(cx + r * 0.72f, cy + r * 0.72f, cx + r * 1.55f, cy + r * 1.55f, strokePaint)
    }
}

/**
 * Biểu tượng 9 chấm 3×3 đặc trưng của Samsung One UI 8 DeX (Images 1–5)
 */
private class NineDotsIconView(context: Context) : View(context) {
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val spacing = minOf(width, height) * 0.19f
        val radius = minOf(width, height) * 0.058f
        for (row in -1..1) {
            for (col in -1..1) {
                canvas.drawCircle(cx + col * spacing, cy + row * spacing, radius, dotPaint)
            }
        }
    }
}

/**
 * Con trỏ chuột mũi tên đen viền trắng sắc nét chuẩn Samsung One UI 8 DeX (Images 1–4!)
 */
private class PcCursorView(context: Context) : View(context) {
    private var normX = 0.5f
    private var normY = 0.5f
    private var pulseAlpha = 0

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#111827")
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.8f
        strokeJoin = Paint.Join.ROUND
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#60A5FA")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val pointerPath = Path()

    fun setNormalizedPosition(x: Float, y: Float) {
        normX = x
        normY = y
        invalidate()
    }

    fun triggerClickPulse() {
        pulseAlpha = 210
        invalidate()
        postDelayed({
            pulseAlpha = 0
            invalidate()
        }, 150L)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val x = normX * width
        val y = normY * height
        if (pulseAlpha > 0) {
            ripplePaint.alpha = pulseAlpha
            canvas.drawCircle(x, y, 16f, ripplePaint)
        }
        pointerPath.reset()
        pointerPath.moveTo(x, y)
        pointerPath.lineTo(x, y + 34f)
        pointerPath.lineTo(x + 9f, y + 25f)
        pointerPath.lineTo(x + 17f, y + 40f)
        pointerPath.lineTo(x + 22f, y + 37f)
        pointerPath.lineTo(x + 14f, y + 22f)
        pointerPath.lineTo(x + 27f, y + 22f)
        pointerPath.close()

        canvas.drawPath(pointerPath, fillPaint)
        canvas.drawPath(pointerPath, strokePaint)
    }
}
