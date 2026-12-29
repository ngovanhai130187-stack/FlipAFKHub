package vn.chrelay.dexbpersonal2.core.ipc

import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.toSessionOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopSessionOptionsTest {
    @Test
    fun optionsSurviveTheTripToTheController() {
        val sent = PixdeskSettings(
            floatingWindowsEnabled = true, autoHideDexTaskbar = true, boost120Hz = false, dexAspectPreset = "21:9",
            dexResolutionPreset = "1440", dexUiSizePercent = 120, cursorStyleId = 2, directPowerEnabled = true,
            directPowerLevel = 90, coverAsTouchpadOnDex = true, dexAppLook = 1
        ).toSessionOptions()
        assertEquals(21f / 9f, sent.aspect, 0.001f)
        assertEquals(1440, sent.lines)
        assertEquals(90, sent.directPowerLevel)
        assertEquals(sent, DesktopSessionOptions.decode(sent.encode()))
    }

    @Test
    fun automaticAndBrokenValuesFallBackToDefaults() {
        val auto = PixdeskSettings().toSessionOptions()
        assertEquals(0f, auto.aspect, 0f)
        assertEquals(0, auto.lines)
        assertEquals(0, auto.directPowerLevel)
        assertFalse(auto.keepCoverOn)
        assertEquals(DesktopSessionOptions(), DesktopSessionOptions.decode("hỏng"))
        assertEquals(0, DesktopSessionOptions.decode("""{"lines":99999}""").lines)
    }

    @Test
    fun chosenAspectFitsInsideTheScreen() {
        assertEquals(DesktopDumps.desktopSize(1920, 1080), DesktopDumps.chosenSize(1920, 1080, 0f, 1080))
        val wide = DesktopDumps.chosenSize(1920, 1080, 21f / 9f, 1080)
        assertEquals(1920, wide.width)
        assertTrue(wide.height in 816..824)
        val square = DesktopDumps.chosenSize(1920, 1080, 4f / 3f, 1080)
        assertEquals(1080, square.height)
        assertTrue(square.width in 1436..1444)
        val portrait = DesktopDumps.chosenSize(1080, 1920, 4f / 3f, 1080)
        assertTrue(portrait.height > portrait.width)
    }

    @Test
    fun directPowerNeedsChargerAndDoesNotFlapAroundTheLevel() {
        val plugged = PowerReading.parse("Current Battery Service state:\n  AC powered: true\n  USB powered: false\n  level: 95\n  scale: 100\n")
        assertEquals(PowerReading(95, true), plugged)
        assertFalse(PowerReading.parse("  AC powered: false\n  level: 99")!!.plugged)
        assertNull(PowerReading.parse(""))
        assertTrue(wantsDirectPower(plugged, 95, active = false))
        assertFalse(wantsDirectPower(PowerReading(93, true), 95, active = false))
        assertTrue(wantsDirectPower(PowerReading(93, true), 95, active = true))
        assertFalse(wantsDirectPower(PowerReading(91, true), 95, active = true))
        assertFalse(wantsDirectPower(PowerReading(99, false), 95, active = true))
        assertFalse(wantsDirectPower(plugged, 0, active = true))
    }
}
