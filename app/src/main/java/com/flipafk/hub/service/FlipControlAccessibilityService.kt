package com.flipafk.hub.service

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import java.lang.ref.WeakReference

class FlipControlAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Không xử lý sự kiện liên tục để tiết kiệm 100% CPU khi AFK
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instanceRef?.clear()
        instanceRef = null
        super.onDestroy()
    }

    companion object {
        private var instanceRef: WeakReference<FlipControlAccessibilityService>? = null

        val isEnabled: Boolean get() = instanceRef?.get() != null

        fun performBack(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_BACK) ?: false

        fun performHome(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_HOME) ?: false

        fun performRecents(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_RECENTS) ?: false

        fun performQuickSettings(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS) ?: false

        fun performLockScreen(): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) ?: false
            } else {
                false
            }
    }
}
