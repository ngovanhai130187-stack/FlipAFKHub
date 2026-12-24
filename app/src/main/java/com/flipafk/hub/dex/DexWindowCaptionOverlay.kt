package com.flipafk.hub.dex

import android.content.Context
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
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.service.FlipControlAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Thanh tiêu đề cửa sổ nổi chuẩn **Open Android DeX** chạy trên màn hình rời (HDMI / USB-C / TV):
 * - Dùng `createDisplayContext(display)` để kích thước 1:1 chuẩn DPI màn rời (không bị phóng to 2.8x theo mật độ điện thoại).
 * - Cờ `FLAG_NOT_FOCUSABLE`: KHÔNG bao giờ cướp tiêu điểm bàn phím của ứng dụng đang mở.
 * - Tích hợp đầy đủ nút điều khiển cửa sổ kiểu Open Android DeX:
 *   ◁ Quay lại | Tên ứng dụng (nhấn để thu gọn khi xem phim, kéo để di chuyển cửa sổ) |
 *   📱 Cỡ Điện thoại (412×915) | ▭ Cỡ Tablet (1280×800) | ◧ Trái 50% | ◨ Phải 50% |
 *   — Thu nhỏ | □ Phóng to / Khôi phục | ✕ Đóng cửa sổ.
 */
