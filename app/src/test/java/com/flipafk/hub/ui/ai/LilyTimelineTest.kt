package com.flipafk.hub.ui.ai

import android.os.PowerManager
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LilyTimelineTest {
    private fun LilyTimeline.clips(mood: LilyMood, count: Int) = List(count) { next(mood).clip }.distinct()

    @Test
    fun `đổi việc thì đi qua đoạn chuyển rồi mới vào dáng mới`() {
        val timeline = LilyTimeline()
        assertEquals(listOf(LilyClip.IDLE), timeline.clips(LilyMood.IDLE, 10))
        assertEquals(listOf(LilyClip.TO_TALK, LilyClip.TALK), timeline.clips(LilyMood.SPEAKING, 30))
        assertEquals(listOf(LilyClip.TO_TALK, LilyClip.TO_THINK, LilyClip.THINK), timeline.clips(LilyMood.THINKING, 30))
        assertEquals(listOf(LilyClip.TO_THINK, LilyClip.IDLE), timeline.clips(LilyMood.IDLE, 30))
    }

    @Test
    fun `đổi ý giữa chừng thì quay lại, không nhảy dáng`() {
        val timeline = LilyTimeline()
        repeat(4) { timeline.next(LilyMood.SPEAKING) }
        val back = timeline.next(LilyMood.IDLE)
        assertEquals(LilyFrame(LilyClip.TO_TALK, 2), back)
    }

    @Test
    fun `mọi khung hình được chọn đều nằm trong đoạn`() {
        for (step in 1..2) {
            val timeline = LilyTimeline()
            val moods = LilyMood.entries
            repeat(3_000) { i ->
                val frame = timeline.next(moods[(i / 7 * 5 + i / 31) % moods.size], step)
                assertTrue("$frame", frame.index in 0 until frame.clip.frames)
            }
        }
    }

    @Test
    fun `chờ lâu thì đứng yên, có việc thì cử động lại`() {
        val timeline = LilyTimeline(idleLoopsBeforeRest = 2)
        repeat(119) { timeline.next(LilyMood.IDLE) }
        assertFalse(timeline.resting)
        timeline.next(LilyMood.IDLE)
        assertTrue(timeline.resting)
        timeline.next(LilyMood.LISTENING)
        assertFalse(timeline.resting)
    }

    @Test
    fun `quá nóng hoặc tắt cử động thì hình tĩnh, máy nóng hoặc tiết kiệm pin thì giảm hình`() {
        assertEquals(LilyMotion.FULL, lilyMotionFor(true, PowerManager.THERMAL_STATUS_LIGHT, false))
        assertEquals(LilyMotion.REDUCED, lilyMotionFor(true, PowerManager.THERMAL_STATUS_MODERATE, false))
        assertEquals(LilyMotion.REDUCED, lilyMotionFor(true, PowerManager.THERMAL_STATUS_NONE, true))
        assertEquals(LilyMotion.STILL, lilyMotionFor(true, PowerManager.THERMAL_STATUS_CRITICAL, false))
        assertEquals(LilyMotion.REDUCED, lilyMotionFor(true, PowerManager.THERMAL_STATUS_SEVERE, false))
        assertEquals(LilyMotion.STILL, lilyMotionFor(false, PowerManager.THERMAL_STATUS_NONE, false))
    }

    @Test
    fun `đủ tệp hình cho mọi đoạn`() {
        val root = File("src/main/assets/lily")
        val spots = File(root, "mouth.txt").readLines().map { it.substringBefore(' ') }.toSet()
        LilyClip.entries.forEach { clip ->
            repeat(clip.frames) { i ->
                val name = "%s/%03d".format(clip.folder, i)
                assertTrue(name, File(root, "$name.webp").length() > 1_000)
                if (clip.hasMouth) assertTrue(name, name in spots && File(root, "${name}m.webp").length() > 500)
            }
        }
    }
}
