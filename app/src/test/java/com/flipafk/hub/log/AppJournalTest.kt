package com.flipafk.hub.log

import android.app.ApplicationExitInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.chrelay.dexbpersonal2.core.database.DiagnosticEventEntity
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity

class AppJournalTest {
    private fun event(at: Long, severity: DiagnosticSeverity, title: String) =
        DiagnosticEventEntity(at, at, "DexController", severity.storageKey, title, "chi tiết")

    private val events = listOf(
        event(3_000, DiagnosticSeverity.ERROR, "Không mở được Lái xe"),
        event(2_000, DiagnosticSeverity.WARN, "Mất kết nối"),
        event(1_000, DiagnosticSeverity.INFO, "DeX chạy")
    )

    @Test
    fun countsOnlyRecentErrors() {
        assertEquals(1, AppJournal.errorsSince(events, 2_500))
        assertEquals(0, AppJournal.errorsSince(events, 3_500))
        assertEquals(2, events.count(AppJournal::needsAttention))
    }

    @Test
    fun reportHoldsEverything() {
        val text = AppJournal.report("V1 · máy thử", events, "bước 1")
        assertTrue("V1 · máy thử" in text && "DeX: Không mở được Lái xe. chi tiết" in text && text.endsWith("bước 1"))
    }

    @Test
    fun crashPointsAtRootCause() {
        val text = AppJournal.describeCrash("main", RuntimeException("ngoài", IllegalStateException("gốc")))
        assertTrue(text.startsWith("IllegalStateException: gốc"))
        assertTrue("AppJournalTest" in text)
    }

    @Test
    fun exitReasonsAreRanked() {
        assertEquals(DiagnosticSeverity.ERROR, AppJournal.exitLabel(ApplicationExitInfo.REASON_ANR).first)
        assertEquals(DiagnosticSeverity.WARN, AppJournal.exitLabel(ApplicationExitInfo.REASON_LOW_MEMORY).first)
        assertEquals(DiagnosticSeverity.INFO, AppJournal.exitLabel(ApplicationExitInfo.REASON_USER_REQUESTED).first)
    }
}
