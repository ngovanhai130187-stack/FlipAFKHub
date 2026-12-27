package com.flipafk.hub.remote

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Kết nối WebSocket tối giản (RFC 6455) trên một socket đã mở sẵn, chỉ cho tin nhắn dạng chữ của TV. */
class MiniWebSocket private constructor(private val socket: Socket, private val input: DataInputStream) : Closeable {

    private val random = SecureRandom()

    fun send(text: String) = frame(OP_TEXT, text.toByteArray())

    /** Chờ tin nhắn kế tiếp; `null` khi TV đã đóng kết nối. */
    fun receive(): String? {
        val message = ByteArrayOutputStream()
        while (true) {
            val head = input.read()
            if (head < 0) return null
            val second = input.readUnsignedByte()
            var size = (second and 0x7F).toLong()
            if (size == 126L) size = input.readUnsignedShort().toLong() else if (size == 127L) size = input.readLong()
            if (size !in 0..MAX_MESSAGE || message.size() + size > MAX_MESSAGE) throw IOException("Tin nhắn của TV quá lớn.")
            val mask = if (second and 0x80 != 0) ByteArray(4).also(input::readFully) else null
            val body = ByteArray(size.toInt()).also(input::readFully)
            mask?.let { for (i in body.indices) body[i] = (body[i].toInt() xor it[i and 3].toInt()).toByte() }
            when (head and 0x0F) {
                OP_CONTINUE, OP_TEXT, OP_BINARY -> {
                    message.write(body)
                    if (head and FIN != 0) return message.toString(Charsets.UTF_8.name())
                }
                OP_CLOSE -> return null
                OP_PING -> frame(OP_PONG, body)
            }
        }
    }

    @Synchronized
    private fun frame(op: Int, body: ByteArray) {
        val out = ByteArrayOutputStream(body.size + 14)
        out.write(FIN or op)
        when {
            body.size < 126 -> out.write(0x80 or body.size)
            body.size < 65_536 -> {
                out.write(0x80 or 126)
                out.write(body.size ushr 8)
                out.write(body.size)
            }
            else -> {
                out.write(0x80 or 127)
                for (shift in 56 downTo 0 step 8) out.write((body.size.toLong() ushr shift).toInt())
            }
        }
        val mask = ByteArray(4).also(random::nextBytes)
        out.write(mask)
        for (i in body.indices) out.write(body[i].toInt() xor mask[i and 3].toInt())
        socket.getOutputStream().run {
            write(out.toByteArray())
            flush()
        }
    }

    override fun close() {
        runCatching { socket.close() }
    }

    companion object {
        private const val FIN = 0x80
        private const val OP_CONTINUE = 0
        private const val OP_TEXT = 1
        private const val OP_BINARY = 2
        private const val OP_CLOSE = 8
        private const val OP_PING = 9
        private const val OP_PONG = 10
        private const val MAX_MESSAGE = 4L * 1024 * 1024
        private const val GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        /** Bắt tay trên [socket]; ném lỗi khi máy kia không nhận WebSocket ở [path]. */
        fun open(socket: Socket, host: String, port: Int, path: String): MiniWebSocket {
            val nonce = ByteArray(16).also(SecureRandom()::nextBytes)
            val key = Base64.getEncoder().encodeToString(nonce)
            socket.getOutputStream().run {
                write(
                    ("GET $path HTTP/1.1\r\nHost: $host:$port\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                        "Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n").toByteArray()
                )
                flush()
            }
            val input = DataInputStream(socket.getInputStream().buffered())
            val status = line(input)
            var accept = ""
            while (true) {
                val header = line(input)
                if (header.isEmpty()) break
                if (header.startsWith("Sec-WebSocket-Accept:", ignoreCase = true)) accept = header.substringAfter(':').trim()
            }
            if (status.split(' ').getOrNull(1) != "101") throw IOException("TV từ chối kết nối ($status).")
            if (accept != acceptFor(key)) throw IOException("TV trả lời không đúng chuẩn WebSocket.")
            return MiniWebSocket(socket, input)
        }

        internal fun acceptFor(key: String): String =
            Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + GUID).toByteArray()))

        private fun line(input: DataInputStream): String {
            val text = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0) throw EOFException()
                if (c == '\n'.code) return text.toString().trimEnd('\r')
                if (text.length > 8_192) throw IOException("TV trả lời quá dài.")
                text.append(c.toChar())
            }
        }
    }
}
