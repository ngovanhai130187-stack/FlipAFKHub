package com.flipafk.hub.ui.driving

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import com.flipafk.hub.model.DrivingVehicleType

/**
 * Bộ phương tiện 3D Chibi ngộ nghĩnh, dễ thương (Pixdesk Pro Driving Cockpit):
 * - Gồm cả phiên bản chân dung 3D nghiêng (hiển thị trong bộ chọn xe & bảng táp-lô)
 * - Và phiên bản 3D góc nhìn bản đồ có bóng đổ, đèn pha, mắt dễ thương và hiệu ứng nhún sống động!
 */
@Composable
fun Cute3dVehiclePreviewBadge(
    vehicleType: DrivingVehicleType,
    size: Dp,
    animateBounce: Boolean = true,
    modifier: Modifier = Modifier
) {
    val bounceOffset = if (animateBounce) {
        val inf = rememberInfiniteTransition(label = "cute3d_bounce_${vehicleType.id}")
        val v by inf.animateFloat(
            initialValue = -0.025f,
            targetValue = 0.025f,
            animationSpec = infiniteRepeatable(
                animation = tween(950, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "cute3d_bob"
        )
        v
    } else 0f

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        if (w <= 1f || h <= 1f) return@Canvas
        val bobY = h * bounceOffset

        // Bóng 3D mềm dưới gầm xe
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x66000000), Color(0x00000000)),
                center = Offset(w * 0.50f, h * 0.85f),
                radius = w * 0.44f
            ),
            topLeft = Offset(w * 0.08f, h * 0.74f),
            size = Size(w * 0.84f, h * 0.22f)
        )

        when (vehicleType) {
            DrivingVehicleType.CAR -> drawCute3dCarSide(w, h, bobY)
            DrivingVehicleType.SPORT -> drawCute3dSportSide(w, h, bobY)
            DrivingVehicleType.SUV -> drawCute3dSuvSide(w, h, bobY)
            DrivingVehicleType.MOTORBIKE -> drawCute3dScooterSide(w, h, bobY)
            DrivingVehicleType.TRUCK -> drawCute3dTruckSide(w, h, bobY)
            DrivingVehicleType.BUS -> drawCute3dBusSide(w, h, bobY)
            DrivingVehicleType.ARROW -> drawCute3dRocketSide(w, h, bobY)
        }
    }
}

private fun DrawScope.drawCuteWheel(cx: Float, cy: Float, r: Float) {
    drawCircle(Color(0xFF0F172A), radius = r, center = Offset(cx, cy))
    drawCircle(Color(0xFF334155), radius = r * 0.72f, center = Offset(cx, cy))
    drawCircle(Color(0xFFE2E8F0), radius = r * 0.45f, center = Offset(cx, cy))
    drawCircle(Color(0xFF94A3B8), radius = r * 0.18f, center = Offset(cx, cy))
    // Điểm phản quang bóng 3D trên lốp
    drawCircle(Color(0x80FFFFFF), radius = r * 0.15f, center = Offset(cx - r * 0.25f, cy - r * 0.25f))
}

private fun DrawScope.drawCuteEyesAndSmile(
    leftEye: Offset,
    rightEye: Offset,
    eyeR: Float,
    smileCenter: Offset,
    smileWidth: Float
) {
    // Mắt tròn long lanh kiểu Pixar/Chibi
    listOf(leftEye, rightEye).forEach { e ->
        drawCircle(Color.White, radius = eyeR * 1.18f, center = e)
        drawCircle(Color(0xFF0F172A), radius = eyeR * 0.72f, center = Offset(e.x + eyeR * 0.14f, e.y))
        drawCircle(Color.White, radius = eyeR * 0.28f, center = Offset(e.x - eyeR * 0.12f, e.y - eyeR * 0.24f))
    }
    // Má hồng dễ thương
    drawOval(
        color = Color(0x88FB7185),
        topLeft = Offset(leftEye.x - eyeR * 1.55f, leftEye.y + eyeR * 0.85f),
        size = Size(eyeR * 1.5f, eyeR * 0.85f)
    )
    drawOval(
        color = Color(0x88FB7185),
        topLeft = Offset(rightEye.x + eyeR * 0.15f, rightEye.y + eyeR * 0.85f),
        size = Size(eyeR * 1.5f, eyeR * 0.85f)
    )
    // Nụ cười mỉm dễ thương
    drawArc(
        color = Color(0xFF1E293B),
        startAngle = 15f,
        sweepAngle = 150f,
        useCenter = false,
        topLeft = Offset(smileCenter.x - smileWidth / 2f, smileCenter.y - smileWidth * 0.35f),
        size = Size(smileWidth, smileWidth * 0.65f),
        style = Stroke(width = (eyeR * 0.42f).coerceAtLeast(1.6f), cap = StrokeCap.Round)
    )
}

