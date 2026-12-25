package com.flipafk.hub.ui.ai

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.flipafk.hub.ai.AlilySecureKeyVault
import com.flipafk.hub.ai.AlilyVoiceController
import com.flipafk.hub.ai.GeminiRestClient
import com.flipafk.hub.ai.LilyAiBoxEngine
import com.flipafk.hub.ai.LilyAiConfig
import com.flipafk.hub.ai.LilyAiProvider
import com.flipafk.hub.ai.LilyChatMessage
import com.flipafk.hub.ai.LilyMemoryNote
import com.flipafk.hub.ai.LilyPersona
import com.flipafk.hub.ai.VoiceSessionState
import com.flipafk.hub.voice.VietnameseVoice
import com.flipafk.hub.voice.VoiceGender
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.ui.pixdesk.AppllamaPalette
import com.flipafk.hub.ui.pixdesk.AppllamaTheme
import com.flipafk.hub.ui.pixdesk.LocalPixPalette
import java.util.Calendar
import kotlin.math.sin
import kotlinx.coroutines.launch

private enum class LilyScreenMode { CHAT, LIVE_VOICE, SETTINGS }

/**
 * Màn Lily, dùng màu của theme đang chọn:
 * - Trò chuyện: Lily đứng chào khi chưa có tin nhắn, sau đó là các câu hỏi đáp.
 * - Nói chuyện: Lily nghe, nghĩ và trả lời bằng giọng nói, chữ hiện dần theo ([LilyStage]).
 * - Cài đặt: nhà cung cấp AI, giọng đọc và những điều Lily cần nhớ.
 */
