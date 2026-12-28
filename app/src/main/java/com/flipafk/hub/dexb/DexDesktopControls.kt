package com.flipafk.hub.dexb

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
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
import com.flipafk.hub.service.FlipControlAccessibilityService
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
 * hạ xuống, chia màn hình, kéo để dời), và nút Lily AI, Lái xe ở góc phải bên dưới.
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
            // Đang xem toàn màn hình thì nút ở góc cũng tránh đi.
            dock.update(placed.none { it.compact })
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
                val key = "$folded $splitOpen ${now.maximized}"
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
                        if (now.maximized) {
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

        /**
         * Nút Lily AI và Lái xe ở góc phải bên dưới. Nằm ngay trên thanh tác vụ khi đọc được chỗ trống ở đó,
         * nếu không thì nằm sát phía trên thanh để không che đồng hồ và biểu tượng của One UI.
         */
        private inner class DockView {
            private val root = LinearLayout(ui).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
            }
            private var manager: WindowManager? = null
            private var owner: FlipControlAccessibilityService? = null
            private var lp: WindowManager.LayoutParams? = null
            private var open = false
            private var spot = Spot(null, 0, 0, labels = true)
            private var drawn = ""
            private var checkedAt = 0L
            /** Hệ thống đặt nhầm màn khi vẽ qua Trợ năng: không thử lại trong phiên này. */
            private var strayed = false

            init {
                root.setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_OUTSIDE && open) setOpen(false)
                    false
                }
            }

            suspend fun update(shown: Boolean) {
                if (!shown) {
                    detach()
                    return
                }
                val now = SystemClock.uptimeMillis()
                val lost = owner != null && owner !== FlipControlAccessibilityService.current
                if (lp == null || lost || now - checkedAt > DOCK_CHECK_MS) {
                    checkedAt = now
                    val next = findSpot()
                    if (surface !== this@Surface) return
                    if (lost || next.service !== spot.service) detach()
                    spot = next
                }
                draw()
            }

            private suspend fun findSpot(): Spot {
                val gap = px(8)
                val taskbar = if (strayed) null else withContext(Dispatchers.Default) { FlipControlAccessibilityService.taskbar(display.displayId) }
                if (taskbar != null) for (labels in listOf(true, false)) {
                    val x = DexWindowBarLayout.freeSlot(taskbar.box, taskbar.occupied, px(dockWidth(labels)), gap) ?: continue
                    val bottom = metrics.heightPixels - taskbar.box.bottom + (taskbar.box.height - px(DOCK_H_DP)).coerceAtLeast(0) / 2
                    return Spot(taskbar.service, x, bottom, labels)
                }
                val hidden = AppRepository.settingsFlow.value.autoHideDexTaskbar
                return Spot(
                    null, metrics.widthPixels - px(dockWidth(true)) - gap, (if (hidden) 0 else px(DesktopTiling.TASKBAR_DP)) + gap, labels = true
                )
            }

            private fun dockWidth(labels: Boolean) = if (labels) 252 else 132

            private fun setOpen(next: Boolean) {
                open = next
                draw()
            }

            private fun draw() {
                val key = "$open ${spot.labels}"
                if (key != drawn) {
                    drawn = key
                    fill()
                }
                // Bảng chọn rộng hơn nút thu gọn nên phải lùi vào để không tràn khỏi mép phải.
                val x = if (open) spot.x.coerceAtMost(metrics.widthPixels - px(dockWidth(true)) - px(8)).coerceAtLeast(0) else spot.x
                val old = lp
                if (old == null) {
                    attach(x)
                } else if (old.x != x || old.y != spot.bottom) {
                    old.x = x
                    old.y = spot.bottom
                    runCatching { manager?.updateViewLayout(root, old) }
                }
            }

            private fun attach(x: Int) {
                val service = spot.service
                val fresh = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.BOTTOM or Gravity.START
                    this.x = x
                    y = spot.bottom
                    if (service != null) type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                }
                val target = if (service == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) windows else runCatching {
                    service.createDisplayContext(display)
                        .createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
                        .getSystemService(WindowManager::class.java)
                }.getOrNull()
                val added = target != null && runCatching { target.addView(root, fresh) }
                    .onFailure { Log.w(TAG, "Cannot add dock", it) }.isSuccess
                if (!added) {
                    if (service != null) strayed = true
                    return
                }
                manager = target
                owner = service
                lp = fresh
                if (service != null) root.post {
                    // Có máy gắn lớp Trợ năng về màn điện thoại: gỡ ngay và dùng chỗ phía trên thanh tác vụ.
                    if (lp === fresh && root.display?.displayId != display.displayId) {
                        strayed = true
                        detach()
                    }
                }
            }

            private fun fill() {
                root.removeAllViews()
                if (open) {
                    val panel = LinearLayout(ui).apply {
                        orientation = LinearLayout.VERTICAL
                        background = plate(16)
                        setPadding(px(6), px(6), px(6), px(6))
                    }
                    panel.addView(row("Điều khiển TV, máy lạnh") { launch(RemoteControlActivity::class.java, fullscreen = false) }, wide())
                    val split = LinearLayout(ui).apply { orientation = LinearLayout.HORIZONTAL }
                    split.addView(TextView(ui).apply { text = "Chia"; setTextColor(INK); textSize = 14f; gravity = Gravity.CENTER_VERTICAL; setPadding(px(10), 0, 0, 0) }, cell())
                    (2..DesktopTiling.MAX_WINDOWS).forEach { count ->
                        split.addView(label("$count") { setOpen(false); arrange(count) }.apply { contentDescription = "Chia $count màn hình" }, cell())
                    }
                    split.addView(label("Thôi") { setOpen(false); arrange(0) }, cell())
                    panel.addView(split, wide())
                    root.addView(panel, LinearLayout.LayoutParams(px(dockWidth(true)), LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = px(8) })
                }
                val pill = LinearLayout(ui).apply {
                    orientation = LinearLayout.HORIZONTAL
                    background = plate(DOCK_H_DP / 2, ACCENT)
                }
                pill.addView(button(Symbol.LILY, "Lily AI") { launch(DexLilyActivity::class.java, fullscreen = false) }, cell())
                pill.addView(button(Symbol.CAR, "Lái xe") { launch(DexDrivingActivity::class.java, fullscreen = true) }, cell())
                pill.addView(
                    glyph(Symbol.MORE, "Thêm") { setOpen(!open) },
                    LinearLayout.LayoutParams(px(40), LinearLayout.LayoutParams.MATCH_PARENT)
                )
                root.addView(pill, LinearLayout.LayoutParams(px(dockWidth(spot.labels)), px(DOCK_H_DP)))
            }

            private fun cell() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)

            private fun wide() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(44))

            private fun button(symbol: Symbol, text: String, onClick: () -> Unit) = LinearLayout(ui).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                contentDescription = text
                tooltipText = text
                isClickable = true
                background = RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), null, plate(DOCK_H_DP / 2, Color.WHITE))
                addView(GlyphView(ui, symbol), LinearLayout.LayoutParams(px(24), px(24)))
                if (spot.labels) addView(
                    TextView(ui).apply {
                        this.text = text
                        setTextColor(INK)
                        textSize = 15f
                        maxLines = 1
                        setPadding(px(6), 0, 0, 0)
                    }
                )
                setOnClickListener {
                    open = false
                    draw()
                    onClick()
                }
            }

            private fun row(text: String, onClick: () -> Unit) = label(text) { setOpen(false); onClick() }.apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(px(10), 0, px(10), 0)
            }

            private fun launch(activity: Class<*>, fullscreen: Boolean) {
                val sent = engine.launchOnDesktop(display.displayId, "${context.packageName}/${activity.name}", fullscreen) { result ->
                    result.exceptionOrNull()?.let { say(it.message ?: "Không mở được trên DeX.") }
                    refreshSoon()
                }
                if (!sent) say("DeX đang mất kết nối với bộ điều khiển.")
            }

            fun detach() {
                if (lp != null) runCatching { manager?.removeViewImmediate(root) }
                lp = null
                manager = null
                owner = null
            }
        }
    }

    /** Chỗ đặt nút: [service] khác rỗng là nằm trên thanh tác vụ; [bottom] tính từ đáy màn hình. */
    private class Spot(val service: FlipControlAccessibilityService?, val x: Int, val bottom: Int, val labels: Boolean)

    private enum class Symbol { CLOSE, MAXIMIZE, RESTORE, MINIMIZE, SPLIT, GRIP, FOLDED, LILY, CAR, MORE }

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
                Symbol.LILY -> {
                    // Ngôi sao bốn cánh, giống biểu tượng Lily trên điện thoại.
                    val star = Path()
                    star.moveTo(0f, -r * 1.3f)
                    star.quadTo(r * 0.2f, -r * 0.2f, r * 1.3f, 0f)
                    star.quadTo(r * 0.2f, r * 0.2f, 0f, r * 1.3f)
                    star.quadTo(-r * 0.2f, r * 0.2f, -r * 1.3f, 0f)
                    star.quadTo(-r * 0.2f, -r * 0.2f, 0f, -r * 1.3f)
                    star.close()
                    paint.style = Paint.Style.FILL_AND_STROKE
                    canvas.drawPath(star, paint)
                    paint.style = Paint.Style.STROKE
                }
                Symbol.CAR -> {
                    canvas.drawRoundRect(-r * 1.3f, -r * 0.1f, r * 1.3f, r * 0.8f, unit * 2, unit * 2, paint)
                    canvas.drawLine(-r * 1.05f, -r * 0.1f, -r * 0.7f, -r, paint)
                    canvas.drawLine(-r * 0.7f, -r, r * 0.7f, -r, paint)
                    canvas.drawLine(r * 0.7f, -r, r * 1.05f, -r * 0.1f, paint)
                    canvas.drawLine(-r * 0.9f, r * 0.85f, -r * 0.9f, r * 1.25f, paint)
                    canvas.drawLine(r * 0.9f, r * 0.85f, r * 0.9f, r * 1.25f, paint)
                }
                Symbol.MORE -> for (x in -1..1) canvas.drawCircle(x * r * 0.9f, 0f, unit * 0.9f, paint)
            }
        }
    }

    private companion object {
        const val TAG = "PixdeskDexControls"
        const val POLL_MS = 700L
        const val RETRY_MS = 3_000L
        const val FULL_BAR_MS = 4_000L
        const val BUTTON_W_DP = 40
        const val DOCK_H_DP = 44
        const val DOCK_CHECK_MS = 5_000L
        val ACCENT = 0xFF2F6BFF.toInt()
        val PLATE = 0xF0252528.toInt()
        val INK = 0xFFF2F2F4.toInt()
    }
}
