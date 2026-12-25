package com.flipafk.hub.dexb

import android.annotation.SuppressLint
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.InputDevice
import java.lang.reflect.Method

/**
 * Tự động định tuyến toàn bộ chuột (USB/Bluetooth) và bàn phím rời gắn ngoài trực tiếp
 * vào màn hình One UI Desktop (`addUniqueIdAssociationByDescriptor`), đồng thời nhả sạch
 * liên kết khi kết thúc phiên (y hệt DesktopInputs.java trong DexB Cá Nhân 1.6).
 */
@SuppressLint("PrivateApi")
class DexbDesktopInputs(
    private val inputManager: InputManager,
    display: Display,
    private val keyboardState: (Boolean) -> Unit
) : InputManager.InputDeviceListener {

    private val assigned = HashSet<String>()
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
            inputManager.unregisterInputDeviceListener(this)
        }
        listening = false
        for (descriptor in HashSet(assigned)) {
            release(descriptor)
        }
    }

    override fun onInputDeviceAdded(deviceId: Int) = refresh()
    override fun onInputDeviceChanged(deviceId: Int) = refresh()
    override fun onInputDeviceRemoved(deviceId: Int) = refresh()

    @Synchronized
    private fun refresh() {
        if (!listening) return
        val activeDescriptors = HashSet<String>()
        var hasAlphaKeyboard = false

        for (deviceId in inputManager.inputDeviceIds) {
            val device = inputManager.getInputDevice(deviceId) ?: continue
            if (!device.isExternal || device.isVirtual) continue
            val isMouse = device.supportsSource(InputDevice.SOURCE_MOUSE) // 8194
            val isAlphaKeyboard = device.supportsSource(InputDevice.SOURCE_KEYBOARD) && // 257
                device.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC // 2
            if (!isMouse && !isAlphaKeyboard) continue
            if (isAlphaKeyboard) hasAlphaKeyboard = true

            val descriptor = device.descriptor
            activeDescriptors.add(descriptor)
            if (assigned.contains(descriptor)) continue

            try {
                addMethod.invoke(inputManager, descriptor, displayUniqueId)
                assigned.add(descriptor)
                Log.i(TAG, "Associated external input $deviceId with One UI desktop")
            } catch (e: Exception) {
                Log.w(TAG, "Could not associate input $deviceId", e)
            }
        }

        if (hasAlphaKeyboard != hadKeyboard) {
            hadKeyboard = hasAlphaKeyboard
            keyboardState(hasAlphaKeyboard)
        }

        for (descriptor in HashSet(assigned)) {
            if (!activeDescriptors.contains(descriptor)) {
                release(descriptor)
            }
        }
    }

    private fun release(descriptor: String) {
        try {
            removeMethod.invoke(inputManager, descriptor)
            assigned.remove(descriptor)
        } catch (e: Exception) {
            Log.w(TAG, "Could not release desktop input", e)
        }
    }

    companion object {
        private const val TAG = "PixdeskDexbInputs"
    }
}