@Composable
fun LilyAiBoxScreen(
    quickActions: QuickActionsController,
    isCompactCover: Boolean = false,
    startInLiveVoice: Boolean = false,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val palette = lilyPalette
    LaunchedEffect(context) {
        LilyAiBoxEngine.init(context)
        AlilyVoiceController.init(context)
        LilyAiBoxEngine.warmUp()
    }

    val uiState by LilyAiBoxEngine.state.collectAsState()
    val voiceState by AlilyVoiceController.state.collectAsState()
    val cfg = uiState.config

    var inputText by remember { mutableStateOf("") }
    var screenMode by remember(startInLiveVoice) {
        mutableStateOf(if (startInLiveVoice) LilyScreenMode.LIVE_VOICE else LilyScreenMode.CHAT)
    }

    val isListening = voiceState.sessionState == VoiceSessionState.LISTENING
    val isSpeaking = voiceState.sessionState == VoiceSessionState.SPEAKING
    val isProcessingVoice = voiceState.sessionState == VoiceSessionState.PROCESSING
    val speakingMessageId = voiceState.speakingMessageId
    val voiceRmsLevel = voiceState.rmsLevel
    val liveVoiceCaption = voiceState.liveCaption

    fun stopSpeaking() {
        AlilyVoiceController.stopSpeaking()
    }

    fun speakManual(text: String, msgId: String?) {
        AlilyVoiceController.speakManual(
            context = context,
            rawText = text,
            messageId = msgId,
            speechRate = cfg.voiceSpeechRate
        )
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            AlilyVoiceController.startListening(context, quickActions)
        } else {
            Toast.makeText(context, "Cấp quyền Micro để gọi thoại trực tiếp cùng Lily AI", Toast.LENGTH_SHORT).show()
        }
    }

    fun toggleVoiceInput() {
        if (isListening) {
            AlilyVoiceController.stopListening()
            return
        }
        if (isProcessingVoice || uiState.isThinking) {
            LilyAiBoxEngine.stopAnswering()
            return
        }
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            AlilyVoiceController.toggleListening(context, quickActions)
        } else {
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val orbMood = when {
        isListening -> LilyMood.LISTENING
        isProcessingVoice || uiState.isThinking -> LilyMood.THINKING
        // Tắt tự đọc thì Lily vẫn diễn đạt bằng tay trong lúc chữ hiện dần.
        isSpeaking || uiState.streamingMessageId != null -> LilyMood.SPEAKING
        else -> LilyMood.IDLE
    }

    val listState = rememberLazyListState()
    LaunchedEffect(uiState.messages.size, uiState.isThinking, screenMode) {
        if (uiState.messages.isNotEmpty() && screenMode == LilyScreenMode.CHAT) {
            // Cuộn quá đáy để thấy cuối tin nhắn dài; danh sách tự dừng ở mép dưới.
            listState.scrollToItem(uiState.messages.lastIndex, Int.MAX_VALUE / 2)
        }
    }
    // Bám theo chữ đang viết thêm, trừ khi người dùng đã kéo lên đọc phần trên.
    val writtenLength = if (uiState.streamingMessageId != null) uiState.messages.lastOrNull()?.text?.length ?: 0 else 0
    LaunchedEffect(writtenLength) {
        if (writtenLength > 0 && screenMode == LilyScreenMode.CHAT && !listState.isScrollInProgress) {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return@LaunchedEffect
            val hiddenBelow = last.offset + last.size - info.viewportEndOffset
            if (last.index == info.totalItemsCount - 1 && hiddenBelow < info.viewportSize.height / 3) {
                listState.scrollBy(hiddenBelow.toFloat().coerceAtLeast(0f))
            }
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
            .background(palette.surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (isCompactCover) Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                    else Modifier.statusBarsPadding().navigationBarsPadding().padding(horizontal = 13.dp, vertical = 8.dp)
                ),
            verticalArrangement = Arrangement.spacedBy(if (isCompactCover) 6.dp else 10.dp)
        ) {
            LilyHeaderBar(
                config = cfg,
                orbMood = orbMood,
                screenMode = screenMode,
                hasMessages = uiState.messages.isNotEmpty(),
                isCompactCover = isCompactCover,
                onBack = {
                    if (screenMode != LilyScreenMode.CHAT) {
                        screenMode = LilyScreenMode.CHAT
                    } else {
                        AlilyVoiceController.stopAll()
                        onClose()
                    }
                },
                onNewChat = {
                    AlilyVoiceController.stopAll()
                    LilyAiBoxEngine.clearHistory(context)
                },
                onToggleSettings = {
                    screenMode = if (screenMode == LilyScreenMode.SETTINGS) LilyScreenMode.CHAT else LilyScreenMode.SETTINGS
                }
            )

            // Lệnh hệ thống chỉ chạy sau khi người dùng xác nhận.
            uiState.pendingToolAction?.let { pending ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(palette.lensCard)
                        .border(1.5.dp, palette.warning, RoundedCornerShape(20.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("Cho phép: ${pending.title}?", fontSize = if (isCompactCover) 13.sp else 15.sp, fontWeight = FontWeight.Bold, color = palette.labelPrimary)
                    Text(pending.detail, fontSize = if (isCompactCover) 11.5.sp else 13.sp, color = palette.labelSecondary, lineHeight = 17.sp)
                    Text(pending.adbPreview, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = palette.labelTertiary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LilyWideButton("Từ chối", Modifier.weight(1f), primary = false) { LilyAiBoxEngine.confirmPendingToolAction(context, quickActions, false) }
                        LilyWideButton("Cho phép", Modifier.weight(1f)) { LilyAiBoxEngine.confirmPendingToolAction(context, quickActions, true) }
                    }
                }
            }

            AnimatedContent(
                targetState = screenMode,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(130)) },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                label = "lily_screen_mode"
            ) { mode ->
                when (mode) {
                    LilyScreenMode.SETTINGS -> {
                        LilySettings(
                            config = cfg,
                            memories = uiState.memories,
                            isCompactCover = isCompactCover,
                            onSaveConfig = { updated ->
                                LilyAiBoxEngine.updateConfig(context, updated)
                                Toast.makeText(context, "Đã lưu cài đặt Lily", Toast.LENGTH_SHORT).show()
                                screenMode = LilyScreenMode.CHAT
                            },
                            onAddMemory = { note ->
                                LilyAiBoxEngine.addManualMemory(context, note)
                                Toast.makeText(context, "Đã lưu vào điều Lily ghi nhớ", Toast.LENGTH_SHORT).show()
                            },
                            onDeleteMemory = { LilyAiBoxEngine.deleteMemory(context, it) },
                            onClearHistory = {
                                AlilyVoiceController.stopAll()
                                LilyAiBoxEngine.clearHistory(context)
                                Toast.makeText(context, "Đã bắt đầu cuộc trò chuyện mới", Toast.LENGTH_SHORT).show()
                                screenMode = LilyScreenMode.CHAT
                            }
                        )
                    }

                    LilyScreenMode.LIVE_VOICE -> {
                        val latestBotMsg = uiState.messages.lastOrNull { !it.isUser }
                        LilyStage(
                            sessionState = voiceState.sessionState,
                            mood = orbMood,
                            voicing = voiceState.isVoicing,
                            inputLevel = voiceRmsLevel,
                            caption = liveVoiceCaption,
                            replyText = if (uiState.isThinking) "" else latestBotMsg?.text.orEmpty(),
                            replyIsGrowing = uiState.streamingMessageId != null,
                            isCompactCover = isCompactCover,
                            onToggleMic = { toggleVoiceInput() },
                            onToggleSpeak = {
                                if (isSpeaking) stopSpeaking()
                                else if (latestBotMsg != null) speakManual(latestBotMsg.text, latestBotMsg.id)
                            },
                            onSwitchToChat = { screenMode = LilyScreenMode.CHAT }
                        )
                    }

                    LilyScreenMode.CHAT -> {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(if (isCompactCover) 6.dp else 8.dp)
                        ) {
                            LilyPersonaStrip(
                                selected = cfg.persona,
                                isCompactCover = isCompactCover,
                                onSelect = { p -> LilyAiBoxEngine.updateConfig(context, cfg.copy(persona = p)) }
                            )

                            if (uiState.messages.isEmpty()) {
                                LilyWelcome(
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
                                LilyBesideMessages(
                                    mood = orbMood,
                                    voicing = voiceState.isVoicing,
                                    inputLevel = voiceRmsLevel,
                                    isCompactCover = isCompactCover,
                                    onTalk = { toggleVoiceInput() },
                                    modifier = Modifier.weight(1f).fillMaxWidth()
                                ) {
                                    LazyColumn(
                                        state = listState,
                                        modifier = Modifier.fillMaxSize(),
                                        verticalArrangement = Arrangement.spacedBy(if (isCompactCover) 8.dp else 12.dp),
                                        contentPadding = PaddingValues(vertical = 4.dp)
                                    ) {
                                        items(uiState.messages, key = { it.id }) { msg ->
                                            val isThisSpeaking = isSpeaking && speakingMessageId == msg.id
                                            val isLastBot = !msg.isUser && msg.id == uiState.messages.lastOrNull { !it.isUser }?.id
                                            LilyMessageBubble(
                                                message = msg,
                                                isCompactCover = isCompactCover,
                                                isSpeakingThis = isThisSpeaking,
                                                isWriting = msg.id == uiState.streamingMessageId,
                                                showRegenerate = isLastBot && !uiState.isAnswering,
                                                onToggleSpeak = {
                                                    if (isThisSpeaking) stopSpeaking()
                                                    else speakManual(msg.text, msg.id)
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
                                                LilyThinkingRow(isCompactCover = isCompactCover)
                                            }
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
                                        LilyChip(q, isCompactCover = false) {
                                            if (q.endsWith("...")) inputText = "Ghi nhớ " else LilyAiBoxEngine.sendUserMessage(context, quickActions, q)
                                        }
                                    }
                                }
                            }

                            LilyComposerBar(
                                value = inputText,
                                onValueChange = { inputText = it },
                                isListening = isListening,
                                isAnswering = uiState.isAnswering,
                                isCompactCover = isCompactCover,
                                onMicClick = { toggleVoiceInput() },
                                onLiveVoiceClick = {
                                    screenMode = LilyScreenMode.LIVE_VOICE
                                    toggleVoiceInput()
                                },
                                onStop = { LilyAiBoxEngine.stopAnswering() },
                                onSend = {
                                    val msg = inputText.trim()
                                    if (msg.isNotBlank()) {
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

/** Bảng màu của theme đang dùng, cùng nguồn với các màn khác của Pixdesk. */
internal val lilyPalette: AppllamaPalette
    @Composable @ReadOnlyComposable get() = LocalPixPalette.current ?: AppllamaTheme.Night

@Composable
private fun LilyHeaderButton(icon: ImageVector, label: String, isCompactCover: Boolean, selected: Boolean = false, onClick: () -> Unit) {
    val palette = lilyPalette
    Box(
        modifier = Modifier
            .size(if (isCompactCover) 36.dp else 42.dp)
            .clip(CircleShape)
            .background(if (selected) palette.accent else palette.lensCard)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, label, tint = if (selected) palette.accentInk else palette.labelPrimary, modifier = Modifier.size(if (isCompactCover) 18.dp else 20.dp))
    }
}

/** Quay lại · Lily đang làm gì · Cuộc trò chuyện mới · Cài đặt. */
@Composable
private fun LilyHeaderBar(
    config: LilyAiConfig,
    orbMood: LilyMood,
    screenMode: LilyScreenMode,
    hasMessages: Boolean,
    isCompactCover: Boolean,
    onBack: () -> Unit,
    onNewChat: () -> Unit,
    onToggleSettings: () -> Unit
) {
    val palette = lilyPalette
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = if (isCompactCover) 2.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (isCompactCover) 8.dp else 10.dp)
    ) {
        LilyHeaderButton(Icons.AutoMirrored.Outlined.ArrowBack, "Quay lại", isCompactCover, onClick = onBack)
        LilyAvatar(size = if (isCompactCover) 34.dp else 42.dp, ring = palette.hairlineStrong)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (screenMode == LilyScreenMode.SETTINGS) "Cài đặt Lily" else "Lily",
                fontSize = if (isCompactCover) 14.sp else 17.sp,
                fontWeight = FontWeight.Bold,
                color = palette.labelPrimary,
                maxLines = 1
            )
            Text(
                text = when (orbMood) {
                    LilyMood.LISTENING -> "Đang nghe bạn"
                    LilyMood.THINKING -> "Đang nghĩ"
                    LilyMood.SPEAKING -> "Đang trả lời"
                    LilyMood.IDLE -> config.persona.title
                },
                fontSize = if (isCompactCover) 11.sp else 12.5.sp,
                color = if (orbMood == LilyMood.IDLE) palette.labelTertiary else palette.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (hasMessages && screenMode == LilyScreenMode.CHAT) {
            LilyHeaderButton(Icons.Outlined.Add, "Cuộc trò chuyện mới", isCompactCover, onClick = onNewChat)
        }
        LilyHeaderButton(Icons.Outlined.Tune, "Cài đặt Lily AI", isCompactCover, selected = screenMode == LilyScreenMode.SETTINGS, onClick = onToggleSettings)
    }
}

@Composable
private fun LilyChip(text: String, isCompactCover: Boolean, selected: Boolean = false, icon: ImageVector? = null, onClick: () -> Unit) {
    val palette = lilyPalette
    val ink = if (selected) palette.accentInk else palette.labelSecondary
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) palette.accent else palette.lensCard)
            .clickable(onClick = onClick)
            .padding(horizontal = if (isCompactCover) 11.dp else 14.dp, vertical = if (isCompactCover) 7.dp else 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(if (isCompactCover) 14.dp else 16.dp))
        Text(text, fontSize = if (isCompactCover) 11.5.sp else 13.sp, fontWeight = FontWeight.Medium, color = ink, maxLines = 1)
    }
}

@Composable
private fun LilyPersonaStrip(
    selected: LilyPersona,
    isCompactCover: Boolean,
    onSelect: (LilyPersona) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        LilyPersona.entries.forEach { persona ->
            val icon = when (persona) {
                LilyPersona.COMPANION -> Icons.Outlined.AutoAwesome
                LilyPersona.COPILOT -> Icons.Outlined.DirectionsCar
                LilyPersona.ENGLISH -> Icons.Outlined.Translate
                LilyPersona.EXPERT -> Icons.Outlined.WorkOutline
            }
            LilyChip(persona.shortTitle, isCompactCover, selected == persona, icon) { onSelect(persona) }
        }
    }
}

/** Lily đứng chào; chạm vào Lily để nói chuyện, hoặc chọn một câu hỏi mẫu. */
@Composable
private fun LilyWelcome(
    config: LilyAiConfig,
    memoryCount: Int,
    orbMood: LilyMood,
    isCompactCover: Boolean,
    onPromptClick: (String) -> Unit,
    onOpenLiveVoice: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = lilyPalette
    val greeting = remember(config.userNickname) {
        val period = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..10 -> "Chào buổi sáng"
            in 11..13 -> "Chào buổi trưa"
            in 14..17 -> "Chào buổi chiều"
            else -> "Chào buổi tối"
        }
        "$period, ${config.userNickname}"
    }
    val starters = listOfNotNull(
        "Mấy giờ & pin?",
        "Bật đèn pin",
        "Biển P.130 là gì?",
        "Lily đã nhớ gì về tôi?".takeIf { memoryCount > 0 }
    )
    val greetingText: @Composable (TextAlign) -> Unit = { align ->
        Text(
            text = greeting,
            fontSize = if (isCompactCover) 17.sp else 22.sp,
            fontWeight = FontWeight.Bold,
            color = palette.labelPrimary,
            textAlign = align
        )
        Text(
            text = "Chạm vào Lily để nói chuyện, hoặc nhắn bên dưới.",
            fontSize = if (isCompactCover) 12.sp else 14.sp,
            color = palette.labelSecondary,
            textAlign = align,
            lineHeight = if (isCompactCover) 16.sp else 19.sp
        )
    }
    val talkToLily = Modifier.clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClickLabel = "Nói chuyện với Lily",
        onClick = onOpenLiveVoice
    )
    if (isCompactCover) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LilyCharacter(orbMood, talkToLily.weight(0.42f).fillMaxHeight(), LilyFraming.HALF)
            Column(Modifier.weight(0.58f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                greetingText(TextAlign.Start)
                starters.take(3).forEach { LilyChip(it, isCompactCover = true) { onPromptClick(it) } }
            }
        }
    } else {
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LilyMoonBackdrop(Modifier.fillMaxSize())
                LilyCharacter(orbMood, talkToLily.fillMaxSize())
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                greetingText(TextAlign.Center)
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
            ) {
                starters.forEach { LilyChip(it, isCompactCover = false) { onPromptClick(it) } }
            }
        }
    }
}