private fun DrawScope.drawCute3dCarSide(w: Float, h: Float, bobY: Float) {
    // Vỏ mui tròn 3D kiểu Beetle/Mini Cooper dễ thương (xanh trời bóng)
    drawRoundRect(
        brush = Brush.verticalGradient(
            listOf(Color(0xFF60A5FA), Color(0xFF2563EB), Color(0xFF1D4ED8))
        ),
        topLeft = Offset(w * 0.16f, h * 0.22f + bobY),
        size = Size(w * 0.66f, h * 0.34f),
        cornerRadius = CornerRadius(w * 0.24f, w * 0.24f)
    )
    // Ánh sáng bóng 3D trên nóc xe
    drawOval(
        color = Color(0x66FFFFFF),
        topLeft = Offset(w * 0.28f, h * 0.25f + bobY),
        size = Size(w * 0.36f, h * 0.08f)
    )
    // Kính chắn gió xanh ngọc có phản chiếu
    drawRoundRect(
        brush = Brush.linearGradient(listOf(Color(0xFFE0F2FE), Color(0xFF7DD3FC))),
        topLeft = Offset(w * 0.24f, h * 0.29f + bobY),
        size = Size(w * 0.50f, h * 0.20f),
        cornerRadius = CornerRadius(w * 0.14f, w * 0.14f)
    )
    // Thân dưới mũm mĩm 3D
    drawRoundRect(
        brush = Brush.verticalGradient(
            listOf(Color(0xFF3B82F6), Color(0xFF1D4ED8), Color(0xFF1E3A8A))
        ),
        topLeft = Offset(w * 0.08f, h * 0.45f + bobY),
        size = Size(w * 0.84f, h * 0.28f),
        cornerRadius = CornerRadius(w * 0.15f, w * 0.15f)
    )
    // Cản chrome 3D bóng phía dưới
    drawRoundRect(
        color = Color(0xFFE2E8F0),
        topLeft = Offset(w * 0.10f, h * 0.67f + bobY),
        size = Size(w * 0.80f, h * 0.06f),
        cornerRadius = CornerRadius(w * 0.04f, w * 0.04f)
    )
    // Đèn pha tròn phát sáng vàng ấm 2 bên + mắt dễ thương
    drawCircle(Color(0xFFFEF08A), radius = w * 0.075f, center = Offset(w * 0.84f, h * 0.56f + bobY))
    drawCircle(Color.White, radius = w * 0.042f, center = Offset(w * 0.85f, h * 0.55f + bobY))
    drawCircle(Color(0xFFF87171), radius = w * 0.055f, center = Offset(w * 0.14f, h * 0.56f + bobY))

    drawCuteEyesAndSmile(
        leftEye = Offset(w * 0.40f, h * 0.39f + bobY),
        rightEye = Offset(w * 0.62f, h * 0.39f + bobY),
        eyeR = w * 0.058f,
        smileCenter = Offset(w * 0.51f, h * 0.57f + bobY),
        smileWidth = w * 0.18f
    )
    // 2 bánh xe 3D
    drawCuteWheel(w * 0.27f, h * 0.74f + bobY * 0.4f, w * 0.115f)
    drawCuteWheel(w * 0.73f, h * 0.74f + bobY * 0.4f, w * 0.115f)
}

private fun DrawScope.drawCute3dSportSide(w: Float, h: Float, bobY: Float) {
    // Cánh gió đuôi thể thao 3D
    val wing = Path().apply {
        moveTo(w * 0.08f, h * 0.38f + bobY)
        lineTo(w * 0.24f, h * 0.34f + bobY)
        lineTo(w * 0.26f, h * 0.48f + bobY)
        lineTo(w * 0.13f, h * 0.48f + bobY)
        close()
    }
    drawPath(wing, color = Color(0xFF991B1B))
    // Mui siêu xe khí động học bóng đỏ rực
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(Color(0xFFF87171), Color(0xFFEF4444), Color(0xFFB91C1C))),
        topLeft = Offset(w * 0.22f, h * 0.27f + bobY),
        size = Size(w * 0.54f, h * 0.26f),
        cornerRadius = CornerRadius(w * 0.20f, w * 0.20f)
    )
    // Kính lái siêu xe ánh xanh cyan
    drawRoundRect(
        brush = Brush.linearGradient(listOf(Color(0xFFCFFAFE), Color(0xFF22D3EE))),
        topLeft = Offset(w * 0.28f, h * 0.32f + bobY),
        size = Size(w * 0.44f, h * 0.16f),
        cornerRadius = CornerRadius(w * 0.11f, w * 0.11f)
    )
    // Thân siêu xe thấp, vuốt nhọn 3D
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(Color(0xFFEF4444), Color(0xFFDC2626), Color(0xFF7F1D1D))),
        topLeft = Offset(w * 0.07f, h * 0.47f + bobY),
        size = Size(w * 0.87f, h * 0.25f),
        cornerRadius = CornerRadius(w * 0.13f, w * 0.13f)
    )
    // Sọc đua trắng thể thao
    drawRoundRect(
        color = Color(0xEEFFFFFF),
        topLeft = Offset(w * 0.12f, h * 0.57f + bobY),
        size = Size(w * 0.74f, h * 0.055f),
        cornerRadius = CornerRadius(w * 0.03f, w * 0.03f)
    )
    // Đèn LED pha sắc nét + mắt chibi cực ngầu
    drawOval(Color(0xFF67E8F9), Offset(w * 0.79f, h * 0.52f + bobY), Size(w * 0.13f, h * 0.08f))
    drawCuteEyesAndSmile(
        leftEye = Offset(w * 0.41f, h * 0.40f + bobY),
        rightEye = Offset(w * 0.61f, h * 0.40f + bobY),
        eyeR = w * 0.052f,
        smileCenter = Offset(w * 0.52f, h * 0.59f + bobY),
        smileWidth = w * 0.16f
    )
    drawCuteWheel(w * 0.26f, h * 0.73f + bobY * 0.4f, w * 0.115f)
    drawCuteWheel(w * 0.75f, h * 0.73f + bobY * 0.4f, w * 0.115f)
}

