package com.flipafk.hub.ai

import com.flipafk.hub.ai.LilyViseme.REST
import com.flipafk.hub.ai.LilyViseme.ROUND
import com.flipafk.hub.ai.LilyViseme.SMALL
import com.flipafk.hub.ai.LilyViseme.SPREAD
import com.flipafk.hub.ai.LilyViseme.WIDE_OPEN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LilyLipSyncTest {
    @Test
    fun `âm tiết tiếng Việt ra đúng khẩu hình`() {
        assertEquals(listOf(REST, ROUND, ROUND, SMALL), LilyLipSync.shapesOf("bốn"))
        assertEquals(listOf(SMALL, WIDE_OPEN, WIDE_OPEN, REST), LilyLipSync.shapesOf("Tám"))
        assertEquals(listOf(REST, SPREAD, SPREAD, SMALL), LilyLipSync.shapesOf("mệt"))
        assertEquals(listOf(SMALL, SMALL, SMALL, SMALL), LilyLipSync.shapesOf("đường"))
        assertEquals(listOf(SMALL, WIDE_OPEN, WIDE_OPEN, ROUND), LilyLipSync.shapesOf("chào"))
        assertEquals(listOf(SMALL, WIDE_OPEN, SMALL), LilyLipSync.shapesOf("35"))
    }

    @Test
    fun `môi khép khi chưa đọc, khi dừng và khi đọc hết câu`() {
        val sync = LilyLipSync()
        assertEquals(REST, sync.visemeAt(0))
        sync.onUtteranceStart("Lan ca", 1f, 1_000)
        assertEquals(WIDE_OPEN, sync.visemeAt(1_100))
        assertEquals(WIDE_OPEN, sync.visemeAt(1_100 + 225))
        assertEquals(REST, sync.visemeAt(5_000))
        sync.onUtteranceStart("Lan ca", 1f, 6_000)
        sync.stop()
        assertEquals(REST, sync.visemeAt(6_100))
    }

    @Test
    fun `bám theo chữ bộ đọc báo và chờ khi bộ đọc chậm lại`() {
        val sync = LilyLipSync()
        val text = "la la la la la la bô"
        sync.onUtteranceStart(text, 1f, 0)
        sync.onWord(text.indexOf("bô"), 100)
        assertEquals(ROUND, sync.visemeAt(100 + 90))

        sync.onUtteranceStart(text, 1f, 1_000)
        sync.onWord(0, 1_000)
        assertTrue(sync.visemeAt(1_000 + 90) != REST)
        // Chữ thứ năm: đã chạy trước quá ba chữ nên khép miệng chờ.
        assertEquals(REST, sync.visemeAt(1_000 + 225 * 4 + 90))
    }

    @Test
    fun `nghỉ hơi sau dấu câu`() {
        val sync = LilyLipSync()
        sync.onUtteranceStart("la, la", 1f, 0)
        assertEquals(REST, sync.visemeAt(225 + 100))
        assertEquals(WIDE_OPEN, sync.visemeAt(225 + 260 + 90))
    }
}
