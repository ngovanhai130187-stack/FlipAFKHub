package com.flipafk.hub.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** Mở kết nối tới thiết bị trong nhà, luôn đi qua Wi-Fi kể cả khi điện thoại đang ưu tiên mạng di động. */
class LocalNet(context: Context) {

    private val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)

    @Suppress("DEPRECATION")
    private fun wifi(): Network? = connectivity.allNetworks.firstOrNull {
        val caps = connectivity.getNetworkCapabilities(it)
        caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    val hasWifi: Boolean get() = wifi() != null

    fun socket(host: String, port: Int, timeoutMs: Int = CONNECT_MS): Socket {
        val socket = Socket()
        try {
            wifi()?.bindSocket(socket)
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(InetAddress.getByName(host), port), timeoutMs)
            return socket
        } catch (e: Exception) {
            socket.close()
            throw e
        }
    }

    /**
     * TV trong nhà dùng chứng chỉ tự ký nên không kiểm được theo cách thông thường. Thay vào đó ghi nhớ dấu vân tay ở
     * lần nối đầu ([pin] rỗng) và chỉ nhận đúng chứng chỉ đó về sau.
     */
    fun tls(host: String, port: Int, pin: String, keys: Array<KeyManager>? = null): TlsLink {
        val trust = PinnedTrust(pin)
        val context = SSLContext.getInstance("TLS").apply { init(keys, arrayOf(trust), SecureRandom()) }
        val plain = socket(host, port)
        try {
            plain.soTimeout = HANDSHAKE_MS
            val secure = context.socketFactory.createSocket(plain, host, port, true) as SSLSocket
            secure.startHandshake()
            val cert = secure.session.peerCertificates.first() as X509Certificate
            secure.soTimeout = 0
            return TlsLink(secure, cert, fingerprint(cert))
        } catch (e: Exception) {
            plain.close()
            throw if (trust.mismatch) IOException(PIN_CHANGED) else e
        }
    }

    fun datagram(): DatagramSocket = DatagramSocket().also { socket ->
        runCatching { wifi()?.bindSocket(socket) }
        socket.broadcast = true
    }

    /** Các địa chỉ phát rộng của mạng Wi-Fi đang dùng. */
    fun broadcasts(): List<InetAddress> {
        val names = listOfNotNull(wifi()?.let { connectivity.getLinkProperties(it)?.interfaceName })
        val own = runCatching {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.name in names }
                .flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast }
        }.getOrDefault(emptyList())
        return (own + InetAddress.getByName("255.255.255.255")).distinct()
    }

    /** Địa chỉ IPv4 của điện thoại trong Wi-Fi. */
    fun ownAddress(): Inet4Address? = wifi()?.let { connectivity.getLinkProperties(it) }
        ?.linkAddresses?.map { it.address }?.filterIsInstance<Inet4Address>()?.firstOrNull()

    /** Gói đánh thức TV đang ngủ (Wake-on-LAN). */
    fun wake(mac: String) {
        val address = mac.split(':', '-').mapNotNull { it.toIntOrNull(16)?.toByte() }
        if (address.size != 6) return
        val packet = ByteArray(6) { 0xFF.toByte() } + ByteArray(96) { address[it % 6] }
        datagram().use { socket ->
            for (target in broadcasts()) runCatching {
                repeat(3) { socket.send(DatagramPacket(packet, packet.size, target, 9)) }
            }
        }
    }

    /** Đọc một trang HTTP ngắn của thiết bị trong nhà; rỗng khi không đọc được. */
    fun fetch(host: String, port: Int, path: String): String = runCatching {
        socket(host, port, 1_500).use { socket ->
            socket.soTimeout = 1_500
            socket.getOutputStream().write("GET $path HTTP/1.0\r\nHost: $host\r\nConnection: close\r\n\r\n".toByteArray())
            val body = StringBuilder()
            val reader = socket.getInputStream().bufferedReader()
            val buffer = CharArray(4_096)
            while (body.length < 65_536) {
                val n = reader.read(buffer)
                if (n < 0) break
                body.append(buffer, 0, n)
            }
            body.toString()
        }
    }.getOrDefault("")

    private class PinnedTrust(private val pin: String) : X509TrustManager {
        @Volatile var mismatch = false

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            if (pin.isNotEmpty() && fingerprint(chain.first()) != pin) {
                mismatch = true
                throw CertificateException(PIN_CHANGED)
            }
        }

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
            throw CertificateException("Không dùng cho máy chủ.")

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    companion object {
        private const val CONNECT_MS = 4_000
        private const val HANDSHAKE_MS = 8_000
        private const val PIN_CHANGED = "TV này khác với lần ghép đôi trước. Nếu bạn vừa khôi phục TV, hãy xóa rồi thêm lại."

        fun fingerprint(cert: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(cert.encoded).toHex()
    }
}

class TlsLink(val socket: SSLSocket, val certificate: X509Certificate, val pin: String)

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

internal fun String.hexToBytes(): ByteArray? =
    if (length % 2 != 0 || any { it.digitToIntOrNull(16) == null }) null else chunked(2).map { it.toInt(16).toByte() }.toByteArray()
