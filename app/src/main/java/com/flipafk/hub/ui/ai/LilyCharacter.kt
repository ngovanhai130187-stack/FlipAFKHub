package com.flipafk.hub.ui.ai

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.flipafk.hub.R
import com.flipafk.hub.ai.AlilyVoiceController
import com.flipafk.hub.ai.LilyAiBoxEngine
import com.flipafk.hub.ai.LilyViseme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class LilyMood { IDLE, LISTENING, THINKING, SPEAKING }

/** Phần khung hình được hiện ra, tính theo khung 560 × 1400 của [LilyFrameStore]. */
internal enum class LilyFraming(val left: Float, val top: Float, val width: Float, val height: Float) {
    /** Đứng trọn người. */
    FULL(0f, 0f, 560f, 1400f),

    /** Từ đầu tới ngang hông, cho màn ngoài và chỗ thấp. */
    HALF(26f, 8f, 472f, 745f)
}

private const val CROSS_FADE_NANOS = 170_000_000f

/** Đang nói thì môi đổi hình nhanh hơn thân người. */
private const val MOUTH_INTERVAL_NANOS = 32_000_000L

/**
 * Lily đứng trả lời. Nhân vật là mô hình 3D được dựng sẵn thành từng khung hình (xem `docs/lily-3d.md`):
 * thở và chớp mắt khi chờ, nghiêng đầu khi nghe, chống cằm khi nghĩ, đưa tay và nhép môi theo chữ khi nói.
 *
 * Máy tiết kiệm pin hoặc ấm lên thì giảm một nửa số hình; máy quá nóng, hoặc người dùng tắt cử động
 * trong cài đặt Lily, thì Lily chỉ còn là hình tĩnh.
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
    inputLevel: Float = 0f
) {
    val context = LocalContext.current
    val motion = rememberLilyMotion()
    val currentMood by rememberUpdatedState(mood)
    val currentMotion by rememberUpdatedState(motion)
    val currentVoicing by rememberUpdatedState(voicing)
    val heard = animateFloatAsState(if (mood == LilyMood.LISTENING) inputLevel.coerceIn(0f, 1f) else 0f, tween(140), label = "lily_heard")

    val player = remember { LilyPlayer() }
    // Đổi số này là báo Canvas vẽ lại.
    var drawnVersion by remember { mutableIntStateOf(0) }

    LaunchedEffect(player) {
        val store = LilyFrameStore(context.applicationContext.assets)
        val timeline = LilyTimeline()
        var shown: LilyFrame? = null
        var due = 0L
        while (true) {
            val moodNow = currentMood
            val motionNow = currentMotion
            val frame = if (motionNow == LilyMotion.STILL) timeline.still(moodNow) else timeline.next(moodNow, motionNow.step)
            if (frame.clip != shown?.clip || frame.index != shown?.index) {
                val spare = player.spare()
                val loaded = withContext(Dispatchers.Default) { store.load(frame, spare) }
                var now = withFrameNanos { it }
                // Khung hình tới sớm thì chờ đúng nhịp; khi ứng dụng bị che, withFrameNanos tự dừng.
                while (now < due) now = withFrameNanos { it }
                if (loaded) player.show(spare, now, crossFade = frame.startsNewMove)
                shown = frame
                drawnVersion++
                // Pha mờ rất ngắn khi đổi dáng, cần vẽ liên tục trong lúc đó.
                if (frame.startsNewMove) launch {
                    while (player.fadeProgress < 1f) {
                        player.now = withFrameNanos { it }
                        drawnVersion++
                    }
                }
                if (motionNow != LilyMotion.STILL) {
                    due = maxOf(due, now - 200_000_000L) + (1_000_000_000f / motionNow.framesPerSecond).toLong()
                }
            }
            if (motionNow == LilyMotion.STILL || timeline.resting) {
                snapshotFlow { currentMood to currentMotion }.first { it.first != moodNow || it.second != motionNow }
                timeline.wake()
            }
        }
    }

    LaunchedEffect(player, mood == LilyMood.SPEAKING, motion == LilyMotion.STILL) {
        player.viseme = LilyViseme.REST
        if (mood != LilyMood.SPEAKING || motion == LilyMotion.STILL) return@LaunchedEffect
        var checkedAt = 0L
        while (true) {
            val now = withFrameNanos { it }
            player.now = now
            if (now - checkedAt < MOUTH_INTERVAL_NANOS) continue
            checkedAt = now
            val next = if (currentVoicing) AlilyVoiceController.lipSync.visemeAt(SystemClock.uptimeMillis()) else LilyViseme.REST
            if (next != player.viseme) {
                player.viseme = next
                drawnVersion++
            }
        }
    }

    val description = when (mood) {
        LilyMood.IDLE -> "Lily đang chờ bạn"
        LilyMood.LISTENING -> "Lily đang lắng nghe"
        LilyMood.THINKING -> "Lily đang suy nghĩ"
        LilyMood.SPEAKING -> "Lily đang trả lời"
    }
    Canvas(modifier.semantics { contentDescription = description }) {
        drawnVersion
        val fit = minOf(size.width / framing.width, size.height / framing.height)
        if (fit <= 0f) return@Canvas
        // Nghe thấy giọng người dùng thì Lily hơi nhích tới, neo ở chân để không trôi.
        val lean = 1f + heard.value * 0.012f
        withTransform({
            // Cắt ngang mép dưới khi không hiện trọn người; hai bên để hở cho tay đưa ra.
            if (framing != LilyFraming.FULL) clipRect(left = -size.width, right = size.width * 2f)
            translate(
                left = (size.width - framing.width * fit) / 2f - framing.left * fit,
                top = (size.height - framing.height * fit) - framing.top * fit
            )
            scale(fit, fit, Offset.Zero)
        }) {
            if (framing == LilyFraming.FULL) drawGroundShadow()
            scale(lean, lean, Offset(270f, 1378f)) { drawPictures(player) }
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
            .background(Brush.verticalGradient(listOf(Color(0xFFF3D9E2), Color(0xFFD98FAA))))
            .border(1.dp, ring, CircleShape)
    ) {
        Image(painterResource(R.drawable.lily_face), contentDescription = "Lily", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

/** Ba tấm ảnh luân phiên: đang hiện, đang mờ dần, và đang chờ giải nén. */
private class LilyPlayer {
    private val pictures = Array(3) { LilyPicture() }
    var current: LilyPicture? = null
        private set
    var fading: LilyPicture? = null
        private set
    private var fadeStart = 0L
    var now = 0L
    var viseme = LilyViseme.REST

