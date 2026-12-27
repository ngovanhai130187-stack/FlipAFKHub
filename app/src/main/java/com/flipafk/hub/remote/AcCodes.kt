package com.flipafk.hub.remote

enum class AcMode(val label: String) { AUTO("Tự động"), COOL("Lạnh"), DRY("Hút ẩm"), FAN("Quạt"), HEAT("Sưởi") }
enum class AcFan(val label: String) { AUTO("Tự động"), LOW("Nhẹ"), MEDIUM("Vừa"), HIGH("Mạnh") }

/** Điều khiển máy lạnh gửi trọn trạng thái ở mỗi lần bấm, nên phải nhớ cả bốn mục. */
data class AcState(
    val on: Boolean = false,
    val mode: AcMode = AcMode.COOL,
    val temperature: Int = 26,
    val fan: AcFan = AcFan.AUTO
) {
    companion object {
        const val MIN_TEMP = 17
        const val MAX_TEMP = 30
    }
}

/**
 * Lệnh hồng ngoại 38 kHz của vài hãng máy lạnh: dãy thời gian bật/tắt tính bằng micro giây.
 * Mỗi hãng có nhiều đời điều khiển, nên máy không phản hồi thì người dùng chuyển sang học lệnh từ điều khiển gốc.
 */
enum class AcBrand(val id: String, val label: String) {
    DAIKIN("daikin", "Daikin") {
        override fun encode(state: AcState): IntArray {
            val mode = when (state.mode) {
                AcMode.AUTO -> 0x10
                AcMode.DRY -> 0x20
                AcMode.COOL -> 0x30
                AcMode.HEAT -> 0x40
                AcMode.FAN -> 0x60
            }
            val temp = when (state.mode) {
                AcMode.DRY -> 0x80
                AcMode.FAN -> 0xC0
                AcMode.HEAT -> state.temperature.coerceIn(14, 28) * 2 - 20
                AcMode.COOL -> state.temperature.coerceIn(18, 32) * 2 - 20
                AcMode.AUTO -> state.temperature.coerceIn(18, 29) * 2 - 20
            }
            val fan = when (state.fan) {
                AcFan.AUTO -> 0x0A
                AcFan.LOW -> 0x03
                AcFan.MEDIUM -> 0x05
                AcFan.HIGH -> 0x07
            }
            val tail = intArrayOf(0x11, 0xDA, 0x27, 0x00, 0xD3, 0x11, 0, 0, 0, 0x1E, 0x0A, 0x08, 0)
            tail[5] = mode or if (state.on) 1 else 0
            tail[9] = temp
            tail[10] = fan
            tail[12] = tail.sum() and 0xFF
            return IrPulses(bitMark = 391, one = 1725, zero = 667).apply {
                pair(5050, 2100)
                intArrayOf(0x11, 0xDA, 0x27, 0xF0, 0x0D, 0x00, 0x0F).forEach(::byteLsb)
                pair(391, 30_000)
                pair(5050, 2100)
                tail.forEach(::byteLsb)
                end()
            }.toArray()
        }
    },
    GREE("gree", "Gree") {
        override fun encode(state: AcState): IntArray {
            val mode = when (state.mode) {
                AcMode.AUTO -> 0
                AcMode.COOL -> 1
                AcMode.DRY -> 2
                AcMode.FAN -> 3
                AcMode.HEAT -> 4
            }
            val data = IntArray(8)
            data[0] = (state.fan.ordinal shl 4) or mode or if (state.on) 0x08 else 0
            data[1] = state.temperature.coerceIn(16, 30) - 16
            data[2] = 0x60
            data[3] = 0x50
            data[5] = 0x40
            return IrPulses(bitMark = 620, one = 1600, zero = 540).apply {
                train(data)
                data[3] = 0x70
                data[5] = 0
                train(data)
                end()
            }.toArray()
        }

        private fun IrPulses.train(data: IntArray) {
            data[7] = (((0..3).sumOf { data[it] and 0x0F } + (4..6).sumOf { data[it] shr 4 } + 0x0A) and 0x0F) shl 4
            pair(9000, 4000)
            for (i in 0..3) byteLsb(data[i])
            bit(false)
            bit(true)
            bit(false)
            pair(620, 19_000)
            for (i in 4..7) byteLsb(data[i])
            pair(620, 19_000)
        }
    },
    MIDEA("midea", "Midea") {
        override fun encode(state: AcState): IntArray {
            // Mã nhiệt độ của Midea theo thứ tự từ 17 độ, đã đảo bit vì gửi bit thấp trước.
            val temps = intArrayOf(0, 8, 12, 4, 6, 14, 10, 2, 3, 11, 9, 1, 5, 13)
            val fan = when (state.fan) {
                AcFan.AUTO -> 0x02
                AcFan.LOW -> 0x06
                AcFan.MEDIUM -> 0x05
                AcFan.HIGH -> 0x03
            }
            val mode = when (state.mode) {
                AcMode.AUTO -> 0x10
                AcMode.COOL -> 0x00
                AcMode.DRY -> 0x20
                AcMode.HEAT -> 0x30
                AcMode.FAN -> 0x20
            }
            val data = when {
                !state.on -> intArrayOf(0x4D, 0xDE, 0x07)
                state.mode == AcMode.FAN -> intArrayOf(0x4D, fan.inv() and 0xFF, mode or 0x07)
                else -> intArrayOf(0x4D, fan.inv() and 0xFF, mode or temps[state.temperature.coerceIn(17, 30) - 17])
            }
            return IrPulses(bitMark = 620, one = 1560, zero = 480).apply {
                repeat(2) { round ->
                    pair(4420, 4300)
                    data.forEach { byteLsb(it); byteLsb(it.inv() and 0xFF) }
                    if (round == 0) pair(620, 5100)
                }
                end()
            }.toArray()
        }
    },
    LG("lg", "LG") {
        override fun encode(state: AcState): IntArray {
            val word = if (!state.on) {
                0x88C005
            } else {
                val mode = when (state.mode) {
                    AcMode.COOL -> 0
                    AcMode.DRY -> 1
                    AcMode.FAN -> 2
                    AcMode.AUTO -> 3
                    AcMode.HEAT -> 4
                }
                val fan = when (state.fan) {
                    AcFan.LOW -> 0
                    AcFan.MEDIUM -> 2
                    AcFan.HIGH -> 4
                    AcFan.AUTO -> 5
                }
                0x880000 or (mode shl 8) or ((state.temperature.coerceIn(16, 30) - 15) shl 4) or fan
            }
            return IrPulses(bitMark = 550, one = 1600, zero = 550).apply {
                pair(8500, 4250)
                val sum = (0..3).sumOf { (word shr (it * 4)) and 0x0F } and 0x0F
                val full = (word shl 4) or sum
                for (shift in 27 downTo 0) bit((full shr shift) and 1 == 1)
                end()
            }.toArray()
        }
    };

    abstract fun encode(state: AcState): IntArray

    companion object {
        fun fromId(id: String): AcBrand? = entries.firstOrNull { it.id == id }
    }
}

/** Gom các đoạn bật (mark) và tắt (space) thành một dãy. */
private class IrPulses(private val bitMark: Int, private val one: Int, private val zero: Int) {
    private val out = ArrayList<Int>(300)

    fun pair(mark: Int, space: Int) {
        out.add(mark)
        out.add(space)
    }

    fun bit(high: Boolean) = pair(bitMark, if (high) one else zero)

    fun byteLsb(value: Int) {
        for (i in 0..7) bit((value shr i) and 1 == 1)
    }

    /** Xung chốt cuối cùng. */
    fun end() {
        if (out.last() < END_GAP) out.add(bitMark)
    }

    fun toArray(): IntArray = out.toIntArray()

    private companion object {
        const val END_GAP = 10_000
    }
}
