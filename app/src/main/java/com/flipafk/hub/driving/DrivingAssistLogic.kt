package com.flipafk.hub.driving

import java.text.Normalizer
import java.util.Calendar

/** Bỏ dấu tiếng Việt, giữ nguyên số ký tự để vị trí khớp với câu gốc. */
internal fun foldVietnamese(text: String): String = buildString(text.length) {
    for (c in text) {
        val base = Normalizer.normalize(c.toString(), Normalizer.Form.NFD).first()
        append(
            when (base) {
                'đ', 'Đ' -> 'd'
                else -> base.lowercaseChar()
            }
        )
    }
}

enum class DrivingNearbyPlace(val label: String, val query: String) {
    FUEL("Trạm xăng", "Trạm xăng gần nhất"),
    PARKING("Bãi đỗ xe", "Bãi đỗ xe gần nhất"),
    CHARGING("Trạm sạc", "Trạm sạc xe điện gần nhất"),
    HOSPITAL("Bệnh viện", "Bệnh viện gần nhất")
}

sealed interface DrivingVoiceCommand {
    data object GoHome : DrivingVoiceCommand
    data object GoWork : DrivingVoiceCommand
    data object FindParkedCar : DrivingVoiceCommand
    data class GoNearby(val place: DrivingNearbyPlace) : DrivingVoiceCommand
    data class GoTo(val destination: String) : DrivingVoiceCommand
    data object StopNavigation : DrivingVoiceCommand
    data object OpenGoogleMaps : DrivingVoiceCommand
    data object ShowTraffic : DrivingVoiceCommand
    data object MusicPlay : DrivingVoiceCommand
    data object MusicPause : DrivingVoiceCommand
    data object MusicNext : DrivingVoiceCommand
    data object MusicPrevious : DrivingVoiceCommand
    data object VolumeUp : DrivingVoiceCommand
    data object VolumeDown : DrivingVoiceCommand
    data class Call(val name: String) : DrivingVoiceCommand
    data object AnswerCall : DrivingVoiceCommand
    data object RejectCall : DrivingVoiceCommand
    data object ReadMessage : DrivingVoiceCommand
    data object ReadFuelPrice : DrivingVoiceCommand
    data object ReadNews : DrivingVoiceCommand
    data object ReadWeather : DrivingVoiceCommand
    data object OpenGemini : DrivingVoiceCommand
    data class Unknown(val heard: String) : DrivingVoiceCommand

    companion object {
        private const val POLITE = "( (toi|minh|di|nhe|nha|gium|giup|voi|ngay))*$"
        private val HOME = Regex("^(dua toi |cho toi |dan duong |chi duong |di )?(ve|den|toi) nha$POLITE")
        private val WORK = Regex("^(dua toi |cho toi |dan duong |chi duong |di )?(ve |den |toi )?(cong ty|co quan|cho lam)$POLITE")
        private val PARKED_CAR = Regex("(tim|cho|den) xe (cua )?(toi|minh)\\b|xe (cua )?(toi|minh) (o|do|dau)")
        private val STOP_NAV = Regex("(dung|huy|tat|thoat) (dan duong|chi duong|lo trinh)")
        private val GOOGLE_MAPS = Regex("google map|mo (map|ban do google)")
        private val TRAFFIC = Regex("(ket|tac) (xe|duong)|tinh hinh giao thong")
        private val NEXT = Regex("bai (tiep|ke|sau|khac)|(chuyen|doi|qua) bai")
        private val PREVIOUS = Regex("bai (truoc|cu|vua roi)")
        private val PAUSE = Regex("(dung|tat|ngung) (nghe )?(nhac|phat|bai)|^tam dung")
        private val PLAY = Regex("(mo|phat|bat|nghe) nhac|tiep tuc phat")
        private val VOLUME_UP = Regex("tang (am|tieng)|(to|lon) (len|hon)")
        private val VOLUME_DOWN = Regex("giam (am|tieng)|(nho|be) (lai|xuong|hon|di)")
        private val REJECT = Regex("(khong|dung) (nghe|bat|tra loi)( may| dien thoai| cuoc goi|$)|tu choi|(cup|tat|gac) may")
        private val ANSWER = Regex("(nghe|bat) may|(tra loi|nghe|nhan) (cuoc goi|dien thoai)")
        private val FUEL_PRICE = Regex("gia (xang|dau)|(xang|dau) (hom nay )?(bao nhieu|gia)")
        private val NEWS = Regex("tin tuc|doc bao|tin (moi|giao thong|hom nay)\\b")
        private val WEATHER = Regex("thoi tiet|troi (co )?mua|co mua khong")
        private val GEMINI = Regex("gemini|ge mi ni")
        private val READ_MESSAGE = Regex("doc (cac )?(tin|thong bao)")
        private val CALL = Regex("^(hay )?goi (dien )?(thoai )?(cho |den |toi )?(.+)$")
        private val NEARBY = listOf(
            Regex("(tram|cay) xang|do xang") to DrivingNearbyPlace.FUEL,
            Regex("(bai|cho) (do|dau|giu|gui) xe|bai xe") to DrivingNearbyPlace.PARKING,
            Regex("(tram|tru) sac|sac (xe|pin)") to DrivingNearbyPlace.CHARGING,
            Regex("benh vien|cap cuu") to DrivingNearbyPlace.HOSPITAL
        )
        private val GO_TO = Regex(
            "^(hay )?(cho toi |dua toi )?(dan duong |chi duong |tim duong |dan toi |duong )?(di |chay )?(den |toi |ra |ve |sang )(.+)$"
        )
        private val GO_TO_BARE = Regex("^(dan duong|chi duong|tim duong|di) (.+)$")

        fun parse(raw: String): DrivingVoiceCommand {
            val text = Normalizer.normalize(raw, Normalizer.Form.NFC)
                .trim().trimEnd('.', '!', '?', ',').replace(Regex("\\s+"), " ")
            val f = foldVietnamese(text)
            fun has(r: Regex) = r.containsMatchIn(f)
            fun tail(m: MatchResult): String {
                val value = m.groupValues.last()
                return text.substring(text.length - value.length).trim()
            }
            return when {
                f.isBlank() -> Unknown(text)
                has(REJECT) -> RejectCall
                has(ANSWER) -> AnswerCall
                has(NEWS) -> ReadNews
                has(WEATHER) -> ReadWeather
                has(GEMINI) -> OpenGemini
                has(READ_MESSAGE) -> ReadMessage
                has(FUEL_PRICE) -> ReadFuelPrice
                has(STOP_NAV) -> StopNavigation
                has(HOME) -> GoHome
                has(WORK) -> GoWork
                has(PARKED_CAR) -> FindParkedCar
                has(GOOGLE_MAPS) -> OpenGoogleMaps
                CALL.matches(f) -> Call(tail(CALL.find(f)!!))
                else -> parsePlaceOrMedia(text, f, ::tail)
            }
        }

        private fun parsePlaceOrMedia(text: String, f: String, tail: (MatchResult) -> String): DrivingVoiceCommand {
            // Chỉ coi là "gần nhất" khi người lái không nói thêm tên riêng, ví dụ "bệnh viện Bạch Mai".
            for ((pattern, place) in NEARBY) {
                val hit = pattern.find(f) ?: continue
                val rest = f.substring(hit.range.last + 1).trim()
                if (rest.isEmpty() || rest.startsWith("gan") || rest.startsWith("quanh")) return GoNearby(place)
            }
            GO_TO.find(f)?.let { return GoTo(tail(it)) }
            return when {
                // "Bãi Sau" bỏ dấu trùng với "bài sau".
                "bãi" !in text.lowercase() && NEXT.containsMatchIn(f) -> MusicNext
                PREVIOUS.containsMatchIn(f) -> MusicPrevious
                PAUSE.containsMatchIn(f) -> MusicPause
                PLAY.containsMatchIn(f) -> MusicPlay
                VOLUME_UP.containsMatchIn(f) -> VolumeUp
                VOLUME_DOWN.containsMatchIn(f) -> VolumeDown
                TRAFFIC.containsMatchIn(f) -> ShowTraffic
                else -> GO_TO_BARE.find(f)?.let { GoTo(tail(it)) } ?: Unknown(text)
            }
        }
    }
}

