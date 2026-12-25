package com.flipafk.hub.driving

import com.flipafk.hub.driving.DrivingVoiceCommand.Companion.parse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrivingAssistLogicTest {

    @Test
    fun `lenh dan duong hieu dung noi den`() {
        assertEquals(DrivingVoiceCommand.GoHome, parse("Về nhà"))
        assertEquals(DrivingVoiceCommand.GoHome, parse("đưa tôi về nhà nhé"))
        assertEquals(DrivingVoiceCommand.GoWork, parse("đến công ty"))
        assertEquals(DrivingVoiceCommand.GoTo("công ty Samsung"), parse("đến công ty Samsung"))
        assertEquals(DrivingVoiceCommand.GoTo("nhà hàng Ngọc Sương"), parse("đến nhà hàng Ngọc Sương"))
        assertEquals(DrivingVoiceCommand.GoTo("chợ Bến Thành"), parse("Dẫn đường đến chợ Bến Thành."))
        assertEquals(DrivingVoiceCommand.GoTo("Bãi Sau Vũng Tàu"), parse("đi đến Bãi Sau Vũng Tàu"))
        assertEquals(DrivingVoiceCommand.GoTo("Đà Lạt"), parse("đi Đà Lạt"))
        assertEquals(DrivingVoiceCommand.StopNavigation, parse("dừng dẫn đường"))
        assertEquals(DrivingVoiceCommand.FindParkedCar, parse("tìm xe của tôi"))
    }

    @Test
    fun `chi tim noi gan nhat khi khong noi ten rieng`() {
        assertEquals(DrivingVoiceCommand.GoNearby(DrivingNearbyPlace.FUEL), parse("tìm trạm xăng gần đây"))
        assertEquals(DrivingVoiceCommand.GoNearby(DrivingNearbyPlace.PARKING), parse("bãi giữ xe"))
        assertEquals(DrivingVoiceCommand.GoNearby(DrivingNearbyPlace.HOSPITAL), parse("đến bệnh viện gần nhất"))
        assertEquals(DrivingVoiceCommand.GoTo("bệnh viện Bạch Mai"), parse("đến bệnh viện Bạch Mai"))
    }

    @Test
    fun `lenh nhac va am luong`() {
        assertEquals(DrivingVoiceCommand.MusicNext, parse("chuyển bài"))
        assertEquals(DrivingVoiceCommand.MusicNext, parse("bài tiếp theo"))
        assertEquals(DrivingVoiceCommand.MusicPrevious, parse("bài trước"))
        assertEquals(DrivingVoiceCommand.MusicPause, parse("tắt nhạc"))
        assertEquals(DrivingVoiceCommand.MusicPause, parse("dừng nghe nhạc"))
        assertEquals(DrivingVoiceCommand.MusicPlay, parse("mở nhạc"))
        assertEquals(DrivingVoiceCommand.VolumeUp, parse("tăng âm lượng"))
        assertEquals(DrivingVoiceCommand.VolumeDown, parse("nhỏ lại"))
    }

    @Test
    fun `lenh cuoc goi va tin nhan`() {
        assertEquals(DrivingVoiceCommand.Call("Mẹ"), parse("gọi cho Mẹ"))
        assertEquals(DrivingVoiceCommand.Call("anh Tuấn"), parse("gọi điện cho anh Tuấn"))
        assertEquals(DrivingVoiceCommand.AnswerCall, parse("nghe máy"))
        assertEquals(DrivingVoiceCommand.RejectCall, parse("không nghe máy"))
        assertEquals(DrivingVoiceCommand.RejectCall, parse("từ chối"))
        assertEquals(DrivingVoiceCommand.ReadMessage, parse("đọc tin nhắn"))
    }

    @Test
    fun `cau khong hieu duoc giu nguyen de doc lai`() {
        assertEquals(DrivingVoiceCommand.Unknown("trời đẹp quá"), parse("trời đẹp quá"))
        assertEquals(DrivingVoiceCommand.Unknown(""), parse("  "))
    }

    @Test
    fun `nhac nghi sau hai gio va nhac lai sau ba muoi phut`() {
        val timer = DriveBreakTimer()
        assertEquals(listOf(120, 150, 180), timer.run(0..185, moving = true))
    }

    @Test
    fun `dung den do van tinh la dang lai con nghi du lau thi tinh lai`() {
        val timer = DriveBreakTimer()
        timer.run(0..60, moving = true)
        timer.run(61..70, moving = false)
        assertEquals(minutes(70), timer.drivenMs)
        timer.run(71..76, moving = false)
        assertEquals(0L, timer.drivenMs)
        assertEquals(emptyList<Int>(), timer.run(80..130, moving = true))
        assertEquals(minutes(50), timer.drivenMs)
    }

    /** Chạy từng phút, trả về những phút có nhắc nghỉ. */
    private fun DriveBreakTimer.run(range: IntRange, moving: Boolean) = range.filter { onTick(minutes(it), moving) }

    @Test
    fun `giao dien dem tu doi theo gio`() {
        assertTrue(DrivingThemeMode.AUTO.isNight(18))
        assertTrue(DrivingThemeMode.AUTO.isNight(5))
        assertFalse(DrivingThemeMode.AUTO.isNight(12))
        assertFalse(DrivingThemeMode.DAY.isNight(23))
        assertTrue(DrivingThemeMode.NIGHT.isNight(12))
    }

    @Test
    fun `bo cuc theo kich thuoc man roi`() {
        val fullHd = DrivingLayoutSpec.of(1920f, 1080f)
        assertFalse(fullHd.stacked)
        assertEquals(1080f / 700f, fullHd.scale, 0.001f)
        assertTrue(DrivingLayoutSpec.of(1080f, 1920f).stacked)
        assertTrue(DrivingLayoutSpec.of(360f, 748f).stacked)
        assertFalse(DrivingLayoutSpec.of(0f, 0f).stacked)
    }

    @Test
    fun `nhan nut cuoc goi tieng Viet va tieng Anh`() {
        listOf("Trả lời", "Nghe", "Chấp nhận", "Answer").forEach { assertTrue(it, DrivingInbox.ANSWER_LABEL.containsMatchIn(foldVietnamese(it))) }
        listOf("Từ chối", "Decline").forEach { assertTrue(it, DrivingInbox.DECLINE_LABEL.containsMatchIn(foldVietnamese(it))) }
        listOf("Kết thúc", "Cúp máy", "End call").forEach { assertTrue(it, DrivingInbox.HANG_UP_LABEL.containsMatchIn(foldVietnamese(it))) }
    }

    private fun minutes(value: Int) = value * 60_000L
}
