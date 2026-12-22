package com.flipafk.hub.ui.ai

import android.Manifest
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
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.flipafk.hub.ai.LilyAiBoxEngine
import com.flipafk.hub.ai.LilyAiConfig
import com.flipafk.hub.ai.LilyAiProvider
import com.flipafk.hub.ai.LilyChatMessage
import com.flipafk.hub.ai.LilyPersona
import com.flipafk.hub.data.QuickActionsController
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class LilyOrbMood { IDLE, LISTENING, THINKING, SPEAKING }

/**
 * Giao diện Chatbot **Lily AI Box** tích hợp trọn vẹn trên cả Màn trong lẫn Màn ngoài Galaxy Z Flip 5:
 * - Thiết kế lấy cảm hứng từ `1141413675/lily` (Local-first Companion) & hộp trợ lý Lily AI Box / Xiaozhi OLED!
 * - Gồm 2 chế độ: **Hội thoại Chatbox** & **Gọi thoại Lily 2 chiều** (nhận dạng giọng nói `vi-VN` + đọc giọng nói tự nhiên).
 * - Tích hợp bảng **Cài đặt API & Bộ nhớ riêng** (hỗ trợ Miễn phí tích hợp, Google Gemini 2.5 Flash, OpenAI, Groq, DeepSeek, Custom/Xiaozhi).
 */
