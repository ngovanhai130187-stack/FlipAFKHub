package com.flipafk.hub.keyboard

/**
 * Bộ gõ Tiếng Việt kiểu Telex chuẩn (tương đương Unikey / EVKey) dùng chung cho:
 * 1. Bàn phím hệ thống Pixdesk (PixdeskTelexImeService) để nhập liệu trực tiếp trên điện thoại & bàn phím USB/Bluetooth
 * 2. Bàn phím ảo nổi trên màn hình rời One UI 9 DeX & màn hình ngoài Flex Window
 * 3. Ô tìm kiếm Finder trên DeX khi gõ bàn phím vật lý
 *
 * Hỗ trợ đầy đủ:
 * - Nguyên âm & phụ âm: aa->â, aw->ă, ee->ê, oo->ô, ow->ơ, uw->ư, uo+w->ươ, w->ư, dd->đ
 * - 5 dấu thanh + xóa dấu: s (sắc), f (huyền), r (hỏi), x (ngã), j (nặng), z (xóa dấu)
 * - Tự đặt dấu đúng chuẩn chính tả (qu-, gi-, ươ, oa/oe/uy, âm tiết đóng/mở) và tự dịch dấu khi gõ tiếp
 * - Gõ lặp phím lần 2 để hoàn tác ra chữ tiếng Anh (aaa->aa, ass->as, ddd->dd, ww->w)
 * - Bảo toàn chính xác chữ HOA / thường (Việt, VIỆT NAM, ĐÀ NẴNG)
 */
object VietnameseTelexEngine {

    private data class VowelInfo(val base: Char, val tone: Int, val upper: Boolean)

    // Bảng 12 nguyên âm gốc × 6 thanh (0: ngang, 1: sắc, 2: huyền, 3: hỏi, 4: ngã, 5: nặng)
    private val vowelTable: Map<Char, String> = mapOf(
        'a' to "aáàảãạ",
        'ă' to "ăắằẳẵặ",
        'â' to "âấầẩẫậ",
        'e' to "eéèẻẽẹ",
        'ê' to "êếềểễệ",
        'i' to "iíìỉĩị",
        'o' to "oóòỏõọ",
        'ô' to "ôốồổỗộ",
        'ơ' to "ơớờởỡợ",
        'u' to "uúùủũụ",
        'ư' to "ưứừửữự",
        'y' to "yýỳỷỹỵ"
    )

    private val charToVowelInfo: Map<Char, VowelInfo> = buildMap {
        vowelTable.forEach { (base, forms) ->
            forms.forEachIndexed { tone, ch ->
                put(ch, VowelInfo(base = base, tone = tone, upper = false))
                val up = ch.uppercaseChar()
                put(up, VowelInfo(base = base, tone = tone, upper = true))
            }
        }
    }

    private val toneKeys = mapOf(
        's' to 1,
        'f' to 2,
        'r' to 3,
        'x' to 4,
        'j' to 5,
        'z' to 0
    )

    private val modifiedBases = setOf('ă', 'â', 'ê', 'ô', 'ơ', 'ư')

    fun isWordLetter(ch: Char): Boolean =
        ch.isLetter() || ch in charToVowelInfo || ch == 'đ' || ch == 'Đ'

    private fun composeVowel(base: Char, tone: Int, upper: Boolean): Char {
        val forms = vowelTable[base] ?: return if (upper) base.uppercaseChar() else base
        val c = forms[tone.coerceIn(0, 5)]
        return if (upper) c.uppercaseChar() else c
    }

    private fun vowelInfo(ch: Char): VowelInfo? = charToVowelInfo[ch]

