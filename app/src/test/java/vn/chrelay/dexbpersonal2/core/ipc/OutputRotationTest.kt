package vn.chrelay.dexbpersonal2.core.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OutputRotationTest {

    private val commands = ArrayList<String>()
    private val rotations = hashMapOf(0 to 0, 7 to 0)
    private var systemObeys = true

    private val rotation = OutputRotation(
        runShell = { args ->
            commands.add(args.drop(1).joinToString(" "))
            if (systemObeys && args[4] == "lock") rotations[args[3].toInt()] = args[5].toInt()
            ""
        },
        rotationOf = { rotations[it] },
        sleep = {}
    )

    @Test
    fun portrait_rotatesOnlyTheExternalDisplay() {
        rotation.apply(7, 90)
        assertEquals(listOf("user-rotation -d 7 lock 1"), commands)
        assertEquals(1, rotations[7])
        assertEquals(0, rotations[0])
    }

    @Test
    fun originalOrientation_doesNotTouchDisplayAlreadyThere() {
        rotation.apply(7, 0)
        rotation.restore()
        assertEquals(emptyList<String>(), commands)
    }

    @Test
    fun restore_returnsDisplayToOriginalOnceEvenIfRotationSurvivedFromEarlierSession() {
        rotations[7] = 3
        rotation.apply(7, 270)
        rotation.restore()
        rotation.restore()
        assertEquals(listOf("user-rotation -d 7 lock 0", "user-rotation -d 7 free"), commands)
        assertEquals(0, rotations[7])
    }

    @Test
    fun systemIgnoringCommand_isReportedAndUndone() {
        systemObeys = false
        assertThrows(IllegalStateException::class.java) { rotation.apply(7, 90) }
        assertEquals("user-rotation -d 7 free", commands.last())
    }

    @Test
    fun reapply_onlyForRequestedDisplay() {
        rotation.apply(7, 90)
        rotations[7] = 0
        commands.clear()
        rotation.reapply(8)
        assertEquals(emptyList<String>(), commands)
        rotation.reapply(7)
        assertEquals(1, rotations[7])
    }

    @Test
    fun phoneDisplay_isRefused() {
        assertThrows(IllegalArgumentException::class.java) { rotation.apply(0, 90) }
        assertEquals(emptyList<String>(), commands)
    }
}
