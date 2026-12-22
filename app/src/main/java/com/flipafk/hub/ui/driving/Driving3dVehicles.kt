package com.flipafk.hub.ui.driving

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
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
 * Bộ phương tiện dẫn đường 3D CHÂN THỰC chuẩn Google Maps:
 * - Ô tô con (Sedan trắng ngọc trai / bạc ánh kim)
 * - Xe máy (Xe tay ga / mô tô thực tế có người lái đội mũ bảo hiểm chuẩn)
 * - Xe tải (Xe tải thùng thực tế có cabin khí động học & thùng hàng kim loại)
 * - Ô tô SUV (SUV thể thao xám titan / xanh đậm có thanh nóc)
 * - Mũi tên định vị Google Maps (Chevron xanh dương viền trắng kinh điển)
 */
@Composable
fun Cute3dVehiclePreviewBadge(
    vehicleType: DrivingVehicleType,
    size: Dp,
    animateBounce: Boolean = false,
    modifier: Modifier = Modifier
) {
    @Suppress("UNUSED_VARIABLE")
    val unused = animateBounce
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        if (w <= 1f || h <= 1f) return@Canvas

        // Bóng đổ nền mềm chân thực dưới bánh xe
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x55000000), Color(0x00000000)),
                center = Offset(w * 0.50f, h * 0.84f),
                radius = (w * 0.44f).coerceAtLeast(1f)
            ),
            topLeft = Offset(w * 0.08f, h * 0.74f),
            size = Size(w * 0.84f, h * 0.19f)
        )

        when (vehicleType) {
            DrivingVehicleType.CAR -> drawRealisticSedanPreview(w, h)
            DrivingVehicleType.MOTORBIKE -> drawRealisticMotorbikePreview(w, h)
            DrivingVehicleType.TRUCK -> drawRealisticTruckPreview(w, h)
            DrivingVehicleType.SUV -> drawRealisticSuvPreview(w, h)
            DrivingVehicleType.ARROW -> drawGoogleMapsArrowPreview(w, h)
        }
    }
}

private fun DrawScope.drawAlloyWheel(cx: Float, cy: Float, r: Float) {
    // Lốp cao su đen nhám
    drawCircle(Color(0xFF0F172A), radius = r, center = Offset(cx, cy))
    drawCircle(Color(0xFF1E293B), radius = r * 0.84f, center = Offset(cx, cy), style = Stroke(r * 0.14f))
    // La-zăng hợp kim bạc chân thực
    drawCircle(
        brush = Brush.radialGradient(
            listOf(Color(0xFFF8FAFC), Color(0xFFCBD5E1), Color(0xFF64748B)),
            center = Offset(cx - r * 0.15f, cy - r * 0.15f),
            radius = (r * 0.62f).coerceAtLeast(1f)
        ),
        radius = r * 0.58f,
        center = Offset(cx, cy)
    )
    // Nan hoa mâm xe
    for (i in 0 until 5) {
        val ang = Math.toRadians(i * 72.0 - 90.0)
        val x2 = cx + (r * 0.50f * kotlin.math.cos(ang)).toFloat()
        val y2 = cy + (r * 0.50f * kotlin.math.sin(ang)).toFloat()
        drawLine(Color(0xFF475569), Offset(cx, cy), Offset(x2, y2), strokeWidth = (r * 0.11f).coerceAtLeast(1f))
    }
    drawCircle(Color(0xFF0F172A), radius = r * 0.16f, center = Offset(cx, cy))
}

