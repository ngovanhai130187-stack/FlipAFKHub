package com.flipafk.hub.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LilyStreamingTest {

    /** Giả lập chữ tới từng ký tự và gom các câu được đưa đi đọc. */
    private fun splitAsItArrives(text: String): List<String> {
        val splitter = LilySentenceSplitter()
        val out = mutableListOf<String>()
        for (n in 1..text.length) out += splitter.take(text.substring(0, n), finished = false)
        return out + splitter.take(text, finished = true)
    }

    @Test
    fun sentencesAreSpokenBeforeTheReplyIsComplete() {
        val splitter = LilySentenceSplitter()
        assertEquals(
            listOf("Phở là món nước nổi tiếng."),
            splitter.take("Phở là món nước nổi tiếng. Nước dùng được ninh", finished = false)
        )
        assertEquals(listOf("Nước dùng được ninh từ xương."), splitter.take("Phở là món nước nổi tiếng. Nước dùng được ninh từ xương.", finished = true))
    }

    @Test
    fun longFirstSentenceStartsAtAComma() {
        assertEquals(
            listOf("Để trồng hoa lan tại nhà cho đẹp,", "bạn cần chọn chỗ thoáng."),
            splitAsItArrives("Để trồng hoa lan tại nhà cho đẹp, bạn cần chọn chỗ thoáng.")
        )
    }

    @Test
    fun abbreviationsDecimalsAndListNumbersDoNotEndASentence() {
        val text = "Giá xăng ở TP. Hồ Chí Minh là 20.500 đồng. Các bước đổ xăng an toàn:\n1. Tắt máy xe trước khi đổ xăng.\n2. Không dùng điện thoại gần trụ bơm."
        assertEquals(
            listOf(
                "Giá xăng ở TP. Hồ Chí Minh là 20.500 đồng.",
                "Các bước đổ xăng an toàn:",
                "1. Tắt máy xe trước khi đổ xăng.",
                "2. Không dùng điện thoại gần trụ bơm."
            ),
            splitAsItArrives(text)
        )
    }

    @Test
    fun nothingIsLostAndEveryPieceStaysShort() {
        val text = (1..60).joinToString(" ") { "từ$it" } + ". " + "Câu ngắn. ".repeat(20) + "chữ".repeat(200)
        val pieces = splitAsItArrives(text)
        assertEquals(text.filterNot { it.isWhitespace() }, pieces.joinToString("").filterNot { it.isWhitespace() })
        assertTrue(pieces.dropLast(1).all { it.length <= 262 })
    }

    @Test
    fun codeBlockIsKeptWhole() {
        val text = "Bạn dùng đoạn mã sau đây.\n```\nval a = 1. toInt()\n```\nXong rồi đó bạn."
        assertEquals(1, splitAsItArrives(text).count { "```" in it })
    }

    @Test
    fun sseStopsAtDone() {
        val stream = "data: {\"a\":1}\n\n: ping\ndata: {\"a\":2}\r\n\r\ndata: [DONE]\n\ndata: {\"a\":3}\n\n"
        val got = mutableListOf<Int>()
        readServerSentEvents(stream.reader().buffered()) { got += JSONObject(it).getInt("a") }
        assertEquals(listOf(1, 2), got)
    }

    @Test
    fun openAiChunksSkipReasoningAndNullContent() {
        val acc = OpenAiStreamAccumulator()
        assertFalse(acc.accept("""{"choices":[{"delta":{"role":"assistant","content":null,"reasoning_content":"nghĩ"},"finish_reason":null}]}"""))
        assertTrue(acc.accept("""{"choices":[{"delta":{"content":"Xin "}}]}"""))
        assertTrue(acc.accept("""{"choices":[{"delta":{"content":"chào"},"finish_reason":"stop"}]}"""))
        assertFalse(acc.accept("""{"choices":[],"usage":{}}"""))
        assertEquals("Xin chào", acc.fullText)
        assertEquals("stop", acc.finishReason)
    }

    @Test
    fun openAiServerWithoutStreamingStillWorks() {
        val acc = OpenAiStreamAccumulator()
        assertTrue(acc.accept("""{"choices":[{"message":{"content":"Xin chào"},"finish_reason":"stop"}]}"""))
        assertEquals("Xin chào", acc.fullText)
    }

    @Test
    fun geminiChunksHideThoughts() {
        val acc = GeminiStreamAccumulator()
        assertFalse(acc.accept("""{"candidates":[{"content":{"parts":[{"text":"suy luận","thought":true}]}}]}"""))
        assertTrue(acc.accept("""{"candidates":[{"content":{"parts":[{"text":"Chào "}]}}]}"""))
        assertTrue(acc.accept("""{"candidates":[{"content":{"parts":[{"text":"bạn"}]},"finishReason":"STOP"}]}"""))
        assertEquals("Chào bạn", acc.fullText)
        assertEquals("STOP", acc.finishReason)
    }

    @Test
    fun retiredGeminiModelsMoveToCurrentOnes() {
        assertEquals("gemini-3.5-flash-lite", GeminiRestClient.normalizeModelId("models/gemini-2.5-flash"))
        assertEquals("gemini-3.5-flash-lite", GeminiRestClient.normalizeModelId(""))
        assertEquals("gemini-3.8-flash", GeminiRestClient.normalizeModelId("gemini-2.5-pro"))
        assertEquals("gemini-3.1-flash-lite", GeminiRestClient.normalizeModelId("gemini-3.1-flash-lite"))
    }

    @Test
    fun geminiRequestStartsWithTheUserAndUsesOneThinkingSetting() {
        val history = listOf(
            LilyChatMessage(isUser = false, text = "Câu trả lời cũ"),
            LilyChatMessage(isUser = true, text = "Xin chào")
        )
        val thinking = GeminiRestClient.thinkingConfigFor("gemini-3.5-flash-lite", deepThinking = false)
        val body = JSONObject(GeminiRestClient.buildStreamBody("Bạn là Lily", history, false, thinking))
        assertEquals(1, body.getJSONArray("contents").length())
        assertEquals("user", body.getJSONArray("contents").getJSONObject(0).getString("role"))
        val sent = body.getJSONObject("generationConfig").getJSONObject("thinkingConfig")
        assertEquals("minimal", sent.getString("thinkingLevel"))
        assertFalse(sent.has("thinkingBudget"))
        assertEquals("low", GeminiRestClient.thinkingConfigFor("gemini-3.8-flash", false)?.getString("thinkingLevel"))
        assertNull(GeminiRestClient.thinkingConfigFor("other", false))
    }

    @Test
    fun wikipediaTextIsCutAtASentence() {
        assertEquals("Câu một dài vừa phải.", LilyAiBoxEngine.trimToSentence("Câu một dài vừa phải. Câu hai bị cắt ngang", 30))
        assertEquals("Ngắn", LilyAiBoxEngine.trimToSentence("Ngắn", 30))
    }

    @Test
    fun speechTextHasNoMarkup() {
        assertEquals(
            "Xem trang này nhé",
            LilyAiBoxEngine.stripMarkdownForVoice("**Xem** [trang này](https://example.com/a) nhé 😊")
        )
    }
}
