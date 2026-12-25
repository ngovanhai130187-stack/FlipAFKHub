package com.flipafk.hub.ai

import android.content.Context
import android.hardware.display.DisplayManager
import android.net.Uri
import android.view.Display
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.dex.DexFreeformWindowManager
import com.flipafk.hub.dex.DexResolutionPreset
import com.flipafk.hub.dex.OneUi9SnapMode
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.perf.SnapdragonThermalRamGovernor
import com.flipafk.hub.service.PixdeskNotificationListenerService
import com.flipafk.hub.ui.driving.VIETNAM_QCVN_ROAD_SIGNS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

enum class LilyPersona(
    val id: String,
    val title: String,
    val shortTitle: String,
    val subtitle: String,
    val systemPrompt: String,
    /** Trả lời đầy đủ. Chế độ lái xe để ngắn cho an toàn. */
    val thorough: Boolean
) {
    COMPANION(
        id = "companion",
        title = "Lily Đồng hành",
        shortTitle = "Lily AI",
        subtitle = "Trợ lý thông minh, ấm áp, tự nhiên (Lily AI Box)",
        systemPrompt = "Bạn là Lily — trợ lý AI đồng hành thông minh, ấm áp và thân thiện tích hợp trong Pixdesk trên Samsung Galaxy Z Flip 5. Hãy trò chuyện tự nhiên bằng tiếng Việt, ấm áp và hữu ích.",
        thorough = true
    ),
    COPILOT(
        id = "copilot",
        title = "Lily Lái xe & Luật VN",
        shortTitle = "Lái xe",
        subtitle = "Tư vấn lộ trình, biển báo QCVN 41:2019 & an toàn",
        systemPrompt = "Bạn là Lily Co-Pilot — trợ lý lái xe chuyên nghiệp tại Việt Nam. Trả lời cực kỳ ngắn gọn, rõ ràng để người lái dễ nghe khi đang cầm vô-lăng, nắm vững luật giao thông đường bộ Việt Nam QCVN 41:2019/BGTVT.",
        thorough = false
    ),
    ENGLISH(
        id = "english",
        title = "Lily Gia sư Anh–Việt",
        shortTitle = "Tiếng Anh",
        subtitle = "Dịch thuật, luyện giao tiếp & sửa ngữ pháp",
        systemPrompt = "Bạn là Lily — gia sư tiếng Anh thân thiện. Hãy dịch chuẩn tự nhiên Anh-Việt, giải thích ngữ pháp và cách dùng, kèm phiên âm và vài ví dụ thực tế dễ nhớ.",
        thorough = true
    ),
    EXPERT(
        id = "expert",
        title = "Lily Chuyên gia & Công việc",
        shortTitle = "Công việc",
        subtitle = "Viết email, tóm tắt, tính toán & mẹo công nghệ",
        systemPrompt = "Bạn là Lily Expert — trợ lý công việc chuyên sâu và logic. Trình bày mạch lạc, đi thẳng vào giải pháp, kèm lý do và các bước thực hiện.",
        thorough = true
    );

    companion object {
        fun fromId(id: String?): LilyPersona =
            entries.firstOrNull { it.id == id } ?: COMPANION
    }
}

enum class LilyAiProvider(
    val id: String,
    val label: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val requiresApiKey: Boolean,
    val hint: String
) {
    BUILT_IN_FREE(
        id = "builtin_free",
        label = "Lily Tích hợp (Miễn phí · Không cần Key)",
        defaultBaseUrl = "",
        defaultModel = "lily-smart-vn",
        requiresApiKey = false,
        hint = "Chạy ngay tức thì: điều khiển máy, ghi nhớ cục bộ, tra luật biển báo VN, tính toán & tra cứu Wikipedia tiếng Việt!"
    ),
    GEMINI(
        id = "gemini",
        label = "Google Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultModel = GeminiRestClient.DEFAULT_GEMINI_MODEL,
        requiresApiKey = true,
        hint = "Nên dùng. Khóa miễn phí lấy ở Google AI Studio, trả lời nhanh và nói tiếng Việt tốt."
    ),
    OPENAI(
        id = "openai",
        label = "OpenAI / ChatGPT",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-6-luna",
        requiresApiKey = true,
        hint = "Kết nối chuẩn OpenAI Chat Completions API."
    ),
    GROQ(
        id = "groq",
        label = "Groq (Tốc độ tức thì)",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        defaultModel = "openai/gpt-oss-120b",
        requiresApiKey = true,
        hint = "Tốc độ phản hồi cực nhanh (< 1 giây), rất hợp cho chế độ Gọi thoại Lily!"
    ),
    DEEPSEEK(
        id = "deepseek",
        label = "DeepSeek AI",
        defaultBaseUrl = "https://api.deepseek.com",
        defaultModel = "deepseek-flash",
        requiresApiKey = true,
        hint = "Mô hình DeepSeek suy luận mạnh, tiết kiệm chi phí."
    ),
    CUSTOM_XIAOZHI(
        id = "custom_openai",
        label = "Custom / Xiaozhi / OpenAI-Compatible",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-6-luna",
        requiresApiKey = false,
        hint = "Hỗ trợ mọi server tương thích chuẩn OpenAI (Ollama, LM Studio, OpenRouter, Xiaozhi AI Box gateway...)."
    );

    companion object {
        fun fromId(id: String?): LilyAiProvider =
            entries.firstOrNull { it.id == id } ?: BUILT_IN_FREE
    }
}

data class LilyChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val skillTag: String? = null
)