@Composable
fun LilyAiBoxScreen(
    quickActions: QuickActionsController,
    isCompactCover: Boolean = false,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    LaunchedEffect(context) { LilyAiBoxEngine.init(context) }

    val uiState by LilyAiBoxEngine.state.collectAsState()
    val cfg = uiState.config

    var inputText by remember { mutableStateOf("") }
    var isVoiceCallMode by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var isListening by remember { mutableStateOf(false) }
    var isSpeaking by remember { mutableStateOf(false) }
    var liveVoiceCaption by remember { mutableStateOf("Chạm vào vòng tròn Lily để nói chuyện trực tiếp") }
    var lastSpokenNonce by remember { mutableLongStateOf(uiState.lastReplyNonce) }

    // Bộ đọc giọng nói Tiếng Việt (vi-VN) an toàn 100% trên Main Thread
    var ttsEngine by remember { mutableStateOf<TextToSpeech?>(null) }
    var ttsReady by remember { mutableStateOf(false) }

    val speakText: (String) -> Unit = remember(ttsEngine, ttsReady) {
        { text ->
            val clean = LilyAiBoxEngine.stripMarkdownForVoice(text)
            val engine = ttsEngine
            if (clean.isNotBlank() && engine != null && ttsReady) {
                runCatching {
                    engine.stop()
                    engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "lily_ai_${System.currentTimeMillis()}")
                }
            }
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
                        eng.setSpeechRate(1.04f)
                        eng.setPitch(1.06f)
                        eng.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                mainHandler.post { isSpeaking = true }
                            }
                            override fun onDone(utteranceId: String?) {
                                mainHandler.post { isSpeaking = false }
                            }
                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                mainHandler.post { isSpeaking = false }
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
            ttsEngine = null
            ttsReady = false
            isSpeaking = false
        }
    }

    // Tự động đọc câu trả lời mới của Lily khi bật Tự đọc hoặc đang ở chế độ Gọi thoại!
    LaunchedEffect(uiState.lastReplyNonce, cfg.autoSpeakReplies, isVoiceCallMode, ttsReady) {
        if (uiState.lastReplyNonce > lastSpokenNonce) {
            lastSpokenNonce = uiState.lastReplyNonce
            if ((cfg.autoSpeakReplies || isVoiceCallMode) && ttsReady && uiState.latestAssistantSpeechText.isNotBlank()) {
                speakText(uiState.latestAssistantSpeechText)
            }
        }
    }

    // Bộ nhận dạng giọng nói Tiếng Việt trực tiếp (SpeechRecognizer)
    var speechRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    DisposableEffect(context) {
        onDispose {
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
    }

    fun startVoiceListeningInternal() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            Toast.makeText(context, "Máy chưa bật dịch vụ Nhận dạng giọng nói Google", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching { ttsEngine?.stop() }
        isSpeaking = false
        runCatching { speechRecognizer?.destroy() }
        val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull() ?: return
        speechRecognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                mainHandler.post {
                    isListening = true
                    liveVoiceCaption = "Lily đang lắng nghe bạn nói..."
                }
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                mainHandler.post {
                    isListening = false
                    liveVoiceCaption = "Đang xử lý giọng nói..."
                }
            }
            override fun onError(error: Int) {
                mainHandler.post {
                    isListening = false
                    liveVoiceCaption = "Chưa nghe rõ — chạm lại Micro để nói"
                }
            }
            override fun onResults(results: Bundle?) {
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                mainHandler.post {
                    isListening = false
                    if (spoken.isNotBlank()) {
                        liveVoiceCaption = "\"$spoken\""
                        LilyAiBoxEngine.sendUserMessage(context, quickActions, spoken)
                    } else {
                        liveVoiceCaption = "Chạm vòng tròn Lily để nói tiếp"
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
            Toast.makeText(context, "Không thể mở Micro lúc này", Toast.LENGTH_SHORT).show()
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startVoiceListeningInternal()
        } else {
            Toast.makeText(context, "Cấp quyền Micro để nói chuyện trực tiếp với Lily AI Box", Toast.LENGTH_SHORT).show()
        }
    }

    fun toggleVoiceInput() {
        if (isListening) {
            runCatching { speechRecognizer?.stopListening() }
            isListening = false
            return
        }
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            startVoiceListeningInternal()
        } else {
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val orbMood = when {
        isListening -> LilyOrbMood.LISTENING
        uiState.isThinking -> LilyOrbMood.THINKING
        isSpeaking -> LilyOrbMood.SPEAKING
        else -> LilyOrbMood.IDLE
    }

    val listState = rememberLazyListState()
    LaunchedEffect(uiState.messages.size) {
        if (uiState.messages.isNotEmpty() && !isVoiceCallMode && !showSettingsSheet) {
            runCatching { listState.animateScrollToItem(uiState.messages.lastIndex) }
        }
    }

    val bgBrush = Brush.verticalGradient(listOf(Color(0xFF090B16), Color(0xFF121026), Color(0xFF0A1220)))
    val cardBg = Color(0xFF15192B)
    val cardBorder = Color(0x33A78BFA)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bgBrush)
            .then(
                if (isCompactCover) Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                else Modifier.statusBarsPadding().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)
            ),
        verticalArrangement = Arrangement.spacedBy(if (isCompactCover) 6.dp else 9.dp)
    ) {
        // 1. THANH TIÊU ĐỀ LILY AI BOX (Quả cầu Lily phát sáng + Chuyển Chat / Gọi thoại + Cài đặt API)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(if (isCompactCover) 18.dp else 22.dp))
                .background(cardBg)
                .border(1.dp, cardBorder, RoundedCornerShape(if (isCompactCover) 18.dp else 22.dp))
                .padding(horizontal = if (isCompactCover) 8.dp else 11.dp, vertical = if (isCompactCover) 6.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(if (isCompactCover) 30.dp else 36.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF1F2640))
                        .clickable {
                            if (showSettingsSheet) showSettingsSheet = false
                            else onClose()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Quay lại",
                        tint = Color.White,
                        modifier = Modifier.size(if (isCompactCover) 17.dp else 19.dp)
                    )
                }

                LilyAnimatedOrb(mood = orbMood, size = if (isCompactCover) 30.dp else 36.dp)

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            text = "Lily AI Box",
                            fontSize = if (isCompactCover) 13.sp else 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            maxLines = 1
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (cfg.provider == LilyAiProvider.BUILT_IN_FREE) Color(0xFF059669)
                                    else Color(0xFF7C3AED)
                                )
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = if (cfg.provider == LilyAiProvider.BUILT_IN_FREE) "Free" else cfg.provider.label.substringBefore(" "),
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                    Text(
                        text = when (orbMood) {
                            LilyOrbMood.LISTENING -> "Đang nghe bạn nói..."
                            LilyOrbMood.THINKING -> "Lily đang suy nghĩ..."
                            LilyOrbMood.SPEAKING -> "Lily đang trả lời..."
                            LilyOrbMood.IDLE -> cfg.persona.title
                        },
                        fontSize = if (isCompactCover) 9.sp else 10.5.sp,
                        color = Color(0xFFA5B4FC),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                // Nút chuyển chế độ Gọi thoại Lily / Chatbox
                Box(
                    modifier = Modifier
                        .size(if (isCompactCover) 30.dp else 36.dp)
                        .clip(CircleShape)
                        .background(if (isVoiceCallMode) Color(0xFFEC4899) else Color(0xFF232B45))
                        .clickable {
                            showSettingsSheet = false
                            isVoiceCallMode = !isVoiceCallMode
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (isVoiceCallMode) Icons.Outlined.ChatBubbleOutline else Icons.Outlined.GraphicEq,
                        contentDescription = "Chế độ gọi thoại Lily",
                        tint = Color.White,
                        modifier = Modifier.size(if (isCompactCover) 16.dp else 18.dp)
                    )
                }
                // Nút Cài đặt API & Bộ nhớ Lily
                Box(
                    modifier = Modifier
                        .size(if (isCompactCover) 30.dp else 36.dp)
                        .clip(CircleShape)
                        .background(if (showSettingsSheet) Color(0xFF7C3AED) else Color(0xFF232B45))
                        .clickable { showSettingsSheet = !showSettingsSheet },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.Tune,
                        contentDescription = "Cài đặt Lily AI",
                        tint = Color.White,
                        modifier = Modifier.size(if (isCompactCover) 16.dp else 18.dp)
                    )
                }
            }
        }

        // 2. NỘI DUNG CHÍNH: CÀI ĐẶT / GỌI THOẠI LILY / CHATBOX HỘI THOẠI
        when {
            showSettingsSheet -> {
                LilySettingsAndMemoryPanel(
                    config = cfg,
                    memories = uiState.memories,
                    isCompactCover = isCompactCover,
                    onSaveConfig = { updated ->
                        LilyAiBoxEngine.updateConfig(context, updated)
                        Toast.makeText(context, "Đã lưu cấu hình Lily AI Box!", Toast.LENGTH_SHORT).show()
                        showSettingsSheet = false
                    },
                    onDeleteMemory = { LilyAiBoxEngine.deleteMemory(context, it) },
                    onClearHistory = {
                        LilyAiBoxEngine.clearHistory(context)
                        Toast.makeText(context, "Đã làm mới hội thoại Lily", Toast.LENGTH_SHORT).show()
                        showSettingsSheet = false
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
            }

            isVoiceCallMode -> {
                val latestBotMsg = uiState.messages.lastOrNull { !it.isUser }?.text.orEmpty()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0xFF0E1224))
                        .border(1.dp, Color(0x44A78BFA), RoundedCornerShape(24.dp))
                        .padding(if (isCompactCover) 10.dp else 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "CHẾ ĐỘ GỌI THOẠI LILY AI BOX",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        color = Color(0xFFC4B5FD),
                        letterSpacing = 1.sp
                    )

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { toggleVoiceInput() }
                                .padding(6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            LilyAnimatedOrb(
                                mood = orbMood,
                                size = if (isCompactCover) 110.dp else 156.dp
                            )
                        }
                        Text(
                            text = liveVoiceCaption,
                            fontSize = if (isCompactCover) 11.sp else 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (latestBotMsg.isNotBlank()) {
                            Text(
                                text = LilyAiBoxEngine.stripMarkdownForVoice(latestBotMsg),
                                fontSize = if (isCompactCover) 10.sp else 12.sp,
                                color = Color(0xFFCBD5E1),
                                textAlign = TextAlign.Center,
                                maxLines = if (isCompactCover) 3 else 5,
                                overflow = TextOverflow.Ellipsis,
                                lineHeight = 16.sp
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(if (isSpeaking) Color(0xFFEF4444) else Color(0xFF1E293B))
                                .clickable {
                                    if (isSpeaking) {
                                        runCatching { ttsEngine?.stop() }
                                        isSpeaking = false
                                    } else if (latestBotMsg.isNotBlank()) {
                                        speakText(latestBotMsg)
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (isSpeaking) Icons.Outlined.Stop else Icons.Outlined.VolumeUp,
                                contentDescription = "Loa",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(if (isCompactCover) 54.dp else 64.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        if (isListening) listOf(Color(0xFFEF4444), Color(0xFFEC4899))
                                        else listOf(Color(0xFF7C3AED), Color(0xFF06B6D4))
                                    )
                                )
                                .clickable { toggleVoiceInput() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (isListening) Icons.Outlined.MicOff else Icons.Outlined.Mic,
                                contentDescription = "Nói với Lily",
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF1E293B))
                                .clickable { isVoiceCallMode = false },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Outlined.Keyboard, "Nhắn tin", tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                    }
                }
            }

            else -> {
                // Hàng chọn tính cách Lily (Persona pills)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LilyPersona.entries.forEach { p ->
                        val sel = cfg.persona == p
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (sel) Brush.horizontalGradient(listOf(Color(0xFF7C3AED), Color(0xFF2563EB)))
                                    else Brush.horizontalGradient(listOf(cardBg, cardBg))
                                )
                                .border(1.dp, if (sel) Color(0x88C4B5FD) else Color(0x28FFFFFF), RoundedCornerShape(12.dp))
                                .clickable { LilyAiBoxEngine.updateConfig(context, cfg.copy(persona = p)) }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = p.shortTitle,
                                fontSize = if (isCompactCover) 9.5.sp else 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (sel) Color.White else Color(0xFFCBD5E1)
                            )
                        }
                    }
                }

                // Danh sách tin nhắn trò chuyện Lily AI Box
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    items(uiState.messages, key = { it.id }) { msg ->
                        LilyMessageBubble(
                            message = msg,
                            isCompactCover = isCompactCover,
                            onSpeak = { speakText(msg.text) }
                        )
                    }
                    if (uiState.isThinking) {
                        item(key = "lily_thinking") {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0xFF1A2038))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                LilyAnimatedOrb(mood = LilyOrbMood.THINKING, size = 20.dp)
                                Text("Lily đang trả lời...", fontSize = 11.5.sp, color = Color(0xFFC4B5FD))
                            }
                        }
                    }
                }

                // Gợi ý lệnh nhanh 1 chạm (Điều khiển máy, luật giao thông, ghi nhớ, giải trí)
                val quickPrompts = remember {
                    listOf(
                        "Bật đèn pin",
                        "Mấy giờ & pin?",
                        "Biển P.130 là gì?",
                        "Tăng âm lượng",
                        "Kể chuyện cười"
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    quickPrompts.forEach { q ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF1B223A))
                                .border(1.dp, Color(0x33A78BFA), RoundedCornerShape(12.dp))
                                .clickable { LilyAiBoxEngine.sendUserMessage(context, quickActions, q) }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            Text(q, fontSize = if (isCompactCover) 9.5.sp else 10.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFE2E8F0))
                        }
                    }
                }

                // Thanh nhập tin nhắn + nút Micro nói chuyện + nút Gửi
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFF171D33))
                        .border(1.dp, Color(0x44A78BFA), RoundedCornerShape(22.dp))
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(if (isCompactCover) 32.dp else 36.dp)
                            .clip(CircleShape)
                            .background(if (isListening) Color(0xFFEF4444) else Color(0xFF283152))
                            .clickable { toggleVoiceInput() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (isListening) Icons.Outlined.MicOff else Icons.Outlined.Mic,
                            contentDescription = "Nói giọng nói",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        if (inputText.isBlank()) {
                            Text(
                                text = if (isListening) "Đang nghe..." else "Nhắn cho Lily AI Box...",
                                fontSize = if (isCompactCover) 11.sp else 12.5.sp,
                                color = Color(0xFF94A3B8),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = inputText,
                            onValueChange = { inputText = it },
                            singleLine = true,
                            textStyle = TextStyle(color = Color.White, fontSize = if (isCompactCover) 11.5.sp else 13.sp),
                            cursorBrush = SolidColor(Color(0xFFA78BFA)),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(if (isCompactCover) 32.dp else 36.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(listOf(Color(0xFF7C3AED), Color(0xFF06B6D4)))
                            )
                            .clickable {
                                val msg = inputText.trim()
                                if (msg.isNotBlank()) {
                                    inputText = ""
                                    LilyAiBoxEngine.sendUserMessage(context, quickActions, msg)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Send, "Gửi", tint = Color.White, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun LilyAnimatedOrb(
    mood: LilyOrbMood,
    size: Dp
) {
    val inf = rememberInfiniteTransition(label = "lily_orb_anim")
    val pulse by inf.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (mood) {
                    LilyOrbMood.LISTENING -> 520
                    LilyOrbMood.SPEAKING -> 640
                    LilyOrbMood.THINKING -> 820
                    LilyOrbMood.IDLE -> 1500
                },
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "lily_orb_pulse"
    )

    val colors = when (mood) {
        LilyOrbMood.LISTENING -> listOf(Color(0xFFF472B6), Color(0xFFEC4899), Color(0xFF9D174D))
        LilyOrbMood.THINKING -> listOf(Color(0xFF38BDF8), Color(0xFF818CF8), Color(0xFF4F46E5))
        LilyOrbMood.SPEAKING -> listOf(Color(0xFF34D399), Color(0xFF06B6D4), Color(0xFF2563EB))
        LilyOrbMood.IDLE -> listOf(Color(0xFFC084FC), Color(0xFF7C3AED), Color(0xFF0284C7))
    }

    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        if (w <= 1f || h <= 1f) return@Canvas
        val center = Offset(w / 2f, h / 2f)
        val baseR = minOf(w, h) * 0.37f
        val glowR = (baseR * 1.32f * pulse).coerceAtLeast(2f)

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(colors[0].copy(alpha = 0.45f), Color.Transparent),
                center = center,
                radius = glowR
            ),
            radius = glowR,
            center = center
        )
        drawCircle(
            brush = Brush.linearGradient(colors),
            radius = baseR * (0.94f + (pulse - 0.88f) * 0.25f),
            center = center
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.48f),
            radius = baseR * 0.94f,
            center = center,
            style = Stroke(width = (w * 0.04f).coerceAtLeast(1.2f))
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.65f),
            radius = baseR * 0.24f,
            center = Offset(center.x - baseR * 0.28f, center.y - baseR * 0.28f)
        )
    }
}

