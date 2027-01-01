package com.flipafk.hub.data

/** Mã 6 số và cổng đang hiện trong hộp "Ghép nối thiết bị bằng mã" của Cài đặt. [port] bằng 0 khi hộp chưa ghi cổng. */
data class PairingDialog(val code: String, val port: Int)

object PairingDialogText {

    private val CODE = Regex("""\d{3}[\s\u00A0]?\d{3}""")
    private val ADDRESS = Regex("""(?:\d{1,3}(?:\.\d{1,3}){3}|\[?[0-9A-Fa-f:]+(?:%\w+)?\]):(\d{4,5})""")

    /**
     * [texts] là chữ của một cửa sổ, theo thứ tự từ trên xuống. Trang chính phía sau cũng có dòng "địa chỉ IP và cổng"
     * nhưng là cổng khác, nên chỉ lấy cổng nằm sau mã; hộp mã của Android luôn ghi mã trước.
     */
    fun parse(texts: List<String>): PairingDialog? {
        val lines = texts.map { it.trim() }
        val codeAt = lines.indexOfFirst { CODE.matches(it) }
        if (codeAt < 0) return null
        val port = lines.drop(codeAt + 1).firstNotNullOfOrNull { line ->
            ADDRESS.find(line)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1024..65535 }
        }
        return PairingDialog(lines[codeAt].filter(Char::isDigit), port ?: 0)
    }

    /** Chữ người dùng gõ vào thông báo: "123456", "41235 123456" hoặc viết liền. Cổng bằng 0 khi không ghi. */
    fun parseTyped(raw: String): PairingDialog? {
        val groups = Regex("""\d+""").findAll(raw).map { it.value }.toList()
        val single = groups.singleOrNull()
        if (single != null) {
            return when (single.length) {
                6 -> PairingDialog(single, 0)
                10, 11 -> PairingDialog(single.takeLast(6), validPort(single.dropLast(6)))
                else -> null
            }
        }
        val port = groups.firstOrNull { it.length in 4..5 && validPort(it) > 0 }
        if (port != null) groups.firstOrNull { it.length == 6 }?.let { return PairingDialog(it, validPort(port)) }
        // Gõ cách giữa chừng như trên màn hình: "123 456".
        return groups.joinToString("").takeIf { it.length == 6 }?.let { PairingDialog(it, 0) }
    }

    private fun validPort(text: String): Int = text.toIntOrNull()?.takeIf { it in 1024..65535 } ?: 0
}

/** Vì sao ghép đôi hỏng, và câu nói với người dùng. */
enum class PairingFailure(val message: String) {
    DIALOG_CLOSED("Hộp mã trong Cài đặt đã đóng. Mở lại \"Ghép nối thiết bị bằng mã ghép nối\" và để nguyên hộp đó."),
    WRONG_CODE("Mã không đúng hoặc đã hết hạn. Đóng hộp mã, mở lại để lấy mã mới."),
    NO_ANSWER("Điện thoại chưa trả lời. Tắt rồi bật lại Gỡ lỗi không dây, sau đó lấy mã mới."),
    SIGNING("Mã đúng nhưng máy chưa ký được khóa ghép đôi. Hãy gửi tệp Nhật ký để được sửa."),
    OTHER("Chưa ghép đôi được. Lấy mã mới rồi thử lại.");

    companion object {
        fun of(error: Throwable): PairingFailure {
            val text = generateSequence(error) { it.cause }.take(5)
                .joinToString(" ") { "${it.javaClass.simpleName} ${it.message.orEmpty()}" }
                .lowercase()
            return when {
                "econnrefused" in text || "refused" in text || "unable to connect" in text -> DIALOG_CLOSED
                "peer info" in text || "exchanging message" in text || "eofexception" in text -> WRONG_CODE
                "timeout" in text || "timed out" in text -> NO_ANSWER
                "rsa routines" in text -> SIGNING
                else -> OTHER
            }
        }
    }
}

class PairingException(val failure: PairingFailure, cause: Throwable? = null) : Exception(failure.message, cause)