private fun DrawScope.drawCute3dSuvSide(w: Float, h: Float, bobY: Float) {
    // Giá nóc hành lý 3D dễ thương
    drawRoundRect(
        color = Color(0xFF334155),
        topLeft = Offset(w * 0.22f, h * 0.16f + bobY),
        size = Size(w * 0.48f, h * 0.06f),
        cornerRadius = CornerRadius(w * 0.03f, w * 0.03f)
    )
    // Thân SUV vuông bầu 3D xanh ngọc lục bảo
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(Color(0xFF34D399), Color(0xFF10B981), Color(0xFF047857))),
        topLeft = Offset(w * 0.13f, h * 0.21f + bobY),
        size = Size(w * 0.74f, h * 0.51f),
        cornerRadius = CornerRadius(w * 0.14f, w * 0.14f)
    )
    // Ánh bóng 3D nóc xe
    drawRoundRect(
        color = Color(0x55FFFFFF),
        topLeft = Offset(w * 0.22f, h * 0.24f + bobY),
        size = Size(w * 0.50f, h * 0.05f),
        cornerRadius = CornerRadius(w * 0.03f, w * 0.03f)
    )
    // Bánh dự phòng gắn sau đuôi (nét đặc trưng SUV/Jeep dễ thương!)
    drawRoundRect(
        color = Color(0xFF1E293B),
        topLeft = Offset(w * 0.06f, h * 0.39f + bobY),
        size = Size(w * 0.09f, h * 0.24f),
        cornerRadius = CornerRadius(w * 0.04f, w * 0.04f)
    )
    // Kính lái vuông rộng
    drawRoundRect(
        brush = Brush.linearGradient(listOf(Color(0xFFD1FAE5), Color(0xFF6EE7B7))),
        topLeft = Offset(w * 0.21f, h * 0.29f + bobY),
        size = Size(w * 0.58f, h * 0.19f),
        cornerRadius = CornerRadius(w * 0.09f, w * 0.09f)
    )
    // Đèn sương mù tròn cam ấm + cản trước 3D
    drawCircle(Color(0xFFFDE047), radius = w * 0.07f, center = Offset(w * 0.84f, h * 0.56f + bobY))
    drawRoundRect(
        color = Color(0xFF0F172A),
        topLeft = Offset(w * 0.12f, h * 0.66f + bobY),
        size = Size(w * 0.78f, h * 0.07f),
        cornerRadius = CornerRadius(w * 0.04f, w * 0.04f)
    )
    drawCuteEyesAndSmile(
        leftEye = Offset(w * 0.39f, h * 0.38f + bobY),
        rightEye = Offset(w * 0.61f, h * 0.38f + bobY),
        eyeR = w * 0.056f,
        smileCenter = Offset(w * 0.50f, h * 0.57f + bobY),
        smileWidth = w * 0.18f
    )
    drawCuteWheel(w * 0.28f, h * 0.74f + bobY * 0.4f, w * 0.125f)
    drawCuteWheel(w * 0.73f, h * 0.74f + bobY * 0.4f, w * 0.125f)
}

