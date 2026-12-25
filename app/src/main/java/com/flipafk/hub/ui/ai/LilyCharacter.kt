package com.flipafk.hub.ui.ai

import android.animation.ValueAnimator
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

internal enum class LilyMood { IDLE, LISTENING, THINKING, SPEAKING }

/** Phần cơ thể lọt vào khung hình, tính theo khung vẽ 400 × 890 của [LilyAoDaiArt]. */
internal enum class LilyFraming(val left: Float, val top: Float, val width: Float, val height: Float) {
    /** Đứng trọn người. */
    FULL(48f, 30f, 304f, 862f),

    /** Từ đầu tới ngang hông, cho màn ngoài và chỗ thấp. */
    HALF(56f, 34f, 288f, 440f),

    /** Khuôn mặt, cho ảnh đại diện. */
    FACE(128f, 40f, 144f, 144f)
}

private const val FRAME_INTERVAL_NANOS = 32_000_000L
private const val TWO_PI = (2 * PI).toFloat()

/**
 * Lily đứng trả lời. Nhân vật thở và chớp mắt khi chờ, nghiêng đầu khi nghe, nhìn lên khi nghĩ,
 * mấp máy môi và đưa tay khi nói.
 *
 * Để nhẹ máy, nhịp vẽ được giữ khoảng 30 hình/giây, không cấp phát khi vẽ, và đứng yên khi
 * người dùng tắt hiệu ứng chuyển động của máy.
 *
 * @param voicing đang thật sự phát ra tiếng, để môi không cử động lúc chờ câu kế tiếp.
 * @param inputLevel độ lớn giọng người dùng (0..1) khi đang nghe.
 */
@Composable
internal fun LilyCharacter(
    mood: LilyMood,
    modifier: Modifier = Modifier,
    framing: LilyFraming = LilyFraming.FULL,
    voicing: Boolean = mood == LilyMood.SPEAKING,
    inputLevel: Float = 0f,
    animated: Boolean = true
) {
    val moving = animated && remember { ValueAnimator.areAnimatorsEnabled() }
    var seconds by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(moving) {
        if (!moving) return@LaunchedEffect
        var start = 0L
        var lastDrawn = 0L
        while (true) {
            withFrameNanos { now ->
                if (start == 0L) start = now
                if (now - lastDrawn >= FRAME_INTERVAL_NANOS) {
                    lastDrawn = now
                    seconds = (now - start) / 1_000_000_000f
                }
            }
        }
    }

    val speaking = mood == LilyMood.SPEAKING
    val gesture = animateFloatAsState(if (speaking) 1f else 0f, spring(stiffness = Spring.StiffnessVeryLow), label = "lily_gesture")
    val headTilt = animateFloatAsState(
        when (mood) {
            LilyMood.LISTENING -> 6f
            LilyMood.THINKING -> -6f
            else -> 0f
        },
        spring(stiffness = Spring.StiffnessVeryLow),
        label = "lily_head"
    )
    val lookAway = animateFloatAsState(if (mood == LilyMood.THINKING) 1f else 0f, tween(350), label = "lily_look")
    val voice = animateFloatAsState(if (speaking && voicing) 1f else 0f, tween(120), label = "lily_voice")
    val heard = animateFloatAsState(if (mood == LilyMood.LISTENING) inputLevel.coerceIn(0f, 1f) else 0f, tween(140), label = "lily_heard")
    val mouth = remember { LilyMouth() }

    val description = when (mood) {
        LilyMood.IDLE -> "Lily đang chờ bạn"
        LilyMood.LISTENING -> "Lily đang lắng nghe"
        LilyMood.THINKING -> "Lily đang suy nghĩ"
        LilyMood.SPEAKING -> "Lily đang trả lời"
    }
    Canvas(modifier.semantics { contentDescription = description }) {
        val t = seconds
        val fit = minOf(size.width / framing.width, size.height / framing.height)
        if (fit <= 0f) return@Canvas
        withTransform({
            // Cắt ngang mép dưới khi không vẽ trọn người; hai bên để hở cho tay đưa ra.
            if (framing != LilyFraming.FULL) clipRect(left = -size.width, right = size.width * 2f)
            translate(
                left = (size.width - framing.width * fit) / 2f - framing.left * fit,
                top = (size.height - framing.height * fit) - framing.top * fit
            )
            scale(fit, fit, Offset.Zero)
        }) {
            drawLily(
                t = t,
                gesture = gesture.value,
                headTilt = headTilt.value,
                lookAway = lookAway.value,
                voice = voice.value,
                heard = heard.value,
                mouth = mouth,
                withLowerBody = framing != LilyFraming.FACE
            )
        }
    }
}

