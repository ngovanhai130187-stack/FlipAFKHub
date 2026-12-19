package com.flipafk.hub.dex

import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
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
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.DexWindowPlacement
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
 * Giao diện Samsung DeX PC bằng Native Android View thuần trên android.app.Presentation (v12.0):
 * - Đảm bảo HIỂN THỊ 100% FULL-SCREEN trên màn hình rời HDMI/USB-C (Dell) & TV Miracast từ Galaxy Z Flip 5
 *   (KHÔNG bị lỗi Compose Recomposer trên màn phụ, KHÔNG bị Samsung khóa DeX gốc!)
 * - Đầy đủ 100% giao diện & tính năng giống Samsung DeX Ảnh 1:
 *   + Hình nền HD (ảnh từ Thư viện hoặc preset Samsung DeX)
 *   + Lưới 15 lối tắt ứng dụng trực tiếp trên Desktop bên trái
 *   + Thanh Dock nổi ở giữa phía trên Taskbar (7 app + nút 9 chấm ⊞ mở Menu Start)
 *   + Menu Start toàn màn hình hiển thị TOÀN BỘ 100% ứng dụng trên Z Flip 5 (cuộn mượt + chọn chế độ cửa sổ)
 *   + Thanh Taskbar cạnh dưới: III / ○ / < • Tìm kiếm / ⊞ / App đang chạy có gạch xanh • Nhiệt độ / Wi-Fi / Pin / Giờ-Ngày TV
 *   + Quick Tray góc dưới phải: Wi-Fi / Bluetooth / Dữ liệu / Đèn pin / Âm lượng - + / Đổi hình nền / Thoát DeX
 *   + Con trỏ Chuột PC căn đỉnh (0,0) + bơm MotionEvent trực tiếp -> bấm, cuộn, click đúp, chuột phải 100% chính xác!
 */
