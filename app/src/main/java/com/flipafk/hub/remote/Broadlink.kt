package com.flipafk.hub.remote

import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.Calendar
import java.util.TimeZone
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Bộ phát hồng ngoại Broadlink tìm thấy trong mạng. */
data class HubInfo(val host: String, val mac: String, val type: Int, val name: String, val locked: Boolean) {
    /** Dòng mới gói lệnh kèm độ dài ở đầu. */
    val newFraming: Boolean get() = type in Broadlink.NEW_TYPES
}

/** Định dạng gói tin của Broadlink RM. Chỉ tính toán nên test được. */
object Broadlink {

    const val PORT = 80
    private const val TICK_US = 32.84
    private val START_KEY = "097628343fe99e23765c1513accf8b02".hexToBytes()!!
    private val IV = "562e17996d093d28ddb3ba695a2e6f58".hexToBytes()!!

    private val OLD_TYPES = setOf(
        0x2737, 0x278F, 0x27B7, 0x27C2, 0x27C7, 0x27CC, 0x27CD, 0x27D0, 0x27D1, 0x27D3, 0x27DC, 0x27DE,
        0x2712, 0x272A, 0x273D, 0x277C, 0x2783, 0x2787, 0x278B, 0x2797, 0x279D, 0x27A1, 0x27A6, 0x27A9, 0x27C3
    )
    val NEW_TYPES = setOf(
        0x5F36, 0x6507, 0x6508, 0x51DA, 0x5209, 0x520C, 0x520D, 0x5211, 0x5212, 0x5216, 0x521C, 0x6070, 0x610E, 0x610F,
        0x62BC, 0x62BE, 0x6364, 0x648D, 0x6539, 0x653A, 0x520B, 0x5213, 0x5218, 0x6026, 0x6184, 0x61A2, 0x649B, 0x653C
    )

    fun isRemoteHub(type: Int) = type in OLD_TYPES || type in NEW_TYPES

    /** Lời chào phát rộng; bộ phát nào nghe được sẽ tự giới thiệu. */
    fun hello(now: Calendar = Calendar.getInstance(), localIp: ByteArray = ByteArray(4), port: Int = 0): ByteArray {
        val packet = ByteArray(0x30)
        val zone: TimeZone = now.timeZone
        packet.putInt(0x08, zone.getOffset(now.timeInMillis) / 3_600_000)
        packet.putShort(0x0C, now.get(Calendar.YEAR))
        packet[0x0E] = now.get(Calendar.MINUTE).toByte()
        packet[0x0F] = now.get(Calendar.HOUR_OF_DAY).toByte()
        packet[0x10] = (now.get(Calendar.YEAR) % 100).toByte()
        packet[0x11] = ((now.get(Calendar.DAY_OF_WEEK) + 5) % 7 + 1).toByte()
        packet[0x12] = now.get(Calendar.DAY_OF_MONTH).toByte()
        packet[0x13] = (now.get(Calendar.MONTH) + 1).toByte()
        for (i in 0..3) packet[0x18 + i] = localIp[3 - i]
        packet.putShort(0x1C, port)
        packet[0x26] = 6
        packet.putShort(0x20, checksum(packet))
        return packet
    }

    fun parseHello(data: ByteArray, host: String): HubInfo? {
        if (data.size < 0x40) return null
        val mac = data.copyOfRange(0x3A, 0x40).reversedArray().joinToString(":") { "%02x".format(it) }
        val end = (0x40 until data.size).firstOrNull { data[it] == 0.toByte() } ?: data.size
        return HubInfo(
            host, mac, data.short(0x34), String(data, 0x40, end - 0x40, Charsets.UTF_8),
            locked = data.size > 0x7F && data[0x7F] != 0.toByte()
        )
    }

    /** Đổi dãy bật/tắt (micro giây) thành gói lệnh hồng ngoại của Broadlink. */
    fun pulsesToPacket(pulses: IntArray): ByteArray {
        val body = ArrayList<Byte>(pulses.size + 8)
        // Bộ phát cần một khoảng nghỉ ở cuối.
        val all = if (pulses.size % 2 == 1) pulses + TRAILING_GAP_US else pulses
        for (pulse in all) {
            val ticks = (pulse / TICK_US).toInt().coerceIn(1, 0xFFFF)
            if (ticks > 0xFF) {
                body.add(0)
                body.add((ticks shr 8).toByte())
            }
            body.add(ticks.toByte())
        }
        return byteArrayOf(0x26, 0, body.size.toByte(), (body.size shr 8).toByte()) + body.toByteArray()
    }

    /** Ngược lại với [pulsesToPacket], để điện thoại có cổng hồng ngoại phát được mã đã học. */
    fun packetToPulses(packet: ByteArray): IntArray {
        val end = minOf(packet.short(2) + 4, packet.size)
        val out = ArrayList<Int>()
        var i = 4
        while (i < end) {
            var ticks = packet[i++].toInt() and 0xFF
            if (ticks == 0) {
                if (i + 1 >= end) break
                ticks = ((packet[i].toInt() and 0xFF) shl 8) or (packet[i + 1].toInt() and 0xFF)
                i += 2
            }
            out.add((ticks * TICK_US).toInt())
        }
        return out.toIntArray()
    }