private fun DrawScope.drawCute3dScooterSide(w: Float, h: Float, bobY: Float) {
    // Người lái Chibi đội mũ bảo hiểm tai mèo siêu dễ thương!
    val headCx = w * 0.46f
    val headCy = h * 0.29f + bobY
    // Tai mèo nhỏ trên mũ bảo hiểm
    val leftEar = Path().apply {
        moveTo(headCx - w * 0.11f, headCy - w * 0.07f)
        lineTo(headCx - w * 0.15f, headCy - w * 0.19f)
        lineTo(headCx - w * 0.02f, headCy - w * 0.13f)
        close()
    }
    val rightEar = Path().apply {
        moveTo(headCx + w * 0.11f, headCy - w * 0.07f)
        lineTo(headCx + w * 0.15f, headCy - w * 0.19f)
        lineTo(headCx + w * 0.02f, headCy - w * 0.13f)
        close()
    }
    drawPath(leftEar, color = Color(0xFFEC4899))
    drawPath(rightEar, color = Color(0xFFEC4899))
    // Mũ bảo hiểm bóng 3D
    drawCircle(
        brush = Brush.radialGradient(
            listOf(Color(0xFFF9A8D4), Color(0xFFEC4899), Color(0xFFBE185D)),
            center = Offset(headCx - w * 0.04f, headCy - w * 0.04f),
            radius = w * 0.18f
        ),
        radius = w * 0.15f,
        center = Offset(headCx, headCy)
    )
    // Kính mũ bảo hiểm & mắt dễ thương
    drawRoundRect(
        color = Color(0xFFFEF3C7),
        topLeft = Offset(headCx - w * 0.02f, headCy - w * 0.06f),
        size = Size(w * 0.15f, w * 0.12f),
        cornerRadius = CornerRadius(w * 0.06f, w * 0.06f)
    )
    drawCircle(Color(0xFF0F172A), radius = w * 0.024f, center = Offset(headCx + w * 0.08f, headCy))
    // Áo người lái
    drawRoundRect(
        color = Color(0xFF38BDF8),
        topLeft = Offset(w * 0.34f, h * 0.41f + bobY),
        size = Size(w * 0.24f, h * 0.18f),
        cornerRadius = CornerRadius(w * 0.10f, w * 0.10f)
    )
    // Thân xe tay ga Vespa vàng mật ong 3D
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(Color(0xFFFDE047), Color(0xFFF59E0B), Color(0xFFD97706))),
        topLeft = Offset(w * 0.16f, h * 0.51f + bobY),
        size = Size(w * 0.62f, h * 0.22f),
        cornerRadius = CornerRadius(w * 0.13f, w * 0.13f)
    )
    // Đầu xe tay ga & đèn pha tròn dễ thương
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(Color(0xFFFEF08A), Color(0xFFF59E0B))),
        topLeft = Offset(w * 0.61f, h * 0.35f + bobY),
        size = Size(w * 0.16f, h * 0.34f),
        cornerRadius = CornerRadius(w * 0.08f, w * 0.08f)
    )
    drawCircle(Color(0xFFFFFBEB), radius = w * 0.07f, center = Offset(w * 0.78f, h * 0.43f + bobY))
    drawCircle(Color(0xFFFACC15), radius = w * 0.07f, center = Offset(w * 0.78f, h * 0.43f + bobY), style = Stroke(2.2f))
    // Yên xe nâu mềm
    drawRoundRect(
        color = Color(0xFF78350F),
        topLeft = Offset(w * 0.24f, h * 0.49f + bobY),
        size = Size(w * 0.30f, h * 0.07f),
        cornerRadius = CornerRadius(w * 0.04f, w * 0.04f)
    )
    drawCuteWheel(w * 0.28f, h * 0.74f + bobY * 0.4f, w * 0.115f)
    drawCuteWheel(w * 0.72f, h * 0.74f + bobY * 0.4f, w * 0.115f)
}

private fun DrawScope.drawCute3dTruckSide(w: Float, h: Float, bobY: Float) {
    // Thùng hàng 3D màu kem trắng sáng bóng
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFE2E8F0), Color(0xFFCBD5E1))),
        topLeft = Offset(w * 0.09f, h * 0.20f + bobY),
        size = Size(w * 0.50f, h * 0.47f),
        cornerRadius = CornerRadius(w * 0.09f, w * 0.09f)
    )
    // Sọc trang trí xanh trên thùng hàng
    drawRoundRect(
        color = Color(0xFF38BDF8),
        topLeft = Offset(w * 0.13f, h * 0.40f + bobY),
        size = Size(w * 0.42f, h * 0.08f),
        cornerRadius = CornerRadius(w * 0.03f, w * 0.03f)
    )
    // Cabin đầu xe tải 3D cam san hô rực rỡ
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(Color(0xFFFB923C), Color(0xFFF97316), Color(0xFFC2410C))),
        topLeft = Offset(w * 0.55f, h * 0.31f + bobY),
        size = Size(w * 0.35f, h * 0.39f),
        cornerRadius = CornerRadius(w * 0.11f, w * 0.11f)
    )
    // Kính cabin + mắt dễ thương
    drawRoundRect(
        brush = Brush.linearGradient(listOf(Color(0xFFE0F2FE), Color(0xFF7DD3FC))),
        topLeft = Offset(w * 0.61f, h * 0.36f + bobY),
        size = Size(w * 0.24f, h * 0.16f),
        cornerRadius = CornerRadius(w * 0.06f, w * 0.06f)
    )
    drawCircle(Color.White, radius = w * 0.045f, center = Offset(w * 0.70f, h * 0.44f + bobY))
    drawCircle(Color(0xFF0F172A), radius = w * 0.026f, center = Offset(w * 0.71f, h * 0.44f + bobY))
    drawCircle(Color.White, radius = w * 0.045f, center = Offset(w * 0.80f, h * 0.44f + bobY))
    drawCircle(Color(0xFF0F172A), radius = w * 0.026f, center = Offset(w * 0.81f, h * 0.44f + bobY))
    // Đèn pha vàng ấm
    drawCircle(Color(0xFFFEF08A), radius = w * 0.055f, center = Offset(w * 0.86f, h * 0.60f + bobY))
    // Khung gầm xe tải
    drawRoundRect(
        color = Color(0xFF334155),
        topLeft = Offset(w * 0.10f, h * 0.65f + bobY),
        size = Size(w * 0.78f, h * 0.07f),
        cornerRadius = CornerRadius(w * 0.03f, w * 0.03f)
    )
    drawCuteWheel(w * 0.26f, h * 0.74f + bobY * 0.4f, w * 0.115f)
    drawCuteWheel(w * 0.74f, h * 0.74f + bobY * 0.4f, w * 0.115f)
}

