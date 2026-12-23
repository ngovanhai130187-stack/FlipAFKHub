package com.flipafk.hub.ui.ai

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.flipafk.hub.ai.AlilyPendingToolAction
import com.flipafk.hub.ai.AlilySecureKeyVault
import com.flipafk.hub.ai.GeminiRestClient
import com.flipafk.hub.ai.LilyAiBoxEngine
import com.flipafk.hub.ai.LilyAiConfig
import com.flipafk.hub.ai.LilyAiProvider
import com.flipafk.hub.ai.LilyChatMessage
import com.flipafk.hub.ai.LilyMemoryNote
import com.flipafk.hub.ai.LilyPersona
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.perf.SnapdragonThermalRamGovernor
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

private enum class LilyOrbMood { IDLE, LISTENING, THINKING, SPEAKING }
private enum class LilyScreenMode { CHAT, LIVE_VOICE, SETTINGS }

private data class LilyStarterPrompt(
    val icon: ImageVector,
    val accent: Color,
    val title: String,
    val subtitle: String,
    val prompt: String,
    val opensLiveVoice: Boolean = false
)

/**
 * Giao diện Trợ lý **Lily AI Pro** (Obsidian Aurora Glass):
 * - Thiết kế chuẩn trợ lý AI cao cấp (Gemini Live · Claude · One UI 9 Glassmorphism), mượt 120Hz trên cả Màn trong & Màn ngoài Flex Window.
 * - Gồm 3 không gian chuyên biệt:
 *   1. **Trò chuyện Lily Chat**: Màn chào mừng Hero + lưới tính năng Bento + bong bóng Markdown định dạng chuẩn (in đậm, mã lệnh, nút Nghe/Dừng, Sao chép, Tạo lại).
 *   2. **Lily Live (Gọi thoại 2 chiều)**: Quả cầu Aurora 3 lớp phản hồi trực tiếp theo biên độ giọng nói (RMS), phụ đề trực tiếp & chế độ Hội thoại liên tục rảnh tay.
 *   3. **Studio Cài đặt & Bộ nhớ cục bộ**: Chọn mô hình AI (Miễn phí / Gemini 2.5 / OpenAI / Groq / DeepSeek / Xiaozhi), tốc độ giọng đọc & quản lý Bộ nhớ cá nhân trên máy.
 */