/** Ảnh đại diện tròn của Lily. Đứng yên để danh sách tin nhắn cuộn nhẹ. */
@Composable
internal fun LilyAvatar(size: Dp, modifier: Modifier = Modifier, ring: Color = Color(0x66F9A8D4)) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.verticalGradient(listOf(Color(0xFF3B2A5A), Color(0xFF7A3E63))))
            .border(1.dp, ring, CircleShape)
    ) {
        LilyCharacter(LilyMood.IDLE, Modifier.fillMaxSize(), LilyFraming.FACE, animated = false)
    }
}

private fun DrawScope.drawLily(
    t: Float,
    gesture: Float,
    headTilt: Float,
    lookAway: Float,
    voice: Float,
    heard: Float,
    mouth: LilyMouth,
    withLowerBody: Boolean
) {
    val breath = sin(t * TWO_PI / 4.2f)
    val sway = sin(t * TWO_PI / 6.5f)
    val head = headTilt + sway * 0.9f + voice * sin(t * 2.3f) * 1.8f + heard * 2.5f
    val lift = breath * 0.9f

    if (withLowerBody) {
        drawOval(
            Brush.radialGradient(listOf(Color(0x66000000), Color.Transparent), Offset(200f, 884f), 120f),
            topLeft = Offset(80f, 868f),
            size = Size(240f, 32f)
        )
    }
    translate(top = -lift) {
        rotate(head * 0.3f, Offset(200f, 190f)) { draw(LilyAoDaiArt.hairBack) }
    }
    if (withLowerBody) {
        draw(LilyAoDaiArt.legs)
        rotate(sway * 0.35f, Offset(200f, 372f)) { draw(LilyAoDaiArt.panel) }
    }
    translate(top = -lift) {
        draw(LilyAoDaiArt.neck)
        // Lồng ngực nở nhẹ theo nhịp thở, neo ở eo để thân áo không rời khỏi tà áo.
        scale(1f + breath * 0.004f, 1f + breath * 0.003f, Offset(200f, 380f)) {
            draw(LilyAoDaiArt.torso)
            draw(LilyAoDaiArt.collar)
        }
        if (withLowerBody) {
            drawArm(LilyAoDaiArt.upperArmB, LilyAoDaiArt.foreArmB, 250f, 265f, -3f, 42f - breath * 0.5f)
            val wave = sin(t * 1.7f) * 5f + sin(t * 3.1f) * 2f
            drawArm(
                LilyAoDaiArt.upperArmA, LilyAoDaiArt.foreArmA, 150f, 135f,
                upper = 3f + gesture * 3f,
                fore = -42f + breath * 0.5f + gesture * (198f + wave * voice)
            )
        }
        rotate(head, Offset(200f, 186f)) {
            draw(LilyAoDaiArt.face)
            translate(top = -lookAway * 1.5f - heard * 1.5f) { draw(LilyAoDaiArt.brows) }
            if (isBlinking(t)) {
                draw(LilyAoDaiArt.eyeClosed)
            } else {
                draw(LilyAoDaiArt.eyeWhite)
                translate(lookAway * 2f, -lookAway * 3f) { draw(LilyAoDaiArt.iris) }
                draw(LilyAoDaiArt.lash)
            }
            val open = voice * mouthOpening(t)
            if (open < 0.06f) draw(LilyAoDaiArt.mouthRest) else with(mouth) { drawOpen(open) }
            draw(LilyAoDaiArt.hairFront)
        }
    }
}

