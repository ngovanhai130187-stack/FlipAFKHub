package com.flipafk.hub.ai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import com.flipafk.hub.data.QuickActionsController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Máy trạng thái chặt cho luồng giọng nói **Alily AI**.
 * Tại mọi thời điểm chỉ tồn tại DUY NHẤT một trạng thái:
 * - [IDLE_WAITING]: Trạng thái nghỉ, đợi lệnh tiếp theo — micro TẮT hoàn toàn, TTS im lặng.
 * - [LISTENING]: Đang nghe câu hỏi — TTS bắt buộc dừng hẳn trước khi mở micro.
 * - [PROCESSING]: Đã chốt câu hỏi, đang gọi Gemini 2.5 Flash — micro TẮT hoàn toàn.
 * - [SPEAKING]: Đang đọc câu trả lời — micro TẮT hoàn toàn.
 */
enum class VoiceSessionState {
    IDLE_WAITING,
    LISTENING,
    PROCESSING,
    SPEAKING
}

data class AlilyVoiceUiState(
    val sessionState: VoiceSessionState = VoiceSessionState.IDLE_WAITING,
    val rmsLevel: Float = 0f,
    val liveCaption: String = AlilyVoiceController.DEFAULT_IDLE_CAPTION,
    val speakingMessageId: String? = null,
    val ttsReady: Boolean = false,
    val activeListenSessionId: String? = null
)

/**
 * Lõi điều phối trạng thái thuần Kotlin (tách biệt Android Framework để kiểm thử Unit Test trên JVM).
 * Đảm bảo bất biến:
 * 1. Mỗi phiên nghe có 1 `listenSessionId` duy nhất và cờ `hasDeliveredResult = AtomicBoolean(false)`.
 * 2. Chặn tuyệt đối Samsung bắn `onResults` 2 lần hoặc callback trễ từ phiên nghe cũ.
 * 3. `onPartialResults` chỉ cập nhật chữ tạm trên UI, KHÔNG BAO GIỜ chốt lệnh hay gửi lên Gemini.
 * 4. Mỗi `replyNonce` chỉ được phát TTS DUY NHẤT 1 LẦN (chặn đọc lặp khi nhiều màn hình Cover/Main/DeX cùng mở hoặc recompose).
 * 5. Khi TTS đọc xong (`onDone` / `onError`), luôn quay về [VoiceSessionState.IDLE_WAITING] và KHÔNG tự bật lại micro.
 */
internal class AlilyVoiceStateMachine {

    private val _state = MutableStateFlow(AlilyVoiceUiState())
    val state: StateFlow<AlilyVoiceUiState> = _state.asStateFlow()

    private val lastSpokenReplyNonce = AtomicLong(0L)

    @Volatile
    private var currentListenSessionId: String? = null

    @Volatile
    private var currentHasDeliveredResult: AtomicBoolean = AtomicBoolean(true)

    @Volatile
    private var activeUtteranceId: String? = null

    fun beginListening(): Pair<String, AtomicBoolean> {
        val sessionId = UUID.randomUUID().toString()
        val deliveredFlag = AtomicBoolean(false)
        currentListenSessionId = sessionId
        currentHasDeliveredResult = deliveredFlag
        activeUtteranceId = null
        _state.update {
            it.copy(
                sessionState = VoiceSessionState.LISTENING,
                rmsLevel = 0.15f,
                liveCaption = "Alily đang lắng nghe...",
                speakingMessageId = null,
                activeListenSessionId = sessionId
            )
        }
        return sessionId to deliveredFlag
    }

    fun onPartialResult(sessionId: String, partialText: String) {
        if (currentListenSessionId != sessionId) return
        if (currentHasDeliveredResult.get()) return
        if (_state.value.sessionState != VoiceSessionState.LISTENING) return
        val clean = partialText.trim()
        if (clean.isNotBlank()) {
            _state.update { it.copy(liveCaption = clean) }
        }
    }

    fun onRmsChanged(sessionId: String, normalizedRms: Float) {
        if (currentListenSessionId != sessionId) return
        if (currentHasDeliveredResult.get()) return
        if (_state.value.sessionState != VoiceSessionState.LISTENING) return
        _state.update { it.copy(rmsLevel = normalizedRms.coerceIn(0f, 1f)) }
    }