@Composable
fun LilyAiBoxScreen(
    quickActions: QuickActionsController,
    isCompactCover: Boolean = false,
    startInLiveVoice: Boolean = false,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    LaunchedEffect(context) { LilyAiBoxEngine.init(context) }

    val uiState by LilyAiBoxEngine.state.collectAsState()
    val cfg = uiState.config

    var inputText by remember { mutableStateOf("") }
    var screenMode by remember(startInLiveVoice) {
        mutableStateOf(if (startInLiveVoice) LilyScreenMode.LIVE_VOICE else LilyScreenMode.CHAT)
    }
    var isListening by remember { mutableStateOf(false) }
    var isSpeaking by remember { mutableStateOf(false) }
    var speakingMessageId by remember { mutableStateOf<String?>(null) }
    var voiceRmsLevel by remember { mutableFloatStateOf(0f) }
    var liveVoiceCaption by remember { mutableStateOf("Chạm vòng tròn Lily để bắt đầu trò chuyện") }
    var lastSpokenNonce by remember { mutableLongStateOf(uiState.lastReplyNonce) }
    var pendingAutoListenAfterSpeech by remember { mutableStateOf(false) }

    var ttsEngine by remember { mutableStateOf<TextToSpeech?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    var speechRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }

    val latestScreenMode by rememberUpdatedState(screenMode)
    val latestContinuousVoice by rememberUpdatedState(cfg.continuousVoiceMode)

    fun stopSpeaking() {
        runCatching { ttsEngine?.stop() }
        isSpeaking = false
        speakingMessageId = null
        pendingAutoListenAfterSpeech = false
    }

    val speakText: (String, String?) -> Unit = remember(ttsEngine, ttsReady, cfg.voiceSpeechRate) {
        { text, msgId ->
            val clean = LilyAiBoxEngine.stripMarkdownForVoice(text)
            val engine = ttsEngine
            if (clean.isNotBlank() && engine != null && ttsReady) {
                runCatching {
                    engine.stop()
                    engine.setSpeechRate(cfg.voiceSpeechRate.coerceIn(0.72f, 1.15f))
                    speakingMessageId = msgId
                    engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "lily_ai_${System.currentTimeMillis()}")
                }
            }
        }
    }

    // Đồng bộ tốc độ giọng đọc ngay lập tức khi người dùng đổi trong Cài đặt
    LaunchedEffect(ttsEngine, ttsReady, cfg.voiceSpeechRate) {
        if (ttsReady) {
            runCatching { ttsEngine?.setSpeechRate(cfg.voiceSpeechRate.coerceIn(0.72f, 1.15f)) }
        }
    }

    fun startVoiceListeningInternal() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            Toast.makeText(context, "Máy chưa bật dịch vụ Nhận dạng giọng nói Google", Toast.LENGTH_SHORT).show()
            return
        }
        stopSpeaking()
        runCatching { speechRecognizer?.destroy() }
        val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull() ?: return
        speechRecognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                mainHandler.post {
                    isListening = true
                    voiceRmsLevel = 0.15f
                    liveVoiceCaption = "Lily đang lắng nghe..."
                }
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {
                val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                mainHandler.post { voiceRmsLevel = norm }
            }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                mainHandler.post {
                    isListening = false
                    voiceRmsLevel = 0f
                    liveVoiceCaption = "Đang hiểu câu nói của bạn..."
                }
            }
            override fun onError(error: Int) {
                mainHandler.post {
                    isListening = false
                    voiceRmsLevel = 0f
                    liveVoiceCaption = "Chưa nghe rõ — chạm vào Lily để nói lại"
                }
            }
            override fun onResults(results: Bundle?) {
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                mainHandler.post {
                    isListening = false
                    voiceRmsLevel = 0f
                    if (spoken.isNotBlank()) {
                        liveVoiceCaption = "\"$spoken\""
                        pendingAutoListenAfterSpeech = latestScreenMode == LilyScreenMode.LIVE_VOICE && latestContinuousVoice
                        LilyAiBoxEngine.sendUserMessage(context, quickActions, spoken)
                    } else {
                        liveVoiceCaption = "Chạm vòng tròn Lily để tiếp tục"
                    }
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                if (partial.isNotBlank()) {
                    mainHandler.post { liveVoiceCaption = partial }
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
            isListening = false
            voiceRmsLevel = 0f
            Toast.makeText(context, "Không thể mở Micro lúc này", Toast.LENGTH_SHORT).show()
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startVoiceListeningInternal()
        } else {
            Toast.makeText(context, "Cấp quyền Micro để gọi thoại trực tiếp cùng Lily AI", Toast.LENGTH_SHORT).show()
        }
    }

    fun toggleVoiceInput() {
        if (isListening) {
            runCatching { speechRecognizer?.stopListening() }
            isListening = false
            voiceRmsLevel = 0f
            return
        }
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            startVoiceListeningInternal()
        } else {
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    DisposableEffect(context) {
        var localTts: TextToSpeech? = null
        localTts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val eng = localTts
                if (eng != null) {
                    val res = runCatching { eng.setLanguage(Locale("vi", "VN")) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
                    if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                        runCatching { eng.setLanguage(Locale.getDefault()) }
                    }
                    runCatching {
                        eng.setSpeechRate(cfg.voiceSpeechRate.coerceIn(0.72f, 1.15f))
                        eng.setPitch(1.02f)
                        eng.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                mainHandler.post { isSpeaking = true }
                            }
                            override fun onDone(utteranceId: String?) {
                                mainHandler.post {
                                    isSpeaking = false
                                    speakingMessageId = null
                                    if (pendingAutoListenAfterSpeech && latestScreenMode == LilyScreenMode.LIVE_VOICE && latestContinuousVoice) {
                                        pendingAutoListenAfterSpeech = false
                                        mainHandler.postDelayed({
                                            if (latestScreenMode == LilyScreenMode.LIVE_VOICE && !isListening && !isSpeaking) {
                                                toggleVoiceInput()
                                            }
                                        }, 380L)
                                    }
                                }
                            }
                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                mainHandler.post {
                                    isSpeaking = false
                                    speakingMessageId = null
                                    pendingAutoListenAfterSpeech = false
                                }
                            }
                        })
                    }
                    mainHandler.post {
                        ttsEngine = eng
                        ttsReady = true
                    }
                }
            }
        }
        onDispose {
            runCatching {
                localTts?.stop()
                localTts?.shutdown()
            }
            runCatching { speechRecognizer?.destroy() }
            ttsEngine = null
            ttsReady = false
            speechRecognizer = null
            isSpeaking = false
            isListening = false
        }
    }

    // Tự đọc câu trả lời mới khi bật Tự đọc hoặc đang ở chế độ Lily Live
    LaunchedEffect(uiState.lastReplyNonce, cfg.autoSpeakReplies, screenMode, ttsReady) {
        if (uiState.lastReplyNonce > lastSpokenNonce) {
            lastSpokenNonce = uiState.lastReplyNonce
            val lastBot = uiState.messages.lastOrNull { !it.isUser }
            if ((cfg.autoSpeakReplies || screenMode == LilyScreenMode.LIVE_VOICE) && ttsReady && uiState.latestAssistantSpeechText.isNotBlank()) {
                speakText(uiState.latestAssistantSpeechText, lastBot?.id)
            }
        }
    }

    val orbMood = when {
        isListening -> LilyOrbMood.LISTENING
        uiState.isThinking -> LilyOrbMood.THINKING
        isSpeaking -> LilyOrbMood.SPEAKING
        else -> LilyOrbMood.IDLE
    }

    val listState = rememberLazyListState()
    LaunchedEffect(uiState.messages.size, uiState.isThinking) {
        if (uiState.messages.isNotEmpty() && screenMode == LilyScreenMode.CHAT) {
            runCatching { listState.animateScrollToItem(uiState.messages.lastIndex) }
        }
    }

    fun copyToClipboard(text: String) {
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Lily AI", text.replace("**", "")))
            Toast.makeText(context, "Đã sao chép nội dung", Toast.LENGTH_SHORT).show()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF050712), Color(0xFF0B1024), Color(0xFF060A16))
                )
            )
    ) {
        // Nền hào quang Aurora siêu nhẹ (GPU Canvas tĩnh/nhịp thở mượt 120Hz)
        LilyAuroraAmbientBackdrop(mood = orbMood, modifier = Modifier.fillMaxSize())

        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (isCompactCover) Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                    else Modifier.statusBarsPadding().navigationBarsPadding().padding(horizontal = 13.dp, vertical = 8.dp)
                ),
            verticalArrangement = Arrangement.spacedBy(if (isCompactCover) 6.dp else 10.dp)
        ) {
            // 1. THANH TIÊU ĐỀ PRO GLASS (Quay lại · Lily AI Sphere · Nhãn Model · Tạo mới · Lily Live · Cài đặt)
            LilyProHeaderBar(
                config = cfg,
                orbMood = orbMood,
                rmsLevel = voiceRmsLevel,
                screenMode = screenMode,
                hasMessages = uiState.messages.isNotEmpty(),
                isCompactCover = isCompactCover,
                onBack = {
                    if (screenMode != LilyScreenMode.CHAT) {
                        screenMode = LilyScreenMode.CHAT
                    } else {
                        stopSpeaking()
                        onClose()
                    }
                },
                onNewChat = {
                    stopSpeaking()
                    LilyAiBoxEngine.clearHistory(context)
                },
                onToggleLiveVoice = {
                    screenMode = if (screenMode == LilyScreenMode.LIVE_VOICE) LilyScreenMode.CHAT else LilyScreenMode.LIVE_VOICE
                },
                onToggleSettings = {
                    screenMode = if (screenMode == LilyScreenMode.SETTINGS) LilyScreenMode.CHAT else LilyScreenMode.SETTINGS
                }
            )

            // 1.5 CỔNG XÁC NHẬN AN TOÀN CHO LỆNH HỆ THỐNG DeX / ADB (KHÔNG TỰ CHẠY KHI CHƯA XÁC NHẬN!)
            uiState.pendingToolAction?.let { pending ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xEE2B1D09))
                        .border(1.2.dp, Color(0xFFF59E0B), RoundedCornerShape(18.dp))
                        .padding(horizontal = 11.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.Shield, null, tint = Color(0xFFFBBF24), modifier = Modifier.size(16.dp))
                        Text(
                            text = "Xác nhận an toàn: ${pending.title}",
                            fontSize = if (isCompactCover) 10.5.sp else 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFFDE68A)
                        )
                    }
                    Text(
                        text = pending.detail,
                        fontSize = if (isCompactCover) 9.8.sp else 11.sp,
                        color = Color.White,
                        lineHeight = 14.sp
                    )
                    Text(
                        text = pending.adbPreview,
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Color(0xFFCBD5E1),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF3F1D24))
                                .clickable { LilyAiBoxEngine.confirmPendingToolAction(context, quickActions, false) }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Từ chối", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFCA5A5))
                        }
                        Box(
                            modifier = Modifier
                                .weight(1.2f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF10B981))
                                .clickable { LilyAiBoxEngine.confirmPendingToolAction(context, quickActions, true) }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Cho phép thực thi", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF052E16))
                        }
                    }
                }
            }

            // 2. KHÔNG GIAN CHÍNH CHUYỂN CẢNH MƯỢT GIỮA CHAT / LILY LIVE / STUDIO CÀI ĐẶT
            AnimatedContent(
                targetState = screenMode,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(130)) },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                label = "lily_screen_mode"
            ) { mode ->
                when (mode) {
                    LilyScreenMode.SETTINGS -> {
                        LilyProSettingsStudio(
                            config = cfg,
                            memories = uiState.memories,
                            isCompactCover = isCompactCover,
                            onSaveConfig = { updated ->
                                LilyAiBoxEngine.updateConfig(context, updated)
                                Toast.makeText(context, "Đã lưu cấu hình Lily AI Pro!", Toast.LENGTH_SHORT).show()
                                screenMode = LilyScreenMode.CHAT
                            },
                            onAddMemory = { note ->
                                LilyAiBoxEngine.addManualMemory(context, note)
                                Toast.makeText(context, "Đã lưu vào Bộ nhớ riêng của Lily", Toast.LENGTH_SHORT).show()
                            },
                            onDeleteMemory = { LilyAiBoxEngine.deleteMemory(context, it) },
                            onClearHistory = {
                                stopSpeaking()
                                LilyAiBoxEngine.clearHistory(context)
                                Toast.makeText(context, "Đã bắt đầu cuộc trò chuyện mới", Toast.LENGTH_SHORT).show()
                                screenMode = LilyScreenMode.CHAT
                            }
                        )
                    }

                    LilyScreenMode.LIVE_VOICE -> {
                        val latestBotMsg = uiState.messages.lastOrNull { !it.isUser }
                        LilyLiveVoiceStage(
                            config = cfg,
                            orbMood = orbMood,
                            rmsLevel = voiceRmsLevel,
                            isListening = isListening,
                            isSpeaking = isSpeaking,
                            liveCaption = liveVoiceCaption,
                            latestReplyText = latestBotMsg?.text.orEmpty(),
                            isCompactCover = isCompactCover,
                            onToggleMic = { toggleVoiceInput() },
                            onToggleSpeak = {
                                if (isSpeaking) stopSpeaking()
                                else if (latestBotMsg != null) speakText(latestBotMsg.text, latestBotMsg.id)
                            },
                            onToggleContinuous = {
                                val next = !cfg.continuousVoiceMode
                                LilyAiBoxEngine.updateConfig(context, cfg.copy(continuousVoiceMode = next))
                            },
                            onSelectPersona = { p ->
                                LilyAiBoxEngine.updateConfig(context, cfg.copy(persona = p))
                            },
                            onSwitchToChat = { screenMode = LilyScreenMode.CHAT }
                        )
                    }

                    LilyScreenMode.CHAT -> {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(if (isCompactCover) 6.dp else 8.dp)
                        ) {
                            // Thanh chọn vai trò chuyên môn (Persona Chips có icon riêng)
                            LilyPersonaStrip(
                                selected = cfg.persona,
                                isCompactCover = isCompactCover,
                                onSelect = { p -> LilyAiBoxEngine.updateConfig(context, cfg.copy(persona = p)) }
                            )

                            if (uiState.messages.isEmpty()) {
                                // Màn hình chào mừng Hero + Lưới tính năng Bento chuyên nghiệp
                                LilyWelcomeHeroStage(
                                    config = cfg,
                                    memoryCount = uiState.memories.size,
                                    orbMood = orbMood,
                                    isCompactCover = isCompactCover,
                                    onPromptClick = { prompt ->
                                        LilyAiBoxEngine.sendUserMessage(context, quickActions, prompt)
                                    },
                                    onOpenLiveVoice = {
                                        screenMode = LilyScreenMode.LIVE_VOICE
                                        toggleVoiceInput()
                                    },
                                    modifier = Modifier.weight(1f).fillMaxWidth()
                                )
                            } else {
                                // Luồng hội thoại chuyên nghiệp hỗ trợ Markdown + Thanh thao tác
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(if (isCompactCover) 8.dp else 12.dp),
                                    contentPadding = PaddingValues(vertical = 4.dp)
                                ) {
                                    items(uiState.messages, key = { it.id }) { msg ->
                                        val isThisSpeaking = isSpeaking && speakingMessageId == msg.id
                                        val isLastBot = !msg.isUser && msg.id == uiState.messages.lastOrNull { !it.isUser }?.id
                                        LilyProMessageBubble(
                                            message = msg,
                                            isCompactCover = isCompactCover,
                                            isSpeakingThis = isThisSpeaking,
                                            showRegenerate = isLastBot && !uiState.isThinking,
                                            onToggleSpeak = {
                                                if (isThisSpeaking) stopSpeaking()
                                                else speakText(msg.text, msg.id)
                                            },
                                            onCopy = { copyToClipboard(msg.text) },
                                            onRegenerate = {
                                                stopSpeaking()
                                                LilyAiBoxEngine.regenerateLastReply(context, quickActions)
                                            }
                                        )
                                    }
                                    if (uiState.isThinking) {
                                        item(key = "lily_thinking_wave") {
                                            LilyThinkingWaveRow(isCompactCover = isCompactCover)
                                        }
                                    }
                                }
                            }

                            // Gợi ý nhanh khi đang trò chuyện
                            if (uiState.messages.isNotEmpty() && !isCompactCover) {
                                val quickActionsRow = remember(cfg.persona) {
                                    when (cfg.persona) {
                                        LilyPersona.COPILOT -> listOf("Biển P.130 là gì?", "Tốc độ khu đông dân cư", "Bật Không làm phiền", "Mấy giờ & pin?")
                                        LilyPersona.ENGLISH -> listOf("Dịch sang tiếng Anh", "Giao tiếp hàng ngày", "Sửa ngữ pháp câu này")
                                        LilyPersona.EXPERT -> listOf("Viết email chuyên nghiệp", "Tóm tắt ngắn gọn", "Tính 450000 * 12")
                                        LilyPersona.COMPANION -> listOf("Bật đèn pin", "Tăng độ sáng", "Mấy giờ & pin?", "Biển P.102 là gì?", "Ghi nhớ...")
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    quickActionsRow.forEach { q ->
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(Color(0xB8141B30))
                                                .border(0.8.dp, Color(0x3894A3B8), RoundedCornerShape(14.dp))
                                                .clickable {
                                                    if (q.endsWith("...")) {
                                                        inputText = "Ghi nhớ "
                                                    } else {
                                                        LilyAiBoxEngine.sendUserMessage(context, quickActions, q)
                                                    }
                                                }
                                                .padding(horizontal = 10.dp, vertical = 5.dp)
                                        ) {
                                            Text(q, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = Color(0xFFDCE7F9))
                                        }
                                    }
                                }
                            }

                            // Thanh nhập liệu Glass Composer nổi chuẩn Flagship
                            LilyProComposerBar(
                                value = inputText,
                                onValueChange = { inputText = it },
                                isListening = isListening,
                                isThinking = uiState.isThinking,
                                isCompactCover = isCompactCover,
                                onMicClick = { toggleVoiceInput() },
                                onLiveVoiceClick = {
                                    screenMode = LilyScreenMode.LIVE_VOICE
                                    toggleVoiceInput()
                                },
                                onSend = {
                                    val msg = inputText.trim()
                                    if (msg.isNotBlank() && !uiState.isThinking) {
                                        inputText = ""
                                        LilyAiBoxEngine.sendUserMessage(context, quickActions, msg)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LilyAuroraAmbientBackdrop(
    mood: LilyOrbMood,
    modifier: Modifier = Modifier
) {
    val inf = rememberInfiniteTransition(label = "lily_bg_aurora")
    val drift by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(7000, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "lily_bg_drift"
    )
    val c1 = when (mood) {
        LilyOrbMood.LISTENING -> Color(0xFFEC4899)
        LilyOrbMood.THINKING -> Color(0xFF38BDF8)
        LilyOrbMood.SPEAKING -> Color(0xFF10B981)
        LilyOrbMood.IDLE -> Color(0xFF7C3AED)
    }
    val c2 = when (mood) {
        LilyOrbMood.LISTENING -> Color(0xFF8B5CF6)
        LilyOrbMood.THINKING -> Color(0xFF6366F1)
        LilyOrbMood.SPEAKING -> Color(0xFF06B6D4)
        LilyOrbMood.IDLE -> Color(0xFF0284C7)
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@Canvas
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(c1.copy(alpha = 0.16f), Color.Transparent),
                center = Offset(w * (0.20f + 0.16f * drift), h * 0.14f),
                radius = maxOf(w, h) * 0.56f
            ),
            radius = maxOf(w, h) * 0.56f,
            center = Offset(w * (0.20f + 0.16f * drift), h * 0.14f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(c2.copy(alpha = 0.14f), Color.Transparent),
                center = Offset(w * (0.82f - 0.14f * drift), h * 0.80f),
                radius = maxOf(w, h) * 0.52f
            ),
            radius = maxOf(w, h) * 0.52f,
            center = Offset(w * (0.82f - 0.14f * drift), h * 0.80f)
        )
    }
}

@Composable
private fun LilyProHeaderBar(
    config: LilyAiConfig,
    orbMood: LilyOrbMood,
    rmsLevel: Float,
    screenMode: LilyScreenMode,
    hasMessages: Boolean,
    isCompactCover: Boolean,
    onBack: () -> Unit,
    onNewChat: () -> Unit,
    onToggleLiveVoice: () -> Unit,
    onToggleSettings: () -> Unit
) {
    val shape = RoundedCornerShape(if (isCompactCover) 18.dp else 22.dp)
    val providerShort = when (config.provider) {
        LilyAiProvider.BUILT_IN_FREE -> "Free"
        LilyAiProvider.GEMINI -> "Gemini"
        LilyAiProvider.OPENAI -> "GPT"
        LilyAiProvider.GROQ -> "Groq"
        LilyAiProvider.DEEPSEEK -> "DeepSeek"
        LilyAiProvider.CUSTOM_XIAOZHI -> "Custom"
    }
    val statusDotColor = when (orbMood) {
        LilyOrbMood.LISTENING -> Color(0xFFF472B6)
        LilyOrbMood.THINKING -> Color(0xFF38BDF8)
        LilyOrbMood.SPEAKING -> Color(0xFF34D399)
        LilyOrbMood.IDLE -> Color(0xFF22C55E)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color(0xD9101629))
            .border(
                width = 0.9.dp,
                brush = Brush.horizontalGradient(listOf(Color(0x55A78BFA), Color(0x4438BDF8), Color(0x33FFFFFF))),
                shape = shape
            )
            .padding(horizontal = if (isCompactCover) 7.dp else 11.dp, vertical = if (isCompactCover) 6.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isCompactCover) 6.dp else 9.dp),
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(if (isCompactCover) 30.dp else 36.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF1C243D))
                    .border(0.7.dp, Color(0x28FFFFFF), CircleShape)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "Quay lại",
                    tint = Color.White,
                    modifier = Modifier.size(if (isCompactCover) 16.dp else 18.dp)
                )
            }

            LilyAuroraSphere(
                mood = orbMood,
                size = if (isCompactCover) 28.dp else 36.dp,
                rmsLevel = rmsLevel
            )

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = "Lily AI",
                        fontSize = if (isCompactCover) 13.sp else 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White,
                        maxLines = 1
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(
                                Brush.horizontalGradient(
                                    if (config.provider == LilyAiProvider.BUILT_IN_FREE) listOf(Color(0xFF059669), Color(0xFF0D9488))
                                    else listOf(Color(0xFF7C3AED), Color(0xFF2563EB))
                                )
                            )
                            .padding(horizontal = 6.dp, vertical = 1.5.dp)
                    ) {
                        Text(
                            text = providerShort,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(statusDotColor)
                    )
                    Text(
                        text = when {
                            screenMode == LilyScreenMode.SETTINGS -> "Studio Cài đặt & Bộ nhớ"
                            orbMood == LilyOrbMood.LISTENING -> "Đang lắng nghe bạn..."
                            orbMood == LilyOrbMood.THINKING -> "Đang phân tích..."
                            orbMood == LilyOrbMood.SPEAKING -> "Đang trả lời bằng giọng nói..."
                            else -> config.persona.title
                        },
                        fontSize = if (isCompactCover) 9.sp else 10.5.sp,
                        color = Color(0xFF94A3B8),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isCompactCover) 4.dp else 6.dp)
        ) {
            if (hasMessages && screenMode == LilyScreenMode.CHAT) {
                Box(
                    modifier = Modifier
                        .size(if (isCompactCover) 30.dp else 34.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF1C243D))
                        .border(0.7.dp, Color(0x28FFFFFF), CircleShape)
                        .clickable(onClick = onNewChat),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.Add, "Cuộc trò chuyện mới", tint = Color(0xFFE2E8F0), modifier = Modifier.size(17.dp))
                }
            }

            // Nút Lily Live (Gọi thoại 2 chiều) nổi bật
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(
                        if (screenMode == LilyScreenMode.LIVE_VOICE) {
                            Brush.horizontalGradient(listOf(Color(0xFFEC4899), Color(0xFF8B5CF6)))
                        } else {
                            Brush.horizontalGradient(listOf(Color(0xFF1E2942), Color(0xFF28204A)))
                        }
                    )
                    .border(
                        0.9.dp,
                        if (screenMode == LilyScreenMode.LIVE_VOICE) Color(0x99F9A8D4) else Color(0x55A78BFA),
                        CircleShape
                    )
                    .clickable(onClick = onToggleLiveVoice)
                    .padding(horizontal = if (isCompactCover) 7.dp else 10.dp, vertical = if (isCompactCover) 6.dp else 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    if (screenMode == LilyScreenMode.LIVE_VOICE) Icons.Outlined.ChatBubbleOutline else Icons.Outlined.GraphicEq,
                    contentDescription = "Lily Live",
                    tint = Color.White,
                    modifier = Modifier.size(if (isCompactCover) 15.dp else 16.dp)
                )
                if (!isCompactCover) {
                    Text(
                        text = if (screenMode == LilyScreenMode.LIVE_VOICE) "Chat" else "Live",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(if (isCompactCover) 30.dp else 34.dp)
                    .clip(CircleShape)
                    .background(if (screenMode == LilyScreenMode.SETTINGS) Color(0xFF7C3AED) else Color(0xFF1C243D))
                    .border(0.7.dp, Color(0x33FFFFFF), CircleShape)
                    .clickable(onClick = onToggleSettings),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Outlined.Tune,
                    contentDescription = "Cài đặt Lily AI",
                    tint = Color.White,
                    modifier = Modifier.size(if (isCompactCover) 15.dp else 17.dp)
                )
            }
        }
    }
}

