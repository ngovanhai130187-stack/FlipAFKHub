package vn.chrelay.dexbpersonal2.feature.automation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.chrelay.dexbpersonal2.feature.automation.service.DisplayMonitorService.Companion.closesSession

class ClosesSessionTest {
    private val main = "com.flipafk.hub.MainActivity"

    @Test
    fun closingFeatureWindowsKeepsDexRunning() {
        assertFalse(closesSession("com.flipafk.hub.dexb.DexSettingsActivity", 0))
        assertFalse(closesSession("com.flipafk.hub.driving.DexDrivingActivity", 0))
        assertFalse(closesSession("com.flipafk.hub.cover.CoverActivity", 0))
        assertFalse(closesSession(null, 0))
    }

    @Test
    fun onlySwipingMainAppOnPhoneStopsDex() {
        assertTrue(closesSession(main, 0))
        assertFalse(closesSession(main, 7))
    }
}
