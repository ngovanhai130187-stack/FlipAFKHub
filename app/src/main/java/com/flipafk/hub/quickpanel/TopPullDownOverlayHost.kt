package com.flipafk.hub.quickpanel

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.flipafk.hub.cover.CoverCutoutRatioMode
import com.flipafk.hub.cover.CoverTaskGuard
import com.flipafk.hub.cover.InnerScreenRescueBridge
import com.flipafk.hub.cover.SafeRollbackWatchdog
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.fold.DeviceFoldMode
import com.flipafk.hub.fold.DeviceFoldStateMachine
import com.flipafk.hub.model.QuickToolId
import com.flipafk.hub.perf.SnapdragonThermalRamGovernor
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PixdeskNotificationListenerService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Hệ thống bắt cử chỉ kéo từ cạnh trên xuống (Top-Edge Pull-Down Overlay) chạy xuyên suốt trên mọi ứng dụng
 * ở Màn hình phụ Galaxy Z Flip 5 — thay thế hoàn toàn thanh vuốt ngang mép trái cũ:
 * - Tự đọc DisplayCutout động (0°/90°/180°/270°) để né ống kính camera.
 * - Hỗ trợ Gộp chung (UNIFIED) & Tách đôi (SPLIT_PULL: Trái Thông báo / Phải Điều khiển),
 *   tùy chỉnh độ dày vùng kéo (16–36dp) & bề rộng chống xung đột One UI gốc (60% / 80% / 100%).
 * - Khi Pixdesk ở tiền cảnh -> truyền cử chỉ 1:1 trực tiếp sang Compose OneUi9QuickPanelSheet (0ms lag).
 * - Khi ứng dụng thứ 3 (Zalo/Chrome/YouTube/Maps...) ở tiền cảnh -> trượt bảng Liquid Glass native
 *   2 nấc (PEEK -> EXPANDED) cuộn dọc ngay trên ứng dụng đó kèm Hardware Blur Android 12+ & hạ nhiệt SD8G2!
 * - Tự ẩn tức thì khi tắt màn hình (ACTION_SCREEN_OFF) hoặc có cuộc gọi đến (MODE_RINGTONE / InCallUI).
 */