@Composable
private fun LilyPersonaStrip(
    selected: LilyPersona,
    isCompactCover: Boolean,
    onSelect: (LilyPersona) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        LilyPersona.entries.forEach { p ->
            val isSel = selected == p
            val (icon, grad) = when (p) {
                LilyPersona.COMPANION -> Icons.Outlined.AutoAwesome to listOf(Color(0xFF7C3AED), Color(0xFF4F46E5))
                LilyPersona.COPILOT -> Icons.Outlined.DirectionsCar to listOf(Color(0xFF0284C7), Color(0xFF0D9488))
                LilyPersona.ENGLISH -> Icons.Outlined.Translate to listOf(Color(0xFFDB2777), Color(0xFF9333EA))
                LilyPersona.EXPERT -> Icons.Outlined.WorkOutline to listOf(Color(0xFFD97706), Color(0xFFEA580C))
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (isSel) Brush.horizontalGradient(grad)
                        else Brush.horizontalGradient(listOf(Color(0xCC12182C), Color(0xCC12182C)))
                    )
                    .border(
                        width = if (isSel) 1.dp else 0.7.dp,
                        color = if (isSel) Color(0x88FFFFFF) else Color(0x24FFFFFF),
                        shape = RoundedCornerShape(14.dp)
                    )
                    .clickable { onSelect(p) }
                    .padding(horizontal = if (isCompactCover) 8.dp else 11.dp, vertical = if (isCompactCover) 5.dp else 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (isSel) Color.White else Color(0xFF94A3B8),
                    modifier = Modifier.size(if (isCompactCover) 12.dp else 14.dp)
                )
                Text(
                    text = p.shortTitle,
                    fontSize = if (isCompactCover) 9.5.sp else 11.sp,
                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (isSel) Color.White else Color(0xFFCBD5E1)
                )
            }
        }
    }
}

