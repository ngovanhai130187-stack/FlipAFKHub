package vn.chrelay.dexbpersonal2.core.ipc

import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.dex.DexDisplayTuning
import com.flipafk.hub.dex.DisplayModeSpec
import java.util.concurrent.ExecutorService

/**
 * Cửa sổ `Presentation` toàn màn hình chứa `SurfaceView` truyền vào Trusted `VirtualDisplay` (`0x20541`):
 * - Dùng `appContext` như DexB 1.6 để không bị đóng khi gập/mở Z Flip 5 hoặc khi Activity bị hủy.
 * - Đăng ký `whenReady` TRƯỚC khi gọi `show()` (chống race-condition mất callback).
 * - Watchdog 10 giây chỉ tính thời gian chờ Surface. Khi Surface đã có, bộ điều khiển được thêm thời gian riêng
 *   vì việc dựng màn ảo và mở SecondaryLauncher có thể lâu hơn 10 giây.
 */
class DesktopPresentationHost(
    hostContext: Context,
    display: Display,
    private val controller: IDesktop,
    private val useOverlayWindowType: Boolean,
    private val worker: ExecutorService,
    private val mainHandler: Handler,
    private val onClosed: (DesktopPresentationHost) -> Unit
) : Presentation(hostContext, display, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen),
    SurfaceHolder.Callback {

    val outputDisplayId: Int = display.displayId
    private val pendingCallbacks = ArrayList<(ShellPresentOutcome) -> Unit>()
    private var lastOutcome: ShellPresentOutcome? = null
    private var closed: Boolean = false
    private var surfaceRevision: Int = 0
    private var surfaceWidth: Int = 0
    private var surfaceHeight: Int = 0
    private var requestedRefreshRate: Float = 0f

    val controllerBinder: IBinder = controller.asBinder()

    private val surfaceTimeoutRunnable = Runnable {
        if (!closed && lastOutcome == null) {
            val err = ShellPresentOutcome.Error(
                "Màn hình #$outputDisplayId không trả Surface sau 10 giây. Hãy cấp quyền Hiển thị trên ứng dụng khác và thử lại."
            )
            lastOutcome = err
            notifyWaiters(err)
            runCatching { dismiss() }
        }
    }

    private val controllerTimeoutRunnable = Runnable {
        if (!closed && lastOutcome == null) {
            val err = ShellPresentOutcome.Error(
                "Bộ điều khiển không dựng xong One UI Desktop trên màn hình #$outputDisplayId sau 60 giây. Hãy kết nối lại ADB rồi thử lại."
            )
            lastOutcome = err
            notifyWaiters(err)
            runCatching { dismiss() }
        }
    }

    init {
        if (useOverlayWindowType && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            }
        }
        setOnDismissListener { shut() }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // 4102 = SYSTEM_UI_FLAG_IMMERSIVE_STICKY | FULLSCREEN | HIDE_NAVIGATION
        window?.decorView?.systemUiVisibility = 4102
        requestHighRefreshIfEnabled()

        val surfaceView = SurfaceView(context).apply {
            setBackgroundColor(0)
            holder.addCallback(this@DesktopPresentationHost)
        }
        setContentView(surfaceView)
        mainHandler.postDelayed(surfaceTimeoutRunnable, SURFACE_TIMEOUT_MS)
    }

    /** Cài đặt "Ưu tiên tần số quét cao": chỉ là yêu cầu, Android và màn rời quyết định có áp dụng hay không. */
    private fun requestHighRefreshIfEnabled() {
        runCatching {
            if (!AppRepository(context.applicationContext ?: context).loadPixdeskSettings().boost120Hz) return
            val cur = display.mode
            val best = DexDisplayTuning.pickHighRefreshMode(
                modes = display.supportedModes.map {
                    DisplayModeSpec(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate)
                },
                current = DisplayModeSpec(cur.modeId, cur.physicalWidth, cur.physicalHeight, cur.refreshRate)
            ) ?: return
            window?.let { w -> w.attributes = w.attributes.apply { preferredDisplayModeId = best.modeId } }
            requestedRefreshRate = best.refreshRate
        }
    }

    /** Chờ tối đa 0,6 giây cho màn rời đổi tần số, vì VirtualDisplay lấy tần số tại lúc được tạo. */
    private fun awaitRefreshRateSwitch(target: Float) {
        if (target <= 0f) return
        val deadline = SystemClock.elapsedRealtime() + 600L
        while (SystemClock.elapsedRealtime() < deadline && display.refreshRate < target - 1f) {
            runCatching { Thread.sleep(50L) }
        }
    }

    private fun currentDesktopDpi(): Int {
        val settings = AppRepository.settingsFlow.value
        return DexDisplayTuning.resolveDesktopDpi(
            autoFit = settings.autoFitDesktopScreen,
            manualDpi = settings.desktopDpi,
            systemDpi = context.resources.displayMetrics.densityDpi,
            width = surfaceWidth,
            height = surfaceHeight
        )
    }

    /** Áp dụng ngay DPI mới cho desktop đang chạy. Gọi trên main thread. */
    fun reapplyDesktopScale() {
        val width = surfaceWidth
        val height = surfaceHeight
        if (closed || width <= 0 || height <= 0) return
        val dpi = currentDesktopDpi()
        worker.execute { runCatching { controller.setDisplayScale(outputDisplayId, width, height, dpi) } }
    }

    fun whenReady(callback: (ShellPresentOutcome) -> Unit) {
        val current = lastOutcome
        if (current != null) {
            callback(current)
        } else {
            pendingCallbacks.add(callback)
        }
    }

    private fun cancelTimeouts() {
        mainHandler.removeCallbacks(surfaceTimeoutRunnable)
        mainHandler.removeCallbacks(controllerTimeoutRunnable)
    }

    /** Hủy một lần thử `show()` thất bại để watchdog của nó không báo lỗi nhầm cho lần thử sau. */
    private fun abandon() {
        closed = true
        cancelTimeouts()
        pendingCallbacks.clear()
    }

    private fun notifyWaiters(outcome: ShellPresentOutcome) {
        cancelTimeouts()
        val snapshot = ArrayList(pendingCallbacks)
        pendingCallbacks.clear()
        for (cb in snapshot) {
            cb(outcome)
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (closed || width <= 0 || height <= 0) return
        val rev = ++surfaceRevision
        mainHandler.removeCallbacks(surfaceTimeoutRunnable)
        if (lastOutcome == null) {
            mainHandler.removeCallbacks(controllerTimeoutRunnable)
            mainHandler.postDelayed(controllerTimeoutRunnable, CONTROLLER_TIMEOUT_MS)
        }
        val surface = holder.surface
        surfaceWidth = width
        surfaceHeight = height
        val dpi = currentDesktopDpi()

        val targetRate = requestedRefreshRate
        worker.execute {
            awaitRefreshRateSwitch(targetRate)
            val raw = try {
                controller.present(outputDisplayId, surface, width, height, dpi)
            } catch (e: Exception) {
                "Lỗi xuất hình VirtualDisplay: ${e.message}"
            }
            val parsed = ShellDesktopProtocol.parsePresentResult(raw)
            mainHandler.post {
                if (closed || rev != surfaceRevision) return@post
                lastOutcome = parsed
                // Desktop đã lên: từ đây bộ điều khiển giữ máy thức và cho nghỉ khi không dùng.
                if (parsed is ShellPresentOutcome.VirtualActive) window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                notifyWaiters(parsed)
                if (parsed is ShellPresentOutcome.Error) {
                    runCatching { dismiss() }
                }
            }
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (!closed) {
            runCatching { dismiss() }
        }
    }

    fun shut() {
        if (closed) return
        closed = true
        cancelTimeouts()
        worker.execute {
            runCatching { controller.closePresentation(outputDisplayId) }
        }
        val err = ShellPresentOutcome.Error("Phiên màn hình ngoài #$outputDisplayId đã đóng.")
        if (lastOutcome == null) lastOutcome = err
        notifyWaiters(err)
        onClosed(this)
    }

    companion object {
        private const val SURFACE_TIMEOUT_MS = 10_000L
        private const val CONTROLLER_TIMEOUT_MS = 60_000L

        /**
         * Thứ tự thử mở Presentation:
         * 1. `appContext` Presentation thuần (cơ chế nguyên bản của DexB 1.6)
         * 2. `appContext` + `TYPE_APPLICATION_OVERLAY` (chỉ Android 11 trở xuống; từ Android 12 hệ thống luôn từ chối đổi loại cửa sổ)
         * 3. `foregroundActivity` (chỉ dự phòng cuối cùng)
         */
        fun showWithFallback(
            appContext: Context,
            foregroundActivity: Activity?,
            display: Display,
            controller: IDesktop,
            worker: ExecutorService,
            mainHandler: Handler,
            onReady: (ShellPresentOutcome) -> Unit,
            onClosed: (DesktopPresentationHost) -> Unit
        ): Result<DesktopPresentationHost> {
            val attempts = ArrayList<Pair<Context, Boolean>>()
            val canOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(appContext)
            attempts.add(appContext to false)
            if (canOverlay && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                attempts.add(appContext to true)
            }
            if (foregroundActivity != null && !foregroundActivity.isFinishing && !foregroundActivity.isDestroyed) {
                attempts.add(foregroundActivity to false)
            }

            var lastError: Throwable? = null
            for ((ctx, useOverlay) in attempts) {
                var pending: DesktopPresentationHost? = null
                val host = runCatching {
                    val created = DesktopPresentationHost(
                        hostContext = ctx,
                        display = display,
                        controller = controller,
                        useOverlayWindowType = useOverlay,
                        worker = worker,
                        mainHandler = mainHandler,
                        onClosed = onClosed
                    )
                    pending = created
                    // Đăng ký callback TRƯỚC show() để không bao giờ bỏ lỡ surfaceChanged!
                    created.whenReady(onReady)
                    created.show()
                    created
                }
                if (host.isSuccess) return host
                pending?.abandon()
                lastError = host.exceptionOrNull()
            }
            return Result.failure(
                lastError ?: IllegalStateException("Không thể hiển thị Presentation trên màn hình #${display.displayId}.")
            )
        }
    }
}
