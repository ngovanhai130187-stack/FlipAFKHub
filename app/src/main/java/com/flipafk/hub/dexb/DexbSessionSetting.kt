package com.flipafk.hub.dexb

import android.util.AtomicFile
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

/**
 * Lưu nhật ký khôi phục nguyên tử (AtomicFile) tại `/data/local/tmp/com.flipafk.hub-dexb-<name>`
 * để mọi thay đổi `settings` trong phiên One UI Desktop (`policy_control`, `show_ime_with_hard_keyboard`)
 * luôn được hoàn trả sạch sẽ khi kết thúc phiên hoặc sau khi tiến trình khởi động lại.
 */
class DexbSessionSetting(
    private val shell: DexbDesktopService,
    private val group: String,
    private val name: String
) {
    private val journal = AtomicFile(File("/data/local/tmp/com.flipafk.hub-dexb-$name"))
    private var requested: String? = null

    private fun read(): String {
        return shell.run(arrayOf("/system/bin/settings", "get", group, name))
    }

    @Throws(Exception::class)
    fun apply(value: String?, skipIfCurrentlySet: Boolean) {
        if (value == requested) return
        recover()
        if (value == null) return

        val current = read()
        if (current != value && !(skipIfCurrentlySet && current != "null")) {
            var stream: FileOutputStream? = null
            try {
                stream = journal.startWrite()
                val payload = "$current\n$value"
                stream.write(payload.toByteArray(StandardCharsets.UTF_8))
                journal.finishWrite(stream)
                stream = null
                shell.run(arrayOf("/system/bin/settings", "put", group, name, value))
            } catch (e: Exception) {
                if (stream != null) {
                    journal.failWrite(stream)
                }
                throw e
            }
        }
        requested = value
    }

    @Throws(Exception::class)
    fun recover() {
        requested = null
        if (!journal.baseFile.exists()) return
        val content = String(journal.readFully(), StandardCharsets.UTF_8)
        val parts = content.split("\n", limit = 2)
        if (parts.size != 2) {
            journal.delete()
            throw IllegalStateException("Dữ liệu khôi phục không hợp lệ.")
        }
        val original = parts[0]
        val applied = parts[1]
        val current = read()
        if (current == applied) {
            if (original == "null") {
                shell.run(arrayOf("/system/bin/settings", "delete", group, name))
            } else {
                shell.run(arrayOf("/system/bin/settings", "put", group, name, original))
            }
        }
        journal.delete()
    }
}