@Composable
private fun LilyWelcomeHeroStage(
    config: LilyAiConfig,
    memoryCount: Int,
    orbMood: LilyOrbMood,
    isCompactCover: Boolean,
    onPromptClick: (String) -> Unit,
    onOpenLiveVoice: () -> Unit,
    modifier: Modifier = Modifier
) {
    val greeting = remember(config.userNickname) {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val period = when (h) {
            in 5..10 -> "Chào buổi sáng"
            in 11..13 -> "Chào buổi trưa"
            in 14..17 -> "Chào buổi chiều"
            else -> "Chào buổi tối"
        }
        "$period, ${config.userNickname}"
    }
    val starters = remember(memoryCount) {
        listOf(
            LilyStarterPrompt(
                icon = Icons.Outlined.FlashlightOn,
                accent = Color(0xFFF59E0B),
                title = "Điều khiển máy",
                subtitle = "Bật đèn pin · Độ sáng · DND",
                prompt = "Mấy giờ & pin?"
            ),
            LilyStarterPrompt(
                icon = Icons.Outlined.DirectionsCar,
                accent = Color(0xFF38BDF8),
                title = "Luật giao thông VN",
                subtitle = "Tra cứu 46 biển QCVN 41",
                prompt = "Biển P.130 là gì?"
            ),
            LilyStarterPrompt(
                icon = Icons.Outlined.GraphicEq,
                accent = Color(0xFFEC4899),
                title = "Gọi thoại Lily Live",
                subtitle = "Nói chuyện 2 chiều rảnh tay",
                prompt = "",
                opensLiveVoice = true
            ),
            LilyStarterPrompt(
                icon = Icons.Outlined.Psychology,
                accent = Color(0xFFA78BFA),
                title = "Bộ nhớ cục bộ ($memoryCount)",
                subtitle = "Bảo mật 100% trên máy",
                prompt = "Lily đã nhớ gì về tôi?"
            )
        )
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(vertical = if (isCompactCover) 4.dp else 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (isCompactCover) 8.dp else 14.dp)
    ) {
        if (!isCompactCover) Spacer(Modifier.height(6.dp))

        Box(
            modifier = Modifier
                .clip(CircleShape)
                .clickable(onClick = onOpenLiveVoice)
                .padding(4.dp),
            contentAlignment = Alignment.Center
        ) {
            LilyAuroraSphere(
                mood = orbMood,
                size = if (isCompactCover) 64.dp else 96.dp,
                rmsLevel = 0.2f
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            Text(
                text = greeting,
                fontSize = if (isCompactCover) 15.sp else 21.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White,
                textAlign = TextAlign.Center
            )
            Text(
                text = "Tôi có thể điều khiển máy, tra luật giao thông hoặc trò chuyện cùng bạn ngay bây giờ.",
                fontSize = if (isCompactCover) 10.sp else 12.5.sp,
                color = Color(0xFF94A3B8),
                textAlign = TextAlign.Center,
                lineHeight = if (isCompactCover) 14.sp else 18.sp
            )
        }

        // Lưới Bento 2×2 gọn sang chuẩn ứng dụng AI Flagship
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(if (isCompactCover) 6.dp else 9.dp)
        ) {
            starters.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(if (isCompactCover) 6.dp else 9.dp)
                ) {
                    pair.forEach { card ->
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(if (isCompactCover) 16.dp else 20.dp))
                                .background(Color(0xCC11172B))
                                .border(0.9.dp, card.accent.copy(alpha = 0.34f), RoundedCornerShape(if (isCompactCover) 16.dp else 20.dp))
                                .clickable {
                                    if (card.opensLiveVoice) onOpenLiveVoice()
                                    else onPromptClick(card.prompt)
                                }
                                .padding(if (isCompactCover) 9.dp else 13.dp),
                            verticalArrangement = Arrangement.spacedBy(if (isCompactCover) 4.dp else 7.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (isCompactCover) 26.dp else 32.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(card.accent.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    card.icon,
                                    contentDescription = null,
                                    tint = card.accent,
                                    modifier = Modifier.size(if (isCompactCover) 15.dp else 18.dp)
                                )
                            }
                            Text(
                                text = card.title,
                                fontSize = if (isCompactCover) 10.5.sp else 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = card.subtitle,
                                fontSize = if (isCompactCover) 8.8.sp else 10.5.sp,
                                color = Color(0xFF94A3B8),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LilyProMessageBubble(
    message: LilyChatMessage,
    isCompactCover: Boolean,
    isSpeakingThis: Boolean,
    showRegenerate: Boolean,
    onToggleSpeak: () -> Unit,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit
) {
    val timeLabel = remember(message.timestampMs) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(message.timestampMs))
    }
    val formattedText = remember(message.text) { parseLilyMarkdown(message.text) }

    if (message.isUser) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = if (isCompactCover) 235.dp else 300.dp)
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF6366F1), Color(0xFF2563EB))))
                    .border(
                        0.8.dp,
                        Color(0x55FFFFFF),
                        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
                    )
                    .padding(horizontal = if (isCompactCover) 11.dp else 14.dp, vertical = if (isCompactCover) 8.dp else 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = message.text,
                    fontSize = if (isCompactCover) 11.5.sp else 13.5.sp,
                    color = Color.White,
                    lineHeight = if (isCompactCover) 16.sp else 19.5.sp
                )
                Text(
                    text = timeLabel,
                    fontSize = 8.5.sp,
                    color = Color(0xB3E0E7FF),
                    modifier = Modifier.align(Alignment.End)
                )
            }
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(if (isCompactCover) 6.dp else 8.dp),
            verticalAlignment = Alignment.Top
        ) {
            if (!isCompactCover) {
                LilyAuroraSphere(
                    mood = if (isSpeakingThis) LilyOrbMood.SPEAKING else LilyOrbMood.IDLE,
                    size = 26.dp,
                    rmsLevel = if (isSpeakingThis) 0.55f else 0f
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp))
                    .background(Color(0xDB12192E))
                    .border(
                        0.9.dp,
                        if (isSpeakingThis) Color(0x8834D399) else Color(0x30A78BFA),
                        RoundedCornerShape(topStart = 8.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp)
                    )
                    .padding(horizontal = if (isCompactCover) 10.dp else 13.dp, vertical = if (isCompactCover) 8.dp else 11.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = "Lily",
                            fontSize = if (isCompactCover) 10.sp else 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFFE2E8F0)
                        )
                        if (!message.skillTag.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0x28A78BFA))
                                    .padding(horizontal = 6.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = message.skillTag,
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFC4B5FD)
                                )
                            }
                        }
                    }
                    Text(
                        text = timeLabel,
                        fontSize = 8.5.sp,
                        color = Color(0xFF64748B)
                    )
                }

                Text(
                    text = formattedText,
                    fontSize = if (isCompactCover) 11.5.sp else 13.5.sp,
                    color = Color(0xFFF1F5F9),
                    lineHeight = if (isCompactCover) 16.5.sp else 20.5.sp
                )

                // Thanh thao tác dưới câu trả lời AI (Đọc/Dừng · Sao chép · Tạo lại)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LilyMessageActionPill(
                        icon = if (isSpeakingThis) Icons.Outlined.Stop else Icons.Outlined.VolumeUp,
                        label = if (isSpeakingThis) "Dừng" else "Nghe",
                        highlighted = isSpeakingThis,
                        onClick = onToggleSpeak
                    )
                    LilyMessageActionPill(
                        icon = Icons.Outlined.ContentCopy,
                        label = "Chép",
                        highlighted = false,
                        onClick = onCopy
                    )
                    if (showRegenerate) {
                        LilyMessageActionPill(
                            icon = Icons.Outlined.Refresh,
                            label = "Thử lại",
                            highlighted = false,
                            onClick = onRegenerate
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LilyMessageActionPill(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (highlighted) Color(0x3310B981) else Color(0x1CFFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 3.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (highlighted) Color(0xFF34D399) else Color(0xFF94A3B8),
            modifier = Modifier.size(12.5.dp)
        )
        Text(
            text = label,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (highlighted) Color(0xFF6EE7B7) else Color(0xFF94A3B8)
        )
    }
}

@Composable
private fun LilyThinkingWaveRow(isCompactCover: Boolean) {
    val inf = rememberInfiniteTransition(label = "lily_dots")
    val phase by inf.animateFloat(
        initialValue = 0f,
        targetValue = 6.28318f,
        animationSpec = infiniteRepeatable(tween(1050, easing = LinearEasing)),
        label = "lily_dots_phase"
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!isCompactCover) {
            LilyAuroraSphere(mood = LilyOrbMood.THINKING, size = 24.dp, rmsLevel = 0.35f)
        }
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xD912192E))
                .border(0.8.dp, Color(0x4438BDF8), RoundedCornerShape(16.dp))
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            for (i in 0..2) {
                val wave = ((sin(phase - i * 1.1f) + 1f) * 0.5f).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .size((5f + wave * 3f).dp)
                        .clip(CircleShape)
                        .background(Color(0xFF38BDF8).copy(alpha = 0.45f + wave * 0.55f))
                )
            }
            Spacer(Modifier.width(4.dp))
            Text("Lily đang suy nghĩ...", fontSize = 11.5.sp, color = Color(0xFFBAE6FD), fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun LilyProComposerBar(
    value: String,
    onValueChange: (String) -> Unit,
    isListening: Boolean,
    isThinking: Boolean,
    isCompactCover: Boolean,
    onMicClick: () -> Unit,
    onLiveVoiceClick: () -> Unit,
    onSend: () -> Unit
) {
    val hasText = value.isNotBlank()
    val shape = RoundedCornerShape(if (isCompactCover) 22.dp else 26.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color(0xE611172B))
            .border(
                width = 1.dp,
                brush = Brush.horizontalGradient(
                    if (isListening) listOf(Color(0xFFEC4899), Color(0xFFF43F5E))
                    else listOf(Color(0x558B5CF6), Color(0x4438BDF8))
                ),
                shape = shape
            )
            .padding(horizontal = if (isCompactCover) 6.dp else 8.dp, vertical = if (isCompactCover) 5.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(if (isCompactCover) 32.dp else 38.dp)
                .clip(CircleShape)
                .background(
                    if (isListening) Brush.linearGradient(listOf(Color(0xFFEF4444), Color(0xFFEC4899)))
                    else Brush.linearGradient(listOf(Color(0xFF1F2944), Color(0xFF1A2238)))
                )
                .clickable(onClick = onMicClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (isListening) Icons.Outlined.MicOff else Icons.Outlined.Mic,
                contentDescription = "Nhập giọng nói",
                tint = Color.White,
                modifier = Modifier.size(if (isCompactCover) 17.dp else 19.dp)
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 2.dp)
        ) {
            if (value.isBlank()) {
                Text(
                    text = if (isListening) "Đang lắng nghe bạn nói..." else "Hỏi Lily bất cứ điều gì...",
                    fontSize = if (isCompactCover) 11.sp else 13.sp,
                    color = Color(0xFF64748B),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                maxLines = 3,
                textStyle = TextStyle(
                    color = Color.White,
                    fontSize = if (isCompactCover) 11.5.sp else 13.5.sp,
                    lineHeight = 18.sp
                ),
                cursorBrush = SolidColor(Color(0xFF38BDF8)),
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (hasText) {
            Box(
                modifier = Modifier
                    .size(if (isCompactCover) 32.dp else 38.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            if (isThinking) listOf(Color(0xFF334155), Color(0xFF475569))
                            else listOf(Color(0xFF7C3AED), Color(0xFF06B6D4))
                        )
                    )
                    .clickable(enabled = !isThinking, onClick = onSend),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.Send,
                    contentDescription = "Gửi",
                    tint = Color.White,
                    modifier = Modifier.size(17.dp)
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .size(if (isCompactCover) 32.dp else 38.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(Color(0xFF7C3AED), Color(0xFFEC4899))))
                    .clickable(onClick = onLiveVoiceClick),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Outlined.GraphicEq,
                    contentDescription = "Gọi thoại Lily Live",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun LilyLiveVoiceStage(
    config: LilyAiConfig,
    orbMood: LilyOrbMood,
    rmsLevel: Float,
    isListening: Boolean,
    isSpeaking: Boolean,
    liveCaption: String,
    latestReplyText: String,
    isCompactCover: Boolean,
    onToggleMic: () -> Unit,
    onToggleSpeak: () -> Unit,
    onToggleContinuous: () -> Unit,
    onSelectPersona: (LilyPersona) -> Unit,
    onSwitchToChat: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(26.dp))
            .background(
                Brush.verticalGradient(listOf(Color(0xD90C1124), Color(0xEB10172F), Color(0xE6080D1C)))
            )
            .border(1.dp, Color(0x44A78BFA), RoundedCornerShape(26.dp))
            .padding(if (isCompactCover) 10.dp else 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Đỉnh: Huy hiệu LILY LIVE + Chế độ rảnh tay liên tục
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color(0x28EC4899))
                    .border(0.8.dp, Color(0x66F472B6), CircleShape)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (isListening) Color(0xFFF43F5E) else Color(0xFF34D399))
                )
                Text(
                    text = "LILY LIVE",
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Black,
                    color = Color.White,
                    letterSpacing = 1.sp
                )
            }

            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (config.continuousVoiceMode) Color(0x380EA5E9) else Color(0x1EFFFFFF))
                    .border(
                        0.8.dp,
                        if (config.continuousVoiceMode) Color(0xFF38BDF8) else Color(0x28FFFFFF),
                        CircleShape
                    )
                    .clickable(onClick = onToggleContinuous)
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    Icons.Outlined.Refresh,
                    contentDescription = null,
                    tint = if (config.continuousVoiceMode) Color(0xFF7DD3FC) else Color(0xFF94A3B8),
                    modifier = Modifier.size(12.dp)
                )
                Text(
                    text = if (config.continuousVoiceMode) "Nghe liên tục: Bật" else "Nghe liên tục: Tắt",
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (config.continuousVoiceMode) Color(0xFFE0F2FE) else Color(0xFF94A3B8)
                )
            }
        }

        // Trung tâm: Quả cầu Lily Aurora sống động phản hồi biên độ RMS + Phụ đề trực tiếp
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (isCompactCover) 8.dp else 14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onToggleMic)
                    .padding(6.dp),
                contentAlignment = Alignment.Center
            ) {
                LilyAuroraSphere(
                    mood = orbMood,
                    size = if (isCompactCover) 116.dp else 172.dp,
                    rmsLevel = if (isSpeaking) 0.55f else rmsLevel
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0x990F172A))
                    .border(0.8.dp, Color(0x28FFFFFF), RoundedCornerShape(18.dp))
                    .padding(horizontal = 12.dp, vertical = if (isCompactCover) 8.dp else 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = liveCaption,
                    fontSize = if (isCompactCover) 11.sp else 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (latestReplyText.isNotBlank()) {
                    Text(
                        text = LilyAiBoxEngine.stripMarkdownForVoice(latestReplyText),
                        fontSize = if (isCompactCover) 10.sp else 12.sp,
                        color = Color(0xFFCBD5E1),
                        textAlign = TextAlign.Center,
                        maxLines = if (isCompactCover) 2 else 4,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = if (isCompactCover) 14.sp else 17.5.sp
                    )
                }
            }

            if (!isCompactCover) {
                LilyPersonaStrip(selected = config.persona, isCompactCover = false, onSelect = onSelectPersona)
            }
        }

        // Đáy: Thanh điều khiển cuộc gọi Lily Live chuẩn flagship
        Row(
            horizontalArrangement = Arrangement.spacedBy(if (isCompactCover) 14.dp else 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(
                    modifier = Modifier
                        .size(if (isCompactCover) 42.dp else 50.dp)
                        .clip(CircleShape)
                        .background(if (isSpeaking) Color(0xFFEF4444) else Color(0xFF1E293B))
                        .border(0.8.dp, Color(0x33FFFFFF), CircleShape)
                        .clickable(onClick = onToggleSpeak),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (isSpeaking) Icons.Outlined.Stop else Icons.Outlined.VolumeUp,
                        contentDescription = "Loa",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Text(if (isSpeaking) "Dừng" else "Đọc lại", fontSize = 9.5.sp, color = Color(0xFF94A3B8))
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(
                    modifier = Modifier
                        .size(if (isCompactCover) 58.dp else 72.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                if (isListening) listOf(Color(0xFFEF4444), Color(0xFFEC4899))
                                else listOf(Color(0xFF7C3AED), Color(0xFF06B6D4))
                            )
                        )
                        .border(2.dp, Color(0x88FFFFFF), CircleShape)
                        .clickable(onClick = onToggleMic),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (isListening) Icons.Outlined.MicOff else Icons.Outlined.Mic,
                        contentDescription = "Nói với Lily",
                        tint = Color.White,
                        modifier = Modifier.size(if (isCompactCover) 26.dp else 32.dp)
                    )
                }
                Text(
                    if (isListening) "Đang nghe" else "Chạm để nói",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(
                    modifier = Modifier
                        .size(if (isCompactCover) 42.dp else 50.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF1E293B))
                        .border(0.8.dp, Color(0x33FFFFFF), CircleShape)
                        .clickable(onClick = onSwitchToChat),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.Keyboard, "Nhắn tin", tint = Color.White, modifier = Modifier.size(22.dp))
                }
                Text("Nhắn tin", fontSize = 9.5.sp, color = Color(0xFF94A3B8))
            }
        }
    }
}

