package com.flipafk.hub.cover

import android.content.Context
import android.content.Intent
import android.os.Process
import android.provider.Settings
import android.util.Log
import com.flipafk.hub.data.AccessibilityGuardManager
import com.flipafk.hub.data.WirelessAdbEngine

/**
 * Danh sách app mà One UI cho chạy ở màn ngoài.
 *
 * App không có trong danh sách sẽ bị One UI chặn và hiện "Mở điện thoại để tiếp tục". Danh sách do Good Lock MultiStar
 * tạo ra, nằm ở `Settings.Secure`: các ô cách nhau bằng dấu `/`, ô 25 là `gói,người dùng;…`, ô 20 là bản cũ `gói;…`.
 * Pixdesk chỉ thêm app vào hai ô này, giữ nguyên mọi ô khác, và không ghi gì khi gặp định dạng lạ.
 */
object CoverAllowList {

    private const val TAG = "CoverAllowList"
    private const val SETTING = "multistar_setting_repository"
    private const val LEGACY_FIELD = 20
    private const val APPS_FIELD = 25

    /** Widget màn ngoài của MultiStar hỏng khi có hơn 288 app, nên dừng sớm hơn. */
    const val MAX_APPS = 280

    /** Lệnh shell chỉ trả về tối đa 32 K ký tự; giá trị dài hơn sẽ bị đọc thiếu nên không được ghi lại. */
    private const val MAX_LENGTH = 30_000

    private const val PREFS = "pixdesk_cover_allow_list"
    private const val KEY_ORIGINAL = "original"

    private val PACKAGE = Regex("""[A-Za-z][A-Za-z0-9_.]*""")
    private val APP_ENTRY = Regex("""[A-Za-z][A-Za-z0-9_.]*,\d+""")

    /** Các màn chọn ảnh, chọn tệp, hỏi quyền: không có biểu tượng nhưng app nào cũng gọi tới. */
    private val HELPERS = listOf(
        "com.google.android.providers.media.module",
        "com.google.android.photopicker",
        "com.google.android.documentsui",
        "com.google.android.permissioncontroller"
    )

    /** App chắc chắn đã được phép; null khi chưa đọc được danh sách. */
    @Volatile private var allowed: Set<String>? = null

    fun isKnownAllowed(packageName: String): Boolean = allowed?.contains(packageName) == true

    /**
     * Thêm mọi app có biểu tượng vào danh sách. [first] được ưu tiên giữ chỗ khi máy có quá nhiều app.
     * Gọi trên luồng nền. Trả về true khi [first] (hoặc cả danh sách nếu không truyền) đã được phép.
     */
    @Synchronized
    fun sync(context: Context, first: String? = null): Boolean {
        val ctx = context.applicationContext
        val raw = read(ctx) ?: return false
        val userId = Process.myUid() / 100_000
        val merged = merge(raw, listOfNotNull(first), launchableApps(ctx), userId)
        if (merged == null) {
            Log.w(TAG, "Unknown $SETTING layout, left untouched")
            return false
        }
        if (merged != raw) {
            val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (!prefs.contains(KEY_ORIGINAL)) prefs.edit().putString(KEY_ORIGINAL, raw).commit()
            if (!write(ctx, merged)) return false
        }
        allowed = packagesIn(merged, userId)
        return first == null || isKnownAllowed(first)
    }

    private fun launchableApps(ctx: Context): List<String> {
        val pm = ctx.packageManager
        val homes = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }
            .toSet()
        // Cho phép cả màn hình chính sẽ làm màn ngoài bị treo.
        val withIcon = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }
        val helpers = HELPERS.filter { runCatching { pm.getApplicationInfo(it, 0) }.isSuccess }
        return (helpers + withIcon)
            .distinct()
            .filter { it !in homes && it != ctx.packageName }
    }

    private fun read(ctx: Context): String? {
        // Android có thể không cho app thường đọc khóa ẩn này, khi đó đọc qua shell.
        val direct = runCatching { Settings.Secure.getString(ctx.contentResolver, SETTING) }.getOrNull()
        val value = direct ?: WirelessAdbEngine.execShell("settings get secure $SETTING")
        return value?.takeIf { it.isNotBlank() && it != "null" && it.length < MAX_LENGTH }
    }

    private fun write(ctx: Context, value: String): Boolean {
        if (AccessibilityGuardManager.hasSecureSettingsPrivilege(ctx)) {
            runCatching { Settings.Secure.putString(ctx.contentResolver, SETTING, value) }
            if (read(ctx) == value) return true
        }
        if (!WirelessAdbEngine.isConnected()) return false
        WirelessAdbEngine.execShell("settings put secure $SETTING '${value.replace("'", "'\\''")}'")
        return read(ctx) == value
    }

    /** Trả về null khi [raw] không đúng định dạng đã biết. */
    internal fun merge(raw: String, first: List<String>, others: List<String>, userId: Int): String? {
        val fields = raw.split('/').toMutableList()
        if (fields.size <= LEGACY_FIELD) return null
        val hasAppsField = fields.size > APPS_FIELD
        val legacy = entries(fields[LEGACY_FIELD])
        if (!legacy.all(PACKAGE::matches)) return null
        val apps = if (hasAppsField) entries(fields[APPS_FIELD]) else emptyList()
        if (!apps.all(APP_ENTRY::matches)) return null
        // Phải thấy ít nhất một tên gói thật mới chắc đây đúng là hai ô danh sách app.
        if ((legacy + apps).none { '.' in it }) return null

        fields[LEGACY_FIELD] = combine(fields[LEGACY_FIELD], legacy, first, others)
        if (hasAppsField) {
            fields[APPS_FIELD] =
                combine(fields[APPS_FIELD], apps, first.map { "$it,$userId" }, others.map { "$it,$userId" })
        }
        return fields.joinToString("/").takeIf { it.length < MAX_LENGTH }
    }

    internal fun packagesIn(raw: String, userId: Int): Set<String> {
        val fields = raw.split('/')
        return if (fields.size > APPS_FIELD) {
            entries(fields[APPS_FIELD]).filter { it.endsWith(",$userId") }.map { it.substringBefore(',') }.toSet()
        } else {
            entries(fields.getOrElse(LEGACY_FIELD) { "" }).toSet()
        }
    }

    private fun entries(field: String): List<String> = field.split(';').filter { it.isNotEmpty() }

    /** Giữ nguyên thứ tự đang có; app mới nối vào cuối, và chỉ bỏ bớt từ cuối khi hết chỗ cho [first]. */
    private fun combine(old: String, existing: List<String>, first: List<String>, others: List<String>): String {
        val limit = maxOf(MAX_APPS, existing.size)
        val missing = first.filter { it !in existing }
        val kept = existing.take(limit - missing.size)
        val next = (kept + missing + others).distinct().take(limit)
        return next.joinToString(";") + if (old.isEmpty() || old.endsWith(';')) ";" else ""
    }
}
