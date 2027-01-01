package com.flipafk.hub.ui.pixdesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeHeroTest {

    private fun hero(
        connected: Boolean = false, paired: Boolean = false, needsRepair: Boolean = false, display: String? = null, running: Boolean = false
    ) = homeHero(connected, paired, needsRepair, display, running)

    @Test
    fun `moi trang thai dan toi dung mot viec can lam`() {
        assertEquals(HeroAction.PAIR, hero().action)
        assertEquals(HeroAction.RECONNECT, hero(paired = true).action)
        assertEquals(HeroAction.CAST, hero(connected = true, paired = true).action)
        assertEquals(HeroAction.OPEN_DEX, hero(connected = true, display = "TV").action)
        assertEquals(HeroAction.CONTROL, hero(connected = true, display = "TV", running = true).action)
    }

    @Test
    fun `mat khoa thi bao ghep lai du man hinh dang cam`() {
        val lost = hero(paired = true, needsRepair = true, display = "TV", running = true)
        assertEquals(HeroAction.PAIR, lost.action)
        assertEquals(0, lost.stage)
    }

    @Test
    fun `dang tu noi lai thi cho, khong bao mat ket noi`() {
        val waiting = homeHero(connected = false, paired = true, needsRepair = false, displayName = null, dexRunning = false, settling = true)
        assertEquals("Đang kết nối", waiting.title)
    }

    @Test
    fun `chi cho tat khi DeX dang chay`() {
        assertTrue(hero(connected = true, running = true).canStopDex)
        assertEquals(false, hero(connected = true, display = "TV").canStopDex)
    }
}
