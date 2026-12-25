package com.flipafk.hub.voice

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

enum class VoiceGender { FEMALE, MALE, UNKNOWN }

/** Một giọng tiếng Việt có trong bộ đọc của máy. Android không cho biết giọng thuộc miền nào, nên người dùng tự nghe và chọn. */
data class VoiceOption(val id: String, val label: String, val gender: VoiceGender = VoiceGender.UNKNOWN)

/** Giọng đọc tiếng Việt dùng chung cho màn lái xe và Lily. Chưa chọn gì thì ưu tiên giọng nữ. */
object VietnameseVoice {
    const val GOOGLE_ENGINE = "com.google.android.tts"
    const val SAMPLE = "Phía trước một trăm mét là ngã tư có đèn tín hiệu."

    private val VIETNAMESE = Locale("vi", "VN")
    private const val PREFS = "pixdesk_voice"
    private const val KEY_VOICE = "voice_id"
    private const val KEY_LILY_VOICE = "lily_voice_id"

    /**
     * Giọng Việt của Google, xếp theo độ chắc chắn là giọng nữ. Android không có trường giới tính nên phải
     * tra theo mã; nguồn: danh sách giọng của dự án Readium (github.com/readium/speech, json/vi.json).
     */
    private val GOOGLE_FEMALE = listOf("vi-vn-x-vic", "vi-vn-x-vif", "vi-vn-x-vid")
    private val GOOGLE_MALE = setOf("vi-vn-x-vie", "vi-vn-x-gft")
    private val SAMSUNG_VOICE = Regex("smt([fm])\\d")

    /** Đặt tiếng Việt và giọng đã chọn. Trả về `false` khi bộ đọc này không có tiếng Việt. */
    fun apply(tts: TextToSpeech, context: Context): Boolean {
        if (!setVietnamese(tts)) return false
        val voices = vietnameseVoices(tts)
        val pick = voices.firstOrNull { it.name == selectedId(context) } ?: bestFemale(voices.filterNot { it.isNetworkConnectionRequired })
        pick?.let { runCatching { tts.voice = it } }
        return true
    }

    /**
     * Như [apply], nhưng Lily là nhân vật nữ: giọng nam chọn cho màn lái xe không áp dụng cho Lily,
     * chỉ giọng người dùng chọn riêng trong cài đặt Lily mới được ưu tiên hơn giọng nữ.
     */
    fun applyForLily(tts: TextToSpeech, context: Context, allowNetwork: Boolean = true): Boolean {
        if (!setVietnamese(tts)) return false
        lilyVoice(tts, context, allowNetwork)?.let { runCatching { tts.voice = it } }
        return true
    }

    fun lilyVoiceId(tts: TextToSpeech, context: Context): String? =
        lilyVoice(tts, context, allowNetwork = true)?.name ?: runCatching { tts.voice?.name }.getOrNull()

    private fun lilyVoice(tts: TextToSpeech, context: Context, allowNetwork: Boolean): Voice? {
        val voices = vietnameseVoices(tts).filter { allowNetwork || !it.isNetworkConnectionRequired }
        val chosen = prefs(context).getString(KEY_LILY_VOICE, null)
        val shared = selectedId(context)
        return voices.firstOrNull { it.name == chosen }
            ?: voices.firstOrNull { it.name == shared && genderOf(it.name) == VoiceGender.FEMALE }
            ?: bestFemale(voices)
    }

    fun hasFemale(tts: TextToSpeech): Boolean = bestFemale(vietnameseVoices(tts)) != null

    /** Bộ đọc nên thử tiếp khi bộ mặc định không có tiếng Việt hoặc không có giọng nữ. */
    fun fallbackEngine(tts: TextToSpeech): String? = GOOGLE_ENGINE.takeIf { google ->
        tts.defaultEngine != google && tts.engines.any { it.name == google }
    }

    fun options(tts: TextToSpeech): List<VoiceOption> {
        val count = HashMap<VoiceGender, Int>()
        return vietnameseVoices(tts).sortedBy { genderOf(it.name) }.map { voice ->
            val gender = genderOf(voice.name)
            val number = (count[gender] ?: 0) + 1
            count[gender] = number
            val name = when (gender) {
                VoiceGender.FEMALE -> "Nữ"
                VoiceGender.MALE -> "Nam"
                VoiceGender.UNKNOWN -> "Giọng"
            }
            VoiceOption(voice.name, "$name $number" + if (voice.isNetworkConnectionRequired) " (cần mạng)" else "", gender)
        }
    }

    fun selectedId(context: Context): String? = prefs(context).getString(KEY_VOICE, null)

    fun select(context: Context, id: String) = prefs(context).edit().putString(KEY_VOICE, id).apply()

    fun selectForLily(context: Context, id: String) = prefs(context).edit().putString(KEY_LILY_VOICE, id).apply()

    /** Mở trang tải giọng của bộ đọc Google, hoặc trang cài đặt giọng đọc của máy. */
    fun openVoiceDownload(context: Context): Boolean = listOf(
        Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).setPackage(GOOGLE_ENGINE),
        Intent("com.android.settings.TTS_SETTINGS")
    ).any { intent -> runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess }

    internal fun genderOf(voiceName: String): VoiceGender {
        val name = voiceName.lowercase(Locale.ROOT)
        val code = name.removeSuffix("-local").removeSuffix("-network")
        val samsung = SAMSUNG_VOICE.find(name)?.groupValues?.get(1)
        return when {
            code in GOOGLE_FEMALE || samsung == "f" || "female" in name -> VoiceGender.FEMALE
            code in GOOGLE_MALE || samsung == "m" || "male" in name -> VoiceGender.MALE
            else -> VoiceGender.UNKNOWN
        }
    }

    /** Giọng có sẵn trong máy trước, giọng cần mạng sau. */
    private fun bestFemale(voices: List<Voice>): Voice? = voices.filter { genderOf(it.name) == VoiceGender.FEMALE }
        .minWithOrNull(compareBy({ it.isNetworkConnectionRequired }, { voice -> GOOGLE_FEMALE.indexOfFirst { voice.name.startsWith(it, ignoreCase = true) } }))

    private fun setVietnamese(tts: TextToSpeech): Boolean {
        val result = runCatching { tts.setLanguage(VIETNAMESE) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        return result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
    }

    private fun vietnameseVoices(tts: TextToSpeech): List<Voice> = runCatching { tts.voices.orEmpty() }.getOrDefault(emptySet())
        // Bộ đọc của Samsung ghi mã ngôn ngữ ba chữ.
        .filter { it.locale.language in setOf("vi", "vie") && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
        .sortedWith(compareBy({ it.isNetworkConnectionRequired }, { -it.quality }, { it.name }))

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