/**
 * Quả cầu **Lily Aurora Sphere** 3 lớp động (Vòng sóng âm + Quỹ đạo Aurora xoay + Lõi thủy tinh 3D).
 */
@Composable
private fun LilyAuroraSphere(
    mood: LilyOrbMood,
    size: Dp,
    rmsLevel: Float = 0f
) {
    val inf = rememberInfiniteTransition(label = "lily_sphere_anim")
    val pulse by inf.animateFloat(
        initialValue = 0.90f,
        targetValue = 1.09f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (mood) {
                    LilyOrbMood.LISTENING -> 560
                    LilyOrbMood.SPEAKING -> 680
                    LilyOrbMood.THINKING -> 820
                    LilyOrbMood.IDLE -> 1800
                },
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "lily_sphere_pulse"
    )
    val orbitDeg by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (mood) {
                    LilyOrbMood.THINKING -> 2400
                    LilyOrbMood.LISTENING -> 3200
                    LilyOrbMood.SPEAKING -> 3800
                    LilyOrbMood.IDLE -> 7200
                },
                easing = LinearEasing
            )
        ),
        label = "lily_sphere_orbit"
    )
    val smoothRms by animateFloatAsState(
        targetValue = rmsLevel.coerceIn(0f, 1f),
        animationSpec = tween(110),
        label = "lily_rms"
    )

    val palette = when (mood) {
        LilyOrbMood.LISTENING -> Triple(Color(0xFFF472B6), Color(0xFFEC4899), Color(0xFF8B5CF6))
        LilyOrbMood.THINKING -> Triple(Color(0xFF38BDF8), Color(0xFF6366F1), Color(0xFF7C3AED))
        LilyOrbMood.SPEAKING -> Triple(Color(0xFF34D399), Color(0xFF06B6D4), Color(0xFF2563EB))
        LilyOrbMood.IDLE -> Triple(Color(0xFFC084FC), Color(0xFF7C3AED), Color(0xFF0EA5E9))
    }

    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        if (w <= 1f || h <= 1f) return@Canvas
        val center = Offset(w / 2f, h / 2f)
        val baseR = minOf(w, h) * 0.34f
        val liveBoost = 1f + smoothRms * 0.22f
        val haloR = (baseR * 1.44f * pulse * liveBoost).coerceAtLeast(2f)

        // 1. Hào quang ngoài phản hồi âm thanh
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(palette.first.copy(alpha = 0.42f + smoothRms * 0.18f), Color.Transparent),
                center = center,
                radius = haloR
            ),
            radius = haloR,
            center = center
        )

        // 2. Vòng quỹ đạo Aurora xoay mượt 2 hướng
        rotate(degrees = orbitDeg, pivot = center) {
            drawArc(
                brush = Brush.sweepGradient(
                    listOf(Color.Transparent, palette.first, palette.third, Color.Transparent)
                ),
                startAngle = 0f,
                sweepAngle = 210f,
                useCenter = false,
                topLeft = Offset(center.x - baseR * 1.18f, center.y - baseR * 1.18f),
                size = androidx.compose.ui.geometry.Size(baseR * 2.36f, baseR * 2.36f),
                style = Stroke(width = (w * 0.032f).coerceAtLeast(1.4f), cap = StrokeCap.Round)
            )
        }
        rotate(degrees = -orbitDeg * 0.7f + 120f, pivot = center) {
            drawArc(
                brush = Brush.sweepGradient(
                    listOf(Color.Transparent, palette.second.copy(alpha = 0.85f), Color.Transparent)
                ),
                startAngle = 20f,
                sweepAngle = 150f,
                useCenter = false,
                topLeft = Offset(center.x - baseR * 1.04f, center.y - baseR * 1.04f),
                size = androidx.compose.ui.geometry.Size(baseR * 2.08f, baseR * 2.08f),
                style = Stroke(width = (w * 0.022f).coerceAtLeast(1.1f), cap = StrokeCap.Round)
            )
        }

        // 3. Lõi thủy tinh 3D chuyển sắc + điểm sáng pha lê
        val coreR = baseR * (0.94f + (pulse - 0.90f) * 0.25f)
        drawCircle(
            brush = Brush.linearGradient(
                colors = listOf(palette.first, palette.second, palette.third),
                start = Offset(center.x - coreR, center.y - coreR),
                end = Offset(center.x + coreR, center.y + coreR)
            ),
            radius = coreR,
            center = center
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color.White.copy(alpha = 0.72f), Color.Transparent),
                center = Offset(center.x - coreR * 0.30f, center.y - coreR * 0.30f),
                radius = coreR * 0.62f
            ),
            radius = coreR * 0.62f,
            center = Offset(center.x - coreR * 0.30f, center.y - coreR * 0.30f)
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.40f),
            radius = coreR,
            center = center,
            style = Stroke(width = (w * 0.024f).coerceAtLeast(1f))
        )

        // Hạt sáng sao nhỏ quay quanh quả cầu khi lớn
        if (w >= 96f) {
            val rad = Math.toRadians(orbitDeg.toDouble())
            val starX = center.x + (baseR * 1.18f * cos(rad)).toFloat()
            val starY = center.y + (baseR * 1.18f * sin(rad)).toFloat()
            drawCircle(Color.White.copy(alpha = 0.9f), radius = (w * 0.022f).coerceAtLeast(2f), center = Offset(starX, starY))
        }
    }
}