private fun DrawScope.drawRealisticSedanPreview(w: Float, h: Float) {
    // Thân dưới khí động học Sedan trắng ngọc trai ánh kim (chuẩn Google Maps)
    val bodyPath = Path().apply {
        moveTo(w * 0.08f, h * 0.68f)
        lineTo(w * 0.08f, h * 0.50f)
        cubicTo(w * 0.12f, h * 0.45f, w * 0.19f, h * 0.43f, w * 0.25f, h * 0.42f)
        lineTo(w * 0.35f, h * 0.28f)
        cubicTo(w * 0.43f, h * 0.24f, w * 0.61f, h * 0.24f, w * 0.68f, h * 0.30f)
        lineTo(w * 0.77f, h * 0.43f)
        cubicTo(w * 0.87f, h * 0.45f, w * 0.93f, h * 0.50f, w * 0.93f, h * 0.60f)
        lineTo(w * 0.92f, h * 0.68f)
        close()
    }
    drawPath(
        path = bodyPath,
        brush = Brush.verticalGradient(
            listOf(Color(0xFFFFFFFF), Color(0xFFE2E8F0), Color(0xFF94A3B8))
        )
    )
    drawPath(bodyPath, color = Color(0x55334155), style = Stroke(width = 1.6f, join = StrokeJoin.Round))

    // Cửa kính tối màu thực tế có cột B phân tách trước/sau
    val glassPath = Path().apply {
        moveTo(w * 0.28f, h * 0.44f)
        lineTo(w * 0.38f, h * 0.31f)
        lineTo(w * 0.64f, h * 0.31f)
        lineTo(w * 0.73f, h * 0.44f)
        close()
    }
    drawPath(
        path = glassPath,
        brush = Brush.linearGradient(listOf(Color(0xFF1E293B), Color(0xFF334155), Color(0xFF0F172A)))
    )
    // Ánh phản xạ bầu trời chéo trên kính xe
    drawLine(
        color = Color(0x5593C5FD),
        start = Offset(w * 0.42f, h * 0.32f),
        end = Offset(w * 0.35f, h * 0.43f),
        strokeWidth = w * 0.045f,
        cap = StrokeCap.Round
    )
    // Trụ B giữa 2 cửa
    drawLine(Color(0xFF0F172A), Offset(w * 0.51f, h * 0.31f), Offset(w * 0.51f, h * 0.45f), strokeWidth = w * 0.025f)

    // Đường gân dập nổi dọc thân xe & tay nắm cửa
    drawLine(Color(0x6664748B), Offset(w * 0.20f, h * 0.52f), Offset(w * 0.80f, h * 0.52f), strokeWidth = 1.4f)
    drawLine(Color(0xFF475569), Offset(w * 0.43f, h * 0.50f), Offset(w * 0.48f, h * 0.50f), strokeWidth = 2.2f, cap = StrokeCap.Round)
    drawLine(Color(0xFF475569), Offset(w * 0.56f, h * 0.50f), Offset(w * 0.61f, h * 0.50f), strokeWidth = 2.2f, cap = StrokeCap.Round)

    // Đèn pha LED trắng-xanh & đèn hậu đỏ sắc nét
    drawRoundRect(Color(0xFFE0F2FE), Offset(w * 0.83f, h * 0.49f), Size(w * 0.09f, h * 0.07f), CornerRadius(w * 0.03f, w * 0.03f))
    drawRoundRect(Color(0xFFDC2626), Offset(w * 0.08f, h * 0.49f), Size(w * 0.07f, h * 0.07f), CornerRadius(w * 0.025f, w * 0.025f))

    // Cản dưới thể thao
    drawRoundRect(Color(0xFF1E293B), Offset(w * 0.10f, h * 0.65f), Size(w * 0.80f, h * 0.045f), CornerRadius(w * 0.02f, w * 0.02f))

    // 2 bánh mâm hợp kim
    drawAlloyWheel(w * 0.26f, h * 0.70f, w * 0.115f)
    drawAlloyWheel(w * 0.74f, h * 0.70f, w * 0.115f)
}

