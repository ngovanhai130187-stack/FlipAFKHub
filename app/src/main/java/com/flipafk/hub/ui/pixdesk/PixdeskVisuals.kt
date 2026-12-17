package com.flipafk.hub.ui.pixdesk

import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.PixdeskWallpaperPreset
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.sin

enum class PixdeskTab {
    HOME,
    APPS,
    WINDOWS,
    SETTINGS,
    NOTIFICATIONS
}

object PixdeskColors {
    val ActiveGlowBrush = Brush.linearGradient(
        colors = listOf(
            Color(0xFFE7DF74), // Vàng nắng dịu
            Color(0xFF7BE5A3), // Xanh bạc hà tươi
            Color(0xFF7ED4FA)  // Xanh trời pastel
        )
    )

    val ToggleOnAmber = Color(0xFFFFC72C)
    val BadgeRed = Color(0xFFE53935)

    fun cardSurface(isDark: Boolean): Color =
        if (isDark) Color(0xCC141925) else Color(0xD9FFFFFF)

    fun softButtonSurface(isDark: Boolean): Color =
        if (isDark) Color(0xFF232C3F) else Color(0xFFE6ECF4)

    fun primaryText(isDark: Boolean): Color =
        if (isDark) Color(0xFFF8FAFC) else Color(0xFF111827)

    fun secondaryText(isDark: Boolean): Color =
        if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
}

/**
 * Nền chuyển màu pastel đặc trưng Pixdesk (kem vàng trái, xanh trời trên phải, tím dịu dưới phải)
 * hoặc hình nền tùy chọn từ thư viện máy.
 */
@Composable
fun PixdeskBackdrop(
    preset: PixdeskWallpaperPreset,
    customWallpaperUri: String?,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val context = LocalContext.current
    val customBitmap = remember(customWallpaperUri) {
        customWallpaperUri?.let { uriStr ->
            runCatching {
                context.contentResolver.openInputStream(Uri.parse(uriStr))?.use { stream ->
                    BitmapFactory.decodeStream(stream)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(preset.topLeftHex), Color(preset.bottomRightHex))
                )
            )
    ) {
        // Lớp phủ radial tạo hiệu ứng chuyển sắc pastel mềm mại như ảnh mẫu
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color(preset.bottomLeftHex).copy(alpha = 0.85f), Color.Transparent),
                    center = Offset(0f, size.height * 0.65f),
                    radius = size.maxDimension * 0.85f
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color(preset.topRightHex).copy(alpha = 0.90f), Color.Transparent),
                    center = Offset(size.width, size.height * 0.12f),
                    radius = size.maxDimension * 0.85f
                )
            )
        }

        if (customBitmap != null) {
            Image(
                bitmap = customBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                alpha = 0.78f
            )
        }

        content()
    }
}

/**
 * Thanh Header 2 cụm viên thuốc nổi trên cùng giống hệt 5 ảnh mẫu:
 * - Trái: Giờ HH:mm, Thứ/Ngày tiếng Việt + icon Wi-Fi, Bluetooth, Dữ liệu, Âm thanh, Pin %, Nhiệt độ °C
 * - Phải: 5 nút chuyển tab (Home, App Drawer, Đa nhiệm/Cửa sổ, Cài đặt nhanh, Thông báo + badge đỏ)
 */
