package com.flipafk.hub.remote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.util.Calendar
import java.util.TimeZone
import kotlin.concurrent.thread

class RemoteCodesTest {

    private fun hash(values: Iterable<Int>) = values.fold(17) { h, v -> h * 31 + v }

    /** Mọi chế độ, 18 tới 28 độ, mọi mức quạt; so với thư viện hvac_ir 0.7. */
    private fun allStates(brand: AcBrand, on: Boolean): Int =
        hash(AcMode.entries.flatMap { mode ->
            (18..28).flatMap { temp -> AcFan.entries.map { fan -> hash(brand.encode(AcState(on, mode, temp, fan)).asIterable()) } }
        })

    @Test
    fun airConditionerCodesMatchReferenceLibrary() {
        assertEquals(530574355, allStates(AcBrand.DAIKIN, true))
        assertEquals(728406939, allStates(AcBrand.DAIKIN, false))
        assertEquals(-2019085247, allStates(AcBrand.GREE, true))
        assertEquals(788994625, allStates(AcBrand.GREE, false))
        assertEquals(609123281, allStates(AcBrand.MIDEA, true))
        assertEquals(-269444143, allStates(AcBrand.MIDEA, false))
    }

    @Test
    fun lgCodeMatchesKnownRemote() {
        fun word(state: AcState) = AcBrand.LG.encode(state).toList().drop(2).chunked(2).filter { it.size == 2 }
            .fold(0) { value, (_, space) -> (value shl 1) or if (space > 1_000) 1 else 0 }
        assertEquals(0x880094D, word(AcState(true, AcMode.COOL, 24, AcFan.HIGH)))
        assertEquals(0x88C0051, word(AcState(on = false)))
    }

    @Test
    fun broadlinkPacketsMatchReferenceLibrary() {
        val pulses = intArrayOf(9000, 4500, 560, 1690, 560, 100_000)
        val packet = Broadlink.pulsesToPacket(pulses)
        assertEquals("26000a0000011289113311000be5", packet.toHex())
        assertArrayEquals(intArrayOf(8998, 4499, 558, 1674, 558, 99_997), Broadlink.packetToPulses(packet))

        val frame = Broadlink.frame(
            0x520B, 0x6A, 0x8123, "a1b2c3d4e5f6".hexToBytes()!!, 0x01020304, Broadlink.startKey(),
            "0c0002000000260006000001128911".hexToBytes()!!
        )
        // Phần đầu gói: loại máy, lệnh, số thứ tự, MAC đảo ngược và mã phiên.
        assertEquals("0b526a002381f6e5d4c3b2a104030201", frame.copyOfRange(0x24, 0x34).toHex())
        assertEquals(0, (frame.size - 0x38) % 16)
    }

    @Test
    fun broadlinkFrameIsByteExact() {
        val code = byteArrayOf(0x26, 0, 4, 0) + "0001128911".hexToBytes()!!
        code[2] = 5
        val payload = byteArrayOf((code.size + 4).toByte(), 0, 2, 0, 0, 0) + code
        val frame = Broadlink.frame(0x520B, 0x6A, 0x8123, "a1b2c3d4e5f6".hexToBytes()!!, 0x01020304, Broadlink.startKey(), payload)
        assertEquals(
            "5aa5aa555aa5aa5500000000000000000000000000000000000000000000000073d200000b526a002381f6e5d4c3b2a1" +
                "0403020196bf00005bb623128dce7d70c29599977348a0c9",
            frame.toHex()
        )
    }

    @Test
    fun broadlinkGreeting() {
        val sunday = Calendar.getInstance(TimeZone.getTimeZone("GMT+7")).apply { clear(); set(2026, Calendar.DECEMBER, 27, 20, 50) }
        val hello = Broadlink.hello(sunday, byteArrayOf(192.toByte(), 168.toByte(), 1, 20), 4_000)
        assertEquals("07000000ea073214" + "1a071b0c", hello.copyOfRange(0x08, 0x14).toHex())
        assertEquals("1401a8c0a00f", hello.copyOfRange(0x18, 0x1E).toHex())

        val reply = ByteArray(0x80)
        reply[0x34] = 0x0B
        reply[0x35] = 0x52
        "f6e5d4c3b2a1".hexToBytes()!!.copyInto(reply, 0x3A)
        "Phòng khách".toByteArray().copyInto(reply, 0x40)
        assertEquals(HubInfo("192.168.1.9", "a1:b2:c3:d4:e5:f6", 0x520B, "Phòng khách", false), Broadlink.parseHello(reply, "192.168.1.9"))
        assertNull(Broadlink.parseHello(ByteArray(10), "x"))
    }

