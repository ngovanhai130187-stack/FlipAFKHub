package com.flipafk.hub.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenSleepCheckTest {
    @Test
    fun explainsWhyScreenStaysOn() {
        assertEquals("Tắt sau 30 giây không chạm", ScreenSleepCheck(30_000L, false, false, emptyList()).summary())
        val busy = ScreenSleepCheck(120_000L, powerSaving = true, chargingKeepsOn = true, holders = listOf("YouTube")).summary()
        assertTrue("2 phút" in busy && "Tiết kiệm pin" in busy && "khi sạc" in busy && "YouTube" in busy)
    }
}