    fun onEndOfSpeech(sessionId: String) {
        if (currentListenSessionId != sessionId) return
        if (currentHasDeliveredResult.get()) return
        _state.update {
            it.copy(
                rmsLevel = 0f,
                liveCaption = "Đang chốt câu nói của bạn..."
            )
        }
    }

    /**
     * Xử lý kết quả cuối cùng từ `SpeechRecognizer.onResults`.
     * Trả về chuỗi câu hỏi hợp lệ DUY NHẤT 1 LẦN nếu hợp lệ; trả về `null` nếu bị bắn đúp, sai phiên hoặc rỗng.
     */
    fun onFinalResult(sessionId: String, deliveredFlag: AtomicBoolean, rawText: String?): String? {
        if (currentListenSessionId != sessionId) return null
        if (!deliveredFlag.compareAndSet(false, true)) return null

        // Chốt phiên nghe ngay lập tức để không nhận thêm bất kỳ callback nào nữa
        currentListenSessionId = null
        val spoken = rawText?.trim().orEmpty()
        if (spoken.isBlank()) {
            transitionToIdleWaiting("Chưa nghe rõ — chạm micro để nói lại")
            return null
        }

        _state.update {
            it.copy(
                sessionState = VoiceSessionState.PROCESSING,
                rmsLevel = 0f,
                liveCaption = "\"$spoken\"",
                speakingMessageId = null,
                activeListenSessionId = null
            )
        }
        return spoken
    }

    fun onRecognitionError(sessionId: String, deliveredFlag: AtomicBoolean) {
        if (currentListenSessionId != sessionId) return
        if (!deliveredFlag.compareAndSet(false, true)) return
        currentListenSessionId = null
        transitionToIdleWaiting("Chưa nghe rõ — chạm micro để nói lại")
    }

    fun cancelListening() {
        currentListenSessionId = null
        currentHasDeliveredResult.set(true)
        if (_state.value.sessionState == VoiceSessionState.LISTENING) {
            transitionToIdleWaiting(AlilyVoiceController.DEFAULT_IDLE_CAPTION)
        }
    }

    fun markProcessingFromText() {
        currentListenSessionId = null
        currentHasDeliveredResult.set(true)
        activeUtteranceId = null
        _state.update {
            it.copy(
                sessionState = VoiceSessionState.PROCESSING,
                rmsLevel = 0f,
                speakingMessageId = null,
                activeListenSessionId = null
            )
        }
    }

    fun tryClaimReplyNonce(replyNonce: Long): Boolean {
        if (replyNonce <= 0L) return false
        while (true) {
            val prev = lastSpokenReplyNonce.get()
            if (replyNonce <= prev) return false
            if (lastSpokenReplyNonce.compareAndSet(prev, replyNonce)) return true
        }
    }

    fun beginSpeaking(messageId: String?): String {
        currentListenSessionId = null
        currentHasDeliveredResult.set(true)
        val utteranceId = "alily_utt_${UUID.randomUUID()}"
        activeUtteranceId = utteranceId
        _state.update {
            it.copy(
                sessionState = VoiceSessionState.SPEAKING,
                rmsLevel = 0f,
                speakingMessageId = messageId,
                activeListenSessionId = null
            )
        }
        return utteranceId
    }

    fun onTtsStart(utteranceId: String?) {
        if (utteranceId == null || utteranceId != activeUtteranceId) return
        _state.update { it.copy(sessionState = VoiceSessionState.SPEAKING) }
    }

    fun onTtsFinished(utteranceId: String?) {
        if (utteranceId == null || utteranceId != activeUtteranceId) return
        activeUtteranceId = null
        transitionToIdleWaiting(AlilyVoiceController.DEFAULT_IDLE_CAPTION)
    }

    fun stopSpeakingOnly() {
        activeUtteranceId = null
        if (_state.value.sessionState == VoiceSessionState.SPEAKING) {
            transitionToIdleWaiting(AlilyVoiceController.DEFAULT_IDLE_CAPTION)
        } else {
            _state.update { it.copy(speakingMessageId = null) }
        }
    }

