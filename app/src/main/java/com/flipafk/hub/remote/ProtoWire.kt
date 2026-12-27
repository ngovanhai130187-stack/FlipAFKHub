package com.flipafk.hub.remote

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream

/** Ghi vừa đủ định dạng protobuf cho điều khiển Android TV: số nguyên, chuỗi, mảng byte và thông điệp lồng nhau. */
class ProtoWriter {
    private val out = ByteArrayOutputStream()

    fun int(field: Int, value: Int) = apply {
        varint((field shl 3).toLong())
        varint(value.toLong() and if (value < 0) -1L else 0xFFFFFFFFL)
    }

    fun bytes(field: Int, value: ByteArray) = apply {
        varint(((field shl 3) or 2).toLong())
        varint(value.size.toLong())
        out.write(value)
    }

    fun text(field: Int, value: String) = bytes(field, value.toByteArray())

    fun message(field: Int, build: ProtoWriter.() -> Unit) = bytes(field, ProtoWriter().apply(build).toByteArray())

    fun toByteArray(): ByteArray = out.toByteArray()

    /** Kèm độ dài ở đầu, đúng như cách gửi qua kết nối. */
    fun framed(): ByteArray {
        val body = toByteArray()
        return ProtoWriter().apply { varint(body.size.toLong()); out.write(body) }.toByteArray()
    }

    private fun varint(value: Long) {
        var rest = value
        while (rest and 0x7FL.inv() != 0L) {
            out.write(((rest and 0x7F) or 0x80).toInt())
            rest = rest ushr 7
        }
        out.write(rest.toInt())
    }
}

/** Một thông điệp đã đọc: số ở [ints], còn chuỗi, mảng byte và thông điệp con ở [blobs]. Trùng số thì giữ cái sau. */
class ProtoMessage private constructor(private val ints: Map<Int, Long>, private val blobs: Map<Int, ByteArray>) {

    fun has(field: Int) = field in ints || field in blobs
    fun int(field: Int): Int = ints[field]?.toInt() ?: 0
    fun text(field: Int): String = blobs[field]?.toString(Charsets.UTF_8).orEmpty()
    fun child(field: Int): ProtoMessage? = blobs[field]?.let(::parse)

    companion object {
        private const val MAX_FRAME = 1 shl 20

        fun parse(data: ByteArray): ProtoMessage {
            val ints = HashMap<Int, Long>()
            val blobs = HashMap<Int, ByteArray>()
            val input = data.inputStream()
            while (input.available() > 0) {
                val key = varint(input).toInt()
                when (key and 7) {
                    0 -> ints[key ushr 3] = varint(input)
                    1 -> exactly(input, 8)
                    2 -> blobs[key ushr 3] = exactly(input, length(input))
                    5 -> exactly(input, 4)
                    else -> throw IllegalArgumentException("Kiểu dữ liệu ${key and 7} không hỗ trợ.")
                }
            }
            return ProtoMessage(ints, blobs)
        }

        fun readFrame(input: InputStream): ProtoMessage = parse(exactly(input, length(input)))

        private fun length(input: InputStream): Int =
            varint(input).also { require(it in 0..MAX_FRAME) { "Độ dài $it không hợp lệ." } }.toInt()

        private fun exactly(input: InputStream, size: Int): ByteArray {
            val data = ByteArray(size)
            var done = 0
            while (done < size) {
                val n = input.read(data, done, size - done)
                if (n < 0) throw EOFException()
                done += n
            }
            return data
        }

        private fun varint(input: InputStream): Long {
            var value = 0L
            for (shift in 0 until 64 step 7) {
                val b = input.read()
                if (b < 0) throw EOFException()
                value = value or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return value
            }
            throw IllegalArgumentException("Số nguyên quá dài.")
        }
    }
}
