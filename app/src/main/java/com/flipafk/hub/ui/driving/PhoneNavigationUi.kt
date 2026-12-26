package com.flipafk.hub.ui.driving

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.driving.DrivingManeuverType
import com.flipafk.hub.driving.DrivingNavigationSnapshot
import com.flipafk.hub.driving.DrivingRouteEngine
import com.flipafk.hub.driving.DrivingRouteStep
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin

/** Màu các thẻ nổi trên bản đồ lái xe của điện thoại. */
internal class MapCardColors(night: Boolean) {
    val card = if (night) Color(0xF2182338) else Color(0xF7FFFFFF)
    val inner = if (night) Color(0xFF26344F) else Color(0xFFEDF2F9)
    val text = if (night) Color(0xFFF3F6FB) else Color(0xFF14203A)
    val sub = if (night) Color(0xFFA9B6CC) else Color(0xFF5A6780)
}

private val CardShape = RoundedCornerShape(24.dp)

/** Mũi tên chỉ hướng rẽ vẽ bằng nét tròn; vòng xuyến, quay đầu và điểm đến dùng ký hiệu sẵn có. */
@Composable
internal fun ManeuverIcon(maneuver: DrivingManeuverType, size: Dp) {
    val angle = when (maneuver) {
        DrivingManeuverType.DEPART, DrivingManeuverType.STRAIGHT -> 0f
        DrivingManeuverType.SLIGHT_LEFT -> -45f
        DrivingManeuverType.TURN_LEFT -> -90f
        DrivingManeuverType.SHARP_LEFT -> -130f
        DrivingManeuverType.SLIGHT_RIGHT -> 45f
        DrivingManeuverType.TURN_RIGHT -> 90f
        DrivingManeuverType.SHARP_RIGHT -> 130f
        else -> null
    }
    if (angle == null) {
        Text(maneuver.arrowSymbol, fontSize = (size.value * 0.8f).sp, fontWeight = FontWeight.Bold, color = Color.White)
        return
    }
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val side = sign(angle)
        fun direction(degrees: Float) = Math.toRadians(degrees.toDouble()).let { Offset(sin(it).toFloat(), -cos(it).toFloat()) }
        val foot = Offset(w * (0.5f - side * 0.2f), w * 0.9f)
        val bend = Offset(foot.x, w * if (angle == 0f) 0.5f else 0.42f)
        val tip = if (angle == 0f) Offset(foot.x, w * 0.12f) else bend + direction(angle) * (w * 0.46f)
        val stroke = Stroke(w * 0.13f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawPath(Path().apply {
            moveTo(foot.x, foot.y)
            lineTo(bend.x, bend.y + w * 0.18f)
            quadraticTo(bend.x, bend.y, bend.x + (tip.x - bend.x) * 0.4f, bend.y + (tip.y - bend.y) * 0.4f)
            lineTo(tip.x, tip.y)
        }, Color.White, style = stroke)
        val left = tip + direction(angle + 140f) * (w * 0.27f)
        val right = tip + direction(angle - 140f) * (w * 0.27f)
        drawPath(Path().apply { moveTo(left.x, left.y); lineTo(tip.x, tip.y); lineTo(right.x, right.y) }, Color.White, style = stroke)
    }
}

