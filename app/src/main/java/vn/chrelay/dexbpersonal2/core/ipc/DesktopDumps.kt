package vn.chrelay.dexbpersonal2.core.ipc

import kotlin.math.roundToInt

/** Kích thước vẽ desktop; [scaled] = true khi nhỏ hơn độ phân giải thật của màn rời. */
data class DesktopSize(val width: Int, val height: Int, val scaled: Boolean)

/** Desk (nhóm cửa sổ của Android 16) trên một màn hình; -1 nghĩa là không có. */
data class DeskState(val deskId: Int, val activeDeskId: Int)

/** Đọc kết quả `dumpsys`/`wm shell dump` và các phép tính cho phiên desktop. Thuần Kotlin để test được trên JVM. */
object DesktopDumps {

    /** Từ One UI 8.5, DisplayManager của Samsung chỉ cho màn rời phản chiếu nên desktop phải chạy trên màn ảo. */
    const val ONE_UI_MIRROR_ONLY = 80_500
    const val DEX_DPI = 160
    const val TV_DPI = 200
    private const val MIN_DPI = 100
    const val DEX_MAX_LINES = 1080
    /** Số dòng của desktop khi ưu tiên hình mượt trên TV không dây. */
    const val SMOOTH_MAX_LINES = 720

    private val CPU_LINE = Regex("""^\s*\+?([\d.]+)% \d+/(.+?): .*""")

    /** Tiến trình tốn CPU nhất trong `dumpsys cpuinfo`, ví dụ "34% com.app"; danh sách đó đã xếp sẵn từ cao xuống. */
    fun busiest(cpuinfo: String, count: Int = 6): List<String> =
        cpuinfo.lineSequence().mapNotNull { CPU_LINE.matchEntire(it)?.destructured }.take(count).map { (share, name) -> "$share% $name" }.toList()

    private val ACTIVITY_REGEX = Regex("""ActivityRecord\{\S+ u\d+ ([A-Za-z0-9_.]+/[A-Za-z0-9_.$]+)""")

    /**
     * Activity đầu tiên của task màn hình chính (`type=home`) trên [displayId], hoặc null nếu màn đó không có.
     * Chỉ đọc danh sách theo màn hình ở đầu bản dump: phần "ActivityTaskSupervisor state" phía sau liệt kê lại
     * cả task của điện thoại nên dễ báo nhầm màn đang phản chiếu là đã có desktop.
     */
    fun homeOnDisplay(dump: String, displayId: Int): String? {
        var inHome = false
        var homeSeen = false
        for (line in displaySection(dump, displayId)) {
            val text = line.trim()
            if (text.startsWith("* Task{") || text.startsWith("Task{")) {
                inHome = "type=home" in text
                homeSeen = homeSeen || inHome
            }
            if (inHome) ACTIVITY_REGEX.find(text)?.let { return it.groupValues[1] }
        }
        return if (homeSeen) "" else null
    }

    /** `true` khi [component] có Activity trong danh sách của [displayId]. */
    fun hasActivity(dump: String, displayId: Int, packageName: String): Boolean =
        displaySection(dump, displayId).any { line ->
            ACTIVITY_REGEX.find(line)?.groupValues?.get(1)?.startsWith("$packageName/") == true
        }

    /** Tiêu đề màn hình và các dòng Task, đủ để biết app nào nằm trên màn nào. */
    fun taskSummary(dump: String, maxLines: Int = 60): List<String> =
        dump.lineSequence()
            .takeWhile { !it.startsWith("ActivityTaskSupervisor") }
            .map { it.trim() }
            .filter { it.startsWith("Display #") || it.startsWith("* Task{") || it.startsWith("* Hist") }
            .take(maxLines)
            .toList()

    private fun displaySection(dump: String, displayId: Int): List<String> {
        val header = "Display #$displayId "
        val out = ArrayList<String>()
        var inside = false
        for (line in dump.lineSequence()) {
            if (line.isBlank()) continue
            when {
                line.trim().startsWith("Display #") -> {
                    if (inside) break
                    inside = line.trim().startsWith(header)
                }
                !line[0].isWhitespace() -> if (inside) break
                inside -> out.add(line)
            }
        }
        return out
    }

