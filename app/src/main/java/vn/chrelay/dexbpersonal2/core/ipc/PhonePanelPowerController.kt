package vn.chrelay.dexbpersonal2.core.ipc

import android.annotation.SuppressLint
import android.hardware.display.DisplayManager
import android.os.Binder
import android.os.IBinder
import android.view.Display
import androidx.annotation.Keep

/**
 * Tắt/bật lại tấm nền của điện thoại (màn trong và màn ngoài) trong lúc màn rời vẫn chạy. Máy vẫn thức nên không khóa.
 * Có hai đường: lệnh giữ trạng thái của Samsung, và lệnh nguồn màn hình có sẵn từ Android 15 khi đường đầu không ăn.
 */
@Keep
@SuppressLint("PrivateApi")
class PhonePanelPowerController {
    private val heldTokens = LinkedHashMap<Int, IBinder>()
    private val forced = LinkedHashSet<Int>()
    /** Màn ngoài đang làm bàn di chuột: chỉ tắt màn trong. */
    var keepCover = false

    private val managerType by lazy { Class.forName("android.hardware.display.IDisplayManager") }
    private val service: Any by lazy {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "display") as IBinder
        Class.forName("${managerType.name}\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
    }
    private val int = Int::class.javaPrimitiveType
    private val overrideMethod by lazy {
        runCatching { managerType.getMethod("setDisplayStateOverrideWithDisplayId", IBinder::class.java, int, int, int) }.getOrNull()
    }

    @Throws(Exception::class)
    fun turnOff(displayManager: DisplayManager, externalDisplayId: Int, keepCover: Boolean) {
        this.keepCover = keepCover
        val extDisplay = displayManager.getDisplay(externalDisplayId) ?: throw IllegalStateException("Màn rời #$externalDisplayId không còn.")
        val extType = typeOf(extDisplay)
        // Samsung ghi TV không dây là HDMI, Wi-Fi hoặc màn ảo tùy bản; chỉ cần chắc đó không phải màn của điện thoại.
        if (externalDisplayId == Display.DEFAULT_DISPLAY || extType == 1) {
            throw IllegalStateException("Màn #$externalDisplayId là màn của điện thoại, không phải màn rời.")
        }
        val panels = panels(displayManager)
        if (panels.isEmpty()) throw IllegalStateException("Không tìm thấy tấm nền màn hình điện thoại.")
        for (panel in panels) {
            val id = panel.displayId
            if (id in heldTokens) continue
            val token = Binder()
            val held = overrideMethod?.let { method -> runCatching { method.invoke(service, token, Display.STATE_OFF, id, 0) }.isSuccess } == true
            if (held) heldTokens[id] = token else forceOff(id)
        }
    }

    /** Màn nào vẫn còn sáng thì tắt bằng đường thứ hai. Trả về các màn còn sáng trước khi thử. */
    fun enforce(displayManager: DisplayManager): List<Int> =
        panels(displayManager).filter { it.state != Display.STATE_OFF }.map { it.displayId }.onEach(::forceOff)

    /** Mọi màn máy đang có, kể cả màn không tắt, để nhật ký cho biết còn màn nào sáng. */
    fun describe(displayManager: DisplayManager): String =
        displayManager.getDisplays(ALL_DISPLAYS).joinToString {
            "#${it.displayId}(loại ${typeOf(it)})=${if (it.state == Display.STATE_OFF) "tắt" else "sáng(${it.state})"}"
        } + if (keepCover) ", màn ngoài đang làm bàn di chuột" else ""

    private fun panels(displayManager: DisplayManager): List<Display> =
        displayManager.getDisplays(ALL_DISPLAYS)
            .filter { typeOf(it) == 1 && (!keepCover || it.displayId == Display.DEFAULT_DISPLAY) }

    private fun typeOf(display: Display): Int = Display::class.java.getMethod("getType").invoke(display) as Int

    private fun forceOff(id: Int) {
        // Ghi lại trước khi gửi, để lúc bật màn luôn trả lại kể cả khi lệnh báo lỗi nửa chừng.
        forced.add(id)
        runCatching { requestPower(id, on = false) }
    }

    /** Android 15 nhận bật/tắt, từ Android 16 nhận trạng thái màn hình (0 là trả về như hệ thống muốn). */
    private fun requestPower(id: Int, on: Boolean) {
        val byState = runCatching { managerType.getMethod("requestDisplayPower", int, int) }.getOrNull()
        if (byState != null) {
            byState.invoke(service, id, if (on) Display.STATE_UNKNOWN else Display.STATE_OFF)
            return
        }
        managerType.getMethod("requestDisplayPower", int, Boolean::class.javaPrimitiveType).invoke(service, id, on)
    }

    fun release() {
        // Một màn trả lại lỗi không được giữ các màn còn lại ở trạng thái tắt.
        for ((id, token) in heldTokens) runCatching { overrideMethod?.invoke(service, token, Display.STATE_UNKNOWN, id, 0) }
        heldTokens.clear()
        for (id in forced) runCatching { requestPower(id, on = true) }
        forced.clear()
    }

    private companion object {
        const val ALL_DISPLAYS = "android.hardware.display.category.ALL_INCLUDING_DISABLED"
    }
}