    fun spare(): LilyPicture {
        pictures.firstOrNull { it !== current && it !== fading }?.let { return it }
        // Không tới đây được vì chỉ có hai tấm đang dùng.
        return pictures.first { it !== current }
    }

    fun show(next: LilyPicture, atNanos: Long, crossFade: Boolean) {
        now = atNanos
        val previous = current
        when {
            crossFade && previous != null -> {
                fading = previous
                fadeStart = atNanos
            }
            // Đang pha mờ thì giữ nguyên tấm cũ, tấm mới thay ngay ở lớp trên.
            !isFading(atNanos) -> fading = null
        }
        current = next
    }

    fun isFading(atNanos: Long) = fading != null && atNanos - fadeStart < CROSS_FADE_NANOS

    val fadeProgress: Float get() = if (fading == null) 1f else ((now - fadeStart) / CROSS_FADE_NANOS).coerceIn(0f, 1f)
}

private fun DrawScope.drawPictures(player: LilyPlayer) {
    val current = player.current ?: return
    val progress = player.fadeProgress
    player.fading?.takeIf { progress < 1f }?.bodyImage?.let { drawImage(it, filterQuality = FilterQuality.Low) }
    current.bodyImage?.let { drawImage(it, alpha = progress, filterQuality = FilterQuality.Low) }
    val mouth = current.mouthImage
    if (current.hasMouth && mouth != null && player.viseme != LilyViseme.REST && progress >= 1f) {
        val width = mouth.width / (LilyViseme.entries.size - 1)
        drawImage(
            mouth,
            srcOffset = IntOffset(width * (player.viseme.ordinal - 1), 0),
            srcSize = IntSize(width, mouth.height),
            dstOffset = IntOffset(current.mouthX, current.mouthY),
            dstSize = IntSize(width, mouth.height),
            filterQuality = FilterQuality.Low
        )
    }
}

private fun DrawScope.drawGroundShadow() {
    scale(1f, 0.14f, Offset(270f, 1374f)) {
        drawCircle(
            Brush.radialGradient(listOf(Color(0x70000000), Color.Transparent), Offset(270f, 1374f), 230f),
            230f,
            Offset(270f, 1374f)
        )
    }
}

/** Mức chuyển động phù hợp với nhiệt độ máy, chế độ tiết kiệm pin và cài đặt hiệu ứng. */
@Composable
private fun rememberLilyMotion(): LilyMotion {
    val context = LocalContext.current
    // Lily có công tắc riêng: nhiều máy tắt hiệu ứng của hệ thống cho nhanh nhưng vẫn muốn Lily cử động.
    val animate = LilyAiBoxEngine.state.collectAsState().value.config.animateCharacter
    var thermalStatus by remember { mutableIntStateOf(0) }
    var savingPower by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        savingPower = power?.isPowerSaveMode == true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                savingPower = power?.isPowerSaveMode == true
            }
        }
        val registered = runCatching {
            context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        }.isSuccess
        val stopThermal = if (power != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            watchThermal(power) { thermalStatus = it }
        } else null
        onDispose {
            if (registered) runCatching { context.unregisterReceiver(receiver) }
            stopThermal?.invoke()
        }
    }
    return lilyMotionFor(animate, thermalStatus, savingPower)
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun watchThermal(power: PowerManager, onChange: (Int) -> Unit): () -> Unit {
    val listener = PowerManager.OnThermalStatusChangedListener(onChange)
    runCatching {
        onChange(power.currentThermalStatus)
        power.addThermalStatusListener(listener)
    }
    return { runCatching { power.removeThermalStatusListener(listener) } }
}

/** [thermalStatus] là `PowerManager.THERMAL_STATUS_*`: 2 ấm vừa, 3 nóng, 4 trở lên là quá nóng. */
internal fun lilyMotionFor(animate: Boolean, thermalStatus: Int, savingPower: Boolean): LilyMotion = when {
    !animate || thermalStatus >= PowerManager.THERMAL_STATUS_CRITICAL -> LilyMotion.STILL
    savingPower || thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE -> LilyMotion.REDUCED
    else -> LilyMotion.FULL
}
