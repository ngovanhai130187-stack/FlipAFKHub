package vn.chrelay.dexbpersonal2.core.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutputFrameTest {

    @Test
    fun wideDesktopInsideSquarerFrameLosesAQuarterOnBothAxes() {
        // TV 1920x1080 nhưng khung làm việc 1440x1080: ngang chiếm 1440/1920, dọc chiếm 810/1080.
        val area = OutputGeometry(layerStack = 2, width = 1440, height = 1080).fit(1920, 1080)
        assertEquals(0.75f, area.width / 1920f, 0.001f)
        assertEquals(0.75f, area.height / 1080f, 0.001f)
        assertFalse(DesktopDumps.sameShape(1440, 1080, 1920, 1080))
    }

    @Test
    fun framesOfTheSameShapeNeedNoFix() {
        assertTrue(DesktopDumps.sameShape(1920, 1080, 3840, 2160))
        assertTrue(DesktopDumps.sameShape(1366, 768, 1920, 1080))
        assertTrue(DesktopDumps.sameShape(1080, 1920, 1080, 1920))
        assertFalse(DesktopDumps.sameShape(1080, 1920, 1920, 1080))
        assertFalse(DesktopDumps.sameShape(1920, 1200, 1920, 1080))
    }

    @Test
    fun unknownSizeIsNeverTreatedAsAMismatch() {
        assertTrue(DesktopDumps.sameShape(0, 0, 1920, 1080))
    }

    @Test
    fun desktopFillsTheWholeOutputOnceTheFrameMatches() {
        val area = OutputGeometry(layerStack = 2, width = 3840, height = 2160).fit(1920, 1080)
        assertEquals(0f, area.left, 0.01f)
        assertEquals(0f, area.top, 0.01f)
        assertEquals(3840f, area.width, 0.01f)
    }

    @Test
    fun smoothWirelessDrawsAFullHdTvAt720Lines() {
        assertEquals(DesktopSize(1280, 720, true), DesktopDumps.desktopSize(1920, 1080, DesktopDumps.SMOOTH_MAX_LINES))
        assertEquals(DesktopSize(1280, 720, false), DesktopDumps.desktopSize(1280, 720, DesktopDumps.SMOOTH_MAX_LINES))
        assertEquals(DesktopSize(1920, 1080, false), DesktopDumps.desktopSize(1920, 1080))
    }

    @Test
    fun ownContentIsReadForTheRightDisplay() {
        val dump = """
            |    mDisplayId=0
            |    mHasContent=true
            |    mDisplayId=7
            |    mHasContent=false
            |    mDisplayId=71
            |    mHasContent=true
        """.trimMargin()
        assertEquals(false, DesktopDumps.hasOwnContent(dump, 7))
        assertEquals(true, DesktopDumps.hasOwnContent(dump, 71))
        assertEquals(null, DesktopDumps.hasOwnContent(dump, 9))
        assertEquals(null, DesktopDumps.hasOwnContent("", 7))
    }
}
