package vn.chrelay.dexbpersonal2.core.ipc

import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Nghe trực tiếp cảm ứng, nút nguồn và công tắc gập của điện thoại từ UID 2000. Dùng `poll` nên luồng này ngủ khi không
 * có gì; sau mỗi lần chạm thì bỏ qua màn cảm ứng nửa giây, vì chỉ cần biết "vừa có người chạm" chứ không cần từng điểm.
 */
class PhoneActivityMonitor(
    private val nodes: List<PhoneInputNode>,
    private val onEvent: (Kind) -> Unit,
    private val onTick: () -> Unit,
    /** Không nghe được nữa: phải để màn sáng. */
    private val onLost: () -> Unit
) {
    enum class Kind { TOUCH, POWER, FOLD, VOLUME }

    private class Source(val node: PhoneInputNode, val fd: FileDescriptor)

    @Volatile private var running = true
    private val thread = Thread(::loop, "pixdesk-phone-activity").apply { isDaemon = true }

    /** `false` khi không mở được nút nguồn hoặc cảm ứng: lúc đó không có gì đánh thức được màn nên không được tắt nó. */
    fun start(): Boolean {
        sources = nodes.mapNotNull { node ->
            runCatching { Source(node, Os.open(node.path, OsConstants.O_RDONLY or OsConstants.O_NONBLOCK, 0)) }
                .onFailure { Log.w(TAG, "Cannot open ${node.path}", it) }.getOrNull()
        }
        if (sources.none { it.node.power }) {
            close(sources)
            return false
        }
        thread.start()
        return true
    }

    fun stop() {
        running = false
    }

    private var sources: List<Source> = emptyList()

    private fun loop() {
        val buffer = ByteBuffer.allocate(EVENT_BYTES * 64).order(ByteOrder.nativeOrder())
        var live = sources
        var touchMutedUntil = 0L
        try {
            while (running) {
                val now = SystemClock.elapsedRealtime()
                val watched = if (now < touchMutedUntil) live.filter { !it.node.touch || it.node.power } else live
                val fds = watched.map { StructPollfd().apply { fd = it.fd; events = OsConstants.POLLIN.toShort() } }.toTypedArray()
                Os.poll(fds, if (watched.size < live.size) TOUCH_MUTE_MS.toInt() else TICK_MS)
                if (!running) break
                val lost = HashSet<Source>()
                watched.forEachIndexed { i, source ->
                    val got = fds[i].revents.toInt()
                    if (got and OsConstants.POLLIN != 0) {
                        val kinds = drain(source, buffer)
                        if (Kind.TOUCH in kinds) touchMutedUntil = SystemClock.elapsedRealtime() + TOUCH_MUTE_MS
                        kinds.forEach(onEvent)
                    } else if (got != 0) {
                        lost.add(source)
                    }
                }
                if (lost.isNotEmpty()) {
                    close(lost)
                    live = live - lost
                }
                onTick()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Phone activity monitor stopped", e)
        } finally {
            close(live)
            if (running) onLost()
        }
    }

    private fun drain(source: Source, buffer: ByteBuffer): Set<Kind> {
        val kinds = LinkedHashSet<Kind>()
        repeat(16) {
            buffer.clear()
            val read = try {
                Os.read(source.fd, buffer)
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.EAGAIN) 0 else throw e
            }
            if (read <= 0) return kinds
            for (offset in 0..(read - EVENT_BYTES) step EVENT_BYTES) {
                val type = buffer.getShort(offset + TIME_BYTES).toInt()
                val code = buffer.getShort(offset + TIME_BYTES + 2).toInt()
                val value = buffer.getInt(offset + TIME_BYTES + 4)
                when {
                    type == EV_KEY && code == KEY_POWER && value == 1 -> kinds.add(Kind.POWER)
                    type == EV_KEY && (code == KEY_VOLUME_UP || code == KEY_VOLUME_DOWN) && value == 1 -> kinds.add(Kind.VOLUME)
                    // Tấm cảm ứng của Samsung vẫn gửi số đo nhiễu khi không ai chạm; chỉ vị trí ngón tay mới tính.
                    type == EV_ABS && source.node.touch &&
                        (code == ABS_MT_POSITION_X || code == ABS_MT_POSITION_Y || code == ABS_MT_TRACKING_ID && value >= 0) -> kinds.add(Kind.TOUCH)
                    type == EV_SW && source.node.fold -> kinds.add(Kind.FOLD)
                }
            }
        }
        return kinds
    }

    private fun close(items: Collection<Source>) = items.forEach { runCatching { Os.close(it.fd) } }

    private companion object {
        const val TAG = "PixdeskPhoneActivity"
        const val TICK_MS = 1_000
        const val TOUCH_MUTE_MS = 500L
        const val EV_KEY = 1
        const val EV_ABS = 3
        const val EV_SW = 5
        const val KEY_POWER = 116
        const val KEY_VOLUME_DOWN = 114
        const val KEY_VOLUME_UP = 115
        const val ABS_MT_POSITION_X = 0x35
        const val ABS_MT_POSITION_Y = 0x36
        const val ABS_MT_TRACKING_ID = 0x39
        /** `struct input_event`: thời gian dài 16 byte trên tiến trình 64-bit, 8 byte trên 32-bit. */
        val TIME_BYTES = if (android.os.Process.is64Bit()) 16 else 8
        val EVENT_BYTES = TIME_BYTES + 8
    }
}
