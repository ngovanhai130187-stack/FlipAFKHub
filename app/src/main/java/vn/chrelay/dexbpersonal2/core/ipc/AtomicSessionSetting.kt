package vn.chrelay.dexbpersonal2.core.ipc

import android.util.AtomicFile
import androidx.annotation.Keep
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

/**
 * Nhật ký khôi phục nguyên tử (AtomicFile) dưới `/data/local/tmp/dexb2-<group>-<name>`
 * đảm bảo mọi thay đổi cấu hình hệ thống tạm thời trong phiên One UI Desktop
 * (`enable_freeform_support`, `force_desktop_mode_on_external_displays`, `policy_control`,
 * `show_ime_with_hard_keyboard`) luôn được hoàn trả sạch sẽ khi tắt DeX hoặc sau khi sự cố xảy ra.
 */
@Keep
class AtomicSessionSetting(
    private val runCommand: (Array<String>) -> String,
    private val group: String,
    private val name: String
) {
    private val journal = AtomicFile(File("/data/local/tmp/dexb2-$group-$name"))
    private var requested: String? = null

    private fun read(): String {
        return runCommand(arrayOf("/system/bin/settings", "get", group, name)).trim()
    }

    @Throws(Exception::class)
    fun apply(value: String?, skipIfCurrentlySet: Boolean) {
        if (value == requested) return
        recover()
        if (value == null) return

        val current = read()
        if (current != value && !(skipIfCurrentlySet && current != "null" && current.isNotEmpty())) {
            var stream: FileOutputStream? = null
            try {
                stream = journal.startWrite()
                val payload = "$current\n$value"
                stream.write(payload.toByteArray(StandardCharsets.UTF_8))
                journal.finishWrite(stream)
                stream = null
                runCommand(arrayOf("/system/bin/settings", "put", group, name, value))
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
            return
        }
        val original = parts[0]
        val applied = parts[1]
        val current = read()
        if (current == applied) {
            if (original == "null" || original.isEmpty()) {
                runCommand(arrayOf("/system/bin/settings", "delete", group, name))
            } else {
                runCommand(arrayOf("/system/bin/settings", "put", group, name, original))
            }
        }
        journal.delete()
    }
}
