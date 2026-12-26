package com.flipafk.hub.cover

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePressPolicyTest {

    @Test
    fun singlePressReturnsToPixdesk() {
        val policy = HomePressPolicy()
        assertEquals(HomePressPolicy.Action.RETURN_TO_PIXDESK, policy.onPress(10_000L))
        assertEquals(HomePressPolicy.Action.RETURN_TO_PIXDESK, policy.onPress(20_000L))
    }

    @Test
    fun secondQuickPressStaysOnSamsungCover() {
        val policy = HomePressPolicy()
        policy.onPress(10_000L)
        assertEquals(HomePressPolicy.Action.SAME_PRESS, policy.onPress(10_100L))
        assertEquals(HomePressPolicy.Action.STAY_ON_SAMSUNG, policy.onPress(11_500L))
    }

    @Test
    fun handledPressIsNotCountedTwice() {
        val policy = HomePressPolicy()
        assertFalse(policy.handledRecently(10_000L))
        policy.onPress(10_000L)
        assertTrue(policy.handledRecently(10_900L))
        assertFalse(policy.handledRecently(13_000L))
    }
}