private fun DrawScope.drawRealisticSuvPreview(w: Float, h: Float) {
    // Thanh giá nóc hợp kim bạc
    drawLine(Color(0xFF94A3B8), Offset(w * 0.22f, h * 0.23f), Offset(w * 0.63f, h * 0.23f), strokeWidth = 2.4f, cap = StrokeCap.Round)

    // Thân SUV xám titan / xanh đậm sang trọng chuẩn Google Maps
    val suvBody = Path().apply {
        moveTo(w * 0.09f, h * 0.68f)
        lineTo(w * 0.10f, h * 0.41f)
        lineTo(w * 0.17f, h * 0.26f)
        lineTo(w * 0.66f, h * 0.26f)
        lineTo(w * 0.76f, h * 0.42f)
        cubicTo(w * 0.87f, h * 0.44f, w * 0.92f, h * 0.48f, w * 0.92f, h * 0.58f)
        lineTo(w * 0.91f, h * 0.68f)
        close()
    }
    drawPath(
        path = suvBody,
        brush = Brush.verticalGradient(listOf(Color(0xFF475569), Color(0xFF1E293B), Color(0xFF0F172A)))
    )
    drawPath(suvBody, color = Color(0x6694A3B8), style = Stroke(width = 1.6f, join = StrokeJoin.Round))

    // Kính 3 khoang SUV thực tế
    val suvGlass = Path().apply {
        moveTo(w * 0.15f, h * 0.42f)
        lineTo(w * 0.20f, h * 0.30f)
        lineTo(w * 0.63f, h * 0.30f)
        lineTo(w * 0.72f, h * 0.42f)
        close()
    }
    drawPath(suvGlass, brush = Brush.linearGradient(listOf(Color(0xFF93C5FD), Color(0xFF1E3A8A), Color(0xFF0F172A))))
    drawLine(Color(0xFF0F172A), Offset(w * 0.36f, h * 0.30f), Offset(w * 0.36f, h * 0.43f), strokeWidth = w * 0.025f)
    drawLine(Color(0xFF0F172A), Offset(w * 0.53f, h * 0.30f), Offset(w * 0.53f, h * 0.43f), strokeWidth = w * 0.025f)

    // Bệ bước chân & ốp cua lốp SUV
    drawRoundRect(Color(0xFF020617), Offset(w * 0.09f, h * 0.63f), Size(w * 0.82f, h * 0.06f), CornerRadius(w * 0.02f, w * 0.02f))
    // Đèn pha LED & đèn hậu
    drawRoundRect(Color(0xFFBAE6FD), Offset(w * 0.84f, h * 0.48f), Size(w * 0.08f, h * 0.075f), CornerRadius(w * 0.025f, w * 0.025f))
    drawRoundRect(Color(0xFFEF4444), Offset(w * 0.09f, h * 0.46f), Size(w * 0.06f, h * 0.09f), CornerRadius(w * 0.02f, w * 0.02f))

    drawAlloyWheel(w * 0.25f, h * 0.70f, w * 0.125f)
    drawAlloyWheel(w * 0.75f, h * 0.70f, w * 0.125f)
}