/** Lily đứng cùng tin nhắn: bên trên khi màn cao, bên trái khi màn ngoài hoặc màn ngang. Đang gõ phím thì nhường chỗ. */
@Composable
private fun LilyBesideMessages(
    mood: LilyMood,
    voicing: Boolean,
    inputLevel: Float,
    isCompactCover: Boolean,
    onTalk: () -> Unit,
    modifier: Modifier = Modifier,
    messages: @Composable () -> Unit
) {
    val palette = lilyPalette
    val isTyping = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val lily: @Composable (Modifier) -> Unit = { place ->
        Box(
            place
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.verticalGradient(listOf(palette.surfaceRaised, palette.surface)))
                .clickable(onClickLabel = "Nói với Lily", onClick = onTalk)
        ) {
            LilyMoonBackdrop(Modifier.fillMaxSize())
            LilyCharacter(mood, Modifier.fillMaxSize().padding(top = 6.dp), LilyFraming.HALF, voicing, inputLevel)
        }
    }
    BoxWithConstraints(modifier) {
        when {
            isCompactCover || maxWidth > maxHeight -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                lily(Modifier.weight(if (isCompactCover) 0.36f else 0.30f).fillMaxHeight())
                Box(Modifier.weight(if (isCompactCover) 0.64f else 0.70f)) { messages() }
            }
            isTyping || maxHeight < 360.dp -> messages()
            else -> {
                val lilyHeight = maxHeight * 0.42f
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    lily(Modifier.fillMaxWidth().height(lilyHeight))
                    Box(Modifier.weight(1f)) { messages() }
                }
            }
        }
    }
}

