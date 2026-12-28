package com.flipafk.hub.cover

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverRotationCommandsTest {

    @Test
    fun turnsOnlyTheCover() {
        assertEquals(
            "wm fixed-to-user-rotation -d 1 enabled; wm user-rotation -d 1 lock 2",
            CoverRotationCommands.turn(1, 180)
        )
        assertThrows(IllegalArgumentException::class.java) { CoverRotationCommands.turn(0, 180) }
        assertThrows(IllegalArgumentException::class.java) { CoverRotationCommands.turn(1, 45) }
    }

    @Test
    fun resetGoesBackToNaturalDirection() {
        val command = CoverRotationCommands.reset(1)
        assertTrue("lock 0" in command && "free" in command && "default" in command)
    }
}
