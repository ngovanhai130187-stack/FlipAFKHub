package vn.chrelay.dexbpersonal2.core.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.chrelay.dexbpersonal2.core.model.VerifiedDexMode
import vn.chrelay.dexbpersonal2.core.model.DexSessionDiagnostics

class ShellDesktopProtocolTest {

    @Test
    fun virtualDisplayFlagsMatchTrustedSystemDecorationsSpec() {
        // PUBLIC (0x1) | SUPPORTS_TOUCH (0x40) | DESTROY_CONTENT_ON_REMOVAL (0x100) | TRUSTED (0x400) | SHOULD_SHOW_SYSTEM_DECORATIONS (0x20000)
        assertEquals(0x20541, ShellDesktopProtocol.VIRTUAL_DISPLAY_FLAGS)
        assertEquals(132417, ShellDesktopProtocol.VIRTUAL_DISPLAY_FLAGS)
    }

    @Test
    fun parsePairingReplyValidatesCodeAndPort() {
        assertEquals(38415 to "123456", ShellDesktopProtocol.parsePairingReply("38415 123456", 0))
        assertEquals(41000 to "654321", ShellDesktopProtocol.parsePairingReply("654321", 41000))
        assertNull(ShellDesktopProtocol.parsePairingReply("12345", 41000)) // only 5 digits
        assertNull(ShellDesktopProtocol.parsePairingReply("123456", 0)) // no discovered port
        assertNull(ShellDesktopProtocol.parsePairingReply("99999 123456", 0)) // invalid port > 65535
    }

    @Test
    fun shouldFallbackToPresentationCatchesMirroringFailures() {
        assertTrue(ShellDesktopProtocol.shouldFallbackToPresentation("Display reports canHostTasks false"))
        assertTrue(ShellDesktopProtocol.shouldFallbackToPresentation("One UI chưa bật cửa sổ tự do."))
        assertTrue(ShellDesktopProtocol.shouldFallbackToPresentation("SecurityException: untrusted display"))
        assertFalse(ShellDesktopProtocol.shouldFallbackToPresentation("All good"))
    }

    @Test
    fun parseOpenAndPresentResultsReflectVerifiedOutcomesOnly() {
        val pres = ShellDesktopProtocol.parseOpenResult("PRESENTATION_REQUIRED:canHostTasks_false")
        assertTrue(pres is ShellOpenOutcome.PresentationRequired)
        assertEquals("canHostTasks_false", (pres as ShellOpenOutcome.PresentationRequired).reason)

        val direct = ShellDesktopProtocol.parseOpenResult("DESKTOP_DIRECT_OK:2:com.sec.android.app.launcher/.SecondaryLauncher")
        assertTrue(direct is ShellOpenOutcome.DirectActive)
        assertEquals(2, (direct as ShellOpenOutcome.DirectActive).displayId)

        val virtual = ShellDesktopProtocol.parsePresentResult("DESKTOP_VIRTUAL_OK:7:com.sec.android.app.launcher/.SecondaryLauncher")
        assertTrue(virtual is ShellPresentOutcome.VirtualActive)
        assertEquals(7, (virtual as ShellPresentOutcome.VirtualActive).virtualDisplayId)

        val invalidVirtual = ShellDesktopProtocol.parsePresentResult("DESKTOP_VIRTUAL_OK:-1:")
        assertTrue(invalidVirtual is ShellPresentOutcome.Error)
    }

    @Test
    fun parseDiagnosticsJsonExtractsUidPidAndInputs() {
        val raw = """
            {
              "uid": 2000,
              "pid": 19402,
              "displayId": 2,
              "virtualDisplayId": 8,
              "windowingMode": "freeform",
              "canHostTasks": false,
              "sessionKind": "VIRTUAL_0x20541",
              "topComponent": "com.sec.android.app.launcher/com.honeyspace.dexservice.SecondaryLauncher",
              "routedInputCount": 2,
              "routedInputs": ["Logitech MX (Chuột)", "Keychron K3 (Bàn phím)"],
              "freeformFlagsApplied": true,
              "note": "Verified"
            }
        """.trimIndent()
        val diag = ShellDesktopProtocol.parseDiagnosticsJson(raw)
        assertEquals(2000, diag.controllerUid)
        assertEquals(19402, diag.controllerPid)
        assertEquals(8, diag.virtualDisplayId)
        assertEquals("freeform", diag.windowingMode)
        assertEquals(false, diag.canHostTasks)
        assertEquals("VIRTUAL_0x20541", diag.sessionKind)
        assertEquals(2, diag.routedInputs.size)
        assertTrue(diag.freeformFlagsApplied)
    }

    @Test
    fun desktopLauncherCandidates_neverPicksResolverOrOtherLaunchers() {
        // Kết quả thật khi máy có nhiều ứng dụng nhận SECONDARY_HOME
        val out = """
            2 activities found:
              Activity #0:
                priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=false
                android/com.android.internal.app.ResolverActivity
              Activity #1:
                priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=false
                com.example.launcher/.SecondaryLauncher
              Activity #2:
                com.sec.android.app.launcher/com.sec.android.app.launcher.NewSecondaryLauncher
        """.trimIndent()
        assertEquals(
            listOf(
                ShellDesktopProtocol.DEFAULT_SECONDARY_LAUNCHER,
                "com.sec.android.app.launcher/com.sec.android.app.launcher.NewSecondaryLauncher"
            ),
            ShellDesktopProtocol.desktopLauncherCandidates(out)
        )
        assertEquals(
            listOf(ShellDesktopProtocol.DEFAULT_SECONDARY_LAUNCHER),
            ShellDesktopProtocol.desktopLauncherCandidates("android/com.android.internal.app.ResolverActivity")
        )
        assertEquals(
            listOf(ShellDesktopProtocol.DEFAULT_SECONDARY_LAUNCHER),
            ShellDesktopProtocol.desktopLauncherCandidates(null)
        )
    }

    @Test
    fun isDesktopHome_rejectsResolverActivity() {
        assertTrue(ShellDesktopProtocol.isDesktopHome(ShellDesktopProtocol.DEFAULT_SECONDARY_LAUNCHER))
        assertFalse(ShellDesktopProtocol.isDesktopHome("android/com.android.internal.app.ResolverActivity"))
        assertFalse(ShellDesktopProtocol.isDesktopHome("com.flipafk.hub/.MainActivity"))
        assertFalse(ShellDesktopProtocol.isDesktopHome(""))
        assertFalse(ShellDesktopProtocol.isDesktopHome(null))
    }

    @Test
    fun parseOpenResult_recognisesRunningVirtualSession() {
        assertEquals(
            ShellOpenOutcome.VirtualAlreadyActive(22, "com.sec.android.app.launcher/.X"),
            ShellDesktopProtocol.parseOpenResult("DESKTOP_VIRTUAL_OK:22:com.sec.android.app.launcher/.X")
        )
    }

    @Test
    fun resolveVerifiedMode_ignoresLeftoverFreeformMode() {
        val leftover = DexSessionDiagnostics(displayId = 5, windowingMode = "freeform", sessionKind = "MIRROR_OR_IDLE")
        assertEquals(VerifiedDexMode.MIRRORING_ONLY, ShellDesktopProtocol.resolveVerifiedMode(5, leftover))
        val live = leftover.copy(sessionKind = "VIRTUAL_0x20541", virtualDisplayId = 22)
        assertEquals(VerifiedDexMode.DEX_ACTIVE_VIRTUAL, ShellDesktopProtocol.resolveVerifiedMode(5, live))
    }
}
