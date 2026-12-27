package com.flipafk.hub.driving

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.IOException
import java.util.UUID

/** Đọc câu trả lời của bộ ELM327. Không đụng tới Bluetooth nên kiểm thử được. */
internal object ObdProtocol {
    val SETUP = listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0")

    /** Các byte dữ liệu sau "41 xx" của [pid], hoặc `null` khi xe không hỗ trợ. */
    fun data(reply: String, pid: String): List<Int>? {
        val head = "41$pid"
        val line = lines(reply).firstOrNull { it.startsWith(head) } ?: return null
        return bytes(line.removePrefix(head)).takeIf { it.isNotEmpty() }
    }

    fun rpm(d: List<Int>): Int? = if (d.size < 2) null else (d[0] * 256 + d[1]) / 4
    fun celsius(d: List<Int>): Int = d[0] - 40
    fun percent(d: List<Int>): Int = d[0] * 100 / 255
    fun volts(d: List<Int>): Float? = if (d.size < 2) null else (d[0] * 256 + d[1]) / 1000f

    /** Mã lỗi đã lưu. `null` nghĩa là không đọc được, danh sách rỗng nghĩa là xe không có lỗi. */
    fun troubleCodes(reply: String): List<String>? {
        val all = lines(reply)
        val framed = all.filter { it.getOrNull(1) == ':' }
        val messages = if (framed.isNotEmpty()) {
            val length = all.firstOrNull { it.length == 3 }?.toIntOrNull(16) ?: Int.MAX_VALUE / 2
            listOf(framed.joinToString("") { it.drop(2) }.take(length * 2))
        } else {
            all
        }
        val answers = messages.filter { it.startsWith("43") }
        if (answers.isEmpty()) return if ("NODATA" in reply.replace(" ", "")) emptyList() else null
        return answers.flatMap { message ->
            val payload = bytes(message.drop(2))
            // Xe đời mới (CAN) gửi thêm một byte số lượng nên số byte là số lẻ.
            val codes = if (payload.size % 2 == 1) payload.drop(1) else payload
            codes.chunked(2).filter { it.size == 2 && (it[0] or it[1]) != 0 }.map { (a, b) ->
                "PCBU"[a shr 6].toString() + ((a shr 4) and 3) + "%X%02X".format(a and 0xF, b)
            }
        }.distinct()
    }

    private fun lines(reply: String) = reply.uppercase().split('\r', '\n', '>').map { it.replace(" ", "") }.filter { it.isNotEmpty() }

    private fun bytes(hex: String): List<Int> = hex.chunked(2).mapNotNull { if (it.length == 2) it.toIntOrNull(16) else null }
}

data class ObdState(
    val status: Status = Status.OFF,
    val deviceName: String = "",
    /** Các thiết bị Bluetooth đã ghép đôi để người dùng chọn: địa chỉ và tên. */
    val devices: List<Pair<String, String>> = emptyList(),
    val rpm: Int? = null,
    val speedKmh: Int? = null,
    val coolantC: Int? = null,
    val fuelPercent: Int? = null,
    val volts: Float? = null,
    val faults: List<String>? = null,
    val message: String = ""
) {
    enum class Status { OFF, CONNECTING, ON }
}

/** Đồng hồ xe qua bộ OBD-II ELM327 Bluetooth đã ghép đôi. Chỉ đọc, không xóa lỗi hay ghi gì vào xe; dừng khi rời màn lái xe. */
object ObdReader {
    private val SERIAL: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val KNOWN_NAMES = Regex("obd|elm|vlink|v-link|veepeak|carista|vgate|icar", RegexOption.IGNORE_CASE)
    private const val KEY_DEVICE = "device"
    private const val SLOW_EVERY_MS = 6_000L

    private val _state = MutableStateFlow(ObdState())
    val state: StateFlow<ObdState> = _state.asStateFlow()

    @Volatile private var session = 0
    @Volatile private var socket: BluetoothSocket? = null

