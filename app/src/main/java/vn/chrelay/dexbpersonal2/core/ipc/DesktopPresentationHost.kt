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
 * Cửa sổ `Presentation` nâng cấp giữ `SurfaceView` truyền vào Trusted `VirtualDisplay` (`0x20541`):
 * - Ưu tiên ngữ cảnh `Activity` đang hiển thị (tránh lỗi token trên One UI / Smart View).
 * - Dự phòng `TYPE_APPLICATION_OVERLAY` khi khởi chạy từ `DisplayMonitorService` / Quick Tile ở nền.
 * - Kèm bộ giám sát 10 giây (Surface Watchdog) để không bao giờ treo vô hạn ở trạng thái "Đang xử lý".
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
                "One UI không cấp được Surface trên màn hình #$outputDisplayId sau 10 giây (kiểm tra quyền Hiển thị trên ứng dụng khác hoặc mở màn hình ngoài)."
            )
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
        if (current is ShellPresentOutcome.VirtualActive) {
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
        val dpi = context.resources.displayMetrics.densityDpi.coerceAtLeast(120)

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
        notifyWaiters(ShellPresentOutcome.Error("Phiên màn hình ngoài #$outputDisplayId đã đóng."))
        onClosed(outputDisplayId)
    }

    companion object {
        fun showWithFallback(
            appContext: Context,
            foregroundActivity: Activity?,
            display: Display,
            controller: IDesktop,
            worker: ExecutorService,
            mainHandler: Handler,
            onClosed: (Int) -> Unit
        ): Result<DesktopPresentationHost> {
            val attempts = ArrayList<Pair<Context, Boolean>>()
            if (foregroundActivity != null && !foregroundActivity.isFinishing && !foregroundActivity.isDestroyed) {
                attempts.add(foregroundActivity to false)
            }
            val canOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(appContext)
            if (canOverlay) {
                attempts.add(appContext to true)
            }
            attempts.add(appContext to false)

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