    @Test
    fun protobufRoundTrip() {
        val data = ProtoWriter().int(1, 300).int(2, -1).text(3, "Tivi").message(4) { int(1, 7) }.framed()
        val message = ProtoMessage.readFrame(data.inputStream())
        assertEquals(300, message.int(1))
        assertEquals(-1, message.int(2))
        assertEquals("Tivi", message.text(3))
        assertEquals(7, message.child(4)!!.int(1))
        assertEquals("08ac02", ProtoWriter().int(1, 300).toByteArray().toHex())
    }

    @Test
    fun webSocketTalksToServer() {
        ServerSocket(0).use { server ->
            var heard = ""
            val tv = thread {
                server.accept().use { socket ->
                    val input = socket.getInputStream()
                    val request = StringBuilder()
                    while (!request.endsWith("\r\n\r\n")) request.append(input.read().toChar())
                    val key = Regex("Sec-WebSocket-Key: (.+)\r\n").find(request)!!.groupValues[1]
                    val out = socket.getOutputStream()
                    out.write(
                        "HTTP/1.1 101 Switching Protocols\r\nsec-websocket-accept: ${MiniWebSocket.acceptFor(key)}\r\n\r\n".toByteArray()
                    )
                    // Ping rồi một tin nhắn bị cắt làm hai.
                    out.write(byteArrayOf(0x89.toByte(), 0, 0x01, 2, 'h'.code.toByte(), 'i'.code.toByte(), 0x80.toByte(), 1, '!'.code.toByte()))
                    out.flush()
                    assertEquals(0x8A, input.read())
                    repeat(5) { input.read() }
                    assertEquals(0x81, input.read())
                    assertEquals(0x80 or 126, input.read())
                    val size = (input.read() shl 8) or input.read()
                    val mask = ByteArray(4) { input.read().toByte() }
                    heard = String(ByteArray(size) { (input.read() xor mask[it and 3].toInt()).toByte() })
                }
            }
            val client = MiniWebSocket.open(Socket("127.0.0.1", server.localPort), "127.0.0.1", server.localPort, "/api")
            assertEquals("hi!", client.receive())
            client.send("a".repeat(300))
            tv.join(5_000)
            assertEquals("a".repeat(300), heard)
            assertNull(client.receive())
        }
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", MiniWebSocket.acceptFor("dGhlIHNhbXBsZSBub25jZQ=="))
    }

    @Test
    fun androidTvPairingCode() {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val phone = keys.generateKeyPair().public as RSAPublicKey
        val tv = keys.generateKeyPair().public as RSAPublicKey
        fun hex(key: RSAPublicKey) = (key.modulus.toString(16) + "0" + key.publicExponent.toString(16)).hexToBytes()!!
        val secret = MessageDigest.getInstance("SHA-256").digest(hex(phone) + hex(tv) + byteArrayOf(0x4F, 0x5A))
        val check = "%02X".format(secret[0])
        assertArrayEquals(secret, AndroidTvLink.pairingSecret(phone, tv, check + "4F5A"))
        assertNull(AndroidTvLink.pairingSecret(phone, tv, "%02X".format((secret[0] + 1) and 0xFF) + "4F5A"))
        assertNull(AndroidTvLink.pairingSecret(phone, tv, "12"))
        assertNull(AndroidTvLink.pairingSecret(phone, tv, "ZZZZZZ"))
    }

    @Test
    fun devicesSurviveSaving() {
        val devices = listOf(
            RemoteDevice("1", RemoteKind.SAMSUNG, "TV", "192.168.1.5", token = "t", pin = "p", mac = "aa:bb"),
            RemoteDevice("2", RemoteKind.AIR_CONDITIONER, "Máy lạnh", acBrand = "daikin", ac = AcState(true, AcMode.DRY, 20, AcFan.LOW), codes = mapOf("ON" to "2600"))
        )
        assertEquals(devices, RemoteDevice.listFromJson(RemoteDevice.listToJson(devices)))
        assertTrue(RemoteDevice.listFromJson("hỏng").isEmpty())
        assertNotNull(AcBrand.fromId("gree"))
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
}
