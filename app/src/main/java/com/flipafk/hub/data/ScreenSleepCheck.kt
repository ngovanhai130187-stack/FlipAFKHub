package com.flipafk.hub.data

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import vn.chrelay.dexbpersonal2.core.ipc.SessionRest

/** Cho biết vì sao màn hình chưa tự tắt. Pixdesk chỉ đọc, không đổi thời gian sáng màn hình của máy. */
data class ScreenSleepCheck(
    val timeoutMs: Long,
    val powerSaving: Boolean,
    val chargingKeepsOn: Boolean,
    /** Tên các ứng dụng đang giữ màn sáng; `null` khi chưa kết nối bộ điều khiển nên không đọc được. */
    val holders: List<String>?
) {
    fun summary(): String = buildList {
        add("Tắt sau ${timeoutLabel(timeoutMs)} không chạm")
        if (powerSaving) add("Tiết kiệm pin đang bật, Samsung có thể khóa mục này ở 30 giây")
        if (chargingKeepsOn) add("Tùy chọn nhà phát triển đang giữ màn sáng khi sạc")
        when {
            holders == null -> add("Kết nối Gỡ lỗi không dây để xem ứng dụng nào giữ màn sáng")
            holders.isNotEmpty() -> add("Đang giữ màn sáng: ${holders.joinToString()}")
        }
    }.joinToString(". ")

    companion object {
        fun timeoutLabel(ms: Long): String = when {
            ms <= 0 -> "thời gian máy đặt"
            ms < 60_000L -> "${ms / 1000} giây"
            else -> "${ms / 60_000L} phút"
        }

        /** Có gọi lệnh hệ thống nên không chạy trên Main Thread. */
        fun read(context: Context): ScreenSleepCheck {
            val resolver = context.contentResolver
            val dump = WirelessAdbEngine.execShell("dumpsys power | grep -E '(SCREEN_BRIGHT|SCREEN_DIM|FULL)_WAKE_LOCK'")
            return ScreenSleepCheck(
                timeoutMs = runCatching { Settings.System.getLong(resolver, Settings.System.SCREEN_OFF_TIMEOUT) }.getOrDefault(0L),
                powerSaving = context.getSystemService(PowerManager::class.java).isPowerSaveMode,
                chargingKeepsOn = Settings.Global.getInt(resolver, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, 0) != 0,
                holders = dump?.let { text -> SessionRest.screenHolderUids(text).map { nameOf(context, it) }.distinct() }
            )
        }

        private fun nameOf(context: Context, uid: Int): String {
            if (uid == SHELL_UID) return "Pixdesk DeX"
            val packages = context.packageManager
            val name = packages.getPackagesForUid(uid)?.firstOrNull() ?: return "hệ thống ($uid)"
            return runCatching { packages.getApplicationLabel(packages.getApplicationInfo(name, 0)).toString() }.getOrDefault(name)
        }

        private const val SHELL_UID = 2000
    }
}
