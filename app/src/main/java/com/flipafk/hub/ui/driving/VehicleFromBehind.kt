package com.flipafk.hub.ui.driving

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import com.flipafk.hub.model.DrivingVehicleType

private val Paint1 = Color(0xFF7FB2FF)
private val Paint2 = Color(0xFF2F6FE4)
private val Paint3 = Color(0xFF1B3F94)
/** Xe và áo người lái khác màu xanh của tuyến đường để không chìm vào nhau. */
private val Pearl1 = Color(0xFFFFFFFF)
private val Pearl2 = Color(0xFFDDE5F0)
private val Pearl3 = Color(0xFF8E9DB5)
private val Jacket1 = Color(0xFFFFC46B)
private val Jacket2 = Color(0xFFF59331)
private val Jacket3 = Color(0xFFB65B12)
private val Rubber = Color(0xFF10151F)
private val TailRed = Color(0xFFFF4D4F)

/**
 * Xe của người dùng nhìn từ phía sau và hơi từ trên xuống. Gốc toạ độ là chỗ bánh chạm đất, y âm là lên cao,
 * 1 đơn vị là 1 mét trên đường; xe vẽ to hơn thật để dễ nhìn.
 */
internal fun DrawScope.drawVehicleFromBehind(vehicle: DrivingVehicleType, ground: Offset, pixelsPerMeter: Float) = withTransform({
    translate(ground.x, ground.y)
    scale(pixelsPerMeter, pixelsPerMeter, Offset.Zero)
}) {
    when (vehicle) {
        DrivingVehicleType.CAR -> { shadow(2.7f, 1.1f); car() }
        DrivingVehicleType.SUV -> { shadow(2.8f, 1.2f); withTransform({ scale(1.03f, 1.18f, Offset.Zero) }) { car(roofRails = true) } }
        DrivingVehicleType.TRUCK -> { shadow(3f, 1.3f); truck() }
        DrivingVehicleType.MOTORBIKE -> { shadow(1.3f, 0.7f); motorbike() }
        DrivingVehicleType.ARROW -> { shadow(2.6f, 1.6f, 0.4f); arrow() }
    }
}

private fun DrawScope.shadow(halfWidth: Float, halfHeight: Float, y: Float = -0.25f) = withTransform({ scale(1f, halfHeight / halfWidth, Offset(0f, y)) }) {
    drawCircle(Brush.radialGradient(listOf(Color(0x99000000), Color(0x66000000), Color.Transparent), Offset(0f, y), halfWidth), halfWidth, Offset(0f, y))
}

private fun vertical(top: Float, bottom: Float, from: Color, to: Color, end: Color? = null) = Brush.verticalGradient(listOfNotNull(from, to, end), top, bottom)

/** Hình đối xứng trái phải: [half] vẽ nửa bên phải từ trục giữa trên xuống trục giữa dưới. */
private fun mirrored(half: List<Offset>, round: Float): Path {
    val points = half + half.reversed().map { Offset(-it.x, it.y) }
    return Path().apply {
        points.forEachIndexed { i, corner ->
            val before = points[(i + points.size - 1) % points.size]
            val after = points[(i + 1) % points.size]
            fun toward(other: Offset): Offset {
                val length = (other - corner).getDistance().coerceAtLeast(0.001f)
                return corner + (other - corner) * (minOf(round, length / 2f) / length)
            }
            val a = toward(before)
            val b = toward(after)
            if (i == 0) moveTo(a.x, a.y) else lineTo(a.x, a.y)
            quadraticTo(corner.x, corner.y, b.x, b.y)
        }
        close()
    }
}

private fun DrawScope.box(brush: Brush, left: Float, top: Float, width: Float, height: Float, round: Float) =
    drawRoundRect(brush, Offset(left, top), Size(width, height), CornerRadius(round))

private fun DrawScope.box(color: Color, left: Float, top: Float, width: Float, height: Float, round: Float) =
    drawRoundRect(color, Offset(left, top), Size(width, height), CornerRadius(round))

