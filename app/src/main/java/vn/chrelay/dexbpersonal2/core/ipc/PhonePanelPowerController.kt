package vn.chrelay.dexbpersonal2.core.ipc

import android.annotation.SuppressLint
import android.hardware.display.DisplayManager
import android.os.Binder
import android.os.IBinder
import android.view.Display
import androidx.annotation.Keep
import java.lang.reflect.Method

/**
 * Tắt/bật lại tấm nền màn hình tích hợp của điện thoại (màn trong + màn phụ gập Z Flip 5)
 * thông qua `IDisplayManager.setDisplayStateOverrideWithDisplayId` CHỈ KHI có màn hình ngoài
 * (`TYPE_EXTERNAL = 2` hoặc `TYPE_WIFI = 3`) đang hoạt động thực sự.
 */
@Keep
class PhonePanelPowerController {
    private val heldTokens = LinkedHashMap<Int, IBinder>()
    private var displayService: Any? = null
    private var overrideMethod: Method? = null

    @SuppressLint("PrivateApi")
    @Throws(Exception::class)
    fun turnOff(displayManager: DisplayManager, externalDisplayId: Int, keepCover: Boolean = false) {
        val extDisplay = displayManager.getDisplay(externalDisplayId) ?: return
        val getType = Display::class.java.getMethod("getType")
        val extType = getType.invoke(extDisplay) as Int
        if (extType != 2 && extType != 3) throw IllegalStateException("Màn rời #$externalDisplayId không phải HDMI hoặc TV.")

        if (overrideMethod == null) {
            val smClass = Class.forName("android.os.ServiceManager")
            val binder = smClass.getMethod("getService", String::class.java).invoke(null, "display") as IBinder
            val idmClass = Class.forName("android.hardware.display.IDisplayManager")
            val stubClass = Class.forName("${idmClass.name}\$Stub")
            displayService = stubClass.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            overrideMethod = idmClass.getMethod(
                "setDisplayStateOverrideWithDisplayId",
                IBinder::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            )
        }

        val allDisplays = displayManager.getDisplays("android.hardware.display.category.ALL_INCLUDING_DISABLED")
        for (disp in allDisplays) {
            val id = disp.displayId
            val type = getType.invoke(disp) as Int
            if (type == 1 && (!keepCover || id == Display.DEFAULT_DISPLAY) && !heldTokens.containsKey(id)) {
                val token = Binder()
                overrideMethod?.invoke(displayService, token, 1, id, 0) // Display.STATE_OFF = 1
                heldTokens[id] = token
            }
        }
        if (heldTokens.isEmpty()) {
            throw IllegalStateException("Không tìm thấy tấm nền màn hình điện thoại.")
        }
    }

    @Throws(Exception::class)
    fun release() {
        val iter = heldTokens.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            // Một màn trả lại lỗi không được giữ các màn còn lại ở trạng thái tắt.
            runCatching { overrideMethod?.invoke(displayService, entry.value, 0, entry.key, 0) } // STATE_UNKNOWN = 0
            iter.remove()
        }
    }
}
