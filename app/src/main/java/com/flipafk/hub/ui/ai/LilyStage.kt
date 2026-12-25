package com.flipafk.hub.ui.ai

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.ai.VoiceSessionState

private val PanelShape = RoundedCornerShape(22.dp)

/**
 * Màn nói chuyện: Lily đứng trả lời, chữ hiện dần bên cạnh hoặc bên dưới.
 * Chỗ rộng ngang hơn cao (màn ngoài, máy nằm ngang, DeX) thì Lily đứng bên trái và chữ ở bên phải.
 */
@Composable
internal fun LilyStage(
    sessionState: VoiceSessionState,
    mood: LilyMood,
    voicing: Boolean,
    inputLevel: Float,
    caption: String,
    replyText: String,
    replyIsGrowing: Boolean,
    isCompactCover: Boolean,
    onToggleMic: () -> Unit,
    onToggleSpeak: () -> Unit,
    onSwitchToChat: () -> Unit
) {
    val talk = Modifier.clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClickLabel = "Nói với Lily",
        onClick = onToggleMic
    )
    val controls: @Composable () -> Unit = {
        LilyStageControls(sessionState, isCompactCover, onToggleMic, onToggleSpeak, onSwitchToChat)
    }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(26.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF1B1F45), Color(0xFF33254F), Color(0xFF4A2B4C))))
    ) {
        if (isCompactCover || maxWidth > maxHeight) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(if (isCompactCover) 0.40f else 0.36f).fillMaxHeight()) {
                    LilyMoonBackdrop(mood, Modifier.fillMaxSize())
                    LilyCharacter(
                        mood,
                        talk.fillMaxSize().padding(top = 8.dp),
                        if (isCompactCover) LilyFraming.HALF else LilyFraming.FULL,
                        voicing,
                        inputLevel
                    )
                }
                Column(
                    Modifier.weight(if (isCompactCover) 0.60f else 0.64f).fillMaxHeight().padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    LilyReplyPanel(mood, caption, replyText, replyIsGrowing, isCompactCover, Modifier.weight(1f).fillMaxWidth())
                    controls()
                }
            }
        } else {
            val panelMax = maxHeight * 0.36f
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    LilyMoonBackdrop(mood, Modifier.fillMaxSize())
                    LilyCharacter(mood, talk.fillMaxSize().padding(top = 14.dp), LilyFraming.FULL, voicing, inputLevel)
                }
                Column(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    LilyReplyPanel(mood, caption, replyText, replyIsGrowing, false, Modifier.fillMaxWidth().heightIn(max = panelMax))
                    controls()
                }
            }
        }
    }
}

