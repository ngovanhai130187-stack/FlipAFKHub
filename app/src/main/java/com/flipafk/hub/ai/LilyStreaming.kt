package com.flipafk.hub.ai

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStream
import java.net.HttpURLConnection
import java.util.concurrent.CancellationException

/** Cho phép dừng một câu trả lời đang tải: ngắt kết nối thay vì chờ máy chủ gửi hết. */
internal class LilyCall {
    @Volatile
    var isCancelled = false
        private set

    @Volatile
    private var connection: HttpURLConnection? = null

    fun attach(conn: HttpURLConnection) {
        connection = conn
        if (isCancelled) {
            conn.disconnect()
            throwIfCancelled()
        }
    }

    fun cancel() {
        isCancelled = true
        runCatching { connection?.disconnect() }
    }

    fun throwIfCancelled() {
        if (isCancelled) throw CancellationException("Đã dừng câu trả lời")
    }
}

/** Đọc luồng Server-Sent Events và gọi [onData] cho từng khối `data:`. Dừng ở `[DONE]`. */
internal fun readServerSentEvents(reader: BufferedReader, onData: (String) -> Unit) {
    val block = StringBuilder()
    fun flush(): Boolean {
        val data = block.toString()
        block.setLength(0)
        if (data.isBlank()) return true
        if (data.trim() == "[DONE]") return false
        onData(data)
        return true
    }
    while (true) {
        val line = reader.readLine() ?: break
        when {
            line.isEmpty() -> if (!flush()) return
            line.startsWith("data:") -> {
                if (block.isNotEmpty()) block.append('\n')
                block.append(line.removePrefix("data:").removePrefix(" "))
            }
        }
    }
    flush()
}

internal fun InputStream.readAllText(): String = bufferedReader(Charsets.UTF_8).use { it.readText() }

/** Ghép các mẩu trả lời theo chuẩn OpenAI Chat Completions; nhận cả máy chủ không hỗ trợ trả lời dần. */
internal class OpenAiStreamAccumulator {
    private val text = StringBuilder()
    var finishReason: String = ""
        private set

    val fullText: String get() = text.toString()

    /** Trả về true khi có thêm chữ để hiện. */
    fun accept(json: String): Boolean {
        val root = JSONObject(json)
        root.optJSONObject("error")?.let { error(it.optString("message").ifBlank { "Máy chủ AI báo lỗi" }) }
        val choice = root.optJSONArray("choices")?.optJSONObject(0) ?: return false
        if (!choice.isNull("finish_reason")) finishReason = choice.optString("finish_reason")
        val part = choice.optJSONObject("delta") ?: choice.optJSONObject("message") ?: return false
        if (part.isNull("content")) return false
        val piece = part.optString("content")
        text.append(piece)
        return piece.isNotEmpty()
    }
}

/** Ghép các mẩu trả lời của Gemini, bỏ qua phần suy luận ẩn. */
internal class GeminiStreamAccumulator {
    private val text = StringBuilder()
    var finishReason: String = ""
        private set
    var blockReason: String = ""
        private set

    val fullText: String get() = text.toString()

    fun accept(json: String): Boolean {
        val root = JSONObject(json)
        root.optJSONObject("error")?.let {
            throw GeminiApiHttpException(it.optInt("code", 500), it.optString("message"))
        }
        root.optJSONObject("promptFeedback")?.optString("blockReason")?.takeIf { it.isNotBlank() }?.let { blockReason = it }
        val candidate = root.optJSONArray("candidates")?.optJSONObject(0) ?: return false
        candidate.optString("finishReason").takeIf { it.isNotBlank() }?.let { finishReason = it }
        val parts = candidate.optJSONObject("content")?.optJSONArray("parts") ?: return false
        val before = text.length
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (!part.optBoolean("thought", false)) text.append(part.optString("text"))
        }
        return text.length > before
    }
}

/**
 * Cắt câu trả lời đang tới dần thành từng câu để đọc ngay, không chờ cả bài.
 *
 * Câu đầu được cắt sớm hơn (ở dấu phẩy) để Lily cất tiếng nhanh. Các câu rất ngắn được gộp lại để giọng không bị ngắt vụn.
 */
internal class LilySentenceSplitter {
    private var consumed = 0
    private var emitted = false

    /** [fullText] là toàn bộ chữ đã nhận từ đầu câu trả lời, không phải riêng mẩu mới. */
    fun take(fullText: String, finished: Boolean): List<String> {
        val out = mutableListOf<String>()
        while (consumed < fullText.length) {
            val end = nextBreak(fullText, finished)
            if (end < 0) break
            val piece = fullText.substring(consumed, end)
            consumed = end
            if (piece.any { it.isLetterOrDigit() }) {
                out += piece.trim()
                emitted = true
            }
        }
        return out
    }

    private fun nextBreak(text: String, finished: Boolean): Int {
        var lastSoftBreak = -1
        var i = consumed
        while (i < text.length) {
            if (text.startsWith(CODE_FENCE, i)) {
                // Khối mã được đọc thành một cụm, nên phải chờ đủ cả khối.
                val close = text.indexOf(CODE_FENCE, i + CODE_FENCE.length)
                if (close < 0) return if (finished) text.length else -1
                i = close + CODE_FENCE.length
                continue
            }
            val length = i + 1 - consumed
            val c = text[i]
            val next = text.getOrNull(i + 1)
            if (c == '\n' && length >= MIN_LENGTH) return i + 1
            val endsWord = next?.isWhitespace() == true
            if (c in SENTENCE_ENDS && endsWord && length >= MIN_LENGTH && !isAbbreviationOrNumbering(text, i)) return i + 1
            if (c in SOFT_BREAKS && endsWord) {
                if (!emitted && length >= FIRST_SOFT_LENGTH) return i + 1
                lastSoftBreak = i + 1
            } else if (c == ' ' && lastSoftBreak < 0 && length >= MAX_LENGTH) {
                lastSoftBreak = i + 1
            }
            if (length >= MAX_LENGTH && lastSoftBreak > 0) return lastSoftBreak
            i++
        }
        return if (finished) text.length else -1
    }

    /** "1. Mở máy", "TP. Hồ Chí Minh": dấu chấm này không kết thúc câu. */
    private fun isAbbreviationOrNumbering(text: String, dot: Int): Boolean {
        if (text[dot] != '.') return false
        var start = dot
        while (start > consumed && text[start - 1].isLetterOrDigit()) start--
        val word = text.substring(start, dot)
        if (word.isEmpty()) return false
        if (word.all { it.isDigit() }) return text.substring(consumed, start).substringAfterLast('\n').isBlank()
        return word in ABBREVIATIONS
    }

    private companion object {
        const val CODE_FENCE = "```"
        const val MIN_LENGTH = 18
        const val FIRST_SOFT_LENGTH = 32
        const val MAX_LENGTH = 260
        const val SENTENCE_ENDS = ".!?…"
        const val SOFT_BREAKS = ",;:"
        val ABBREVIATIONS = setOf("TP", "Tp", "Q", "P", "TS", "ThS", "PGS", "GS", "BS", "Mr", "Mrs", "Ms", "Dr", "St", "vs")
    }
}