@Composable
private fun LilyMessageBubble(
    message: LilyChatMessage,
    isCompactCover: Boolean,
    isSpeakingThis: Boolean,
    isWriting: Boolean,
    showRegenerate: Boolean,
    onToggleSpeak: () -> Unit,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit
) {
    val palette = lilyPalette
    val textSize = if (isCompactCover) 13.sp else 15.sp
    val lineHeight = if (isCompactCover) 18.sp else 22.sp
    val inner = Modifier.padding(horizontal = if (isCompactCover) 12.dp else 15.dp, vertical = if (isCompactCover) 9.dp else 12.dp)
    if (message.isUser) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text(
                text = message.text,
                modifier = Modifier
                    .widthIn(max = if (isCompactCover) 235.dp else 300.dp)
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp))
                    .background(palette.accent)
                    .then(inner),
                fontSize = textSize,
                lineHeight = lineHeight,
                color = palette.accentInk
            )
        }
        return
    }
    val formattedText = remember(message.text, isWriting) {
        parseLilyMarkdown(if (isWriting) message.text + " ▍" else message.text)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp))
            .background(palette.lensCard)
            .then(inner),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(text = formattedText, fontSize = textSize, color = palette.labelPrimary, lineHeight = lineHeight)
        // Thanh thao tác chỉ hiện khi câu trả lời đã viết xong.
        if (!isWriting) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LilyMessageAction(if (isSpeakingThis) Icons.Outlined.Stop else Icons.Outlined.VolumeUp, if (isSpeakingThis) "Dừng" else "Nghe", isSpeakingThis, onToggleSpeak)
            LilyMessageAction(Icons.Outlined.ContentCopy, "Chép", false, onCopy, iconOnly = isCompactCover)
            if (showRegenerate) LilyMessageAction(Icons.Outlined.Refresh, "Thử lại", false, onRegenerate, iconOnly = isCompactCover)
            Spacer(Modifier.weight(1f))
            message.skillTag?.takeIf { it.isNotBlank() && !isCompactCover }?.let {
                Text(it, fontSize = 11.sp, color = palette.labelTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun LilyMessageAction(icon: ImageVector, label: String, highlighted: Boolean, onClick: () -> Unit, iconOnly: Boolean = false) {
    val palette = lilyPalette
    val ink = if (highlighted) palette.accentInk else palette.labelSecondary
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (highlighted) palette.accent else palette.field)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(icon, contentDescription = label.takeIf { iconOnly }, tint = ink, modifier = Modifier.size(if (iconOnly) 16.dp else 14.dp))
        if (!iconOnly) Text(text = label, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = ink, maxLines = 1)
    }
}