    internal fun crypt(mode: Int, key: ByteArray, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/CBC/NoPadding").run {
            init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(IV))
            doFinal(data)
        }

    internal fun frame(
        type: Int, command: Int, count: Int, mac: ByteArray, id: Int, key: ByteArray, payload: ByteArray
    ): ByteArray {
        val head = ByteArray(0x38)
        "5aa5aa555aa5aa55".hexToBytes()!!.copyInto(head)
        head.putShort(0x24, type)
        head.putShort(0x26, command)
        head.putShort(0x28, count)
        mac.reversedArray().copyInto(head, 0x2A)
        head.putInt(0x30, id)
        head.putShort(0x34, checksum(payload))
        val packet = head + crypt(Cipher.ENCRYPT_MODE, key, payload.copyOf((payload.size + 15) / 16 * 16))
        packet.putShort(0x20, checksum(packet))
        return packet
    }

    fun startKey(): ByteArray = START_KEY.copyOf()

    internal fun checksum(data: ByteArray): Int = data.fold(0xBEAF) { sum, b -> sum + (b.toInt() and 0xFF) } and 0xFFFF

    internal fun ByteArray.short(at: Int): Int = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)

    internal fun ByteArray.putShort(at: Int, value: Int) {
        this[at] = value.toByte()
        this[at + 1] = (value shr 8).toByte()
    }

    internal fun ByteArray.putInt(at: Int, value: Int) {
        putShort(at, value)
        putShort(at + 2, value shr 16)
    }

    private const val TRAILING_GAP_US = 100_000
}

/** Một phiên làm việc với bộ phát Broadlink. Mọi hàm đều gọi mạng nên không chạy trên Main Thread. */
class BroadlinkHub(private val net: LocalNet, private val info: HubInfo) {

    private var key = Broadlink.startKey()
    private var id = 0
    private var count = 0x8000 + (Math.random() * 0x7FFF).toInt()
    private var ready = false

    @Synchronized
    fun send(packet: ByteArray) {
        command(CMD_SEND, packet)
    }

    @Synchronized
    fun startLearning() {
        command(CMD_LEARN)
    }

    /** Mã vừa học được, hoặc `null` khi chưa có ai bấm điều khiển. */
    @Synchronized
    fun learned(): ByteArray? = try {
        command(CMD_READ).takeIf { it.size > 8 && it[0].toInt() == 0x26 }?.let { data ->
            // Phần đuôi chỉ là byte đệm của mã hóa.
            data.copyOf(minOf(data.size, with(Broadlink) { data.short(2) } + 4))
        }
    } catch (e: HubError) {
        if (e.code != ERROR_EMPTY && e.code != ERROR_READ) throw e
        null
    }

    private fun command(code: Int, data: ByteArray = ByteArray(0)): ByteArray {
        if (!ready) auth()
        val number = ByteArray(4).also { with(Broadlink) { it.putInt(0, code) } }
        val payload = if (info.newFraming) {
            ByteArray(2).also { with(Broadlink) { it.putShort(0, data.size + 4) } } + number + data
        } else {
            number + data
        }
        val reply = try {
            exchange(0x6A, payload)
        } catch (e: HubError) {
            // Bộ phát vừa khởi động lại thì khóa cũ hết hiệu lực.
            if (e.code != ERROR_EXPIRED) throw e
            auth()
            exchange(0x6A, payload)
        }
        if (!info.newFraming) return reply.drop(4).toByteArray()
        if (reply.size < 6) return ByteArray(0)
        val size = with(Broadlink) { reply.short(0) } + 2
        return reply.copyOfRange(6, size.coerceIn(6, reply.size))
    }

    private fun auth() {
        id = 0
        key = Broadlink.startKey()
        val payload = ByteArray(0x50)
        for (i in 0x04 until 0x14) payload[i] = 0x31
        payload[0x1E] = 1
        payload[0x2D] = 1
        "Pixdesk".toByteArray().copyInto(payload, 0x30)
        val reply = exchange(0x65, payload)
        if (reply.size < 0x14) throw IOException("Bộ phát trả lời thiếu dữ liệu.")
        id = with(Broadlink) { reply.short(0) or (reply.short(2) shl 16) }
        key = reply.copyOfRange(4, 0x14)
        ready = true
    }

    private fun exchange(command: Int, payload: ByteArray): ByteArray {
        count = ((count + 1) or 0x8000) and 0xFFFF
        val mac = info.mac.split(':').map { it.toInt(16).toByte() }.toByteArray()
        val packet = Broadlink.frame(info.type, command, count, mac, id, key, payload)
        val target = InetAddress.getByName(info.host)
        net.datagram().use { socket: DatagramSocket ->
            socket.soTimeout = 1_200
            repeat(4) {
                socket.send(DatagramPacket(packet, packet.size, target, Broadlink.PORT))
                val buffer = DatagramPacket(ByteArray(2_048), 2_048)
                try {
                    socket.receive(buffer)
                } catch (e: SocketTimeoutException) {
                    return@repeat
                }
                val data = buffer.data.copyOf(buffer.length)
                if (data.size < 0x38) throw IOException("Bộ phát trả lời thiếu dữ liệu.")
                val error = with(Broadlink) { data.short(0x22) }.toShort().toInt()
                if (error != 0) throw HubError(error)
                val body = data.copyOfRange(0x38, data.size)
                return if (body.isEmpty()) body else Broadlink.crypt(Cipher.DECRYPT_MODE, key, body.copyOf(body.size / 16 * 16))
            }
        }
        throw IOException("Bộ phát hồng ngoại không trả lời. Kiểm tra nguồn và Wi-Fi của nó.")
    }

    class HubError(val code: Int) : IOException(
        if (code == ERROR_LOCKED) "Bộ phát đang khóa. Mở ứng dụng Broadlink, tắt mục khóa thiết bị rồi thử lại."
        else "Bộ phát báo lỗi $code."
    )

    private companion object {
        const val CMD_SEND = 2
        const val CMD_LEARN = 3
        const val CMD_READ = 4
        const val ERROR_LOCKED = -1
        const val ERROR_EMPTY = -5
        const val ERROR_EXPIRED = -7
        const val ERROR_READ = -10
    }
}