    /**
     * Xử lý 1 ký tự mới nhập vào từ đang gõ [currentWord].
     * Nếu [vietnameseTelex] = false (tiếng Anh) -> chỉ nối thẳng ký tự.
     */
    fun processChar(currentWord: String, rawCh: Char, vietnameseTelex: Boolean): String {
        if (!vietnameseTelex) return currentWord + rawCh
        if (!rawCh.isLetter()) return currentWord + rawCh

        val ch = rawCh.lowercaseChar()

        // 1. Phụ âm đ: dd -> đ, ddd -> dd
        if (ch == 'd' && currentWord.isNotEmpty()) {
            val first = currentWord[0]
            if (first == 'd' || first == 'D') {
                val replacement = if (first == 'D') 'Đ' else 'đ'
                return replacement + currentWord.substring(1)
            }
            if (first == 'đ' || first == 'Đ') {
                val restored = if (first == 'Đ') 'D' else 'd'
                return restored + currentWord.substring(1) + rawCh
            }
        }

        // 2. Mũ đôi: aa -> â, ee -> ê, oo -> ô (và gõ lặp hoàn tác aaa -> aa)
        if (ch == 'a' || ch == 'e' || ch == 'o') {
            val idx = findLastVowelInFamily(currentWord, ch)
            if (idx >= 0) {
                val info = vowelInfo(currentWord[idx])!!
                val targetBase = when (ch) {
                    'a' -> 'â'
                    'e' -> 'ê'
                    else -> 'ô'
                }
                if (info.base == targetBase) {
                    val plain = composeVowel(ch, info.tone, info.upper)
                    return replaceCharAt(currentWord, idx, plain) + rawCh
                } else {
                    val shaped = composeVowel(targetBase, info.tone, info.upper)
                    return repositionTone(replaceCharAt(currentWord, idx, shaped))
                }
            }
        }

        // 3. Móc / Trăng (w): uo+w -> ươ, a+w -> ă, o+w -> ơ, u+w -> ư, đứng 1 mình -> ư
        if (ch == 'w') {
            // Ưu tiên cụm nguyên âm đôi uo -> ươ (người, được, nước, trường, bưởi...)
            val uoIdx = findUoCluster(currentWord)
            if (uoIdx >= 0) {
                val uInfo = vowelInfo(currentWord[uoIdx])!!
                val oInfo = vowelInfo(currentWord[uoIdx + 1])!!
                val bothHooked = (uInfo.base == 'ư' && oInfo.base == 'ơ')
                return if (bothHooked) {
                    val chars = currentWord.toCharArray()
                    chars[uoIdx] = composeVowel('u', uInfo.tone, uInfo.upper)
                    chars[uoIdx + 1] = composeVowel('o', oInfo.tone, oInfo.upper)
                    String(chars) + rawCh
                } else {
                    val chars = currentWord.toCharArray()
                    chars[uoIdx] = composeVowel('ư', uInfo.tone, uInfo.upper)
                    chars[uoIdx + 1] = composeVowel('ơ', oInfo.tone, oInfo.upper)
                    repositionTone(String(chars))
                }
            }

            // Tìm nguyên âm a/o/u (bỏ qua 'u' trong phụ âm đầu 'qu' nếu theo sau có a/o)
            val wIdx = findBestVowelForW(currentWord)
            if (wIdx >= 0) {
                val info = vowelInfo(currentWord[wIdx])!!
                return when (info.base) {
                    'a', 'â' -> repositionTone(replaceCharAt(currentWord, wIdx, composeVowel('ă', info.tone, info.upper)))
                    'ă' -> replaceCharAt(currentWord, wIdx, composeVowel('a', info.tone, info.upper)) + rawCh
                    'o', 'ô' -> repositionTone(replaceCharAt(currentWord, wIdx, composeVowel('ơ', info.tone, info.upper)))
                    'ơ' -> replaceCharAt(currentWord, wIdx, composeVowel('o', info.tone, info.upper)) + rawCh
                    'u' -> repositionTone(replaceCharAt(currentWord, wIdx, composeVowel('ư', info.tone, info.upper)))
                    'ư' -> {
                        if (currentWord.length == 1 && info.tone == 0) {
                            rawCh.toString()
                        } else {
                            val restored = composeVowel('u', info.tone, info.upper)
                            replaceCharAt(currentWord, wIdx, restored) + rawCh
                        }
                    }
                    else -> currentWord + rawCh
                }
            }

            // Chưa có nguyên âm nào -> gõ w tạo 'ư' (VD: tw -> tư, nhw -> như, đw -> đư)
            if (currentWord.none { vowelInfo(it) != null }) {
                return currentWord + if (rawCh.isUpperCase()) 'Ư' else 'ư'
            }
            return currentWord + rawCh
        }

        // 4. Thanh điệu: s (sắc), f (huyền), r (hỏi), x (ngã), j (nặng), z (xóa dấu)
        val targetTone = toneKeys[ch]
        if (targetTone != null && currentWord.isNotEmpty()) {
            val vowelIndices = extractToneCandidateVowels(currentWord)
            if (vowelIndices.isNotEmpty()) {
                val existingTone = findExistingTone(currentWord)
                if (targetTone == 0) {
                    return if (existingTone != 0) stripAllTones(currentWord) else currentWord + rawCh
                }
                if (existingTone == targetTone) {
                    // Gõ lặp phím dấu -> xóa dấu và nối ký tự gốc (VD: ass -> as, off -> of)
                    return stripAllTones(currentWord) + rawCh
                }
                val cleanWord = stripAllTones(currentWord)
                val cleanVowels = extractToneCandidateVowels(cleanWord)
                val tonePos = pickToneVowelIndex(cleanWord, cleanVowels)
                if (tonePos >= 0) {
                    val info = vowelInfo(cleanWord[tonePos])!!
                    return replaceCharAt(cleanWord, tonePos, composeVowel(info.base, targetTone, info.upper))
                }
            }
        }

        // 5. Ký tự bình thường: nối vào cuối từ & tự chỉnh lại vị trí dấu thanh nếu từ đang có dấu!
        val appended = currentWord + rawCh
        return if (findExistingTone(appended) != 0) repositionTone(appended) else appended
    }

    private fun findLastVowelInFamily(word: String, family: Char): Int {
        val validBases = when (family) {
            'a' -> setOf('a', 'ă', 'â')
            'e' -> setOf('e', 'ê')
            'o' -> setOf('o', 'ô', 'ơ')
            else -> emptySet()
        }
        for (i in word.lastIndex downTo 0) {
            val info = vowelInfo(word[i]) ?: continue
            if (info.base in validBases) return i
        }
        return -1
    }