@Composable
private fun LilyMessageBubble(
    message: LilyChatMessage,
    isCompactCover: Boolean,
    onSpeak: () -> Unit
) {
    val timeLabel = remember(message.timestampMs) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(message.timestampMs))
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.isUser) Arrangement.End else Arrangement.Start
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = if (isCompactCover) 245.dp else 310.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 18.dp,
                        topEnd = 18.dp,
                        bottomStart = if (message.isUser) 18.dp else 5.dp,
                        bottomEnd = if (message.isUser) 5.dp else 18.dp
                    )
                )
                .background(
                    if (message.isUser) Brush.linearGradient(listOf(Color(0xFF4F46E5), Color(0xFF2563EB)))
                    else Brush.linearGradient(listOf(Color(0xFF192138), Color(0xFF141B2E)))
                )
                .border(
                    width = 1.dp,
                    color = if (message.isUser) Color(0x44FFFFFF) else Color(0x30A78BFA),
                    shape = RoundedCornerShape(
                        topStart = 18.dp,
                        topEnd = 18.dp,
                        bottomStart = if (message.isUser) 18.dp else 5.dp,
                        bottomEnd = if (message.isUser) 5.dp else 18.dp
                    )
                )
                .padding(horizontal = 11.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (!message.isUser && !message.skillTag.isNullOrBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = message.skillTag,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFFC4B5FD)
                    )
                    Icon(
                        Icons.Outlined.VolumeUp,
                        contentDescription = "Đọc tin nhắn",
                        tint = Color(0xFF94A3B8),
                        modifier = Modifier
                            .size(15.dp)
                            .clickable(onClick = onSpeak)
                    )
                }
            }
            Text(
                text = message.text.replace("**", ""),
                fontSize = if (isCompactCover) 11.sp else 12.5.sp,
                color = Color.White,
                lineHeight = if (isCompactCover) 15.sp else 18.sp
            )
            Text(
                text = timeLabel,
                fontSize = 8.5.sp,
                color = Color(0x99E2E8F0),
                modifier = Modifier.align(Alignment.End)
            )
        }
    }
}

