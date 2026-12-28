package com.flipafk.hub.data

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import vn.chrelay.dexbpersonal2.core.ipc.SessionRest

/** Cho biết vì sao màn hình chưa tự tắt. Pixdesk chỉ đổi cài đặt của máy khi người dùng chọn. */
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
        if (chargingKeepsOn) add("Tùy chọn nhà phát triển đang giữ màn sáng khi sạc nên Samsung khóa mục này. Chọn lại thời gian ở đây để mở khóa")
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

        /** Các mức có trong cài đặt của Samsung. */
        val CHOICES = listOf(15_000L, 30_000L, 60_000L, 120_000L, 300_000L, 600_000L)

        /**
         * Đặt thời gian sáng màn hình và tắt "giữ màn sáng khi sạc", thứ làm Samsung khóa danh sách này.
         * Trả về chuỗi rỗng khi làm được. Có gọi lệnh hệ thống nên không chạy trên Main Thread.
         */
        fun apply(context: Context, timeoutMs: Long): String {
            val resolver = context.contentResolver
            WirelessAdbEngine.execShell(
                "settings put global stay_on_while_plugged_in 0; settings put system screen_off_timeout $timeoutMs"
            )
            // Chưa kết nối bộ điều khiển thì thử bằng quyền của chính Pixdesk.
            if (staysOnCharging(context)) runCatching { Settings.Global.putInt(resolver, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, 0) }
            if (timeoutOf(context) != timeoutMs) runCatching { Settings.System.putLong(resolver, Settings.System.SCREEN_OFF_TIMEOUT, timeoutMs) }
            return when {
                staysOnCharging(context) -> "Chưa tắt được mục giữ màn sáng khi sạc. Hãy kết nối Gỡ lỗi không dây rồi chọn lại."
                timeoutOf(context) != timeoutMs -> "Máy chưa nhận thời gian mới. Hãy kết nối Gỡ lỗi không dây rồi chọn lại."
                else -> ""
            }
        }

        private fun staysOnCharging(context: Context): Boolean =
            Settings.Global.getInt(context.contentResolver, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, 0) != 0

        private fun timeoutOf(context: Context): Long =
            runCatching { Settings.System.getLong(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT) }.getOrDefault(0L)

        /** Có gọi lệnh hệ thống nên không chạy trên Main Thread. */
        fun read(context: Context): ScreenSleepCheck {
            val dump = WirelessAdbEngine.execShell("dumpsys power | grep -E '(SCREEN_BRIGHT|SCREEN_DIM|FULL)_WAKE_LOCK'")
            return ScreenSleepCheck(
                timeoutMs = timeoutOf(context),
                powerSaving = context.getSystemService(PowerManager::class.java).isPowerSaveMode,
                chargingKeepsOn = staysOnCharging(context),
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
