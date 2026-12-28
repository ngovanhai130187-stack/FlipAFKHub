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
        assertTrue(policy.onTick(minute, moving = true, routeActive = false))
        assertTrue(policy.onTick(4 * minute, moving = false, routeActive = false))
        assertFalse(policy.onTick(7 * minute, moving = false, routeActive = false))
    }

    @Test
    fun forgottenRouteDoesNotHoldForever() {
        val policy = DriveAwakePolicy()
        assertTrue(policy.onTick(0, moving = false, routeActive = true))
        assertTrue(policy.onTick(29 * minute, moving = false, routeActive = true))
        assertFalse(policy.onTick(31 * minute, moving = false, routeActive = true))
        assertTrue(policy.onTick(32 * minute, moving = true, routeActive = true))
    }
}
