package vn.thucungnoi.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log

/** Cho con vật ra lại sau khi mở máy (nếu người dùng chọn) hoặc sau khi cập nhật ứng dụng. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val config = PetSettings(context).load()
        val wanted = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> config.startOnBoot
            Intent.ACTION_MY_PACKAGE_REPLACED -> true
            else -> false
        }
        if (!wanted || !config.enabled || !Settings.canDrawOverlays(context)) return
        try {
            PetService.start(context)
        } catch (e: IllegalStateException) {
            Log.w("BootReceiver", "Hệ thống chưa cho chạy nền", e)
        }
    }
}
