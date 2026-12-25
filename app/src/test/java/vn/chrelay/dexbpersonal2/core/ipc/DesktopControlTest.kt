package vn.chrelay.dexbpersonal2.core.ipc

import org.junit.Assert.assertEquals
import org.junit.Test

class DesktopControlTest {

    @Test
    fun tasks_surviveTheTripThroughIpc() {
        val tasks = listOf(
            DesktopTask(12, "com.android.chrome", visible = true, focused = true, fullscreen = false),
            DesktopTask(9, "com.google.android.youtube", visible = false, focused = false, fullscreen = true)
        )
        assertEquals(tasks, DesktopTask.decode(DesktopTask.encode(tasks)))
        assertEquals(emptyList<DesktopTask>(), DesktopTask.decode(""))
        assertEquals(emptyList<DesktopTask>(), DesktopTask.decode("Lỗi: SecurityException"))
    }

    @Test
    fun fit_fillsOutputOfSameShape() {
        assertEquals(FittedArea(0f, 0f, 3840f, 2160f, 2f), OutputGeometry(1, 3840, 2160).fit(1920, 1080))
    }

    @Test
    fun fit_keepsShapeAndCentersContent() {
        assertEquals(FittedArea(240f, 0f, 1440f, 1080f, 1f), OutputGeometry(1, 1920, 1080).fit(1440, 1080))
    }

    @Test
    fun density_keepsIconsAtTheSameShareOfEveryScreen() {
        assertEquals(160, DesktopDumps.desktopDpi(null, 1080))
        assertEquals(160, DesktopDumps.desktopDpi(null, 2160))
        assertEquals(106, DesktopDumps.desktopDpi(null, 720))
        assertEquals(200, DesktopDumps.desktopDpi(null, 1080, wirelessTv = true))
        assertEquals(240, DesktopDumps.desktopDpi("240", 1080, wirelessTv = true))
        assertEquals(133, DesktopDumps.scaledDpi(200, 720))
    }
}
