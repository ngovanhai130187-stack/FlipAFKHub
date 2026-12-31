package com.flipafk.hub.driving

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParkedFixFilterTest {
    private val lat = 10.7769
    private val lon = 106.7009
    /** Khoảng 1 mét theo vĩ độ. */
    private val meter = 1.0 / 111_320

    @Test
    fun gpsNoiseWhileParkedIsIgnored() {
        val filter = ParkedFixFilter()
        assertTrue(filter.accepts(0, lat, lon, 0, 5f))
        for (i in 1..50) assertFalse(filter.accepts(i * 1_000L, lat + meter * (i % 7), lon, 0, 5f))
    }

    @Test
    fun drivingIsNeverHeldBack() {
        val filter = ParkedFixFilter()
        for (i in 0..20) assertTrue(filter.accepts(i * 1_000L, lat + meter * i * 2, lon, 7, 5f))
    }

    @Test
    fun creepingAwayStillMovesTheCar() {
        val filter = ParkedFixFilter()
        assertTrue(filter.accepts(0, lat, lon, 0, 5f))
        assertFalse(filter.accepts(1_000, lat + meter * 5, lon, 2, 5f))
        assertTrue(filter.accepts(2_000, lat + meter * 10, lon, 2, 5f))
        // Sai số báo rất lớn cũng không giữ xe lại quá 25 mét.
        assertTrue(filter.accepts(3_000, lat + meter * 40, lon, 0, 300f))
    }

    @Test
    fun parkedCarStillRefreshesNowAndThen() {
        val filter = ParkedFixFilter()
        assertTrue(filter.accepts(0, lat, lon, 0, 5f))
        assertFalse(filter.accepts(59_000, lat, lon, 0, 5f))
        assertTrue(filter.accepts(60_000, lat, lon, 0, 5f))
        filter.reset()
        assertTrue(filter.accepts(61_000, lat, lon, 0, 5f))
    }
}