    fun onProcessingCompletedSilent() {
        if (_state.value.sessionState == VoiceSessionState.PROCESSING) {
            transitionToIdleWaiting(AlilyVoiceController.DEFAULT_IDLE_CAPTION)
        }
    }

    fun setTtsReady(ready: Boolean) {
        _state.update { it.copy(ttsReady = ready) }
    }

    fun transitionToIdleWaiting(caption: String = AlilyVoiceController.DEFAULT_IDLE_CAPTION) {
        currentListenSessionId = null
        currentHasDeliveredResult.set(true)
        activeUtteranceId = null
        _state.update {
            it.copy(
                sessionState = VoiceSessionState.IDLE_WAITING,
                rmsLevel = 0f,
                liveCaption = caption,
                speakingMessageId = null,
                activeListenSessionId = null
            )
        }
    }

    fun resetForTest() {
        lastSpokenReplyNonce.set(0L)
        transitionToIdleWaiting(AlilyVoiceController.DEFAULT_IDLE_CAPTION)
        _state.update { it.copy(ttsReady = false) }
    }
}

/**
 * Bộ điều khiển giọng nói đơn lệ (App-level Singleton) duy nhất cho **Alily AI** trên toàn ứng dụng
 * (Cover OS, Màn hình chính MainActivity, QuickPanel và Samsung DeX).
 *
 * Mọi màn hình Compose chỉ quan sát [state] và gọi hàm điều khiển trên đối tượng này;
 * TUYỆT ĐỐI KHÔNG tự tạo `TextToSpeech` hay `SpeechRecognizer` cục bộ.
 */
object AlilyVoiceController {

    const val DEFAULT_IDLE_CAPTION = "Đang đợi lệnh tiếp theo — chạm micro để nói"

    private data class PendingUtterance(
        val text: String,
        val messageId: String?,
        val speechRate: Float,
        val utteranceId: String
    )

    private val machine = AlilyVoiceStateMachine()
    val state: StateFlow<AlilyVoiceUiState> = machine.state

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val ttsInitStarted = AtomicBoolean(false)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var ttsEngine: TextToSpeech? = null

    @Volatile
    private var ttsReady: Boolean = false

    @Volatile
    private var speechRecognizer: SpeechRecognizer? = null

    @Volatile
    private var pendingUtterance: PendingUtterance? = null

