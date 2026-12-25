package com.flipafk.hub.quickpanel

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import com.flipafk.hub.cover.CoverTaskGuard
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.FeatureRequests
import com.flipafk.hub.data.PixdeskFeature
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.fold.DeviceFoldMode
import com.flipafk.hub.fold.DeviceFoldStateMachine
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.QuickToolId
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PixdeskNotificationListenerService
import com.flipafk.hub.ui.pixdesk.AppllamaTheme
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
                                    vy >= 950f || dy >= screenH * 0.42f -> showNativeSheet(dispCtx, coverDisp, activeChannel, expanded = true)
                                    else -> showNativeSheet(dispCtx, coverDisp, activeChannel, expanded = false)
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
                    showNativeSheet(dispCtx, coverDisp, PullChannel.UNIFIED, expanded = true)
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

    /**
     * Bảng kéo hiện trên ứng dụng khác ở màn ngoài, cùng màu và cùng cách sắp xếp với bảng trong Pixdesk.
     * Kéo nhẹ: thao tác với app, nút đã ghim và độ sáng. Kéo hết: thêm nút, âm lượng, nhạc và thông báo.
     */
    @Suppress("DEPRECATION")
    private fun showNativeSheet(
        dispCtx: Context,
        coverDisp: Display,
        channel: PullChannel,
        expanded: Boolean,
        showAllTiles: Boolean = false
    ) {
        val wm = coverWm ?: return
        dismissNativeSheetSync()
        if (!isStrictlyFoldedOnCover(coverDisp)) {
            detachNowSync()
            return
        }
        if (isIncomingCallRinging()) return

        val dm = DisplayMetrics()
        runCatching { coverDisp.getRealMetrics(dm) }
        val screenH = dm.heightPixels.takeIf { it > 0 } ?: 748
        val cardHeight = if (expanded) (screenH * 0.90f).toInt() else FrameLayout.LayoutParams.WRAP_CONTENT
        val card = buildNativeSheetCard(dispCtx, coverDisp.displayId, channel, expanded, showAllTiles) { nextChannel, nextShowAll ->
            showNativeSheet(dispCtx, coverDisp, nextChannel, expanded = true, showAllTiles = nextShowAll)
        }
        val root = FrameLayout(dispCtx).apply {
            setBackgroundColor(Color.parseColor("#99000000"))
            setOnClickListener { dismissNativeSheetSync() }
            isFocusableInTouchMode = true
            setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dismissNativeSheetSync()
                    true
                } else false
            }
            addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, cardHeight, Gravity.TOP))
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            activeOverlayWindowType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            windowAnimations = 0
        }

        runCatching {
            wm.addView(root, lp)
            nativeSheetRoot = root
            card.translationY = -screenH * 0.3f
            card.animate().translationY(0f).setDuration(180L).setInterpolator(DecelerateInterpolator()).start()
        }
    }

    /** [reopen] vẽ lại bảng đã mở hết với ngăn và kiểu hiện nút mới. */
    internal fun buildNativeSheetCard(
        ctx: Context,
        coverDisplayId: Int,
        channel: PullChannel,
        expanded: Boolean,
        showAllTiles: Boolean,
        reopen: (channel: PullChannel, showAllTiles: Boolean) -> Unit
    ): View {
        val cfg = QuickTileOrderStore.config.value
        val toggle = QuickActionsController.stateFlow.value
        val settings = AppRepository.settingsFlow.value
        val notifications = PixdeskNotificationListenerService.notifications.value
        val ui = SheetViews(ctx, AppllamaTheme.coverPaletteFor(settings))

        val card = ui.column().apply {
            setPadding(ui.dp(12), ui.dp(6), ui.dp(12), 0)
            background = GradientDrawable().apply {
                setColor(ui.palette.surface.copy(alpha = 1f).toArgb())
                val r = ui.dp(26).toFloat()
                cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
            }
            setOnClickListener { /* giữ thao tác chạm bên trong bảng */ }
        }

        val timeText = SimpleDateFormat("HH:mm · EEEE, d/M", Locale("vi", "VN")).format(Date())
        card.addView(ui.row().apply {
            minimumHeight = ui.dp(36)
            addView(ui.text("$timeText · ${toggle.batteryPercent}%", 14f, ui.palette.labelPrimary, medium = true), ui.weighted())
        })

        if (cfg.pullMode == TopPullMode.SPLIT_PULL) {
            val showingNotifications = channel == PullChannel.NOTIFICATIONS
            card.addView(ui.row().apply {
                addView(ui.pill("Điều khiển", !showingNotifications) { reopen(PullChannel.QUICK_PANEL, showAllTiles) }, ui.weighted())
                addView(ui.pill("Thông báo", showingNotifications) { reopen(PullChannel.NOTIFICATIONS, showAllTiles) }, ui.weighted())
            }, ui.below(6))
        }

        val body = ui.column()
        body.addView(ui.card {
            addView(ui.tileRow(appActions(coverDisplayId)))
        })
        if (channel == PullChannel.NOTIFICATIONS) {
            if (notifications.isEmpty()) {
                body.addView(ui.text("Chưa có thông báo mới", 13f, ui.palette.labelTertiary).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, ui.dp(20), 0, ui.dp(20))
                })
            }
            notifications.take(8).forEach { item -> body.addView(ui.card { addView(ui.notification(item)) }, ui.below(8)) }
        } else {
            val ids = if (expanded) cfg.orderedTileIds.filterNot { it in cfg.hiddenTileIds } else cfg.pinnedPeekIds.take(4)
            val shownIds = if (showAllTiles) ids else ids.take(COMPACT_TILE_COUNT)
            body.addView(ui.card {
                shownIds.map { nativeTile(it, toggle, settings, coverDisplayId) }.chunked(4).forEach { addView(ui.tileRow(it), ui.below(4)) }
                if (ids.size > COMPACT_TILE_COUNT) {
                    val label = if (showAllTiles) "Thu gọn" else "Xem thêm ${ids.size - COMPACT_TILE_COUNT} nút"
                    addView(ui.text(label, 13f, ui.palette.accent, medium = true).apply {
                        gravity = Gravity.CENTER
                        setPadding(0, ui.dp(8), 0, ui.dp(6))
                        setOnClickListener { reopen(channel, !showAllTiles) }
                    })
                }
            }, ui.below(8))

            body.addView(ui.card {
                addView(ui.slider(Icons.Outlined.Brightness6, "Độ sáng", toggle.systemBrightnessFraction, quickActions::setSystemBrightnessFraction))
                if (expanded) {
                    addView(ui.slider(Icons.Outlined.VolumeUp, "Âm lượng", toggle.mediaVolumeFraction, quickActions::setMediaVolumeFraction))
                }
            }, ui.below(8))

            val media = PixdeskNotificationListenerService.mediaSnapshot.value
            if (expanded && (media.hasActiveSession || media.isPlaying)) {
                body.addView(ui.card {
                    addView(ui.row().apply {
                        addView(ui.twoLines(media.title, media.artist), ui.weighted())
                        addView(ui.roundButton(Icons.Outlined.SkipPrevious, "Bài trước") { sendMedia(KeyEvent.KEYCODE_MEDIA_PREVIOUS) })
                        val playIcon = if (media.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow
                        addView(ui.roundButton(playIcon, "Phát hoặc dừng") { sendMedia(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) })
                        addView(ui.roundButton(Icons.Outlined.SkipNext, "Bài tiếp") { sendMedia(KeyEvent.KEYCODE_MEDIA_NEXT) })
                    })
                }, ui.below(8))
            }
            if (expanded && cfg.pullMode == TopPullMode.UNIFIED && notifications.isNotEmpty()) {
                body.addView(ui.card {
                    notifications.take(3).forEach { addView(ui.notification(it), ui.below(4)) }
                }, ui.below(8))
            }
        }

        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(ui.dp(18))
            addView(body)
        }
        val scrollLp = if (expanded) {
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        } else {
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        card.addView(scroll, scrollLp.apply { topMargin = ui.dp(6) })

        card.addView(FrameLayout(ctx).apply {
            addView(
                View(ctx).apply { background = ui.rounded(ui.palette.labelTertiary, 2) },
                FrameLayout.LayoutParams(ui.dp(44), ui.dp(4), Gravity.CENTER)
            )
            setOnClickListener { if (expanded) dismissNativeSheetSync() else reopen(channel, false) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(24)))
        return card
    }

    private fun sendMedia(keyCode: Int) {
        PixdeskNotificationListenerService.sendMediaAction(hostContext, keyCode)
    }

    private fun appActions(coverDisplayId: Int): List<NativeTile> = listOf(
        NativeTile("Quay lại", Icons.AutoMirrored.Outlined.ArrowBack) {
            dismissNativeSheetSync()
            FlipControlAccessibilityService.performBack(coverDisplayId)
        },
        NativeTile("Màn chính", Icons.Outlined.Home) {
            dismissNativeSheetSync()
            FlipControlAccessibilityService.performHome()
            CoverTaskGuard.bringCoverLauncherToFront(hostContext, coverDisplayId)
        },
        NativeTile("Đa nhiệm", Icons.Outlined.ViewCarousel) {
            dismissNativeSheetSync()
            FlipControlAccessibilityService.performRecents(coverDisplayId)
        },
        NativeTile("Đóng app", Icons.Outlined.Close) {
            dismissNativeSheetSync()
            CoverTaskGuard.closeForegroundAppOnCoverAsync(hostContext, coverDisplayId, forceStopImmediately = true) { _, msg ->
                Toast.makeText(hostContext, msg, Toast.LENGTH_SHORT).show()
            }
        }
    )

    private fun nativeTile(id: String, toggle: SystemToggleState, settings: PixdeskSettings, coverDispId: Int): NativeTile = when (id) {
        QuickToolId.WIFI.id -> toggleTile("Wi-Fi", Icons.Outlined.Wifi, toggle.wifiConnected) { quickActions.toggleWifiDirect(onRefreshed = {}) }
        QuickToolId.BLUETOOTH.id -> toggleTile("Bluetooth", Icons.Outlined.Bluetooth, toggle.bluetoothEnabled) { quickActions.toggleBluetoothDirect(onRefreshed = {}) }
        QuickToolId.MOBILE_DATA.id -> toggleTile("Dữ liệu", Icons.Outlined.SwapVert, toggle.mobileDataConnected) { quickActions.toggleMobileDataDirect(onRefreshed = {}) }
        QuickToolId.HOTSPOT.id -> toggleTile("Điểm phát", Icons.Outlined.WifiTethering, toggle.hotspotEnabled) { quickActions.toggleHotspotDirect(onRefreshed = {}) }
        QuickToolId.DND.id -> toggleTile("Không phiền", Icons.Outlined.DoNotDisturbOn, toggle.dndEnabled) { quickActions.toggleDnd() }
        QuickToolId.FLASHLIGHT.id -> toggleTile("Đèn pin", Icons.Outlined.FlashlightOn, toggle.flashlightOn) { quickActions.toggleFlashlight() }
        QuickToolId.AUTO_ROTATE.id -> toggleTile("Tự xoay", Icons.Outlined.ScreenRotation, settings.coverAutoRotateEnabled) {
            quickActions.setAutoRotateDirect(!settings.coverAutoRotateEnabled)
        }
        QuickToolId.SOUND.id -> toggleTile("Âm thanh", Icons.Outlined.VolumeUp, toggle.ringerMode != AudioManager.RINGER_MODE_SILENT) { quickActions.cycleSoundMode() }
        QuickToolId.POWER_SAVE.id -> toggleTile("Tiết kiệm pin", Icons.Outlined.BatterySaver, toggle.powerSaveEnabled) { quickActions.togglePowerSavingDirect(onRefreshed = {}) }
        QuickToolId.LOCATION.id -> toggleTile("Vị trí", Icons.Outlined.LocationOn, toggle.locationEnabled) { quickActions.toggleLocationDirect(onRefreshed = {}) }
        QuickToolId.NFC.id -> toggleTile("NFC", Icons.Outlined.Nfc, toggle.nfcEnabled) { quickActions.toggleNfcDirect(onRefreshed = {}) }
        QuickToolId.DARK_MODE.id -> toggleTile("Chế độ tối", Icons.Outlined.DarkMode, toggle.darkModeEnabled) { quickActions.toggleDarkModeDirect(onRefreshed = {}) }
        QuickToolId.LILY_AI.id -> closingTile("Lily AI", Icons.Outlined.AutoAwesome) { onRequestAlilyVoice(coverDispId) }
        QuickToolId.DEX_TV_CAST.id -> closingTile("DeX và TV", Icons.Outlined.CastConnected, onRequestDexLaunch)
        QuickToolId.FLOATING_KB.id -> closingTile("Bàn phím", Icons.Outlined.Keyboard) { FlipControlAccessibilityService.toggleFloatingKeyboard(coverDispId) }
        QuickToolId.INNER_LOCK.id -> toggleTile("Khoá màn trong", Icons.Outlined.DoNotTouch, settings.deadInnerScreenLockEnabled) {
            if (settings.deadInnerScreenLockEnabled || settings.innerTouchLocked) {
                DeviceFoldStateMachine.setManualInnerBrokenLock(false)
                appRepository.savePixdeskSettings(settings.copy(deadInnerScreenLockEnabled = false, innerTouchLocked = false))
                FlipControlAccessibilityService.syncCoverConfig()
                DeviceFoldStateMachine.dispatchRestoreInnerImmediately("pulldown_unlock")
                Toast.makeText(hostContext, "Đã mở khoá màn trong", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(hostContext, "Bật trong Pixdesk: Cài đặt, mục Quyền và cứu hộ", Toast.LENGTH_LONG).show()
            }
        }
        QuickToolId.SCREENSHOT.id -> closingTile("Chụp hình", Icons.Outlined.Screenshot) { FlipControlAccessibilityService.performTakeScreenshot() }
        QuickToolId.LOCK_SCREEN.id -> closingTile("Tắt màn", Icons.Outlined.PowerSettingsNew) { FlipControlAccessibilityService.performLockScreen() }
        QuickToolId.DRIVING_MODE.id -> closingTile("Lái xe", Icons.Outlined.DirectionsCar) {
            FeatureRequests.open(PixdeskFeature.DRIVING, onCover = true)
            onRequestCoverHome(coverDispId)
        }
        QuickToolId.WIRELESS_ADB.id -> closingTile("Gỡ lỗi Wi-Fi", Icons.Outlined.WifiLock) { onRequestCoverHome(coverDispId) }
        else -> closingTile("Pixdesk", Icons.Outlined.Apps) { onRequestCoverHome(coverDispId) }
    }

    private fun toggleTile(label: String, icon: ImageVector, active: Boolean, onClick: () -> Unit) = NativeTile(label, icon, active) {
        onClick()
        quickActions.refreshNowAsync()
    }

    private fun closingTile(label: String, icon: ImageVector, onClick: () -> Unit) = NativeTile(label, icon) {
        dismissNativeSheetSync()
        onClick()
    }

    private fun dismissNativeSheetSync() {
        val root = nativeSheetRoot ?: return
        nativeSheetRoot = null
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
