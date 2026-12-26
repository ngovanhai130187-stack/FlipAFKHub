package com.flipafk.hub.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.IBinder
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.Supplier

/**
 * Bật/tắt Điểm truy cập di động bằng TetheringManager của Android, giữ nguyên tên và mật khẩu người dùng đã đặt.
 *
 * Không dùng lệnh shell: `cmd statusbar click-tile` chỉ nhận ô của ứng dụng (dạng gói/lớp) và im lặng bỏ qua ô hệ thống,
 * còn `cmd wifi start-softap` chỉ dành cho root và sẽ đổi tên mạng.
 *
 * [callerPackage] phải thuộc UID đang chạy, nếu không Android từ chối. UID 2000 có sẵn quyền TETHER_PRIVILEGED;
 * chạy trong chính ứng dụng thì cần quyền "Sửa đổi cài đặt hệ thống" và chỉ được trên một số bản Android.
 */
@SuppressLint("PrivateApi", "SoonBlockedPrivateApi")
class HotspotTethering(
    context: Context,
    private val callerPackage: String,
    private val setWifiEnabled: ((Boolean) -> Unit)? = null
) {
    private val caller = object : ContextWrapper(context) {
        override fun getOpPackageName(): String = callerPackage
        override fun getPackageName(): String = callerPackage
        override fun getAttributionTag(): String? = null
    }
    private val wifi = context.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val managerClass by lazy { Class.forName("android.net.TetheringManager") }
    private val manager: Any by lazy {
        val getService = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
        managerClass.getConstructor(Context::class.java, Supplier::class.java)
            .newInstance(caller, Supplier { getService.invoke(null, "tethering") as IBinder? })
    }

    /** Wi-Fi do lớp này tắt để nhường sóng cho điểm truy cập; bật lại khi tắt điểm truy cập. */
    private var wifiPaused = false

    /** Chờ tới khi xong. Trả về null khi điểm truy cập đã thật sự đổi trạng thái, ngược lại là lý do. */
    @Synchronized
    fun set(enabled: Boolean): String? = try {
        if (enabled) start() else stop()
    } catch (e: Exception) {
        val cause = (e as? InvocationTargetException)?.targetException ?: e
        "${cause.javaClass.simpleName}: ${cause.message.orEmpty()}"
    }

    private fun start(): String? {
        if (apState() == AP_ENABLED) return null
        val first = startOnce()
        if (first == NO_ERROR) return null
        val pauseWifi = setWifiEnabled
        @Suppress("DEPRECATION")
        if (pauseWifi == null || !wifi.isWifiEnabled || !mayNeedWifiOff(first)) return describe(first)

        // Một số cấu hình One UI không phát được trong lúc đang nối Wi-Fi; bảng của Samsung khi đó cũng tắt Wi-Fi.
        stopTethering()
        pauseWifi(false)
        @Suppress("DEPRECATION")
        waitUntil(4_000L) { !wifi.isWifiEnabled }
        val second = startOnce()
        if (second == NO_ERROR) {
            wifiPaused = true
            return null
        }
        pauseWifi(true)
        return describe(second)
    }

    private fun stop(): String? {
        stopTethering()
        val stopped = waitUntil(5_000L) { apState().let { it == AP_DISABLED || it == AP_FAILED } }
        if (stopped && wifiPaused) {
            wifiPaused = false
            setWifiEnabled?.invoke(true)
        }
        return if (stopped) null else "Điểm truy cập chưa chịu tắt."
    }

    private fun startOnce(): Int {
        val builderClass = Class.forName("android.net.TetheringManager\$TetheringRequest\$Builder")
        val requestClass = Class.forName("android.net.TetheringManager\$TetheringRequest")
        val callbackClass = Class.forName("android.net.TetheringManager\$StartTetheringCallback")
        val builder = builderClass.getConstructor(Int::class.javaPrimitiveType).newInstance(TETHERING_WIFI)
        builderClass.getMethod("setShouldShowEntitlementUi", Boolean::class.javaPrimitiveType).invoke(builder, false)
        val request = builderClass.getMethod("build").invoke(builder)

        val result = AtomicInteger(NO_ANSWER)
        val answered = CountDownLatch(1)
        val callback = Proxy.newProxyInstance(callbackClass.classLoader, arrayOf(callbackClass)) { self, method, args ->
            when (method.name) {
                "onTetheringStarted" -> { result.set(NO_ERROR); answered.countDown(); null }
                "onTetheringFailed" -> { result.set(args[0] as Int); answered.countDown(); null }
                "hashCode" -> System.identityHashCode(self)
                "equals" -> self === args[0]
                "toString" -> "HotspotCallback"
                else -> null
            }
        }
        managerClass.getMethod("startTethering", requestClass, Executor::class.java, callbackClass)
            .invoke(manager, request, Executor { it.run() }, callback)
        answered.await(6L, TimeUnit.SECONDS)
        val code = result.get()
        if (code != NO_ERROR && code != NO_ANSWER) return code
        // Android báo "đã nhận" trước khi sóng lên, nên chỉ tin trạng thái thật.
        // AP_FAILED có thể còn sót từ lần trước, nên chỉ là lỗi mới khi đã thấy trạng thái khác.
        var moved = false
        waitUntil(6_000L) {
            val state = apState()
            if (state != AP_FAILED) moved = true
            state == AP_ENABLED || (moved && state == AP_FAILED)
        }
        return if (apState() == AP_ENABLED) NO_ERROR else NO_ANSWER
    }

    private fun stopTethering() {
        managerClass.getMethod("stopTethering", Int::class.javaPrimitiveType).invoke(manager, TETHERING_WIFI)
    }

    private fun apState(): Int =
        runCatching { WifiManager::class.java.getMethod("getWifiApState").invoke(wifi) as Int }.getOrNull()
            ?: broadcastState(caller) ?: AP_FAILED

    private fun waitUntil(timeoutMs: Long, done: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (!done()) {
            if (System.nanoTime() > deadline) return false
            Thread.sleep(120L)
        }
        return true
    }

    companion object {
        const val AP_DISABLED = 11
        const val AP_ENABLING = 12
        const val AP_ENABLED = 13
        private const val AP_FAILED = 14
        private const val TETHERING_WIFI = 0
        internal const val NO_ERROR = 0
        internal const val NO_ANSWER = -1

        /** Trạng thái điểm truy cập lần cuối hệ thống thông báo, không cần API ẩn. null khi máy chưa từng thông báo. */
        fun broadcastState(context: Context): Int? = runCatching {
            context.registerReceiver(null, IntentFilter("android.net.wifi.WIFI_AP_STATE_CHANGED"))
                ?.getIntExtra("wifi_state", -1)
                ?.takeIf { it in 10..AP_FAILED }
        }.getOrNull()

        /** Lỗi về quyền hoặc nhà mạng thì tắt Wi-Fi cũng vô ích. */
        internal fun mayNeedWifiOff(code: Int): Boolean = code !in setOf(3, 11, 13, 14, 15)

        internal fun describe(code: Int): String = when (code) {
            3 -> "Máy không hỗ trợ điểm truy cập lúc này."
            11, 13 -> "Nhà mạng chưa cho phép chia sẻ mạng."
            14, 15 -> "Android chưa cấp quyền bật điểm truy cập."
            NO_ANSWER -> "Sóng điểm truy cập không lên."
            else -> "Android báo lỗi $code khi bật điểm truy cập."
        }
    }
}
