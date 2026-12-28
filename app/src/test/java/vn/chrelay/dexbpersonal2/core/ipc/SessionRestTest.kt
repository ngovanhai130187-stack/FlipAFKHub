package vn.chrelay.dexbpersonal2.core.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionRestTest {

    @Test
    fun readsMostRecentActivityOfAllDisplayGroups() {
        val dump = """
            mLastUserActivityTime=1702345
            Display Group User Activity:
              displayGroupId=0
              lastUserActivityTime=812345 (900000 ms ago)
              lastUserActivityTimeNoChangeLights=1 (1700000 ms ago)
              displayGroupId=3
              lastUserActivityTime=1702345 (10000 ms ago)
        """
        assertEquals(10_000L, SessionRest.idleMs(dump))
        assertEquals(0L, SessionRest.idleMs("lastUserActivityTime=55 (now)"))
        assertNull(SessionRest.idleMs("mWakefulness=Awake"))
    }

    @Test
    fun restsOnlyWhenTrulyUnused() {
        val long = 16 * 60_000L
        assertTrue(SessionRest.shouldRest(long, 15, playing = false, driving = false))
        assertFalse(SessionRest.shouldRest(long, 15, playing = true, driving = false))
        assertFalse(SessionRest.shouldRest(long, 15, playing = false, driving = true))
        assertFalse(SessionRest.shouldRest(long, 0, playing = false, driving = false))
        assertFalse(SessionRest.shouldRest(null, 15, playing = false, driving = false))
        assertFalse(SessionRest.shouldRest(60_000L, 15, playing = false, driving = false))
    }

    @Test
    fun restMinutesTravelWithOptions() {
        assertEquals(30, DesktopSessionOptions.decode(DesktopSessionOptions(restMinutes = 30).encode()).restMinutes)
        assertEquals(0, DesktopSessionOptions.decode("{}").restMinutes)
    }
}