private fun DrawScope.drawRealisticMotorbikePreview(w: Float, h: Float) {
    // 2 bánh xe máy thực tế (cỡ lớn, phanh đĩa)
    drawAlloyWheel(w * 0.24f, h * 0.70f, w * 0.125f)
    drawAlloyWheel(w * 0.77f, h * 0.70f, w * 0.125f)

    // Ống xả & khung động cơ dưới
    drawRoundRect(Color(0xFF475569), Offset(w * 0.22f, h * 0.62f), Size(w * 0.32f, h * 0.08f), CornerRadius(w * 0.04f, w * 0.04f))
    // Phuộc trước nghiêng chân thực
    drawLine(Color(0xFFCBD5E1), Offset(w * 0.66f, h * 0.35f), Offset(w * 0.77f, h * 0.70f), strokeWidth = w * 0.042f, cap = StrokeCap.Round)

    // Thân yếm xe máy thể thao xanh-bạc thực tế
    val bikeBody = Path().apply {
        moveTo(w * 0.18f, h * 0.52f)
        lineTo(w * 0.46f, h * 0.51f)
        lineTo(w * 0.62f, h * 0.36f)
        lineTo(w * 0.74f, h * 0.39f)
        lineTo(w * 0.69f, h * 0.61f)
        lineTo(w * 0.42f, h * 0.64f)
        lineTo(w * 0.22f, h * 0.58f)
        close()
    }
    drawPath(
        path = bikeBody,
        brush = Brush.verticalGradient(listOf(Color(0xFF38BDF8), Color(0xFF0284C7), Color(0xFF0F172A)))
    )
    // Yên xe đen da nhám
    drawRoundRect(Color(0xFF1E293B), Offset(w * 0.24f, h * 0.46f), Size(w * 0.26f, h * 0.075f), CornerRadius(w * 0.04f, w * 0.04f))

    // Người lái chân thực ngồi nghiêng cầm lái, mặc áo khoác tối & đội mũ bảo hiểm kính râm
    val torso = Path().apply {
        moveTo(w * 0.36f, h * 0.47f)
        lineTo(w * 0.44f, h * 0.29f)
        lineTo(w * 0.56f, h * 0.31f)
        lineTo(w * 0.51f, h * 0.49f)
        close()
    }
    drawPath(torso, color = Color(0xFF334155))
    // Tay cầm tay lái
    drawLine(Color(0xFF475569), Offset(w * 0.51f, h * 0.34f), Offset(w * 0.64f, h * 0.36f), strokeWidth = w * 0.05f, cap = StrokeCap.Round)
    // Mũ bảo hiểm thực tế bóng 3D + kính chắn gió tối màu
    val helmCenter = Offset(w * 0.50f, h * 0.21f)
    drawCircle(
        brush = Brush.radialGradient(
            listOf(Color(0xFFF8FAFC), Color(0xFFCBD5E1), Color(0xFF64748B)),
            center = Offset(helmCenter.x - w * 0.03f, helmCenter.y - w * 0.03f),
            radius = (w * 0.12f).coerceAtLeast(1f)
        ),
        radius = w * 0.095f,
        center = helmCenter
    )
    drawRoundRect(
        color = Color(0xFF0F172A),
        topLeft = Offset(helmCenter.x + w * 0.01f, helmCenter.y - w * 0.04f),
        size = Size(w * 0.09f, w * 0.06f),
        cornerRadius = CornerRadius(w * 0.03f, w * 0.03f)
    )

    // Đèn pha LED sáng trước & đèn hậu đỏ
    drawCircle(Color(0xFFFEF08A), radius = w * 0.048f, center = Offset(w * 0.74f, h * 0.41f))
    drawCircle(Color(0xFFEF4444), radius = w * 0.035f, center = Offset(w * 0.19f, h * 0.52f))
}

private fun DrawScope.drawRealisticTruckPreview(w: Float, h: Float) {
    // Thùng hàng kim loại bạc trắng có các đường gân chịu lực thực tế
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFE2E8F0), Color(0xFFCBD5E1))),
        topLeft = Offset(w * 0.07f, h * 0.20f),
        size = Size(w * 0.54f, h * 0.46f),
        cornerRadius = CornerRadius(w * 0.04f, w * 0.04f)
    )
    drawRoundRect(
        color = Color(0xFF94A3B8),
        topLeft = Offset(w * 0.07f, h * 0.20f),
        size = Size(w * 0.54f, h * 0.46f),
        cornerRadius = CornerRadius(w * 0.04f, w * 0.04f),
        style = Stroke(1.4f)
    )
    // Đường gân sóng đứng trên thùng hàng
    for (i in 1..4) {
        val x = w * (0.07f + i * 0.105f)
        drawLine(Color(0x5594A3B8), Offset(x, h * 0.24f), Offset(x, h * 0.62f), strokeWidth = 1.4f)
    }

    // Cabin đầu xe tải xanh hải quân / xám thép hiện đại
    val cabPath = Path().apply {
        moveTo(w * 0.63f, h * 0.66f)
        lineTo(w * 0.63f, h * 0.30f)
        lineTo(w * 0.78f, h * 0.30f)
        lineTo(w * 0.89f, h * 0.44f)
        lineTo(w * 0.91f, h * 0.66f)
        close()
    }
    drawPath(
        path = cabPath,
        brush = Brush.verticalGradient(listOf(Color(0xFF3B82F6), Color(0xFF1D4ED8), Color(0xFF1E3A8A)))
    )
    drawPath(cabPath, color = Color(0x66FFFFFF), style = Stroke(1.4f, join = StrokeJoin.Round))

    // Kính lái cabin thực tế
    val cabGlass = Path().apply {
        moveTo(w * 0.68f, h * 0.46f)
        lineTo(w * 0.68f, h * 0.34f)
        lineTo(w * 0.77f, h * 0.34f)
        lineTo(w * 0.85f, h * 0.46f)
        close()
    }
    drawPath(cabGlass, brush = Brush.linearGradient(listOf(Color(0xFFBAE6FD), Color(0xFF1E293B))))

    // Lưới tản nhiệt & đèn pha thực tế
    drawRoundRect(Color(0xFF0F172A), Offset(w * 0.82f, h * 0.51f), Size(w * 0.08f, h * 0.08f), CornerRadius(2f, 2f))
    drawCircle(Color(0xFFFEF08A), radius = w * 0.042f, center = Offset(w * 0.87f, h * 0.60f))
    // Khung gầm sắt
    drawRoundRect(Color(0xFF1E293B), Offset(w * 0.08f, h * 0.64f), Size(w * 0.82f, h * 0.055f), CornerRadius(2f, 2f))

    drawAlloyWheel(w * 0.24f, h * 0.71f, w * 0.11f)
    drawAlloyWheel(w * 0.76f, h * 0.71f, w * 0.11f)
}

