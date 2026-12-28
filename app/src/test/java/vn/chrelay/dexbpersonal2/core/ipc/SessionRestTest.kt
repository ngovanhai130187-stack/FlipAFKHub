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
        val limit = SessionRest.limitMs(15)
        val long = 16 * 60_000L
        assertTrue(SessionRest.shouldRest(long, limit, playing = false, held = false))
        assertFalse(SessionRest.shouldRest(long, limit, playing = true, held = false))
        assertFalse(SessionRest.shouldRest(long, limit, playing = false, held = true))
        assertFalse(SessionRest.shouldRest(long, SessionRest.limitMs(0), playing = false, held = false))
        assertFalse(SessionRest.shouldRest(null, limit, playing = false, held = false))
        assertFalse(SessionRest.shouldRest(60_000L, limit, playing = false, held = false))
    }

    @Test
    fun phoneSettingLeavesSleepToAndroid() {
        assertEquals(null, SessionRest.limitMs(DesktopSessionOptions.REST_LIKE_PHONE))
        assertEquals(-1, DesktopSessionOptions.decode(DesktopSessionOptions(restMinutes = -1).encode()).restMinutes)
    }

    @Test
    fun findsWhoKeepsScreenOn() {
        val dump = """
              SCREEN_BRIGHT_WAKE_LOCK        'WindowManager/displayId:0' ON_AFTER_RELEASE ACQ=-3s (uid=1000 pid=1500 ws=WorkSource{10345})
              SCREEN_DIM_WAKE_LOCK           'pixdesk:dex' ACQ=-9s (uid=2000 pid=77)
              SCREEN_BRIGHT_WAKE_LOCK        'old' DISABLED ACQ=-9s (uid=10999 pid=78)
              PARTIAL_WAKE_LOCK              'audio' ACQ=-9s (uid=1041 pid=79)
        """
        assertEquals(setOf(10345, 2000), SessionRest.screenHolderUids(dump))
    }

    @Test
    fun appsKeepingScreenOnAreRespected() {
        val own = "  SCREEN_DIM_WAKE_LOCK           'pixdesk:dex' ACQ=-5s (uid=2000 pid=1)"
        assertFalse(SessionRest.screenHeldByApp(own, "pixdesk:dex"))
        assertFalse(SessionRest.screenHeldByApp("$own\n  PARTIAL_WAKE_LOCK 'audio' ACQ=-1s", "pixdesk:dex"))
        assertTrue(SessionRest.screenHeldByApp("$own\n  SCREEN_BRIGHT_WAKE_LOCK        'WindowManager/displayId:5' ACQ=-1s", "pixdesk:dex"))
        assertFalse(SessionRest.screenHeldByApp("  SCREEN_BRIGHT_WAKE_LOCK 'WindowManager' DISABLED ACQ=-1s", "pixdesk:dex"))
    }

    @Test
    fun restMinutesTravelWithOptions() {
        assertEquals(30, DesktopSessionOptions.decode(DesktopSessionOptions(restMinutes = 30).encode()).restMinutes)
        assertEquals(0, DesktopSessionOptions.decode("{}").restMinutes)
    }
}
