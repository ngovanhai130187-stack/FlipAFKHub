package com.flipafk.hub.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotTetheringTest {

    @Test
    fun `permission and carrier errors never switch Wi-Fi off`() {
        listOf(3, 11, 13, 14, 15).forEach { assertFalse("code $it", HotspotTethering.mayNeedWifiOff(it)) }
    }

    @Test
    fun `radio errors retry with Wi-Fi off`() {
        listOf(HotspotTethering.NO_ANSWER, 4, 5, 10).forEach { assertTrue("code $it", HotspotTethering.mayNeedWifiOff(it)) }
    }

    @Test
    fun `unknown errors keep their code for reports`() {
        assertEquals("Android báo lỗi 5 khi bật điểm truy cập.", HotspotTethering.describe(5))
    }
}