    /** Người gọi phải có quyền BLUETOOTH_CONNECT. Không có [address] thì nối lại thiết bị cũ hoặc bộ OBD duy nhất tìm thấy. */
    @SuppressLint("MissingPermission")
    fun connect(context: Context, address: String? = null) {
        stop()
        val prefs = context.applicationContext.getSharedPreferences("pixdesk_obd", Context.MODE_PRIVATE)
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            _state.value = ObdState(message = "Hãy bật Bluetooth trên điện thoại.")
            return
        }
        val bonded = runCatching { adapter.bondedDevices.toList() }.getOrDefault(emptyList())
        val devices = bonded.map { it.address to (it.name ?: it.address) }.sortedByDescending { KNOWN_NAMES.containsMatchIn(it.second) }
        val wanted = address ?: prefs.getString(KEY_DEVICE, null)
        val device = bonded.firstOrNull { it.address == wanted }
            ?: bonded.filter { KNOWN_NAMES.containsMatchIn(it.name.orEmpty()) }.singleOrNull()
        if (device == null) {
            _state.value = ObdState(
                devices = devices,
                message = if (devices.isEmpty()) "Hãy cắm bộ ELM327 vào xe rồi ghép đôi trong cài đặt Bluetooth." else "Chọn bộ OBD của xe."
            )
            return
        }
        val id = ++session
        _state.value = ObdState(ObdState.Status.CONNECTING, device.name ?: device.address, devices)
        Thread({ run(id, device) { prefs.edit().putString(KEY_DEVICE, device.address).apply() } }, "pixdesk-obd").apply { isDaemon = true }.start()
    }

    fun stop() {
        session++
        runCatching { socket?.close() }
        socket = null
        _state.update { ObdState(devices = it.devices) }
    }

    @SuppressLint("MissingPermission")
    private fun run(id: Int, device: BluetoothDevice, onConnected: () -> Unit) {
        try {
            val link = device.createRfcommSocketToServiceRecord(SERIAL)
            socket = link
            if (id != session) return link.close()
            link.connect()
            ObdProtocol.SETUP.forEach { ask(link, it, if (it == "ATZ") 4_000L else 2_000L) }
            // Lần hỏi đầu bộ ELM327 dò giao thức của xe, có thể mất vài giây.
            val first = ask(link, "0100", 12_000L)
            if (ObdProtocol.data(first, "00") == null) throw IOException("Xe chưa trả lời. Hãy bật khóa điện rồi thử lại.")
            onConnected()
            publish(id) { it.copy(status = ObdState.Status.ON) }
            var slowAt = 0L
            while (id == session) {
                val rpm = ObdProtocol.data(ask(link, "010C"), "0C")?.let(ObdProtocol::rpm)
                val speed = ObdProtocol.data(ask(link, "010D"), "0D")?.first()
                publish(id) { it.copy(rpm = rpm, speedKmh = speed) }
                if (SystemClock.elapsedRealtime() >= slowAt) {
                    val coolant = ObdProtocol.data(ask(link, "0105"), "05")?.let(ObdProtocol::celsius)
                    val fuel = ObdProtocol.data(ask(link, "012F"), "2F")?.let(ObdProtocol::percent)
                    val volts = ObdProtocol.data(ask(link, "0142"), "42")?.let(ObdProtocol::volts)
                    val faults = ObdProtocol.troubleCodes(ask(link, "03"))
                    publish(id) { it.copy(coolantC = coolant, fuelPercent = fuel, volts = volts, faults = faults) }
                    slowAt = SystemClock.elapsedRealtime() + SLOW_EVERY_MS
                }
                Thread.sleep(350L)
            }
        } catch (e: Exception) {
            val reason = if (e is IOException && e.message?.startsWith("Xe chưa") == true) e.message!! else "Mất kết nối với bộ OBD. Hãy thử lại."
            publish(id) { ObdState(devices = it.devices, message = reason) }
        } finally {
            if (id == session) {
                runCatching { socket?.close() }
                socket = null
            }
        }
    }

    private fun publish(id: Int, change: (ObdState) -> ObdState) {
        if (id == session) _state.update(change)
    }

    /** Gửi một lệnh và đọc tới dấu nhắc `>`. */
    private fun ask(link: BluetoothSocket, command: String, timeoutMs: Long = 2_000L): String {
        val input = link.inputStream
        while (input.available() > 0) input.read()
        link.outputStream.write("$command\r".toByteArray())
        val reply = StringBuilder()
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (input.available() == 0) {
                Thread.sleep(15L)
                continue
            }
            val c = input.read()
            if (c < 0) throw IOException("closed")
            if (c == '>'.code) break
            reply.append(c.toChar())
        }
        return reply.toString()
    }
}
