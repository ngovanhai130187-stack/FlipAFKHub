package com.flipafk.hub.dex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DexDisplayTuningTest {

    private val fhd60 = DisplayModeSpec(1, 1920, 1080, 60f)
    private val fhd120 = DisplayModeSpec(2, 1920, 1080, 119.88f)
    private val fhd144 = DisplayModeSpec(3, 1920, 1080, 144f)
    private val hd120 = DisplayModeSpec(4, 1280, 720, 120f)

    @Test
    fun picksHighestDeclaredRateAtSameResolution() {
        assertEquals(fhd144, DexDisplayTuning.pickHighRefreshMode(listOf(fhd60, fhd120, fhd144, hd120), fhd60))
    }

    @Test
    fun keepsCurrentModeWhenNothingBetterExists() {
        assertNull(DexDisplayTuning.pickHighRefreshMode(listOf(fhd60, hd120), fhd60))
        assertNull(DexDisplayTuning.pickHighRefreshMode(listOf(fhd60, fhd120), fhd120))
    }

    @Test
    fun manualDpiIsUsedOnlyWhenAutoFitIsOff() {
        assertEquals(200, DexDisplayTuning.resolveDesktopDpi(false, 200, 213, 1920, 1080))
        assertEquals(213, DexDisplayTuning.resolveDesktopDpi(true, 200, 213, 1920, 1080))
        assertEquals(320, DexDisplayTuning.resolveDesktopDpi(true, 200, 480, 3840, 2160))
        assertEquals(360, DexDisplayTuning.resolveDesktopDpi(false, 999, 213, 1920, 1080))
    }

    @Test
    fun splitCellsFillTheScreenWithoutOverlap() {
        for (count in listOf(2, 3, 4, 6)) {
            for ((w, h) in listOf(1920 to 1080, 1080 to 1920)) {
                val cells = DexDisplayTuning.splitCells(w, h, 48, count, 0)
                assertEquals(count, cells.size)
                assertEquals(w.toLong() * (h - 48), cells.sumOf { it.width.toLong() * it.height })
                assertTrue(cells.all { it.left >= 0 && it.top >= 0 && it.right <= w && it.bottom <= h - 48 })
                for (i in cells.indices) for (j in i + 1 until cells.size) {
                    val a = cells[i]
                    val b = cells[j]
                    assertTrue(a.right <= b.left || b.right <= a.left || a.bottom <= b.top || b.bottom <= a.top)
                }
            }
        }
    }

    @Test
    fun twoWindowsSitSideBySideOnLandscapeAndStackOnPortrait() {
        assertEquals(WindowBoundsPx(960, 0, 1920, 1032), DexDisplayTuning.splitCells(1920, 1080, 48, 2, 0)[1])
        assertEquals(WindowBoundsPx(0, 936, 1080, 1872), DexDisplayTuning.splitCells(1080, 1920, 48, 2, 0)[1])
    }

    @Test
    fun `phone keeps an even pace that matches the output`() {
        assertEquals(60f, DexDisplayTuning.steadyRefreshRate(60f), 0f)
        assertEquals(60f, DexDisplayTuning.steadyRefreshRate(59.94f), 0f)
        assertEquals(60f, DexDisplayTuning.steadyRefreshRate(30f), 0f)
        assertEquals(120f, DexDisplayTuning.steadyRefreshRate(120f), 0f)
        assertEquals(120f, DexDisplayTuning.steadyRefreshRate(144f), 0f)
    }
}
