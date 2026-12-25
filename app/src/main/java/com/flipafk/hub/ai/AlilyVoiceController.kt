package com.flipafk.hub.ai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.voice.VietnameseVoice
import com.flipafk.hub.voice.VoiceOption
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
 * - [PROCESSING]: Đã chốt câu hỏi, đang chờ câu trả lời — micro TẮT hoàn toàn.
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
    /** Máy đang thật sự phát tiếng (không tính lúc chờ câu kế tiếp), dùng cho cử động môi của Lily. */
    val isVoicing: Boolean = false,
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

    /** Các câu đã đưa vào hàng đọc, theo thứ tự, kèm chữ để hiện phụ đề. */
    private val queuedUtterances = LinkedHashMap<String, String>()

    private var startedUtterance: String? = null

    /** Câu đang đọc hoặc sắp đọc. */
    @Synchronized
    fun nextUtterance(): String? = queuedUtterances.keys.firstOrNull()

    @Synchronized
    fun isStarted(utteranceId: String): Boolean = startedUtterance == utteranceId

    /** Câu trả lời đang tới dần: còn mở thì đọc hết hàng vẫn chưa phải là xong. */
    private var openReplyToken: String? = null

    @Synchronized
    private fun clearUtterances() {
        queuedUtterances.clear()
        openReplyToken = null
    }

    fun beginListening(): Pair<String, AtomicBoolean> {
        val sessionId = UUID.randomUUID().toString()
        val deliveredFlag = AtomicBoolean(false)
        currentListenSessionId = sessionId
        currentHasDeliveredResult = deliveredFlag
        clearUtterances()
        _state.update {
            it.copy(
                sessionState = VoiceSessionState.LISTENING,
                rmsLevel = 0.15f,
                isVoicing = false,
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
                isVoicing = false,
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
                isVoicing = false,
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
        clearUtterances()
        _state.update {
            it.copy(
                sessionState = VoiceSessionState.PROCESSING,
                rmsLevel = 0f,
                isVoicing = false,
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

    @Synchronized
    private fun enqueue(caption: String): String {
        val id = "alily_utt_${UUID.randomUUID()}"
        queuedUtterances[id] = caption
        return id
    }

    /** Mở một câu trả lời sẽ được đọc từng câu khi chữ về tới. Vẫn ở PROCESSING cho tới câu đầu tiên. */
    @Synchronized
    fun openReply(messageId: String): String {
        currentListenSessionId = null
        currentHasDeliveredResult.set(true)
        clearUtterances()
        val token = UUID.randomUUID().toString()
        openReplyToken = token
        _state.update { it.copy(rmsLevel = 0f, isVoicing = false, speakingMessageId = messageId, activeListenSessionId = null) }
        return token
    }

    /** Thêm một câu vào hàng đọc. Trả về null khi câu trả lời này đã bị dừng hoặc thay thế. */
    @Synchronized
    fun addReplyPart(token: String, caption: String): String? {
        if (openReplyToken != token) return null
        _state.update { it.copy(sessionState = VoiceSessionState.SPEAKING, rmsLevel = 0f) }
        return enqueue(caption)
    }

    /** Không còn câu nào nữa: đọc hết hàng là xong. */
    @Synchronized
    fun closeReply(token: String) {
        if (openReplyToken != token) return
        openReplyToken = null
        if (queuedUtterances.isEmpty()) transitionToIdleWaiting(AlilyVoiceController.DEFAULT_IDLE_CAPTION)
    }

    @Synchronized
    fun onTtsStart(utteranceId: String?) {
        val caption = queuedUtterances[utteranceId ?: return] ?: return
        startedUtterance = utteranceId
        _state.update {
            it.copy(
                sessionState = VoiceSessionState.SPEAKING,
                isVoicing = true,
                liveCaption = caption.ifBlank { it.liveCaption }
            )
        }
    }

    @Synchronized
    fun onTtsFinished(utteranceId: String?) {
        if (queuedUtterances.remove(utteranceId ?: return) == null) return
        if (queuedUtterances.isEmpty()) {
            if (openReplyToken == null) transitionToIdleWaiting(AlilyVoiceController.DEFAULT_IDLE_CAPTION)
            else _state.update { it.copy(isVoicing = false) }
        }
    }

    fun stopSpeakingOnly() {
        clearUtterances()
        if (_state.value.sessionState == VoiceSessionState.SPEAKING) {
            transitionToIdleWaiting(AlilyVoiceController.DEFAULT_IDLE_CAPTION)
        } else {
            _state.update { it.copy(speakingMessageId = null, isVoicing = false) }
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
        clearUtterances()
        _state.update {
            it.copy(
                sessionState = VoiceSessionState.IDLE_WAITING,
                rmsLevel = 0f,
                isVoicing = false,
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

    private const val VOICE_SAMPLE = "Chào bạn, mình là Lily. Bạn nghe giọng này có dễ chịu không?"
    private const val SILENT_START_MS = 700L

    private class PendingUtterance(val text: String, val utteranceId: String)

    private val machine = AlilyVoiceStateMachine()
    val state: StateFlow<AlilyVoiceUiState> = machine.state

    /** Khẩu hình khớp với chữ đang đọc, cho nhân vật Lily. */
    internal val lipSync = LilyLipSync()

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

    /** Các câu tới trước khi bộ đọc sẵn sàng. Chỉ dùng trên luồng chính. */
    private val pendingUtterances = mutableListOf<PendingUtterance>()

    /** Chữ của các câu đã giao cho bộ đọc, để khớp môi. Chỉ dùng trên luồng chính. */
    private val utteranceTexts = HashMap<String?, String>()

    /** Giọng cần mạng đã từng lỗi, từ đó chỉ dùng giọng có sẵn trong máy. Chỉ dùng trên luồng chính. */
    private var networkVoiceFailed = false

    @Volatile
    private var lastSpeechRate: Float = 0.90f

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        ensureTtsInitialized(ctx)
    }

    private fun ensureTtsInitialized(ctx: Context) {
        if (!ttsInitStarted.compareAndSet(false, true)) return
        startTts(ctx, enginePackage = null, lastTry = false)
    }

    /** @param lastTry không đổi bộ đọc nữa, dùng bộ này dù thiếu giọng nữ. */
    private fun startTts(ctx: Context, enginePackage: String?, lastTry: Boolean) {
        runOnMain {
            var localTts: TextToSpeech? = null
            localTts = TextToSpeech(ctx, { status ->
                runOnMain {
                    val eng = localTts
                    if (status == TextToSpeech.SUCCESS && eng != null) {
                        val speaksVietnamese = VietnameseVoice.applyForLily(eng, ctx)
                        if (!lastTry && !(speaksVietnamese && VietnameseVoice.hasFemale(eng))) {
                            // Bộ đọc mặc định thiếu tiếng Việt hoặc thiếu giọng nữ thì thử bộ đọc của Google,
                            // không khá hơn thì quay về bộ mặc định.
                            val google = if (enginePackage == null) VietnameseVoice.fallbackEngine(eng) else null
                            if (google != null || enginePackage != null) {
                                val next = google ?: if (speaksVietnamese) enginePackage else null
                                if (next != enginePackage) {
                                    eng.shutdown()
                                    startTts(ctx, next, lastTry = google == null)
                                    return@runOnMain
                                }
                            }
                        }
                        if (!speaksVietnamese) runCatching { eng.setLanguage(Locale.getDefault()) }
                        runCatching {
                            eng.setSpeechRate(lastSpeechRate.coerceIn(0.72f, 1.15f))
                            eng.setPitch(1.02f)
                            eng.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                override fun onStart(utteranceId: String?) {
                                    runOnMain { beginUtterance(utteranceId) }
                                }

                                override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                                    val now = SystemClock.uptimeMillis()
                                    runOnMain { lipSync.onWord(start, now) }
                                }

                                override fun onDone(utteranceId: String?) {
                                    runOnMain {
                                        // Đọc xong 1 lần -> dừng hoàn toàn ở IDLE_WAITING, KHÔNG tự mở lại micro!
                                        finishUtterance(utteranceId)
                                    }
                                }

                                @Deprecated("Deprecated in Java")
                                override fun onError(utteranceId: String?) {
                                    runOnMain { finishUtterance(utteranceId) }
                                }

                                override fun onError(utteranceId: String?, errorCode: Int) {
                                    runOnMain {
                                        val lostNetwork = errorCode == TextToSpeech.ERROR_NETWORK || errorCode == TextToSpeech.ERROR_NETWORK_TIMEOUT
                                        val text = utteranceTexts[utteranceId]
                                        if (lostNetwork && !networkVoiceFailed && text != null && utteranceId != null) {
                                            // Giọng cần mạng mà mất mạng: đọc lại câu này bằng giọng có sẵn trong máy.
                                            networkVoiceFailed = true
                                            VietnameseVoice.applyForLily(eng, ctx, allowNetwork = false)
                                            dispatchTtsSpeakOnMain(text, utteranceId)
                                        } else {
                                            finishUtterance(utteranceId)
                                        }
                                    }
                                }

                                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                                    runOnMain { finishUtterance(utteranceId) }
                                }
                            })
                        }
                        ttsEngine = eng
                        ttsReady = true
                        machine.setTtsReady(true)

                        val waiting = pendingUtterances.toList()
                        pendingUtterances.clear()
                        if (machine.state.value.sessionState == VoiceSessionState.SPEAKING) {
                            waiting.forEach { dispatchTtsSpeakOnMain(it.text, it.utteranceId) }
                        }
                    } else if (enginePackage != null) {
                        // Bộ đọc của Google không mở được: dùng lại bộ mặc định thay vì im lặng.
                        eng?.shutdown()
                        startTts(ctx, null, lastTry = true)
                    } else {
                        ttsInitStarted.set(false)
                        ttsReady = false
                        machine.setTtsReady(false)
                        pendingUtterances.clear()
                        if (machine.state.value.sessionState == VoiceSessionState.SPEAKING) {
                            machine.transitionToIdleWaiting(DEFAULT_IDLE_CAPTION)
                        }
                    }
                }
            }, enginePackage)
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

            // Người dùng nói chen vào: bỏ câu đang trả lời dở để nghe câu mới.
            LilyAiBoxEngine.stopAnswering()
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
        setRate(speechRate)
        runOnMain {
            // Micro bắt buộc TẮT hoàn toàn trước khi phát TTS
            destroyRecognizerOnMain()
            stopTtsHardwareOnMain()
            // Bộ đọc từ chối đoạn dài hơn khoảng 4.000 ký tự, nên bài dài được đọc theo từng câu.
            val token = machine.openReply(messageId.orEmpty())
            LilySentenceSplitter().take(cleanText, finished = true).forEach { queueReplyPartOnMain(token, it) }
            machine.closeReply(token)
        }
    }

    /** Bắt đầu đọc một câu trả lời đang được viết dần. Trả về mã để gọi [speakReplyPart] và [endReplySpeech]. */
    internal fun beginReplySpeech(context: Context, messageId: String, speechRate: Float): String {
        init(context.applicationContext)
        setRate(speechRate)
        val token = machine.openReply(messageId)
        runOnMain {
            stopTtsHardwareOnMain()
            // Người dùng có thể vừa đổi giọng ở màn lái xe hoặc vừa tải thêm giọng.
            ttsEngine?.takeIf { ttsReady }?.let { VietnameseVoice.applyForLily(it, context.applicationContext, !networkVoiceFailed) }
        }
        return token
    }

    internal fun speakReplyPart(token: String, rawText: String) {
        val clean = LilyAiBoxEngine.stripMarkdownForVoice(rawText)
        if (clean.none { it.isLetterOrDigit() }) return
        runOnMain { queueReplyPartOnMain(token, clean) }
    }

    internal fun endReplySpeech(token: String) {
        runOnMain { machine.closeReply(token) }
    }

    /** Dừng đọc câu trả lời đang viết dở, không đụng tới micro đang nghe. */
    internal fun cancelReplySpeech() {
        runOnMain {
            if (machine.state.value.sessionState != VoiceSessionState.LISTENING) {
                stopTtsHardwareOnMain()
                machine.transitionToIdleWaiting(DEFAULT_IDLE_CAPTION)
            }
        }
    }

    private fun setRate(speechRate: Float) {
        lastSpeechRate = speechRate.coerceIn(0.72f, 1.15f)
    }

    private fun queueReplyPartOnMain(token: String, cleanText: String) {
        val utteranceId = machine.addReplyPart(token, cleanText) ?: return
        if (ttsReady && ttsEngine != null) {
            dispatchTtsSpeakOnMain(cleanText, utteranceId)
        } else {
            pendingUtterances += PendingUtterance(cleanText, utteranceId)
            appContext?.let { ensureTtsInitialized(it) }
        }
    }

    private fun dispatchTtsSpeakOnMain(cleanText: String, utteranceId: String) {
        val spokenOk = runCatching {
            val eng = checkNotNull(ttsEngine)
            eng.setSpeechRate(lastSpeechRate)
            utteranceTexts[utteranceId] = cleanText
            eng.speak(cleanText, TextToSpeech.QUEUE_ADD, null, utteranceId) == TextToSpeech.SUCCESS
        }.getOrDefault(false)
        if (!spokenOk) machine.onTtsFinished(utteranceId) else watchForSilentStart()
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

    private fun beginUtterance(utteranceId: String?) {
        machine.onTtsStart(utteranceId)
        utteranceTexts[utteranceId]?.let { lipSync.onUtteranceStart(it, lastSpeechRate, SystemClock.uptimeMillis()) }
    }

    private fun finishUtterance(utteranceId: String?) {
        utteranceTexts.remove(utteranceId)
        machine.onTtsFinished(utteranceId)
        watchForSilentStart()
    }

    /** Có bộ đọc phát tiếng mà không báo đã bắt đầu; khi đó tự bắt nhịp để môi Lily vẫn cử động. */
    private fun watchForSilentStart() {
        val next = machine.nextUtterance() ?: return
        mainHandler.postDelayed({
            if (machine.nextUtterance() == next && !machine.isStarted(next) && runCatching { ttsEngine?.isSpeaking }.getOrNull() == true) {
                beginUtterance(next)
            }
        }, SILENT_START_MS)
    }

    /** Các giọng tiếng Việt trong bộ đọc Lily đang dùng, để chọn trong cài đặt. */
    fun voiceOptions(): List<VoiceOption> = ttsEngine?.takeIf { ttsReady }?.let(VietnameseVoice::options).orEmpty()

    fun currentVoiceId(context: Context): String? = ttsEngine?.takeIf { ttsReady }?.let { VietnameseVoice.lilyVoiceId(it, context) }

    /** Chọn giọng riêng cho Lily và đọc thử một câu. */
    fun chooseVoice(context: Context, id: String, speechRate: Float) {
        VietnameseVoice.selectForLily(context, id)
        networkVoiceFailed = false
        ttsEngine?.takeIf { ttsReady }?.let { VietnameseVoice.applyForLily(it, context.applicationContext) }
        speakManual(context, VOICE_SAMPLE, null, speechRate)
    }

    private fun stopTtsHardwareOnMain() {
        pendingUtterances.clear()
        utteranceTexts.clear()
        lipSync.stop()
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