private fun DrawScope.drawCute3dBusSide(w: Float, h: Float, bobY: Float) {
    // Thân xe buýt 3D tròn trĩnh 2 tông màu (kem + xanh dương)
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(Color(0xFFFDE68A), Color(0xFFFBBF24), Color(0xFFF59E0B))),
        topLeft = Offset(w * 0.09f, h * 0.22f + bobY),
        size = Size(w * 0.82f, h * 0.50f),
        cornerRadius = CornerRadius(w * 0.15f, w * 0.15f)
    )
    // Nửa dưới xanh biển tươi
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(Color(0xFF38BDF8), Color(0xFF0284C7))),
        topLeft = Offset(w * 0.09f, h * 0.50f + bobY),
        size = Size(w * 0.82f, h * 0.22f),
        cornerRadius = CornerRadius(w * 0.12f, w * 0.12f)
    )
    // 3 ô cửa sổ kính xanh sáng
    for (i in 0..2) {
        drawRoundRect(
            brush = Brush.linearGradient(listOf(Color(0xFFE0F2FE), Color(0xFF7DD3FC))),
            topLeft = Offset(w * (0.15f + i * 0.24f), h * 0.30f + bobY),
            size = Size(w * 0.20f, h * 0.17f),
            cornerRadius = CornerRadius(w * 0.05f, w * 0.05f)
        )
    }
    // Mắt dễ thương ở cửa kính trước & nụ cười
    drawCuteEyesAndSmile(
        leftEye = Offset(w * 0.49f, h * 0.39f + bobY),
        rightEye = Offset(w * 0.72f, h * 0.39f + bobY),
        eyeR = w * 0.050f,
        smileCenter = Offset(w * 0.61f, h * 0.58f + bobY),
        smileWidth = w * 0.18f
    )
    drawCircle(Color(0xFFFEF08A), radius = w * 0.055f, center = Offset(w * 0.87f, h * 0.61f + bobY))
    drawCuteWheel(w * 0.26f, h * 0.74f + bobY * 0.4f, w * 0.115f)
    drawCuteWheel(w * 0.74f, h * 0.74f + bobY * 0.4f, w * 0.115f)
}

private fun DrawScope.drawCute3dRocketSide(w: Float, h: Float, bobY: Float) {
    // Ngọn lửa đẩy phát sáng phía đuôi
    val flame = Path().apply {
        moveTo(w * 0.50f, h * 0.86f + bobY)
        lineTo(w * 0.37f, h * 0.68f + bobY)
        lineTo(w * 0.63f, h * 0.68f + bobY)
        close()
    }
    drawPath(flame, brush = Brush.verticalGradient(listOf(Color(0xFFFEF08A), Color(0xFFF97316))))
    // 2 cánh tên lửa 3D
    val leftFin = Path().apply {
        moveTo(w * 0.32f, h * 0.52f + bobY)
        lineTo(w * 0.16f, h * 0.72f + bobY)
        lineTo(w * 0.36f, h * 0.68f + bobY)
        close()
    }
    val rightFin = Path().apply {
        moveTo(w * 0.68f, h * 0.52f + bobY)
        lineTo(w * 0.84f, h * 0.72f + bobY)
        lineTo(w * 0.64f, h * 0.68f + bobY)
        close()
    }
    drawPath(leftFin, color = Color(0xFFEC4899))
    drawPath(rightFin, color = Color(0xFFEC4899))
    // Thân tên lửa mũm mĩm 3D
    val body = Path().apply {
        moveTo(w * 0.50f, h * 0.12f + bobY)
        cubicTo(w * 0.74f, h * 0.26f + bobY, w * 0.72f, h * 0.58f + bobY, w * 0.64f, h * 0.71f + bobY)
        lineTo(w * 0.36f, h * 0.71f + bobY)
        cubicTo(w * 0.28f, h * 0.58f + bobY, w * 0.26f, h * 0.26f + bobY, w * 0.50f, h * 0.12f + bobY)
        close()
    }
    drawPath(
        body,
        brush = Brush.horizontalGradient(listOf(Color(0xFF38BDF8), Color(0xFF0EA5E9), Color(0xFF0284C7)))
    )
    drawPath(body, color = Color.White, style = Stroke(width = 2.2f))
    // Ô cửa sổ tròn tên lửa + mắt dễ thương
    drawCircle(Color(0xFFE0F2FE), radius = w * 0.13f, center = Offset(w * 0.50f, h * 0.45f + bobY))
    drawCircle(Color.White, radius = w * 0.13f, center = Offset(w * 0.50f, h * 0.45f + bobY), style = Stroke(2.2f))
    drawCircle(Color(0xFF0F172A), radius = w * 0.032f, center = Offset(w * 0.45f, h * 0.44f + bobY))
    drawCircle(Color(0xFF0F172A), radius = w * 0.032f, center = Offset(w * 0.55f, h * 0.44f + bobY))
    drawCircle(Color.White, radius = w * 0.012f, center = Offset(w * 0.44f, h * 0.43f + bobY))
    drawCircle(Color.White, radius = w * 0.012f, center = Offset(w * 0.54f, h * 0.43f + bobY))
}

