package com.flipafk.hub.driving

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveAwakePolicyTest {
    private val minute = 60_000L

    @Test
    fun parkedCarLetsScreenSleep() {
        val policy = DriveAwakePolicy()
        assertFalse(policy.onTick(0, moving = false, routeActive = false))
        policy.onTick(minute, moving = true, routeActive = false)
        assertTrue(policy.onTick(minute + 15_000L, moving = true, routeActive = false))
        assertTrue(policy.onTick(4 * minute, moving = false, routeActive = false))
        assertFalse(policy.onTick(7 * minute, moving = false, routeActive = false))
    }

    @Test
    fun gpsJitterIndoorsDoesNotHoldScreen() {
        val policy = DriveAwakePolicy()
        assertFalse(policy.onTick(0, moving = true, routeActive = false))
        assertFalse(policy.onTick(3_000L, moving = false, routeActive = false))
        assertFalse(policy.onTick(20_000L, moving = true, routeActive = false))
    }

    @Test
    fun forgottenRouteDoesNotHoldForever() {
        val policy = DriveAwakePolicy()
        assertTrue(policy.onTick(0, moving = false, routeActive = true))
        assertTrue(policy.onTick(9 * minute, moving = false, routeActive = true))
        assertFalse(policy.onTick(11 * minute, moving = false, routeActive = true))
    }
}