@Composable
private fun LilyThinkingRow(isCompactCover: Boolean) {
    val palette = lilyPalette
    val inf = rememberInfiniteTransition(label = "lily_dots")
    val phase by inf.animateFloat(
        initialValue = 0f,
        targetValue = 6.28318f,
        animationSpec = infiniteRepeatable(tween(1050, easing = LinearEasing)),
        label = "lily_dots_phase"
    )
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp))
            .background(palette.lensCard)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        for (i in 0..2) {
            val wave = ((sin(phase - i * 1.1f) + 1f) * 0.5f).coerceIn(0f, 1f)
            Box(
                Modifier
                    .size(7.dp)
                    .graphicsLayer { val s = 0.7f + wave * 0.3f; scaleX = s; scaleY = s; alpha = 0.4f + wave * 0.6f }
                    .clip(CircleShape)
                    .background(palette.accent)
            )
        }
        Spacer(Modifier.width(4.dp))
        Text("Lily đang nghĩ", fontSize = if (isCompactCover) 12.sp else 13.sp, color = palette.labelSecondary)
    }
}

/** Ô nhập: micro để đọc thay cho gõ, nút bên phải là nói chuyện, gửi hoặc dừng tùy lúc. */
@Composable
private fun LilyComposerBar(
    value: String,
    onValueChange: (String) -> Unit,
    isListening: Boolean,
    isAnswering: Boolean,
    isCompactCover: Boolean,
    onMicClick: () -> Unit,
    onLiveVoiceClick: () -> Unit,
    onStop: () -> Unit,
    onSend: () -> Unit
) {
    val palette = lilyPalette
    val textSize = if (isCompactCover) 13.sp else 15.sp
    val button = if (isCompactCover) 36.dp else 42.dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(palette.lensCard)
            .border(1.dp, if (isListening) palette.accent else palette.hairlineStrong, RoundedCornerShape(26.dp))
            .padding(if (isCompactCover) 4.dp else 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            Modifier.size(button).clip(CircleShape).background(if (isListening) palette.accent else palette.field).clickable(onClick = onMicClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (isListening) Icons.Outlined.MicOff else Icons.Outlined.Mic,
                contentDescription = "Nhập giọng nói",
                tint = if (isListening) palette.accentInk else palette.labelPrimary,
                modifier = Modifier.size(20.dp)
            )
        }
        Box(modifier = Modifier.weight(1f)) {
            if (value.isBlank()) {
                Text(
                    text = if (isListening) "Đang nghe bạn nói" else "Hỏi Lily",
                    fontSize = textSize,
                    color = palette.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                maxLines = 3,
                textStyle = TextStyle(color = palette.labelPrimary, fontSize = textSize),
                cursorBrush = SolidColor(palette.accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
        val (icon, label, action) = when {
            value.isNotBlank() -> Triple(Icons.AutoMirrored.Outlined.Send, "Gửi", onSend)
            isAnswering -> Triple(Icons.Outlined.Stop, "Dừng trả lời", onStop)
            else -> Triple(Icons.Outlined.GraphicEq, "Nói chuyện với Lily", onLiveVoiceClick)
        }
        Box(
            Modifier.size(button).clip(CircleShape).background(palette.accent).clickable(onClick = action),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = palette.accentInk, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun LilyWideButton(text: String, modifier: Modifier = Modifier, primary: Boolean = true, enabled: Boolean = true, onClick: () -> Unit) {
    val palette = lilyPalette
    Box(
        modifier
            .clip(CircleShape)
            .background(if (primary) palette.accent else palette.surfaceRaised)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (primary) palette.accentInk else palette.labelPrimary, maxLines = 1)
    }
}

/** Cài đặt của Lily. Phần ít dùng nằm trong "Nâng cao". */
@Composable
private fun LilySettings(
    config: LilyAiConfig,
    memories: List<LilyMemoryNote>,
    isCompactCover: Boolean,
    onSaveConfig: (LilyAiConfig) -> Unit,
    onAddMemory: (String) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onClearHistory: () -> Unit
) {
    val palette = lilyPalette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var draft by remember(config) { mutableStateOf(config) }
    var showApiKey by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var verifyResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var discoveredModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var showAdvanced by remember { mutableStateOf(false) }
    var newMemory by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            LilySettingsGroup("Nguồn trả lời") {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LilyAiProvider.entries.forEach { p ->
                        LilyChoice(p.shortName(), draft.provider == p) {
                            draft = draft.copy(provider = p)
                            verifyResult = null
                        }
                    }
                }
                Text(draft.provider.hint, fontSize = 12.5.sp, lineHeight = 17.sp, color = palette.labelTertiary)

                if (draft.provider != LilyAiProvider.BUILT_IN_FREE) {
                    LilyField(
                        label = "Khóa AI, được mã hóa và chỉ lưu trên máy này",
                        value = draft.apiKey,
                        onValueChange = {
                            draft = draft.copy(apiKey = it)
                            verifyResult = null
                        },
                        placeholder = "Dán khóa vào đây",
                        isSecret = !showApiKey,
                        trailingIcon = if (showApiKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        onTrailingClick = { showApiKey = !showApiKey }
                    )
                }
                if (draft.provider == LilyAiProvider.GEMINI) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LilyWideButton("Lấy khóa miễn phí", Modifier.weight(1f), primary = false) { AlilySecureKeyVault.openGoogleAiStudio(context) }
                        LilyWideButton(
                            if (verifying) "Đang kiểm tra" else "Kiểm tra khóa",
                            Modifier.weight(1f),
                            primary = false,
                            enabled = !verifying && draft.apiKey.isNotBlank()
                        ) {
                            verifying = true
                            verifyResult = null
                            scope.launch {
                                val diagnosis = GeminiRestClient.testApiConnection(
                                    context = context,
                                    rawApiKey = draft.apiKey,
                                    requestedModel = draft.customModel.ifBlank { GeminiRestClient.DEFAULT_GEMINI_MODEL },
                                    cloudProjectId = draft.cloudProjectId
                                )
                                verifyResult = diagnosis.ok to diagnosis.summaryVi
                                discoveredModels = diagnosis.availableModels
                                verifying = false
                            }
                        }
                    }
                    verifyResult?.let { (ok, summary) ->
                        Text(summary, fontSize = 12.5.sp, lineHeight = 17.sp, color = if (ok) palette.success else palette.critical)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            GeminiRestClient.DEFAULT_GEMINI_MODEL to "Nhanh nhất",
                            GeminiRestClient.QUALITY_GEMINI_MODEL to "Kỹ hơn"
                        ).forEach { (id, label) ->
                            LilyChoice(label, draft.customModel.ifBlank { draft.provider.defaultModel } == id, Modifier.weight(1f)) { draft = draft.copy(customModel = id) }
                        }
                    }
                }
            }

            LilySettingsGroup("Giọng đọc") {
                LilySwitchRow("Tự đọc câu trả lời", draft.autoSpeakReplies) { draft = draft.copy(autoSpeakReplies = it) }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Chậm" to 0.80f, "Vừa" to 0.90f, "Nhanh" to 1.02f).forEach { (label, rate) ->
                        LilyChoice(label, kotlin.math.abs(draft.voiceSpeechRate - rate) < 0.05f, Modifier.weight(1f)) { draft = draft.copy(voiceSpeechRate = rate) }
                    }
                }
                LilyVoicePicker(draft.voiceSpeechRate)
            }

            LilySettingsGroup("Nhân vật") {
                LilySwitchRow("Lily cử động khi trò chuyện", draft.animateCharacter) { draft = draft.copy(animateCharacter = it) }
            }

            LilySettingsGroup("Lily ghi nhớ về bạn") {
                LilyField("Tên Lily gọi bạn", draft.userNickname, { draft = draft.copy(userNickname = it) }, "Ví dụ: Anh Hải")
                fun addMemory() {
                    val note = newMemory.trim()
                    if (note.length < 2) return
                    onAddMemory(note)
                    newMemory = ""
                }
                LilyField(
                    label = "Thêm điều cần nhớ, chỉ lưu trên máy này",
                    value = newMemory,
                    onValueChange = { newMemory = it },
                    placeholder = "Ví dụ: Biển số xe của tôi",
                    trailingIcon = Icons.Outlined.Add,
                    trailingLabel = "Lưu điều cần nhớ",
                    onTrailingClick = ::addMemory
                )
                memories.forEach { memory ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(memory.content, Modifier.weight(1f), fontSize = 13.5.sp, lineHeight = 18.sp, color = palette.labelPrimary)
                        Box(Modifier.size(40.dp).clip(CircleShape).clickable { onDeleteMemory(memory.id) }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.DeleteOutline, "Xóa", tint = palette.critical, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }

            if (draft.provider != LilyAiProvider.BUILT_IN_FREE) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { showAdvanced = !showAdvanced }.padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Nâng cao", Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = palette.labelSecondary)
                    Icon(if (showAdvanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = palette.labelTertiary)
                }
                if (showAdvanced) LilySettingsGroup(null) {
                    if (draft.provider == LilyAiProvider.GEMINI) {
                        LilySwitchRow("Suy nghĩ kỹ hơn, trả lời chậm hơn", draft.geminiDeepThinking) { draft = draft.copy(geminiDeepThinking = it) }
                    }
                    LilyField("Tên mô hình", draft.customModel, { draft = draft.copy(customModel = it) }, draft.provider.defaultModel)
                    if (discoveredModels.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            discoveredModels.forEach { id ->
                                LilyChoice(id, GeminiRestClient.normalizeModelId(draft.customModel) == id) { draft = draft.copy(customModel = id) }
                            }
                        }
                    }
                    if (draft.provider == LilyAiProvider.GEMINI) {
                        LilyField("Mã dự án Google Cloud", draft.cloudProjectId, { draft = draft.copy(cloudProjectId = it) }, "Để trống nếu không dùng")
                    }
                    if (draft.provider == LilyAiProvider.CUSTOM_XIAOZHI) {
                        LilyField("Địa chỉ máy chủ", draft.customBaseUrl, { draft = draft.copy(customBaseUrl = it) }, "https://api.openai.com/v1")
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LilyWideButton("Xóa trò chuyện", Modifier.weight(1f), primary = false, onClick = onClearHistory)
            LilyWideButton("Lưu", Modifier.weight(1f)) {
                onSaveConfig(
                    draft.copy(
                        apiKey = draft.apiKey.trim(),
                        cloudProjectId = draft.cloudProjectId.trim(),
                        customBaseUrl = draft.customBaseUrl.trim(),
                        customModel = draft.customModel.trim(),
                        userNickname = draft.userNickname.trim().ifBlank { "Bạn" },
                        continuousVoiceMode = false
                    )
                )
            }
        }
    }
}

private fun LilyAiProvider.shortName(): String = when (this) {
    LilyAiProvider.BUILT_IN_FREE -> "Có sẵn"
    LilyAiProvider.GEMINI -> "Gemini"
    LilyAiProvider.OPENAI -> "ChatGPT"
    LilyAiProvider.GROQ -> "Groq"
    LilyAiProvider.DEEPSEEK -> "DeepSeek"
    LilyAiProvider.CUSTOM_XIAOZHI -> "Máy chủ riêng"
}

@Composable
private fun LilySettingsGroup(title: String?, content: @Composable ColumnScope.() -> Unit) {
    val palette = lilyPalette
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title != null) {
            Text(title, Modifier.padding(horizontal = 6.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.labelTertiary)
        }
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(palette.lensCard).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

@Composable
private fun LilyChoice(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val palette = lilyPalette
    Box(
        modifier
            .clip(CircleShape)
            .background(if (selected) palette.accent else palette.field)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (selected) palette.accentInk else palette.labelSecondary, maxLines = 1)
    }
}

/** Chạm vào một giọng là chọn và nghe thử ngay. Máy chưa có giọng nữ thì hiện lối tải. */
@Composable
private fun LilyVoicePicker(speechRate: Float) {
    val palette = lilyPalette
    val context = LocalContext.current
    val ready = AlilyVoiceController.state.collectAsState().value.ttsReady
    val options = remember(ready) { AlilyVoiceController.voiceOptions() }
    var selected by remember(ready) { mutableStateOf(AlilyVoiceController.currentVoiceId(context)) }
    if (options.isNotEmpty()) {
        Text("Chạm để nghe thử và chọn giọng của Lily", fontSize = 12.5.sp, color = palette.labelTertiary)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { option ->
                LilyChoice(option.label, option.id == selected) {
                    selected = option.id
                    AlilyVoiceController.chooseVoice(context, option.id, speechRate)
                }
            }
        }
    }
    if (ready && options.none { it.gender == VoiceGender.FEMALE }) {
        Text("Máy chưa có giọng nữ tiếng Việt. Tải về rồi mở lại Lily để dùng.", fontSize = 12.5.sp, lineHeight = 17.sp, color = palette.labelTertiary)
        LilyWideButton("Tải giọng nữ", Modifier.fillMaxWidth(), primary = false) {
            if (!VietnameseVoice.openVoiceDownload(context)) Toast.makeText(context, "Mở Cài đặt máy, tìm “Chuyển văn bản thành giọng nói”", Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
private fun LilySwitchRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val palette = lilyPalette
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), fontSize = 14.sp, color = palette.labelPrimary)
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.accentInk,
                checkedTrackColor = palette.accent,
                uncheckedThumbColor = palette.labelTertiary,
                uncheckedTrackColor = palette.field,
                uncheckedBorderColor = palette.labelTertiary
            )
        )
    }
}