/**
 * Nhắc nghỉ khi lái liên tục. Dừng ngắn (đèn đỏ, kẹt xe) vẫn tính là đang lái;
 * chỉ dừng đủ [restResetMs] mới tính là đã nghỉ.
 */
class DriveBreakTimer(
    private val firstAlertMs: Long = 2 * 60 * 60_000L,
    private val repeatAlertMs: Long = 30 * 60_000L,
    private val restResetMs: Long = 15 * 60_000L
) {
    private var startedAtMs = -1L
    private var lastMovingAtMs = -1L
    private var nextAlertAtMs = 0L

    var drivenMs: Long = 0L
        private set

    /** Trả về `true` đúng lúc cần nhắc nghỉ. */
    fun onTick(nowMs: Long, moving: Boolean): Boolean {
        if (moving) {
            if (startedAtMs < 0 || nowMs - lastMovingAtMs >= restResetMs) {
                startedAtMs = nowMs
                nextAlertAtMs = nowMs + firstAlertMs
            }
            lastMovingAtMs = nowMs
        } else if (startedAtMs >= 0 && nowMs - lastMovingAtMs >= restResetMs) {
            startedAtMs = -1L
        }
        drivenMs = if (startedAtMs < 0) 0L else nowMs - startedAtMs
        if (!moving || nowMs < nextAlertAtMs) return false
        nextAlertAtMs = nowMs + repeatAlertMs
        return true
    }
}

enum class DrivingThemeMode(val label: String) {
    AUTO("Tự động"), DAY("Ngày"), NIGHT("Đêm");

    fun isNight(hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)): Boolean = when (this) {
        AUTO -> hourOfDay >= 18 || hourOfDay < 6
        DAY -> false
        NIGHT -> true
    }
}

/** Tỷ lệ phóng giao diện để chữ và nút giữ kích thước dễ nhìn trên mọi màn rời. */
data class DrivingLayoutSpec(val scale: Float, val stacked: Boolean) {
    companion object {
        fun of(widthDp: Float, heightDp: Float): DrivingLayoutSpec {
            if (widthDp <= 0f || heightDp <= 0f) return DrivingLayoutSpec(1f, stacked = false)
            val stacked = widthDp < heightDp * 1.15f
            val scale = if (stacked) minOf(widthDp / 480f, heightDp / 820f) else minOf(widthDp / 1200f, heightDp / 700f)
            return DrivingLayoutSpec(scale.coerceIn(0.5f, 4f), stacked)
        }
    }
}
