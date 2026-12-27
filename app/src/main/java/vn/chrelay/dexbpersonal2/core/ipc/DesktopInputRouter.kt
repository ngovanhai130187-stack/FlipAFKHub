package vn.chrelay.dexbpersonal2.core.ipc

import android.annotation.SuppressLint
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.InputDevice
import androidx.annotation.Keep
import java.lang.reflect.Method

/**
 * Định tuyến chuột ngoài (USB/Bluetooth) và bàn phím rời trực tiếp vào màn hình One UI Desktop
 * thông qua `InputManager.addUniqueIdAssociationByDescriptor`, đồng thời báo danh sách thiết bị
 * thực tế đã ánh xạ cho Module G (System Monitor).
 */
@Keep
@SuppressLint("PrivateApi")
class DesktopInputRouter(
    private val inputManager: InputManager,
    display: Display,
    private val onKeyboardPresenceChanged: (Boolean) -> Unit
) : InputManager.InputDeviceListener {

    private val assignedDescriptors = LinkedHashMap<String, String>()
    private val displayUniqueId: String
    private val addMethod: Method
    private val removeMethod: Method
    private var listening = false
    private var hadKeyboard = false

    init {
        val getUniqueId = Display::class.java.getMethod("getUniqueId")
        displayUniqueId = getUniqueId.invoke(display) as String
        addMethod = InputManager::class.java.getMethod(
            "addUniqueIdAssociationByDescriptor",
            String::class.java,
            String::class.java
        )
        removeMethod = InputManager::class.java.getMethod(
            "removeUniqueIdAssociationByDescriptor",
            String::class.java
        )
    }

    @Synchronized
    fun start() {
        inputManager.registerInputDeviceListener(this, Handler(Looper.getMainLooper()))
        listening = true
        refresh()
    }

    @Synchronized
    fun close() {
        if (listening) {
            runCatching { inputManager.unregisterInputDeviceListener(this) }
        }
        listening = false
        for (descriptor in ArrayList(assignedDescriptors.keys)) {
            release(descriptor)
        }
    }

    @Synchronized
    fun routedDeviceNames(): List<String> = assignedDescriptors.values.toList()

    /** Chuột đã đi thẳng vào desktop nên giao diện trên điện thoại không được giành lấy nó nữa. */
    @Synchronized
    fun routesMouse(): Boolean = assignedDescriptors.values.any { "Chuột" in it }

    override fun onInputDeviceAdded(deviceId: Int) = refresh()
    override fun onInputDeviceChanged(deviceId: Int) = refresh()
    override fun onInputDeviceRemoved(deviceId: Int) = refresh()

    @Synchronized
    private fun refresh() {
        if (!listening) return
        var hasAlphaKeyboard = false

        for (deviceId in inputManager.inputDeviceIds) {
            val device = inputManager.getInputDevice(deviceId) ?: continue
            if (!device.isExternal || device.isVirtual) continue
            val isMouse = device.supportsSource(InputDevice.SOURCE_MOUSE) || device.supportsSource(InputDevice.SOURCE_TOUCHPAD)
            val isAlphaKeyboard = device.supportsSource(InputDevice.SOURCE_KEYBOARD) &&
                device.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
            if (!isMouse && !isAlphaKeyboard) continue
            if (isAlphaKeyboard) hasAlphaKeyboard = true

            val descriptor = device.descriptor
            if (assignedDescriptors.containsKey(descriptor)) continue

            try {
                addMethod.invoke(inputManager, descriptor, displayUniqueId)
                val kind = when {
                    isMouse && isAlphaKeyboard -> "Chuột + Bàn phím"
                    isMouse -> "Chuột"
                    else -> "Bàn phím"
                }
                assignedDescriptors[descriptor] = "${device.name} ($kind)"
                Log.i(TAG, "Routed external input ${device.name} to One UI Desktop")
            } catch (e: Exception) {
                Log.w(TAG, "Failed to associate input $deviceId", e)
            }
        }

        if (hasAlphaKeyboard != hadKeyboard) {
            hadKeyboard = hasAlphaKeyboard
            onKeyboardPresenceChanged(hasAlphaKeyboard)
        }
        // Chuột Bluetooth ngủ rồi thức lại liên tục. Giữ nguyên liên kết tới hết phiên để nó về đúng desktop ngay,
        // thay vì gỡ rồi gắn lại làm con trỏ nhảy về điện thoại vài giây.
    }

    private fun release(descriptor: String) {
        try {
            removeMethod.invoke(inputManager, descriptor)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to release input routing", e)
        } finally {
            assignedDescriptors.remove(descriptor)
        }
    }

    companion object {
        private const val TAG = "Dexb2InputRouter"
    }
}
