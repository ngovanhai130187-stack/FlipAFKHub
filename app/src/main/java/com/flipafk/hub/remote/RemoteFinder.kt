package com.flipafk.hub.remote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.SocketTimeoutException

data class FoundTv(val kind: RemoteKind, val name: String, val host: String)

/** Dò TV và bộ phát hồng ngoại trong mạng Wi-Fi. Chỉ chạy khi người dùng bấm tìm. */
class RemoteFinder(context: Context, private val net: LocalNet) {

    private val nsd = context.applicationContext.getSystemService(NsdManager::class.java)
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)

    /** Tìm trong [SCAN_MS]; mỗi thiết bị thấy được sẽ gọi [onTv] hoặc [onHub] một lần. Các hàm đó được gọi ở luồng nền. */
    suspend fun scan(onTv: (FoundTv) -> Unit, onHub: (HubInfo) -> Unit) = withContext(Dispatchers.IO) {
        val lock = wifi.createMulticastLock("pixdesk:remote").apply { setReferenceCounted(false) }
        val seen = java.util.Collections.synchronizedSet(HashSet<String>())
        fun tv(found: FoundTv) {
            if (seen.add("${found.kind} ${found.host}")) onTv(found)
        }
        try {
            lock.acquire()
            coroutineScope {
                launch { runCatching { browse("_androidtvremote2._tcp.", RemoteKind.ANDROID_TV, ::tv) } }
                launch { runCatching { browse("_samsungmsf._tcp.", RemoteKind.SAMSUNG, ::tv) } }
                launch { runCatching { searchSsdp(::tv) } }
                launch { runCatching { searchHubs { if (seen.add("hub ${it.mac}")) onHub(it) } } }
            }
        } finally {
            runCatching { lock.release() }
        }
    }

    private suspend fun browse(type: String, kind: RemoteKind, onTv: (FoundTv) -> Unit) {
        val names = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) { names.trySend(info) }
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, code: Int) { names.close() }
            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
        }
        nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
        try {
            withTimeoutOrNull(SCAN_MS) {
                for (info in names) {
                    val host = resolve(info) ?: continue
                    onTv(FoundTv(kind, info.serviceName.orEmpty().ifBlank { kind.label }, host))
                }
            }
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
    }

    /** Android chỉ phân giải được từng tên một, nên phải chờ xong tên này mới tới tên sau. */
    @Suppress("DEPRECATION")
    private suspend fun resolve(info: NsdServiceInfo): String? {
        val answer = CompletableDeferred<String?>()
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, code: Int) { answer.complete(null) }
            override fun onServiceResolved(info: NsdServiceInfo) { answer.complete(info.host?.hostAddress) }
        })
        return withTimeoutOrNull(3_000L) { answer.await() }
    }

    private suspend fun searchSsdp(onTv: (FoundTv) -> Unit) {
        net.datagram().use { socket ->
            socket.soTimeout = 400
            val group = InetAddress.getByName("239.255.255.250")
            val targets = listOf(
                "urn:lge-com:service:webos-second-screen:1" to RemoteKind.LG,
                "urn:samsung.com:device:RemoteControlReceiver:1" to RemoteKind.SAMSUNG
            )
            val end = System.nanoTime() + SCAN_MS * 1_000_000L
            var round = 0
            while (System.nanoTime() < end) {
                if (round++ % 5 == 0) for ((target, _) in targets) {
                    val ask = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: $target\r\n\r\n".toByteArray()
                    runCatching { socket.send(DatagramPacket(ask, ask.size, group, 1900)) }
                }
                val packet = DatagramPacket(ByteArray(4_096), 4_096)
                try {
                    socket.receive(packet)
                } catch (e: SocketTimeoutException) {
                    delay(50L)
                    continue
                }
                val text = String(packet.data, 0, packet.length)
                val kind = targets.firstOrNull { it.first in text }?.second ?: continue
                val host = packet.address.hostAddress ?: continue
                onTv(FoundTv(kind, friendlyName(host, text) ?: kind.label, host))
            }
        }
    }

    private fun friendlyName(host: String, answer: String): String? {
        val location = LOCATION.find(answer) ?: return null
        val page = net.fetch(host, location.groupValues[1].toIntOrNull() ?: return null, location.groupValues[2].ifEmpty { "/" })
        return NAME.find(page)?.groupValues?.get(1)?.trim()?.take(60)?.ifEmpty { null }
    }

    private suspend fun searchHubs(onHub: (HubInfo) -> Unit) {
        net.datagram().use { socket ->
            socket.soTimeout = 400
            val own = net.ownAddress()?.address ?: ByteArray(4)
            val end = System.nanoTime() + SCAN_MS * 1_000_000L
            var round = 0
            while (System.nanoTime() < end) {
                if (round++ % 4 == 0) {
                    val hello = Broadlink.hello(localIp = own, port = socket.localPort)
                    for (target in net.broadcasts()) runCatching {
                        socket.send(DatagramPacket(hello, hello.size, target, Broadlink.PORT))
                    }
                }
                val packet = DatagramPacket(ByteArray(1_024), 1_024)
                try {
                    socket.receive(packet)
                } catch (e: SocketTimeoutException) {
                    delay(50L)
                    continue
                }
                val host = packet.address.hostAddress ?: continue
                Broadlink.parseHello(packet.data.copyOf(packet.length), host)
                    ?.takeIf { Broadlink.isRemoteHub(it.type) }
                    ?.let(onHub)
            }
        }
    }

    companion object {
        const val SCAN_MS = 7_000L
        private val LOCATION = Regex("(?im)^LOCATION:\\s*http://[^:/\\s]+:(\\d+)(/\\S*)?")
        private val NAME = Regex("<friendlyName>([^<]+)</friendlyName>")
    }
}