@Composable
fun PixdeskTopBar(
    activeTab: PixdeskTab,
    toggleState: SystemToggleState,
    notificationCount: Int,
    settings: PixdeskSettings,
    onSelectTab: (PixdeskTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = settings.wallpaperPreset.isDark
    val cardBg = PixdeskColors.cardSurface(isDark)
    val textMain = PixdeskColors.primaryText(isDark)
    val textSub = PixdeskColors.secondaryText(isDark)

    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(15_000L)
        }
    }

    val timeStr = remember(nowMillis) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMillis))
    }
    val dateStr = remember(nowMillis) {
        formatVietnameseShortDate(nowMillis)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Cụm trái: Giờ, Ngày & Trạng thái máy
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(22.dp))
                .background(cardBg)
                .clickable { onSelectTab(PixdeskTab.SETTINGS) }
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = timeStr,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = textMain,
                    lineHeight = 20.sp
                )
                Text(
                    text = dateStr,
                    fontSize = 10.sp,
                    color = textSub,
                    maxLines = 1
                )
            }
            Spacer(Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    Icons.Outlined.Wifi,
                    contentDescription = null,
                    modifier = Modifier.size(11.dp),
                    tint = if (toggleState.wifiConnected) textMain else textSub.copy(alpha = 0.45f)
                )
                Icon(
                    Icons.Outlined.Bluetooth,
                    contentDescription = null,
                    modifier = Modifier.size(11.dp),
                    tint = if (toggleState.bluetoothEnabled) textMain else textSub.copy(alpha = 0.45f)
                )
                Icon(
                    Icons.Outlined.SwapVert,
                    contentDescription = null,
                    modifier = Modifier.size(11.dp),
                    tint = if (toggleState.mobileDataConnected) textMain else textSub.copy(alpha = 0.45f)
                )
                Icon(
                    when (toggleState.ringerMode) {
                        AudioManager.RINGER_MODE_VIBRATE -> Icons.Outlined.Vibration
                        AudioManager.RINGER_MODE_SILENT -> Icons.Outlined.NotificationsOff
                        else -> Icons.Outlined.VolumeUp
                    },
                    contentDescription = null,
                    modifier = Modifier.size(11.dp),
                    tint = if (toggleState.ringerMode == AudioManager.RINGER_MODE_VIBRATE) Color(0xFFEAB308) else textSub
                )
                Text(
                    text = "${toggleState.batteryPercent}%",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (toggleState.batteryPercent <= 15) PixdeskColors.BadgeRed else textMain
                )
                Text(
                    text = "${toggleState.batteryTempC.toInt()}°C",
                    fontSize = 10.sp,
                    color = textSub
                )
            }
        }

        Spacer(Modifier.width(6.dp))

        // Cụm phải: 5 nút điều hướng nhanh
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(24.dp))
                .background(cardBg)
                .padding(horizontal = 6.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TopNavIconBtn(
                icon = Icons.Outlined.Home,
                selected = activeTab == PixdeskTab.HOME,
                isDark = isDark,
                onClick = { onSelectTab(PixdeskTab.HOME) }
            )
            TopNavIconBtn(
                icon = Icons.Outlined.GridView,
                selected = activeTab == PixdeskTab.APPS,
                isDark = isDark,
                onClick = { onSelectTab(PixdeskTab.APPS) }
            )
            TopNavIconBtn(
                icon = Icons.Outlined.ViewCarousel,
                selected = activeTab == PixdeskTab.WINDOWS,
                isDark = isDark,
                onClick = { onSelectTab(PixdeskTab.WINDOWS) }
            )
            TopNavIconBtn(
                icon = Icons.Outlined.Tune,
                selected = activeTab == PixdeskTab.SETTINGS,
                isDark = isDark,
                onClick = { onSelectTab(PixdeskTab.SETTINGS) }
            )
            TopNavIconBtn(
                icon = Icons.Outlined.Notifications,
                selected = activeTab == PixdeskTab.NOTIFICATIONS,
                isDark = isDark,
                badgeCount = if (settings.showNotificationBadge) notificationCount else 0,
                onClick = { onSelectTab(PixdeskTab.NOTIFICATIONS) }
            )
        }
    }
}

@Composable
private fun TopNavIconBtn(
    icon: ImageVector,
    selected: Boolean,
    isDark: Boolean,
    badgeCount: Int = 0,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .then(
                if (selected) Modifier.background(PixdeskColors.ActiveGlowBrush) else Modifier
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(19.dp),
            tint = if (selected) Color(0xFF111827) else PixdeskColors.primaryText(isDark)
        )

        if (badgeCount > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 1.dp, end = 1.dp)
                    .defaultMinSize(minWidth = 15.dp, minHeight = 15.dp)
                    .clip(CircleShape)
                    .background(PixdeskColors.BadgeRed)
                    .padding(horizontal = 3.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (badgeCount > 99) "99" else badgeCount.toString(),
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    lineHeight = 10.sp
                )
            }
        }
    }
}

/**
 * Thanh tiến trình gợn sóng (Squiggly Progress Bar) đúng như thẻ Media trong ảnh 3.
 */
@Composable
fun SquigglyMediaProgressBar(
    progress: Float,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val activeColor = if (isDark) Color(0xFF93C5FD) else Color(0xFF1E293B)
    val trackColor = if (isDark) Color(0xFF334155) else Color(0xFFCBD5E1)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(10.dp)
    ) {
        val clamped = progress.coerceIn(0.03f, 1f)
        val splitX = size.width * clamped
        val midY = size.height / 2f

        // Phần chưa phát: đường thẳng mượt
        drawLine(
            color = trackColor,
            start = Offset(splitX, midY),
            end = Offset(size.width, midY),
            strokeWidth = 3.2f,
            cap = StrokeCap.Round
        )

        // Phần đã phát: đường gợn sóng nhỏ tinh tế
        val wavePath = Path()
        val amplitude = 2.6f
        val wavelength = 24f
        var x = 0f
        wavePath.moveTo(0f, midY)
        while (x <= splitX) {
            val y = midY + sin((x / wavelength) * 2.0 * Math.PI).toFloat() * amplitude
            wavePath.lineTo(x, y)
            x += 3f
        }
        drawPath(
            path = wavePath,
            color = activeColor,
            style = Stroke(width = 3.4f, cap = StrokeCap.Round)
        )
    }
}

private fun formatVietnameseShortDate(millis: Long): String {
    val cal = Calendar.getInstance().apply { timeInMillis = millis }
    val dow = when (cal.get(Calendar.DAY_OF_WEEK)) {
        Calendar.SUNDAY -> "CN"
        Calendar.MONDAY -> "Thứ 2"
        Calendar.TUESDAY -> "Thứ 3"
        Calendar.WEDNESDAY -> "Thứ 4"
        Calendar.THURSDAY -> "Thứ 5"
        Calendar.FRIDAY -> "Thứ 6"
        Calendar.SATURDAY -> "Thứ 7"
        else -> ""
    }
    val day = cal.get(Calendar.DAY_OF_MONTH)
    val month = cal.get(Calendar.MONTH) + 1
    return "$dow, $day Th$month"
}
