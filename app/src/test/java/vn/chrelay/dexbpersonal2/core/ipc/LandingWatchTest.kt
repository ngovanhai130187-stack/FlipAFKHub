package vn.chrelay.dexbpersonal2.core.ipc

import org.junit.Assert.assertEquals
import org.junit.Test
import vn.chrelay.dexbpersonal2.core.ipc.LandingWatch.Step

class LandingWatchTest {
    @Test
    fun landsOnlyWhenItStays() {
        val watch = LandingWatch()
        assertEquals(Step.WAIT, watch.onSeen(0, onDesktop = true, elsewhere = false))
        assertEquals(Step.WAIT, watch.onSeen(100, onDesktop = false, elsewhere = false))
        assertEquals(Step.WAIT, watch.onSeen(500, onDesktop = true, elsewhere = false))
        assertEquals(Step.LANDED, watch.onSeen(900, onDesktop = true, elsewhere = false))
    }

    @Test
    fun pullsScreenThatOpenedOnPhone() {
        val watch = LandingWatch()
        assertEquals(Step.WAIT, watch.onSeen(0, onDesktop = false, elsewhere = true))
        assertEquals(Step.PULL, watch.onSeen(300, onDesktop = false, elsewhere = true))
        assertEquals(Step.WAIT, watch.onSeen(700, onDesktop = false, elsewhere = true))
        assertEquals(Step.WAIT, watch.onSeen(800, onDesktop = true, elsewhere = false))
        assertEquals(Step.LANDED, watch.onSeen(1_200, onDesktop = true, elsewhere = false))
    }

    @Test
    fun stopsPullingWhenRefused() {
        val watch = LandingWatch()
        val steps = (0L..10_000L step 100L).map { watch.onSeen(it, onDesktop = false, elsewhere = true) }
        assertEquals(3, steps.count { it == Step.PULL })
    }

    @Test
    fun closedByUserIsNotAFailure() {
        val watch = LandingWatch()
        assertEquals(Step.WAIT, watch.onSeen(0, onDesktop = true, elsewhere = false))
        assertEquals(Step.WAIT, watch.onSeen(1_000, onDesktop = false, elsewhere = false))
        assertEquals(Step.GONE, watch.onSeen(1_300, onDesktop = false, elsewhere = false))
        // Chưa từng thấy thì vẫn chờ, không coi là đã đóng.
        assertEquals(Step.WAIT, LandingWatch().onSeen(5_000, onDesktop = false, elsewhere = false))
    }
}
