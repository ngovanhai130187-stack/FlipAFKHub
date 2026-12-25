package com.flipafk.hub.dexb

import android.content.Context
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Quản lý vòng đời kết nối giữa ứng dụng Pixdesk và bộ điều khiển ADB cục bộ (`DexbWirelessController`)
 * — sao chép nguyên bản `WirelessLink.java` trong DexB Cá Nhân 1.6.
 */
class DexbWirelessLink(private val engine: DexbEngineManager) {

    private val io = Executors.newSingleThreadExecutor()
    private var controller: IBinder? = null
    private var pending: String? = null
    private var deadline: Long = 0L
    private var retryAfter: Long = 0L
    private var generation: Int = 0

    private fun prefs() = engine.appContext.getSharedPreferences(
        DexbLocalAdb.PREFS_WIRELESS,
        Context.MODE_PRIVATE
    )

    fun isPaired(): Boolean = prefs().getBoolean(DexbLocalAdb.KEY_PAIRED, false)

    fun selected(): Boolean {
        val p = prefs()
        // Mặc định ưu tiên ADB không dây tích hợp (không yêu cầu cài Shizuku) nếu người dùng chưa chuyển thủ công sang Shizuku
        if (!p.contains(DexbLocalAdb.KEY_PREFERRED)) {
            return true
        }
        return p.getBoolean(DexbLocalAdb.KEY_PREFERRED, true)
    }

    fun select() {
        prefs().edit().putBoolean(DexbLocalAdb.KEY_PREFERRED, true).apply()
        retryAfter = 0L
    }

    fun retry() {
        retryAfter = 0L
        engine.connect()
    }

    fun useShizuku() {
        prefs().edit().putBoolean(DexbLocalAdb.KEY_PREFERRED, false).apply()
        cancel()
        engine.connect()
    }

    @Synchronized
    fun connect() {
        if (engine.binding || engine.service != null) return
        if (!isPaired()) return
        if (SystemClock.elapsedRealtime() < retryAfter) return

        engine.binding = true
        val gen = ++generation
        val token = UUID.randomUUID().toString().replace("-", "")
        pending = token
        deadline = SystemClock.elapsedRealtime() + 30_000L
        engine.status = "Đang kết nối Gỡ lỗi không dây trên điện thoại…"

        engine.mainHandler.postDelayed({
            fail(gen, "Chưa nhận được bộ điều khiển. Kiểm tra Gỡ lỗi không dây và cổng kết nối.")
        }, 30_000L)

        io.execute {
            try {
                val port = DexbLocalAdb.connectionPort(engine.appContext)
                DexbLocalAdb().startDesktop(engine.appContext, port, token)
            } catch (e: Exception) {
                Log.w(TAG, "Local ADB connection failed", e)
                engine.mainHandler.post {
                    fail(gen, "Lỗi kết nối ADB: ${e.localizedMessage ?: e.javaClass.simpleName}")
                }
            }
        }
    }

    @Synchronized
    fun accept(token: String?, binder: IBinder?): Boolean {
        if (binder == null || pending == null || pending != token) return false
        if (SystemClock.elapsedRealtime() > deadline) return false

        pending = null
        val gen = generation
        engine.mainHandler.post {
            onBinderArrived(gen, binder)
        }
        return true
    }

    private fun onBinderArrived(gen: Int, binder: IBinder) {
        if (gen != generation || !selected() || engine.exiting) {
            engine.worker.execute {
                runCatching { IDexbDesktop.Stub.asInterface(binder)?.destroy() }
            }
            return
        }
        try {
            binder.linkToDeath({
                engine.mainHandler.post {
                    if (controller !== binder) return@post
                    controller = null
                    engine.service = null
                    engine.binding = false
                    engine.endSession(false)
                    engine.status = "Phiên ADB đã đóng. Vào Gỡ lỗi không dây và chọn Kết nối lại."
                    engine.changed()
                }
            }, 0)
            controller = binder
            engine.connected(binder)
        } catch (_: Exception) {
            controller = null
            fail(gen, "Bộ điều khiển ADB đã ngắt.")
        }
    }

    @Synchronized
    private fun fail(gen: Int, message: String) {
        if (gen != generation || !engine.binding || controller != null) return
        pending = null
        engine.binding = false
        retryAfter = SystemClock.elapsedRealtime() + 15_000L
        engine.status = message
        engine.changed()
    }

    @Synchronized
    fun cancel() {
        generation++
        pending = null
        val old = controller
        controller = null
        if (old != null) {
            engine.service = null
            engine.worker.execute {
                runCatching { IDexbDesktop.Stub.asInterface(old)?.destroy() }
            }
        }
        engine.binding = false
    }

    companion object {
        private const val TAG = "PixdeskDexbWireless"
    }
}
