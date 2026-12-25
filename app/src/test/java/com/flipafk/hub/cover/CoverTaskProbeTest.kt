package com.flipafk.hub.cover

import org.junit.Assert.assertEquals
import org.junit.Test

class CoverTaskProbeTest {

    private val shell = setOf("com.flipafk.hub", "com.sec.android.app.launcher", "com.android.systemui")

    private fun locate(dump: String, pkg: String = "com.game.play") =
        CoverTaskProbe.locate(dump, pkg, coverDisplayId = 1) { it in shell }

    private val pixdeskOnCover = """
        |Display #1 (activities from top to bottom):
        |  * Task{a1 #40 type=standard A=10300:.cover_workspace U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
        |    * Hist  #0: ActivityRecord{b1 u0 com.flipafk.hub/.cover.CoverActivity t40}
    """.trimMargin()

    @Test
    fun visibleOnCover_isDone_evenWithCustomAffinity() {
        val dump = """
            |Display #1 (activities from top to bottom):
            |  * Task{a2 #41 type=standard A=10301:some.other.affinity U=0 visible=true mode=fullscreen translucent=false sz=2}
            |    * Hist  #1: ActivityRecord{b2 u0 com.game.play/.Main t41}
            |    * Hist  #0: ActivityRecord{b3 u0 com.game.play/.Splash t41}
            |  * Task{a1 #40 type=standard A=10300:.cover_workspace U=0 visible=false mode=fullscreen translucent=false sz=1}
            |    * Hist  #0: ActivityRecord{b1 u0 com.flipafk.hub/.cover.CoverActivity t40}
        """.trimMargin()
        assertEquals(CoverAppLocation.OnCover, locate(dump))
    }

    @Test
    fun taskOnInnerDisplay_reportsRootTask() {
        val dump = """
            |Display #0 (activities from top to bottom):
            |  * Task{c1 #50 type=standard U=0 visible=true mode=fullscreen translucent=false sz=1}
            |    * Task{c2 #51 type=standard A=10301:com.game.play U=0 visible=true mode=fullscreen translucent=false sz=1}
            |      * Hist  #0: ActivityRecord{d1 u0 com.game.play/.Main t51}
            |  * Task{c3 #1 type=home U=0 visible=false mode=fullscreen translucent=true sz=1}
        """.trimMargin()
        assertEquals(CoverAppLocation.OnOtherDisplay(50), locate("$dump\n$pixdeskOnCover"))
        assertEquals(CoverAppLocation.OnOtherDisplay(50), locate("$pixdeskOnCover\n$dump"))
    }

    @Test
    fun blockedApp_isMissing() {
        assertEquals(CoverAppLocation.Missing, locate(pixdeskOnCover))
    }

    @Test
    fun appInBackgroundOnCover_isMissing() {
        val hidden = """
            |  * Task{a2 #41 type=standard A=10301:com.game.play U=0 visible=false mode=fullscreen translucent=false sz=1}
            |    * Hist  #0: ActivityRecord{b2 u0 com.game.play/.Main t41}
        """.trimMargin()
        assertEquals(CoverAppLocation.Missing, locate("$pixdeskOnCover\n$hidden"))
    }

    @Test
    fun appThatOpensAnotherApp_isNotReopened() {
        val dump = """
            |Display #1 (activities from top to bottom):
            |  * Task{a3 #42 type=standard A=10400:com.google.android.gms U=0 visible=true mode=fullscreen translucent=false sz=1}
            |    * Hist  #0: ActivityRecord{b4 u0 com.google.android.gms/.Login t42}
        """.trimMargin()
        assertEquals(CoverAppLocation.HandedOver("com.google.android.gms"), locate(dump))
    }

    @Test
    fun similarPackageName_isNotMistaken() {
        val dump = """
            |Display #0 (activities from top to bottom):
            |  * Task{a3 #42 type=standard A=10400:com.game.play.two U=0 visible=true mode=fullscreen translucent=false sz=1}
            |    * Hist  #0: ActivityRecord{b4 u0 com.game.play.two/.Main t42}
        """.trimMargin()
        assertEquals(CoverAppLocation.Missing, locate("$dump\n$pixdeskOnCover"))
    }
}
