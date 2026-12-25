package com.flipafk.hub.dexb

import android.app.Presentation
import android.os.Bundle
import android.view.Display
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager

/**
 * Cửa sổ `Presentation` toàn màn hình chứa `SurfaceView` truyền Surface sang Trusted `VirtualDisplay` (`0x20541`)
 * cho các đầu ra HDMI / Smart View báo `canHostTasks false` trên Samsung Galaxy Z Flip 5 —
 * sao chép nguyên bản `HdmiPresentation.java` trong DexB Cá Nhân 1.6!
 */
class DexbHdmiPresentation(
    private val engine: DexbEngineManager,
    display: Display,
    private val controller: IDexbDesktop
) : Presentation(engine.appContext, display, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen),
    SurfaceHolder.Callback {

    val output: Int = display.displayId
    private val waiting = ArrayList<(String) -> Unit>()
    private var ready: Boolean = false
    private var closed: Boolean = false
    private var revision: Int = 0

    init {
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
            holder.addCallback(this@DexbHdmiPresentation)
        }
        setContentView(surfaceView)
    }

    fun whenReady(callback: (String) -> Unit) {
        if (ready) {
            callback("Đã mở desktop One UI.")
        } else {
            waiting.add(callback)
        }
    }

    private fun notifyWaiting(result: String) {
        val snapshot = ArrayList(waiting)
        waiting.clear()
        for (cb in snapshot) {
            cb(result)
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (closed || width <= 0 || height <= 0) return
        val rev = ++revision
        val surface = holder.surface
        val dpi = context.resources.displayMetrics.densityDpi

        engine.worker.execute {
            val outcome = try {
                controller.present(output, surface, width, height, dpi)
            } catch (e: Exception) {
                "Lỗi xuất hình: ${e.message}"
            }
            engine.mainHandler.post {
                if (closed || rev != revision) return@post
                ready = !outcome.startsWith("Lỗi")
                notifyWaiting(outcome)
                if (!ready) {
                    dismiss()
                }
            }
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (!closed) {
            dismiss()
        }
    }

    fun shut() {
        if (closed) return
        closed = true
        if (engine.presentation === this) {
            engine.presentation = null
        }
        engine.worker.execute {
            try {
                controller.closePresentation(output)
            } catch (_: Exception) {
            }
        }
        notifyWaiting("Màn hình ngoài đã ngắt.")
        engine.changed()
    }
}
