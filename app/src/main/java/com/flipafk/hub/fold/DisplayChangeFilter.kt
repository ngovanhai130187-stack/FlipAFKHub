package com.flipafk.hub.fold

import android.graphics.Point
import android.hardware.display.DisplayManager
import android.view.Display
import com.flipafk.hub.model.DisplayProfile
import java.util.concurrent.ConcurrentHashMap

/**
 * Màn Flip đổi nhịp quét 1 đến 120 Hz liên tục, mỗi lần đều báo "màn hình thay đổi" cho mọi nơi đang nghe.
 * Chỉ để qua khi màn bật tắt, xoay hoặc đổi khổ, để máy không phải làm việc vô ích cả ngày.
 */
class DisplayChangeFilter {
    private val seen = ConcurrentHashMap<Int, String>()

    fun changed(manager: DisplayManager?, displayId: Int): Boolean {
        val display = runCatching { manager?.getDisplay(displayId) }.getOrNull() ?: return true
        val builtIn = displayId == Display.DEFAULT_DISPLAY || DisplayProfile.isBuiltInCoverDisplay(display)
        val size = Point()
        @Suppress("DEPRECATION")
        display.getRealSize(size)
        return accept(displayId, "${display.state} ${display.rotation} ${size.x}x${size.y} ${if (builtIn) 0 else display.mode.modeId}")
    }

    internal fun accept(displayId: Int, signature: String): Boolean = seen.put(displayId, signature) != signature

    fun forget(displayId: Int) {
        seen.remove(displayId)
    }
}