    private fun findUoCluster(word: String): Int {
        for (i in 0 until word.lastIndex) {
            val a = vowelInfo(word[i]) ?: continue
            val b = vowelInfo(word[i + 1]) ?: continue
            if ((a.base == 'u' || a.base == 'ư') && (b.base == 'o' || b.base == 'ơ')) {
                // Tránh nhầm 'qu' + 'o' (VD: quo) nếu chữ đứng ngay trước 'u' là 'q'
                if (i > 0 && word[i - 1].lowercaseChar() == 'q') continue
                return i
            }
        }
        return -1
    }

    private fun findBestVowelForW(word: String): Int {
        val startsWithQu = word.length >= 2 &&
            word[0].lowercaseChar() == 'q' &&
            (vowelInfo(word[1])?.base == 'u' || vowelInfo(word[1])?.base == 'ư')

        for (i in word.lastIndex downTo 0) {
            if (startsWithQu && i == 1) continue
            val info = vowelInfo(word[i]) ?: continue
            if (info.base in setOf('a', 'ă', 'â', 'o', 'ô', 'ơ', 'u', 'ư')) {
                return i
            }
        }
        return -1
    }

    /**
     * Lọc danh sách vị trí nguyên âm có thể mang dấu (loại bỏ 'u' trong 'qu-' khi sau có nguyên âm,
     * và loại bỏ 'i' trong 'gi-' khi sau có nguyên âm; vẫn giữ 'i' trong 'gì'!).
     */
    private fun extractToneCandidateVowels(word: String): List<Int> {
        val all = mutableListOf<Int>()
        for (i in word.indices) {
            if (vowelInfo(word[i]) != null) all.add(i)
        }
        if (all.size <= 1) return all

        val firstLower = word[0].lowercaseChar()
        if (firstLower == 'q' && all[0] == 1 && vowelInfo(word[1])?.base == 'u') {
            all.removeAt(0)
        } else if (firstLower == 'g' && all[0] == 1 && vowelInfo(word[1])?.base == 'i' && all.size >= 2) {
            all.removeAt(0)
        }
        return all
    }

    private fun pickToneVowelIndex(word: String, vowelIndices: List<Int>): Int {
        if (vowelIndices.isEmpty()) return -1
        if (vowelIndices.size == 1) return vowelIndices[0]

        // 1. Cụm ươ -> dấu luôn đặt trên ơ (người, được, nước, bưởi, hươu)
        for (k in 0 until vowelIndices.lastIndex) {
            val idx1 = vowelIndices[k]
            val idx2 = vowelIndices[k + 1]
            if (idx2 == idx1 + 1 && vowelInfo(word[idx1])?.base == 'ư' && vowelInfo(word[idx2])?.base == 'ơ') {
                return idx2
            }
        }

        // 2. Ưu tiên nguyên âm có dấu mũ/móc/trăng (ê, ô, ơ, â, ă, ư)
        val modified = vowelIndices.lastOrNull { idx -> vowelInfo(word[idx])?.base in modifiedBases }
        if (modified != null) return modified

        // 3. Cụm 3 nguyên âm (oai, oay, uya...) -> đặt dấu ở nguyên âm giữa
        if (vowelIndices.size >= 3) return vowelIndices[1]

        // 4. Cụm 2 nguyên âm không mũ:
        val i0 = vowelIndices[0]
        val i1 = vowelIndices[1]
        val hasTrailingConsonant = i1 < word.lastIndex
        if (hasTrailingConsonant) return i1

        val b0 = vowelInfo(word[i0])?.base
        val b1 = vowelInfo(word[i1])?.base
        // Quy tắc hiện đại chuẩn: oa, oe, uy đặt dấu ở âm thứ 2 (hòa, khỏe, thúy, quý)
        if ((b0 == 'o' && (b1 == 'a' || b1 == 'e')) || (b0 == 'u' && b1 == 'y')) {
            return i1
        }
        return i0
    }

    private fun findExistingTone(word: String): Int {
        for (ch in word) {
            val t = vowelInfo(ch)?.tone ?: 0
            if (t != 0) return t
        }
        return 0
    }

    private fun stripAllTones(word: String): String {
        val sb = StringBuilder(word.length)
        for (ch in word) {
            val info = vowelInfo(ch)
            if (info != null && info.tone != 0) {
                sb.append(composeVowel(info.base, 0, info.upper))
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun repositionTone(word: String): String {
        val tone = findExistingTone(word)
        if (tone == 0) return word
        val clean = stripAllTones(word)
        val vowels = extractToneCandidateVowels(clean)
        val pos = pickToneVowelIndex(clean, vowels)
        if (pos < 0) return clean
        val info = vowelInfo(clean[pos]) ?: return clean
        return replaceCharAt(clean, pos, composeVowel(info.base, tone, info.upper))
    }

    private fun replaceCharAt(str: String, index: Int, ch: Char): String {
        val arr = str.toCharArray()
        arr[index] = ch
        return String(arr)
    }
}
