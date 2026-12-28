package com.flipafk.hub.driving

import com.flipafk.hub.fold.DisplayChangeFilter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionGateTest {

    @Test
    fun gpsJumpsDoNotCountAsDriving() {
        val gate = MotionGate(10)
        var now = 0L
        for (speed in listOf(0, 25, 30, 0, 14, 0, 40, 12, 0)) {
            now += 1_000L
            assertFalse(gate.onTick(now, speed))
        }
    }

    @Test
    fun steadySpeedLocksAndShortStopKeepsLock() {
        val gate = MotionGate(10)
        for (t in 0L..4L) gate.onTick(t * 1_000L, 20)
        assertTrue(gate.moving)
        assertTrue(gate.onTick(5_000L, 0))
        assertTrue(gate.onTick(6_000L, 20))
        for (t in 7L..11L) gate.onTick(t * 1_000L, 0)
        assertFalse(gate.moving)
    }

    @Test
    fun repeatedDisplayEventsAreDropped() {
        val filter = DisplayChangeFilter()
        assertTrue(filter.accept(0, "on"))
        assertFalse(filter.accept(0, "on"))
        assertTrue(filter.accept(1, "on"))
        assertTrue(filter.accept(0, "off"))
    }
}
