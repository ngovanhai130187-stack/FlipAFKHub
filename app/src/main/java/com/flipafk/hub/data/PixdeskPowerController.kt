package com.flipafk.hub.data

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.flipafk.hub.dex.DexPeripheralManager
import com.flipafk.hub.dex.ExternalDisplayManager
import com.flipafk.hub.fold.DeviceFoldStateMachine
import com.flipafk.hub.perf.SnapdragonThermalRamGovernor
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PixdeskNotificationListenerService

/**
 * Bộ điều khiển Tắt / Mở hoàn toàn ứng dụng Pixdesk (V1.3.2):
 * - Khi người dùng chọn TẮT: lập tức dừng toàn bộ Foreground Service, cảm biến bản lề, giám sát nhiệt,
 *   lắng nghe thiết bị ngoại vi, lắng nghe thông báo, gỡ sạch 100% lớp phủ overlay và chủ động gọi
 *   `AccessibilityService.disableSelf()` -> KHÔNG chạy ngầm, KHÔNG tốn pin, KHÔNG xung đột với app Ngân hàng / Game / app khác!
 * - Khi người dùng bật lại: khởi chạy đồng bộ toàn bộ dịch vụ Cover OS & Samsung DeX trong 1 chạm.
 */
object PixdeskPowerController {

    fun powerOffCompletely(
        context: Context,
        activityToClose: Activity? = null,
        disableAccessibility: Boolean = true,
        showToast: Boolean = true
    ) {
        val appCtx = context.applicationContext
        val repo = AppRepository(appCtx)
        val cur = repo.loadPixdeskSettings()
        repo.savePixdeskSettings(
            cur.copy(
                pixdeskEnabled = false,
                innerTouchLocked = false,
                deadInnerScreenLockEnabled = false
            )
        )

        // 1. Khôi phục ngay màn hình trong, đóng sạch phiên One UI DeX (DexB Engine) & tỉ lệ hiển thị gốc (tránh kẹt màn hình!)
        runCatching { com.flipafk.hub.dexb.DexbEngineManager.get(appCtx).endSession(exiting = true) }
        runCatching { DeviceFoldStateMachine.setManualInnerBrokenLock(false) }
        runCatching { DeviceFoldStateMachine.dispatchRestoreInnerImmediately("user_power_off") }
        runCatching { ExternalDisplayManager.revertGeometryImmediately("user_power_off") }

        // 2. Gỡ sạch mọi lớp phủ Trợ năng và tắt chính dịch vụ Trợ năng (0% xung đột app Ngân hàng / Game / hệ thống!)
        if (disableAccessibility) {
            runCatching { FlipControlAccessibilityService.shutdownAndDisableSelf() }
        } else {
            runCatching { FlipControlAccessibilityService.syncCoverConfig() }
        }

        // 3. Dừng toàn bộ Foreground Service nền (xóa sạch thông báo chạy nền, overlay Cover/DeX, DisplayListener)
        runCatching {
            val stopIntent = Intent(appCtx, CoverWorkspaceService::class.java)
                .setAction(CoverWorkspaceService.ACTION_STOP)
            appCtx.startService(stopIntent)
            appCtx.stopService(Intent(appCtx, CoverWorkspaceService::class.java))
        }

        // 4. Ngừng toàn bộ cảm biến bản lề, nhiệt độ, ngoại vi, thông báo & trạng thái nền
        runCatching { PixdeskNotificationListenerService.pauseForPowerOff() }
        runCatching { ExternalDisplayManager.stop() }
        runCatching { DeviceFoldStateMachine.stop() }
        runCatching { SnapdragonThermalRamGovernor.stop() }
        runCatching { DexPeripheralManager.stop() }
        CoverSessionStore.setServiceStatus(running = false, coverDisplayId = null, presentationShowing = false)

        if (showToast) {
            Toast.makeText(
                appCtx,
                "Đã tắt hoàn toàn Pixdesk — không chạy ngầm & không xung đột với app khác!",
                Toast.LENGTH_LONG
            ).show()
        }

        // 5. Nếu người dùng bấm "Tắt hẳn & Thoát" -> đóng sạch Activity khỏi trình đa nhiệm
        activityToClose?.let { act ->
            runCatching { act.finishAndRemoveTask() }
        }
    }

    fun powerOn(context: Context, showToast: Boolean = true) {
        val appCtx = context.applicationContext
        val repo = AppRepository(appCtx)
        val cur = repo.loadPixdeskSettings()
        if (!cur.pixdeskEnabled) {
            repo.savePixdeskSettings(cur.copy(pixdeskEnabled = true))
        }

        runCatching { AccessibilityGuardManager.init(appCtx) }
        runCatching { SnapdragonThermalRamGovernor.start(appCtx) }
        runCatching { DeviceFoldStateMachine.start(appCtx) }
        runCatching { DexPeripheralManager.start(appCtx) }
        runCatching { ExternalDisplayManager.start(appCtx) }
        runCatching {
            val dexb = com.flipafk.hub.dexb.DexbEngineManager.get(appCtx)
            dexb.exiting = false
            dexb.connect()
        }
        runCatching { PixdeskNotificationListenerService.resumeFromPowerOn() }
        runCatching { FlipControlAccessibilityService.syncCoverConfig() }

        val startIntent = Intent(appCtx, CoverWorkspaceService::class.java)
            .setAction(CoverWorkspaceService.ACTION_START)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(appCtx, startIntent)
            } else {
                appCtx.startService(startIntent)
            }
        }

        if (showToast) {
            Toast.makeText(
                appCtx,
                "Đã bật lại Pixdesk — Màn hình ngoài & Samsung DeX sẵn sàng!",
                Toast.LENGTH_SHORT
            ).show()
        }
    }
}