/** Câu trả lời đầy đủ, tự cuộn theo chữ mới; khi chưa có câu trả lời thì hiện lời đang nghe. */
@Composable
private fun LilyReplyPanel(
    mood: LilyMood,
    caption: String,
    replyText: String,
    isGrowing: Boolean,
    isCompact: Boolean,
    modifier: Modifier
) {
    val scroll = rememberScrollState()
    val showsReply = replyText.isNotBlank() && (mood == LilyMood.SPEAKING || mood == LilyMood.IDLE || isGrowing)
    LaunchedEffect(replyText, scroll.maxValue) {
        if (isGrowing && !scroll.isScrollInProgress) scroll.scrollTo(scroll.maxValue)
    }
    Column(
        modifier
            .clip(PanelShape)
            .background(Color(0xB30F1430))
            .border(1.dp, Color(0x33FFFFFF), PanelShape)
            .padding(horizontal = if (isCompact) 11.dp else 16.dp, vertical = if (isCompact) 9.dp else 13.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = when (mood) {
                LilyMood.IDLE -> "Lily đang chờ bạn"
                LilyMood.LISTENING -> "Lily đang nghe"
                LilyMood.THINKING -> "Lily đang nghĩ…"
                LilyMood.SPEAKING -> "Lily đang trả lời"
            },
            fontSize = if (isCompact) 10.5.sp else 12.sp,
            fontWeight = FontWeight.Bold,
            color = mood.accent()
        )
        if (showsReply) {
            Text(
                text = remember(replyText) { parseLilyMarkdown(replyText) },
                modifier = Modifier.verticalScroll(scroll),
                fontSize = if (isCompact) 12.5.sp else 15.sp,
                lineHeight = if (isCompact) 17.5.sp else 22.sp,
                color = Color(0xFFF8FAFC)
            )
        } else {
            Text(
                text = caption,
                fontSize = if (isCompact) 13.sp else 16.sp,
                lineHeight = if (isCompact) 18.sp else 23.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun LilyStageControls(
    sessionState: VoiceSessionState,
    isCompact: Boolean,
    onToggleMic: () -> Unit,
    onToggleSpeak: () -> Unit,
    onSwitchToChat: () -> Unit
) {
    val isListening = sessionState == VoiceSessionState.LISTENING
    val isSpeaking = sessionState == VoiceSessionState.SPEAKING
    val isProcessing = sessionState == VoiceSessionState.PROCESSING
    Row(
        horizontalArrangement = Arrangement.spacedBy(if (isCompact) 14.dp else 30.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StageButton(
            icon = if (isSpeaking) Icons.Outlined.Stop else Icons.AutoMirrored.Outlined.VolumeUp,
            label = if (isSpeaking) "Dừng" else "Đọc lại",
            isCompact = isCompact,
            onClick = onToggleSpeak
        )
        StageButton(
            icon = if (isProcessing) Icons.Outlined.Stop else if (isListening) Icons.Outlined.MicOff else Icons.Outlined.Mic,
            label = if (isProcessing) "Thôi" else if (isListening) "Hủy" else "Nói",
            isCompact = isCompact,
            primary = true,
            onClick = onToggleMic
        )
        StageButton(Icons.Outlined.Keyboard, "Nhắn tin", isCompact, onClick = onSwitchToChat)
    }
}

@Composable
private fun StageButton(
    icon: ImageVector,
    label: String,
    isCompact: Boolean,
    primary: Boolean = false,
    onClick: () -> Unit
) {
    val size = if (primary) (if (isCompact) 50.dp else 68.dp) else (if (isCompact) 42.dp else 50.dp)
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(if (primary) Color(0xFFE0527F) else Color(0x33FFFFFF))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(size * 0.46f))
        }
        Text(label, fontSize = if (isCompact) 10.sp else 11.5.sp, color = Color(0xFFE2E8F0), textAlign = TextAlign.Center)
    }
}

/** Vầng trăng sáng nhẹ sau lưng Lily, đổi màu theo việc Lily đang làm. */
@Composable
internal fun LilyMoonBackdrop(mood: LilyMood, modifier: Modifier = Modifier) {
    val glow by animateColorAsState(mood.accent(), tween(500), label = "lily_moon")
    Canvas(modifier) {
        val center = Offset(size.width / 2f, size.height * 0.36f)
        val radius = minOf(size.width * 0.42f, size.height * 0.34f)
        if (radius <= 0f) return@Canvas
        drawCircle(
            Brush.radialGradient(listOf(glow.copy(alpha = 0.34f), Color.Transparent), center, radius * 1.7f),
            radius * 1.7f,
            center
        )
        drawCircle(
            Brush.radialGradient(listOf(Color(0x40FFF3DC), Color(0x1AFFE3C2)), center, radius),
            radius,
            center
        )
        drawCircle(Color(0x55FFE9C9), radius, center, style = Stroke(1.dp.toPx()))
    }
}

private fun LilyMood.accent(): Color = when (this) {
    LilyMood.IDLE -> Color(0xFFF9A8D4)
    LilyMood.LISTENING -> Color(0xFFFDA4AF)
    LilyMood.THINKING -> Color(0xFF7DD3FC)
    LilyMood.SPEAKING -> Color(0xFF86EFAC)
}
