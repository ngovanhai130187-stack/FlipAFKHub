package vn.chrelay.dexbpersonal2.core.ipc

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Nhật ký từng bước mở DeX trong tiến trình UID 2000, giữ nguyên văn lỗi của One UI. */
class DesktopSessionLog {
    private val lines = ArrayDeque<String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Synchronized
    fun add(message: String) {
        Log.i(TAG, message)
        lines.addLast("${timeFormat.format(Date())}  $message")
        while (lines.size > MAX_LINES) lines.removeFirst()
    }

    @Synchronized
    fun text(): String = lines.joinToString("\n")

    companion object {
        private const val TAG = "PixdeskDex"
        private const val MAX_LINES = 400
    }
}
