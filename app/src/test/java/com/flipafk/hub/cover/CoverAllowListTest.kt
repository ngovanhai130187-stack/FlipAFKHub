package com.flipafk.hub.cover

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverAllowListTest {

    private fun setting(legacy: String, apps: String, tail: String = "/z") =
        (0..25).joinToString("/") { if (it == 20) legacy else if (it == 25) apps else "f$it" } + tail

    @Test
    fun addsMissingApps_andKeepsEverythingElse() {
        val raw = setting("com.a.one;com.b.two;", "com.a.one,0;com.b.two,150;")
        val merged = CoverAllowList.merge(raw, listOf("com.c.three"), listOf("com.a.one", "com.d.four"), userId = 0)
        assertEquals(
            setting("com.a.one;com.b.two;com.c.three;com.d.four;", "com.a.one,0;com.b.two,150;com.c.three,0;com.d.four,0;"),
            merged
        )
    }

    @Test
    fun keepsMissingTrailingSeparator_andIsStable() {
        val once = CoverAllowList.merge(setting("com.a.one", "com.a.one,0"), emptyList(), listOf("com.b.two"), 0)!!
        assertEquals(setting("com.a.one;com.b.two", "com.a.one,0;com.b.two,0"), once)
        assertEquals(once, CoverAllowList.merge(once, listOf("com.b.two"), listOf("com.a.one"), 0))
    }

    @Test
    fun unknownLayout_isNeverRewritten() {
        assertNull(CoverAllowList.merge("1/2/3", listOf("com.a.one"), emptyList(), 0))
        assertNull(CoverAllowList.merge(setting("0", "12"), listOf("com.a.one"), emptyList(), 0))
        assertNull(CoverAllowList.merge(setting("", ""), listOf("com.a.one"), emptyList(), 0))
        assertNull(CoverAllowList.merge(setting("com.a.one", "{json}"), listOf("com.a.one"), emptyList(), 0))
    }

    @Test
    fun tappedAppAlwaysFits_whenPhoneHasTooManyApps() {
        val many = (1..400).map { "com.app.n$it" }
        val full = CoverAllowList.merge(setting("com.a.one;", "com.a.one,0;"), emptyList(), many, 0)!!
        assertEquals(CoverAllowList.MAX_APPS, CoverAllowList.packagesIn(full, 0).size)

        val next = CoverAllowList.packagesIn(CoverAllowList.merge(full, listOf("com.app.n400"), many, 0)!!, 0)
        assertEquals(CoverAllowList.MAX_APPS, next.size)
        assertTrue("com.app.n400" in next && "com.a.one" in next)
    }

    @Test
    fun otherUserEntries_doNotCountAsAllowed() {
        assertEquals(setOf("com.a.one"), CoverAllowList.packagesIn(setting("", "com.a.one,0;com.b.two,150;"), 0))
    }
}
