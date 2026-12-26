package vn.chrelay.dexbpersonal2.feature.display.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ChooseDisplayTest {

    @Test
    fun newlyConnectedDisplayIsChosen() {
        assertEquals(4, chooseDisplay(selected = 2, held = -1, previous = setOf(2), connected = listOf(2, 4)))
        assertEquals(5, chooseDisplay(selected = -1, held = -1, previous = emptySet(), connected = listOf(5)))
    }

    @Test
    fun displayRunningDexIsKept() {
        assertEquals(2, chooseDisplay(selected = 2, held = 2, previous = setOf(2), connected = listOf(2, 4)))
    }

    @Test
    fun manualChoiceSurvivesUnrelatedChanges() {
        assertEquals(2, chooseDisplay(selected = 2, held = -1, previous = setOf(2, 4), connected = listOf(2, 4)))
    }

    @Test
    fun remainingDisplayTakesOverAfterUnplugging() {
        assertEquals(4, chooseDisplay(selected = 2, held = 2, previous = setOf(2, 4), connected = listOf(4)))
        assertEquals(-1, chooseDisplay(selected = 2, held = 2, previous = setOf(2), connected = emptyList()))
    }
}