    fun deskState(dump: String, displayId: Int): DeskState {
        var inside = false
        var desk = -1
        var active = -1
        for (raw in dump.lineSequence()) {
            val line = raw.trim()
            if (line == "Display #$displayId:") {
                inside = true
                continue
            }
            if (!inside) continue
            if (line.startsWith("Display #") || line.startsWith("activeTasksListeners")) break
            if (line.startsWith("Desk #") && desk < 0) {
                desk = line.removePrefix("Desk #").takeWhile(Char::isDigit).toIntOrNull() ?: -1
            }
            if (line.startsWith("activeDesk")) {
                active = line.substringAfter('=', "").trim().toIntOrNull() ?: -1
            }
        }
        return DeskState(desk, active)
    }

    /**
     * Màn [displayId] đang có nội dung riêng (`true`) hay vẫn chỉ phản chiếu điện thoại (`false`), theo `dumpsys display`.
     * `null` khi bản One UI này không ghi thông tin đó.
     */
    fun hasOwnContent(dump: String, displayId: Int): Boolean? {
        var inside = false
        for (line in dump.lineSequence().map { it.trim() }) {
            if (line.startsWith("mDisplayId=")) inside = line.substringAfter('=').substringBefore(' ') == displayId.toString()
            if (inside && line.startsWith("mHasContent=")) return line.substringAfter('=').startsWith("true")
        }
        return null
    }

    /** Hai khung có cùng tỉ lệ hay không; lệch dưới 1,5% là do làm tròn điểm ảnh. */
    fun sameShape(width: Int, height: Int, otherWidth: Int, otherHeight: Int): Boolean {
        if (width <= 0 || height <= 0 || otherWidth <= 0 || otherHeight <= 0) return true
        val ratio = (width.toFloat() * otherHeight) / (height.toFloat() * otherWidth)
        return ratio in 0.985f..1.015f
    }

    /** Như DeX thật: màn cao hơn [maxLines] dòng được vẽ ở [maxLines] dòng rồi phóng lên, màn nhỏ hơn giữ nguyên. */
    fun desktopSize(width: Int, height: Int, maxLines: Int = DEX_MAX_LINES): DesktopSize {
        val shortSide = minOf(width, height)
        if (shortSide <= maxLines) return DesktopSize(width and 1.inv(), height and 1.inv(), false)
        val scale = maxLines / shortSide.toFloat()
        return DesktopSize(
            (width * scale).roundToInt() and 1.inv(),
            (height * scale).roundToInt() and 1.inv(),
            true
        )
    }

    /**
     * Mật độ của desktop cao [shortSide] dòng. Lấy mức thu phóng Samsung lưu cho màn ngoài (mặc định 160, TV xem từ xa
     * thì 200) rồi co theo số dòng, để icon và chữ chiếm cùng một phần màn hình trên màn 720p, 900p và 1080p.
     */
    fun desktopDpi(setting: String?, shortSide: Int = DEX_MAX_LINES, wirelessTv: Boolean = false): Int {
        val chosen = setting?.trim()?.toIntOrNull()?.takeIf { it in 120..320 } ?: DEX_DPI
        // Mức Samsung lưu là cho màn để bàn; TV xem từ xa thì không nhỏ hơn mức của TV.
        val base = if (wirelessTv) maxOf(chosen, TV_DPI) else chosen
        return (base * shortSide.coerceAtMost(DEX_MAX_LINES) / DEX_MAX_LINES).coerceAtLeast(MIN_DPI)
    }

    /** Mật độ người dùng chọn, tính cho màn 1080 dòng, đổi sang màn cao [shortSide] dòng. */
    fun scaledDpi(chosen: Int, shortSide: Int): Int =
        (chosen * shortSide.coerceAtMost(DEX_MAX_LINES) / DEX_MAX_LINES).coerceAtLeast(MIN_DPI)

    fun oneUiName(version: Int): String =
        if (version <= 0) "không rõ" else "${version / 10_000}.${version / 100 % 100}"

    /** Component ở dòng cuối của `cmd package resolve-activity --brief`. */
    fun resolvedComponent(output: String?): String =
        output.orEmpty().lines().map { it.trim() }.lastOrNull { '/' in it && ' ' !in it }.orEmpty()
}