@Composable
private fun LilyProSettingsStudio(
    config: LilyAiConfig,
    memories: List<LilyMemoryNote>,
    isCompactCover: Boolean,
    onSaveConfig: (LilyAiConfig) -> Unit,
    onAddMemory: (String) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onClearHistory: () -> Unit
) {
    val studioContext = LocalContext.current
    val studioScope = rememberCoroutineScope()
    var settingsTab by remember { mutableIntStateOf(0) } // 0 = Động cơ AI & Giọng nói, 1 = Bộ nhớ cục bộ
    var provider by remember(config) { mutableStateOf(config.provider) }
    var apiKey by remember(config) { mutableStateOf(config.apiKey) }
    var cloudProjectId by remember(config) { mutableStateOf(config.cloudProjectId) }
    var showApiKey by remember { mutableStateOf(false) }
    var keyVerifyStatus by remember { mutableStateOf<String?>(null) }
    var keyVerifyOk by remember { mutableStateOf(false) }
    var discoveredModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var verifyingKey by remember { mutableStateOf(false) }
    var geminiDeepThinking by remember(config) { mutableStateOf(config.geminiDeepThinking) }
    var baseUrl by remember(config) { mutableStateOf(config.customBaseUrl) }
    var model by remember(config) { mutableStateOf(config.customModel) }
    var nickname by remember(config) { mutableStateOf(config.userNickname) }
    var autoSpeak by remember(config) { mutableStateOf(config.autoSpeakReplies) }
    var voiceRate by remember(config) { mutableFloatStateOf(config.voiceSpeechRate) }
    var continuousVoice by remember(config) { mutableStateOf(config.continuousVoiceMode) }
    var newMemoryText by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(24.dp))
            .background(Color(0xE60F1528))
            .border(0.9.dp, Color(0x38A78BFA), RoundedCornerShape(24.dp))
            .padding(if (isCompactCover) 9.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Thanh chuyển 2 tab Studio: Động cơ AI | Bộ nhớ riêng
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF192138))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf("Động cơ & Giọng nói", "Bộ nhớ riêng (${memories.size})").forEachIndexed { idx, lbl ->
                val sel = settingsTab == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(11.dp))
                        .background(
                            if (sel) Brush.horizontalGradient(listOf(Color(0xFF7C3AED), Color(0xFF2563EB)))
                            else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                        )
                        .clickable { settingsTab = idx }
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = lbl,
                        fontSize = if (isCompactCover) 10.sp else 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (sel) Color.White else Color(0xFF94A3B8),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (settingsTab == 0) {
                Text("Chọn nhà cung cấp AI", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFC4B5FD))

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LilyAiProvider.entries.forEach { p ->
                        val sel = provider == p
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(15.dp))
                                .background(if (sel) Color(0xFF231D47) else Color(0xFF161D33))
                                .border(
                                    width = if (sel) 1.3.dp else 0.7.dp,
                                    color = if (sel) Color(0xFFA78BFA) else Color(0x22FFFFFF),
                                    shape = RoundedCornerShape(15.dp)
                                )
                                .clickable { provider = p }
                                .padding(horizontal = 11.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(if (sel) Color(0xFF8B5CF6) else Color(0xFF28314D)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (sel) Icon(Icons.Outlined.Check, null, tint = Color.White, modifier = Modifier.size(13.dp))
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(p.label, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                Text(p.hint, fontSize = 9.5.sp, color = Color(0xFF94A3B8), lineHeight = 13.5.sp)
                            }
                        }
                    }
                }

                if (provider != LilyAiProvider.BUILT_IN_FREE) {
                    // Huy hiệu mã hóa Android Keystore AES-256-GCM + Nút mở nhanh Google AI Studio & Kiểm tra Key
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF0E2920))
                            .border(0.8.dp, Color(0xFF10B981), RoundedCornerShape(14.dp))
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Icon(Icons.Outlined.Lock, null, tint = Color(0xFF34D399), modifier = Modifier.size(14.dp))
                        Text(
                            text = "Khóa mã hóa phần cứng Android Keystore (AES-256-GCM) · 0 Key nhúng sẵn",
                            fontSize = 9.5.sp,
                            color = Color(0xFFA7F3D0),
                            lineHeight = 13.sp,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    LilyGlassField(
                        label = "Auth / API Key (${provider.label.substringBefore(" ")})",
                        value = apiKey,
                        onValueChange = { apiKey = it; keyVerifyStatus = null },
                        placeholder = "Dán Gemini Auth Key (AQ.Ab... / AIza...) vào đây...",
                        isSecret = !showApiKey,
                        trailingIcon = if (showApiKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        onTrailingClick = { showApiKey = !showApiKey }
                    )

                    if (provider == LilyAiProvider.GEMINI) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF1E3A5F))
                                    .clickable { AlilySecureKeyVault.openGoogleAiStudio(studioContext) }
                                    .padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("Mở Google AI Studio", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF93C5FD))
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1.25f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF14532D))
                                    .clickable(enabled = !verifyingKey && apiKey.isNotBlank()) {
                                        verifyingKey = true
                                        keyVerifyStatus = null
                                        studioScope.launch {
                                            val diag = GeminiRestClient.testApiConnection(
                                                context = studioContext,
                                                rawApiKey = apiKey,
                                                requestedModel = model.ifBlank { GeminiRestClient.DEFAULT_GEMINI_MODEL },
                                                cloudProjectId = cloudProjectId
                                            )
                                            keyVerifyOk = diag.ok
                                            keyVerifyStatus = diag.summaryVi
                                            discoveredModels = diag.availableModels
                                            verifyingKey = false
                                        }
                                    }
                                    .padding(vertical = 7.dp, horizontal = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    if (verifyingKey) "Đang kiểm tra..." else "Kiểm tra Gemini 2.5 ✓",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFBBF7D0),
                                    maxLines = 1
                                )
                            }
                        }
                        keyVerifyStatus?.let { statusTxt ->
                            Text(
                                text = statusTxt,
                                fontSize = 10.sp,
                                color = if (keyVerifyOk) Color(0xFF86EFAC) else Color(0xFFFCA5A5),
                                lineHeight = 13.5.sp
                            )
                        }
                        // Nếu API trả danh sách model thực tế mà key truy cập được -> cho phép chọn 1 chạm!
                        if (discoveredModels.isNotEmpty()) {
                            Text(
                                "Model thực tế key truy cập được (chạm chọn):",
                                fontSize = 9.5.sp,
                                color = Color(0xFF93C5FD)
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                discoveredModels.forEach { mId ->
                                    val selM = GeminiRestClient.normalizeModelId(model) == mId
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (selM) Color(0xFF10B981) else Color(0xFF1E293B))
                                            .clickable { model = mId }
                                            .padding(horizontal = 8.dp, vertical = 5.dp)
                                    ) {
                                        Text(
                                            mId,
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (selM) Color(0xFF052E16) else Color.White
                                        )
                                    }
                                }
                            }
                        }

                        // Tùy chọn Suy luận sâu Gemini 2.5 (mặc định TẮT -> thinkingBudget = 0 siêu nhanh, không nuốt token!)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF131B2E))
                                .clickable { geminiDeepThinking = !geminiDeepThinking }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Suy luận sâu Gemini 2.5 (Thinking 1024)", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                Text(
                                    if (geminiDeepThinking) "BẬT: tư duy sâu (thinkingBudget=1024, maxTokens=4096)"
                                    else "TẮT (Khuyên dùng): thinkingBudget=0 — phản hồi tức thì, không bao giờ trả rỗng!",
                                    fontSize = 9.sp,
                                    color = Color(0xFF94A3B8),
                                    lineHeight = 12.sp
                                )
                            }
                            Switch(checked = geminiDeepThinking, onCheckedChange = { geminiDeepThinking = it })
                        }

                        // Chọn nhanh Model động (Gemini 2.5 Flash / 3.8 Flash / 4 Hydrogen — tự fallback an toàn!)
                        Text("Chọn nhanh Model động", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF94A3B8))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            listOf("gemini-2.5-flash" to "2.5 Flash", "gemini-3.8-flash" to "3.8 Flash", "gemini-4-hydrogen" to "4 Hydrogen").forEach { (mId, mLbl) ->
                                val activeM = (model.ifBlank { provider.defaultModel }) == mId
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(if (activeM) Color(0xFF2563EB) else Color(0xFF1E293B))
                                        .clickable { model = mId }
                                        .padding(vertical = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(mLbl, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                                }
                            }
                        }

                        LilyGlassField(
                            label = "Google Cloud Project ID (Tùy chọn header x-goog-user-project)",
                            value = cloudProjectId,
                            onValueChange = { cloudProjectId = it },
                            placeholder = "Để trống nếu dùng hạn mức AI Studio mặc định"
                        )
                    }

                    LilyGlassField(
                        label = "Tên Model (để trống dùng ${provider.defaultModel})",
                        value = model,
                        onValueChange = { model = it },
                        placeholder = provider.defaultModel
                    )
                    if (provider == LilyAiProvider.CUSTOM_XIAOZHI) {
                        LilyGlassField(
                            label = "Endpoint URL (OpenAI / Xiaozhi / Ollama)",
                            value = baseUrl,
                            onValueChange = { baseUrl = it },
                            placeholder = "https://api.openai.com/v1"
                        )
                    }
                }

                LilyGlassField(
                    label = "Tên Lily gọi bạn",
                    value = nickname,
                    onValueChange = { nickname = it },
                    placeholder = "Ví dụ: Anh Hải, Bạn..."
                )

                // Cài đặt giọng nói Tiếng Việt
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF161D33))
                        .border(0.7.dp, Color(0x22FFFFFF), RoundedCornerShape(16.dp))
                        .padding(11.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Text("Giọng nói Tiếng Việt (vi-VN)", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF7DD3FC))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Tự đọc câu trả lời mới", fontSize = 11.5.sp, color = Color.White)
                        Switch(
                            checked = autoSpeak,
                            onCheckedChange = { autoSpeak = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Color(0xFF7C3AED))
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Tự nghe tiếp sau khi nói (Lily Live)", fontSize = 11.5.sp, color = Color.White, modifier = Modifier.weight(1f))
                        Switch(
                            checked = continuousVoice,
                            onCheckedChange = { continuousVoice = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Color(0xFF06B6D4))
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("Tốc độ giọng đọc Lily", fontSize = 11.sp, color = Color(0xFF94A3B8))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("Chậm" to 0.80f, "Tự nhiên" to 0.90f, "Nhanh" to 1.02f).forEach { (lbl, rate) ->
                                val active = kotlin.math.abs(voiceRate - rate) < 0.05f
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(if (active) Color(0xFF7C3AED) else Color(0xFF232C47))
                                        .clickable { voiceRate = rate }
                                        .padding(vertical = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(lbl, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                }
                            }
                        }
                    }
                }
            } else {
                // TAB 1: QUẢN LÝ BỘ NHỚ CÁ NHÂN CỤC BỘ (LOCAL-FIRST)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0x2410B981))
                        .border(0.8.dp, Color(0x5534D399), RoundedCornerShape(14.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Outlined.Lock, null, tint = Color(0xFF34D399), modifier = Modifier.size(18.dp))
                    Text(
                        text = "100% lưu cục bộ trên Galaxy Z Flip 5 — chỉ phục vụ Lily hiểu thói quen của riêng bạn.",
                        fontSize = 10.5.sp,
                        color = Color(0xFFD1FAE5),
                        lineHeight = 14.5.sp
                    )
                }

                // Thêm ghi nhớ mới trực tiếp
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF161D33))
                        .border(0.8.dp, Color(0x44A78BFA), RoundedCornerShape(14.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (newMemoryText.isBlank()) {
                            Text("Thêm điều Lily cần nhớ...", fontSize = 11.5.sp, color = Color(0xFF64748B))
                        }
                        BasicTextField(
                            value = newMemoryText,
                            onValueChange = { newMemoryText = it },
                            singleLine = true,
                            textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
                            cursorBrush = SolidColor(Color(0xFFA78BFA)),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF7C3AED))
                            .clickable {
                                if (newMemoryText.trim().length >= 2) {
                                    onAddMemory(newMemoryText.trim())
                                    newMemoryText = ""
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text("Lưu", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }

                if (memories.isEmpty()) {
                    Text(
                        text = "Chưa có ghi nhớ nào.\nBạn có thể thêm ở trên hoặc nhắn trực tiếp: \"Ghi nhớ biển số xe của tôi là...\"",
                        fontSize = 11.sp,
                        color = Color(0xFF94A3B8),
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        memories.forEach { mem ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(Color(0xFF161D33))
                                    .border(0.7.dp, Color(0x22FFFFFF), RoundedCornerShape(13.dp))
                                    .padding(horizontal = 11.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = mem.content,
                                    fontSize = 11.5.sp,
                                    color = Color.White,
                                    modifier = Modifier.weight(1f),
                                    lineHeight = 16.sp
                                )
                                Icon(
                                    Icons.Outlined.DeleteOutline,
                                    contentDescription = "Xóa",
                                    tint = Color(0xFFF87171),
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clickable { onDeleteMemory(mem.id) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Hàng nút đáy: Xóa lịch sử | Lưu & Áp dụng
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(15.dp))
                    .background(Color(0x2CEF4444))
                    .border(0.8.dp, Color(0x55F87171), RoundedCornerShape(15.dp))
                    .clickable(onClick = onClearHistory)
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Xóa lịch sử", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFCA5A5))
            }
            Box(
                modifier = Modifier
                    .weight(1.5f)
                    .clip(RoundedCornerShape(15.dp))
                    .background(Brush.horizontalGradient(listOf(Color(0xFF7C3AED), Color(0xFF06B6D4))))
                    .clickable {
                        onSaveConfig(
                            config.copy(
                                provider = provider,
                                apiKey = apiKey.trim(),
                                cloudProjectId = cloudProjectId.trim(),
                                customBaseUrl = baseUrl.trim(),
                                customModel = model.trim(),
                                geminiDeepThinking = geminiDeepThinking,
                                userNickname = nickname.trim().ifBlank { "Bạn" },
                                autoSpeakReplies = autoSpeak,
                                voiceSpeechRate = voiceRate,
                                continuousVoiceMode = continuousVoice
                            )
                        )
                    }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Lưu & Áp dụng", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
            }
        }
    }
}

@Composable
private fun LilyGlassField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    isSecret: Boolean = false,
    trailingIcon: ImageVector? = null,
    onTrailingClick: (() -> Unit)? = null
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFA5B4FC))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(13.dp))
                .background(Color(0xFF161D33))
                .border(0.8.dp, Color(0x38FFFFFF), RoundedCornerShape(13.dp))
                .padding(horizontal = 11.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(modifier = Modifier.weight(1f)) {
                if (value.isEmpty()) {
                    Text(placeholder, fontSize = 12.sp, color = Color(0xFF64748B), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    visualTransformation = if (isSecret) PasswordVisualTransformation() else VisualTransformation.None,
                    textStyle = TextStyle(color = Color.White, fontSize = 12.5.sp),
                    cursorBrush = SolidColor(Color(0xFF38BDF8)),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (trailingIcon != null && onTrailingClick != null) {
                Icon(
                    trailingIcon,
                    contentDescription = null,
                    tint = Color(0xFF94A3B8),
                    modifier = Modifier.size(18.dp).clickable(onClick = onTrailingClick)
                )
            }
        }
    }
}

/**
 * Trình phân tích Markdown nhẹ chuẩn Chat AI (**in đậm**, *in nghiêng*, `mã lệnh`) cho bong bóng Lily AI Pro.
 */
private fun parseLilyMarkdown(raw: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    val n = raw.length
    while (i < n) {
        when {
            i + 1 < n && raw[i] == '*' && raw[i + 1] == '*' -> {
                val end = raw.indexOf("**", startIndex = i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold, color = Color.White)) {
                        append(raw.substring(i + 2, end))
                    }
                    i = end + 2
                } else {
                    append(raw[i])
                    i++
                }
            }
            raw[i] == '`' -> {
                val end = raw.indexOf('`', startIndex = i + 1)
                if (end > i + 1) {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFF7DD3FC),
                            background = Color(0x330EA5E9)
                        )
                    ) {
                        append(" ${raw.substring(i + 1, end)} ")
                    }
                    i = end + 1
                } else {
                    append(raw[i])
                    i++
                }
            }
            raw[i] == '*' -> {
                val end = raw.indexOf('*', startIndex = i + 1)
                if (end > i + 1 && !raw.substring(i + 1, end).contains('\n')) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = Color(0xFFCBD5E1))) {
                        append(raw.substring(i + 1, end))
                    }
                    i = end + 1
                } else {
                    append(raw[i])
                    i++
                }
            }
            else -> {
                append(raw[i])
                i++
            }
        }
    }
}