/** Lần rẽ sắp tới, kèm một dòng cho lần rẽ sau đó. */
@Composable
internal fun PhoneTurnCard(step: DrivingRouteStep, distanceMeters: Int, following: DrivingRouteStep?, compact: Boolean) {
    Column(
        Modifier.fillMaxWidth().shadow(8.dp, CardShape).clip(CardShape)
            .background(Brush.verticalGradient(listOf(Color(0xFF17A268), Color(0xFF0C8253))))
            .padding(horizontal = 14.dp, vertical = if (compact) 8.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                Modifier.size(if (compact) 40.dp else 54.dp).clip(RoundedCornerShape(18.dp)).background(Color(0x29FFFFFF)),
                contentAlignment = Alignment.Center
            ) { ManeuverIcon(step.maneuver, if (compact) 28.dp else 38.dp) }
            Column(Modifier.weight(1f)) {
                Text(
                    DrivingRouteEngine.formatDistanceShort(distanceMeters),
                    fontSize = if (compact) 18.sp else 27.sp, lineHeight = if (compact) 21.sp else 31.sp, fontWeight = FontWeight.Bold, color = Color.White
                )
                Text(
                    step.shortHeadline(),
                    fontSize = if (compact) 13.sp else 17.sp, lineHeight = if (compact) 16.sp else 21.sp, fontWeight = FontWeight.Medium,
                    color = Color(0xFFE9FBF2), maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (following != null && !compact) Text(
            "Sau đó ${following.maneuver.arrowSymbol} ${following.shortHeadline()}",
            fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color(0xFFCFF3E1), maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

/** Tốc độ, giới hạn và tên đường đang đi trong cùng một thẻ. */
@Composable
internal fun PhoneSpeedCard(speedKmh: Int, limitKmh: Int, over: Boolean, road: String, night: Boolean, compact: Boolean) {
    val c = MapCardColors(night)
    Column(
        Modifier.shadow(8.dp, CardShape).clip(CardShape).background(if (over) Color(0xF2C62828) else c.card).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("$speedKmh", fontSize = if (compact) 24.sp else 32.sp, lineHeight = if (compact) 26.sp else 34.sp, fontWeight = FontWeight.Bold, color = if (over) Color.White else c.text)
                Text("km/h", Modifier.padding(bottom = 4.dp), fontSize = 12.sp, color = if (over) Color.White else c.sub)
            }
            Box(Modifier.size(if (compact) 32.dp else 38.dp).clip(CircleShape).background(Color.White).border(3.5.dp, Color(0xFFDC2626), CircleShape), contentAlignment = Alignment.Center) {
                Text("$limitKmh", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFF14203A))
            }
        }
        if (road.isNotBlank() && !compact) Text(road, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (over) Color.White else c.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Biển báo, giao lộ hoặc đèn sắp tới. [progress] chạy tới 1 khi xe đến nơi. */
@Composable
internal fun PhoneAlertCard(
    sign: VnSignVisualType, badge: String, junctionExits: List<Float>,
    title: String, subtitle: String, distanceMeters: Int, progress: Float,
    night: Boolean, compact: Boolean, onClick: () -> Unit
) {
    val c = MapCardColors(night)
    val accent = when {
        distanceMeters <= 40 -> if (night) Color(0xFFFF7B72) else Color(0xFFD32F2F)
        distanceMeters <= 100 -> if (night) Color(0xFFFFC04D) else Color(0xFFB45F06)
        else -> if (night) Color(0xFF7DB4FF) else Color(0xFF1A62D6)
    }
    Column(
        Modifier.fillMaxWidth().shadow(6.dp, CardShape).clip(CardShape).background(c.card).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = if (compact) 7.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            VnRoadSignGraphic(sign, badge, if (compact) 36.dp else 46.dp, junctionExits = junctionExits)
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = if (compact) 13.sp else 16.sp, lineHeight = if (compact) 16.sp else 20.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(subtitle, fontSize = if (compact) 11.sp else 13.sp, lineHeight = 17.sp, color = c.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text("$distanceMeters m", fontSize = if (compact) 18.sp else 23.sp, fontWeight = FontWeight.Bold, color = accent)
        }
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(c.inner)) {
            Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).clip(CircleShape).background(accent))
        }
    }
}

/** Thời gian còn lại, giờ đến và các nút của lộ trình ở đáy bản đồ. */
@Composable
internal fun PhoneTripBar(
    nav: DrivingNavigationSnapshot, arrival: String, following: Boolean, stepsShown: Boolean, night: Boolean, modifier: Modifier,
    onStart: () -> Unit, onOverview: () -> Unit, onSteps: () -> Unit, onStop: () -> Unit
) {
    val c = MapCardColors(night)
    val accent = if (night) Color(0xFF7DB4FF) else Color(0xFF1A62D6)
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column {
            Text(
                "${(nav.remainingDurationSec / 60).coerceAtLeast(1)} phút · ${DrivingRouteEngine.formatDistanceShort(nav.remainingDistanceMeters)}",
                fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, color = if (night) Color(0xFF5CD69B) else Color(0xFF0C8253), maxLines = 1
            )
            Text(
                listOf(if (arrival.isBlank()) "" else "Đến lúc $arrival", nav.destinationLabel.ifBlank { "Điểm đến" }).filter { it.isNotBlank() }.joinToString(" · "),
                fontSize = 14.sp, color = c.sub, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (following) BarButton("Toàn tuyến", c.inner, accent, Modifier.weight(1f), onOverview)
            else BarButton("Bắt đầu", Color(0xFF2F6FE4), Color.White, Modifier.weight(1f), onStart)
            BarButton("Lộ trình", if (stepsShown) Color(0xFF2F6FE4) else c.inner, if (stepsShown) Color.White else accent, Modifier.weight(1f), onSteps)
            BarButton("Dừng", Color(0xFFD9433B), Color.White, Modifier.weight(1f), onStop)
        }
    }
}

@Composable
private fun BarButton(label: String, background: Color, tint: Color, modifier: Modifier, onClick: () -> Unit) = Box(
    modifier.heightIn(min = 44.dp).clip(CircleShape).background(background).clickable(onClick = onClick), contentAlignment = Alignment.Center
) { Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1) }
