package vn.chrelay.dexbpersonal2.core.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLookTest {
    private val work = DesktopTiling.work(1920, 1080, taskbar = 0)

    @Test
    fun phoneWindowsArePortraitInsideTheScreenAndSideBySide() {
        val boxes = (0..2).map { AppLook.phoneBox(work, it) }
        boxes.forEach { assertTrue(it.height > it.width); assertEquals(it, DesktopTiling.fit(it, work)) }
        assertFalse(boxes[0].overlaps(boxes[1]) || boxes[0].overlaps(boxes[2]) || boxes[1].overlaps(boxes[2]))
    }

    @Test
    fun phoneWindowIsAboutFourHundredDpWide() {
        val box = AppLook.phoneBox(work, 0)
        val dpi = AppLook.density(box, 131, fillsScreen = false)
        assertTrue("$dpi", box.width * 160 / dpi in 395..405)
    }

    @Test
    fun wideWindowsGetLargerTextButNeverBelowTheDesktop() {
        assertEquals(196, AppLook.density(work, 131, fillsScreen = true))
        assertEquals(163, AppLook.density(PixelBox(0, 0, 960, 1080), 131, fillsScreen = false))
        assertEquals(131, AppLook.density(PixelBox(0, 0, 200, 900), 131, fillsScreen = false))
        assertEquals(320, AppLook.density(AppLook.phoneBox(work, 0), 320, fillsScreen = false))
    }

    @Test
    fun onlyChosenAppsChange() {
        assertTrue(AppLook.applies(AppLook.AUTO, feedApp = true))
        assertFalse(AppLook.applies(AppLook.AUTO, feedApp = false))
        assertTrue(AppLook.applies(AppLook.PHONE, feedApp = false))
        assertFalse(AppLook.applies(AppLook.DESKTOP, feedApp = true))
        // Đóng ứng dụng nhắn tin có thể làm rớt cuộc gọi.
        assertFalse(AppLook.restartsFromPhone("com.zing.zalo") || AppLook.restartsFromPhone("com.facebook.orca"))
        assertFalse(AppLook.worthChanging(200, 205))
        assertTrue(AppLook.worthChanging(131, 196))
    }

    @Test
    fun processAgeSurvivesOddNames() {
        val stat = "4321 (my app (x)) S 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 5000 99 98"
        assertEquals(10_000L, ProcessAge.fromStat(stat, 60_000L))
        assertNull(ProcessAge.fromStat("hỏng", 1L))
    }
}