    @Volatile
    private var lastSpeechRate: Float = 0.90f

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        ensureTtsInitialized(ctx)
    }

    private fun ensureTtsInitialized(ctx: Context) {
        if (!ttsInitStarted.compareAndSet(false, true)) return
        runOnMain {
            var localTts: TextToSpeech? = null
            localTts = TextToSpeech(ctx) { status ->
                runOnMain {
                    val eng = localTts
                    if (status == TextToSpeech.SUCCESS && eng != null) {
                        val res = runCatching { eng.setLanguage(Locale("vi", "VN")) }
                            .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
                        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                            runCatching { eng.setLanguage(Locale.getDefault()) }
                        }
                        runCatching {
                            eng.setSpeechRate(lastSpeechRate.coerceIn(0.72f, 1.15f))
                            eng.setPitch(1.02f)
                            eng.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                override fun onStart(utteranceId: String?) {
                                    runOnMain { machine.onTtsStart(utteranceId) }
                                }

                                override fun onDone(utteranceId: String?) {
                                    runOnMain {
                                        // Đọc xong 1 lần -> dừng hoàn toàn ở IDLE_WAITING, KHÔNG tự mở lại micro!
                                        machine.onTtsFinished(utteranceId)
                                    }
                                }

                                @Deprecated("Deprecated in Java")
                                override fun onError(utteranceId: String?) {
                                    runOnMain { machine.onTtsFinished(utteranceId) }
                                }

                                override fun onError(utteranceId: String?, errorCode: Int) {
                                    runOnMain { machine.onTtsFinished(utteranceId) }
                                }

                                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                                    runOnMain { machine.onTtsFinished(utteranceId) }
                                }
                            })
                        }
                        ttsEngine = eng
                        ttsReady = true
                        machine.setTtsReady(true)

                        // Nếu có câu trả lời đang chờ TTS khởi tạo xong -> phát đúng 1 lần ngay bây giờ
                        val pending = pendingUtterance
                        pendingUtterance = null
                        if (pending != null && machine.state.value.sessionState == VoiceSessionState.SPEAKING) {
                            dispatchTtsSpeakOnMain(pending.text, pending.speechRate, pending.utteranceId)
                        }
                    } else {
                        ttsInitStarted.set(false)
                        ttsReady = false
                        machine.setTtsReady(false)
                        pendingUtterance = null
                        if (machine.state.value.sessionState == VoiceSessionState.SPEAKING) {
                            machine.transitionToIdleWaiting(DEFAULT_IDLE_CAPTION)
                        }
                    }
                }
            }
        }
    }

    fun updateSpeechRate(rate: Float) {
        val clamped = rate.coerceIn(0.72f, 1.15f)
        lastSpeechRate = clamped
        runOnMain {
            if (ttsReady) {
                runCatching { ttsEngine?.setSpeechRate(clamped) }
            }
        }
    }

    /**
     * Bật/tắt micro theo máy trạng thái chặt:
     * - Nếu đang [VoiceSessionState.LISTENING]: dừng & hủy micro, quay về [VoiceSessionState.IDLE_WAITING].
     * - Nếu đang [VoiceSessionState.PROCESSING]: đang đợi Gemini trả lời, không mở micro chồng chéo.
     * - Nếu đang [VoiceSessionState.IDLE_WAITING] hoặc [VoiceSessionState.SPEAKING]: dừng hẳn TTS, mở phiên nghe mới.
     */
    fun toggleListening(context: Context, quickActions: QuickActionsController) {
        val ctx = context.applicationContext
        init(ctx)
        when (machine.state.value.sessionState) {
            VoiceSessionState.LISTENING -> stopListening()
            VoiceSessionState.PROCESSING -> {
                // Đang xử lý câu hỏi trước đó — giữ micro tắt hoàn toàn
            }
            VoiceSessionState.IDLE_WAITING,
            VoiceSessionState.SPEAKING -> startListening(ctx, quickActions)
        }
    }

    fun startListening(context: Context, quickActions: QuickActionsController) {
        val ctx = context.applicationContext
        init(ctx)
        runOnMain {
            if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
                Toast.makeText(ctx, "Máy chưa bật dịch vụ Nhận dạng giọng nói Google", Toast.LENGTH_SHORT).show()
                machine.transitionToIdleWaiting("Thiết bị chưa bật dịch vụ nhận dạng giọng nói")
                return@runOnMain
            }

            // BẮT BUỘC dừng hẳn TTS và hủy mọi SpeechRecognizer cũ trước khi mở micro
            stopTtsHardwareOnMain()
            destroyRecognizerOnMain()

            val (sessionId, hasDeliveredResult) = machine.beginListening()

            val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(ctx) }.getOrNull()
            if (sr == null) {
                machine.transitionToIdleWaiting("Không thể khởi tạo Micro lúc này")
                return@runOnMain
            }
            speechRecognizer = sr

            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    // Đã ở trạng thái LISTENING
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    runOnMain { machine.onRmsChanged(sessionId, norm) }
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    runOnMain { machine.onEndOfSpeech(sessionId) }
                }

                override fun onError(error: Int) {
                    runOnMain {
                        if (!hasDeliveredResult.get()) {
                            destroyRecognizerOnMain()
                            machine.onRecognitionError(sessionId, hasDeliveredResult)
                        }
                    }
                }

                override fun onResults(results: Bundle?) {
                    val raw = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                    runOnMain {
                        val accepted = machine.onFinalResult(sessionId, hasDeliveredResult, raw)
                            ?: return@runOnMain
                        // Tắt & hủy micro ngay lập tức trước khi gửi Gemini
                        destroyRecognizerOnMain()
                        LilyAiBoxEngine.sendUserMessage(
                            context = ctx,
                            quickActions = quickActions,
                            rawText = accepted,
                            fromVoice = true,
                            voiceSessionId = sessionId
                        )
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    // Chỉ hiển thị chữ tạm trên UI — TUYỆT ĐỐI KHÔNG gửi lên Gemini
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (partial.isNotBlank()) {
                        runOnMain { machine.onPartialResult(sessionId, partial) }
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }

            runCatching { sr.startListening(intent) }.onFailure {
                destroyRecognizerOnMain()
                machine.transitionToIdleWaiting("Không thể mở Micro lúc này")
                Toast.makeText(ctx, "Không thể mở Micro lúc này", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun stopListening() {
        runOnMain {
            destroyRecognizerOnMain()
            machine.cancelListening()
        }
    }

    /**
     * Đọc câu trả lời mới DUY NHẤT 1 LẦN cho mỗi [replyNonce].
     * Được gọi trực tiếp từ [LilyAiBoxEngine] sau khi nhận phản hồi, không phụ thuộc `LaunchedEffect` của Compose.
     */
    fun speakReplyOnce(
        context: Context,
        replyNonce: Long,
        rawText: String,
        messageId: String?,
        speechRate: Float
    ) {
        val ctx = context.applicationContext
        init(ctx)
        if (!machine.tryClaimReplyNonce(replyNonce)) return
        val clean = LilyAiBoxEngine.stripMarkdownForVoice(rawText)
        if (clean.isBlank()) {
            onProcessingCompletedSilent()
            return
        }
        speakInternal(clean, messageId, speechRate)
    }

    /**
     * Đọc thủ công khi người dùng bấm nút Loa trên một tin nhắn hoặc nút "Đọc lại".
     */
    fun speakManual(
        context: Context,
        rawText: String,
        messageId: String?,
        speechRate: Float
    ) {
        val ctx = context.applicationContext
        init(ctx)
        val clean = LilyAiBoxEngine.stripMarkdownForVoice(rawText)
        if (clean.isBlank()) return
        speakInternal(clean, messageId, speechRate)
    }

    private fun speakInternal(cleanText: String, messageId: String?, speechRate: Float) {
        val clampedRate = speechRate.coerceIn(0.72f, 1.15f)
        lastSpeechRate = clampedRate
        runOnMain {
            // Micro bắt buộc TẮT hoàn toàn trước khi phát TTS
            destroyRecognizerOnMain()
            stopTtsHardwareOnMain()

            val utteranceId = machine.beginSpeaking(messageId)
            if (ttsReady && ttsEngine != null) {
                dispatchTtsSpeakOnMain(cleanText, clampedRate, utteranceId)
            } else {
                pendingUtterance = PendingUtterance(cleanText, messageId, clampedRate, utteranceId)
                appContext?.let { ensureTtsInitialized(it) }
            }
        }
    }

    private fun dispatchTtsSpeakOnMain(cleanText: String, speechRate: Float, utteranceId: String) {
        val eng = ttsEngine
        if (eng == null || !ttsReady) {
            machine.transitionToIdleWaiting(DEFAULT_IDLE_CAPTION)
            return
        }
        val spokenOk = runCatching {
            eng.setSpeechRate(speechRate.coerceIn(0.72f, 1.15f))
            eng.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, utteranceId) == TextToSpeech.SUCCESS
        }.getOrDefault(false)
        if (!spokenOk) {
            machine.transitionToIdleWaiting(DEFAULT_IDLE_CAPTION)
        }
    }

    fun markProcessingFromText() {
        runOnMain {
            destroyRecognizerOnMain()
            stopTtsHardwareOnMain()
            machine.markProcessingFromText()
        }
    }

    fun onProcessingCompletedSilent() {
        runOnMain {
            machine.onProcessingCompletedSilent()
        }
    }

    fun stopSpeaking() {
        runOnMain {
            stopTtsHardwareOnMain()
            machine.stopSpeakingOnly()
        }
    }

    fun stopAll() {
        runOnMain {
            destroyRecognizerOnMain()
            stopTtsHardwareOnMain()
            machine.transitionToIdleWaiting(DEFAULT_IDLE_CAPTION)
        }
    }

    private fun stopTtsHardwareOnMain() {
        pendingUtterance = null
        runCatching { ttsEngine?.stop() }
    }

    private fun destroyRecognizerOnMain() {
        val sr = speechRecognizer
        speechRecognizer = null
        if (sr != null) {
            runCatching { sr.setRecognitionListener(null) }
            runCatching { sr.cancel() }
            runCatching { sr.destroy() }
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}
