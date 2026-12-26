package com.flipafk.hub.cover

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverWakePolicyTest {
    private val hour = 3_600_000L

    private fun keep(system: Boolean?, app: String?, seen: Long = 0L, unfolded: Long = 0L, now: Long = hour) =
        CoverWakePolicy.keepUserApp(system, app, seen, unfolded, now)

    @Test
    fun `app left open an hour ago is still there on wake`() {
        assertTrue(keep(null, "com.zing.zalo", seen = 1L))
    }

    @Test
    fun `system answer wins over what was remembered`() {
        assertFalse(keep(false, "com.zing.zalo", seen = hour))
        assertTrue(keep(true, null))
    }

    @Test
    fun `nothing open means pixdesk`() {
        assertFalse(keep(null, null))
        assertFalse(keep(null, ""))
    }

    @Test
    fun `old memory expires after the inner screen was used`() {
        assertFalse(keep(null, "com.zing.zalo", seen = 1_000L, unfolded = 2_000L))
        assertTrue(keep(null, "com.zing.zalo", seen = hour - 60_000L, unfolded = hour - 10_000L))
    }

    private fun dump(cover: String) = """
        |  Display: mDisplayId=0
        |    mCurrentFocus=Window{1a u0 com.example.inner/com.example.inner.Main}
        |  Display: mDisplayId=1
        |    $cover
        |  Display: mDisplayId=12
        |    mCurrentFocus=Window{9c u0 com.example.tv/com.example.tv.Main}
    """.trimMargin()

    private fun focus(cover: String) = CoverWakePolicy.focusedOnUserApp(dump(cover), 1, "com.flipafk.hub")

    @Test
    fun `reads focus of the cover display only`() {
        assertEquals(true, focus("mCurrentFocus=Window{4f u0 com.zing.zalo/com.zing.zalo.ui.ZaloLauncherActivity}"))
        assertEquals(true, focus("mFocusedApp=ActivityRecord{77 u0 com.zing.zalo/.ui.Main t12}"))
        assertNull(focus("mCurrentFocus=null"))
    }

    @Test
    fun `home and pixdesk are not user apps`() {
        assertEquals(false, focus("mCurrentFocus=Window{4f u0 com.sec.android.app.launcher/com.sec.android.app.launcher.Launcher}"))
        assertEquals(false, focus("mCurrentFocus=Window{4f u0 com.flipafk.hub/com.flipafk.hub.cover.CoverActivity}"))
    }

    @Test
    fun `lock screen window does not hide the app below it`() {
        assertEquals(
            true,
            focus("mCurrentFocus=Window{4f u0 com.android.systemui/com.android.systemui.X}\n    mFocusedApp=ActivityRecord{77 u0 com.zing.zalo/.Main t12}")
        )
    }
}
