package vn.chrelay.dexbpersonal2.core.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopDumpsTest {

    private val home = "com.sec.android.app.launcher/com.honeyspace.dexservice.SecondaryLauncher"
    private val dump = """
        |ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)
        |Display #22 (activities from top to bottom):
        |  * Task{aa11 #40 type=standard A=10200:com.android.chrome U=0 visible=true}
        |    * Hist  #0: ActivityRecord{1f2 u0 com.android.chrome/com.google.android.apps.chrome.Main t40}
        |  * Task{bb22 #1 type=home U=0 visible=true}
        |    * Task{bb23 #41 type=home A=1000:x U=0}
        |      * Hist  #0: ActivityRecord{3c4 u0 $home t41}
        |
        |Display #2 (activities from top to bottom):
        |  * Task{cc33 #50 type=standard A=1:com.android.settings U=0}
        |    * Hist  #0: ActivityRecord{5d6 u0 com.android.settings/.Settings t50}
        |
        |ActivityTaskSupervisor state:
        |  Display: mDisplayId=0
        |  * Task{dd44 #1 type=home U=0}
        |    * Hist  #0: ActivityRecord{7e8 u0 com.sec.android.app.launcher/.Launcher t1}
    """.trimMargin()

    @Test
    fun homeIsReadFromTheRightDisplayOnly() {
        assertEquals(home, DesktopDumps.homeOnDisplay(dump, 22))
        // Màn cuối danh sách đang phản chiếu: không được mượn màn hình chính của điện thoại ở phần sau.
        assertNull(DesktopDumps.homeOnDisplay(dump, 2))
        assertNull(DesktopDumps.homeOnDisplay(dump, 3))
    }

    @Test
    fun hasActivityChecksDisplayAndPackage() {
        assertTrue(DesktopDumps.hasActivity(dump, 22, "com.android.chrome"))
        assertFalse(DesktopDumps.hasActivity(dump, 2, "com.android.chrome"))
    }

    @Test
    fun deskStateReadsOneDisplayBlock() {
        val shell = """
            Display #0:
              activeDesk=1
              Desk #1:
            Display #22:
              activeDesk=null
              Desk #7:
            activeTasksListeners=
        """.trimIndent()
        assertEquals(DeskState(1, 1), DesktopDumps.deskState(shell, 0))
        assertEquals(DeskState(7, -1), DesktopDumps.deskState(shell, 22))
        assertEquals(DeskState(-1, -1), DesktopDumps.deskState(shell, 5))
    }

    @Test
    fun largeMonitorsAreDrawnAt1080Lines() {
        assertEquals(DesktopSize(1920, 1080, false), DesktopDumps.desktopSize(1920, 1080))
        assertEquals(DesktopSize(1920, 1080, true), DesktopDumps.desktopSize(3840, 2160))
        assertEquals(DesktopSize(2580, 1080, true), DesktopDumps.desktopSize(3440, 1440))
    }

    @Test
    fun dpiAndVersionParsing() {
        assertEquals(160, DesktopDumps.desktopDpi("null"))
        assertEquals(200, DesktopDumps.desktopDpi("200"))
        assertEquals("8.5", DesktopDumps.oneUiName(80_500))
        assertEquals(home, DesktopDumps.resolvedComponent("priority=0 preferredOrder=0\n$home\n"))
        assertEquals("", DesktopDumps.resolvedComponent("No activity found"))
    }
}
