package vn.chrelay.dexbpersonal2.core.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeTaskbarHideTest {
    @Test
    fun findsOnlyAnOnOffHideSetting() {
        val list = "taskbar_recent_apps_enabled=1\ndex_taskbar_auto_hide=0\nwallpaper=1"
        assertEquals(SystemKey("system", "dex_taskbar_auto_hide", "0"), NativeTaskbarHide.find("system", list))
    }

    @Test
    fun ignoresOtherTaskbarSettings() {
        assertNull(NativeTaskbarHide.find("global", "taskbar_max_recent_count=8\ntaskbar_hide_delay=450\nhide_status=1"))
        assertNull(NativeTaskbarHide.find("global", ""))
    }
}