data class LilyMemoryNote(
    val id: String = UUID.randomUUID().toString(),
    val content: String,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class AlilyPendingToolAction(
    val id: String = UUID.randomUUID().toString(),
    val toolId: String,
    val title: String,
    val detail: String,
    val adbPreview: String,
    val param: String = ""
)

data class LilyAiConfig(
    val provider: LilyAiProvider = LilyAiProvider.BUILT_IN_FREE,
    val persona: LilyPersona = LilyPersona.COMPANION,
    val apiKey: String = "",
    val cloudProjectId: String = "",
    val customBaseUrl: String = "",
    val customModel: String = "",
    val geminiDeepThinking: Boolean = false,
    val autoSpeakReplies: Boolean = true,
    val voiceSpeechRate: Float = 0.90f,
    val continuousVoiceMode: Boolean = false,
    val animateCharacter: Boolean = true,
    val userNickname: String = "Bạn"
)

data class LilyAiUiState(
    val messages: List<LilyChatMessage> = emptyList(),
    val memories: List<LilyMemoryNote> = emptyList(),
    val config: LilyAiConfig = LilyAiConfig(),
    /** Đang chờ những chữ đầu tiên của câu trả lời. */
    val isThinking: Boolean = false,
    /** Tin nhắn đang được viết dần; null khi câu trả lời đã xong. */
    val streamingMessageId: String? = null,
    val lastReplyNonce: Long = 0L,
    val statusLine: String = "Alily AI · One UI 9 sẵn sàng trò chuyện & điều khiển DeX",
    val pendingToolAction: AlilyPendingToolAction? = null,
    val isKeystoreEncrypted: Boolean = false
) {
    val isAnswering: Boolean get() = isThinking || streamingMessageId != null
}

/**
 * Động cơ Trợ lý Chatbot **Lily AI Box** (tham khảo kiến trúc local-first của `1141413675/lily` & Xiaozhi AI Box):
 * - Lưu trữ 100% cục bộ trên máy (tin nhắn, bộ nhớ dài hạn Memory, cấu hình persona — bảo mật tuyệt đối, không cần tài khoản).
 * - Tích hợp sẵn kỹ năng điều khiển thiết bị thực tế trên Galaxy Z Flip 5 (Đèn pin, Wi-Fi, Bluetooth, DND, Độ sáng, Âm lượng, Pin, Giờ, Luật biển báo VN, Máy tính).
 * - Hỗ trợ song song Chế độ Miễn phí tích hợp (Offline + Tra cứu Wikipedia VN) VÀ kết nối trực tiếp Google Gemini, OpenAI, Groq, DeepSeek, Custom/Xiaozhi API.
 * - Tự động làm sạch ký tự Markdown trước khi đọc giọng nói Tiếng Việt (giống `1141413675/lily`).
 */
object LilyAiBoxEngine {

    private const val PREFS_NAME = "pixdesk_lily_ai_box_v1"
    private const val KEY_MESSAGES = "lily_messages_json"
    private const val KEY_MEMORIES = "lily_memories_json"
    private const val KEY_PROVIDER = "lily_provider"
    private const val KEY_PERSONA = "lily_persona"
    private const val KEY_API_KEY = "lily_api_key"
    private const val KEY_BASE_URL = "lily_base_url"
    private const val KEY_MODEL = "lily_model"
    private const val KEY_DEEP_THINKING = "lily_gemini_deep_thinking"
    private const val KEY_ANIMATE = "lily_animate"
    private const val KEY_AUTO_SPEAK = "lily_auto_speak"
    private const val KEY_VOICE_RATE = "lily_voice_rate"
    private const val KEY_CONTINUOUS_VOICE = "lily_continuous_voice"
    private const val KEY_NICKNAME = "lily_nickname"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(LilyAiUiState())
    val state: StateFlow<LilyAiUiState> = _state.asStateFlow()

    @Volatile
    private var initialized = false

    @Volatile
    private var appContext: Context? = null

    private class ActiveRequest(val question: String) {
        val call = LilyCall()
        val replyId: String = UUID.randomUUID().toString()
    }

    private val activeRequest = AtomicReference<ActiveRequest?>(null)

    /** Câu trả lời bị ngắt vì mất kết nối giữa chừng. */
    internal const val FINISH_INTERRUPTED = "INTERRUPTED"
    private const val ERROR_TAG = "Lỗi kết nối"
    private const val STREAM_UI_INTERVAL_MS = 60L
    private const val MAX_REPLY_TOKENS = 4_096

    @Volatile
    private var lastProcessedVoiceSessionId: String? = null

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val ctx = context.applicationContext
        appContext = ctx
        SnapdragonThermalRamGovernor.start(ctx)
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        // Tự động di trú API Key cũ (nếu có) sang Android Keystore AES-256-GCM bảo mật phần cứng!
        val legacyKey = prefs.getString(KEY_API_KEY, "") ?: ""
        var resolvedKey = AlilySecureKeyVault.readApiKeyDecrypted(ctx)
        if (resolvedKey.isBlank() && legacyKey.isNotBlank()) {
            if (AlilySecureKeyVault.saveApiKeyEncrypted(ctx, legacyKey)) {
                prefs.edit().remove(KEY_API_KEY).apply()
            }
            resolvedKey = legacyKey
        }
        val cfg = LilyAiConfig(
            provider = LilyAiProvider.fromId(prefs.getString(KEY_PROVIDER, null)),
            persona = LilyPersona.fromId(prefs.getString(KEY_PERSONA, null)),
            apiKey = resolvedKey,
            cloudProjectId = AlilySecureKeyVault.readCloudProjectId(ctx),
            customBaseUrl = prefs.getString(KEY_BASE_URL, "") ?: "",
            customModel = replaceRetiredModel(prefs.getString(KEY_MODEL, "").orEmpty()),
            geminiDeepThinking = prefs.getBoolean(KEY_DEEP_THINKING, false),
            autoSpeakReplies = prefs.getBoolean(KEY_AUTO_SPEAK, true),
            voiceSpeechRate = prefs.getFloat(KEY_VOICE_RATE, 0.90f).coerceIn(0.72f, 1.15f),
            continuousVoiceMode = false,
            animateCharacter = prefs.getBoolean(KEY_ANIMATE, true),
            userNickname = prefs.getString(KEY_NICKNAME, "Bạn")?.ifBlank { "Bạn" } ?: "Bạn"
        )
        AlilyVoiceController.updateSpeechRate(cfg.voiceSpeechRate)
        val loadedMsgs = loadMessagesFromJson(prefs.getString(KEY_MESSAGES, null))
        val loadedMems = loadMemoriesFromJson(prefs.getString(KEY_MEMORIES, null))
        _state.value = LilyAiUiState(
            messages = loadedMsgs,
            memories = loadedMems,
            config = cfg,
            statusLine = "${cfg.persona.title} · ${cfg.provider.label}",
            isKeystoreEncrypted = AlilySecureKeyVault.isHardwareKeystoreActive()
        )
    }

    fun updateConfig(context: Context, next: LilyAiConfig) {
        val typedModel = replaceRetiredModel(next.customModel.trim())
        val normalizedModel = if (next.provider == LilyAiProvider.GEMINI && typedModel.isNotBlank()) {
            GeminiRestClient.normalizeModelId(typedModel)
        } else {
            typedModel
        }
        val clamped = next.copy(
            customModel = normalizedModel,
            voiceSpeechRate = next.voiceSpeechRate.coerceIn(0.72f, 1.15f),
            continuousVoiceMode = false
        )
        AlilyVoiceController.updateSpeechRate(clamped.voiceSpeechRate)
        val ctx = context.applicationContext
        val encryptedOk = AlilySecureKeyVault.saveApiKeyEncrypted(ctx, clamped.apiKey.trim())
        AlilySecureKeyVault.saveCloudProjectId(ctx, clamped.cloudProjectId)
        val editor = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_PROVIDER, clamped.provider.id)
            .putString(KEY_PERSONA, clamped.persona.id)
            .putString(KEY_BASE_URL, clamped.customBaseUrl.trim())
            .putString(KEY_MODEL, clamped.customModel)
            .putBoolean(KEY_DEEP_THINKING, clamped.geminiDeepThinking)
            .putBoolean(KEY_AUTO_SPEAK, clamped.autoSpeakReplies)
            .putFloat(KEY_VOICE_RATE, clamped.voiceSpeechRate)
            .putBoolean(KEY_CONTINUOUS_VOICE, clamped.continuousVoiceMode)
            .putBoolean(KEY_ANIMATE, clamped.animateCharacter)
            .putString(KEY_NICKNAME, clamped.userNickname.trim().ifBlank { "Bạn" })
        if (encryptedOk) {
            editor.remove(KEY_API_KEY)
        } else {
            editor.putString(KEY_API_KEY, clamped.apiKey.trim())
        }
        editor.apply()
        _state.update {
            it.copy(
                config = clamped,
                statusLine = "${clamped.persona.title} · ${clamped.provider.label}",
                isKeystoreEncrypted = encryptedOk
            )
        }
    }

    fun confirmPendingToolAction(context: Context, quickActions: QuickActionsController, approved: Boolean) {
        val pending = _state.value.pendingToolAction ?: return
        val ctx = context.applicationContext
        _state.update { it.copy(pendingToolAction = null) }
        if (!approved) {
            appendAssistantReply(ctx, "Đã hủy thực thi lệnh **${pending.title}** theo yêu cầu của bạn.", "An toàn hệ thống")
            return
        }
        val extId = findActiveExternalDisplayId(ctx)
        when (pending.toolId) {
            "work_mode", "cinema_mode" -> {
                if (extId == null) {
                    appendAssistantReply(ctx, "Chưa phát hiện màn hình rời HDMI/TV Smart View — hãy kết nối trước khi bật ${pending.title}.", "Alily DeX")
                    return
                }
                DexFreeformWindowManager.runMultiStepWorkflowAsync(ctx, extId, pending.toolId, quickActions) { _, msg ->
                    appendAssistantReply(ctx, msg, "Alily DeX Agent")
                }
            }
            "dex_snap" -> {
                if (extId == null) {
                    appendAssistantReply(ctx, "Chưa phát hiện màn hình rời DeX để sắp xếp cửa sổ.", "Alily DeX")
                    return
                }
                val mode = OneUi9SnapMode.entries.firstOrNull { it.id == pending.param } ?: OneUi9SnapMode.SNAP_LEFT_HALF
                DexFreeformWindowManager.snapTopTaskOnExternalAsync(ctx, extId, mode) { _, msg ->
                    appendAssistantReply(ctx, msg, "Alily DeX Agent")
                }
            }
            "dex_resolution" -> {
                if (extId == null) {
                    appendAssistantReply(ctx, "Chưa phát hiện màn hình rời DeX để đổi độ phân giải.", "Alily DeX")
                    return
                }
                val preset = DexResolutionPreset.fromId(pending.param)
                DexFreeformWindowManager.applyExternalResolutionAsync(ctx, extId, preset) { _, msg ->
                    appendAssistantReply(ctx, msg, "Alily DeX Agent")
                }
            }
            else -> appendAssistantReply(ctx, "Đã hoàn tất lệnh ${pending.title}.", "Alily DeX Agent")
        }
    }

    private fun findActiveExternalDisplayId(ctx: Context): Int? {
        val dm = runCatching { ctx.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager }.getOrNull() ?: return null
        val presIds = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .filter { it.displayId != Display.DEFAULT_DISPLAY && it.state == Display.STATE_ON }
            .map { it.displayId }
            .toSet()
        return dm.displays.firstOrNull { DisplayProfile.isRealExternalDisplay(it, presIds) }?.displayId
    }

    fun clearHistory(context: Context) {
        stopAnswering()
        val cfg = _state.value.config
        _state.update {
            it.copy(
                messages = emptyList(),
                isThinking = false,
                statusLine = "${cfg.persona.title} · Sẵn sàng"
            )
        }
        saveMessages(context.applicationContext, emptyList())
    }

    fun addManualMemory(context: Context, rawContent: String) {
        val clean = rawContent.trim()
        if (clean.length < 2) return
        val note = LilyMemoryNote(content = clean)
        val updated = (_state.value.memories + note).takeLast(30)
        _state.update { it.copy(memories = updated) }
        saveMemories(context.applicationContext, updated)
    }

    fun deleteMemory(context: Context, memoryId: String) {
        val updated = _state.value.memories.filterNot { it.id == memoryId }
        _state.update { it.copy(memories = updated) }
        saveMemories(context.applicationContext, updated)
    }

    fun regenerateLastReply(context: Context, quickActions: QuickActionsController) {
        val messages = _state.value.messages
        val index = messages.indexOfLast { it.isUser }
        if (index < 0) return
        // Bỏ câu trả lời cũ để không gửi lại nó như một phần của câu chuyện.
        _state.update { it.copy(messages = messages.take(index)) }
        sendUserMessage(context, quickActions, messages[index].text)
    }

    fun sendUserMessage(
        context: Context,
        quickActions: QuickActionsController,
        rawText: String,
        fromVoice: Boolean = false,
        voiceSessionId: String? = null
    ) {
        val text = rawText.trim()
        if (text.isBlank()) {
            if (fromVoice) AlilyVoiceController.onProcessingCompletedSilent()
            return
        }
        // Máy Samsung đôi khi trả kết quả nhận giọng hai lần cho cùng một phiên nghe.
        if (voiceSessionId != null && voiceSessionId == lastProcessedVoiceSessionId) return
        // Bấm gửi hai lần cùng một câu thì bỏ qua; câu hỏi mới thì thay câu đang trả lời dở.
        if (activeRequest.get()?.question == text) return
        stopAnswering()
        val request = ActiveRequest(text)
        activeRequest.set(request)
        if (voiceSessionId != null) lastProcessedVoiceSessionId = voiceSessionId

        val ctx = context.applicationContext
        init(ctx)
        if (!fromVoice) {
            AlilyVoiceController.markProcessingFromText()
        }

        val userMsg = LilyChatMessage(isUser = true, text = text)
        val updatedWithUser = (_state.value.messages + userMsg).takeLast(60)
        _state.update {
            it.copy(
                messages = updatedWithUser,
                isThinking = true,
                statusLine = "Lily đang suy nghĩ..."
            )
        }
        saveMessages(ctx, updatedWithUser)

        scope.launch {
            try {
                val localSkill = runCatching { tryExecuteLocalSkill(ctx, quickActions, text) }.getOrNull()
                val cfg = _state.value.config
                val hasCloudProvider = cfg.provider != LilyAiProvider.BUILT_IN_FREE &&
                    (!cfg.provider.requiresApiKey || cfg.apiKey.isNotBlank())
                when {
                    localSkill != null -> {
                        if (finish(request)) appendAssistantReply(ctx, localSkill.first, localSkill.second, forceSpeak = fromVoice)
                    }
                    hasCloudProvider -> streamReply(ctx, cfg, request, updatedWithUser, speak = fromVoice || cfg.autoSpeakReplies)
                    else -> {
                        val reply = answerWithBuiltInSmartAssistant(text, cfg, _state.value.memories)
                        if (finish(request)) appendAssistantReply(ctx, reply.first, reply.second, forceSpeak = fromVoice)
                    }
                }
            } catch (t: Throwable) {
                if (finish(request)) {
                    appendAssistantReply(ctx, describeFailure(ctx, _state.value.config, t), ERROR_TAG, forceSpeak = fromVoice)
                }
            }
        }
    }

    private fun finish(request: ActiveRequest): Boolean = activeRequest.compareAndSet(request, null)

    /** Dừng câu trả lời đang viết. Phần chữ đã hiện được giữ lại. */
    fun stopAnswering() {
        val request = activeRequest.getAndSet(null) ?: return
        request.call.cancel()
        AlilyVoiceController.cancelReplySpeech()
        _state.update {
            it.copy(isThinking = false, streamingMessageId = null, statusLine = "${it.config.persona.title} · Sẵn sàng")
        }
        appContext?.let { saveMessages(it, _state.value.messages) }
    }

    /** Mở sẵn kết nối tới máy chủ AI khi vào màn Lily, để câu hỏi đầu không phải chờ bắt tay TLS. */
    fun warmUp() {
        val cfg = _state.value.config
        if (cfg.provider == LilyAiProvider.BUILT_IN_FREE || cfg.apiKey.isBlank()) return
        scope.launch {
            runCatching {
                val url = URL(cfg.customBaseUrl.ifBlank { cfg.provider.defaultBaseUrl })
                val conn = URL(url.protocol, url.host, url.port, "/").openConnection() as HttpURLConnection
                conn.connectTimeout = 5_000
                conn.readTimeout = 5_000
                (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream)?.readAllText()
            }
        }
    }

    /** Hiện chữ và đọc từng câu ngay khi máy chủ gửi về. */
    private fun streamReply(
        ctx: Context,
        cfg: LilyAiConfig,
        request: ActiveRequest,
        history: List<LilyChatMessage>,
        speak: Boolean
    ) {
        val speech = if (speak) AlilyVoiceController.beginReplySpeech(ctx, request.replyId, cfg.voiceSpeechRate) else null
        val splitter = LilySentenceSplitter()
        val sentAtMs = System.currentTimeMillis()
        var lastShownAt = 0L

        fun show(text: String, tag: String?, finished: Boolean) {
            _state.update { cur ->
                if (activeRequest.get() !== request) return@update cur
                val message = LilyChatMessage(request.replyId, isUser = false, text = text, timestampMs = sentAtMs, skillTag = tag)
                val others = if (cur.messages.lastOrNull()?.id == request.replyId) cur.messages.dropLast(1) else cur.messages
                cur.copy(
                    messages = (others + message).takeLast(60),
                    isThinking = false,
                    streamingMessageId = if (finished) null else request.replyId,
                    statusLine = if (finished) "${cur.config.persona.title} · Sẵn sàng" else "Lily đang trả lời..."
                )
            }
        }

        val onText: (String) -> Unit = { full ->
            request.call.throwIfCancelled()
            if (speech != null) splitter.take(full, finished = false).forEach { AlilyVoiceController.speakReplyPart(speech, it) }
            val now = System.currentTimeMillis()
            if (now - lastShownAt >= STREAM_UI_INTERVAL_MS) {
                lastShownAt = now
                show(full, null, finished = false)
            }
        }

        val usableHistory = history.filter { it.skillTag != ERROR_TAG }
        val result = try {
            if (cfg.provider == LilyAiProvider.GEMINI) {
                GeminiRestClient.streamContent(
                    context = ctx,
                    apiKey = cfg.apiKey,
                    requestedModel = cfg.customModel.ifBlank { cfg.provider.defaultModel },
                    systemPrompt = buildSystemPrompt(cfg, _state.value.memories),
                    history = usableHistory,
                    deepThinking = cfg.geminiDeepThinking,
                    cloudProjectId = cfg.cloudProjectId,
                    oauthBearerToken = AlilySecureKeyVault.readOAuthBearerDecrypted(ctx),
                    call = request.call,
                    onText = onText
                )
            } else {
                streamOpenAiCompatible(cfg, usableHistory, request.call, onText)
            }
        } catch (t: Throwable) {
            speech?.let { AlilyVoiceController.endReplySpeech(it) }
            throw t
        }

        speech?.let { token ->
            splitter.take(result.text, finished = true).forEach { AlilyVoiceController.speakReplyPart(token, it) }
            AlilyVoiceController.endReplySpeech(token)
        } ?: AlilyVoiceController.onProcessingCompletedSilent()

        val note = when (result.finishReason.uppercase(Locale.ROOT)) {
            FINISH_INTERRUPTED -> "\n\n*(Mất kết nối giữa chừng. Bấm Thử lại để Lily trả lời lại.)*"
            "MAX_TOKENS", "LENGTH" -> "\n\n*(Câu trả lời còn dài. Nhắn “tiếp tục” để xem phần sau.)*"
            else -> ""
        }
        show(result.text + note, "${cfg.provider.label.substringBefore(" (")} · ${result.modelUsed}", finished = true)
        if (finish(request)) saveMessages(ctx, _state.value.messages)
    }

    private fun describeFailure(ctx: Context, cfg: LilyAiConfig, error: Throwable): String {
        val model = GeminiRestClient.normalizeModelId(cfg.customModel.ifBlank { cfg.provider.defaultModel })
        val detail = GeminiRestClient.formatFriendlyErrorVi(error, model, GeminiRestClient.getSigningCertSha1Hex(ctx))
        return "Lily chưa kết nối được tới **${cfg.provider.label}**.\n$detail\n\nVào ⚙️ rồi bấm **Kiểm tra kết nối** để xem khóa và mạng."
    }

    private fun appendAssistantReply(
        ctx: Context,
        replyText: String,
        skillTag: String?,
        forceSpeak: Boolean = false
    ) {
        val botMsg = LilyChatMessage(isUser = false, text = replyText, skillTag = skillTag)
        val next = _state.updateAndGet { cur ->
            cur.copy(
                messages = (cur.messages + botMsg).takeLast(60),
                isThinking = false,
                streamingMessageId = null,
                lastReplyNonce = cur.lastReplyNonce + 1L,
                statusLine = "${cur.config.persona.title} · Sẵn sàng"
            )
        }
        saveMessages(ctx, next.messages)
        // Chỉ AlilyVoiceController được đọc, để nhiều màn hình cùng mở không đọc lặp.
        if ((forceSpeak || next.config.autoSpeakReplies) && replyText.isNotBlank()) {
            AlilyVoiceController.speakReplyOnce(ctx, next.lastReplyNonce, replyText, botMsg.id, next.config.voiceSpeechRate)
        } else {
            AlilyVoiceController.onProcessingCompletedSilent()
        }
    }

    /** Làm sạch Markdown, emoji và ký hiệu kỹ thuật trước khi đọc giọng nói (phong cách 1141413675/lily). */
    fun stripMarkdownForVoice(raw: String): String {
        return raw
            .replace(Regex("```[\\s\\S]*?```"), " đoạn mã ")
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            .replace(Regex("https?://\\S+"), " đường dẫn ")
            .replace(Regex("[*_`#~>•|]+|[\\p{So}\\uFE0F\\u200D]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    // =========================================================================
    // KỸ NĂNG CỤC BỘ THÔNG MINH (ĐIỀU KHIỂN MÁY + BỘ NHỚ + TOÁN + BIỂN BÁO VN)
    // =========================================================================

    private fun tryExecuteLocalSkill(
        ctx: Context,
        quickActions: QuickActionsController,
        rawText: String
    ): Pair<String, String>? {
        val q = rawText.lowercase(Locale("vi", "VN")).trim()

        // 1. Lưu bộ nhớ cá nhân cục bộ (VD: "ghi nhớ tôi thích uống cà phê sữa đá", "nhớ giúp biển số xe 51G-12345")
        val memPrefixes = listOf("ghi nhớ", "nhớ giúp", "lưu ý giúp", "hãy nhớ", "remember that")
        val matchedMemPrefix = memPrefixes.firstOrNull { q.startsWith(it) || q.contains("$it ") }
        if (matchedMemPrefix != null && rawText.length > matchedMemPrefix.length + 3) {
            val idx = q.indexOf(matchedMemPrefix)
            val noteContent = rawText.substring((idx + matchedMemPrefix.length).coerceAtMost(rawText.length))
                .trim(':', ' ', ',', '.')
            if (noteContent.length >= 3) {
                val note = LilyMemoryNote(content = noteContent)
                val updatedMems = (_state.value.memories + note).takeLast(30)
                _state.update { it.copy(memories = updatedMems) }
                saveMemories(ctx, updatedMems)
                return "Mình đã lưu vào Bộ nhớ riêng trên máy: **\"$noteContent\"**. Mình sẽ nhớ thông tin này cho các lần trò chuyện sau!" to "Bộ nhớ Lily"
            }
        }

        // 2. Điều khiển Đèn pin
        if (q.contains("đèn pin") || q.contains("den pin") || q.contains("flashlight")) {
            val wantOn = q.contains("bật") || q.contains("mở") || q.contains("turn on")
            val wantOff = q.contains("tắt") || q.contains("đóng") || q.contains("turn off")
            val cur = QuickActionsController.lastKnownState.flashlightOn
            if ((wantOn && !cur) || (wantOff && cur) || (!wantOn && !wantOff)) {
                val nowOn = quickActions.toggleFlashlight()
                return (if (nowOn) "Đã bật đèn pin cho bạn rồi nhé!" else "Đã tắt đèn pin rồi nhé!") to "Điều khiển máy"
            }
            return (if (cur) "Đèn pin hiện đang bật sẵn rồi nhé!" else "Đèn pin hiện đang tắt rồi nhé!") to "Điều khiển máy"
        }

        // 3. Điều khiển Không làm phiền (DND)
        if (q.contains("không làm phiền") || q.contains("khong lam phien") || q.contains("dnd")) {
            val wantOff = q.contains("tắt") || q.contains("hủy") || q.contains("off")
            val target = !wantOff
            val ok = quickActions.setDndEnabled(target, promptPermissionIfNeeded = true, userInitiated = true)
            return if (ok) {
                (if (target) "Đã bật chế độ Không làm phiền để bạn tập trung!" else "Đã tắt chế độ Không làm phiền rồi nhé!") to "Điều khiển máy"
            } else {
                "Mình vừa mở trang cấp quyền Không làm phiền cho Pixdesk. Bạn bật lên 1 lần để Lily điều khiển tự động nhé!" to "Điều khiển máy"
            }
        }

        // 4. Điều khiển Âm lượng
        if (q.contains("âm lượng") || q.contains("am luong") || q.contains("volume") || q.contains("to lên") || q.contains("nhỏ lại")) {
            val step = when {
                q.contains("tăng") || q.contains("to") || q.contains("lớn") || q.contains("up") -> +2
                q.contains("giảm") || q.contains("nhỏ") || q.contains("bé") || q.contains("down") -> -2
                q.contains("tắt tiếng") || q.contains("im lặng") || q.contains("mute") -> -10
                else -> 0
            }
            if (step != 0) {
                quickActions.stepMediaVolume(step)
                val pct = (QuickActionsController.lastKnownState.mediaVolumeFraction * 100).toInt()
                return "Đã điều chỉnh âm lượng phương tiện về **$pct%** rồi nhé!" to "Âm lượng"
            }
        }

        // 5. Điều khiển Độ sáng màn hình
        if (q.contains("độ sáng") || q.contains("do sang") || q.contains("sáng lên") || q.contains("tối bớt") || q.contains("brightness")) {
            val delta = when {
                q.contains("tăng") || q.contains("sáng hơn") || q.contains("sáng lên") || q.contains("tối đa") -> +0.20f
                q.contains("giảm") || q.contains("tối") || q.contains("nhẹ") -> -0.20f
                else -> 0f
            }
            if (delta != 0f) {
                quickActions.stepSystemBrightness(delta)
                val pct = (QuickActionsController.lastKnownState.systemBrightnessFraction * 100).toInt()
                return "Đã chỉnh độ sáng màn hình về **$pct%** cho bạn!" to "Độ sáng"
            }
        }

        // 6. Bật / tắt Wi-Fi & Bluetooth
        if ((q.contains("bật wi") || q.contains("tắt wi") || q.contains("mở wi")) && (q.contains("wifi") || q.contains("wi-fi"))) {
            quickActions.toggleWifiDirect()
            return "Mình đã gửi lệnh chuyển trạng thái Wi-Fi cho bạn!" to "Kết nối"
        }
        if ((q.contains("bật blue") || q.contains("tắt blue") || q.contains("mở blue")) && q.contains("bluetooth")) {
            quickActions.toggleBluetoothDirect()
            return "Mình đã gửi lệnh chuyển trạng thái Bluetooth cho bạn!" to "Kết nối"
        }

        // 7. Hỏi Giờ / Ngày / Pin thiết bị
        if (q.contains("mấy giờ") || q.contains("may gio") || q.contains("hôm nay ngày") || q.contains("hom nay ngay")) {
            val now = Date()
            val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
            val dateStr = SimpleDateFormat("EEEE, dd/MM/yyyy", Locale("vi", "VN")).format(now)
            val st = quickActions.readState()
            return "Bây giờ là **$timeStr**, $dateStr.\nPin máy hiện còn **${st.batteryPercent}%** (${if (st.isCharging) "đang sạc" else "%.1f°C".format(st.batteryTempC)})." to "Thời gian & Pin"
        }
        if (q.contains("pin còn") || q.contains("bao nhiêu phần trăm pin") || q.contains("kiểm tra pin")) {
            val st = quickActions.readState()
            val status = if (st.isCharging) "đang sạc" else "đang dùng pin"
            return "Pin Galaxy Z Flip 5 hiện còn **${st.batteryPercent}%** ($status), nhiệt độ pin **${"%.1f".format(st.batteryTempC)}°C**." to "Trạng thái máy"
        }

        // 8. Tra cứu nhanh 46 biển báo giao thông đường bộ Việt Nam (QCVN 41:2019)
        if (q.contains("biển báo") || q.contains("bien bao") || q.contains("biển ") || Regex("\\b[pwris]\\.\\d{3}").containsMatchIn(q)) {
            val matchedSign = VIETNAM_QCVN_ROAD_SIGNS.firstOrNull { sign ->
                q.contains(sign.code.lowercase()) ||
                    (sign.name.length >= 6 && q.contains(sign.name.lowercase())) ||
                    (q.contains("cấm dừng") && sign.code == "P.130") ||
                    (q.contains("cấm đỗ") && !q.contains("cấm dừng") && sign.code == "P.131a") ||
                    (q.contains("quay đầu") && sign.code == "P.124a") ||
                    (q.contains("ngược chiều") && sign.code == "P.102") ||
                    (q.contains("vòng xuyến") && sign.code == "R.303") ||
                    (q.contains("trường học") && sign.code == "W.225") ||
                    (q.contains("cao tốc") && sign.code == "I.437")
            }
            if (matchedSign != null) {
                return "**Biển ${matchedSign.code} — ${matchedSign.name}** (${matchedSign.group.label}):\n${matchedSign.detailRule}" to "Luật QCVN 41:2019"
            }
        }

        // 9. Máy tính nhanh cho phép tính cơ bản (VD: "125 * 48", "tính 500000 / 12")
        val mathCandidate = q
            .replace("tính", "")
            .replace("bằng bao nhiêu", "")
            .replace("x", "*")
            .replace(":", "/")
            .replace("=", "")
            .trim()
        val mathMatch = Regex("^(-?\\d+(?:\\.\\d+)?)\\s*([+\\-*/])\\s*(-?\\d+(?:\\.\\d+)?)$").find(mathCandidate)
        if (mathMatch != null) {
            val a = mathMatch.groupValues[1].toDoubleOrNull()
            val op = mathMatch.groupValues[2]
            val b = mathMatch.groupValues[3].toDoubleOrNull()
            if (a != null && b != null) {
                val res = when (op) {
                    "+" -> a + b
                    "-" -> a - b
                    "*" -> a * b
                    "/" -> if (b != 0.0) a / b else Double.NaN
                    else -> Double.NaN
                }
                if (res.isFinite()) {
                    val fmt = if (res % 1.0 == 0.0) res.toLong().toString() else "%.4f".format(res).trimEnd('0').trimEnd('.')
                    return "Kết quả: **$a $op $b = $fmt**." to "Máy tính nhanh"
                }
            }
        }

        // 10. (V1.1.1) ĐỌC THÔNG BÁO / TIN NHẮN MỚI RẢNH TAY (CỰC HỮU ÍCH CHO FULL COVER OS & LÁI XE!)
        if (q.contains("đọc thông báo") || q.contains("doc thong bao") || q.contains("tin nhắn mới") || q.contains("tin nhan moi")) {
            val list = PixdeskNotificationListenerService.notifications.value.take(5)
            if (list.isEmpty()) {
                return "Hiện chưa có thông báo hay tin nhắn mới nào đang chờ đọc." to "Thông báo"
            }
            val summary = buildString {
                append("Bạn có **${list.size} thông báo gần nhất**:\n")
                list.forEachIndexed { i, n ->
                    append("${i + 1}. **${n.appName}** — ${n.title}: ${n.text.take(90)}\n")
                }
            }.trim()
            return summary to "Đọc thông báo"
        }

        // 11. (V1.1.1) GIÁM SÁT NHIỆT ĐỘ & RAM SNAPDRAGON 8 GEN 2
        if (q.contains("nhiệt độ") || q.contains("nhiet do") || q.contains("ram còn") || q.contains("kiểm tra ram")) {
            SnapdragonThermalRamGovernor.refreshNow()
            val th = SnapdragonThermalRamGovernor.state.value
            val st = quickActions.readState()
            return "Trạng thái **Snapdragon 8 Gen 2**:\n• Chế độ hiệu năng: **${th.tier.label}** (Blur One UI 9: ${th.blurRadiusPx}px)\n• RAM trống: **${"%.2f".format(th.availRamMb / 1024f)} GB / ${"%.1f".format(th.totalRamMb / 1024f)} GB**\n• Pin: **${st.batteryPercent}%** (${"%.1f".format(st.batteryTempC)}°C)" to "Snapdragon 8 Gen 2"
        }

        // 12. (V1.1.1) TÁC VỤ AGENT ĐIỀU KHIỂN SAMSUNG DeX QUA ADB (CÓ CỔNG XÁC NHẬN AN TOÀN!)
        if (q.contains("chế độ làm việc") || q.contains("che do lam viec") || q.contains("work mode")) {
            _state.update {
                it.copy(
                    pendingToolAction = AlilyPendingToolAction(
                        toolId = "work_mode",
                        title = "Chế độ làm việc DeX (Đa bước)",
                        detail = "Mở Chrome (nửa trái 50%) + Ghi chú (nửa phải 50%) trên màn hình rời DeX & bật Không làm phiền.",
                        adbPreview = "am start --display <EXT> --windowingMode 5 + am task resize 50/50"
                    )
                )
            }
            return "Mình đã chuẩn bị **Chế độ làm việc DeX**. Bạn bấm **Cho phép** ở thẻ xác nhận bên dưới để thực thi nhé!" to "Xác nhận an toàn"
        }
        if (q.contains("chế độ xem phim") || q.contains("che do xem phim") || q.contains("cinema mode")) {
            _state.update {
                it.copy(
                    pendingToolAction = AlilyPendingToolAction(
                        toolId = "cinema_mode",
                        title = "Chế độ Xem phim DeX",
                        detail = "Mở YouTube toàn màn hình trên DeX & bật Không làm phiền.",
                        adbPreview = "am start --display <EXT> --windowingMode 1 com.google.android.youtube"
                    )
                )
            }
            return "Mình đã chuẩn bị **Chế độ Xem phim DeX**. Bấm **Cho phép** ở thẻ xác nhận để chạy ngay nhé!" to "Xác nhận an toàn"
        }
        if ((q.contains("chia đôi") || q.contains("chia doi") || q.contains("nửa trái") || q.contains("nửa phải")) &&
            (q.contains("màn") || q.contains("man") || q.contains("cửa sổ") || q.contains("cua so") || q.contains("dex"))
        ) {
            val isRight = q.contains("phải") || q.contains("phai")
            val snap = if (isRight) OneUi9SnapMode.SNAP_RIGHT_HALF else OneUi9SnapMode.SNAP_LEFT_HALF
            _state.update {
                it.copy(
                    pendingToolAction = AlilyPendingToolAction(
                        toolId = "dex_snap",
                        title = "Chia cửa sổ DeX (${snap.label})",
                        detail = "Sắp xếp ứng dụng đang nổi trên màn hình rời DeX sang ${snap.label} (chừa Taskbar).",
                        adbPreview = "am task resize <TASK_ID> ${snap.id}",
                        param = snap.id
                    )
                )
            }
            return "Mình đã sẵn sàng chia cửa sổ sang **${snap.label}**. Bấm **Cho phép** ở thẻ xác nhận bên dưới nhé!" to "Xác nhận an toàn"
        }
        if ((q.contains("độ phân giải") || q.contains("do phan giai") || q.contains("dex")) &&
            (q.contains("2k") || q.contains("1440") || q.contains("1080") || q.contains("full hd"))
        ) {
            val preset = if (q.contains("2k") || q.contains("1440")) DexResolutionPreset.QHD_2K else DexResolutionPreset.FHD_1080P
            _state.update {
                it.copy(
                    pendingToolAction = AlilyPendingToolAction(
                        toolId = "dex_resolution",
                        title = "Đổi độ phân giải DeX (${preset.label})",
                        detail = "Cấu hình màn hình rời HDMI/TV sang ${preset.width}×${preset.height} @ ${preset.dpi}dpi.",
                        adbPreview = "wm size ${preset.width}x${preset.height} -d <EXT>; wm density ${preset.dpi} -d <EXT>",
                        param = preset.id
                    )
                )
            }
            return "Bấm **Cho phép** ở thẻ xác nhận để chuyển màn hình rời DeX sang **${preset.label}** nhé!" to "Xác nhận an toàn"
        }
        if ((q.contains("tự ẩn taskbar") || q.contains("tu an taskbar") || q.contains("ẩn thanh tác vụ"))) {
            val repo = AppRepository(ctx)
            val cur = AppRepository.settingsFlow.value
            val wantOff = q.contains("tắt") || q.contains("hiện lại")
            val nextVal = !wantOff
            repo.savePixdeskSettings(cur.copy(autoHideDexTaskbar = nextVal))
            return (if (nextVal) "Đã **BẬT** tự động ẩn thanh Taskbar One UI 9 DeX!" else "Đã **TẮT** tự động ẩn — Taskbar DeX sẽ luôn hiển thị cố định!") to "Alily DeX"
        }

        return null
    }

    // =========================================================================
    // KẾT NỐI ĐA MÔ HÌNH AI (GOOGLE GEMINI · OPENAI · GROQ · DEEPSEEK · XIAOZHI)
    // =========================================================================

    private const val THOROUGH_STYLE =
        " Mở đầu bằng một câu ngắn trả lời thẳng vào ý chính, vì câu này được đọc thành tiếng ngay. " +
            "Sau đó giải thích đầy đủ trong khoảng 200 đến 500 từ: lý do, chi tiết quan trọng, ví dụ cụ thể, các bước làm và lưu ý, " +
            "chia thành đoạn ngắn hoặc danh sách. Viết câu gọn, dễ nghe khi đọc to; không dùng bảng, không dùng biểu tượng cảm xúc. " +
            "Với lời chào hoặc câu hỏi rất đơn giản thì trả lời tự nhiên, vừa đủ. Nếu không chắc thì nói rõ là không chắc."
    private const val BRIEF_STYLE =
        " Trả lời tối đa ba câu, không dùng danh sách hay bảng. Nếu không chắc thì nói rõ là không chắc."

    /** Các mô hình nhà cung cấp đã ngừng; đổi sang mặc định mới để người dùng cũ không bị lỗi. */
    private val RETIRED_MODELS = setOf(
        "llama-3.3-70b-versatile", "gpt-4o-mini", "gpt-4o", "deepseek-chat", "deepseek-reasoner"
    )

    private fun replaceRetiredModel(model: String): String = if (model in RETIRED_MODELS) "" else model

    private fun buildSystemPrompt(cfg: LilyAiConfig, memories: List<LilyMemoryNote>): String {
        val sb = StringBuilder(cfg.persona.systemPrompt)
        sb.append(if (cfg.persona.thorough) THOROUGH_STYLE else BRIEF_STYLE)
        sb.append(" Bây giờ là ")
            .append(SimpleDateFormat("HH:mm EEEE dd/MM/yyyy", Locale("vi", "VN")).format(Date()))
            .append(".")
        sb.append(" Người dùng tên là ").append(cfg.userNickname).append(".")
        if (memories.isNotEmpty()) {
            sb.append(" Thông tin cá nhân cần ghi nhớ về người dùng: ")
            memories.takeLast(8).forEach { sb.append("- ").append(it.content).append("; ") }
        }
        return sb.toString()
    }

    private fun streamOpenAiCompatible(
        cfg: LilyAiConfig,
        history: List<LilyChatMessage>,
        call: LilyCall,
        onText: (String) -> Unit
    ): GeminiReplyResult {
        val base = cfg.customBaseUrl.ifBlank { cfg.provider.defaultBaseUrl }.trimEnd('/')
        val url = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
        val model = cfg.customModel.ifBlank { cfg.provider.defaultModel }
        val messages = JSONArray().put(
            JSONObject().put("role", "system").put("content", buildSystemPrompt(cfg, _state.value.memories))
        )
        history.takeLast(12).dropWhile { !it.isUser }.forEach { m ->
            messages.put(JSONObject().put("role", if (m.isUser) "user" else "assistant").put("content", m.text))
        }
        val basic = JSONObject().put("model", model).put("messages", messages).put("stream", true)
        val tuned = JSONObject(basic.toString())
        // Tắt hoặc giảm suy luận để chữ đầu tiên tới nhanh; mỗi nhà cung cấp đặt tên tham số một kiểu.
        when {
            cfg.provider == LilyAiProvider.GROQ ->
                tuned.put("max_completion_tokens", MAX_REPLY_TOKENS).put("reasoning_effort", "low")
            cfg.provider == LilyAiProvider.DEEPSEEK ->
                tuned.put("max_tokens", MAX_REPLY_TOKENS).put("thinking", JSONObject().put("type", "disabled"))
            "api.openai.com" in base ->
                tuned.put("max_completion_tokens", MAX_REPLY_TOKENS).put("reasoning_effort", "none")
            else -> tuned.put("max_tokens", MAX_REPLY_TOKENS)
        }
        return try {
            streamChatCompletion(url, tuned.toString(), cfg.apiKey, model, call, onText)
        } catch (e: GeminiApiHttpException) {
            if (e.httpCode != 400 && e.httpCode != 422) throw e
            // Mô hình người dùng tự nhập có thể không nhận các tham số trên.
            streamChatCompletion(url, basic.toString(), cfg.apiKey, model, call, onText)
        }
    }

    private fun streamChatCompletion(
        url: String,
        body: String,
        apiKey: String,
        model: String,
        call: LilyCall,
        onText: (String) -> Unit
    ): GeminiReplyResult {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 12_000
            readTimeout = 30_000
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "text/event-stream, application/json")
            setRequestProperty("User-Agent", "Pixdesk-LilyAI")
            if (apiKey.isNotBlank()) setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
        }
        call.attach(conn)
        val acc = OpenAiStreamAccumulator()
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val text = conn.errorStream?.readAllText().orEmpty()
                val message = runCatching { JSONObject(text).optJSONObject("error")?.optString("message") }.getOrNull()
                throw GeminiApiHttpException(code, message?.takeIf { it.isNotBlank() } ?: text.take(180).ifBlank { "HTTP $code" })
            }
            if (conn.contentType.orEmpty().contains("event-stream")) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    readServerSentEvents(reader) { data ->
                        call.throwIfCancelled()
                        if (acc.accept(data)) onText(acc.fullText)
                    }
                }
            } else if (acc.accept(conn.inputStream.readAllText())) {
                onText(acc.fullText)
            }
        } catch (t: Throwable) {
            conn.disconnect()
            call.throwIfCancelled()
            if (acc.fullText.isBlank()) throw t
            return GeminiReplyResult(acc.fullText.trim(), model, FINISH_INTERRUPTED)
        }
        if (acc.fullText.isBlank()) error("Máy chủ AI chưa trả lời. Bạn thử gửi lại câu hỏi nhé!")
        return GeminiReplyResult(acc.fullText.trim(), model, acc.finishReason.ifBlank { "stop" })
    }

    // =========================================================================
    // CHẾ ĐỘ MIỄN PHÍ TÍCH HỢP (KHÔNG CẦN API KEY — HỎI ĐÁP + WIKIPEDIA VN!)
    // =========================================================================

    private fun answerWithBuiltInSmartAssistant(
        rawQuery: String,
        cfg: LilyAiConfig,
        memories: List<LilyMemoryNote>
    ): Pair<String, String> {
        val q = rawQuery.lowercase(Locale("vi", "VN")).trim()

        // Chào hỏi / giới thiệu / cảm ơn / trò chuyện tự nhiên kiểu Lily AI Box
        if (q in listOf("hi", "hello", "chào", "xin chào", "chào lily", "hey lily", "lily ơi", "alô", "alo")) {
            return "Chào ${cfg.userNickname}! Lily đang lắng nghe đây. Bạn muốn mình bật đèn pin, chỉnh âm lượng/độ sáng, tra biển báo giao thông, hay hỏi đáp kiến thức gì nào?" to "Lily AI Box"
        }
        if (q.contains("bạn là ai") || q.contains("tên gì") || q.contains("giới thiệu")) {
            return "Mình là **Lily AI Box** — trợ lý đồng hành tích hợp ngay trong Pixdesk! Mình nhớ thói quen của bạn cục bộ trên máy, hỗ trợ gọi thoại rảnh tay, điều khiển nhanh điện thoại và có thể kết nối thẳng Google Gemini / ChatGPT / Groq trong mục ⚙️." to "Lily AI Box"
        }
        if (q.contains("cảm ơn") || q.contains("thank")) {
            return "Không có chi đâu ${cfg.userNickname}! Cần gì cứ gọi Lily nhé!" to "Lily AI Box"
        }
        if (q.contains("kể chuyện cười") || q.contains("truyện cười") || q.contains("vui vẻ")) {
            val jokes = listOf(
                "Khách hỏi chủ quán: 'Quán mình có Wi-Fi không?' — Chủ quán đáp: 'Có, nhưng bạn phải mua cà phê mới có mật khẩu!' — Khách mua xong hỏi mật khẩu, chủ quán cười: 'Mật khẩu là: muacaphediroichobiet'!",
                "Hai người bạn đi xe máy: 'Này, bánh sau xe ông không quay kìa!' — Ông kia phanh kít lại nhảy xuống xem rồi mắng: 'Đứng yên thế này thì quay sao được!'",
                "Tại sao lập trình viên thích chế độ tối (Dark Mode)? Vì ánh sáng thu hút… bọ (bugs)!"
            )
            return jokes.random() to "Giải trí"
        }
        if (q.contains("bộ nhớ") || q.contains("nhớ gì về tôi") || q.contains("đã nhớ")) {
            return if (memories.isEmpty()) {
                "Hiện tại Bộ nhớ Lily chưa có ghi chú nào. Bạn hãy thử nhắn: *\"Ghi nhớ tôi thích nghe nhạc Bolero\"* nhé!"
            } else {
                "Những điều Lily đang ghi nhớ về ${cfg.userNickname}:\n" +
                    memories.takeLast(6).joinToString("\n") { "• ${it.content}" }
            } to "Bộ nhớ Lily"
        }

        // Tra cứu tri thức trực tuyến miễn phí qua Wikipedia Tiếng Việt (100% không cần API key!)
        val wikiAnswer = queryVietnameseWikipediaSummary(rawQuery)
        if (!wikiAnswer.isNullOrBlank()) {
            return wikiAnswer to "Tra cứu Lily"
        }

        return "Phần này Lily chưa trả lời được, vì chưa có khóa AI nên Lily chỉ điều khiển máy và tra Wikipedia.\n\n" +
            "Để Lily trò chuyện và giải thích đầy đủ, bạn làm một lần thôi:\n" +
            "1. Bấm ⚙️ ở góc trên, chọn **Google Gemini**.\n" +
            "2. Bấm **Mở Google AI Studio**, đăng nhập rồi tạo khóa miễn phí.\n" +
            "3. Dán khóa vào ô và bấm **Lưu**." to "Lily Miễn phí"
    }

    private fun queryVietnameseWikipediaSummary(rawQuery: String): String? {
        val cleaned = rawQuery
            .replace(Regex("(?i)(là gì|là ai|ở đâu|cho tôi biết về|giải thích về|hãy nói về|hỏi về|tìm hiểu về|thông tin về|\\?)"), "")
            .trim()
        if (cleaned.length < 2) return null

        // Tìm và lấy phần mở đầu của bài trong một lần gọi, thay vì hai lần nối tiếp.
        fun query(extractParams: String): Pair<String, String>? = runCatching {
            val url = "https://vi.wikipedia.org/w/api.php?action=query&format=json&generator=search&gsrlimit=1&gsrsearch=" +
                URLEncoder.encode(cleaned, "UTF-8") + "&prop=extracts&explaintext=1&exlimit=1&redirects=1" + extractParams
            val pages = httpGet(url)?.let { JSONObject(it).optJSONObject("query")?.optJSONObject("pages") } ?: return@runCatching null
            val page = pages.optJSONObject(pages.keys().next()) ?: return@runCatching null
            page.optString("title") to page.optString("extract").trim()
        }.getOrNull()

        val intro = query("&exintro=1") ?: return null
        val best = if (intro.second.length >= SHORT_ARTICLE_CHARS) intro else query("&exchars=1200") ?: intro
        val text = trimToSentence(best.second.replace(Regex("\\n{2,}"), "\n\n"), MAX_ARTICLE_CHARS)
        return if (text.length >= 24) "**${best.first}**\n$text\n\n*(Theo Wikipedia tiếng Việt)*" else null
    }

    private const val SHORT_ARTICLE_CHARS = 350
    private const val MAX_ARTICLE_CHARS = 1_800

    /** Cắt ở cuối câu gần nhất để không đứt giữa chừng. */
    internal fun trimToSentence(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        val head = text.take(maxChars)
        val end = maxOf(head.lastIndexOf(". "), head.lastIndexOf('\n'), head.lastIndexOf(".\n"))
        return if (end > maxChars / 3) head.take(end + 1).trim() else "${head.trim()}…"
    }

    private fun httpGet(urlStr: String): String? {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 6000
            readTimeout = 8000
            setRequestProperty("User-Agent", "Pixdesk-LilyAI (Android)")
        }
        return try {
            if (conn.responseCode != 200) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    // =========================================================================
    // LƯU TRỮ CỤC BỘ JSON (LOCAL-FIRST — KHÔNG MẤT DỮ LIỆU KHI ĐÓNG APP)
    // =========================================================================

    private fun saveMessages(ctx: Context, list: List<LilyChatMessage>) {
        val arr = JSONArray()
        list.takeLast(50).forEach { m ->
            arr.put(
                JSONObject().apply {
                    put("id", m.id)
                    put("isUser", m.isUser)
                    put("text", m.text)
                    put("ts", m.timestampMs)
                    if (m.skillTag != null) put("tag", m.skillTag)
                }
            )
        }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_MESSAGES, arr.toString()).apply()
    }

    private fun loadMessagesFromJson(raw: String?): List<LilyChatMessage> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        LilyChatMessage(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            isUser = o.optBoolean("isUser", false),
                            text = o.optString("text", ""),
                            timestampMs = o.optLong("ts", System.currentTimeMillis()),
                            skillTag = o.optString("tag", "").takeIf { it.isNotBlank() }
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveMemories(ctx: Context, list: List<LilyMemoryNote>) {
        val arr = JSONArray()
        list.takeLast(30).forEach { m ->
            arr.put(
                JSONObject().apply {
                    put("id", m.id)
                    put("content", m.content)
                    put("ts", m.createdAtMs)
                }
            )
        }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_MEMORIES, arr.toString()).apply()
    }

    private fun loadMemoriesFromJson(raw: String?): List<LilyMemoryNote> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val content = o.optString("content", "").trim()
                    if (content.isNotBlank()) {
                        add(
                            LilyMemoryNote(
                                id = o.optString("id", UUID.randomUUID().toString()),
                                content = content,
                                createdAtMs = o.optLong("ts", System.currentTimeMillis())
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }
}
