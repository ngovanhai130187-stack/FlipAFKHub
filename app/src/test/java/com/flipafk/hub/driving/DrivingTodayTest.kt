package com.flipafk.hub.driving

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.time.Instant

class DrivingTodayTest {
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test
    fun readsTitlesAndDatesFromRss() {
        val xml = """<?xml version="1.0" encoding="utf-8"?><rss version="2.0"><channel><title>Báo</title><pubDate>Sun, 27 Dec 2026 09:00:00 +0700</pubDate>
            <item><title><![CDATA[Cao tốc mở   thêm làn]]></title><description><![CDATA[<a href="x"><img src="y"/></a>]]></description>
            <pubDate>Sun, 27 Dec 2026 08:30:00 +0700</pubDate><link>https://example.com/a</link></item>
            <item><title>Không có ngày</title><link>https://example.com/b</link></item></channel></rss>"""
        assertEquals(
            listOf(DrivingNewsItem("Cao tốc mở thêm làn", "Báo A", ms("2026-12-27T01:30:00Z"), "https://example.com/a")),
            DrivingNews.parseRss(xml, "Báo A", KXmlParser())
        )
    }

    @Test
    fun understandsTheDateStylesOfVietnamesePapers() {
        val expected = ms("2026-12-27T01:30:00Z")
        assertEquals(expected, DrivingNews.parsePubDate("Sun, 27 Dec 2026 08:30:00 +0700"))
        assertEquals(expected, DrivingNews.parsePubDate("Sun, 27 Dec 2026 08:30:00 GMT+7"))
        assertEquals(expected, DrivingNews.parsePubDate("Sun, 27 Dec 2026 01:30:00 GMT"))
        assertEquals(expected, DrivingNews.parsePubDate("2026-12-27T08:30:00+07:00"))
        assertNull(DrivingNews.parsePubDate("hôm qua"))
    }

    @Test
    fun newestFirstWithoutDuplicatesOrOldNews() {
        val now = ms("2026-12-27T05:00:00Z")
        fun item(title: String, at: String) = DrivingNewsItem(title, "Báo", ms(at), "")
        val merged = DrivingNews.merge(
            listOf(
                item("Hôm qua", "2026-12-26T05:00:00Z"), item("Sáng nay", "2026-12-27T01:00:00Z"),
                item("sáng nay", "2026-12-27T00:30:00Z"), item("Tuần trước", "2026-12-20T05:00:00Z")
            ), now
        )
        assertEquals(listOf("Sáng nay", "Hôm qua"), merged.map { it.title })
        val board = DrivingNewsBoard(merged, now)
        assertEquals(listOf("Sáng nay"), board.today(now).map { it.title })
        assertEquals(board, DrivingNews.decode(DrivingNews.encode(board)))
        assertEquals("08:00", drivingTimeLabel(merged[0].publishedAtMs, now))
        assertEquals("26/12", drivingTimeLabel(merged[1].publishedAtMs, now))
    }

    @Test
    fun readsWeather() {
        val json = """{"current":{"temperature_2m":28.6,"apparent_temperature":32.1,"weather_code":63,"wind_speed_10m":9.7},
            "hourly":{"precipitation_probability":[10,75,null,40]}}"""
        assertEquals(DrivingWeatherReport(29, 32, "Mưa vừa", 75, 10, 5L), DrivingWeather.parse(json, 5L))
        assertNull(DrivingWeather.parse("""{"error":true}""", 5L))
    }

    @Test
    fun voiceCommandsForNewsWeatherAndMessagesStayApart() {
        fun parse(text: String) = DrivingVoiceCommand.parse(text)
        assertEquals(DrivingVoiceCommand.ReadNews, parse("đọc tin tức"))
        assertEquals(DrivingVoiceCommand.ReadNews, parse("Tin giao thông hôm nay"))
        assertEquals(DrivingVoiceCommand.ReadMessage, parse("đọc tin nhắn mới"))
        assertEquals(DrivingVoiceCommand.ReadWeather, parse("thời tiết thế nào"))
        assertEquals(DrivingVoiceCommand.OpenGemini, parse("mở Gemini"))
    }
}

class ObdProtocolTest {
    private fun value(reply: String, pid: String) = ObdProtocol.data(reply, pid)

    @Test
    fun readsGauges() {
        assertEquals(1726, ObdProtocol.rpm(value("410C1AF8\r\r", "0C")!!))
        assertEquals(60, value("41 0D 3C\r41 0D 3C\r", "0D")!!.first())
        assertEquals(83, ObdProtocol.celsius(value("SEARCHING...\r41057B\r", "05")!!))
        assertEquals(50, ObdProtocol.percent(value("412F80", "2F")!!))
        assertEquals(14.0f, ObdProtocol.volts(value("414236B0", "42")!!)!!, 0.001f)
        assertNull(value("NO DATA\r", "2F"))
        assertNull(ObdProtocol.rpm(value("410C1A", "0C")!!))
    }

    @Test
    fun readsFaultCodesOnOldAndNewCars() {
        assertEquals(listOf("P0133"), ObdProtocol.troubleCodes("43013300000000\r"))
        assertEquals(listOf("P0133", "C0420"), ObdProtocol.troubleCodes("430201334420\r"))
        assertEquals(emptyList<String>(), ObdProtocol.troubleCodes("4300\r"))
        assertEquals(emptyList<String>(), ObdProtocol.troubleCodes("NO DATA"))
        assertNull(ObdProtocol.troubleCodes("CAN ERROR"))
        assertEquals(
            listOf("P0101", "P0102", "P0103"),
            ObdProtocol.troubleCodes("008\r0:430301010102\r1:010300000000\r")
        )
    }
}