private fun DrawScope.drawGoogleMapsArrowPreview(w: Float, h: Float) {
    // Vòng tròn trắng + Mũi tên xanh Google Maps chuẩn mực
    val cx = w / 2f
    val cy = h * 0.48f
    val r = minOf(w, h) * 0.36f
    drawCircle(Color.White, radius = r, center = Offset(cx, cy))
    drawCircle(Color(0x331A73E8), radius = r, center = Offset(cx, cy), style = Stroke(2.2f))
    val chevron = Path().apply {
        moveTo(cx, cy - r * 0.68f)
        lineTo(cx + r * 0.52f, cy + r * 0.52f)
        lineTo(cx, cy + r * 0.24f)
        lineTo(cx - r * 0.52f, cy + r * 0.52f)
        close()
    }
    drawPath(
        path = chevron,
        brush = Brush.verticalGradient(listOf(Color(0xFF4285F4), Color(0xFF1A73E8)))
    )
}

/**
 * Vẽ Phương tiện dẫn đường 3D CHÂN THỰC chuẩn Google Maps TRỰC TIẾP trên Bản đồ Lái xe:
 * - Góc nhìn 3D từ trên xuống sắc nét, có bóng đổ thật, kính chắn gió tối màu phản chiếu,
 *   gương chiếu hậu, đèn pha chiếu đường & đèn hậu đỏ, xoay siêu mượt theo hướng di chuyển!
 */
