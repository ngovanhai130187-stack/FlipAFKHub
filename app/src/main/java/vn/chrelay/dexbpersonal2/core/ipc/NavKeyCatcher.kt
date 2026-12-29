package vn.chrelay.dexbpersonal2.core.ipc

import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.app.UiAutomation
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import com.flipafk.hub.dexb.NavButton
import com.flipafk.hub.dexb.TaskbarReader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Làm ba nút Quay lại, Home, đa nhiệm có sẵn của One UI hoạt động trên desktop mà không cần bật Trợ năng.
 *
 * Nút của One UI luôn gửi lệnh về màn điện thoại. Lớp này đặt một cửa sổ trong suốt đúng lên từng nút, nên nhìn vẫn là
 * nút gốc nhưng bấm thì desktop nhận. Chạy trong tiến trình UID 2000 vì ứng dụng thường không vẽ được lên thanh tác vụ.
 * Máy nào không cho thì [cover] trả về `null` và nút gốc giữ nguyên cách chạy mặc định của One UI.
 */
@SuppressLint("PrivateApi", "SoonBlockedPrivateApi", "ClickableViewAccessibility")
class NavKeyCatcher(
    private val shellContext: Context,
    private val display: Display,
    private val log: (String) -> Unit,
    /** Bơm một lần rê chuột vào điểm cho trước, để biết cửa sổ nào đang nằm trên cùng ở đó. */
    private val probe: (x: Float, y: Float, enter: Boolean) -> Unit,
    private val onPress: (NavButton) -> Unit
) {
    private lateinit var handler: Handler
    private val ready = CountDownLatch(1)

    // Lỗi khi vẽ cửa sổ không được kéo cả bộ điều khiển DeX chết theo, nên luồng này tự bắt lỗi của mình.
    private val thread = Thread({
        Looper.prepare()
        handler = Handler(Looper.myLooper()!!)
        ready.countDown()
        try {
            Looper.loop()
        } catch (t: Throwable) {
            Log.w(TAG, "Navigation overlay stopped", t)
            log("Vùng bấm trên ba nút của One UI dừng: ${t.message}")
            broken = true
            active = null
            views.forEach { view -> runCatching { manager?.removeViewImmediate(view) } }
        }
    }, "pixdesk-nav").apply { isDaemon = true }

    @Volatile private var broken = false
    @Volatile private var closed = false
    @Volatile private var wanted = false
    /** Khung bao ba nút khi vùng bấm đang chạy và đã thử là nhận được chuột. */
    @Volatile private var active: PixelBox? = null
    @Volatile private var searching = false
    private var attempts = 0
    private var lastSearchMs = 0L
    private var found: Map<NavButton, PixelBox> = emptyMap()
    private var foundSize = 0 to 0
    /** Lớp cửa sổ đã thử là nhận được chuột: lần sau đặt lại ngay, không phải tìm nữa. */
    @Volatile private var provenType = 0
    private var manager: WindowManager? = null
    private val views = ArrayList<View>()

    init {
        thread.start()
        ready.await(2, TimeUnit.SECONDS)
    }

    /** Bật hoặc tắt vùng bấm; trả về khung của ba nút khi đang phủ được, ngược lại là `null`. Trả lời ngay, tìm nút ở luồng riêng. */
    @Synchronized
    fun cover(wanted: Boolean): PixelBox? {
        if (closed || broken || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        this.wanted = wanted
        if (!wanted) {
            if (active != null) {
                active = null
                handler.post(::removeViews)
            }
            return null
        }
        val metrics = metrics()
        val size = metrics.widthPixels to metrics.heightPixels
        if (size != foundSize) {
            foundSize = size
            found = emptyMap()
            attempts = 0
            lastSearchMs = 0L
            provenType = 0
            active = null
            handler.post(::removeViews)
        }
        active?.let { return it }
        if (searching) return null
        if (provenType != 0 && found.isNotEmpty()) {
            val type = provenType
            val box = around(found)
            active = box
            handler.post {
                if (active !== box) return@post
                runCatching { addViews(type) }.onFailure {
                    log("Không đặt lại được vùng bấm trên ba nút của One UI: ${it.message}")
                    removeViews()
                    provenType = 0
                    active = null
                }
            }
            return box
        }
        val now = SystemClock.uptimeMillis()
        if (found.isEmpty() && (attempts >= MAX_ATTEMPTS || lastSearchMs > 0 && now - lastSearchMs < SEARCH_GAP_MS)) return null
        searching = true
        lastSearchMs = now
        Thread({
            try {
                search(metrics)
            } catch (t: Throwable) {
                Log.w(TAG, "Cannot cover navigation buttons", t)
                log("Không đặt được vùng bấm trên ba nút của One UI: ${t.message ?: t.javaClass.simpleName}")
            } finally {
                searching = false
            }
        }, "pixdesk-nav-search").apply { isDaemon = true }.start()
        return null
    }

    @Synchronized
    fun close() {
        closed = true
        active = null
        handler.post {
            removeViews()
            Looper.myLooper()?.quitSafely()
        }
    }

    private fun search(metrics: DisplayMetrics) {
        if (found.isEmpty()) {
            attempts++
            found = readButtons(metrics)
            if (found.isEmpty()) {
                // Thanh tự ẩn vừa rút xuống trong lúc tìm: không tính là một lần hỏng.
                if (!wanted) {
                    attempts--
                    lastSearchMs = 0L
                    return
                }
                log("Chưa thấy ba nút điều hướng của One UI trên desktop (lần $attempts).")
                return
            }
        }
        for (type in WINDOW_TYPES) {
            if (closed || broken) return
            val added = onThread { addViews(type) }
            if (added.isSuccess && receivesPointer()) {
                synchronized(this) {
                    provenType = type
                    // Trong lúc đang thử, desktop có thể đã đóng hoặc chuyển sang toàn màn hình.
                    if (closed || !wanted) {
                        handler.post(::removeViews)
                        return
                    }
                    active = around(found)
                }
                log("Ba nút điều hướng của One UI đã nối vào desktop (lớp $type): ${found.keys}.")
                return
            }
            added.exceptionOrNull()?.let { log("Lớp $type không dùng được cho ba nút: ${it.message}") }
            onThread { removeViews() }
            if (!wanted) {
                lastSearchMs = 0L
                return
            }
        }
        attempts = MAX_ATTEMPTS
        found = emptyMap()
        log("One UI không cho đặt vùng bấm lên thanh tác vụ; ba nút giữ cách chạy mặc định.")
    }

    private fun around(boxes: Map<NavButton, PixelBox>) = PixelBox(
        boxes.values.minOf { it.left }, boxes.values.minOf { it.top }, boxes.values.maxOf { it.right }, boxes.values.maxOf { it.bottom }
    )

    private fun <T> onThread(block: () -> T): Result<T> {
        val done = CountDownLatch(1)
        var result: Result<T> = Result.failure(IllegalStateException("Quá thời gian chờ."))
        handler.post {
            result = runCatching(block)
            done.countDown()
        }
        done.await(2, TimeUnit.SECONDS)
        return result
    }

    @Volatile private var hovered = false

    private fun receivesPointer(): Boolean {
        val box = found.values.first()
        val x = (box.left + box.right) / 2f
        val y = (box.top + box.bottom) / 2f
        hovered = false
        repeat(3) {
            SystemClock.sleep(200L)
            probe(x, y, true)
            val until = SystemClock.uptimeMillis() + 300L
            while (!hovered && SystemClock.uptimeMillis() < until) SystemClock.sleep(20L)
            if (hovered) {
                probe(x, y, false)
                return true
            }
        }
        probe(x, y, false)
        return false
    }

    private fun addViews(type: Int) {
        removeViews()
        // Vẽ bằng phần mềm: bộ vẽ phần cứng cần tiến trình ứng dụng đầy đủ, mà lớp này trong suốt nên không cần tới.
        val context = object : ContextWrapper(shellContext.createDisplayContext(display)) {
            private val info = ApplicationInfo(super.getApplicationInfo()).apply {
                flags = flags and ApplicationInfo.FLAG_HARDWARE_ACCELERATED.inv()
            }

            override fun getApplicationInfo(): ApplicationInfo = info
        }
        val windows = context.getSystemService(WindowManager::class.java)
        manager = windows
        for ((button, box) in found) {
            val view = FrameLayout(context).apply {
                setOnHoverListener { _, _ ->
                    hovered = true
                    false
                }
                setOnTouchListener { v, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> v.setBackgroundColor(0x33FFFFFF)
                        MotionEvent.ACTION_UP -> {
                            v.background = null
                            val inside = event.x >= 0 && event.y >= 0 && event.x < v.width && event.y < v.height
                            if (inside) Thread({ onPress(button) }, "pixdesk-nav-press").start()
                        }
                        MotionEvent.ACTION_CANCEL -> v.background = null
                    }
                    true
                }
            }
            val lp = WindowManager.LayoutParams(
                box.width, box.height, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = box.left
                y = box.top
                title = "Pixdesk nav ${button.name}"
                packageName = shellContext.packageName
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fitInsetsTypes = 0
            }
            windows.addView(view, lp)
            views.add(view)
        }
    }

    private fun removeViews() {
        views.forEach { view -> runCatching { manager?.removeViewImmediate(view) } }
        views.clear()
    }

    /** Nối trong chốc lát như lệnh `uiautomator`, không tắt và không cần dịch vụ Trợ năng nào của người dùng. */
    private fun readButtons(metrics: DisplayMetrics): Map<NavButton, PixelBox> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyMap()
        val worker = HandlerThread("pixdesk-nav-read").apply { start() }
        val connection = Class.forName("android.app.UiAutomationConnection").getConstructor().newInstance()
        val automation = UiAutomation::class.java
            .getConstructor(Looper::class.java, Class.forName("android.app.IUiAutomationConnection"))
            .newInstance(worker.looper, connection)
        try {
            UiAutomation::class.java.getMethod("connect", Int::class.javaPrimitiveType)
                .invoke(automation, UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            repeat(6) {
                SystemClock.sleep(300L)
                val windows = automation.windowsOnAllDisplays.get(display.displayId).orEmpty()
                val nav = TaskbarReader.read(windows, metrics.widthPixels, metrics.heightPixels, metrics.density)?.nav.orEmpty()
                if (nav.isNotEmpty()) return nav
            }
            return emptyMap()
        } finally {
            runCatching { UiAutomation::class.java.getMethod("disconnect").invoke(automation) }
            worker.quitSafely()
        }
    }

    @Suppress("DEPRECATION")
    private fun metrics() = DisplayMetrics().also(display::getRealMetrics)

    private companion object {
        const val TAG = "PixdeskNavKeys"
        const val MAX_ATTEMPTS = 5
        const val SEARCH_GAP_MS = 15_000L

        /** SYSTEM_ERROR, DISPLAY_OVERLAY, MAGNIFICATION_OVERLAY: các lớp nằm trên thanh tác vụ mà vẫn nhận bấm. */
        val WINDOW_TYPES = intArrayOf(2010, 2026, 2027)
    }
}