private fun DrawScope.tailLight(center: Offset, width: Float, height: Float) {
    drawCircle(Brush.radialGradient(listOf(TailRed.copy(alpha = 0.55f), Color.Transparent), center, width * 1.3f), width * 1.3f, center)
    box(vertical(center.y - height / 2f, center.y + height / 2f, Color(0xFFFF8A80), TailRed, Color(0xFFB91C1C)), center.x - width / 2f, center.y - height / 2f, width, height, height * 0.45f)
}

private fun DrawScope.car(roofRails: Boolean = false) {
    listOf(-1.72f, 1.12f).forEach { box(Rubber, it, -0.85f, 0.6f, 0.9f, 0.2f) }
    // Nóc và khoang kính
    drawPath(mirrored(listOf(Offset(1.02f, -3.3f), Offset(1.3f, -2.75f), Offset(1.72f, -1.65f)), round = 0.35f), vertical(-3.3f, -1.6f, Pearl1, Pearl2, Pearl3))
    drawPath(mirrored(listOf(Offset(0.98f, -2.62f), Offset(1.38f, -1.78f)), round = 0.22f), vertical(-2.62f, -1.78f, Color(0xFF0E1830), Color(0xFF3A5276)))
    drawPath(Path().apply { moveTo(-0.7f, -2.6f); lineTo(-0.25f, -2.6f); lineTo(-0.75f, -1.8f); lineTo(-1.25f, -1.8f); close() }, Color.White.copy(alpha = 0.14f))
    if (roofRails) listOf(-1f, 1f).forEach { drawLine(Color(0xFFD5DEEC), Offset(it * 0.92f, -3.28f), Offset(it * 1.18f, -2.8f), 0.1f, StrokeCap.Round) }
    // Thân xe
    drawPath(mirrored(listOf(Offset(1.62f, -1.86f), Offset(1.98f, -1.4f), Offset(1.98f, -0.6f), Offset(1.75f, -0.3f)), round = 0.35f), vertical(-1.86f, -0.3f, Pearl1, Pearl2, Pearl3))
    drawLine(Color.White.copy(alpha = 0.45f), Offset(-1.4f, -1.76f), Offset(1.4f, -1.76f), 0.06f, StrokeCap.Round)
    // Cản sau, biển số, đèn
    box(Color(0xFF16213A), -1.5f, -0.62f, 3f, 0.34f, 0.16f)
    drawLine(TailRed.copy(alpha = 0.7f), Offset(-1.2f, -1.36f), Offset(1.2f, -1.36f), 0.07f, StrokeCap.Round)
    listOf(-1.52f, 1.52f).forEach { tailLight(Offset(it, -1.36f), 0.68f, 0.3f) }
    box(Color(0xFFF8FAFC), -0.45f, -1.14f, 0.9f, 0.34f, 0.07f)
}

private fun DrawScope.truck() {
    listOf(-1.9f, 1.05f).forEach { box(Rubber, it, -0.95f, 0.85f, 1f, 0.22f) }
    box(Color(0xFF2B3750), -2f, -1.3f, 4f, 0.5f, 0.15f)
    // Nóc thùng, rồi mặt cửa thùng
    drawPath(mirrored(listOf(Offset(1.85f, -5.7f), Offset(2.15f, -5f)), round = 0.18f), vertical(-5.7f, -5f, Color.White, Color(0xFFDCE5F2)))
    box(vertical(-5.1f, -1.2f, Color(0xFFF4F7FC), Color(0xFFB9C6DA)), -2.15f, -5.1f, 4.3f, 3.95f, 0.22f)
    box(Paint2, -2.15f, -2.2f, 4.3f, 0.34f, 0f)
    drawLine(Color(0xFF8D9BB3), Offset(0f, -4.9f), Offset(0f, -1.35f), 0.05f)
    listOf(-0.35f, 0.35f).forEach { drawLine(Color(0xFF9AA8BF), Offset(it, -4.7f), Offset(it, -1.5f), 0.08f, StrokeCap.Round) }
    listOf(-1.62f, 1.62f).forEach { tailLight(Offset(it, -1.05f), 0.62f, 0.27f) }
    box(Color(0xFFFACC15), -0.45f, -1.2f, 0.9f, 0.32f, 0.07f)
}