fun DrawScope.drawCute3dVehicleOnMap(
    center: Offset,
    headingDeg: Float,
    vehicleType: DrivingVehicleType,
    pulseScale: Float = 1f
) {
    val safePulse = pulseScale.coerceIn(0.80f, 1.32f)
    val haloRadius = (38f * safePulse).coerceAtLeast(18f)

    // Vòng định vị GPS xanh nhạt tinh tế kiểu Google Maps
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color(0x3D4285F4), Color(0x124285F4), Color.Transparent),
            center = center,
            radius = haloRadius
        ),
        radius = haloRadius,
        center = center
    )

    rotate(degrees = headingDeg, pivot = center) {
        // Chùm sáng định hướng nhẹ phía trước (giống Google Maps heading beam)
        val beamPath = Path().apply {
            moveTo(center.x - 6f, center.y - 14f)
            lineTo(center.x - 24f, center.y - 54f)
            lineTo(center.x + 24f, center.y - 54f)
            lineTo(center.x + 6f, center.y - 14f)
            close()
        }
        drawPath(
            path = beamPath,
            brush = Brush.verticalGradient(
                colors = listOf(Color(0x004285F4), Color(0x524285F4)),
                startY = center.y - 54f,
                endY = center.y - 12f
            )
        )

        // Bóng đổ 3D chân thực lệch nhẹ tạo cảm giác nổi khối trên mặt đường
        drawOval(
            color = Color(0x55000000),
            topLeft = Offset(center.x - 14.5f, center.y - 21f),
            size = Size(32f, 47f)
        )

        when (vehicleType) {
            DrivingVehicleType.CAR -> {
                // Gương chiếu hậu 2 bên
                drawRoundRect(Color(0xFFE2E8F0), Offset(center.x - 16.5f, center.y - 10f), Size(4.5f, 3.5f), CornerRadius(1.5f, 1.5f))
                drawRoundRect(Color(0xFFE2E8F0), Offset(center.x + 12f, center.y - 10f), Size(4.5f, 3.5f), CornerRadius(1.5f, 1.5f))
                // Thân Sedan trắng bạc ánh kim chuẩn Google Maps 3D
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        listOf(Color(0xFFCBD5E1), Color(0xFFFFFFFF), Color(0xFFF1F5F9), Color(0xFFCBD5E1))
                    ),
                    topLeft = Offset(center.x - 13f, center.y - 24f),
                    size = Size(26f, 48f),
                    cornerRadius = CornerRadius(10f, 10f)
                )
                drawRoundRect(Color(0xFF64748B), Offset(center.x - 13f, center.y - 24f), Size(26f, 48f), CornerRadius(10f, 10f), style = Stroke(1.5f))
                // Đường gân nắp ca-pô
                drawLine(Color(0x4464748B), Offset(center.x - 6f, center.y - 21f), Offset(center.x - 7.5f, center.y - 12f), strokeWidth = 1.2f)
                drawLine(Color(0x4464748B), Offset(center.x + 6f, center.y - 21f), Offset(center.x + 7.5f, center.y - 12f), strokeWidth = 1.2f)
                // Kính chắn gió trước & kính hậu tối màu chân thực
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(Color(0xFF334155), Color(0xFF0F172A))),
                    topLeft = Offset(center.x - 9.8f, center.y - 13.5f),
                    size = Size(19.6f, 10f),
                    cornerRadius = CornerRadius(4f, 4f)
                )
                drawRoundRect(
                    color = Color(0xFF1E293B),
                    topLeft = Offset(center.x - 9f, center.y + 8f),
                    size = Size(18f, 7.5f),
                    cornerRadius = CornerRadius(3.5f, 3.5f)
                )
                // Nóc xe bóng mượt
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFE2E8F0))),
                    topLeft = Offset(center.x - 9.2f, center.y - 3f),
                    size = Size(18.4f, 11.5f),
                    cornerRadius = CornerRadius(4f, 4f)
                )
                // Đèn pha LED trắng-vàng & đèn hậu đỏ
                drawRoundRect(Color(0xFFFEF08A), Offset(center.x - 10.5f, center.y - 23f), Size(5.5f, 2.8f), CornerRadius(1.5f, 1.5f))
                drawRoundRect(Color(0xFFFEF08A), Offset(center.x + 5f, center.y - 23f), Size(5.5f, 2.8f), CornerRadius(1.5f, 1.5f))
                drawRoundRect(Color(0xFFDC2626), Offset(center.x - 10f, center.y + 21f), Size(6f, 2.6f), CornerRadius(1.2f, 1.2f))
                drawRoundRect(Color(0xFFDC2626), Offset(center.x + 4f, center.y + 21f), Size(6f, 2.6f), CornerRadius(1.2f, 1.2f))
            }

            DrivingVehicleType.SUV -> {
                // Gương chiếu hậu SUV
                drawRoundRect(Color(0xFF475569), Offset(center.x - 17.5f, center.y - 11f), Size(4.5f, 4f), CornerRadius(1.5f, 1.5f))
                drawRoundRect(Color(0xFF475569), Offset(center.x + 13f, center.y - 11f), Size(4.5f, 4f), CornerRadius(1.5f, 1.5f))
                // Thân SUV xám titan đậm mạnh mẽ
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        listOf(Color(0xFF1E293B), Color(0xFF475569), Color(0xFF334155), Color(0xFF1E293B))
                    ),
                    topLeft = Offset(center.x - 14.5f, center.y - 25f),
                    size = Size(29f, 50f),
                    cornerRadius = CornerRadius(8f, 8f)
                )
                drawRoundRect(Color(0xFFCBD5E1), Offset(center.x - 14.5f, center.y - 25f), Size(29f, 50f), CornerRadius(8f, 8f), style = Stroke(1.6f))
                // Kính chắn gió & cửa sổ trời toàn cảnh
                drawRoundRect(Color(0xFF0F172A), Offset(center.x - 11f, center.y - 15f), Size(22f, 9.5f), CornerRadius(3.5f, 3.5f))
                drawRoundRect(Color(0xFF0F172A), Offset(center.x - 9f, center.y - 3f), Size(18f, 13f), CornerRadius(3f, 3f))
                drawRoundRect(Color(0xFF0F172A), Offset(center.x - 10.5f, center.y + 13f), Size(21f, 6.5f), CornerRadius(3f, 3f))
                // 2 thanh giá nóc bạc dọc 2 bên
                drawLine(Color(0xFFCBD5E1), Offset(center.x - 10.8f, center.y - 4f), Offset(center.x - 10.8f, center.y + 16f), strokeWidth = 1.8f, cap = StrokeCap.Round)
                drawLine(Color(0xFFCBD5E1), Offset(center.x + 10.8f, center.y - 4f), Offset(center.x + 10.8f, center.y + 16f), strokeWidth = 1.8f, cap = StrokeCap.Round)
                // Đèn pha LED & đèn hậu
                drawRoundRect(Color(0xFFE0F2FE), Offset(center.x - 11.5f, center.y - 24f), Size(6f, 2.8f), CornerRadius(1.2f, 1.2f))
                drawRoundRect(Color(0xFFE0F2FE), Offset(center.x + 5.5f, center.y - 24f), Size(6f, 2.8f), CornerRadius(1.2f, 1.2f))
                drawRoundRect(Color(0xFFEF4444), Offset(center.x - 11.5f, center.y + 22f), Size(7f, 2.8f), CornerRadius(1.2f, 1.2f))
                drawRoundRect(Color(0xFFEF4444), Offset(center.x + 4.5f, center.y + 22f), Size(7f, 2.8f), CornerRadius(1.2f, 1.2f))
            }

            DrivingVehicleType.MOTORBIKE -> {
                // Bánh trước & bánh sau thanh thoát
                drawRoundRect(Color(0xFF0F172A), Offset(center.x - 3f, center.y - 23f), Size(6f, 11f), CornerRadius(3f, 3f))
                drawRoundRect(Color(0xFF0F172A), Offset(center.x - 3.4f, center.y + 12f), Size(6.8f, 11f), CornerRadius(3f, 3f))
                // Tay lái & 2 gương chiếu hậu thực tế
                drawLine(Color(0xFFCBD5E1), Offset(center.x - 14f, center.y - 10f), Offset(center.x + 14f, center.y - 10f), strokeWidth = 3.2f, cap = StrokeCap.Round)
                drawOval(Color(0xFF334155), Offset(center.x - 16.5f, center.y - 14.5f), Size(5f, 3.5f))
                drawOval(Color(0xFF334155), Offset(center.x + 11.5f, center.y - 14.5f), Size(5f, 3.5f))
                // Thân xe máy xanh-bạc hiện đại
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(Color(0xFF38BDF8), Color(0xFF0284C7), Color(0xFF1E293B))),
                    topLeft = Offset(center.x - 6.5f, center.y - 18f),
                    size = Size(13f, 36f),
                    cornerRadius = CornerRadius(6.5f, 6.5f)
                )
                drawRoundRect(Color.White, Offset(center.x - 6.5f, center.y - 18f), Size(13f, 36f), CornerRadius(6.5f, 6.5f), style = Stroke(1.4f))
                // Đèn pha LED & đèn hậu
                drawCircle(Color(0xFFFEF08A), 3.2f, Offset(center.x, center.y - 17.5f))
                drawRoundRect(Color(0xFFEF4444), Offset(center.x - 3.5f, center.y + 16.5f), Size(7f, 2.5f), CornerRadius(1.2f, 1.2f))
                // Vai người lái & mũ bảo hiểm kính tối màu thực tế nhìn từ trên xuống!
                drawRoundRect(Color(0xFF1E293B), Offset(center.x - 10.5f, center.y - 4f), Size(21f, 9f), CornerRadius(4.5f, 4.5f))
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0xFFFFFFFF), Color(0xFFCBD5E1), Color(0xFF64748B)),
                        center = Offset(center.x - 2f, center.y - 2f),
                        radius = 8f
                    ),
                    radius = 7f,
                    center = Offset(center.x, center.y - 0.5f)
                )
                drawCircle(Color(0xFF0F172A), 7f, Offset(center.x, center.y - 0.5f), style = Stroke(1.3f))
                // Viền kính mũ hướng về phía trước
                drawArc(
                    color = Color(0xFF0F172A),
                    startAngle = 215f,
                    sweepAngle = 110f,
                    useCenter = false,
                    topLeft = Offset(center.x - 5.5f, center.y - 6.2f),
                    size = Size(11f, 11f),
                    style = Stroke(2.2f, cap = StrokeCap.Round)
                )
            }

            DrivingVehicleType.TRUCK -> {
                // Thùng xe tải kim loại bạc trắng có gân mái thực tế
                drawRoundRect(
                    brush = Brush.horizontalGradient(listOf(Color(0xFFCBD5E1), Color(0xFFFFFFFF), Color(0xFFE2E8F0))),
                    topLeft = Offset(center.x - 14.5f, center.y - 8f),
                    size = Size(29f, 35f),
                    cornerRadius = CornerRadius(3.5f, 3.5f)
                )
                drawRoundRect(Color(0xFF64748B), Offset(center.x - 14.5f, center.y - 8f), Size(29f, 35f), CornerRadius(3.5f, 3.5f), style = Stroke(1.5f))
                for (row in 0..3) {
                    val y = center.y - 2f + row * 7.5f
                    drawLine(Color(0x4464748B), Offset(center.x - 12f, y), Offset(center.x + 12f, y), strokeWidth = 1.2f)
                }
                // Gương chiếu hậu cỡ lớn của xe tải
                drawRoundRect(Color(0xFF334155), Offset(center.x - 17.5f, center.y - 22f), Size(4f, 5f), CornerRadius(1.2f, 1.2f))
                drawRoundRect(Color(0xFF334155), Offset(center.x + 13.5f, center.y - 22f), Size(4f, 5f), CornerRadius(1.2f, 1.2f))
                // Cabin đầu xe xanh dương thực tế
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(Color(0xFF3B82F6), Color(0xFF1D4ED8))),
                    topLeft = Offset(center.x - 13.5f, center.y - 26f),
                    size = Size(27f, 16.5f),
                    cornerRadius = CornerRadius(5f, 5f)
                )
                drawRoundRect(Color.White, Offset(center.x - 13.5f, center.y - 26f), Size(27f, 16.5f), CornerRadius(5f, 5f), style = Stroke(1.5f))
                // Kính chắn gió rộng cabin xe tải
                drawRoundRect(Color(0xFF0F172A), Offset(center.x - 11f, center.y - 23.5f), Size(22f, 7f), CornerRadius(2.5f, 2.5f))
                // Đèn pha & đèn hậu đỏ thùng tải
                drawRoundRect(Color(0xFFFEF08A), Offset(center.x - 11f, center.y - 25.5f), Size(5f, 2.5f), CornerRadius(1f, 1f))
                drawRoundRect(Color(0xFFFEF08A), Offset(center.x + 6f, center.y - 25.5f), Size(5f, 2.5f), CornerRadius(1f, 1f))
                drawRoundRect(Color(0xFFDC2626), Offset(center.x - 12f, center.y + 25f), Size(6f, 2.5f), CornerRadius(1f, 1f))
                drawRoundRect(Color(0xFFDC2626), Offset(center.x + 6f, center.y + 25f), Size(6f, 2.5f), CornerRadius(1f, 1f))
            }

            DrivingVehicleType.ARROW -> {
                // Biểu tượng định vị tròn trắng + Mũi tên xanh chuẩn Google Maps 100%!
                drawCircle(Color.White, radius = 19f, center = center)
                drawCircle(Color(0x330F172A), radius = 19f, center = center, style = Stroke(1.6f))
                val chevron = Path().apply {
                    moveTo(center.x, center.y - 13f)
                    lineTo(center.x + 11f, center.y + 10f)
                    lineTo(center.x, center.y + 4.5f)
                    lineTo(center.x - 11f, center.y + 10f)
                    close()
                }
                drawPath(
                    path = chevron,
                    brush = Brush.verticalGradient(listOf(Color(0xFF4285F4), Color(0xFF1A73E8)))
                )
            }
        }
    }
}