private fun DrawScope.drawArm(
    upperArm: List<LilyShape>,
    foreArm: List<LilyShape>,
    shoulderX: Float,
    elbowX: Float,
    upper: Float,
    fore: Float
) {
    rotate(upper, Offset(shoulderX, 238f)) {
        draw(upperArm)
        rotate(fore, Offset(elbowX, 346f)) { draw(foreArm) }
    }
}

private fun DrawScope.draw(shapes: List<LilyShape>) {
    for (i in shapes.indices) {
        val s = shapes[i]
        if (s.strokeWidth == 0f) {
            drawPath(s.path, s.brush, s.alpha)
        } else {
            drawPath(s.path, s.brush, s.alpha, strokeFor(s.strokeWidth))
        }
    }
}

private val strokes = HashMap<Float, Stroke>()
private fun strokeFor(width: Float) = strokes.getOrPut(width) { Stroke(width, cap = StrokeCap.Round) }

/** Chớp mắt 0,13 giây, cách nhau không đều để trông tự nhiên. */
internal fun isBlinking(t: Float): Boolean {
    val phase = t % 9.4f
    return phase in 3.10f..3.23f || phase in 6.90f..7.03f || phase in 7.20f..7.30f
}

/** Độ mở miệng 0..1 khi đang phát tiếng: nhịp âm tiết khoảng 4–5 lần mỗi giây, mạnh nhẹ xen kẽ. */
internal fun mouthOpening(t: Float): Float {
    val syllable = abs(sin(t * 13.5f))
    val accent = 0.62f + 0.38f * sin(t * 5.3f + 1.1f)
    return (syllable * accent).coerceIn(0f, 1f)
}

/** Miệng mở, dựng lại theo độ mở trên các [Path] dùng lại. */
private class LilyMouth {
    private val inner = Path()
    private val teeth = Path()
    private val lower = Path()
    private val upper = Path().apply {
        moveTo(187f, 157f)
        cubicTo(192f, 153f, 197f, 152f, 200f, 153.6f)
        cubicTo(203f, 152f, 208f, 153f, 213f, 157f)
        cubicTo(208f, 155.6f, 203f, 155f, 200f, 156f)
        cubicTo(197f, 155f, 192f, 155.6f, 187f, 157f)
        close()
    }

    fun DrawScope.drawOpen(open: Float) {
        val drop = 159f + open * 9f
        inner.rewind()
        inner.moveTo(188f, 157f)
        inner.cubicTo(193f, 154f, 197f, 153.6f, 200f, 155f)
        inner.cubicTo(203f, 153.6f, 207f, 154f, 212f, 157f)
        inner.cubicTo(210f, drop, 190f, drop, 188f, 157f)
        inner.close()
        teeth.rewind()
        teeth.moveTo(191f, 157.2f)
        teeth.cubicTo(197f, 156f, 203f, 156f, 209f, 157.2f)
        teeth.cubicTo(206f, 158f + open * 3f, 194f, 158f + open * 3f, 191f, 157.2f)
        teeth.close()
        lower.rewind()
        lower.moveTo(188f, 157f)
        lower.cubicTo(190f, drop, 210f, drop, 212f, 157f)
        lower.cubicTo(209f, drop + 3f + open * 3f, 191f, drop + 3f + open * 3f, 188f, 157f)
        lower.close()
        scale(0.92f, 0.92f, Offset(200f, 157f)) {
            drawPath(inner, Color(0xFF7A1F33))
            drawPath(teeth, Color.White)
            drawPath(lower, Color(0xFFE26A7E))
            drawPath(upper, Color(0xFFCB4A61))
        }
    }
}
