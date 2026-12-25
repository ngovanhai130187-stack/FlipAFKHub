package com.flipafk.hub.cover

/** App vừa mở đang ở đâu, đọc từ `dumpsys activity activities`. */
sealed interface CoverAppLocation {
    /** App đang hiện trên màn ngoài. */
    data object OnCover : CoverAppLocation

    /** App chuyển tiếp sang một app khác, và app đó đang hiện trên màn ngoài. */
    data class HandedOver(val packageName: String) : CoverAppLocation

    /** App chạy nhưng nằm ở màn hình khác. */
    data class OnOtherDisplay(val rootTaskId: Int) : CoverAppLocation

    /** Không thấy app hiện ở đâu, thường là do One UI chặn. */
    data object Missing : CoverAppLocation
}

/** Thuần Kotlin để kiểm thử được trên JVM. */
object CoverTaskProbe {

    const val DUMP_COMMAND = "dumpsys activity activities | grep -E \"Display #|Task\\{|Hist \""

    private val DISPLAY = Regex("""^\s*Display #(\d+)""")
    private val TASK = Regex("""Task\{\S+ #(\d+)""")
    private val TYPE = Regex("""\btype=(\w+)""")
    private val VISIBLE = Regex("""\bvisible=(true|false)""")
    private val RECORD = Regex("""ActivityRecord\{\S+ u\d+ ([A-Za-z0-9_.]+)/""")

    private class Task(val rootId: Int, val displayId: Int, val standard: Boolean, val visible: Boolean) {
        val packages = LinkedHashSet<String>()
    }

    fun locate(
        dump: String,
        packageName: String,
        coverDisplayId: Int,
        isShell: (String) -> Boolean
    ): CoverAppLocation {
        val tasks = parse(dump)
        val own = tasks.filter { packageName in it.packages }
        if (own.any { it.displayId == coverDisplayId && it.visible }) return CoverAppLocation.OnCover

        val top = tasks.firstOrNull { it.displayId == coverDisplayId && it.visible && it.standard }
        val topPackage = top?.packages?.firstOrNull()
        if (topPackage != null && !isShell(topPackage)) return CoverAppLocation.HandedOver(topPackage)

        val stray = own.firstOrNull { it.displayId != coverDisplayId && it.visible }
            ?: own.firstOrNull { it.displayId != coverDisplayId }
        return if (stray != null) CoverAppLocation.OnOtherDisplay(stray.rootId) else CoverAppLocation.Missing
    }

    private fun parse(dump: String): List<Task> {
        val tasks = ArrayList<Task>()
        var displayId = -1
        var rootId = -1
        var rootIndent = Int.MAX_VALUE
        for (line in dump.lineSequence()) {
            val display = DISPLAY.find(line)
            if (display != null) {
                displayId = display.groupValues[1].toInt()
                rootIndent = Int.MAX_VALUE
                continue
            }
            if (displayId < 0) continue
            val record = RECORD.find(line)
            if (record != null && line.contains("Hist ")) {
                tasks.lastOrNull()?.takeIf { it.displayId == displayId }?.packages?.add(record.groupValues[1])
                continue
            }
            if (!line.trimStart().startsWith("* Task{")) continue
            val id = TASK.find(line)?.groupValues?.get(1)?.toInt() ?: continue
            val indent = line.indexOf('*')
            if (indent <= rootIndent) {
                rootIndent = indent
                rootId = id
            }
            tasks += Task(
                rootId = rootId,
                displayId = displayId,
                standard = TYPE.find(line)?.groupValues?.get(1).let { it == null || it == "standard" },
                visible = VISIBLE.find(line)?.groupValues?.get(1) == "true"
            )
        }
        return tasks
    }
}
