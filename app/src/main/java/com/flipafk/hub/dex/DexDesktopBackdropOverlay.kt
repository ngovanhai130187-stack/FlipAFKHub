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
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.PixdeskWallpaperPreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lớp nền Desktop chuẩn Galaxy S24 Ultra One UI 9 (`TYPE_APPLICATION_OVERLAY`) dành riêng cho các màn hình
 * Smart View / Miracast Presentation-only (như `[TV] Samsung 7 Series` nơi Android không cấp `TaskDisplayArea` cho Activity):
 * - KHẮC PHỤC TRIỆT ĐỂ 100% LỖI MÀN HÌNH TIVI ĐEN THUI: luôn hiển thị hình nền gradient S24 Ultra rực rỡ
 *   (tuyệt đối KHÔNG để nền đen!), lưới icon ứng dụng sắc nét góc trái & thẻ đồng hồ/bố cục góc phải.
 * - Mọi icon & nút trên nền Desktop đều nhận click chính xác từ Bàn điều khiển điện thoại hoặc chuột USB/Bluetooth!
 * - Đồng hồ cập nhật theo `ACTION_TIME_TICK` (0 vòng lặp nền -> không sinh nhiệt!).
 */
class DexDesktopBackdropOverlay(
    private val hostContext: Context,
    val display: Display,
    private val appRepository: AppRepository,
    private val getPlacement: () -> DexWindowPlacement,
    private val onPlacementChanged: (DexWindowPlacement) -> Unit,
    private val onLaunchApp: (AppItem) -> Unit,
    private val onOpenAppsDrawer: () -> Unit,
    private val onOpenSearch: () -> Unit,
    private val onOpenQuickPanel: () -> Unit,
    private val onOpenAlilyAi: () -> Unit,
    private val onOpenPlayStore: () -> Unit = {}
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

    private var rootView: FrameLayout? = null
    private var wallpaperPhotoView: ImageView? = null
    private var shortcutsGrid: LinearLayout? = null
    private var clockTimeView: TextView? = null
    private var clockDateView: TextView? = null
    private var displayInfoView: TextView? = null
    private val modeButtons = mutableMapOf<DexWindowPlacement, TextView>()
    private var timeReceiverRegistered = false
    private var wallpaperPresetIndex = 0

    private val vibrantDesktopThemes = listOf(
        Triple("S24 Ultra Bình Minh", intArrayOf(Color.parseColor("#1B4F9C"), Color.parseColor("#2E86DE"), Color.parseColor("#6C5CE7")), "#38FFFFFF"),
        Triple("Đại Dương Kính Lỏng", intArrayOf(Color.parseColor("#0F4C81"), Color.parseColor("#1D84B5"), Color.parseColor("#2EC4B6")), "#38FFFFFF"),
        Triple("Hoàng Hôn San Hô", intArrayOf(Color.parseColor("#3B3B98"), Color.parseColor("#B33771"), Color.parseColor("#FD7272")), "#38FFFFFF"),
        Triple("Ngọc Bích Thanh Mát", intArrayOf(Color.parseColor("#125B50"), Color.parseColor("#1E9683"), Color.parseColor("#4DA8DA")), "#38FFFFFF")
    )

    private val timeTickReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateClockText()
        }
    }

    val isShowing: Boolean get() = rootView?.isAttachedToWindow == true

    private fun dp(v: Int): Int = (v * density).toInt().coerceAtLeast(1)

    @Suppress("DEPRECATION")
    private fun displaySizePx(): Pair<Int, Int> {
        val dm = DisplayMetrics()
        runCatching { display.getRealMetrics(dm) }
        val w = dm.widthPixels.takeIf { it > 0 } ?: 1920
        val h = dm.heightPixels.takeIf { it > 0 } ?: 1080
        return w to h
    }

    fun show(): Boolean {
        if (rootView != null) return true
        val (screenW, screenH) = displaySizePx()
        val overscanPct = ExternalDisplayManager.state.value.profile.overscanPercent
        val (padX, padY) = ExternalDisplayManager.computeOverscanInsetsPx(screenW, screenH, overscanPct)
        val isPortrait = screenH > screenW

        val root = FrameLayout(ctx).apply {
            background = buildDesktopWallpaperDrawable()
        }

        val bgPhoto = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
        }
        wallpaperPhotoView = bgPhoto
        root.addView(bgPhoto, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        // Lớp phủ ánh sáng mềm làm nổi bật icon & đồng hồ kính lỏng One UI 9
        val contentFrame = FrameLayout(ctx).apply {
            setPadding(dp(26) + padX, dp(22) + padY, dp(26) + padX, dp(78) + padY)
        }

        // 1. Lưới Shortcut Ứng dụng góc trái chuẩn Galaxy S24 Ultra DeX (3 cột × 4 hàng)
        val gridCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        shortcutsGrid = gridCol
        val gridWidth = if (isPortrait) FrameLayout.LayoutParams.MATCH_PARENT else dp(380).coerceAtMost((screenW * 0.42f).toInt())
        contentFrame.addView(
            gridCol,
            FrameLayout.LayoutParams(gridWidth, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
        )

        // 2. Thẻ Đồng hồ & Điều khiển nhanh Galaxy S24 Ultra kính lỏng góc trên phải
        if (!isPortrait) {
            val clockCard = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
                setPadding(dp(24), dp(18), dp(24), dp(18))
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(Color.parseColor("#55FFFFFF"), Color.parseColor("#301E3A5F"))
                ).apply {
                    cornerRadius = dp(28).toFloat()
                    setStroke(dp(1), Color.parseColor("#78FFFFFF"))
                }
            }

            clockCard.addView(TextView(ctx).apply {
                text = "SAMSUNG DeX · GALAXY S24 ULTRA"
                textSize = 10.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#E0F2FE"))
                letterSpacing = 0.14f
            })

            val timeTv = TextView(ctx).apply {
                textSize = 48f
                typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                setTextColor(Color.WHITE)
            }
            clockTimeView = timeTv
            clockCard.addView(timeTv)

            val dateTv = TextView(ctx).apply {
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#F1F5F9"))
            }
            clockDateView = dateTv
            clockCard.addView(dateTv)

            val infoTv = TextView(ctx).apply {
                val snap = ExternalDisplayManager.state.value.activeDisplay
                text = if (snap.isConnected) snap.statusBadgeText() else "Samsung DeX · Display #${display.displayId}"
                textSize = 11f
                setTextColor(Color.parseColor("#BAE6FD"))
                setPadding(0, dp(4), 0, dp(12))
            }
            displayInfoView = infoTv
            clockCard.addView(infoTv)

            // 4 nút chọn bố cục cửa sổ
            val modesRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            modeButtons.clear()
            listOf(
                DexWindowPlacement.FLOATING to "Cửa sổ",
                DexWindowPlacement.LEFT_HALF to "Trái 50%",
                DexWindowPlacement.RIGHT_HALF to "Phải 50%",
                DexWindowPlacement.FULLSCREEN to "Toàn màn"
            ).forEach { (mode, label) ->
                val btn = TextView(ctx).apply {
                    text = label
                    textSize = 11f
                    setTypeface(null, Typeface.BOLD)
                    setPadding(dp(11), dp(6), dp(11), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dp(6) }
                    isClickable = true
                    setOnClickListener {
                        onPlacementChanged(mode)
                        refreshModeChips()
                    }
                }
                modeButtons[mode] = btn
                modesRow.addView(btn)
            }
            refreshModeChips()
            clockCard.addView(modesRow)

            // Hàng phím tắt nhanh trên màn hình chính DeX
            val quickRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }
            listOf(
                "⊞ Ứng dụng" to onOpenAppsDrawer,
                "🛍 Kho CH Play" to onOpenPlayStore,
                "🔍 Tìm" to onOpenSearch,
                "✦ Alily AI" to onOpenAlilyAi,
                "🎨 Đổi nền" to { cycleWallpaperTheme() },
                "⚙ Nhanh" to onOpenQuickPanel
            ).forEach { (title, act) ->
                quickRow.addView(TextView(ctx).apply {
                    text = title
                    textSize = 11f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#42FFFFFF"))
                        cornerRadius = dp(14).toFloat()
                        setStroke(dp(1), Color.parseColor("#66FFFFFF"))
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dp(6) }
                    isClickable = true
                    setOnClickListener { act() }
                })
            }
            clockCard.addView(quickRow)

            contentFrame.addView(
                clockCard,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.END
                )
            )
        }

        root.addView(contentFrame, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.OPAQUE
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            windowAnimations = 0
            setTitle("PixdeskDexDesktopBackdrop")
        }

        val added = runCatching { wm.addView(root, lp); true }.getOrDefault(false)
        if (!added) return false

        rootView = root
        updateClockText()
        registerClockReceiver()
        loadWallpaperAndShortcutsAsync()
        return true
    }

    fun dismiss() {
        if (timeReceiverRegistered) {
            runCatching { ctx.unregisterReceiver(timeTickReceiver) }
            timeReceiverRegistered = false
        }
        scope.cancel()
        val v = rootView
        rootView = null
        wallpaperPhotoView = null
        shortcutsGrid = null
        clockTimeView = null
        clockDateView = null
        displayInfoView = null
        modeButtons.clear()
        if (v != null) runCatching { wm.removeViewImmediate(v) }
    }

    fun refreshThemeAndApps() {
        mainHandler.post {
            rootView?.background = buildDesktopWallpaperDrawable()
            refreshModeChips()
            updateClockText()
            loadWallpaperAndShortcutsAsync()
        }
    }

    private fun cycleWallpaperTheme() {
        wallpaperPresetIndex = (wallpaperPresetIndex + 1) % vibrantDesktopThemes.size
        wallpaperPhotoView?.visibility = View.GONE
        rootView?.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            vibrantDesktopThemes[wallpaperPresetIndex].second
        )
    }

    private fun buildDesktopWallpaperDrawable(): GradientDrawable {
        val wp = AppRepository.settingsFlow.value.wallpaperPreset
        // KHÔNG BAO GIỜ để nền đen tuyền trên Samsung DeX! Nếu preset cũ là Obsidian/AMOLED đen -> tự chuyển sang S24 Ultra Bình Minh xanh sáng đẹp!
        val isBlackPreset = wp == PixdeskWallpaperPreset.AMOLED_PURE || wp == PixdeskWallpaperPreset.APPLLAMA_OBSIDIAN
        val colors = if (isBlackPreset) {
            vibrantDesktopThemes[wallpaperPresetIndex].second
        } else {
            intArrayOf(wp.topLeftHex.toInt(), wp.topRightHex.toInt(), wp.bottomRightHex.toInt())
        }
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, colors)
    }

    private fun loadWallpaperAndShortcutsAsync() {
        val settings = AppRepository.settingsFlow.value
        scope.launch {
            val customUri = settings.customWallpaperUri
            if (!customUri.isNullOrBlank()) {
                val bmp = appRepository.loadSampledWallpaper(customUri, maxDimPx = 1920)
                if (bmp != null && rootView != null) {
                    wallpaperPhotoView?.setImageBitmap(bmp)
                    wallpaperPhotoView?.visibility = View.VISIBLE
                }
            } else {
                wallpaperPhotoView?.visibility = View.GONE
            }

            val loaded = withContext(Dispatchers.IO) {
                val raw = runCatching { appRepository.loadInstalledApps() }.getOrDefault(emptyList())
                DexAppCompatibilityFilter.filterAppsForExternalDex(
                    context = hostContext,
                    apps = raw,
                    externalDisplayId = display.displayId,
                    hiddenPackages = settings.hiddenPackages
                )
            }
            if (rootView == null) return@launch

            val preferredOrder = listOf(
                "com.android.chrome",
                "com.sec.android.app.sbrowser",
                "com.google.android.youtube",
                "com.sec.android.gallery3d",
                "com.sec.android.app.myfiles",
                "com.samsung.android.messaging",
                "com.zing.zalo",
                "com.facebook.katana",
                "com.google.android.apps.maps",
                "com.samsung.android.app.notes",
                "com.sec.android.app.popupcalculator",
                "com.android.settings"
            )
            val pinned = loaded.filter { it.isPinned }
            val defaults = preferredOrder.mapNotNull { pkg -> loaded.firstOrNull { it.packageName == pkg } }
            val picks = (pinned + defaults + loaded).distinctBy { it.packageName }.take(12)
            renderShortcuts(picks)
        }
    }

    private fun renderShortcuts(apps: List<AppItem>) {
        val grid = shortcutsGrid ?: return
        grid.removeAllViews()
        val isDarkText = !AppRepository.settingsFlow.value.wallpaperPreset.isDark &&
            AppRepository.settingsFlow.value.wallpaperPreset != PixdeskWallpaperPreset.APPLLAMA_OBSIDIAN &&
            AppRepository.settingsFlow.value.wallpaperPreset != PixdeskWallpaperPreset.AMOLED_PURE &&
            wallpaperPhotoView?.visibility != View.VISIBLE
        val tileBgHex = if (isDarkText) "#88FFFFFF" else "#38FFFFFF"
        val tileStrokeHex = if (isDarkText) "#B8FFFFFF" else "#55FFFFFF"
        val labelColor = if (isDarkText) Color.parseColor("#0F172A") else Color.WHITE

        apps.chunked(3).forEach { rowApps ->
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
                    setPadding(dp(8), dp(10), dp(8), dp(10))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor(tileBgHex))
                        cornerRadius = dp(20).toFloat()
                        setStroke(dp(1), Color.parseColor(tileStrokeHex))
                    }
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(10)
                    }
                    isClickable = true
                    setOnClickListener { onLaunchApp(app) }
                }
                val icon = ImageView(ctx).apply {
                    app.iconBitmap?.let { setImageBitmap(it) }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(50), dp(50))
                }
                val lbl = TextView(ctx).apply {
                    text = app.label
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(labelColor)
                    gravity = Gravity.CENTER
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                }
                cell.addView(icon)
                cell.addView(lbl)
                row.addView(cell)
            }
            repeat(3 - rowApps.size) {
                row.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
            }
            grid.addView(row)
        }
    }

    private fun refreshModeChips() {
        val active = getPlacement()
        modeButtons.forEach { (mode, tv) ->
            val sel = mode == active
            tv.background = GradientDrawable().apply {
                setColor(Color.parseColor(if (sel) "#2563EB" else "#38FFFFFF"))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor(if (sel) "#93C5FD" else "#58FFFFFF"))
            }
            tv.setTextColor(Color.WHITE)
        }
    }

    private fun updateClockText() {
        val now = Date()
        clockTimeView?.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
        val dateStr = SimpleDateFormat("EEEE, dd/MM/yyyy", Locale("vi", "VN")).format(now)
        clockDateView?.text = dateStr.replaceFirstChar { it.uppercase() }
        val snap = ExternalDisplayManager.state.value.activeDisplay
        if (snap.isConnected) {
            displayInfoView?.text = snap.statusBadgeText()
        }
    }

    private fun registerClockReceiver() {
        if (timeReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(timeTickReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                ctx.registerReceiver(timeTickReceiver, filter)
            }
            timeReceiverRegistered = true
        }
    }

    /** Cho phép con trỏ DeX từ điện thoại bấm trực tiếp vào icon shortcut & widget trên nền Desktop TV! */
    fun hitTestAndClick(screenX: Float, screenY: Float): Boolean {
        val root = rootView ?: return false
        if (!root.isAttachedToWindow) return false
        val hit = findClickableAt(root, screenX, screenY) ?: return false
        mainHandler.post { hit.performClick() }
        return true
    }

    private fun findClickableAt(view: View, xInRoot: Float, yInRoot: Float): View? {
        if (view.visibility != View.VISIBLE) return null
        val root = rootView ?: return null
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
                val child = findClickableAt(view.getChildAt(i), xInRoot, yInRoot)
                if (child != null) return child
            }
        }
        return if (view.isClickable && view.isEnabled && view !== root) view else null
    }
}
