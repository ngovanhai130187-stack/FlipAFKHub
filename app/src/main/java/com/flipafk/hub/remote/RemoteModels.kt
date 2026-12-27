package com.flipafk.hub.remote

import org.json.JSONArray
import org.json.JSONObject

/** Nút của điều khiển TV. [android] là mã phím Android; [lg] và [samsung] là tên nút của hai hãng đó. */
enum class TvKey(val label: String, val android: Int, val samsung: String, val lg: String) {
    POWER("Nguồn", 26, "KEY_POWER", ""),
    HOME("Trang chủ", 3, "KEY_HOME", "HOME"),
    BACK("Quay lại", 4, "KEY_RETURN", "BACK"),
    UP("Lên", 19, "KEY_UP", "UP"),
    DOWN("Xuống", 20, "KEY_DOWN", "DOWN"),
    LEFT("Trái", 21, "KEY_LEFT", "LEFT"),
    RIGHT("Phải", 22, "KEY_RIGHT", "RIGHT"),
    OK("OK", 23, "KEY_ENTER", "ENTER"),
    VOLUME_UP("Tăng âm", 24, "KEY_VOLUP", "VOLUMEUP"),
    VOLUME_DOWN("Giảm âm", 25, "KEY_VOLDOWN", "VOLUMEDOWN"),
    MUTE("Tắt tiếng", 164, "KEY_MUTE", "MUTE"),
    CHANNEL_UP("Kênh +", 166, "KEY_CHUP", "CHANNELUP"),
    CHANNEL_DOWN("Kênh -", 167, "KEY_CHDOWN", "CHANNELDOWN"),
    SOURCE("Nguồn vào", 178, "KEY_SOURCE", "INPUT_HUB"),
    MENU("Menu", 82, "KEY_MENU", "MENU"),
    PLAY_PAUSE("Phát/Dừng", 85, "KEY_PLAY", "PLAY"),
    N0("0", 7, "KEY_0", "0"),
    N1("1", 8, "KEY_1", "1"),
    N2("2", 9, "KEY_2", "2"),
    N3("3", 10, "KEY_3", "3"),
    N4("4", 11, "KEY_4", "4"),
    N5("5", 12, "KEY_5", "5"),
    N6("6", 13, "KEY_6", "6"),
    N7("7", 14, "KEY_7", "7"),
    N8("8", 15, "KEY_8", "8"),
    N9("9", 16, "KEY_9", "9");

    companion object {
        val digits = listOf(N1, N2, N3, N4, N5, N6, N7, N8, N9, N0)
    }
}

/** Ứng dụng mở nhanh trên TV. */
enum class TvApp(val label: String, val link: String, val samsungId: String, val lgId: String) {
    YOUTUBE("YouTube", "https://www.youtube.com", "111299001912", "youtube.leanback.v4"),
    NETFLIX("Netflix", "https://www.netflix.com/title", "3201907018807", "netflix")
}

/** Loại thiết bị. [id] được lưu nên không đổi. */
enum class RemoteKind(val id: String, val label: String) {
    ANDROID_TV("android_tv", "TV Android hoặc Google TV"),
    SAMSUNG("samsung", "TV Samsung"),
    LG("lg", "TV LG"),
    IR_TV("ir_tv", "TV thường, học từ điều khiển cũ"),
    AIR_CONDITIONER("ac", "Máy lạnh");

    val overWifi: Boolean get() = this == ANDROID_TV || this == SAMSUNG || this == LG

    companion object {
        fun fromId(id: String): RemoteKind? = entries.firstOrNull { it.id == id }
    }
}

/** Một thiết bị đã thêm. [token] là khóa ghép đôi, [pin] là dấu vân tay chứng chỉ của TV từ lần nối đầu tiên. */
data class RemoteDevice(
    val id: String,
    val kind: RemoteKind,
    val name: String,
    val host: String = "",
    val token: String = "",
    val pin: String = "",
    val mac: String = "",
    /** Hãng máy lạnh, rỗng khi dùng mã đã học. */
    val acBrand: String = "",
    val ac: AcState = AcState(),
    /** Mã đã học: tên nút tới gói lệnh dạng hex. */
    val codes: Map<String, String> = emptyMap()
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("kind", kind.id).put("name", name).put("host", host)
        .put("token", token).put("pin", pin).put("mac", mac).put("brand", acBrand)
        .put("on", ac.on).put("mode", ac.mode.name).put("temp", ac.temperature).put("fan", ac.fan.name)
        .put("codes", JSONObject().also { o -> codes.forEach { (key, code) -> o.put(key, code) } })

    companion object {
        fun fromJson(o: JSONObject): RemoteDevice? {
            val kind = RemoteKind.fromId(o.optString("kind")) ?: return null
            val codes = o.optJSONObject("codes")
            return RemoteDevice(
                id = o.optString("id").ifBlank { return null },
                kind = kind,
                name = o.optString("name").ifBlank { kind.label },
                host = o.optString("host"),
                token = o.optString("token"),
                pin = o.optString("pin"),
                mac = o.optString("mac"),
                acBrand = o.optString("brand"),
                ac = AcState(
                    on = o.optBoolean("on"),
                    mode = AcMode.entries.firstOrNull { it.name == o.optString("mode") } ?: AcMode.COOL,
                    temperature = o.optInt("temp", 26).coerceIn(AcState.MIN_TEMP, AcState.MAX_TEMP),
                    fan = AcFan.entries.firstOrNull { it.name == o.optString("fan") } ?: AcFan.AUTO
                ),
                codes = codes?.keys()?.asSequence()?.associateWith { codes.optString(it) }.orEmpty()
            )
        }

        fun listToJson(devices: List<RemoteDevice>): String = JSONArray(devices.map { it.toJson() }).toString()

        fun listFromJson(text: String): List<RemoteDevice> = runCatching {
            val array = JSONArray(text)
            (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.let(::fromJson) }
        }.getOrDefault(emptyList())
    }
}

/** Tình trạng kết nối với TV. */
sealed interface LinkState {
    data object Idle : LinkState
    data object Connecting : LinkState
    /** TV đang hiện câu hỏi, người dùng phải bấm Cho phép trên TV. */
    data object WaitingForTv : LinkState
    /** TV đang hiện mã, người dùng nhập mã đó vào điện thoại. */
    data class NeedsCode(val error: String = "") : LinkState
    data object Ready : LinkState
    data class Failed(val message: String) : LinkState
}
