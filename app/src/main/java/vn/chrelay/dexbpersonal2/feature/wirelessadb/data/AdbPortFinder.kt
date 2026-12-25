package vn.chrelay.dexbpersonal2.feature.wirelessadb.data

import java.io.DataInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tìm cổng Gỡ lỗi không dây ngay trên chính điện thoại, không cần mDNS.
 *
 * Android đổi cổng này mỗi lần bật lại và nhiều mạng Wi-Fi chặn mDNS, nên phải hỏi thẳng từng cổng nội bộ:
 * chỉ adbd mới trả lời lời chào CNXN bằng yêu cầu chuyển sang TLS (STLS).
 */
object AdbPortFinder {

    /** Khoảng cổng tạm Android cấp cho adbd khi nó xin cổng bất kỳ. */
    val WIRELESS_PORT_RANGE = 30_000..61_000

    private const val A_CNXN = 0x4e584e43
    private const val A_STLS = 0x534c5453
    private const val ADB_VERSION = 0x01000001
    private const val MAX_PAYLOAD = 1024 * 1024
    private const val SCAN_THREADS = 48
    private const val CONNECT_TIMEOUT_MS = 200
    private const val REPLY_TIMEOUT_MS = 900

    /** `true` khi [port] trên máy này là cổng kết nối của Gỡ lỗi không dây. */
    fun isWirelessAdb(port: Int): Boolean = port in 1..65_535 && runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(loopback, port), CONNECT_TIMEOUT_MS)
            socket.soTimeout = REPLY_TIMEOUT_MS
            socket.getOutputStream().run { write(helloMessage()); flush() }
            val reply = ByteArray(4)
            DataInputStream(socket.getInputStream()).readFully(reply)
            ByteBuffer.wrap(reply).order(ByteOrder.LITTLE_ENDIAN).int == A_STLS
        }
    }.getOrDefault(false)

    /** Quét [range] song song; trả về 0 khi không có cổng nào. [shouldStop] cho phép dừng sớm. */
    fun scan(range: IntRange = WIRELESS_PORT_RANGE, shouldStop: () -> Boolean = { false }): Int {
        val next = AtomicInteger(range.first)
        val found = AtomicInteger(0)
        val pool = Executors.newFixedThreadPool(SCAN_THREADS)
        repeat(SCAN_THREADS) {
            pool.execute {
                while (found.get() == 0 && !shouldStop()) {
                    val port = next.getAndIncrement()
                    if (port > range.last) break
                    if (isWirelessAdb(port)) found.compareAndSet(0, port)
                }
            }
        }
        pool.shutdown()
        pool.awaitTermination(20L, TimeUnit.SECONDS)
        pool.shutdownNow()
        return found.get()
    }

    private val loopback: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    private fun helloMessage(): ByteArray {
        val payload = "host::\u0000".toByteArray(Charsets.US_ASCII)
        return ByteBuffer.allocate(24 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(A_CNXN)
            .putInt(ADB_VERSION)
            .putInt(MAX_PAYLOAD)
            .putInt(payload.size)
            .putInt(payload.sumOf { it.toInt() and 0xff })
            .putInt(A_CNXN.inv())
            .put(payload)
            .array()
    }
}