class DexPcPresentation(
    private val hostContext: Context,
    private val externalDisplay: Display,
    private val appRepository: AppRepository,
    private val quickActions: QuickActionsController,
    private val useOverlayWindowType: Boolean = false,
    private val onAppLaunchedHidePresentation: () -> Unit = {},
    private val onExitDesktop: () -> Unit = {}
) : Presentation(hostContext, externalDisplay) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var refreshJob: Job? = null

    private lateinit var rootLayout: FrameLayout
    private lateinit var wallpaperImage: ImageView
    private lateinit var desktopGridContainer: LinearLayout
    private lateinit var centerDockRow: LinearLayout
    private lateinit var taskbarAppsRow: LinearLayout
    private lateinit var startMenuOverlay: FrameLayout
    private lateinit var startMenuGrid: LinearLayout
    private lateinit var startMenuTitle: TextView
    private lateinit var quickTrayOverlay: LinearLayout
    private lateinit var quickTrayHeader: TextView
    private lateinit var quickTrayVolLabel: TextView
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
    private lateinit var cursorOverlay: PcCursorView

    private var allApps: List<AppItem> = emptyList()
    private var runningApps: MutableList<AppItem> = mutableListOf()
    private var currentToggleState: SystemToggleState = SystemToggleState()
    private var currentPlacement: DexWindowPlacement = DexWindowPlacement.FULLSCREEN

    private var cursorNormX = 0.5f
    private var cursorNormY = 0.5f
    private var isDragging = false
    private var dragDownTime = 0L

    init {
        // Phải đặt TYPE_APPLICATION_OVERLAY TRƯỚC khi show() chạy trên Android 8+ khi mở từ Service!
        if (useOverlayWindowType && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Settings.canDrawOverlays(hostContext)) {
            window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        }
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window?.insetsController?.let { c ->
                c.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }

        rootLayout = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#1A365D"), Color.parseColor("#0F172A"), Color.parseColor("#070B14"))
            )
            setOnClickListener {
                startMenuOverlay.visibility = View.GONE
                quickTrayOverlay.visibility = View.GONE
                rightClickMenuOverlay.visibility = View.GONE
            }
        }

        // 1. Hình nền toàn màn hình HD
        wallpaperImage = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        rootLayout.addView(wallpaperImage)

        // 2. Lưới lối tắt ứng dụng trên mặt Desktop bên trái (3 cột x 5 hàng = 15 app giống PC!)
        val desktopScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
        }
        desktopGridContainer = LinearLayout(context).apply {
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

        // 3. Hàng icon nổi ở giữa phía trên Taskbar (khớp Ảnh 1 Samsung DeX)
        centerDockRow = LinearLayout(context).apply {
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

        // 5. Bảng Quick Tray góc dưới phải (Wi-Fi, BT, 4G, Đèn pin, Âm lượng, Hình nền, Thoát DeX)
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

        // 5.5. Menu Chuột phải ngữ cảnh chuẩn S24 Ultra DeX (hiện đúng tại vị trí con trỏ khi chạm 2 ngón!)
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

        // 7. Lớp con trỏ Chuột PC trên cùng (đỉnh mũi tên căn chính xác tại (0, 0)!)
        cursorOverlay = PcCursorView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        rootLayout.addView(cursorOverlay)

        setContentView(rootLayout)
        startDataSyncLoop()
    }

    private fun buildStartMenuOverlay() {
        startMenuOverlay = FrameLayout(context).apply {
            visibility = View.GONE
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F2111827"))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.parseColor("#33FFFFFF"))
            }
            setPadding(dp(18), dp(14), dp(18), dp(14))
            setOnClickListener { /* Giữ menu mở khi bấm vùng trống */ }
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        // Thanh tiêu đề Start Menu + Chọn chế độ mở cửa sổ + Nút Đóng
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }

        startMenuTitle = TextView(context).apply {
            text = "Tất cả ứng dụng Galaxy Z Flip 5"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        topRow.addView(startMenuTitle)

        placementChipMap.clear()
        DexWindowPlacement.entries.forEach { mode ->
            val chip = TextView(context).apply {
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

        val closeBtn = TextView(context).apply {
            text = "✕"
            textSize = 16f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(dp(14), dp(4), dp(6), dp(4))
            setOnClickListener { startMenuOverlay.visibility = View.GONE }
        }
        topRow.addView(closeBtn)
        container.addView(topRow)

        val appsScroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        startMenuGrid = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        appsScroll.addView(startMenuGrid)
        container.addView(appsScroll)
        startMenuOverlay.addView(container)
    }

    private fun buildQuickTrayOverlay() {
        quickTrayOverlay = LinearLayout(context).apply {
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

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        quickTrayHeader = TextView(context).apply {
            text = "Pixdesk PC • Galaxy Z Flip 5"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val exitBtn = TextView(context).apply {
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

        // Hàng 4 nút nhanh không nhảy sang Cài đặt
        val toggleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        fun trayBtn(label: String, action: () -> Unit): TextView = TextView(context).apply {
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

        // Hàng chỉnh Âm lượng - / +
        val volRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        quickTrayVolLabel = TextView(context).apply {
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

        // Nút đổi chủ đề hình nền DeX
        val wpBtn = TextView(context).apply {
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
        val taskbar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(4), dp(14), dp(4))
            setBackgroundColor(Color.parseColor("#D9181E28"))
        }

        fun navBtn(label: String, onClick: () -> Unit): TextView = TextView(context).apply {
            text = label
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener { onClick() }
        }

        // Nhóm trái: Gần đây / Desktop / Quay lại
        taskbar.addView(navBtn("III") { FlipControlAccessibilityService.performRecents() })
        taskbar.addView(navBtn("○") {
            startMenuOverlay.visibility = View.GONE
            quickTrayOverlay.visibility = View.GONE
        })
        taskbar.addView(navBtn("<") {
            if (startMenuOverlay.visibility == View.VISIBLE || quickTrayOverlay.visibility == View.VISIBLE) {
                startMenuOverlay.visibility = View.GONE
                quickTrayOverlay.visibility = View.GONE
            } else {
                FlipControlAccessibilityService.performBack()
            }
        })

        // Nút Tìm kiếm + Nút 9 chấm ⊞ Menu Start
        taskbar.addView(navBtn("🔍") { toggleStartMenu() })
        taskbar.addView(navBtn("⊞") { toggleStartMenu() })

        // Hàng app ghim / đang chạy trên Taskbar
        val barScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            }
        }
        taskbarAppsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        barScroll.addView(taskbarAppsRow)
        taskbar.addView(barScroll)

        // Khay trạng thái bên phải (Nhiệt độ, Wi-Fi, Pin, Giờ/Ngày)
        val rightTray = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(2), dp(6), dp(2))
            setOnClickListener {
                startMenuOverlay.visibility = View.GONE
                quickTrayOverlay.visibility = if (quickTrayOverlay.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
        }

        tempText = TextView(context).apply {
            text = "36°C "
            textSize = 11f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(0, 0, dp(8), 0)
        }
        wifiStatusText = TextView(context).apply {
            text = "Wi-Fi"
            textSize = 11f
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(0, 0, dp(8), 0)
        }
        batteryPill = TextView(context).apply {
            text = "95"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setPadding(dp(7), dp(2), dp(7), dp(2))
            background = pillBg("#FFFFFF", 10)
        }
        clockDateText = TextView(context).apply {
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
        rightClickMenuOverlay = LinearLayout(context).apply {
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

        fun menuItem(label: String, danger: Boolean = false, onClick: () -> Unit): TextView = TextView(context).apply {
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
        if (!isShowing || !::startMenuOverlay.isInitialized) return
        mainHandler.post { toggleStartMenu() }
    }

    fun showDesktopFromTouchpad() {
        if (!isShowing || !::startMenuOverlay.isInitialized) return
        mainHandler.post {
            startMenuOverlay.visibility = View.GONE
            quickTrayOverlay.visibility = View.GONE
            rightClickMenuOverlay.visibility = View.GONE
        }
    }

    private fun startDataSyncLoop() {
        loadWallpaperAsync()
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
                withContext(Dispatchers.Main) {
                    applyStatusState(st)
                }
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
                    rootLayout.background = GradientDrawable(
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

        // 1. Lưới 15 lối tắt bên trái Desktop (3 cột)
        desktopGridContainer.removeAllViews()
        allApps.take(15).chunked(3).forEach { rowApps ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            rowApps.forEach { app ->
                row.addView(buildDesktopIconTile(app))
            }
            repeat(3 - rowApps.size) {
                row.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
            }
            desktopGridContainer.addView(row)
        }

        // 2. Thanh Dock nổi ở giữa phía trên Taskbar (7 app + nút ⊞ Tất cả ứng dụng)
        val dockApps = pickCenterDockApps()
        centerDockRow.removeAllViews()
        dockApps.forEach { app ->
            val iv = ImageView(context).apply {
                app.iconBitmap?.let { setImageBitmap(it) }
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { setMargins(dp(7), 0, dp(7), 0) }
                setOnClickListener { launchAppFromDex(app) }
            }
            centerDockRow.addView(iv)
        }
        val allAppsDockBtn = TextView(context).apply {
            text = "⊞"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#0F172A"))
            background = pillBg("#E6FFFFFF", 14)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { setMargins(dp(7), 0, dp(4), 0) }
            setOnClickListener { toggleStartMenu() }
        }
        centerDockRow.addView(allAppsDockBtn)

        // 3. Hàng Taskbar ở đáy
        renderTaskbarApps(dockApps)

        // 4. Lưới toàn bộ ứng dụng trong Menu Start (6 cột)
        startMenuGrid.removeAllViews()
        allApps.chunked(6).forEach { rowApps ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            rowApps.forEach { app ->
                row.addView(buildDesktopIconTile(app, darkCard = false))
            }
            repeat(6 - rowApps.size) {
                row.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
            }
            startMenuGrid.addView(row)
        }
    }

    private fun renderTaskbarApps(fallbackApps: List<AppItem>) {
        taskbarAppsRow.removeAllViews()
        val displayList = if (runningApps.isNotEmpty()) runningApps.take(8) else fallbackApps.take(5)
        displayList.forEach { app ->
            val wrap = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(6), dp(2), dp(6), dp(2))
                setOnClickListener { launchAppFromDex(app) }
            }
            val iv = ImageView(context).apply {
                app.iconBitmap?.let { setImageBitmap(it) }
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            }
            val dot = View(context).apply {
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
        return LinearLayout(context).apply {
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

            val iv = ImageView(context).apply {
                app.iconBitmap?.let { setImageBitmap(it) }
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
            }
            val tv = TextView(context).apply {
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
            // Chỉ ẩn Presentation SAU KHI ứng dụng đã mở thật trên màn hình rời DeX!
            onAppLaunchedHidePresentation()
        } else {
            Toast.makeText(
                hostContext,
                res.message ?: "One UI chặn mở app trực tiếp lên màn rời. Hãy ghép nối Gỡ lỗi Wi-Fi 1 lần trong Pixdesk để chạy 100% app trên DeX!",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // =========================================================================
    // ĐIỀU KHIỂN CHUỘT PC CHUẨN XÁC 100% TRÊN MÀN HÌNH RỜI (MotionEvent TRỰC TIẾP)
    // =========================================================================

    fun updateCursorPosition(xNorm: Float, yNorm: Float) {
        cursorNormX = xNorm.coerceIn(0f, 1f)
        cursorNormY = yNorm.coerceIn(0f, 1f)
        if (::cursorOverlay.isInitialized) {
            // Tránh 2 con trỏ chuột đè lên nhau: ẩn con trỏ nội bộ khi Trợ năng đã vẽ con trỏ hệ thống trên màn rời!
            cursorOverlay.visibility = if (FlipControlAccessibilityService.isSystemCursorActive) View.GONE else View.VISIBLE
            if (cursorOverlay.visibility == View.VISIBLE) {
                cursorOverlay.setNormalizedPosition(cursorNormX, cursorNormY)
            }
        }
        if (isDragging) {
            dispatchMotion(MotionEvent.ACTION_MOVE, dragDownTime, SystemClock.uptimeMillis())
        }
    }

    fun dispatchLeftClick(): Boolean {
        if (!isShowing || !::rootLayout.isInitialized) return false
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
        if (!isShowing || !::rootLayout.isInitialized) return false
        dispatchLeftClick()
        mainHandler.postDelayed({ dispatchLeftClick() }, 105L)
        return true
    }

    fun dispatchRightClickContextMenu(): Boolean {
        if (!isShowing || !::rootLayout.isInitialized) return false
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
        if (!isShowing || !::rootLayout.isInitialized || rootLayout.width <= 0) return false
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
        if (!isShowing || !::rootLayout.isInitialized) return false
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
        if (!::rootLayout.isInitialized || rootLayout.width <= 0 || rootLayout.height <= 0) return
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

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)

    override fun dismiss() {
        refreshJob?.cancel()
        scope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        isDragging = false
        super.dismiss()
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
