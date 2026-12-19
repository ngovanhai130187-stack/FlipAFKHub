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
import android.view.Display
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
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
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.data.PixdeskAutoUpdater
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.PixdeskWallpaperPreset
import com.flipafk.hub.service.FlipControlAccessibilityService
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
 * Giao diện chung cho cả 2 chế độ xuất màn hình rời Samsung DeX PC:
 * 1. DexPcPresentation (android.app.Presentation — ưu tiên)
 * 2. DexWindowOverlayHost (WindowManager.addView trực tiếp — dự phòng tuyệt đối chống NPE trên Z Flip 5 / One UI!)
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
    fun toggleStartMenuFromTouchpad()
    fun showDesktopFromTouchpad()
    fun dismiss()
}

/**
 * Tier 1: Presentation chuẩn trên màn hình rời HDMI/USB-C (Dell) & TV Miracast.
 * ĐÃ SỬA TRIỆT ĐỂ lỗi NullPointerException từ ảnh lỗi người dùng:
 * - Gọi setContentView(surface.rootLayout) TRƯỚC khi đụng vào window.insetsController!
 * - Toàn bộ truy cập window.setType / attributes / insetsController được bọc an toàn bằng runCatching!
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
        // QUAN TRỌNG: Phải gọi setContentView TRƯỚC khi đụng vào window.insetsController (tránh NPE trên Android 11-16 One UI!)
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

    override fun updateCursorPosition(xNorm: Float, yNorm: Float) {
        surface?.updateCursorPosition(xNorm, yNorm)
    }

    override fun dispatchLeftClick(): Boolean = surface?.dispatchLeftClick() == true
    override fun dispatchDoubleClick(): Boolean = surface?.dispatchDoubleClick() == true
    override fun dispatchRightClickContextMenu(): Boolean = surface?.dispatchRightClickContextMenu() == true
    override fun dispatchScroll(deltaX: Float, deltaY: Float): Boolean = surface?.dispatchScroll(deltaX, deltaY) == true
    override fun setDragHold(active: Boolean): Boolean = surface?.setDragHold(active) == true
    override fun toggleStartMenuFromTouchpad() { surface?.toggleStartMenuFromTouchpad() }
    override fun showDesktopFromTouchpad() { surface?.showDesktopFromTouchpad() }

    override fun dismiss() {
        surface?.dispose()
        surface = null
        runCatching { super.dismiss() }
    }
}

/**
 * Tier 2 (Chống màn hình đen 100%): Gắn thẳng giao diện Samsung DeX PC lên màn hình rời bằng
 * WindowManager.addView() qua WindowContext — KHÔNG đi qua Dialog/Presentation/PhoneWindow nên
 * MIỄN NHIỄM hoàn toàn với lỗi NullPointerException trên các bản One UI / Display ID động (#62)!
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
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        wm.addView(built.rootLayout, params)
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
    override fun toggleStartMenuFromTouchpad() { surface?.toggleStartMenuFromTouchpad() }
    override fun showDesktopFromTouchpad() { surface?.showDesktopFromTouchpad() }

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
 * Lõi giao diện Native Android View thuần dùng chung cho cả DexPcPresentation & DexWindowOverlayHost.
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
    private val desktopGridContainer: LinearLayout
    private val centerDockRow: LinearLayout
    private lateinit var taskbarAppsRow: LinearLayout
    private lateinit var startMenuOverlay: FrameLayout
    private lateinit var startMenuGrid: LinearLayout
    private lateinit var startMenuTitle: TextView
    private lateinit var quickTrayOverlay: LinearLayout
    private lateinit var quickTrayHeader: TextView
    private lateinit var quickTrayVolLabel: TextView
    private lateinit var trayUpdateBtn: TextView
    private lateinit var trayWifiBtn: TextView
    private lateinit var trayBtBtn: TextView
    private lateinit var trayDataBtn: TextView
    private lateinit var trayHotspotBtn: TextView
    private lateinit var trayFlashBtn: TextView
    private val placementChipMap = mutableMapOf<DexWindowPlacement, TextView>()
    private lateinit var rightClickMenuOverlay: LinearLayout
    private lateinit var tempText: TextView
    private lateinit var wifiStatusText: TextView
    private lateinit var batteryPill: TextView
    private lateinit var clockDateText: TextView
    private val cursorOverlay: PcCursorView

    private var allApps: List<AppItem> = emptyList()
    private val runningApps: MutableList<AppItem> = mutableListOf()
    private var currentToggleState: SystemToggleState = SystemToggleState()
    private var currentPlacement: DexWindowPlacement = DexWindowPlacement.FULLSCREEN

    private var cursorNormX = 0.5f
    private var cursorNormY = 0.5f
    private var isDragging = false
    private var dragDownTime = 0L

    init {
        rootLayout = FrameLayout(uiContext).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#1A365D"), Color.parseColor("#0F172A"), Color.parseColor("#0B1628"))
            )
            setOnClickListener {
                startMenuOverlay.visibility = View.GONE
                quickTrayOverlay.visibility = View.GONE
                rightClickMenuOverlay.visibility = View.GONE
            }
        }

        // 1. Hình nền toàn màn hình HD
        wallpaperImage = ImageView(uiContext).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        rootLayout.addView(wallpaperImage)

        // 2. Lưới lối tắt ứng dụng trên mặt Desktop bên trái (3 cột x 5 hàng = 15 app giống PC!)
        val desktopScroll = ScrollView(uiContext).apply {
            isVerticalScrollBarEnabled = false
        }
        desktopGridContainer = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
        }
        desktopScroll.addView(desktopGridContainer)
        rootLayout.addView(
            desktopScroll,
            FrameLayout.LayoutParams(
                dp(310),
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.TOP or Gravity.START
            ).apply {
                leftMargin = dp(18)
                topMargin = dp(18)
                bottomMargin = dp(122)
            }
        )

        // 3. Hàng icon nổi ở giữa phía trên Taskbar (khớp giao diện Samsung DeX)
        centerDockRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#59000000"))
                cornerRadius = dp(24).toFloat()
            }
        }
        rootLayout.addView(
            centerDockRow,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(60) }
        )

        // 4. Menu Start hiển thị TOÀN BỘ 100% Ứng dụng trên Z Flip 5
        buildStartMenuOverlay()
        rootLayout.addView(
            startMenuOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ).apply {
                setMargins(dp(44), dp(26), dp(44), dp(60))
            }
        )

        // 5. Bảng Quick Tray góc dưới phải
        buildQuickTrayOverlay()
        rootLayout.addView(
            quickTrayOverlay,
            FrameLayout.LayoutParams(
                dp(340),
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply {
                rightMargin = dp(16)
                bottomMargin = dp(58)
            }
        )

        // 5.5. Menu Chuột phải ngữ cảnh chuẩn S24 Ultra DeX
        buildRightClickMenuOverlay()
        rootLayout.addView(
            rightClickMenuOverlay,
            FrameLayout.LayoutParams(dp(220), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
        )

        // 6. Thanh Taskbar Samsung DeX PC cố định cạnh dưới
        val taskbar = buildTaskbar()
        rootLayout.addView(
            taskbar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                dp(48),
                Gravity.BOTTOM
            )
        )

        // 7. Lớp con trỏ Chuột PC trên cùng
        cursorOverlay = PcCursorView(uiContext).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        rootLayout.addView(cursorOverlay)
    }

    private fun buildStartMenuOverlay() {
        startMenuOverlay = FrameLayout(uiContext).apply {
            visibility = View.GONE
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F2111827"))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.parseColor("#33FFFFFF"))
            }
            setPadding(dp(18), dp(14), dp(18), dp(14))
            setOnClickListener { /* Giữ menu mở khi bấm vùng trống */ }
        }

        val container = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val topRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }

        startMenuTitle = TextView(uiContext).apply {
            text = "Đang tải ứng dụng Galaxy Z Flip 5..."
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        topRow.addView(startMenuTitle)

        placementChipMap.clear()
        DexWindowPlacement.entries.forEach { mode ->
            val chip = TextView(uiContext).apply {
                text = mode.label
                textSize = 11f
                setTextColor(Color.WHITE)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(6) }
                background = pillBg(if (mode == currentPlacement) "#2563EB" else "#1F2937", 14)
                setOnClickListener {
                    currentPlacement = mode
                    placementChipMap.forEach { (m, view) ->
                        view.background = pillBg(if (m == currentPlacement) "#2563EB" else "#1F2937", 14)
                    }
                    Toast.makeText(hostContext, "Chế độ cửa sổ DeX: ${mode.label}", Toast.LENGTH_SHORT).show()
                }
            }
            placementChipMap[mode] = chip
            topRow.addView(chip)
        }

        val closeBtn = TextView(uiContext).apply {
            text = "✕"
            textSize = 16f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(dp(14), dp(4), dp(6), dp(4))
            setOnClickListener { startMenuOverlay.visibility = View.GONE }
        }
        topRow.addView(closeBtn)
        container.addView(topRow)

        val appsScroll = ScrollView(uiContext).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        startMenuGrid = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
        }
        appsScroll.addView(startMenuGrid)
        container.addView(appsScroll)
        startMenuOverlay.addView(container)
    }

    private fun buildQuickTrayOverlay() {
        quickTrayOverlay = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F2111827"))
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.parseColor("#33FFFFFF"))
            }
            setOnClickListener { /* Nuốt click */ }
        }

        val headerRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        quickTrayHeader = TextView(uiContext).apply {
            text = "Pixdesk PC • Galaxy Z Flip 5"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val exitBtn = TextView(uiContext).apply {
            text = "Thoát DeX"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FCA5A5"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = pillBg("#450A0A", 12)
            setOnClickListener {
                quickTrayOverlay.visibility = View.GONE
                onExitDesktop()
            }
        }
        headerRow.addView(quickTrayHeader)
        headerRow.addView(exitBtn)
        quickTrayOverlay.addView(headerRow)

        val toggleRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        fun trayBtn(label: String, action: () -> Unit): TextView = TextView(uiContext).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(6), dp(10), dp(6), dp(10))
            background = pillBg("#1E293B", 14)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(3), 0, dp(3), 0)
            }
            setOnClickListener { action() }
        }

        trayWifiBtn = trayBtn("Wi-Fi") { quickActions.toggleWifiDirect(onRefreshed = { refreshStatusAsync() }) }
        trayBtBtn = trayBtn("BT") { quickActions.toggleBluetoothDirect(onRefreshed = { refreshStatusAsync() }) }
        trayDataBtn = trayBtn("4G/5G") { quickActions.toggleMobileDataDirect(onRefreshed = { refreshStatusAsync() }) }
        trayHotspotBtn = trayBtn("Phát") { quickActions.toggleHotspotDirect(onRefreshed = { refreshStatusAsync() }) }
        trayFlashBtn = trayBtn("Đèn") { quickActions.toggleFlashlight(); refreshStatusAsync() }
        toggleRow.addView(trayWifiBtn)
        toggleRow.addView(trayBtBtn)
        toggleRow.addView(trayDataBtn)
        toggleRow.addView(trayHotspotBtn)
        toggleRow.addView(trayFlashBtn)
        quickTrayOverlay.addView(toggleRow)

        val volRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        quickTrayVolLabel = TextView(uiContext).apply {
            text = "Âm lượng: 50%"
            textSize = 12f
            setTextColor(Color.parseColor("#E2E8F0"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val volDown = trayBtn("−") {
            val next = (currentToggleState.mediaVolumeFraction - 0.1f).coerceIn(0f, 1f)
            quickActions.setMediaVolumeFraction(next)
            currentToggleState = currentToggleState.copy(mediaVolumeFraction = next)
            quickTrayVolLabel.text = "Âm lượng: ${(next * 100).toInt()}%"
        }.apply { layoutParams = LinearLayout.LayoutParams(dp(44), dp(34)).apply { marginEnd = dp(6) } }
        val volUp = trayBtn("+") {
            val next = (currentToggleState.mediaVolumeFraction + 0.1f).coerceIn(0f, 1f)
            quickActions.setMediaVolumeFraction(next)
            currentToggleState = currentToggleState.copy(mediaVolumeFraction = next)
            quickTrayVolLabel.text = "Âm lượng: ${(next * 100).toInt()}%"
        }.apply { layoutParams = LinearLayout.LayoutParams(dp(44), dp(34)) }

        volRow.addView(quickTrayVolLabel)
        volRow.addView(volDown)
        volRow.addView(volUp)
        quickTrayOverlay.addView(volRow)

        trayUpdateBtn = TextView(uiContext).apply {
            text = "Kiểm tra & Cập nhật Pixdesk"
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = pillBg("#1E293B", 14)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            setOnClickListener { handleDexUpdateButtonClick() }
        }
        quickTrayOverlay.addView(trayUpdateBtn)

        val wpBtn = TextView(uiContext).apply {
            text = "Đổi chủ đề hình nền Desktop"
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = pillBg("#2563EB", 14)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
            setOnClickListener {
                val cur = appRepository.loadPixdeskSettings()
                val list = PixdeskWallpaperPreset.entries
                val nextPreset = list[(list.indexOf(cur.wallpaperPreset) + 1) % list.size]
                appRepository.savePixdeskSettings(cur.copy(wallpaperPreset = nextPreset, customWallpaperUri = null))
                loadWallpaperAsync()
            }
        }
        quickTrayOverlay.addView(wpBtn)
    }

    private fun buildTaskbar(): LinearLayout {
        val taskbar = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(4), dp(14), dp(4))
            setBackgroundColor(Color.parseColor("#D9181E28"))
        }

        fun navBtn(label: String, onClick: () -> Unit): TextView = TextView(uiContext).apply {
            text = label
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener { onClick() }
        }

        taskbar.addView(navBtn("III") { FlipControlAccessibilityService.performRecents() })
        taskbar.addView(navBtn("○") {
            startMenuOverlay.visibility = View.GONE
            quickTrayOverlay.visibility = View.GONE
            rightClickMenuOverlay.visibility = View.GONE
        })
        taskbar.addView(navBtn("<") {
            if (startMenuOverlay.visibility == View.VISIBLE || quickTrayOverlay.visibility == View.VISIBLE) {
                startMenuOverlay.visibility = View.GONE
                quickTrayOverlay.visibility = View.GONE
            } else {
                FlipControlAccessibilityService.performBack()
            }
        })
        taskbar.addView(navBtn("🔍") { toggleStartMenu() })
        taskbar.addView(navBtn("⊞") { toggleStartMenu() })

        val barScroll = HorizontalScrollView(uiContext).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            }
        }
        taskbarAppsRow = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        barScroll.addView(taskbarAppsRow)
        taskbar.addView(barScroll)

        val rightTray = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(2), dp(6), dp(2))
            setOnClickListener {
                startMenuOverlay.visibility = View.GONE
                quickTrayOverlay.visibility = if (quickTrayOverlay.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
        }

        tempText = TextView(uiContext).apply {
            text = "36°C "
            textSize = 11f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(0, 0, dp(8), 0)
        }
        wifiStatusText = TextView(uiContext).apply {
            text = "Wi-Fi"
            textSize = 11f
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(0, 0, dp(8), 0)
        }
        batteryPill = TextView(uiContext).apply {
            text = "95"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setPadding(dp(7), dp(2), dp(7), dp(2))
            background = pillBg("#FFFFFF", 10)
        }
        clockDateText = TextView(uiContext).apply {
            text = "12:00 CH\nThứ 6, 18/12"
            textSize = 10f
            setTextColor(Color.WHITE)
            gravity = Gravity.END
            setPadding(dp(10), 0, 0, 0)
        }

        rightTray.addView(tempText)
        rightTray.addView(wifiStatusText)
        rightTray.addView(batteryPill)
        rightTray.addView(clockDateText)
        taskbar.addView(rightTray)

        return taskbar
    }

    private fun buildRightClickMenuOverlay() {
        rightClickMenuOverlay = LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F5141A24"))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor("#38FFFFFF"))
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

        rightClickMenuOverlay.addView(menuItem("Tất cả ứng dụng (Start)") { toggleStartMenu() })
        rightClickMenuOverlay.addView(menuItem("Đổi hình nền Samsung DeX") {
            val cur = appRepository.loadPixdeskSettings()
            val list = PixdeskWallpaperPreset.entries
            val nextPreset = list[(list.indexOf(cur.wallpaperPreset) + 1) % list.size]
            appRepository.savePixdeskSettings(cur.copy(wallpaperPreset = nextPreset, customWallpaperUri = null))
            loadWallpaperAsync()
        })
        rightClickMenuOverlay.addView(menuItem("Cài đặt nhanh DeX") {
            startMenuOverlay.visibility = View.GONE
            quickTrayOverlay.visibility = View.VISIBLE
        })
        rightClickMenuOverlay.addView(menuItem("Thoát chế độ DeX", danger = true) { onExitDesktop() })
    }

    private fun toggleStartMenu() {
        quickTrayOverlay.visibility = View.GONE
        rightClickMenuOverlay.visibility = View.GONE
        startMenuOverlay.visibility = if (startMenuOverlay.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    fun toggleStartMenuFromTouchpad() {
        if (!isShowingProvider()) return
        mainHandler.post { toggleStartMenu() }
    }

    fun showDesktopFromTouchpad() {
        if (!isShowingProvider()) return
        mainHandler.post {
            startMenuOverlay.visibility = View.GONE
            quickTrayOverlay.visibility = View.GONE
            rightClickMenuOverlay.visibility = View.GONE
        }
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
                        quickTrayOverlay.visibility = View.GONE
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
        if (!::trayUpdateBtn.isInitialized) return
        when {
            st.downloading -> {
                trayUpdateBtn.text = "Đang tải cập nhật ${(st.downloadProgress * 100).toInt()}%..."
                trayUpdateBtn.background = pillBg("#0284C7", 14)
            }
            st.checking -> {
                trayUpdateBtn.text = "Đang kiểm tra bản cập nhật..."
                trayUpdateBtn.background = pillBg("#334155", 14)
            }
            st.availableUpdate != null -> {
                trayUpdateBtn.text = "Tải & Cài ${st.availableUpdate.tagName} ngay trên DeX"
                trayUpdateBtn.background = pillBg("#16A34A", 14)
            }
            else -> {
                trayUpdateBtn.text = "Kiểm tra & Cập nhật Pixdesk"
                trayUpdateBtn.background = pillBg("#1E293B", 14)
            }
        }
    }

    fun startDataSyncLoop() {
        loadWallpaperAsync()
        scope.launch {
            PixdeskAutoUpdater.state.collect { updState ->
                withContext(Dispatchers.Main) { applyUpdateButtonState(updState) }
            }
        }
        scope.launch {
            PixdeskAutoUpdater.checkForUpdates(force = false)
        }
        scope.launch {
            val loaded = runCatching { appRepository.loadInstalledApps() }.getOrDefault(emptyList())
            val settings = appRepository.loadPixdeskSettings()
            val visible = loaded.filterNot { it.packageName in settings.hiddenPackages }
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
                delay(10_000L)
            }
        }
    }

    private fun refreshStatusAsync() {
        scope.launch {
            delay(850L)
            val st = runCatching { quickActions.readState() }.getOrDefault(SystemToggleState())
            withContext(Dispatchers.Main) { applyStatusState(st) }
        }
    }

    private fun loadWallpaperAsync() {
        val settings = appRepository.loadPixdeskSettings()
        scope.launch {
            val bmp: Bitmap? = appRepository.loadSampledWallpaper(settings.customWallpaperUri, maxDimPx = 1920)
            withContext(Dispatchers.Main) {
                if (bmp != null) {
                    wallpaperImage.setImageBitmap(bmp)
                    wallpaperImage.visibility = View.VISIBLE
                } else {
                    wallpaperImage.visibility = View.GONE
                    val wp = settings.wallpaperPreset
                    // Tránh màn hình rời trông như "màn đen tắt nguồn" nếu user chọn AMOLED_PURE
                    val colors = if (wp == PixdeskWallpaperPreset.AMOLED_PURE) {
                        intArrayOf(
                            Color.parseColor("#0F172A"),
                            Color.parseColor("#1E293B"),
                            Color.parseColor("#0B1628")
                        )
                    } else {
                        intArrayOf(
                            wp.topLeftHex.toInt(),
                            wp.topRightHex.toInt(),
                            wp.bottomLeftHex.toInt(),
                            wp.bottomRightHex.toInt()
                        )
                    }
                    rootLayout.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors)
                }
            }
        }
    }

    private fun applyStatusState(st: SystemToggleState) {
        currentToggleState = st
        tempText.text = "${st.batteryTempC.toInt()}°C"
        wifiStatusText.text = if (st.wifiConnected) "Wi-Fi" else "Off"
        batteryPill.text = "${st.batteryPercent}"
        quickTrayHeader.text = "Pixdesk PC • Pin ${st.batteryPercent}% • ${st.batteryTempC.toInt()}°C"
        quickTrayVolLabel.text = "Âm lượng: ${(st.mediaVolumeFraction * 100).toInt()}%"
        if (::trayWifiBtn.isInitialized) {
            trayWifiBtn.background = pillBg(if (st.wifiConnected) "#2563EB" else "#1E293B", 14)
            trayBtBtn.background = pillBg(if (st.bluetoothEnabled) "#2563EB" else "#1E293B", 14)
            trayDataBtn.background = pillBg(if (st.mobileDataConnected) "#2563EB" else "#1E293B", 14)
            trayHotspotBtn.background = pillBg(if (st.hotspotEnabled) "#2563EB" else "#1E293B", 14)
            trayFlashBtn.background = pillBg(if (st.flashlightOn) "#2563EB" else "#1E293B", 14)
        }

        val cal = Calendar.getInstance()
        val h24 = cal.get(Calendar.HOUR_OF_DAY)
        val h12 = if (h24 == 0) 12 else if (h24 > 12) h24 - 12 else h24
        val amPm = if (h24 < 12) "SA" else "CH"
        val dow = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.SUNDAY -> "CN"
            Calendar.MONDAY -> "Thứ 2"
            Calendar.TUESDAY -> "Thứ 3"
            Calendar.WEDNESDAY -> "Thứ 4"
            Calendar.THURSDAY -> "Thứ 5"
            Calendar.FRIDAY -> "Thứ 6"
            Calendar.SATURDAY -> "Thứ 7"
            else -> ""
        }
        clockDateText.text = "%d:%02d %s\n%s, %d/%d".format(
            h12, cal.get(Calendar.MINUTE), amPm, dow,
            cal.get(Calendar.DAY_OF_MONTH), cal.get(Calendar.MONTH) + 1
        )
    }

    private fun renderAppViews() {
        startMenuTitle.text = "Tất cả ứng dụng Z Flip 5 (${allApps.size})"

        desktopGridContainer.removeAllViews()
        allApps.take(15).chunked(3).forEach { rowApps ->
            val row = LinearLayout(uiContext).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            rowApps.forEach { app -> row.addView(buildDesktopIconTile(app)) }
            repeat(3 - rowApps.size) {
                row.addView(View(uiContext).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
            }
            desktopGridContainer.addView(row)
        }

        val dockApps = pickCenterDockApps()
        centerDockRow.removeAllViews()
        dockApps.forEach { app ->
            val iv = ImageView(uiContext).apply {
                app.iconBitmap?.let { setImageBitmap(it) }
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { setMargins(dp(7), 0, dp(7), 0) }
                setOnClickListener { launchAppFromDex(app) }
            }
            centerDockRow.addView(iv)
        }
        val allAppsDockBtn = TextView(uiContext).apply {
            text = "⊞"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#0F172A"))
            background = pillBg("#E6FFFFFF", 14)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { setMargins(dp(7), 0, dp(4), 0) }
            setOnClickListener { toggleStartMenu() }
        }
        centerDockRow.addView(allAppsDockBtn)

        renderTaskbarApps(dockApps)

        startMenuGrid.removeAllViews()
        allApps.chunked(6).forEach { rowApps ->
            val row = LinearLayout(uiContext).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            rowApps.forEach { app -> row.addView(buildDesktopIconTile(app, darkCard = false)) }
            repeat(6 - rowApps.size) {
                row.addView(View(uiContext).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
            }
            startMenuGrid.addView(row)
        }
    }

    private fun renderTaskbarApps(fallbackApps: List<AppItem>) {
        taskbarAppsRow.removeAllViews()
        val displayList = if (runningApps.isNotEmpty()) runningApps.take(8) else fallbackApps.take(5)
        displayList.forEach { app ->
            val wrap = LinearLayout(uiContext).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(6), dp(2), dp(6), dp(2))
                setOnClickListener { launchAppFromDex(app) }
            }
            val iv = ImageView(uiContext).apply {
                app.iconBitmap?.let { setImageBitmap(it) }
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            }
            val dot = View(uiContext).apply {
                layoutParams = LinearLayout.LayoutParams(dp(12), dp(2)).apply { topMargin = dp(2) }
                setBackgroundColor(if (runningApps.any { it.packageName == app.packageName }) Color.parseColor("#60A5FA") else Color.TRANSPARENT)
            }
            wrap.addView(iv)
            wrap.addView(dot)
            taskbarAppsRow.addView(wrap)
        }
    }

    private fun pickCenterDockApps(): List<AppItem> {
        val pinned = allApps.filter { it.isPinned }
        if (pinned.size >= 5) return pinned.take(7)
        val kw = listOf("gallery", "bộ sưu tập", "calendar", "lịch", "myfiles", "files", "settings", "cài đặt", "youtube", "chrome", "vending", "zalo")
        val picked = allApps.filter { a ->
            val p = a.packageName.lowercase()
            val l = a.label.lowercase()
            kw.any { p.contains(it) || l.contains(it) }
        }
        return (pinned + picked + allApps).distinctBy { it.packageName }.take(7)
    }

    private fun buildDesktopIconTile(app: AppItem, darkCard: Boolean = true): LinearLayout {
        return LinearLayout(uiContext).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(7), dp(4), dp(7))
            if (darkCard) {
                background = pillBg("#4D000000", 14)
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(4), 0, dp(4), 0)
            }
            setOnClickListener { launchAppFromDex(app) }

            val iv = ImageView(uiContext).apply {
                app.iconBitmap?.let { setImageBitmap(it) }
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
            }
            val tv = TextView(uiContext).apply {
                text = app.label
                textSize = 11f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
            }
            addView(iv)
            addView(tv)
        }
    }

    private fun launchAppFromDex(app: AppItem) {
        startMenuOverlay.visibility = View.GONE
        quickTrayOverlay.visibility = View.GONE
        rightClickMenuOverlay.visibility = View.GONE

        // Mở thẳng lên Màn hình rời DeX (allowFallbackToPhone = false -> TUYỆT ĐỐI KHÔNG nhảy về màn hình điện thoại!)
        val res = CoverAppLauncher.launchAppDetailed(
            context = hostContext,
            packageName = app.packageName,
            targetDisplayId = externalDisplay.displayId,
            placement = currentPlacement,
            activityName = app.activityName,
            allowFallbackToPhone = false
        )

        if (res.launched && res.landedOnTargetDisplay) {
            runningApps.removeAll { it.packageName == app.packageName }
            runningApps.add(0, app)
            renderTaskbarApps(pickCenterDockApps())
            onAppLaunchedHide()
        } else {
            Toast.makeText(
                hostContext,
                res.message ?: "One UI chặn mở app trực tiếp lên màn rời. Hãy ghép nối Gỡ lỗi Wi-Fi 1 lần trong Pixdesk để chạy 100% app trên DeX!",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    fun updateCursorPosition(xNorm: Float, yNorm: Float) {
        cursorNormX = xNorm.coerceIn(0f, 1f)
        cursorNormY = yNorm.coerceIn(0f, 1f)
        cursorOverlay.visibility = if (FlipControlAccessibilityService.isSystemCursorActive) View.GONE else View.VISIBLE
        if (cursorOverlay.visibility == View.VISIBLE) {
            cursorOverlay.setNormalizedPosition(cursorNormX, cursorNormY)
        }
        if (isDragging) {
            dispatchMotion(MotionEvent.ACTION_MOVE, dragDownTime, SystemClock.uptimeMillis())
        }
    }

    fun dispatchLeftClick(): Boolean {
        if (!isShowingProvider()) return false
        mainHandler.post {
            cursorOverlay.triggerClickPulse()
            val downTime = SystemClock.uptimeMillis()
            dispatchMotion(MotionEvent.ACTION_DOWN, downTime, downTime)
            mainHandler.postDelayed({
                dispatchMotion(MotionEvent.ACTION_UP, downTime, SystemClock.uptimeMillis())
            }, 38L)
        }
        return true
    }

    fun dispatchDoubleClick(): Boolean {
        if (!isShowingProvider()) return false
        dispatchLeftClick()
        mainHandler.postDelayed({ dispatchLeftClick() }, 105L)
        return true
    }

    fun dispatchRightClickContextMenu(): Boolean {
        if (!isShowingProvider()) return false
        mainHandler.post {
            cursorOverlay.triggerClickPulse()
            val x = (cursorNormX * rootLayout.width).toInt().coerceIn(dp(12), (rootLayout.width - dp(232)).coerceAtLeast(dp(12)))
            val y = (cursorNormY * rootLayout.height).toInt().coerceIn(dp(12), (rootLayout.height - dp(210)).coerceAtLeast(dp(12)))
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
                }, step * 22L)
            }
            mainHandler.postDelayed({
                val ex = (startX + deltaX).coerceIn(8f, (rootLayout.width - 8).toFloat())
                val ey = (startY + deltaY).coerceIn(8f, (rootLayout.height - 8).toFloat())
                sendTouch(MotionEvent.ACTION_UP, downTime, SystemClock.uptimeMillis(), ex, ey)
            }, (steps + 1) * 22L)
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

    private fun dp(v: Int): Int {
        val density = uiContext.resources?.displayMetrics?.density?.takeIf { it > 0f } ?: 1f
        return (v * density).toInt().coerceAtLeast(1)
    }

    fun dispose() {
        refreshJob?.cancel()
        scope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        isDragging = false
    }
}

private class PcCursorView(context: Context) : View(context) {
    private var normX = 0.5f
    private var normY = 0.5f
    private var pulseAlpha = 0

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0F172A")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#60A5FA")
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }
    private val pointerPath = Path()

    fun setNormalizedPosition(x: Float, y: Float) {
        normX = x
        normY = y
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
        val x = normX * width
        val y = normY * height
        if (pulseAlpha > 0) {
            ripplePaint.alpha = pulseAlpha
            canvas.drawCircle(x, y, 18f, ripplePaint)
        }
        pointerPath.reset()
        pointerPath.moveTo(x, y)
        pointerPath.lineTo(x, y + 36f)
        pointerPath.lineTo(x + 10f, y + 27f)
        pointerPath.lineTo(x + 19f, y + 42f)
        pointerPath.lineTo(x + 24f, y + 39f)
        pointerPath.lineTo(x + 15f, y + 24f)
        pointerPath.lineTo(x + 29f, y + 24f)
        pointerPath.close()

        canvas.drawPath(pointerPath, fillPaint)
        canvas.drawPath(pointerPath, strokePaint)
    }
}
