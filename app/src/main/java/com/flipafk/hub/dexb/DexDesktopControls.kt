package com.flipafk.hub.dexb

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.dex.DexWallpaperActivity
import com.flipafk.hub.driving.DexDrivingActivity
import com.flipafk.hub.log.PixdeskLogActivity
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
import vn.chrelay.dexbpersonal2.core.ipc.ShellDesktopService
import kotlin.math.roundToInt

/**
 * Nút của Pixdesk ngay trên desktop: mỗi cửa sổ có thanh kéo với ba nút tròn xanh, vàng, đỏ, hiện ra khi chuột tới mép
 * trên; nút Lily AI, Lái xe ở góc phải bên dưới; và làm cho nút Quay lại, Home, đa nhiệm của One UI chạy trên desktop.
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
        private val nav = NavView()
        private val power = context.getSystemService(PowerManager::class.java)
        private var latest: List<DesktopTask> = emptyList()
        private var taskbar: FlipControlAccessibilityService.DexTaskbar? = null
        private var taskbarCheckedAt = 0L
        /** Hệ thống đặt nhầm màn khi vẽ qua Trợ năng: không thử lại trong phiên này. */
        private var strayed = false
        private var refreshSoon: Job? = null
        /** Bộ đếm để bỏ kết quả đọc cũ khi người dùng vừa kéo cửa sổ. */
        private var dragging = false
        /** Màn desktop đã đóng: không lớp nào được gắn lại nữa. */
        private var closed = false
        private var refreshes = 0
        /** Cửa sổ đã từng hiện thanh lúc mới mở; bị che rồi lộ ra thì thanh không tự bật lên lần nữa. */
        private val greeted = HashSet<Int>()

        init {
            readMetrics()
        }

        fun px(dp: Int): Int = (dp * metrics.density).roundToInt()

        @Suppress("DEPRECATION")
        private fun readMetrics() = display.getRealMetrics(metrics)

        suspend fun run() {
            // Quyền DUMP: chỉ adb shell gửi được, ứng dụng khác thì không.
            ContextCompat.registerReceiver(
                context, navPresses, IntentFilter(ShellDesktopService.ACTION_NAV),
                Manifest.permission.DUMP, null, ContextCompat.RECEIVER_EXPORTED
            )
            // Cửa sổ đứng yên thì hỏi thưa dần, máy ngủ thì gần như dừng, để đỡ tốn pin và nóng máy.
            var calm = 0
            while (scope.isActive && display.isValid) {
                val awake = power.isInteractive
                if (awake) {
                    val before = latest
                    refresh()
                    calm = if (latest == before) calm + 1 else 0
                }
                delay(if (!awake) ASLEEP_POLL_MS else if (calm > CALM_POLLS) CALM_POLL_MS else POLL_MS)
            }
        }

        private suspend fun refresh() {
            val turn = ++refreshes
            val tasks = withContext(Dispatchers.IO) { DexbRemote.tasks() }
            // Lần hỏi sau đã bắt đầu thì bỏ câu trả lời cũ, nếu không cửa sổ vừa đóng lại hiện thanh trong chốc lát.
            if (surface !== this || dragging || turn != refreshes) return
            latest = tasks
            readMetrics()
            val placed = DexWindowBarLayout.place(
                tasks, metrics.widthPixels, metrics.heightPixels,
                barW = px(BUTTON_W_DP) * 3, barH = px(BAR_H_DP),
                taskbar = if (AppRepository.settingsFlow.value.autoHideDexTaskbar) 0 else px(DesktopTiling.TASKBAR_DP)
            )
            val wanted = placed.associateBy { it.task.taskId }
            val layer = layerService()
            bars.keys.filterNot { it in wanted }.forEach { id -> bars.remove(id)?.detach() }
            greeted.retainAll(tasks.map { it.taskId }.toSet())
            for (bar in placed) bars.getOrPut(bar.task.taskId) { BarView(fresh = greeted.add(bar.task.taskId)) }.show(bar, layer)
            // Đang xem toàn màn hình thì nút ở góc cũng tránh đi.
            val shown = placed.none { it.compact }
            if (shown) readTaskbar()
            coverNavKeys(shown && !AppRepository.settingsFlow.value.autoHideDexTaskbar)
            if (surface !== this) return
            // Màn lái xe có nút riêng ở hai góc dưới, chỉ hiện khi nút của Pixdesk nằm gọn trên thanh tác vụ.
            val driving = placed.firstOrNull()?.let { it.maximized && it.task.activity == DexDrivingActivity::class.java.name } == true
            // Thanh tác vụ tự ẩn và ứng dụng phủ kín màn: hai cụm nút mờ đi để không che phim, rê chuột vào thì rõ lại.
            val faded = AppRepository.settingsFlow.value.autoHideDexTaskbar && placed.firstOrNull()?.maximized == true
            dock.update(shown, driving, faded)
            nav.update(shown, driving, faded)
        }

        /** Lời nhắc hiện ngay trên desktop, nơi người dùng đang nhìn. */
        private fun say(text: String) {
            runCatching { Toast.makeText(ui, text, Toast.LENGTH_LONG).show() }
        }

        private suspend fun readTaskbar() {
            val now = SystemClock.uptimeMillis()
            val lost = taskbar != null && taskbar?.service !== FlipControlAccessibilityService.current
            if (!lost && taskbarCheckedAt > 0 && now - taskbarCheckedAt < DOCK_CHECK_MS) return
            taskbarCheckedAt = now
            val read = withContext(Dispatchers.Default) { FlipControlAccessibilityService.taskbar(display.displayId) }
            // Thanh tự ẩn thì giữ chỗ đã thấy, để nút không nhảy qua lại mỗi lần thanh ẩn hiện.
            if (read != null || !AppRepository.settingsFlow.value.autoHideDexTaskbar) taskbar = read
        }

        /**
         * Nơi vẽ các lớp nổi. Lớp của Trợ năng nằm trên thanh tác vụ và luôn hiện; lớp nổi thường thì bị Android giấu đi
         * trên mọi màn hình mỗi khi ứng dụng Cài đặt đang mở, nên chỉ dùng khi chưa bật Trợ năng.
         */
        private fun layerService(): FlipControlAccessibilityService? =
            if (strayed || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) null else FlipControlAccessibilityService.current

        /** Khung ba nút gốc của One UI khi chúng đang điều khiển được desktop; `null` thì Pixdesk tự vẽ cụm nút. */
        private var nativeNav: PixelBox? = null
        private var navWanted = false
        private var navAskedAt = 0L
        private var navFirstAskedAt = 0L

        private suspend fun coverNavKeys(wanted: Boolean) {
            val now = SystemClock.uptimeMillis()
            val gap = if (wanted && nativeNav == null) NAV_SEARCH_MS else DOCK_CHECK_MS
            if (wanted == navWanted && navAskedAt > 0 && now - navAskedAt < gap) return
            navWanted = wanted
            navAskedAt = now
            if (wanted && navFirstAskedAt == 0L) navFirstAskedAt = now
            nativeNav = withContext(Dispatchers.IO) { DexbRemote.coverNavKeys(wanted) }
        }

        /** Nút Home và đa nhiệm của One UI, do bộ điều khiển UID 2000 báo sang. */
        private val navPresses = object : BroadcastReceiver() {
            override fun onReceive(from: Context, intent: Intent) {
                when (intent.getStringExtra(ShellDesktopService.EXTRA_NAV)) {
                    NavButton.HOME.name -> nav.home()
                    NavButton.RECENTS.name -> nav.toggleRecents()
                }
            }
        }

        /** Khoảng cách từ đáy màn khi nút phải nằm phía trên thanh tác vụ. */
        private fun aboveTaskbar(): Int =
            (if (AppRepository.settingsFlow.value.autoHideDexTaskbar) 0 else px(DesktopTiling.TASKBAR_DP)) + px(8)

        /** Khoảng cách từ đáy màn khi nút nằm giữa thanh tác vụ. */
        private fun onTaskbar(bar: FlipControlAccessibilityService.DexTaskbar): Int =
            metrics.heightPixels - bar.box.bottom + (bar.box.height - px(DOCK_H_DP)).coerceAtLeast(0) / 2

        private fun key(keyCode: Int) {
            if (!DexbRemote.key(keyCode)) say("DeX đang mất kết nối với bộ điều khiển.")
            refreshSoon()
        }

        /** Gửi phím Home, rồi hạ những cửa sổ One UI còn để lại. */
        private fun goHome() {
            key(KeyEvent.KEYCODE_HOME)
            command { DexbRemote.taskAction(DesktopTask.TOP, DesktopTaskAction.SHOW_DESKTOP) }
        }

        /** Một lớp nổi bám mép [edge] của màn; [show] với service khác rỗng là vẽ được lên trên thanh tác vụ. */
        private inner class Floater(private val root: View, private val edge: Int = Gravity.BOTTOM, private val touchable: Boolean = true) {
            private var manager: WindowManager? = null
            private var owner: FlipControlAccessibilityService? = null
            private var lp: WindowManager.LayoutParams? = null

            /** [y] tính từ mép [edge]. */
            fun show(
                service: FlipControlAccessibilityService?, x: Int, y: Int,
                width: Int = WindowManager.LayoutParams.WRAP_CONTENT, height: Int = WindowManager.LayoutParams.WRAP_CONTENT
            ) {
                if (closed) return
                if (lp != null && owner !== service) detach()
                val old = lp
                if (old == null) {
                    attach(service, x, y, width, height)
                } else if (old.x != x || old.y != y || old.width != width || old.height != height) {
                    old.x = x
                    old.y = y
                    old.width = width
                    old.height = height
                    runCatching { manager?.updateViewLayout(root, old) }
                }
            }

            private fun attach(service: FlipControlAccessibilityService?, x: Int, y: Int, width: Int, height: Int) {
                val fresh = params(width, height).apply {
                    gravity = edge or Gravity.START
                    this.x = x
                    this.y = y
                    if (!touchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    if (service != null) type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                }
                val target = if (service == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) windows else runCatching {
                    service.createDisplayContext(display)
                        .createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
                        .getSystemService(WindowManager::class.java)
                }.getOrNull()
                val added = target != null && runCatching { target.addView(root, fresh) }
                    .onFailure { Log.w(TAG, "Cannot add overlay", it) }.isSuccess
                if (!added) {
                    if (service != null) stray()
                    return
                }
                manager = target
                owner = service
                lp = fresh
                if (service != null) root.post {
                    // Có máy gắn lớp Trợ năng về màn điện thoại: gỡ ngay và dùng chỗ phía trên thanh tác vụ.
                    if (lp === fresh && root.display?.displayId != display.displayId) {
                        stray()
                        detach()
                    }
                }
            }

            private fun stray() {
                strayed = true
            }

            fun detach() {
                if (lp != null) runCatching { manager?.removeViewImmediate(root) }
                lp = null
                manager = null
                owner = null
            }
        }

        /**
         * Danh sách ứng dụng đang mở, và cụm nút Quay lại, Home, đa nhiệm khi nút gốc của One UI không dùng được.
         * Có Trợ năng thì nằm đúng lên cụm nút gốc trên thanh tác vụ, không có thì nằm ngay phía trên thanh.
         */
        private inner class NavView {
            private val root = FadingColumn().apply { gravity = Gravity.START }
            private val floater = Floater(root)
            private var open = false
            private var drawn = ""

            init {
                root.setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_OUTSIDE && open) {
                        open = false
                        draw()
                    }
                    false
                }
            }

            private var shownNow = false

            fun update(shown: Boolean, driving: Boolean, faded: Boolean) {
                root.faded = faded
                shownNow = shown
                besideDriving = driving
                draw()
            }

            private var besideDriving = false

            fun home() {
                open = false
                draw()
                goHome()
            }

            fun toggleRecents() {
                open = !open
                draw()
                refreshSoon()
            }

            private fun draw() {
                val native = nativeNav
                // Màn lái xe có nút riêng ở góc này, và khi nút gốc đã chạy thì chỉ còn danh sách ứng dụng cần hiện.
                val ownKeys = native == null && !besideDriving
                if (!shownNow || !open && !ownKeys) {
                    floater.detach()
                    return
                }
                val layer = layerService()
                val hides = AppRepository.settingsFlow.value.autoHideDexTaskbar
                // Thanh tác vụ luôn hiện thì chờ xem nút gốc có nối được vào desktop không rồi mới nằm lên chỗ đó.
                val settled = hides || navFirstAskedAt > 0 && SystemClock.uptimeMillis() - navFirstAskedAt > NAV_SETTLE_MS
                val bar = taskbar?.takeIf { layer != null && settled && (hides || it.nav.isNotEmpty()) }
                val left = px(4)
                // Cụm nút của Pixdesk phải che hết ba nút gốc, vì nút gốc gửi lệnh về điện thoại chứ không về desktop.
                val keysWidth = maxOf(px(144), (bar?.nav?.maxOfOrNull { it.right } ?: 0) + px(8) - left)
                val key = "$open $ownKeys $keysWidth ${if (open) latest.map { it.taskId } else ""}"
                if (key != drawn) {
                    drawn = key
                    fill(ownKeys, keysWidth)
                }
                val y = if (bar == null || !ownKeys) aboveTaskbar() else onTaskbar(bar)
                floater.show(layer, native?.left ?: left, y)
            }

            private fun fill(ownKeys: Boolean, keysWidth: Int) {
                root.removeAllViews()
                if (open) root.addView(list(), LinearLayout.LayoutParams(px(300), LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = px(8) })
                if (!ownKeys) return
                val row = LinearLayout(ui).apply {
                    orientation = LinearLayout.HORIZONTAL
                    background = plate(DOCK_H_DP / 2)
                }
                val each = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                row.addView(glyph(Symbol.RECENTS, "Ứng dụng đang mở") { toggleRecents() }, each)
                row.addView(glyph(Symbol.HOME, "Về desktop") { home() }, each)
                row.addView(glyph(Symbol.BACK, "Quay lại") { open = false; draw(); key(KeyEvent.KEYCODE_BACK) }, each)
                root.addView(row, LinearLayout.LayoutParams(keysWidth, px(DOCK_H_DP)))
            }

            private fun list() = LinearLayout(ui).apply {
                orientation = LinearLayout.VERTICAL
                background = plate(16)
                setPadding(px(6), px(6), px(6), px(6))
                val line = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(44))
                val shown = latest.take(MAX_LISTED)
                if (shown.isEmpty()) addView(label("Không có ứng dụng nào đang mở") { open = false; draw() }, line)
                shown.forEach { task ->
                    val row = LinearLayout(ui).apply { orientation = LinearLayout.HORIZONTAL }
                    row.addView(
                        label(nameOf(task)) { open = false; draw(); act(task, DesktopTaskAction.FOCUS) }.apply {
                            gravity = Gravity.CENTER_VERTICAL
                            maxLines = 1
                            setPadding(px(10), 0, px(6), 0)
                        },
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                    )
                    row.addView(
                        glyph(Symbol.CLOSE, "Đóng ${nameOf(task)}") { act(task, DesktopTaskAction.CLOSE) },
                        LinearLayout.LayoutParams(px(44), LinearLayout.LayoutParams.MATCH_PARENT)
                    )
                    addView(row, line)
                }
                if (shown.size > 1) addView(
                    label("Đóng tất cả") { open = false; draw(); command { DexbRemote.taskAction(DesktopTask.TOP, DesktopTaskAction.CLOSE_ALL) } },
                    line
                )
            }

            fun nameOf(task: DesktopTask): String = when (task.activity) {
                DexDrivingActivity::class.java.name -> "Lái xe"
                DexLilyActivity::class.java.name -> "Lily AI"
                RemoteControlActivity::class.java.name -> "Điều khiển TV"
                PixdeskLogActivity::class.java.name -> "Nhật ký"
                else -> names.getOrPut(task.packageName) {
                    runCatching {
                        val apps = context.packageManager
                        apps.getApplicationLabel(apps.getApplicationInfo(task.packageName, 0)).toString()
                    }.getOrDefault(task.packageName)
                }
            }

            private val names = HashMap<String, String>()

            fun detach() = floater.detach()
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

        private fun command(done: () -> Unit = {}, block: () -> String) {
            scope.launch {
                val message = try {
                    withContext(Dispatchers.IO) { block() }
                } finally {
                    done()
                }
                if (message.isNotBlank()) say(message)
                refreshSoon()
            }
        }

        fun close() {
            closed = true
            refreshSoon?.cancel()
            bars.values.forEach { it.detach() }
            bars.clear()
            dock.detach()
            nav.detach()
            runCatching { context.unregisterReceiver(navPresses) }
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

        /** Hàng nút báo khi chuột vào, ra khỏi cả hàng, kể cả lúc đang nằm trên một nút con. */
        private inner class HoverRow(private val onHover: (Boolean) -> Unit) : LinearLayout(ui) {
            override fun dispatchHoverEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> onHover(true)
                    MotionEvent.ACTION_HOVER_EXIT -> onHover(false)
                }
                super.dispatchHoverEvent(event)
                return true
            }
        }

        /** Cụm nút ở đáy màn; [faded] làm nó mờ đi tới khi chuột vào. */
        private inner class FadingColumn : LinearLayout(ui) {
            private var inside = false
            var faded = false
                set(value) {
                    field = value
                    fade()
                }

            init {
                orientation = VERTICAL
            }

            private fun fade() {
                alpha = if (faded && !inside) FADED else 1f
            }

            override fun dispatchHoverEvent(event: MotionEvent): Boolean {
                inside = event.actionMasked != MotionEvent.ACTION_HOVER_EXIT
                fade()
                return super.dispatchHoverEvent(event)
            }
        }

        /**
         * Thanh kéo của một cửa sổ: tên ứng dụng và ba nút tròn ở đầu phải. Bình thường chỉ còn một dải mỏng không nhìn thấy
         * sát mép trên để biết chuột tới gần, nên nút của chính ứng dụng ở dưới vẫn bấm được. Bấm đúp để phóng to, thu nhỏ.
         */
        private inner class BarView(fresh: Boolean) {
            private val root = HoverRow(::hover).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            private val floater = Floater(root, Gravity.TOP)
            /** Khung cửa sổ sẽ nằm vào khi thả chuột, đi theo thanh lúc kéo. */
            private val frame = Floater(
                View(ui).apply {
                    background = GradientDrawable().apply {
                        setColor(FRAME_FILL)
                        setStroke(px(2), ACCENT)
                    }
                },
                Gravity.TOP, touchable = false
            )
            /**
             * Gỡ thanh khi chuột còn nằm trên đó thì Android gửi thêm tín hiệu "chuột rời đi"; không chặn thì thanh tự gắn lại
             * và nằm mãi trên desktop dù cửa sổ đã đóng.
             */
            private var gone = false
            private var layer: FlipControlAccessibilityService? = null
            private var bar: DexWindowBarLayout.Bar? = null
            private var shown = fresh
            private var hiding: Job? = null
            private var drawn = ""

            init {
                // Cửa sổ vừa mở thì cho thấy nút một lúc để biết chúng ở đâu.
                if (fresh) hideAfter(FIRST_SHOW_MS)
            }

            fun show(next: DexWindowBarLayout.Bar, service: FlipControlAccessibilityService?) {
                bar = next
                layer = service
                draw()
            }

            private fun hover(inside: Boolean) {
                if (gone) return
                if (inside) reveal() else hideAfter(HIDE_MS)
            }

            private fun reveal() {
                hiding?.cancel()
                if (shown) return
                shown = true
                draw()
            }

            private fun hideAfter(delayMs: Long) {
                hiding?.cancel()
                if (gone) return
                hiding = scope.launch {
                    delay(delayMs)
                    while (dragging) delay(HIDE_MS)
                    shown = false
                    draw()
                }
            }

            private fun draw() {
                if (gone) return
                val now = bar ?: return
                val key = "$shown ${now.maximized} ${now.task.activity}"
                if (key != drawn) {
                    drawn = key
                    fill(now)
                }
                val height = if (shown) now.box.height else px(SENSOR_H_DP)
                if (!dragging) floater.show(layer, now.box.left, now.box.top, now.box.width, height)
            }

            private fun fill(now: DexWindowBarLayout.Bar) {
                root.removeAllViews()
                if (!shown) {
                    root.background = null
                    // Bàn di trên điện thoại và màn cảm ứng không rê được: chạm vào mép cũng hiện nút.
                    root.setOnClickListener {
                        reveal()
                        hideAfter(FIRST_SHOW_MS)
                    }
                    return
                }
                root.setOnClickListener(null)
                root.isClickable = false
                root.background = plate(8)
                root.addView(
                    label(nav.nameOf(now.task)) { onTitleClick() }.apply {
                        gravity = Gravity.CENTER_VERTICAL
                        maxLines = 1
                        background = null
                        setPadding(px(12), 0, px(6), 0)
                        setOnTouchListener(::drag)
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                )
                val dots = listOf(
                    if (now.maximized) {
                        dot(Symbol.RESTORE, GREEN, "Thu nhỏ thành cửa sổ") { act(task(), DesktopTaskAction.WINDOW) }
                    } else {
                        dot(Symbol.MAXIMIZE, GREEN, "Phóng to") { act(task(), DesktopTaskAction.MAXIMIZE) }
                    },
                    dot(Symbol.MINIMIZE, YELLOW, "Hạ xuống") { act(task(), DesktopTaskAction.MINIMIZE) },
                    dot(Symbol.CLOSE, RED, "Đóng ứng dụng") { act(task(), DesktopTaskAction.CLOSE) }
                )
                dots.forEach { root.addView(it, LinearLayout.LayoutParams(px(BUTTON_W_DP), LinearLayout.LayoutParams.MATCH_PARENT)) }
            }

            private var titleClickedAt = 0L

            private fun onTitleClick() {
                val time = SystemClock.uptimeMillis()
                if (time - titleClickedAt > DOUBLE_CLICK_MS) {
                    titleClickedAt = time
                    act(task(), DesktopTaskAction.FOCUS)
                    return
                }
                titleClickedAt = 0L
                act(task(), if (bar?.maximized == true) DesktopTaskAction.WINDOW else DesktopTaskAction.MAXIMIZE)
            }

            /** Bấm là chạy nút, giữ rồi kéo là dời cửa sổ. */
            private fun dot(symbol: Symbol, color: Int, label: String, onClick: () -> Unit) = GlyphView(ui, symbol, color).apply {
                contentDescription = label
                tooltipText = label
                isClickable = true
                setOnClickListener { onClick() }
                setOnTouchListener(::drag)
            }

            private fun task(): DesktopTask = bar!!.task

            private var grabX = 0f
            private var grabY = 0f
            private var moved = false
            private var grabs = 0

            private fun drag(view: View, event: MotionEvent): Boolean {
                if (gone) return false
                val now = bar ?: return false
                val dx = (event.rawX - grabX).roundToInt()
                val dy = (event.rawY - grabY).roundToInt()
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        hiding?.cancel()
                        grabs++
                        frame.detach()
                        grabX = event.rawX
                        grabY = event.rawY
                        moved = false
                        dragging = true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!moved && kotlin.math.abs(dx) + kotlin.math.abs(dy) < px(DRAG_SLOP_DP)) return true
                        moved = true
                        val target = targetOf(now, dx, dy)
                        val barH = px(BAR_H_DP)
                        floater.show(layer, target.left, target.top, target.width, barH)
                        frame.show(layer, target.left, target.top + barH, target.width, (target.height - barH).coerceAtLeast(1))
                    }
                    MotionEvent.ACTION_UP -> {
                        hideAfter(FIRST_SHOW_MS)
                        if (moved) {
                            drop(now, dx, dy)
                        } else {
                            dragging = false
                            view.performClick()
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        dragging = false
                        frame.detach()
                        hideAfter(HIDE_MS)
                        refreshSoon()
                    }
                }
                return true
            }

            private fun targetOf(now: DexWindowBarLayout.Bar, dx: Int, dy: Int) = DexWindowBarLayout.dragged(
                now.task.bounds, now.maximized, grabX.roundToInt(), dx, dy, metrics.widthPixels, metrics.heightPixels, px(80)
            )

            /** Thanh và khung ở nguyên chỗ thả tới khi cửa sổ tới nơi, để không nhảy về chỗ cũ rồi mới sang. */
            private fun drop(now: DexWindowBarLayout.Bar, dx: Int, dy: Int) {
                val target = targetOf(now, dx, dy)
                val grab = grabs
                command(done = {
                    if (grab == grabs) {
                        dragging = false
                        frame.detach()
                    }
                }) { DexbRemote.moveWindow(now.task.taskId, target) }
            }

            fun detach() {
                gone = true
                hiding?.cancel()
                frame.detach()
                floater.detach()
            }
        }

        /**
         * Nút Lily AI và Lái xe ở góc phải bên dưới. Nằm ngay trên thanh tác vụ khi đọc được chỗ trống ở đó,
         * nếu không thì nằm sát phía trên thanh để không che đồng hồ và biểu tượng của One UI.
         */
        private inner class DockView {
            private val root = FadingColumn().apply { gravity = Gravity.END }
            private val floater = Floater(root)
            private var open = false
            private var spot = Spot(null, 0, 0, labels = true)
            private var drawn = ""

            init {
                root.setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_OUTSIDE && open) setOpen(false)
                    false
                }
            }

            private var shownNow = false

            fun update(shown: Boolean, driving: Boolean, faded: Boolean) {
                root.faded = faded
                spot = findSpot()
                shownNow = shown && (!driving || spot.onBar)
                draw()
            }

            private fun findSpot(): Spot {
                val gap = px(8)
                val layer = layerService()
                val bar = taskbar
                if (bar != null && layer != null) for (labels in listOf(true, false)) {
                    val x = DexWindowBarLayout.freeSlot(bar.box, bar.occupied, px(dockWidth(labels)), gap) ?: continue
                    // Thanh đang ẩn thì chỗ đó thuộc về ứng dụng, không coi là nằm trên thanh.
                    return Spot(layer, x, onTaskbar(bar), labels, onBar = !AppRepository.settingsFlow.value.autoHideDexTaskbar)
                }
                return Spot(layer, metrics.widthPixels - px(dockWidth(true)) - gap, aboveTaskbar(), labels = true)
            }

            private fun dockWidth(labels: Boolean) = if (labels) 252 else 132

            private fun setOpen(next: Boolean) {
                open = next
                draw()
            }

            private fun draw() {
                if (!shownNow) {
                    floater.detach()
                    return
                }
                val key = "$open ${spot.labels}"
                if (key != drawn) {
                    drawn = key
                    fill()
                }
                // Bảng chọn rộng hơn nút thu gọn nên phải lùi vào để không tràn khỏi mép phải.
                val x = if (open) spot.x.coerceAtMost(metrics.widthPixels - px(dockWidth(true)) - px(8)).coerceAtLeast(0) else spot.x
                floater.show(spot.service, x, spot.bottom)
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
                    panel.addView(row("Đổi hình nền desktop") { launch(DexWallpaperActivity::class.java, fullscreen = false) }, wide())
                    panel.addView(row("Nhật ký Pixdesk") { launch(PixdeskLogActivity::class.java, fullscreen = false) }, wide())
                    val split = LinearLayout(ui).apply { orientation = LinearLayout.HORIZONTAL }
                    split.addView(TextView(ui).apply { text = "Chia"; setTextColor(INK); textSize = 14f; gravity = Gravity.CENTER_VERTICAL; setPadding(px(10), 0, 0, 0) }, cell())
                    (2..DesktopTiling.MAX_WINDOWS).forEach { count ->
                        split.addView(label("$count") { setOpen(false); arrange(count) }.apply { contentDescription = "Chia $count màn hình" }, cell())
                    }
                    split.addView(label("Thôi") { setOpen(false); arrange(0) }, cell())
                    panel.addView(split, wide())
                    val look = LinearLayout(ui).apply { orientation = LinearLayout.HORIZONTAL }
                    for ((name, action) in listOf(
                        "Điện thoại" to DesktopTaskAction.PHONE_LOOK, "Rộng" to DesktopTaskAction.TV_LOOK, "Mở lại" to DesktopTaskAction.RESTART
                    )) look.addView(
                        label(name) { setOpen(false); command { DexbRemote.taskAction(DesktopTask.TOP, action) } }
                            .apply { contentDescription = "$name: ứng dụng trên cùng" },
                        cell()
                    )
                    panel.addView(look, wide())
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

            fun detach() = floater.detach()
        }
    }

    /** Chỗ đặt nút: [onBar] là nằm trên thanh tác vụ; [bottom] tính từ đáy màn hình. */
    private class Spot(val service: FlipControlAccessibilityService?, val x: Int, val bottom: Int, val labels: Boolean, val onBar: Boolean = false)

    private enum class Symbol { CLOSE, MAXIMIZE, RESTORE, MINIMIZE, LILY, CAR, MORE, RECENTS, HOME, BACK }

    /** Biểu tượng vẽ bằng nét, để không phải đổi tài nguyên theo mật độ của từng màn rời. */
    private class GlyphView(context: Context, private val symbol: Symbol, private val dot: Int? = null) : View(context) {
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
            val r = (if (dot != null) 3f else 6f) * unit
            if (dot != null) {
                paint.style = Paint.Style.FILL
                paint.color = dot
                canvas.drawCircle(0f, 0f, 9f * unit, paint)
                paint.style = Paint.Style.STROKE
                paint.color = DOT_INK
                paint.strokeWidth = 1.5f * unit
            }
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
                Symbol.RECENTS -> for (x in -1..1) canvas.drawLine(x * r * 0.9f, -r, x * r * 0.9f, r, paint)
                Symbol.HOME -> canvas.drawRoundRect(-r, -r, r, r, unit * 4, unit * 4, paint)
                Symbol.BACK -> {
                    canvas.drawLine(r * 0.5f, -r, -r * 0.5f, 0f, paint)
                    canvas.drawLine(-r * 0.5f, 0f, r * 0.5f, r, paint)
                }
                Symbol.MORE -> for (x in -1..1) canvas.drawCircle(x * r * 0.9f, 0f, unit * 0.9f, paint)
            }
        }
    }

    private companion object {
        const val TAG = "PixdeskDexControls"
        const val POLL_MS = 700L
        const val CALM_POLL_MS = 1_500L
        const val CALM_POLLS = 8
        const val ASLEEP_POLL_MS = 5_000L
        const val MAX_LISTED = 8
        const val RETRY_MS = 3_000L
        const val NAV_SEARCH_MS = 1_500L
        const val NAV_SETTLE_MS = 12_000L
        /** Cửa sổ mới mở hiện nút chừng này rồi ẩn; chuột rời đi thì ẩn nhanh hơn. */
        const val FIRST_SHOW_MS = 3_000L
        const val HIDE_MS = 600L
        const val FADED = 0.35f
        const val BUTTON_W_DP = 36
        const val BAR_H_DP = DEX_BAR_DP
        const val SENSOR_H_DP = 10
        const val DOUBLE_CLICK_MS = 400L
        const val DRAG_SLOP_DP = 6
        const val DOCK_H_DP = 44
        const val DOCK_CHECK_MS = 5_000L
        val FRAME_FILL = 0x332F6BFF
        val ACCENT = 0xFF2F6BFF.toInt()
        val PLATE = 0xF0252528.toInt()
        val INK = 0xFFF2F2F4.toInt()
        val GREEN = 0xFF28C840.toInt()
        val YELLOW = 0xFFFEBC2E.toInt()
        val RED = 0xFFFF5F57.toInt()
        val DOT_INK = 0xB3000000.toInt()
    }
}
