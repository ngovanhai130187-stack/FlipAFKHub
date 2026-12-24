package com.flipafk.hub.dex

import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

data class ExternalPeripheralsState(
    val usbMouseNames: List<String> = emptyList(),
    val btMouseNames: List<String> = emptyList(),
    val usbKeyboardNames: List<String> = emptyList(),
    val btKeyboardNames: List<String> = emptyList()
) {
    val hasMouse: Boolean get() = usbMouseNames.isNotEmpty() || btMouseNames.isNotEmpty()
    val hasKeyboard: Boolean get() = usbKeyboardNames.isNotEmpty() || btKeyboardNames.isNotEmpty()
    val hasAnyExternalInput: Boolean get() = hasMouse || hasKeyboard
    val totalCount: Int get() = usbMouseNames.size + btMouseNames.size + usbKeyboardNames.size + btKeyboardNames.size

    fun shortSummaryVi(): String {
        val parts = mutableListOf<String>()
        if (usbMouseNames.isNotEmpty()) parts.add("Chuột USB")
        if (btMouseNames.isNotEmpty()) parts.add("Chuột BT")
        if (usbKeyboardNames.isNotEmpty()) parts.add("Phím USB")
        if (btKeyboardNames.isNotEmpty()) parts.add("Phím BT")
        return if (parts.isEmpty()) "Điều khiển DeX trên điện thoại" else parts.joinToString(" + ")
    }
}

/**
 * Bộ quản lý thiết bị ngoại vi theo sự kiện (0% polling -> 0% tốn pin / nóng máy):
 * - Tự động phát hiện tức thì khi người dùng cắm Chuột có dây / Bàn phím có dây qua USB-C Hub
 *   hoặc kết nối Chuột Bluetooth / Bàn phím Bluetooth trên Galaxy Z Flip 5!
 */
object DexPeripheralManager {

    private val _state = MutableStateFlow(ExternalPeripheralsState())
    val state: StateFlow<ExternalPeripheralsState> = _state.asStateFlow()

    private val started = AtomicBoolean(false)
    private var inputManager: InputManager? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val deviceListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = refreshDevices()
        override fun onInputDeviceRemoved(deviceId: Int) = refreshDevices()
        override fun onInputDeviceChanged(deviceId: Int) = refreshDevices()
    }

    fun start(context: Context) {
        val im = context.applicationContext.getSystemService(Context.INPUT_SERVICE) as? InputManager ?: return
        inputManager = im
        if (started.compareAndSet(false, true)) {
            runCatching { im.registerInputDeviceListener(deviceListener, mainHandler) }
        }
        refreshDevices()
    }

    fun stop() {
        if (started.compareAndSet(true, false)) {
            runCatching { inputManager?.unregisterInputDeviceListener(deviceListener) }
        }
        inputManager = null
    }

    fun refreshDevices() {
        val im = inputManager ?: return
        val usbMice = mutableListOf<String>()
        val btMice = mutableListOf<String>()
        val usbKeyboards = mutableListOf<String>()
        val btKeyboards = mutableListOf<String>()

        runCatching {
            val ids = im.inputDeviceIds
            for (id in ids) {
                val dev = im.getInputDevice(id) ?: continue
                if (!isExternalDevice(dev)) continue
                val name = dev.name?.trim().orEmpty().ifBlank { "Thiết bị #$id" }
                val lower = name.lowercase()
                // Loại bỏ các thiết bị ảo nội bộ của Android/Samsung (fingerprint, gpio, headset button)
                if (lower.contains("uinput") ||
                    lower.contains("virtual") ||
                    lower.contains("gpio") ||
                    lower.contains("fingerprint") ||
                    lower.contains("sec_touch") ||
                    lower.contains("headset") ||
                    lower.contains("earjack")
                ) {
                    continue
                }

                val sources = dev.sources
                val isMouse = (sources and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE ||
                    (sources and InputDevice.SOURCE_MOUSE_RELATIVE) == InputDevice.SOURCE_MOUSE_RELATIVE ||
                    (sources and InputDevice.SOURCE_TOUCHPAD) == InputDevice.SOURCE_TOUCHPAD
                val isFullKeyboard = (sources and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD &&
                    dev.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC

                val isBt = looksLikeBluetooth(dev, lower)

                if (isMouse) {
                    if (isBt) btMice.add(name) else usbMice.add(name)
                }
                if (isFullKeyboard) {
                    if (isBt) btKeyboards.add(name) else usbKeyboards.add(name)
                }
            }
        }

        _state.value = ExternalPeripheralsState(
            usbMouseNames = usbMice.distinct(),
            btMouseNames = btMice.distinct(),
            usbKeyboardNames = usbKeyboards.distinct(),
            btKeyboardNames = btKeyboards.distinct()
        )
    }

    private fun isExternalDevice(dev: InputDevice): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            dev.isExternal
        } else {
            dev.id > 0 && !dev.isVirtual
        }
    }

    private fun looksLikeBluetooth(dev: InputDevice, lowerName: String): Boolean {
        if (lowerName.contains("bluetooth") ||
            lowerName.contains("bt ") ||
            lowerName.contains("bt-") ||
            lowerName.contains("ble") ||
            lowerName.contains("mx master") ||
            lowerName.contains("mx anywhere") ||
            lowerName.contains("pebble") ||
            lowerName.contains("k380") ||
            lowerName.contains("k480") ||
            lowerName.contains("magic mouse") ||
            lowerName.contains("magic keyboard")
        ) {
            return true
        }
        // Thiết bị USB qua Hub luôn có vendorId & productId USB khác 0 kèm descriptor không chứa bluetooth;
        // nhiều chuột/bàn phím Bluetooth HID trên Android cũng báo vendorId != 0 nhưng descriptor bắt đầu bằng địa chỉ MAC (chứa dấu ':')!
        val desc = runCatching { dev.descriptor }.getOrDefault("")
        if (desc.count { it == ':' } >= 3) return true
        return false
    }
}
