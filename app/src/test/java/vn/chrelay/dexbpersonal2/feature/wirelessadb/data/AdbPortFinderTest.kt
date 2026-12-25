package vn.chrelay.dexbpersonal2.feature.wirelessadb.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class AdbPortFinderTest {

    private val servers = mutableListOf<ServerSocket>()

    @After
    fun tearDown() = servers.forEach { it.close() }

    private fun serve(reply: String): Int {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).also { servers += it }
        thread(isDaemon = true) {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        val hello = ByteArray(24)
                        socket.getInputStream().read(hello)
                        if (String(hello, 0, 4) == "CNXN") socket.getOutputStream().write(reply.toByteArray())
                    }
                }
            }
        }
        return server.localPort
    }

    @Test
    fun recognizesWirelessDebuggingByItsTlsRequest() {
        assertTrue(AdbPortFinder.isWirelessAdb(serve("STLS" + "\u0000".repeat(20))))
    }

    @Test
    fun ignoresOtherServicesAndClosedPorts() {
        assertFalse(AdbPortFinder.isWirelessAdb(serve("HTTP/1.1 400")))
        assertFalse(AdbPortFinder.isWirelessAdb(serve("AUTH" + "\u0000".repeat(20))))
        val closed = ServerSocket(0).use { it.localPort }
        assertFalse(AdbPortFinder.isWirelessAdb(closed))
        assertFalse(AdbPortFinder.isWirelessAdb(0))
    }

    @Test
    fun findsThePortInTheWholeRange() {
        serve("HTTP/1.1 400")
        val port = serve("STLS" + "\u0000".repeat(20))
        assertEquals(port, AdbPortFinder.scan())
    }

    @Test
    fun stopsWhenAnotherSearchAlreadySucceeded() {
        serve("STLS" + "\u0000".repeat(20))
        assertEquals(0, AdbPortFinder.scan { true })
    }
}
