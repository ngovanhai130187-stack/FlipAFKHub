package com.flipafk.hub.log

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import vn.chrelay.dexbpersonal2.core.database.DexbDatabase
import vn.chrelay.dexbpersonal2.core.database.DiagnosticEventEntity
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity.ERROR
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity.INFO
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity.WARN
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Nhật ký hoạt động chung của Pixdesk. Chỉ nằm trong máy, chỉ rời máy khi người dùng tự chép, chia sẻ hoặc lưu tệp. */
object AppJournal {

    /** Số dòng giữ lại; cũ hơn thì xoá để không phình bộ nhớ. */
    const val KEEP = 600

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun dao(context: Context) = DexbDatabase.getInstance(context).diagnosticEventDao()

    fun events(context: Context): Flow<List<DiagnosticEventEntity>> = dao(context).observeRecent(KEEP)

    fun add(
        context: Context, module: String, severity: DiagnosticSeverity, title: String, message: String = "",
        atMs: Long = System.currentTimeMillis()
    ) {
        val app = context.applicationContext
        scope.launch {
            runCatching {
                dao(app).insert(
                    DiagnosticEventEntity(
                        timestampMs = atMs, module = module, severity = severity.storageKey, title = title, message = message.take(MAX_MESSAGE)
                    )
                )
                dao(app).pruneOld(KEEP)
            }
        }
    }

    suspend fun clear(context: Context) = dao(context).clearAll()

    /** Ghi ngay xuống tệp vì tiến trình sắp tắt; lần mở sau mới đưa vào nhật ký. */
    fun saveCrash(context: Context, thread: Thread, error: Throwable) {
        crashFile(context).writeText("${System.currentTimeMillis()}\n${describeCrash(thread.name, error)}")
    }

    fun describeCrash(threadName: String, error: Throwable): String {
        val root = generateSequence(error) { it.cause.takeIf { cause -> cause !== it } }.take(8).last()
        val frames = root.stackTrace
        // Dòng của Pixdesk nói rõ chỗ hỏng nhất, phần còn lại thường là của Android.
        val own = frames.filter { it.className.startsWith("com.flipafk") || it.className.startsWith("vn.chrelay") }
        val shown = (frames.take(2) + own.take(6)).distinct()
        return "${root.javaClass.simpleName}: ${root.message.orEmpty()} (luồng $threadName)\n" + shown.joinToString("\n") { "  $it" }
    }

    private fun crashFile(context: Context) = File(context.filesDir, "last_crash.txt")

    /** Lúc tiến trình bắt đầu: ghi lý do lần chạy trước kết thúc, rồi ghi lần mở này. */
    fun onProcessStart(context: Context, version: String) {
        val app = context.applicationContext
        scope.launch {
            val crashed = runCatching { importCrash(app) }.getOrDefault(false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) runCatching { importExits(app, skipCrash = crashed) }
            add(app, "Pixdesk", INFO, "Pixdesk khởi động", "$version, Android ${Build.VERSION.RELEASE}, ${Build.MODEL}")
        }
    }

    private fun importCrash(context: Context): Boolean {
        val file = crashFile(context)
        if (!file.exists()) return false
        val text = file.readText()
        file.delete()
        val atMs = text.substringBefore('\n').toLongOrNull() ?: System.currentTimeMillis()
        add(context, "Pixdesk", ERROR, "Pixdesk bị văng", text.substringAfter('\n'), atMs)
        return true
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun importExits(context: Context, skipCrash: Boolean) {
        val prefs = context.getSharedPreferences("pixdesk_journal", Context.MODE_PRIVATE)
        val seen = prefs.getLong("last_exit", 0L)
        val exits = context.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(null, 0, 8)
            .filter { it.timestamp > seen && it.processName == context.packageName }
        if (exits.isEmpty()) return
        val newestCrash = exits.filter { it.reason == ApplicationExitInfo.REASON_CRASH }.maxByOrNull { it.timestamp }
        for (exit in exits) {
            if (skipCrash && exit === newestCrash) continue
            val (severity, title) = exitLabel(exit.reason)
            add(context, "Pixdesk", severity, title, exit.description.orEmpty(), exit.timestamp)
        }
        prefs.edit().putLong("last_exit", exits.maxOf { it.timestamp }).apply()
    }

    fun exitLabel(reason: Int): Pair<DiagnosticSeverity, String> = when (reason) {
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> ERROR to "Pixdesk bị văng"
        ApplicationExitInfo.REASON_ANR -> ERROR to "Pixdesk bị treo, Android đã đóng"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> ERROR to "Pixdesk không khởi động được"
        ApplicationExitInfo.REASON_LOW_MEMORY -> WARN to "Android đóng Pixdesk vì thiếu bộ nhớ"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> WARN to "Android đóng Pixdesk vì dùng quá nhiều tài nguyên"
        ApplicationExitInfo.REASON_SIGNALED -> WARN to "Hệ thống đóng Pixdesk"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> INFO to "Pixdesk được mở lại vì đổi quyền"
        ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> INFO to "Pixdesk được đóng hoặc cập nhật"
        else -> INFO to "Pixdesk đã dừng"
    }

    /** Tên dễ đọc của một màn trong Pixdesk; `null` với màn không cần ghi. */
    fun screenName(className: String): String? = when (className.substringAfterLast('.')) {
        "MainActivity" -> "Pixdesk"
        "CoverActivity" -> "Pixdesk màn ngoài"
        "DexDesktopActivity" -> "desktop dự phòng"
        "DexDrivingActivity" -> "Lái xe"
        "DexSettingsActivity" -> "Cài đặt DeX"
        "RemoteControlActivity" -> "Điều khiển TV"
        "DexWallpaperActivity" -> "Đổi hình nền"
        "PixdeskLogActivity" -> "Nhật ký"
        else -> null
    }

    fun moduleLabel(module: String): String = when (module) {
        "DexController" -> "DeX"
        "ExternalDisplay" -> "Màn hình rời"
        "WirelessADB" -> "Gỡ lỗi không dây"
        "Automation" -> "Tự động hóa"
        else -> module
    }

    fun needsAttention(event: DiagnosticEventEntity): Boolean = event.severity != INFO.storageKey

    fun errorsSince(events: List<DiagnosticEventEntity>, sinceMs: Long): Int =
        events.count { it.severity == ERROR.storageKey && it.timestampMs >= sinceMs }

    /** Bản đầy đủ để gửi đi: tình trạng máy, sự kiện mới nhất trước, rồi từng bước mở DeX. */
    fun report(header: String, events: List<DiagnosticEventEntity>, dexLog: String): String {
        val time = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US)
        return buildString {
            appendLine("NHẬT KÝ PIXDESK")
            appendLine(header)
            appendLine()
            appendLine("HOẠT ĐỘNG (${events.size})")
            events.forEach { event ->
                append("${time.format(Date(event.timestampMs))} [${event.severity}] ${moduleLabel(event.module)}: ${event.title}")
                appendLine(if (event.message.isBlank()) "" else ". ${event.message}")
            }
            appendLine()
            appendLine("CHI TIẾT DEX")
            append(dexLog)
        }
    }

    private const val MAX_MESSAGE = 1_000
}
