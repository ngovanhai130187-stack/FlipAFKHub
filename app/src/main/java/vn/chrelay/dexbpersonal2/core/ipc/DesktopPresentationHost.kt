package vn.chrelay.dexbpersonal2.core.ipc

import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.provider.Settings
import android.view.Display
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import java.util.concurrent.ExecutorService

/**
 * Cửa sổ `Presentation` toàn màn hình chứa `SurfaceView` truyền vào Trusted `VirtualDisplay` (`0x20541`):
 * - Ưu tiên `appContext + TYPE_APPLICATION_OVERLAY` (khi đã cấp quyền Overlay) rồi tới `appContext` chuẩn DexB 1.6
 *   để KHÔNG BỊ ĐÓNG khi gập/mở Z Flip 5, chuyển app trên màn phụ hoặc tắt màn hình điện thoại!
 * - Đăng ký `whenReady` TRƯỚC khi gọi `show()` (chống race-condition mất callback).
 * - Có Surface Watchdog 10 giây tránh treo vô hạn ở trạng thái "Đang khởi chạy".
 */
class DesktopPresentationHost(
    hostContext: Context,
    display: Display,
    private val controller: IDesktop,
    private val useOverlayWindowType: Boolean,
    private val worker: ExecutorService,
    private val mainHandler: Handler,
    private val onClosed: (Int) -> Unit
) : Presentation(hostContext, display, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen),
    SurfaceHolder.Callback {

    val outputDisplayId: Int = display.displayId
    private val pendingCallbacks = ArrayList<(ShellPresentOutcome) -> Unit>()
    private var lastOutcome: ShellPresentOutcome? = null
    private var closed: Boolean = false
    private var surfaceRevision: Int = 0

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

        val surfaceView = SurfaceView(context).apply {
            setBackgroundColor(0)
            holder.addCallback(this@DesktopPresentationHost)
        }
        setContentView(surfaceView)
        mainHandler.postDelayed(surfaceTimeoutRunnable, 10_000L)
    }

    fun whenReady(callback: (ShellPresentOutcome) -> Unit) {
        val current = lastOutcome
        if (current != null) {
            callback(current)
        } else {
            pendingCallbacks.add(callback)
        }
    }

    private fun notifyWaiters(outcome: ShellPresentOutcome) {
        mainHandler.removeCallbacks(surfaceTimeoutRunnable)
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
        val surface = holder.surface
        val rawDpi = context.resources.displayMetrics.densityDpi
        val dpi = when {
            rawDpi in 120..360 -> rawDpi
            width >= 3200 || height >= 2000 -> 320
            width >= 2400 || height >= 1400 -> 240
            else -> 180
        }

        worker.execute {
            val raw = try {
                controller.present(outputDisplayId, surface, width, height, dpi)
            } catch (e: Exception) {
                "Lỗi xuất hình VirtualDisplay: ${e.message}"
            }
            val parsed = ShellDesktopProtocol.parsePresentResult(raw)
            mainHandler.post {
                if (closed || rev != surfaceRevision) return@post
                lastOutcome = parsed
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
        mainHandler.removeCallbacks(surfaceTimeoutRunnable)
        worker.execute {
            runCatching { controller.closePresentation(outputDisplayId) }
        }
        val err = ShellPresentOutcome.Error("Phiên màn hình ngoài #$outputDisplayId đã đóng.")
        if (lastOutcome == null) lastOutcome = err
        notifyWaiters(err)
        onClosed(outputDisplayId)
    }

    companion object {
        /**
         * Thứ tự ưu tiên chuẩn giúp Presentation sống bền vững trên Z Flip 5 kể cả khi gập màn hình ngoài:
         * 1. `appContext` + `TYPE_APPLICATION_OVERLAY` (nếu đã cấp quyền Overlay — sống độc lập với Activity/Cover!)
         * 2. `appContext` Presentation thuần (cơ chế nguyên bản của DexB 1.6)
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
            onClosed: (Int) -> Unit
        ): Result<DesktopPresentationHost> {
            val attempts = ArrayList<Pair<Context, Boolean>>()
            val canOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(appContext)
            if (canOverlay) {
                attempts.add(appContext to true)
            }
            attempts.add(appContext to false)
            if (foregroundActivity != null && !foregroundActivity.isFinishing && !foregroundActivity.isDestroyed) {
                attempts.add(foregroundActivity to false)
            }

            var lastError: Throwable? = null
            for ((ctx, useOverlay) in attempts) {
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
                    // Đăng ký callback TRƯỚC show() để không bao giờ bỏ lỡ surfaceChanged!
                    created.whenReady(onReady)
                    created.show()
                    created
                }
                if (host.isSuccess) return host
                lastError = host.exceptionOrNull()
            }
            return Result.failure(
                lastError ?: IllegalStateException("Không thể hiển thị Presentation trên màn hình #${display.displayId}.")
            )
        }
    }
}
