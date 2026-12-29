package vn.chrelay.dexbpersonal2.core.ipc

/**
 * Quyết định lúc nào tấm nền điện thoại được tắt trong phiên DeX. Màn chỉ tắt sau một lúc không ai chạm, và mọi thao
 * tác trên điện thoại (chạm, nút nguồn, gập mở) đều bật lại, để không bao giờ kẹt ở màn đen.
 */
class PhonePanelPolicy(private val idleMs: Long = IDLE_MS) {
    enum class Action { NONE, TURN_OFF, TURN_ON }

    private var lastActivityMs = 0L
    private var offAtMs = 0L
    var panelOff = false
        private set

    fun start(nowMs: Long) {
        lastActivityMs = nowMs
        panelOff = false
    }

    fun onTick(nowMs: Long): Action =
        if (nowMs - lastActivityMs >= idleMs && turnOffNow(nowMs)) Action.TURN_OFF else Action.NONE

    /** Người dùng vừa đụng tới điện thoại. [touch] ngay lúc màn đang tắt là nhiễu của tấm cảm ứng nên bỏ qua. */
    fun onActivity(nowMs: Long, touch: Boolean = false): Action {
        if (touch && panelOff && nowMs - offAtMs < TOUCH_NOISE_MS) return Action.NONE
        lastActivityMs = nowMs
        return if (panelOff) Action.TURN_ON.also { panelOff = false } else Action.NONE
    }

    /** Nút nguồn bấm lúc màn đang sáng: tắt ngay, không chờ. `false` khi màn đã tắt sẵn. */
    fun turnOffNow(nowMs: Long): Boolean {
        if (panelOff) return false
        offAtMs = nowMs
        panelOff = true
        return true
    }

    /** Không tắt được tấm nền: thử lại sau một chu kỳ nữa thay vì mỗi nhịp. */
    fun onTurnOffFailed(nowMs: Long) = start(nowMs)

    companion object {
        const val IDLE_MS = 8_000L
        const val TOUCH_NOISE_MS = 800L
    }
}

/** Thiết bị nhập của điện thoại cần theo dõi, đọc từ `getevent -pl`. */
data class PhoneInputNode(val path: String, val touch: Boolean, val power: Boolean, val fold: Boolean, val volume: Boolean = false) {
    companion object {
        fun parse(dump: String): List<PhoneInputNode> =
            dump.split(Regex("(?m)^add device \\d+: ")).drop(1).mapNotNull { block ->
                val path = block.lineSequence().first().trim().takeIf { it.startsWith("/dev/input/event") } ?: return@mapNotNull null
                PhoneInputNode(
                    path = path,
                    touch = "ABS_MT_POSITION_X" in block && "INPUT_PROP_DIRECT" in block,
                    power = Regex("\\bKEY_POWER\\b").containsMatchIn(block),
                    fold = Regex("""(?m)^\s+SW\s+\(0005\)""").containsMatchIn(block),
                    volume = Regex("\\bKEY_VOLUME(UP|DOWN)\\b").containsMatchIn(block)
                ).takeIf { it.touch || it.power || it.fold || it.volume }
            }
    }
}