class TopPullDownOverlayHost(
    private val hostContext: Context,
    private val appRepository: AppRepository,
    private val quickActions: QuickActionsController,
    private val onRequestCoverHome: (coverDisplayId: Int) -> Unit,
    private val onRequestAlilyVoice: (coverDisplayId: Int) -> Unit,
    private val onRequestDexLaunch: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var attachedDisplayId: Int = Display.INVALID_DISPLAY
    private var coverWm: WindowManager? = null
    private var activeOverlayWindowType: Int = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    private var triggerStripView: View? = null
    private var fallbackDotView: View? = null
    private var nativeSheetRoot: FrameLayout? = null
    private var nativeSheetCard: LinearLayout? = null
    private var nativeSheetLp: WindowManager.LayoutParams? = null
    private var screenOffRegistered = false
    private var lastConfigSig: String = ""
    private var rotationJob: Job? = null

    val isAttached: Boolean get() = triggerStripView != null
    val attachedCoverDisplayId: Int get() = attachedDisplayId

    private val systemDismissReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == Intent.ACTION_SCREEN_OFF || action == Intent.ACTION_CLOSE_SYSTEM_DIALOGS) {
                mainHandler.post { collapseAll() }
            }
        }
    }

    /**
     * Xác minh phần cứng trực tiếp qua DisplayManager:
     * CHỈ trả về true khi màn hình trong (Display #0) đang TẮT và màn hình phụ đang BẬT.
     * Tuyệt đối KHÔNG BAO GIỜ gắn bất kỳ lớp phủ nào khi màn hình trong đang mở gập!
     */
    private fun isStrictlyFoldedOnCover(coverDisplay: Display): Boolean {
        if (coverDisplay.displayId == Display.DEFAULT_DISPLAY) return false
        if (DeviceFoldStateMachine.state.value.mode == DeviceFoldMode.UNFOLDED_NORMAL) return false
        val dm = runCatching { hostContext.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager }.getOrNull() ?: return false
        val inner = dm.getDisplay(Display.DEFAULT_DISPLAY)
        if (inner != null && inner.state == Display.STATE_ON) return false
        val liveCover = dm.getDisplay(coverDisplay.displayId) ?: return false
        return liveCover.state == Display.STATE_ON
    }

    /**
     * Tạo Context + WindowType gắn CHẶT vào đúng Display #1 (Cover Display):
     * - Trên Android 11–15, TUYỆT ĐỐI KHÔNG dùng TYPE_ACCESSIBILITY_OVERLAY qua createDisplayContext
     *   vì WindowManagerService gắn token Trợ năng về Display #0 (gây khóa cảm ứng & đơ thanh tác vụ màn hình trong!).
     * - Dùng createWindowContext(TYPE_APPLICATION_OVERLAY) gắn đúng Display #1 -> 0% khả năng rò rỉ sang màn hình trong!
     */
    private fun resolveStrictCoverOverlayContext(coverDisplay: Display): Pair<Context, Int>? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !Settings.canDrawOverlays(hostContext)) {
            return null
        }
        val dispCtx = hostContext.createDisplayContext(coverDisplay)
        val winCtx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                dispCtx.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
            }.getOrNull() ?: return null
        } else {
            dispCtx
        }
        return winCtx to WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    }

    fun attach(coverDisplay: Display) {
        mainHandler.post {
            // TUYỆT ĐỐI KHÔNG gắn lớp phủ kéo màn ngoài khi máy đang mở gập màn hình trong!
            if (!isStrictlyFoldedOnCover(coverDisplay)) {
                detachNowSync()
                return@post
            }
            QuickTileOrderStore.init(hostContext)
            val cfg = QuickTileOrderStore.config.value
            if (!cfg.pullEnabled) {
                detachNowSync()
                return@post
            }
            val sig = "${coverDisplay.displayId}:${coverDisplay.rotation}:${cfg.triggerHeightDp}:${cfg.triggerSpanMode.id}:${cfg.prioritizeAppPanel}:${cfg.showFallbackMiniDot}:${cfg.pullMode.id}"
            if (triggerStripView != null && attachedDisplayId == coverDisplay.displayId && sig == lastConfigSig) {
                return@post
            }
            detachNowSync()
            val resolved = resolveStrictCoverOverlayContext(coverDisplay) ?: return@post
            val (overlayCtx, winType) = resolved
            val wm = overlayCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager

            lastConfigSig = sig
            attachedDisplayId = coverDisplay.displayId
            coverWm = wm
            activeOverlayWindowType = winType

            val strip = buildTopTriggerView(overlayCtx, coverDisplay)
            val stripLp = computeSafeTopTriggerLp(overlayCtx, wm, coverDisplay, cfg, winType)
            runCatching {
                wm.addView(strip, stripLp)
                triggerStripView = strip
                registerSystemDismissReceiver()
            }

            if (cfg.showFallbackMiniDot) {
                val dot = buildFallbackMiniDot(overlayCtx, coverDisplay)
                val density = overlayCtx.resources.displayMetrics.density.coerceAtLeast(1f)
                val dotLp = WindowManager.LayoutParams(
                    (28 * density).toInt(),
                    (12 * density).toInt(),
                    winType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = stripLp.y + (2 * density).toInt()
                }
                runCatching {
                    wm.addView(dot, dotLp)
                    fallbackDotView = dot
                }
            }
            rotationJob = CoroutineScope(Dispatchers.Main.immediate).launch {
                CoverSessionStore.state.map { it.coverUiRotation != 0 }.distinctUntilChanged().collect(::setTouchPassThrough)
            }
        }
    }

    /**
     * Khi Pixdesk đang tự xoay giao diện, mép trên của giao diện không còn là mép trên vật lý: vùng kéo phải cho chạm
     * đi xuyên qua, còn thanh trạng thái trong giao diện (đã xoay đúng) nhận thao tác kéo.
     */
    private fun setTouchPassThrough(passThrough: Boolean) {
        val wm = coverWm ?: return
        listOfNotNull(triggerStripView, fallbackDotView).forEach { view ->
            val lp = view.layoutParams as? WindowManager.LayoutParams ?: return@forEach
            lp.flags = if (passThrough) {
                lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            } else {
                lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            }
            view.visibility = if (passThrough) View.INVISIBLE else View.VISIBLE
            runCatching { wm.updateViewLayout(view, lp) }
        }
    }

    fun collapseAll() {
        val runCollapse = Runnable {
            OneUi9QuickPanelBus.collapseActiveCoverPanel()
            dismissNativeSheetSync()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) runCollapse.run()
        else mainHandler.postAtFrontOfQueue(runCollapse)
    }

    /** Gỡ sạch 100% lớp phủ ĐỒNG BỘ TỨC THÌ và hủy toàn bộ lệnh attach() đang xếp hàng! */
    fun detachNowSync() {
        mainHandler.removeCallbacksAndMessages(null)
        val runDetach = Runnable {
            OneUi9QuickPanelBus.collapseActiveCoverPanel()
            dismissNativeSheetSync()
            if (screenOffRegistered) {
                runCatching { hostContext.unregisterReceiver(systemDismissReceiver) }
                screenOffRegistered = false
            }
            rotationJob?.cancel()
            rotationJob = null
            val wm = coverWm
            triggerStripView?.let { v -> runCatching { wm?.removeViewImmediate(v) } }
            fallbackDotView?.let { v -> runCatching { wm?.removeViewImmediate(v) } }
            triggerStripView = null
            fallbackDotView = null
            coverWm = null
            attachedDisplayId = Display.INVALID_DISPLAY
            lastConfigSig = ""
        }
        if (Looper.myLooper() == Looper.getMainLooper()) runDetach.run()
        else mainHandler.postAtFrontOfQueue(runDetach)
    }

    fun detach() {
        detachNowSync()
    }

    private fun isIncomingCallRinging(): Boolean {
        val am = runCatching { hostContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }.getOrNull()
        return am?.mode == AudioManager.MODE_RINGTONE
    }

    @Suppress("DEPRECATION")
    private fun computeSafeTopTriggerLp(
        dispCtx: Context,
        wm: WindowManager,
        coverDisp: Display,
        cfg: QuickPanelUserConfig,
        windowType: Int
    ): WindowManager.LayoutParams {
        val dm = DisplayMetrics()
        runCatching { coverDisp.getRealMetrics(dm) }
        val screenW = dm.widthPixels.takeIf { it > 0 } ?: 720
        val density = dispCtx.resources.displayMetrics.density.coerceAtLeast(1f)

        var safeTopPx = 0
        var safeLeftPx = 0
        var safeRightPx = screenW

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val cutout = runCatching { wm.currentWindowMetrics.windowInsets.displayCutout }.getOrNull()
            if (cutout != null) {
                val topRect: Rect = cutout.boundingRectTop
                if (!topRect.isEmpty) {
                    val rightGap = screenW - topRect.right
                    val leftGap = topRect.left
                    when {
                        rightGap >= screenW * 0.45f -> safeLeftPx = topRect.right + (4 * density).toInt()
                        leftGap >= screenW * 0.45f -> safeRightPx = topRect.left - (4 * density).toInt()
                        else -> safeTopPx = cutout.safeInsetTop
                    }
                }
                safeLeftPx = maxOf(safeLeftPx, cutout.safeInsetLeft)
                safeRightPx = minOf(safeRightPx, screenW - cutout.safeInsetRight)
            }
        }

        val availW = (safeRightPx - safeLeftPx).coerceAtLeast((120 * density).toInt())
        val spanFrac = if (cfg.prioritizeAppPanel) cfg.triggerSpanMode.widthFraction else 0.55f
        val targetW = (availW * spanFrac).toInt().coerceAtLeast((120 * density).toInt())
        val targetH = (cfg.triggerHeightDp.coerceIn(16, 36) * density).toInt()
        val centeredX = safeLeftPx + (availW - targetW) / 2

        return WindowManager.LayoutParams(
            targetW,
            targetH,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = centeredX
            y = safeTopPx
            windowAnimations = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildTopTriggerView(dispCtx: Context, coverDisp: Display): View {
        val touchSlop = ViewConfiguration.get(dispCtx).scaledTouchSlop
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        runCatching { coverDisp.getRealMetrics(dm) }
        val screenH = dm.heightPixels.takeIf { it > 0 } ?: 748

        var downX = 0f
        var downY = 0f
        var pulling = false
        var routingToCompose = false
        var crossedStage1 = false
        var crossedStage2 = false
        var vt: VelocityTracker? = null
        var activeChannel = PullChannel.UNIFIED

        return View(dispCtx).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnTouchListener { v, ev ->
                if (!isStrictlyFoldedOnCover(coverDisp)) {
                    detachNowSync()
                    return@setOnTouchListener false
                }
                if (isIncomingCallRinging()) {
                    collapseAll()
                    return@setOnTouchListener false
                }
                val cfg = QuickTileOrderStore.config.value
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.rawX
                        downY = ev.rawY
                        pulling = false
                        crossedStage1 = false
                        crossedStage2 = false
                        vt?.recycle()
                        vt = VelocityTracker.obtain().apply { addMovement(ev) }
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        vt?.addMovement(ev)
                        val dy = ev.rawY - downY
                        val dx = abs(ev.rawX - downX)
                        if (!pulling && dy > touchSlop && dy > dx * 1.15f) {
                            pulling = true
                            activeChannel = resolveChannel(v, downX, cfg)
                            val composeCtrl = OneUi9QuickPanelBus.activeCoverController()
                            routingToCompose = CoverSessionStore.state.value.isPixdeskCoverForeground && composeCtrl != null
                            if (routingToCompose) {
                                composeCtrl?.updateViewportHeight(screenH)
                                composeCtrl?.beginTopPull(activeChannel, startOffsetPx = dy)
                            } else if (cfg.hapticFeedbackEnabled) {
                                // Không add Window chiếm focus giữa lúc kéo trên app thứ 3 (tránh cướp chuỗi chạm ACTION_UP!)
                                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                        }
                        if (pulling) {
                            if (routingToCompose) {
                                OneUi9QuickPanelBus.activeCoverController()?.updatePullOffset(dy, cfg.hapticFeedbackEnabled)
                            } else if (cfg.hapticFeedbackEnabled) {
                                if (!crossedStage1 && dy >= screenH * 0.25f) {
                                    crossedStage1 = true
                                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                }
                                if (!crossedStage2 && dy >= screenH * 0.55f) {
                                    crossedStage2 = true
                                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                }
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (pulling) {
                            vt?.addMovement(ev)
                            vt?.computeCurrentVelocity(1000)
                            val vy = vt?.yVelocity ?: 0f
                            val dy = ev.rawY - downY
                            if (routingToCompose) {
                                OneUi9QuickPanelBus.activeCoverController()?.settleAfterDrag(vy)
                            } else {
                                when {
                                    vy <= -950f || (dy < screenH * 0.10f && vy < 600f) -> dismissNativeSheetSync()
                                    vy >= 950f || dy >= screenH * 0.42f -> showNativeLiquidGlassSheet(dispCtx, coverDisp, activeChannel, expanded = true)
                                    else -> showNativeLiquidGlassSheet(dispCtx, coverDisp, activeChannel, expanded = false)
                                }
                            }
                        }
                        vt?.recycle()
                        vt = null
                        pulling = false
                        true
                    }
                    else -> false
                }
            }
        }
    }

    private fun buildFallbackMiniDot(dispCtx: Context, coverDisp: Display): View {
        val density = dispCtx.resources.displayMetrics.density.coerceAtLeast(1f)
        return FrameLayout(dispCtx).apply {
            addView(
                View(dispCtx).apply {
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#B338BDF8"))
                        cornerRadius = 4f * density
                    }
                },
                FrameLayout.LayoutParams((22 * density).toInt(), (4 * density).toInt(), Gravity.CENTER)
            )
            setOnClickListener {
                val composeCtrl = OneUi9QuickPanelBus.activeCoverController()
                if (CoverSessionStore.state.value.isPixdeskCoverForeground && composeCtrl != null) {
                    composeCtrl.openQuick(PullChannel.UNIFIED, expanded = true)
                } else {
                    showNativeLiquidGlassSheet(dispCtx, coverDisp, PullChannel.UNIFIED, expanded = true)
                }
            }
        }
    }

    private fun resolveChannel(triggerView: View, rawDownX: Float, cfg: QuickPanelUserConfig): PullChannel {
        if (cfg.pullMode == TopPullMode.UNIFIED) return PullChannel.UNIFIED
        val loc = IntArray(2)
        triggerView.getLocationOnScreen(loc)
        val frac = ((rawDownX - loc[0]) / triggerView.width.coerceAtLeast(1)).coerceIn(0f, 1f)
        return if (frac >= cfg.splitRatio) PullChannel.QUICK_PANEL else PullChannel.NOTIFICATIONS
    }

    private fun updateNativeDragOffset(dyPx: Float, screenH: Int) {
        val card = nativeSheetCard ?: return
        val targetH = (screenH * 0.85f).coerceAtLeast(260f)
        card.translationY = (dyPx - targetH).coerceIn(-targetH, 0f)
    }

    /**
     * Bảng Liquid Glass native chạy trên mọi ứng dụng thứ 3 ở màn hình phụ (Zalo/YouTube/Chrome/Maps...):
     * - 1 trục dọc duy nhất, hỗ trợ Nấc 1 (PEEK: hàng ghim + sáng + thông báo) và Nấc 2 (EXPANDED: cuộn dọc toàn diện).
     * - Dùng Hardware Blur Android 12+ và tự hạ cấp theo SnapdragonThermalRamGovernor.
     */
    @Suppress("DEPRECATION")
    private fun showNativeLiquidGlassSheet(
        dispCtx: Context,
        coverDisp: Display,
        channel: PullChannel,
        expanded: Boolean
    ) {
        val wm = coverWm ?: return
        dismissNativeSheetSync()
        if (!isStrictlyFoldedOnCover(coverDisp)) {
            detachNowSync()
            return
        }
        if (isIncomingCallRinging()) return

        val cfg = QuickTileOrderStore.config.value
        val toggle = QuickActionsController.stateFlow.value
        val settings = AppRepository.settingsFlow.value
        val thermal = SnapdragonThermalRamGovernor.state.value
        val density = dispCtx.resources.displayMetrics.density.coerceAtLeast(1f)
        fun dp(v: Int): Int = (v * density).toInt().coerceAtLeast(1)

        val blurAllowed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !thermal.reducedEffects &&
            !toggle.powerSaveEnabled &&
            thermal.blurRadiusPx > 0 &&
            runCatching { wm.isCrossWindowBlurEnabled }.getOrDefault(false)

        val root = FrameLayout(dispCtx).apply {
            setBackgroundColor(Color.parseColor("#99030712"))
            setOnClickListener { dismissNativeSheetSync() }
            isFocusableInTouchMode = true
            setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dismissNativeSheetSync()
                    true
                } else false
            }
        }

        val card = LinearLayout(dispCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor(if (blurAllowed) "#DE141B2D" else "#F7101726"),
                    Color.parseColor(if (blurAllowed) "#EC0A101E" else "#FA070B14")
                )
            ).apply {
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.parseColor("#44FFFFFF"))
            }
            setOnClickListener { /* giữ sự kiện bên trong bảng */ }
        }

        // Header
        val header = LinearLayout(dispCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val timeLabel = SimpleDateFormat("HH:mm · dd/MM", Locale.getDefault()).format(Date())
        header.addView(TextView(dispCtx).apply {
            text = "$timeLabel · ${toggle.batteryPercent}% · ${thermal.tier.label}"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })

        fun headerPill(lbl: String, bgHex: String, onTap: () -> Unit): TextView = TextView(dispCtx).apply {
            text = lbl
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(5), dp(8), dp(5))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(12).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(4)
            }
            setOnClickListener { onTap() }
        }

        header.addView(headerPill("✦ AI", "#1D4ED8") {
            dismissNativeSheetSync()
            onRequestAlilyVoice(coverDisp.displayId)
        })
        header.addView(headerPill(if (expanded) "⌃" else "⌄", "#33FFFFFF") {
            if (expanded) dismissNativeSheetSync() else showNativeLiquidGlassSheet(dispCtx, coverDisp, channel, expanded = true)
        })
        card.addView(header)

        // THANH ĐÓNG APP ƯU TIÊN CAO NHẤT — LUÔN HIỆN Ở CẢ NẤC 1 (PEEK) LẪN NẤC 2 (EXPANDED)!
        // Giúp người dùng 1 kéo + 1 chạm là đóng dứt điểm BẤT KỲ ứng dụng/game nào đang chạy trên màn hình ngoài!
        val instantCloseBar = LinearLayout(dispCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        }
        fun topActionBtn(lbl: String, bgHex: String, weight: Float, onTap: () -> Unit): TextView = TextView(dispCtx).apply {
            text = lbl
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(13).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(38), weight).apply { setMargins(dp(2), 0, dp(2), 0) }
            setOnClickListener { onTap() }
        }
        instantCloseBar.addView(topActionBtn("✕ Đóng app", "#DC2626", 1.3f) {
            dismissNativeSheetSync()
            CoverTaskGuard.closeForegroundAppOnCoverAsync(
                context = hostContext,
                coverDisplayId = coverDisp.displayId,
                forceStopImmediately = true
            ) { _, msg ->
                Toast.makeText(hostContext, msg, Toast.LENGTH_SHORT).show()
            }
        })
        instantCloseBar.addView(topActionBtn("◀ Back", "#33FFFFFF", 0.85f) {
            dismissNativeSheetSync()
            FlipControlAccessibilityService.performBack(coverDisp.displayId)
        })
        instantCloseBar.addView(topActionBtn("● Màn chính", "#2563EB", 1.1f) {
            dismissNativeSheetSync()
            FlipControlAccessibilityService.performHome()
            CoverTaskGuard.bringCoverLauncherToFront(hostContext, coverDisp.displayId)
        })
        card.addView(instantCloseBar)

        // Chế độ Tách đôi: chuyển nhanh Điều khiển <-> Thông báo
        if (cfg.pullMode == TopPullMode.SPLIT_PULL) {
            val tabRow = LinearLayout(dispCtx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(6)
                }
            }
            tabRow.addView(headerPill("Điều khiển", if (channel != PullChannel.NOTIFICATIONS) "#2563EB" else "#26FFFFFF") {
                showNativeLiquidGlassSheet(dispCtx, coverDisp, PullChannel.QUICK_PANEL, expanded = true)
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f).apply { marginEnd = dp(4) } })
            tabRow.addView(headerPill("Thông báo", if (channel == PullChannel.NOTIFICATIONS) "#2563EB" else "#26FFFFFF") {
                showNativeLiquidGlassSheet(dispCtx, coverDisp, PullChannel.NOTIFICATIONS, expanded = true)
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f) })
            card.addView(tabRow)
        }

        val scroll = ScrollView(dispCtx).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                topMargin = dp(7)
            }
        }
        val body = LinearLayout(dispCtx).apply { orientation = LinearLayout.VERTICAL }

        fun makeTileChip(label: String, active: Boolean, onTap: () -> Unit): TextView = TextView(dispCtx).apply {
            text = label
            textSize = 9.8f
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (active) Color.parseColor("#04101D") else Color.WHITE)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            background = GradientDrawable().apply {
                setColor(Color.parseColor(if (active) "#38BDF8" else "#28FFFFFF"))
                cornerRadius = dp(14).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
            setOnClickListener {
                onTap()
                quickActions.refreshNowAsync()
            }
        }

        if (channel == PullChannel.NOTIFICATIONS) {
            val notifs = PixdeskNotificationListenerService.notifications.value
            if (notifs.isEmpty()) {
                body.addView(TextView(dispCtx).apply {
                    text = "Chưa có thông báo mới."
                    textSize = 11f
                    setTextColor(Color.parseColor("#94A3B8"))
                    gravity = Gravity.CENTER
                    setPadding(0, dp(16), 0, dp(16))
                })
            } else {
                notifs.take(8).forEach { n ->
                    body.addView(TextView(dispCtx).apply {
                        text = "${n.appName}: ${n.title}\n${n.text}"
                        textSize = 10f
                        setTextColor(Color.WHITE)
                        setPadding(dp(10), dp(7), dp(10), dp(7))
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#24FFFFFF"))
                            cornerRadius = dp(14).toFloat()
                        }
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(5)
                        }
                    })
                }
            }
        } else {
            // Danh sách tác vụ theo thứ tự QuickTileOrderStore (Nấc 1 = 4–6 ghim, Nấc 2 = cuộn dọc đầy đủ)
            val idsToShow = if (!expanded) {
                cfg.pinnedPeekIds.take(6)
            } else {
                cfg.orderedTileIds.filterNot { it in cfg.hiddenTileIds }
            }
            val cols = if (!expanded) idsToShow.size.coerceIn(4, 5) else 4
            idsToShow.chunked(cols).forEach { rowIds ->
                val row = LinearLayout(dispCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(4)
                    }
                }
                rowIds.forEach { tid ->
                    val (lbl, isOn, action) = resolveNativeTileAction(tid, toggle, settings, coverDisp.displayId)
                    row.addView(makeTileChip(lbl, isOn, action))
                }
                repeat(cols - rowIds.size) {
                    row.addView(View(dispCtx).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })
                }
                body.addView(row)
            }

            // Thanh trượt Độ sáng (luôn hiện cả Nấc 1 & Nấc 2) + Âm lượng (Nấc 2)
            body.addView(buildSliderRow(dispCtx, "☀ Sáng", (toggle.systemBrightnessFraction * 100).toInt()) { pct ->
                quickActions.setSystemBrightnessFraction(pct / 100f)
            })
            if (expanded) {
                body.addView(buildSliderRow(dispCtx, "🔊 Loa", (toggle.mediaVolumeFraction * 100).toInt()) { pct ->
                    quickActions.setMediaVolumeFraction(pct / 100f)
                })

                // Nhóm Cover OS (3 tỷ lệ + Cứu hộ #0 + Phím gọn)
                val coverRow = LinearLayout(dispCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(4)
                    }
                }
                coverRow.addView(makeTileChip("An toàn", settings.coverCutoutMode == CoverCutoutRatioMode.SAFE_AREA.id) {
                    SafeRollbackWatchdog.rollbackNow()
                    appRepository.savePixdeskSettings(settings.copy(coverCutoutMode = CoverCutoutRatioMode.SAFE_AREA.id))
                    dismissNativeSheetSync()
                })
                coverRow.addView(makeTileChip("Toàn Flex", settings.coverCutoutMode == CoverCutoutRatioMode.FULL_FLEX.id) {
                    SafeRollbackWatchdog.rollbackNow()
                    appRepository.savePixdeskSettings(settings.copy(coverCutoutMode = CoverCutoutRatioMode.FULL_FLEX.id))
                    dismissNativeSheetSync()
                })
                coverRow.addView(makeTileChip("Mini DPI", settings.coverCutoutMode == CoverCutoutRatioMode.MINI_DESKTOP.id) {
                    val ok = SafeRollbackWatchdog.applyCoverDpiWithWatchdog(hostContext, coverDisp.displayId, 240)
                    Toast.makeText(hostContext, if (ok) "Mini DPI 240 (tự hoàn tác 15s)" else "Cần bật ADB Wi-Fi!", Toast.LENGTH_SHORT).show()
                    dismissNativeSheetSync()
                })
                coverRow.addView(makeTileChip("Cứu hộ #0", false) {
                    InnerScreenRescueBridge.captureInnerDisplayFrameAsync("", "Màn hình trong")
                    dismissNativeSheetSync()
                    onRequestCoverHome(coverDisp.displayId)
                })
                body.addView(coverRow)

                // Media + Nav + DeX
                val media = PixdeskNotificationListenerService.mediaSnapshot.value
                val mediaRow = LinearLayout(dispCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(4)
                    }
                }
                mediaRow.addView(makeTileChip("⏮", false) { PixdeskNotificationListenerService.sendMediaAction(hostContext, KeyEvent.KEYCODE_MEDIA_PREVIOUS) })
                mediaRow.addView(makeTileChip(if (media.isPlaying) "⏸ Nhạc" else "▶ Nhạc", media.isPlaying) {
                    PixdeskNotificationListenerService.sendMediaAction(hostContext, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                })
                mediaRow.addView(makeTileChip("⏭", false) { PixdeskNotificationListenerService.sendMediaAction(hostContext, KeyEvent.KEYCODE_MEDIA_NEXT) })
                mediaRow.addView(makeTileChip("🖥 DeX", true) {
                    dismissNativeSheetSync()
                    onRequestDexLaunch()
                })
                body.addView(mediaRow)

                // Hàng ưu tiên cao nhất trên app đang chạy: Đóng app này / Ép dừng (Treo) / Về màn hình chính!
                val closeAppRow = LinearLayout(dispCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(4)
                    }
                }
                closeAppRow.addView(makeTileChip("✕ Đóng app này", true) {
                    dismissNativeSheetSync()
                    CoverTaskGuard.closeForegroundAppOnCoverAsync(hostContext, coverDisp.displayId, forceStopImmediately = false) { _, msg ->
                        Toast.makeText(hostContext, msg, Toast.LENGTH_SHORT).show()
                    }
                })
                closeAppRow.addView(makeTileChip("⚡ Ép dừng", false) {
                    dismissNativeSheetSync()
                    CoverTaskGuard.closeForegroundAppOnCoverAsync(hostContext, coverDisp.displayId, forceStopImmediately = true) { _, msg ->
                        Toast.makeText(hostContext, msg, Toast.LENGTH_SHORT).show()
                    }
                })
                closeAppRow.addView(makeTileChip("● Màn chính", false) {
                    dismissNativeSheetSync()
                    CoverTaskGuard.bringCoverLauncherToFront(hostContext, coverDisp.displayId)
                })
                body.addView(closeAppRow)

                val navRow = LinearLayout(dispCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(4)
                    }
                }
                navRow.addView(makeTileChip("◀ Back", false) {
                    dismissNativeSheetSync()
                    FlipControlAccessibilityService.performBack(coverDisp.displayId)
                })
                navRow.addView(makeTileChip("▢ Đa nhiệm", false) {
                    dismissNativeSheetSync()
                    FlipControlAccessibilityService.performRecents(coverDisp.displayId)
                })
                navRow.addView(makeTileChip("📷 Chụp", false) {
                    dismissNativeSheetSync()
                    FlipControlAccessibilityService.performTakeScreenshot()
                })
                body.addView(navRow)
            } else {
                // Thông báo mới nhất ở Nấc 1 (PEEK)
                PixdeskNotificationListenerService.notifications.value.firstOrNull()?.let { latest ->
                    body.addView(TextView(dispCtx).apply {
                        text = "🔔 ${latest.appName}: ${latest.title} — ${latest.text}"
                        textSize = 9.5f
                        setTextColor(Color.parseColor("#E2E8F0"))
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(dp(8), dp(6), dp(8), dp(6))
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#24FFFFFF"))
                            cornerRadius = dp(12).toFloat()
                        }
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = dp(4)
                        }
                        setOnClickListener { showNativeLiquidGlassSheet(dispCtx, coverDisp, channel, expanded = true) }
                    })
                }
            }
        }

        scroll.addView(body)
        card.addView(scroll)

        // Thanh đáy bấm/vuốt đóng hoặc mở rộng
        val handle = FrameLayout(dispCtx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(20))
            addView(
                View(dispCtx).apply {
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#99FFFFFF"))
                        cornerRadius = dp(4).toFloat()
                    }
                },
                FrameLayout.LayoutParams(dp(44), dp(4), Gravity.CENTER)
            )
            setOnClickListener {
                if (!expanded) showNativeLiquidGlassSheet(dispCtx, coverDisp, channel, expanded = true)
                else dismissNativeSheetSync()
            }
        }
        card.addView(handle)

        val dm = DisplayMetrics()
        runCatching { coverDisp.getRealMetrics(dm) }
        val screenH = dm.heightPixels.takeIf { it > 0 } ?: 748
        val cardMaxH = if (expanded) (screenH * 0.90f).toInt() else (screenH * 0.44f).toInt()

        root.addView(
            card,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, cardMaxH, Gravity.TOP).apply {
                setMargins(dp(6), dp(4), dp(6), dp(8))
            }
        )

        val lpFlags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
            if (blurAllowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) WindowManager.LayoutParams.FLAG_BLUR_BEHIND else 0

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            activeOverlayWindowType,
            lpFlags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            windowAnimations = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                blurBehindRadius = if (blurAllowed) thermal.blurRadiusPx else 0
            }
        }

        runCatching {
            wm.addView(root, lp)
            nativeSheetRoot = root
            nativeSheetCard = card
            nativeSheetLp = lp
            card.translationY = -cardMaxH * 0.35f
            card.animate().translationY(0f).setDuration(180L).setInterpolator(DecelerateInterpolator()).start()
        }
    }

    private fun buildSliderRow(ctx: Context, title: String, initPct: Int, onChange: (Int) -> Unit): LinearLayout {
        val density = ctx.resources.displayMetrics.density.coerceAtLeast(1f)
        fun dp(v: Int) = (v * density).toInt().coerceAtLeast(1)
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#20FFFFFF"))
                cornerRadius = dp(12).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)).apply {
                topMargin = dp(4)
            }
            addView(TextView(ctx).apply {
                text = title
                textSize = 9.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
            })
            addView(SeekBar(ctx).apply {
                max = 100
                progress = initPct.coerceIn(0, 100)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) onChange(progress)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            })
        }
    }

    private fun resolveNativeTileAction(
        id: String,
        toggle: com.flipafk.hub.data.SystemToggleState,
        settings: com.flipafk.hub.model.PixdeskSettings,
        coverDispId: Int
    ): Triple<String, Boolean, () -> Unit> = when (id) {
        QuickToolId.WIFI.id -> Triple("Wi-Fi", toggle.wifiConnected) { quickActions.toggleWifiDirect(onRefreshed = {}) }
        QuickToolId.BLUETOOTH.id -> Triple("BT", toggle.bluetoothEnabled) { quickActions.toggleBluetoothDirect(onRefreshed = {}) }
        QuickToolId.MOBILE_DATA.id -> Triple("4G/5G", toggle.mobileDataConnected) { quickActions.toggleMobileDataDirect(onRefreshed = {}) }
        QuickToolId.HOTSPOT.id -> Triple("Phát WF", toggle.hotspotEnabled) { quickActions.toggleHotspotDirect(onRefreshed = {}) }
        QuickToolId.DND.id -> Triple("K.phiền", toggle.dndEnabled) { quickActions.toggleDnd() }
        QuickToolId.FLASHLIGHT.id -> Triple("Đèn pin", toggle.flashlightOn) { quickActions.toggleFlashlight() }
        QuickToolId.AUTO_ROTATE.id -> Triple("Tự xoay", settings.coverAutoRotateEnabled) {
            val next = !settings.coverAutoRotateEnabled
            quickActions.setAutoRotateDirect(next)
        }
        QuickToolId.SOUND.id -> Triple("Âm thanh", toggle.ringerMode != AudioManager.RINGER_MODE_SILENT) { quickActions.cycleSoundMode() }
        QuickToolId.POWER_SAVE.id -> Triple("Pin", toggle.powerSaveEnabled) { quickActions.togglePowerSavingDirect(onRefreshed = {}) }
        QuickToolId.LOCATION.id -> Triple("Vị trí", toggle.locationEnabled) { quickActions.toggleLocationDirect(onRefreshed = {}) }
        QuickToolId.NFC.id -> Triple("NFC", toggle.nfcEnabled) { quickActions.toggleNfcDirect(onRefreshed = {}) }
        QuickToolId.DARK_MODE.id -> Triple("Tối", toggle.darkModeEnabled) { quickActions.toggleDarkModeDirect(onRefreshed = {}) }
        QuickToolId.LILY_AI.id -> Triple("✦ Alily", true) { dismissNativeSheetSync(); onRequestAlilyVoice(coverDispId) }
        QuickToolId.DEX_TV_CAST.id -> Triple("DeX", false) { dismissNativeSheetSync(); onRequestDexLaunch() }
        QuickToolId.FLOATING_KB.id -> Triple("Phím ảo", FlipControlAccessibilityService.isFloatingKeyboardActive) {
            dismissNativeSheetSync()
            FlipControlAccessibilityService.toggleFloatingKeyboard(coverDispId)
        }
        QuickToolId.INNER_LOCK.id -> Triple("Khóa #0", settings.deadInnerScreenLockEnabled) {
            if (settings.deadInnerScreenLockEnabled || settings.innerTouchLocked) {
                DeviceFoldStateMachine.setManualInnerBrokenLock(false)
                appRepository.savePixdeskSettings(settings.copy(deadInnerScreenLockEnabled = false, innerTouchLocked = false))
                FlipControlAccessibilityService.syncCoverConfig()
                DeviceFoldStateMachine.dispatchRestoreInnerImmediately("pulldown_unlock")
                Toast.makeText(hostContext, "Đã mở khóa màn hình trong hoàn toàn!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(
                    hostContext,
                    "Để bật Khóa màn trong hỏng, hãy mở Tổng quan → Full Cover OS (xác nhận 2 bước).",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        QuickToolId.SCREENSHOT.id -> Triple("Chụp", false) { dismissNativeSheetSync(); FlipControlAccessibilityService.performTakeScreenshot() }
        QuickToolId.LOCK_SCREEN.id -> Triple("Tắt màn", false) { dismissNativeSheetSync(); FlipControlAccessibilityService.performLockScreen() }
        else -> Triple(id.take(7), false) { dismissNativeSheetSync(); onRequestCoverHome(coverDispId) }
    }

    private fun dismissNativeSheetSync() {
        val root = nativeSheetRoot ?: return
        nativeSheetRoot = null
        nativeSheetCard = null
        nativeSheetLp = null
        runCatching { coverWm?.removeViewImmediate(root) }
    }

    private fun registerSystemDismissReceiver() {
        if (screenOffRegistered) return
        screenOffRegistered = true
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                hostContext.registerReceiver(systemDismissReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                hostContext.registerReceiver(systemDismissReceiver, filter)
            }
        }
    }
}