@Composable
private fun LilyField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    isSecret: Boolean = false,
    trailingIcon: ImageVector? = null,
    trailingLabel: String = "Hiện hoặc ẩn",
    onTrailingClick: () -> Unit = {}
) {
    val palette = lilyPalette
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, fontSize = 12.5.sp, color = palette.labelTertiary)
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(palette.field).padding(start = 13.dp, end = 5.dp).heightIn(min = 46.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) {
                    Text(placeholder, fontSize = 14.sp, color = palette.labelTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    visualTransformation = if (isSecret) PasswordVisualTransformation() else VisualTransformation.None,
                    textStyle = TextStyle(color = palette.labelPrimary, fontSize = 14.sp),
                    cursorBrush = SolidColor(palette.accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (trailingIcon != null) {
                Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onTrailingClick), contentAlignment = Alignment.Center) {
                    Icon(trailingIcon, trailingLabel, tint = palette.labelSecondary, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/**
 * Trình phân tích Markdown nhẹ (**in đậm**, *in nghiêng*, `mã lệnh`) cho câu trả lời của Lily.
 */
internal fun parseLilyMarkdown(raw: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    val n = raw.length
    while (i < n) {
        when {
            i + 1 < n && raw[i] == '*' && raw[i + 1] == '*' -> {
                val end = raw.indexOf("**", startIndex = i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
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
                            background = Color(0x33808A99)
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
