package com.flipafk.hub.dexb

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.driving.DexDrivingActivity
import com.flipafk.hub.remote.RemoteControlActivity
import com.flipafk.hub.ui.ai.DexLilyActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.chrelay.dexbpersonal2.core.ipc.DesktopTask
import vn.chrelay.dexbpersonal2.core.ipc.DesktopTaskAction
import vn.chrelay.dexbpersonal2.core.ipc.DesktopTiling
import vn.chrelay.dexbpersonal2.core.ipc.PixelBox
import kotlin.math.roundToInt

/**
 * Nút của Pixdesk ngay trên desktop: mỗi cửa sổ có một dải nút ở góc trái trên (đóng, phóng to hoặc thu nhỏ,
 * hạ xuống, chia màn hình, kéo để dời), và một thẻ ở mép trái màn hình để mở Lái xe, Lily, điều khiển TV.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class DexDesktopControls(private val context: Context, private val engine: DexbEngineManager) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var surface: Surface? = null

    fun start() {
        scope.launch {
            combine(
                engine.uiState.map { it.desktopDisplayId },
                AppRepository.settingsFlow.map { it.dexWindowControls }
            ) { displayId, wanted -> if (wanted) displayId else -1 }
                .distinctUntilChanged()
                .collectLatest { displayId ->
                    surface?.close()
                    surface = null
                    if (displayId <= 0) return@collectLatest
                    if (!Settings.canDrawOverlays(context)) {
                        say("Hãy cho phép Pixdesk hiển thị trên ứng dụng khác để có nút cửa sổ trên DeX.")
                    }
                    // Màn desktop có thể chưa sẵn sàng, hoặc người dùng cấp quyền sau khi DeX đã chạy.
                    while (true) {
                        val opened = open(displayId)
                        if (opened != null) {
                            surface = opened
                            opened.run()
                            break
                        }
                        delay(RETRY_MS)
                    }
                }
        }
    }

    private fun open(displayId: Int): Surface? {
        if (!Settings.canDrawOverlays(context)) return null
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(displayId) ?: return null
        return runCatching { Surface(display) }
            .onFailure { Log.w(TAG, "Cannot open desktop controls on #$displayId", it) }
            .getOrNull()
    }

    private fun say(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    /** Các lớp nổi trên một màn desktop. Chỉ dùng trên Main Thread. */
    private inner class Surface(private val display: Display) {
        private val ui: Context = context.createDisplayContext(display).let {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                it.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
            } else {
                it
            }
        }
        private val windows = ui.getSystemService(WindowManager::class.java)
        private val metrics = DisplayMetrics()
        private val bars = HashMap<Int, BarView>()
        private val dock = DockView()
        private var refreshSoon: Job? = null
        /** Bộ đếm để bỏ kết quả đọc cũ khi người dùng vừa kéo cửa sổ. */
        private var dragging = false

        init {
            readMetrics()
        }

        fun px(dp: Int): Int = (dp * metrics.density).roundToInt()

        @Suppress("DEPRECATION")
        private fun readMetrics() = display.getRealMetrics(metrics)

        suspend fun run() {
            while (scope.isActive && display.isValid) {
                refresh()
                delay(POLL_MS)
            }
        }

        private suspend fun refresh() {
            val tasks = withContext(Dispatchers.IO) { DexbRemote.tasks() }
            if (surface !== this || dragging) return
            readMetrics()
            val placed = DexWindowBarLayout.place(
                tasks, metrics.widthPixels, metrics.heightPixels,
                barW = px(BUTTON_W_DP) * 5, barH = px(DesktopTiling.BAR_DP)
            )
            val wanted = placed.associateBy { it.task.taskId }
            bars.keys.filterNot { it in wanted }.forEach { id -> bars.remove(id)?.detach() }
            for (bar in placed) bars.getOrPut(bar.task.taskId) { BarView() }.show(bar)
            // Đang xem toàn màn hình thì thẻ ở mép cũng tránh đi.
            dock.setShown(placed.none { it.compact })
        }

        fun refreshSoon() {
            refreshSoon?.cancel()
            refreshSoon = scope.launch {
                delay(120L)
                refresh()
                delay(500L)
                refresh()
            }
        }

        fun act(task: DesktopTask, action: DesktopTaskAction) = command { DexbRemote.taskAction(task.taskId, action) }

        fun arrange(count: Int) = command { DexbRemote.arrange(count) }

        private fun command(block: () -> String) {
            scope.launch {
                val message = withContext(Dispatchers.IO) { block() }
                if (message.isNotBlank()) say(message)
                refreshSoon()
            }
        }

        fun close() {
            refreshSoon?.cancel()
            bars.values.forEach { it.detach() }
            bars.clear()
            dock.detach()
        }

        private fun params(width: Int, height: Int) = WindowManager.LayoutParams(
            width, height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            windowAnimations = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fitInsetsTypes = 0
        }

        private fun add(view: View, lp: WindowManager.LayoutParams): Boolean =
            runCatching { windows.addView(view, lp) }.onFailure { Log.w(TAG, "Cannot add overlay", it) }.isSuccess

        private fun plate(radiusDp: Int, color: Int = PLATE) = GradientDrawable().apply {
            setColor(color)
            cornerRadius = px(radiusDp).toFloat()
        }

        private fun glyph(symbol: Symbol, label: String, onClick: () -> Unit) = GlyphView(ui, symbol).apply {
            contentDescription = label
            tooltipText = label
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), null, plate(8, Color.WHITE))
            setOnClickListener { onClick() }
        }

        private fun label(text: String, onClick: () -> Unit) = TextView(ui).apply {
            this.text = text
            setTextColor(INK)
            textSize = 14f
            gravity = Gravity.CENTER
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), null, plate(8, Color.WHITE))
            setOnClickListener { onClick() }
        }

        /** Dải nút của một cửa sổ. */
        private inner class BarView {
            private val root = LinearLayout(ui).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = plate(9)
            }
            private var lp: WindowManager.LayoutParams? = null
            private var bar: DexWindowBarLayout.Bar? = null
            private var splitOpen = false
            /** Ứng dụng toàn màn hình: hiện đủ nút tới lúc này rồi thu lại thành một vạch mờ. */
            private var fullUntil = 0L
            private var drawn = ""

            init {
                root.setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_OUTSIDE && splitOpen) {
                        splitOpen = false
                        draw()
                    }
                    false
                }
            }

            fun show(next: DexWindowBarLayout.Bar) {
                if (next.compact && bar?.compact != true) fullUntil = SystemClock.uptimeMillis() + FULL_BAR_MS
                bar = next
                draw()
            }

            private fun draw() {
                val now = bar ?: return
                val folded = now.compact && !splitOpen && SystemClock.uptimeMillis() > fullUntil
                val key = "$folded $splitOpen ${now.task.fullscreen}"
                if (key != drawn) {
                    drawn = key
                    fill(now, folded)
                }
                val width = when {
                    folded -> px(44)
                    else -> px(BUTTON_W_DP) * 5
                }
                val height = if (folded) px(12) else px(DesktopTiling.BAR_DP)
                val old = lp
                if (old == null) {
                    val fresh = params(width, height).apply { x = now.box.left; y = now.box.top }
                    if (add(root, fresh)) lp = fresh
                } else if (old.x != now.box.left || old.y != now.box.top || old.width != width || old.height != height) {
                    old.x = now.box.left
                    old.y = now.box.top
                    old.width = width
                    old.height = height
                    runCatching { windows.updateViewLayout(root, old) }
                }
            }

            private fun fill(now: DexWindowBarLayout.Bar, folded: Boolean) {
                root.removeAllViews()
                root.alpha = if (folded) 0.45f else 1f
                if (folded) {
                    root.addView(
                        glyph(Symbol.FOLDED, "Nút cửa sổ") { unfold() }.apply {
                            setOnHoverListener { _, event ->
                                if (event.actionMasked == MotionEvent.ACTION_HOVER_ENTER) unfold()
                                false
                            }
                        },
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                    )
                    return
                }
                val cells = if (splitOpen) {
                    (2..DesktopTiling.MAX_WINDOWS).map { count -> label("$count") { split(count) }.apply { contentDescription = "Chia $count màn hình" } } +
                        glyph(Symbol.RESTORE, "Thôi chia màn hình") { split(0) } +
                        glyph(Symbol.CLOSE, "Quay lại các nút cửa sổ") { splitOpen = false; draw() }
                } else {
                    listOf(
                        glyph(Symbol.CLOSE, "Đóng ứng dụng") { act(task(), DesktopTaskAction.CLOSE) },
                        if (now.task.fullscreen) {
                            glyph(Symbol.RESTORE, "Thu nhỏ thành cửa sổ") { act(task(), DesktopTaskAction.WINDOW) }
                        } else {
                            glyph(Symbol.MAXIMIZE, "Phóng to") { act(task(), DesktopTaskAction.MAXIMIZE) }
                        },
                        glyph(Symbol.MINIMIZE, "Hạ xuống") { act(task(), DesktopTaskAction.MINIMIZE) },
                        glyph(Symbol.SPLIT, "Chia màn hình") { splitOpen = true; draw() },
                        glyph(Symbol.GRIP, "Kéo để dời cửa sổ") { act(task(), DesktopTaskAction.FOCUS) }.apply {
                            if (!now.compact) setOnTouchListener(::drag)
                        }
                    )
                }
                cells.forEach { root.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)) }
            }

            private fun task(): DesktopTask = bar!!.task

            private fun unfold() {
                fullUntil = SystemClock.uptimeMillis() + FULL_BAR_MS
                draw()
            }

            private fun split(count: Int) {
                splitOpen = false
                draw()
                arrange(count)
            }

            private var grabX = 0f
            private var grabY = 0f

            private fun drag(view: View, event: MotionEvent): Boolean {
                val params = lp ?: return false
                val now = bar ?: return false
                val dx = (event.rawX - grabX).roundToInt()
                val dy = (event.rawY - grabY).roundToInt()
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        grabX = event.rawX
                        grabY = event.rawY
                        dragging = true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        params.x = now.box.left + dx
                        params.y = (now.box.top + dy).coerceAtLeast(0)
                        runCatching { windows.updateViewLayout(root, params) }
                    }
                    MotionEvent.ACTION_UP -> {
                        dragging = false
                        if (kotlin.math.abs(dx) + kotlin.math.abs(dy) < px(4)) view.performClick() else drop(now.task, dx, dy)
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        dragging = false
                        refreshSoon()
                    }
                }
                return true
            }

            private fun drop(task: DesktopTask, dx: Int, dy: Int) {
                val from = task.bounds
                val left = (from.left + dx).coerceIn(px(80) - from.width, metrics.widthPixels - px(80))
                val top = (from.top + dy).coerceIn(px(DesktopTiling.BAR_DP), metrics.heightPixels - px(80))
                command { DexbRemote.moveWindow(task.taskId, PixelBox(left, top, left + from.width, top + from.height)) }
            }

            fun detach() {
                if (lp != null) runCatching { windows.removeViewImmediate(root) }
                lp = null
            }
        }

        /** Thẻ ở mép trái desktop: bấm để mở các phần riêng của Pixdesk. */
        private inner class DockView {
            private val root = LinearLayout(ui).apply { orientation = LinearLayout.VERTICAL }
            private var lp: WindowManager.LayoutParams? = null
            private var open = false

            init {
                root.setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_OUTSIDE && open) setOpen(false)
                    false
                }
            }

            fun setShown(shown: Boolean) {
                if (!shown) detach() else if (lp == null) draw()
            }

            private fun setOpen(next: Boolean) {
                open = next
                detach()
                draw()
            }

            private fun draw() {
                root.removeAllViews()
                if (open) {
                    root.background = plate(14)
                    root.setPadding(px(6), px(6), px(6), px(6))
                    row("Lái xe") { launch(DexDrivingActivity::class.java, fullscreen = true) }
                    row("Lily AI") { launch(DexLilyActivity::class.java, fullscreen = false) }
                    row("Điều khiển TV, máy lạnh") { launch(RemoteControlActivity::class.java, fullscreen = false) }
                    val split = LinearLayout(ui).apply { orientation = LinearLayout.HORIZONTAL }
                    split.addView(TextView(ui).apply { text = "Chia"; setTextColor(INK); textSize = 14f; gravity = Gravity.CENTER_VERTICAL; setPadding(px(10), 0, 0, 0) }, cell())
                    (2..DesktopTiling.MAX_WINDOWS).forEach { count ->
                        split.addView(label("$count") { setOpen(false); arrange(count) }.apply { contentDescription = "Chia $count màn hình" }, cell())
                    }
                    split.addView(label("Thôi") { setOpen(false); arrange(0) }, cell())
                    root.addView(split, LinearLayout.LayoutParams(px(236), px(44)))
                } else {
                    root.background = null
                    root.setPadding(0, 0, 0, 0)
                    val tab = glyph(Symbol.DOCK, "Mở Pixdesk") { setOpen(true) }
                    tab.background = plate(8)
                    root.addView(tab, LinearLayout.LayoutParams(px(20), px(72)))
                }
                root.alpha = if (open) 1f else 0.6f
                val fresh = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                }
                if (add(root, fresh)) lp = fresh
            }

            private fun cell() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)

            private fun row(text: String, onClick: () -> Unit) {
                val view = label(text) { setOpen(false); onClick() }.apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(px(10), 0, px(10), 0)
                }
                root.addView(view, LinearLayout.LayoutParams(px(236), px(44)))
            }

            private fun launch(activity: Class<*>, fullscreen: Boolean) {
                val sent = engine.launchOnDesktop(display.displayId, "${context.packageName}/${activity.name}", fullscreen) { result ->
                    result.exceptionOrNull()?.let { say(it.message ?: "Không mở được trên DeX.") }
                    refreshSoon()
                }
                if (!sent) say("DeX đang mất kết nối với bộ điều khiển.")
            }

            fun detach() {
                if (lp != null) runCatching { windows.removeViewImmediate(root) }
                lp = null
            }
        }
    }

    private enum class Symbol { CLOSE, MAXIMIZE, RESTORE, MINIMIZE, SPLIT, GRIP, FOLDED, DOCK }

    /** Biểu tượng vẽ bằng nét, để không phải đổi tài nguyên theo mật độ của từng màn rời. */
    private class GlyphView(context: Context, private val symbol: Symbol) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = INK
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            val unit = resources.displayMetrics.density
            paint.strokeWidth = 1.8f * unit
            canvas.translate(width / 2f, height / 2f)
            val r = 6f * unit
            when (symbol) {
                Symbol.CLOSE -> {
                    canvas.drawLine(-r, -r, r, r, paint)
                    canvas.drawLine(-r, r, r, -r, paint)
                }
                Symbol.MAXIMIZE -> canvas.drawRoundRect(-r, -r, r, r, unit, unit, paint)
                Symbol.RESTORE -> {
                    canvas.drawRoundRect(-r, -r * 0.4f, r * 0.4f, r, unit, unit, paint)
                    canvas.drawLine(-r * 0.3f, -r, r, -r, paint)
                    canvas.drawLine(r, -r, r, r * 0.3f, paint)
                }
                Symbol.MINIMIZE -> canvas.drawLine(-r, r * 0.7f, r, r * 0.7f, paint)
                Symbol.SPLIT -> {
                    canvas.drawRoundRect(-r * 1.2f, -r, r * 1.2f, r, unit, unit, paint)
                    canvas.drawLine(0f, -r, 0f, r, paint)
                    canvas.drawLine(0f, 0f, r * 1.2f, 0f, paint)
                }
                Symbol.GRIP -> for (x in -1..1) for (y in 0..1) {
                    canvas.drawPoint(x * r * 0.7f, (y - 0.5f) * r * 0.8f, paint)
                }
                Symbol.FOLDED -> canvas.drawLine(-r * 1.6f, 0f, r * 1.6f, 0f, paint)
                Symbol.DOCK -> canvas.drawLine(0f, -r * 2f, 0f, r * 2f, paint)
            }
        }
    }

    private companion object {
        const val TAG = "PixdeskDexControls"
        const val POLL_MS = 700L
        const val RETRY_MS = 3_000L
        const val FULL_BAR_MS = 4_000L
        const val BUTTON_W_DP = 40
        val PLATE = 0xF0252528.toInt()
        val INK = 0xFFF2F2F4.toInt()
    }
}
