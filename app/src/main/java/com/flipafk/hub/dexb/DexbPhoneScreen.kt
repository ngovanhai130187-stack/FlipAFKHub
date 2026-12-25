package com.flipafk.hub.dexb

import android.annotation.SuppressLint
import android.hardware.display.DisplayManager
import android.os.Binder
import android.os.IBinder
import android.view.Display
import java.lang.reflect.Method

/**
 * Tắt/bật lại tấm nền màn hình tích hợp của điện thoại khi đang dùng One UI Desktop trên màn hình ngoài
 * bằng API đặc quyền `IDisplayManager.setDisplayStateOverrideWithDisplayId` (y hệt DexB Cá Nhân 1.6).
 */
class DexbPhoneScreen {
    private val held = LinkedHashMap<Int, IBinder>()
    private var service: Any? = null
    private var overrideMethod: Method? = null

    @SuppressLint("PrivateApi")
    @Throws(Exception::class)
    fun turnOff(displayManager: DisplayManager, externalDisplayId: Int) {
        val extDisplay = displayManager.getDisplay(externalDisplayId) ?: return
        val getType = Display::class.java.getMethod("getType")
        val extType = (getType.invoke(extDisplay) as Int)
        // Chỉ cho phép tắt màn hình điện thoại khi đầu ra là TYPE_EXTERNAL (2) hoặc TYPE_WIFI (3)
        if (extType != 2 && extType != 3) return

        if (overrideMethod == null) {
            val smClass = Class.forName("android.os.ServiceManager")
            val getService = smClass.getMethod("getService", String::class.java)
            val binder = getService.invoke(null, "display") as IBinder
            val idmClass = Class.forName("android.hardware.display.IDisplayManager")
            val stubClass = Class.forName("${idmClass.name}\$Stub")
            val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
            service = asInterface.invoke(null, binder)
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
            val type = (getType.invoke(disp) as Int)
            // TYPE_INTERNAL == 1 (cả màn trong & màn phụ gập của Z Flip 5)
            if (type == 1 && !held.containsKey(id)) {
                val token = Binder()
                // state = 1 (Display.STATE_OFF), flags = 0
                overrideMethod?.invoke(service, token, 1, id, 0)
                held[id] = token
            }
        }

        if (held.isEmpty()) {
            throw IllegalStateException("Không tìm thấy màn hình tích hợp của điện thoại.")
        }
    }

    @Throws(Exception::class)
    fun release() {
        val iter = held.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            // state = 0 (STATE_UNKNOWN -> trả quyền quản lý màn hình về hệ thống)
            overrideMethod?.invoke(service, entry.value, 0, entry.key, 0)
            iter.remove()
        }
    }
}
