package com.flipafk.hub.ai

import java.text.Normalizer

/** Khẩu hình của Lily. [REST] là miệng khép có sẵn trong khung hình, các dạng còn lại là miếng ghép. */
internal enum class LilyViseme { REST, SMALL, WIDE_OPEN, SPREAD, ROUND }

/**
 * Chọn khẩu hình theo đúng chữ đang được đọc.
 *
 * Tiếng Việt đọc từng âm tiết rời, nên mỗi chữ là một nhịp miệng: âm đầu môi thì khép, nguyên âm quyết
 * định độ mở, âm cuối khép hoặc tròn lại. Bộ đọc của máy báo chữ đang đọc qua [onWord]; bộ đọc nào không
 * báo thì các chữ được chia đều theo tốc độ đọc.
 */
internal class LilyLipSync {
    private class Syllable(val start: Int, val shapes: List<LilyViseme>, val pauseAfter: Boolean)

    private var syllables: List<Syllable> = emptyList()
    private var index = 0
    private var indexStartedAt = 0L
    private var syllableMs = DEFAULT_SYLLABLE_MS
    /** Chữ mới nhất bộ đọc báo là đang đọc, -1 khi bộ đọc này không báo. */
    private var reportedIndex = -1

    @Synchronized
    fun onUtteranceStart(text: String, speechRate: Float, nowMs: Long) {
        syllables = split(text)
        index = 0
        indexStartedAt = nowMs
        syllableMs = (DEFAULT_SYLLABLE_MS / speechRate.coerceIn(0.5f, 2f)).toLong().coerceAtLeast(120L)
        reportedIndex = -1
    }

    @Synchronized
    fun onWord(start: Int, nowMs: Long) {
        val spoken = syllables.indexOfLast { it.start <= start }
        if (spoken < 0) return
        reportedIndex = spoken
        index = spoken
        indexStartedAt = nowMs
    }

    @Synchronized
    fun stop() {
        syllables = emptyList()
    }

    @Synchronized
    fun visemeAt(nowMs: Long): LilyViseme {
        while (index < syllables.size) {
            // Bộ đọc có báo chữ thì chỉ chạy trước vài chữ rồi khép miệng chờ nó báo tiếp.
            if (reportedIndex >= 0 && index > reportedIndex + MAX_AHEAD) return LilyViseme.REST
            val current = syllables[index]
            val elapsed = nowMs - indexStartedAt
            if (elapsed < syllableMs) {
                return current.shapes[(elapsed * current.shapes.size / syllableMs).toInt().coerceIn(current.shapes.indices)]
            }
            val pause = if (current.pauseAfter) PAUSE_MS else 0L
            if (elapsed < syllableMs + pause) return LilyViseme.REST
            index++
            indexStartedAt += syllableMs + pause
        }
        return LilyViseme.REST
    }

    internal companion object {
        private const val DEFAULT_SYLLABLE_MS = 225L
        private const val PAUSE_MS = 260L
        private const val MAX_AHEAD = 3
        private val WORD = Regex("[\\p{L}\\p{N}]+")

        private fun split(text: String): List<Syllable> = WORD.findAll(text).map { match ->
            val after = text.getOrNull(match.range.last + 1)
            Syllable(match.range.first, shapesOf(match.value), after != null && after in ".,;:!?…\n")
        }.toList()

        /** Chuỗi khẩu hình của một âm tiết, ví dụ "bốn" → khép, tròn, tròn, hé. */
        fun shapesOf(syllable: String): List<LilyViseme> {
            val bare = Normalizer.normalize(syllable.lowercase(), Normalizer.Form.NFD)
            // Dấu móc phân biệt ơ/ư với o/u nên phải xét trước khi bỏ dấu.
            val horned = bare.contains('\u031B')
            val plain = bare.replace(Regex("\\p{Mn}+"), "").replace('đ', 'd')
            val firstVowel = plain.indexOfFirst { it in VOWELS }
            if (firstVowel < 0) return listOf(LilyViseme.SMALL, LilyViseme.WIDE_OPEN, LilyViseme.SMALL)
            val nucleus = plain.substring(firstVowel).takeWhile { it in VOWELS }
            val main = when {
                'a' in nucleus -> LilyViseme.WIDE_OPEN
                horned -> LilyViseme.SMALL
                'e' in nucleus -> LilyViseme.SPREAD
                'o' in nucleus -> LilyViseme.ROUND
                'i' in nucleus || 'y' in nucleus -> if ('u' in nucleus) LilyViseme.ROUND else LilyViseme.SPREAD
                else -> LilyViseme.ROUND
            }
            val onset = if (plain[0] in "bmpv") LilyViseme.REST else LilyViseme.SMALL
            val coda = when {
                plain.last() in "mp" -> LilyViseme.REST
                // "chào", "mai" khép bằng nguyên âm; "đường", "biên" thì khép bằng phụ âm.
                !plain.endsWith(nucleus) || nucleus.length < 2 -> LilyViseme.SMALL
                nucleus.last() in "ou" -> LilyViseme.ROUND
                nucleus.last() in "iy" -> LilyViseme.SPREAD
                else -> LilyViseme.SMALL
            }
            return listOf(onset, main, main, coda)
        }

        private const val VOWELS = "aeiouy"
    }
}