private fun DrawScope.motorbike() {
    val jacket = vertical(-3.75f, -1.9f, Jacket1, Jacket2, Jacket3)
    // Gương và tay lái
    listOf(-1f, 1f).forEach { side ->
        drawLine(Color(0xFF64748B), Offset(side * 0.5f, -2.55f), Offset(side * 1.12f, -2.65f), 0.13f, StrokeCap.Round)
        drawLine(Color(0xFF94A3B8), Offset(side * 0.92f, -2.65f), Offset(side * 1.12f, -3.12f), 0.06f, StrokeCap.Round)
        drawOval(vertical(-3.35f, -3f, Color(0xFFDCE8F8), Color(0xFF64748B)), Offset(side * 1.15f - 0.21f, -3.35f), Size(0.42f, 0.32f))
    }
    // Bánh sau, chắn bùn, thân xe
    box(vertical(-1.25f, 0.05f, Color(0xFF2A3344), Rubber), -0.21f, -1.25f, 0.42f, 1.3f, 0.21f)
    listOf(-1f, 1f).forEach { drawLine(Color(0xFF7C8AA0), Offset(it * 0.33f, -1.4f), Offset(it * 0.3f, -0.5f), 0.1f, StrokeCap.Round) }
    // Chân người lái ôm hai bên thân xe
    listOf(-1f, 1f).forEach { side ->
        drawPath(Path().apply { moveTo(side * 0.4f, -2.05f); cubicTo(side * 0.95f, -1.95f, side * 0.92f, -1.5f, side * 0.66f, -0.8f) }, Color(0xFF26334D), style = Stroke(0.36f, cap = StrokeCap.Round))
        box(Color(0xFFE2E8F0), side * 0.68f - 0.19f, -0.82f, 0.38f, 0.22f, 0.1f)
    }
    drawPath(mirrored(listOf(Offset(0.42f, -2.1f), Offset(0.6f, -1.65f), Offset(0.36f, -0.95f)), round = 0.24f), vertical(-2.1f, -0.95f, Color(0xFFFF7A70), Color(0xFFE23B3B), Color(0xFF9B1C1C)))
    tailLight(Offset(0f, -1.62f), 0.66f, 0.24f)
    box(Color(0xFFF8FAFC), -0.24f, -1.33f, 0.48f, 0.3f, 0.05f)
    // Tay, lưng áo và mũ bảo hiểm
    listOf(-1f, 1f).forEach { side ->
        drawPath(Path().apply { moveTo(side * 0.56f, -3.4f); cubicTo(side * 0.98f, -3.2f, side * 1.05f, -2.95f, side * 0.92f, -2.66f) }, Jacket2, style = Stroke(0.34f, cap = StrokeCap.Round))
        drawCircle(Color(0xFF1E293B), 0.16f, Offset(side * 0.94f, -2.62f))
    }
    drawPath(mirrored(listOf(Offset(0.5f, -3.75f), Offset(0.74f, -3.4f), Offset(0.5f, -1.95f)), round = 0.28f), jacket)
    drawLine(Color.White.copy(alpha = 0.5f), Offset(-0.42f, -2.95f), Offset(0.42f, -2.95f), 0.1f, StrokeCap.Round)
    val head = Offset(0f, -4.15f)
    drawCircle(Brush.radialGradient(listOf(Color.White, Color(0xFFE2E8F0), Color(0xFF94A3B8)), head + Offset(-0.18f, -0.22f), 0.85f), 0.56f, head)
    drawArc(Paint2, 200f, 140f, false, head - Offset(0.43f, 0.3f), Size(0.86f, 0.86f), style = Stroke(0.12f, cap = StrokeCap.Round))
    box(Color(0xFF1E293B), -0.36f, -3.82f, 0.72f, 0.16f, 0.08f)
}

private fun DrawScope.arrow() {
    fun shape(grow: Float) = mirrored(listOf(Offset(0.12f * grow, -2f * grow), Offset(1.9f * grow, 1.05f * grow), Offset(0.1f, 0.42f * grow)), round = 0.3f)
    drawPath(shape(1.22f), Color.White)
    drawPath(shape(1f), vertical(-2f, 1.05f, Paint1, Paint2))
}
