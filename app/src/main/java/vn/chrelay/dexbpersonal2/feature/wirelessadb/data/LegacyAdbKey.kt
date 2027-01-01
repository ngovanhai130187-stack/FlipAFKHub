package vn.chrelay.dexbpersonal2.feature.wirelessadb.data

import android.content.Context
import java.io.File

/**
 * Khóa ADB thứ hai mà Pixdesk tới V2.3.0 dùng riêng cho nút nhanh và màn ngoài.
 * Chỉ còn được đọc, để ai đã ghép nối bằng khóa đó không phải ghép lại.
 */
internal object LegacyAdbKey {

    private const val PREFS_NAME = "pixdesk_wireless_adb_prefs"
    private const val KEY_PAIRED = "adb_paired_once"

    private fun keyFile(context: Context) = File(context.filesDir, "pixdesk_adb_key.pk8")
    private fun certFile(context: Context) = File(context.filesDir, "pixdesk_adb_cert.der")

    fun isPaired(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_PAIRED, false) &&
            keyFile(context).exists() && certFile(context).exists()

    fun load(context: Context): AdbIdentity? =
        if (isPaired(context)) runCatching { AdbKeyFile.read(keyFile(context), certFile(context)) }.getOrNull() else null

    fun forget(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_PAIRED, false).apply()
        keyFile(context).delete()
        certFile(context).delete()
    }
}