class DexWindowCaptionOverlay(
    private val hostContext: Context,
    val display: Display,
    private val windowType: Int = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val ctx: Context = run {
        val dispCtx = runCatching { hostContext.createDisplayContext(display) }.getOrDefault(hostContext)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            windowType == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        ) {
            runCatching { dispCtx.createWindowContext(windowType, null) }.getOrDefault(dispCtx)
        } else {
            dispCtx
        }
    }
    private val wm: WindowManager? = runCatching {
        ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    }.getOrNull()
    private val density = runCatching { ctx.resources.displayMetrics.density.coerceAtLeast(1f) }.getOrDefault(1f)
    private val pollInFlight = AtomicBoolean(false)

    private var root: FrameLayout? = null
    private var rootLp: WindowManager.LayoutParams? = null
    private var barRow: LinearLayout? = null
    private var collapsedHandle: View? = null
    private var titleView: TextView? = null
    private var isCollapsed = false
    @Volatile private var isPausedForScreenOff = false

    @Volatile
    private var topTask: DexTaskRecord? = null

    val isShowing: Boolean get() = root?.isAttachedToWindow == true

    private fun dp(v: Int): Int = (v * density).toInt().coerceAtLeast(1)

    fun notifyAppLaunched(appLabel: String) {
        mainHandler.post {
            if (appLabel.isNotBlank()) {
                titleView?.text = appLabel
            }
        }
    }

    fun setScreenPaused(paused: Boolean) {
        isPausedForScreenOff = paused
        mainHandler.removeCallbacks(pollRunnable)
        if (!paused && root != null) {
            mainHandler.postDelayed(pollRunnable, 20_000L)
        }
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (root == null || isPausedForScreenOff) return
            if (!isCollapsed && WirelessAdbEngine.isConnected() && pollInFlight.compareAndSet(false, true)) {
                ioScope.launch {
                    try {
                        val live = DexFreeformWindowManager.listTasksOnDisplaySync(display.displayId).firstOrNull()
                        topTask = live
                        val label = live?.let { resolveAppLabel(it.packageName) } ?: "Pixdesk DeX"
                        mainHandler.post {
                            titleView?.text = label
                        }
                    } finally {
                        pollInFlight.set(false)
                    }
                }
            }
            // Giảm tần suất dumpsys ADB từ 5s -> 20s để giảm mạnh CPU & nhiệt độ SD 8 Gen 2!
            mainHandler.postDelayed(this, 20_000L)
        }
    }

    fun show(): Boolean {
        if (root != null) return true
        val windowMgr = wm ?: return false

        val container = FrameLayout(ctx)

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#EE0E1628"), Color.parseColor("#F5070B16"))
            ).apply {
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.parseColor("#58FFFFFF"))
            }
        }

        // 1. Nút Back (◁)
        row.addView(makeActionButton("◁", "Quay lại", Color.parseColor("#E2E8F0")) {
            if (WirelessAdbEngine.isConnected()) {
                WirelessAdbEngine.sendKeyEventOnDisplayAsync(display.displayId, KeyEvent.KEYCODE_BACK)
            } else {
                FlipControlAccessibilityService.performBack(display.displayId)
            }
        })

        // 2. Tên ứng dụng + tay cầm kéo di chuyển cửa sổ / bấm thu gọn thanh
        val titleLabel = TextView(ctx).apply {
            text = "Samsung DeX"
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(10), dp(3), dp(10), dp(3))
            maxWidth = dp(190)
        }
        attachDragAndCollapseHandler(titleLabel)
        titleView = titleLabel
        row.addView(titleLabel)

        // 3. Cỡ Điện thoại (412×915 dp) & Cỡ Tablet (1280×800 dp) — đặc sản Open Android DeX
        row.addView(makeActionButton("📱", "Cỡ điện thoại", Color.parseColor("#93C5FD")) {
            DexFreeformWindowManager.applyFormFactorPresetAsync(hostContext, display.displayId, tablet = false) { ok, msg ->
                if (!ok) toast(msg)
            }
        })
        row.addView(makeActionButton("▭", "Cỡ máy tính bảng", Color.parseColor("#93C5FD")) {
            DexFreeformWindowManager.applyFormFactorPresetAsync(hostContext, display.displayId, tablet = true) { ok, msg ->
                if (!ok) toast(msg)
            }
        })

        // 4. Chia đôi Trái 50% / Phải 50%
        row.addView(makeActionButton("◧", "Chia trái 50%", Color.parseColor("#A5B4FC")) {
            DexFreeformWindowManager.snapTopTaskOnExternalAsync(hostContext, display.displayId, OneUi9SnapMode.SNAP_LEFT_HALF) { ok, msg ->
                if (!ok) toast(msg)
            }
        })
        row.addView(makeActionButton("◨", "Chia phải 50%", Color.parseColor("#A5B4FC")) {
            DexFreeformWindowManager.snapTopTaskOnExternalAsync(hostContext, display.displayId, OneUi9SnapMode.SNAP_RIGHT_HALF) { ok, msg ->
                if (!ok) toast(msg)
            }
        })

        // 5. Thu nhỏ (—), Phóng to / Khôi phục (□), Đóng (✕)
        row.addView(makeActionButton("—", "Thu nhỏ", Color.parseColor("#FDE68A")) {
            DexFreeformWindowManager.snapTopTaskOnExternalAsync(hostContext, display.displayId, OneUi9SnapMode.MINIMIZE_TO_TASKBAR) { ok, msg ->
                if (!ok) toast(msg)
            }
        })
        row.addView(makeActionButton("□", "Phóng to / Khôi phục", Color.parseColor("#6EE7B7")) {
            DexFreeformWindowManager.toggleMaximizeRestoreAsync(hostContext, display.displayId) { ok, msg ->
                if (!ok) toast(msg)
            }
        })
        row.addView(makeActionButton("✕", "Đóng cửa sổ", Color.parseColor("#FCA5A5")) {
            DexFreeformWindowManager.closeTopTaskAsync(hostContext, display.displayId) { ok, msg ->
                if (!ok) toast(msg)
            }
        })

        val handle = View(ctx).apply {
            visibility = View.GONE
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#8894A3B8"))
                cornerRadius = dp(4).toFloat()
            }
            setOnClickListener { setCollapsed(false) }
        }
        collapsedHandle = handle
        barRow = row

        container.addView(row, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
        container.addView(handle, FrameLayout.LayoutParams(dp(56), dp(6), Gravity.CENTER_HORIZONTAL))

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(6)
            setTitle("PixdeskDexCaptionBar")
        }

        val added = runCatching {
            windowMgr.addView(container, lp)
            true
        }.getOrDefault(false)
        if (!added) return false

        root = container
        rootLp = lp
        mainHandler.post(pollRunnable)
        return true
    }

    fun dismiss() {
        mainHandler.removeCallbacks(pollRunnable)
        ioScope.cancel()
        val view = root
        root = null
        rootLp = null
        barRow = null
        collapsedHandle = null
        titleView = null
        if (view != null) {
            runCatching { wm?.removeViewImmediate(view) }
        }
    }

    private fun setCollapsed(collapsed: Boolean) {
        isCollapsed = collapsed
        barRow?.visibility = if (collapsed) View.GONE else View.VISIBLE
        collapsedHandle?.visibility = if (collapsed) View.VISIBLE else View.GONE
        val view = root ?: return
        val lp = rootLp ?: return
        runCatching { wm?.updateViewLayout(view, lp) }
    }

    private fun attachDragAndCollapseHandler(handleView: View) {
        var downRawX = 0f
        var downRawY = 0f
        var dragged = false
        handleView.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(event.rawX - downRawX) > dp(12) || abs(event.rawY - downRawY) > dp(12)) {
                        dragged = true
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) {
                        setCollapsed(!isCollapsed)
                    } else {
                        val dx = (event.rawX - downRawX).toInt()
                        val dy = (event.rawY - downRawY).toInt()
                        moveActiveWindowBy(dx, dy)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun moveActiveWindowBy(dx: Int, dy: Int) {
        val task = topTask ?: return
        val cur = task.bounds ?: return
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        runCatching { display.getRealMetrics(dm) }
        val dispW = dm.widthPixels.takeIf { it > 0 } ?: 1920
        val dispH = dm.heightPixels.takeIf { it > 0 } ?: 1080
        val taskbarPx = dp(48)
        val w = cur.width
        val h = cur.height
        val newL = (cur.left + dx).coerceIn(0, (dispW - w).coerceAtLeast(0))
        val newT = (cur.top + dy).coerceIn(0, (dispH - taskbarPx - h).coerceAtLeast(0))
        val next = WindowBoundsPx(newL, newT, newL + w, newT + h)
        DexFreeformWindowManager.resizeTaskBoundsAsync(
            context = hostContext,
            externalDisplayId = display.displayId,
            taskId = task.taskId,
            targetBounds = next,
            packageName = task.packageName
        )
    }

    private fun makeActionButton(
        glyph: String,
        desc: String,
        tint: Int,
        onClick: () -> Unit
    ): TextView {
        return TextView(ctx).apply {
            text = glyph
            contentDescription = desc
            setTextColor(tint)
            textSize = 14f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), dp(4), dp(8), dp(4))
            minWidth = dp(34)
            minHeight = dp(32)
            setOnClickListener { onClick() }
        }
    }

    private fun resolveAppLabel(pkg: String): String {
        return runCatching {
            val pm = hostContext.packageManager
            val ai = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(ai).toString()
        }.getOrDefault(pkg.substringAfterLast('.'))
    }

    private fun toast(msg: String) {
        mainHandler.post {
            Toast.makeText(hostContext, msg, Toast.LENGTH_SHORT).show()
        }
    }
}
