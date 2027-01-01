package vn.chrelay.dexbpersonal2.core.ipc

/** Mục "tự ẩn thanh tác vụ" có sẵn của One UI, tìm trong danh sách cài đặt của máy vì Samsung không công bố tên. */
internal data class SystemKey(val group: String, val name: String, val value: String)

internal object NativeTaskbarHide {

    /** [list] là kết quả `settings list` của nhóm [group]. Chỉ nhận mục bật/tắt nói rõ về ẩn thanh tác vụ. */
    fun find(group: String, list: String): SystemKey? = list.lineSequence()
        .map { it.trim() }
        .firstOrNull { line ->
            val name = line.substringBefore('=').lowercase()
            "taskbar" in name && ("hide" in name || "hiding" in name) && line.substringAfter('=', "") in setOf("0", "1")
        }
        ?.let { SystemKey(group, it.substringBefore('='), it.substringAfter('=')) }
}