@Composable
private fun LilySettingsAndMemoryPanel(
    config: LilyAiConfig,
    memories: List<com.flipafk.hub.ai.LilyMemoryNote>,
    isCompactCover: Boolean,
    onSaveConfig: (LilyAiConfig) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    var provider by remember(config) { mutableStateOf(config.provider) }
    var apiKey by remember(config) { mutableStateOf(config.apiKey) }
    var baseUrl by remember(config) { mutableStateOf(config.customBaseUrl) }
    var model by remember(config) { mutableStateOf(config.customModel) }
    var nickname by remember(config) { mutableStateOf(config.userNickname) }
    var autoSpeak by remember(config) { mutableStateOf(config.autoSpeakReplies) }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0xFF14182B))
            .border(1.dp, Color(0x33A78BFA), RoundedCornerShape(22.dp))
            .verticalScroll(rememberScrollState())
            .padding(if (isCompactCover) 10.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Cài đặt Động cơ Lily AI Box", fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)

        // Chọn nhà cung cấp AI (Miễn phí tích hợp / Gemini / OpenAI / Groq / DeepSeek / Xiaozhi Custom)
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            LilyAiProvider.entries.forEach { p ->
                val sel = provider == p
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (sel) Color(0xFF2B2254) else Color(0xFF1A2036))
                        .border(1.dp, if (sel) Color(0xFFA78BFA) else Color(0x22FFFFFF), RoundedCornerShape(14.dp))
                        .clickable { provider = p }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "${if (sel) "● " else ""}${p.label}",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(p.hint, fontSize = 9.5.sp, color = Color(0xFF94A3B8), lineHeight = 13.sp)
                }
            }
        }

        if (provider != LilyAiProvider.BUILT_IN_FREE) {
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = { Text("API Key (${provider.label.substringBefore(" ")})", color = Color(0xFFC4B5FD)) },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = model,
                onValueChange = { model = it },
                label = { Text("Model (để trống: ${provider.defaultModel})", color = Color(0xFF94A3B8)) },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
                modifier = Modifier.fillMaxWidth()
            )
            if (provider == LilyAiProvider.CUSTOM_XIAOZHI) {
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Base URL OpenAI-compatible / Xiaozhi", color = Color(0xFF94A3B8)) },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        OutlinedTextField(
            value = nickname,
            onValueChange = { nickname = it },
            label = { Text("Tên bạn muốn Lily gọi", color = Color(0xFF94A3B8)) },
            singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Tự động đọc câu trả lời (vi-VN)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            Switch(checked = autoSpeak, onCheckedChange = { autoSpeak = it })
        }

        // Bộ nhớ dài hạn cục bộ (Local-First Memory kiểu 1141413675/lily)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF1A2036))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text("Bộ nhớ cục bộ trên máy (${memories.size})", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFC4B5FD))
            if (memories.isEmpty()) {
                Text("Chưa có ghi nhớ nào. Nhắn \"Ghi nhớ ...\" để Lily lưu riêng trên máy!", fontSize = 10.sp, color = Color(0xFF94A3B8))
            } else {
                memories.forEach { mem ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("• ${mem.content}", fontSize = 10.5.sp, color = Color.White, modifier = Modifier.weight(1f))
                        Icon(
                            Icons.Outlined.DeleteOutline,
                            contentDescription = "Xóa ghi nhớ",
                            tint = Color(0xFFF87171),
                            modifier = Modifier
                                .size(17.dp)
                                .clickable { onDeleteMemory(mem.id) }
                        )
                    }
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0x33EF4444))
                    .clickable(onClick = onClearHistory)
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Xóa lịch sử", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFCA5A5))
            }
            Box(
                modifier = Modifier
                    .weight(1.4f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Brush.horizontalGradient(listOf(Color(0xFF7C3AED), Color(0xFF06B6D4))))
                    .clickable {
                        onSaveConfig(
                            config.copy(
                                provider = provider,
                                apiKey = apiKey.trim(),
                                customBaseUrl = baseUrl.trim(),
                                customModel = model.trim(),
                                userNickname = nickname.trim().ifBlank { "Bạn" },
                                autoSpeakReplies = autoSpeak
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
