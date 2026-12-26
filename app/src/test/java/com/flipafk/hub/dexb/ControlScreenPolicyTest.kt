package com.flipafk.hub.dexb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ControlScreenPolicyTest {

    @Test
    fun openPhoneUsesInnerScreen() {
        assertEquals(0, ControlScreenPolicy.pick(innerOn = true, coverId = null))
        assertEquals(0, ControlScreenPolicy.pick(innerOn = true, coverId = 1))
    }

    @Test
    fun foldedPhoneUsesCoverScreen() {
        assertEquals(1, ControlScreenPolicy.pick(innerOn = false, coverId = 1))
    }

    @Test
    fun waitsWhenBothScreensAreOff() {
        assertNull(ControlScreenPolicy.pick(innerOn = false, coverId = null))
    }
}
