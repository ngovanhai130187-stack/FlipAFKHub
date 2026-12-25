package com.flipafk.hub.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

/** Một giọng tiếng Việt có trong bộ đọc của máy. Android không cho biết giọng thuộc miền nào, nên người dùng tự nghe và chọn. */
data class VoiceOption(val id: String, val label: String)

/** Giọng đọc tiếng Việt dùng chung cho màn lái xe và Lily. */
object VietnameseVoice {
    const val GOOGLE_ENGINE = "com.google.android.tts"
    const val SAMPLE = "Phía trước một trăm mét là ngã tư có đèn tín hiệu."

    private val VIETNAMESE = Locale("vi", "VN")
    private const val PREFS = "pixdesk_voice"
    private const val KEY_VOICE = "voice_id"

    /** Đặt tiếng Việt và giọng đã chọn. Trả về `false` khi bộ đọc này không có tiếng Việt. */
    fun apply(tts: TextToSpeech, context: Context): Boolean {
        val result = runCatching { tts.setLanguage(VIETNAMESE) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) return false
        val saved = selectedId(context)
        vietnameseVoices(tts).firstOrNull { it.name == saved }?.let { runCatching { tts.voice = it } }
        return true
    }

    /** Bộ đọc nên thử tiếp khi bộ mặc định không có tiếng Việt, ví dụ bộ đọc của Samsung. */
    fun fallbackEngine(tts: TextToSpeech): String? = GOOGLE_ENGINE.takeIf { google -> tts.engines.any { it.name == google } }

    fun options(tts: TextToSpeech): List<VoiceOption> = vietnameseVoices(tts).mapIndexed { i, voice ->
        VoiceOption(voice.name, "Giọng ${i + 1}" + if (voice.isNetworkConnectionRequired) " (cần mạng)" else "")
    }

    fun selectedId(context: Context): String? = prefs(context).getString(KEY_VOICE, null)

    fun select(context: Context, id: String) = prefs(context).edit().putString(KEY_VOICE, id).apply()


    private fun vietnameseVoices(tts: TextToSpeech): List<Voice> = runCatching { tts.voices.orEmpty() }.getOrDefault(emptySet())
        .filter { it.locale.language == "vi" && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features }
        .sortedWith(compareBy({ it.isNetworkConnectionRequired }, { -it.quality }, { it.name }))

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