/**
 * Vẽ Phương tiện 3D Chibi dễ thương TRỰC TIẾP trên Bản đồ Lái xe (xoay mượt theo hướng xe chạy,
 * có vòng phát sáng GPS, bóng 3D nổi khối, chùm sáng đèn pha và chi tiết dễ thương sắc nét!).
 */
fun DrawScope.drawCute3dVehicleOnMap(
    center: Offset,
    headingDeg: Float,
    vehicleType: DrivingVehicleType,
    pulseScale: Float = 1f
) {
    val safePulse = pulseScale.coerceIn(0.65f, 1.40f)
    val radarRadius = (44f * safePulse).coerceAtLeast(16f)
    // Vòng sóng radar GPS phát sáng quanh xe
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color(0x5538BDF8), Color(0x140A84FF), Color.Transparent),
            center = center,
            radius = radarRadius
        ),
        radius = radarRadius,
        center = center
    )

    rotate(degrees = headingDeg, pivot = center) {
        // Chùm sáng đèn pha 3D phía trước xe
        val beamPath = Path().apply {
            moveTo(center.x - 7f, center.y - 16f)
            lineTo(center.x - 28f, center.y - 60f)
            lineTo(center.x + 28f, center.y - 60f)
            lineTo(center.x + 7f, center.y - 16f)
            close()
        }
        drawPath(
            path = beamPath,
            brush = Brush.verticalGradient(
                colors = listOf(Color(0x00FEF08A), Color(0x66FEF08A)),
                startY = center.y - 60f,
                endY = center.y - 14f
            )
        )

        // Bóng đổ 3D mềm lệch nhẹ xuống dưới-phải tạo chiều sâu nổi hẳn khỏi mặt đường!
        drawOval(
            color = Color(0x66000000),
            topLeft = Offset(center.x - 16f, center.y - 20f),
            size = Size(36f, 48f)
        )

        when (vehicleType) {
            DrivingVehicleType.CAR -> {
                // 4 bánh xe nhỏ nhô nhẹ tạo nét chibi mũm mĩm
                drawRoundRect(Color(0xFF0F172A), Offset(center.x - 16f, center.y - 14f), Size(5f, 10f), CornerRadius(2.5f, 2.5f))
                drawRoundRect(Color(0xFF0F172A), Offset(center.x + 11f, center.y - 14f), Size(5f, 10f), CornerRadius(2.5f, 2.5f))
                drawRoundRect(Color(0xFF0F172A), Offset(center.x - 16f, center.y + 6f), Size(5f, 10f), CornerRadius(2.5f, 2.5f))
                drawRoundRect(Color(0xFF0F172A), Offset(center.x + 11f, center.y + 6f), Size(5f, 10f), CornerRadius(2.5f, 2.5f))
                // Thân 3D xanh dương bóng
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(Color(0xFF60A5FA), Color(0xFF2563EB), Color(0xFF1E40AF))),
                    topLeft = Offset(center.x - 14f, center.y - 23f),
                    size = Size(28f, 46f),
                    cornerRadius = CornerRadius(11f, 11f)
                )
                drawRoundRect(Color.White, Offset(center.x - 14f, center.y - 23f), Size(28f, 46f), CornerRadius(11f, 11f), style = Stroke(2.2f))
                // Kính lái có 2 mắt dễ thương nhìn thẳng phía trước!
                drawRoundRect(Color(0xFFE0F2FE), Offset(center.x - 10f, center.y - 14f), Size(20f, 11f), CornerRadius(5f, 5f))
                drawCircle(Color(0xFF0F172A), 2.8f, Offset(center.x - 4.5f, center.y - 9.5f))
                drawCircle(Color(0xFF0F172A), 2.8f, Offset(center.x + 4.5f, center.y - 9.5f))
                drawCircle(Color.White, 1.1f, Offset(center.x - 5.3f, center.y - 10.5f))
                drawCircle(Color.White, 1.1f, Offset(center.x + 3.7f, center.y - 10.5f))
                // Nóc bóng 3D + đèn pha & đèn hậu
                drawRoundRect(Color(0xFF93C5FD), Offset(center.x - 9f, center.y - 1f), Size(18f, 13f), CornerRadius(6f, 6f))
                drawCircle(Color(0xFFFEF08A), 3.2f, Offset(center.x - 8f, center.y - 21f))
                drawCircle(Color(0xFFFEF08A), 3.2f, Offset(center.x + 8f, center.y - 21f))
                drawRoundRect(Color(0xFFEF4444), Offset(center.x - 10f, center.y + 19f), Size(6f, 3.5f), CornerRadius(2f, 2f))
                drawRoundRect(Color(0xFFEF4444), Offset(center.x + 4f, center.y + 19f), Size(6f, 3.5f), CornerRadius(2f, 2f))
            }

            DrivingVehicleType.SPORT -> {
                // Thân siêu xe đỏ 3D vuốt thể thao
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(Color(0xFFF87171), Color(0xFFDC2626), Color(0xFF991B1B))),
                    topLeft = Offset(center.x - 14.5f, center.y - 25f),
                    size = Size(29f, 50f),
                    cornerRadius = CornerRadius(12f, 12f)
                )
                drawRoundRect(Color.White, Offset(center.x - 14.5f, center.y - 25f), Size(29f, 50f), CornerRadius(12f, 12f), style = Stroke(2.2f))
                // Sọc đua đôi màu trắng
                drawRect(Color(0xDDFFFFFF), Offset(center.x - 3.5f, center.y - 23f), Size(2.5f, 46f))
                drawRect(Color(0xDDFFFFFF), Offset(center.x + 1.0f, center.y - 23f), Size(2.5f, 46f))
                // Kính lái cyan + mắt ngầu
                drawRoundRect(Color(0xFFA5F3FC), Offset(center.x - 10f, center.y - 13f), Size(20f, 10f), CornerRadius(5f, 5f))
                drawCircle(Color(0xFF0F172A), 2.5f, Offset(center.x - 4.5f, center.y - 8.5f))
                drawCircle(Color(0xFF0F172A), 2.5f, Offset(center.x + 4.5f, center.y - 8.5f))
                // Cánh gió đuôi thể thao
                drawRoundRect(Color(0xFF450A0A), Offset(center.x - 15f, center.y + 17f), Size(30f, 6f), CornerRadius(3f, 3f))
                // Đèn LED pha xanh băng
                drawCircle(Color(0xFF67E8F9), 3.3f, Offset(center.x - 8.5f, center.y - 22f))
                drawCircle(Color(0xFF67E8F9), 3.3f, Offset(center.x + 8.5f, center.y - 22f))
            }

            DrivingVehicleType.SUV -> {
                // Thân SUV vuông bầu 3D xanh ngọc
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(Color(0xFF34D399), Color(0xFF059669), Color(0xFF065F46))),
                    topLeft = Offset(center.x - 15.5f, center.y - 24f),
                    size = Size(31f, 48f),
                    cornerRadius = CornerRadius(9f, 9f)
                )
                drawRoundRect(Color.White, Offset(center.x - 15.5f, center.y - 24f), Size(31f, 48f), CornerRadius(9f, 9f), style = Stroke(2.2f))
                // Kính trước + mắt dễ thương
                drawRoundRect(Color(0xFFD1FAE5), Offset(center.x - 11.5f, center.y - 15f), Size(23f, 10f), CornerRadius(4f, 4f))
                drawCircle(Color(0xFF0F172A), 2.7f, Offset(center.x - 5f, center.y - 10f))
                drawCircle(Color(0xFF0F172A), 2.7f, Offset(center.x + 5f, center.y - 10f))
                // Giá nóc hành lý 3D
                drawRoundRect(Color(0xFF1E293B), Offset(center.x - 10f, center.y - 2f), Size(20f, 17f), CornerRadius(4f, 4f), style = Stroke(2.4f))
                drawLine(Color(0xFF1E293B), Offset(center.x - 10f, center.y + 4f), Offset(center.x + 10f, center.y + 4f), strokeWidth = 2f)
                drawLine(Color(0xFF1E293B), Offset(center.x - 10f, center.y + 10f), Offset(center.x + 10f, center.y + 10f), strokeWidth = 2f)
                // Bánh dự phòng sau đuôi + đèn pha vàng
                drawRoundRect(Color(0xFF0F172A), Offset(center.x - 6f, center.y + 22f), Size(12f, 5f), CornerRadius(2.5f, 2.5f))
                drawCircle(Color(0xFFFDE047), 3.3f, Offset(center.x - 9.5f, center.y - 22f))
                drawCircle(Color(0xFFFDE047), 3.3f, Offset(center.x + 9.5f, center.y - 22f))
            }

            DrivingVehicleType.MOTORBIKE -> {
                // Tay lái + gương tròn dễ thương
                drawLine(Color.White, Offset(center.x - 16f, center.y - 11f), Offset(center.x + 16f, center.y - 11f), strokeWidth = 4f, cap = StrokeCap.Round)
                drawCircle(Color(0xFFCBD5E1), 3.2f, Offset(center.x - 15f, center.y - 13f))
                drawCircle(Color(0xFFCBD5E1), 3.2f, Offset(center.x + 15f, center.y - 13f))
                // Thân xe tay ga vàng mật ong 3D
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(Color(0xFFFDE047), Color(0xFFF59E0B), Color(0xFFD97706))),
                    topLeft = Offset(center.x - 8.5f, center.y - 21f),
                    size = Size(17f, 42f),
                    cornerRadius = CornerRadius(8.5f, 8.5f)
                )
                drawRoundRect(Color.White, Offset(center.x - 8.5f, center.y - 21f), Size(17f, 42f), CornerRadius(8.5f, 8.5f), style = Stroke(2f))
                // Đèn pha tròn phía trước
                drawCircle(Color(0xFFFFFBEB), 4.2f, Offset(center.x, center.y - 19f))
                // Mũ bảo hiểm tai mèo màu hồng siêu đáng yêu của người lái!
                val helmCenter = Offset(center.x, center.y - 1f)
                drawCircle(Color(0xFFEC4899), 3.5f, Offset(helmCenter.x - 6f, helmCenter.y - 6f))
                drawCircle(Color(0xFFEC4899), 3.5f, Offset(helmCenter.x + 6f, helmCenter.y - 6f))
                drawCircle(Color(0xFFF472B6), 8.2f, helmCenter)
                drawCircle(Color.White, 8.2f, helmCenter, style = Stroke(2f))
                drawCircle(Color(0x77FFFFFF), 2.5f, Offset(helmCenter.x - 2.5f, helmCenter.y - 2.5f))
            }

            DrivingVehicleType.TRUCK -> {
                // Thùng xe tải trắng kem 3D
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFE2E8F0))),
                    topLeft = Offset(center.x - 14f, center.y - 6f),
                    size = Size(28f, 32f),
                    cornerRadius = CornerRadius(5f, 5f)
                )
                drawRoundRect(Color(0xFF94A3B8), Offset(center.x - 14f, center.y - 6f), Size(28f, 32f), CornerRadius(5f, 5f), style = Stroke(1.8f))
                // Cabin cam san hô dễ thương
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(Color(0xFFFB923C), Color(0xFFEA580C))),
                    topLeft = Offset(center.x - 13.5f, center.y - 25f),
                    size = Size(27f, 18f),
                    cornerRadius = CornerRadius(7f, 7f)
                )
                drawRoundRect(Color.White, Offset(center.x - 13.5f, center.y - 25f), Size(27f, 18f), CornerRadius(7f, 7f), style = Stroke(2f))
                drawRoundRect(Color(0xFFE0F2FE), Offset(center.x - 10f, center.y - 21f), Size(20f, 8f), CornerRadius(3.5f, 3.5f))
                drawCircle(Color(0xFF0F172A), 2.4f, Offset(center.x - 4.5f, center.y - 17f))
                drawCircle(Color(0xFF0F172A), 2.4f, Offset(center.x + 4.5f, center.y - 17f))
                drawCircle(Color(0xFFFEF08A), 3.2f, Offset(center.x - 8.5f, center.y - 24f))
                drawCircle(Color(0xFFFEF08A), 3.2f, Offset(center.x + 8.5f, center.y - 24f))
            }

            DrivingVehicleType.BUS -> {
                // Xe buýt 3D dài 2 tông vàng-xanh dễ thương
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(Color(0xFFFDE047), Color(0xFFF59E0B), Color(0xFF0284C7))),
                    topLeft = Offset(center.x - 14.5f, center.y - 27f),
                    size = Size(29f, 54f),
                    cornerRadius = CornerRadius(8.5f, 8.5f)
                )
                drawRoundRect(Color.White, Offset(center.x - 14.5f, center.y - 27f), Size(29f, 54f), CornerRadius(8.5f, 8.5f), style = Stroke(2.2f))
                // Kính lái phía trước + mắt dễ thương
                drawRoundRect(Color(0xFFE0F2FE), Offset(center.x - 11f, center.y - 23f), Size(22f, 9f), CornerRadius(4f, 4f))
                drawCircle(Color(0xFF0F172A), 2.5f, Offset(center.x - 5f, center.y - 18.5f))
                drawCircle(Color(0xFF0F172A), 2.5f, Offset(center.x + 5f, center.y - 18.5f))
                // Cửa sổ trời / điều hòa nóc xe buýt 3D
                drawRoundRect(Color(0xFFF8FAFC), Offset(center.x - 8f, center.y - 6f), Size(16f, 14f), CornerRadius(4f, 4f))
                drawRoundRect(Color(0xFFCBD5E1), Offset(center.x - 8f, center.y + 12f), Size(16f, 8f), CornerRadius(3f, 3f))
                drawCircle(Color(0xFFFEF08A), 3.2f, Offset(center.x - 9f, center.y - 26f))
                drawCircle(Color(0xFFFEF08A), 3.2f, Offset(center.x + 9f, center.y - 26f))
            }

            DrivingVehicleType.ARROW -> {
                // Tên lửa dẫn đường 3D dễ thương có cánh hồng & đuôi lửa vàng!
                val flame = Path().apply {
                    moveTo(center.x, center.y + 28f)
                    lineTo(center.x - 8f, center.y + 13f)
                    lineTo(center.x + 8f, center.y + 13f)
                    close()
                }
                drawPath(flame, brush = Brush.verticalGradient(listOf(Color(0xFFFEF08A), Color(0xFFF97316))))
                val rocket = Path().apply {
                    moveTo(center.x, center.y - 26f)
                    lineTo(center.x + 17f, center.y + 15f)
                    lineTo(center.x, center.y + 7f)
                    lineTo(center.x - 17f, center.y + 15f)
                    close()
                }
                drawPath(
                    rocket,
                    brush = Brush.verticalGradient(listOf(Color(0xFF67E8F9), Color(0xFF0EA5E9), Color(0xFF2563EB)))
                )
                drawPath(rocket, color = Color.White, style = Stroke(width = 2.6f, join = StrokeJoin.Round))
                drawCircle(Color(0xFFE0F2FE), 4.5f, Offset(center.x, center.y - 4f))
            }
        }
    }
}
