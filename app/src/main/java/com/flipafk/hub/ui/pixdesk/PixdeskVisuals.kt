package com.flipafk.hub.ui.pixdesk

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.PixdeskUiStyle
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
    SETTINGS,
    WINDOWS,
    NOTIFICATIONS
}

object PixdeskColors {
    val ActiveGlowBrush = Brush.linearGradient(
        colors = listOf(
            Color(0xFF7DD3FC),
            Color(0xFF67E8F9),
            Color(0xFF6EE7B7)
        )
    )

    val ToggleOnAmber = Color(0xFF5AC8FA)
    val BadgeRed = Color(0xFFFF453A)

    fun cardSurface(isDark: Boolean): Color =
        if (isDark) Color(0xED151821) else Color(0xFAFFFFFF)

    fun softButtonSurface(isDark: Boolean): Color =
        if (isDark) Color(0xFF252B3A) else Color(0xFFE5E5EA)

    fun primaryText(isDark: Boolean): Color =
        if (isDark) Color(0xFFFFFFFF) else Color(0xFF000000)

    fun secondaryText(isDark: Boolean): Color =
        if (isDark) Color(0xFFD1D5DB) else Color(0xFF3A3A3C)
}

/**
 * Nền Pixdesk siêu nhẹ (1-pass Brush GPU + giải mã ảnh nền bất đồng bộ RGB_565 trên IO thread)
 * -> Giảm tải GPU/RAM tối đa, chống nóng máy & giữ 120fps trên Z Flip 5 Flex Window.
 */
@Composable
fun PixdeskBackdrop(
    preset: PixdeskWallpaperPreset,
    customWallpaperUri: String?,
    appRepository: AppRepository,
    uiStyle: PixdeskUiStyle = PixdeskUiStyle.PASTEL_CLASSIC,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    // SỬA TRIỆT ĐỂ LỖI ĐỔI HÌNH NỀN: LUÔN tôn trọng gradient preset mà người dùng đã chọn, kể cả khi đang bật Appllama Đen / Sáng!
    val bgBrush = remember(preset) {
        Brush.linearGradient(
            colors = listOf(
                Color(preset.topLeftHex),
                Color(preset.topRightHex),
                Color(preset.bottomLeftHex),
                Color(preset.bottomRightHex)
            )
        )
    }

    val customBitmap by produceState<ImageBitmap?>(initialValue = null, customWallpaperUri) {
        value = if (customWallpaperUri.isNullOrBlank()) {
            null
        } else {
            appRepository.loadSampledWallpaper(customWallpaperUri, maxDimPx = 1280)?.asImageBitmap()
        }
    }

    val scrimColor = remember(preset.isDark, uiStyle) {
        val isDark = if (uiStyle.isAppllama) preset.isDark else preset.isDark
        if (isDark) Color(0x4A000000) else Color(0x24FFFFFF)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgBrush)
    ) {
        if (customBitmap != null) {
            Image(
                bitmap = customBitmap!!,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            // Lớp phủ nhẹ giữ chữ sắc nét trên mọi ảnh sáng/tối từ thư viện
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrimColor)
            )
        }
        content()
    }
}

@Composable
fun PixdeskTopBar(
    activeTab: PixdeskTab,
    toggleState: SystemToggleState,
    notificationCount: Int,
    settings: PixdeskSettings,
    onSelectTab: (PixdeskTab) -> Unit,
    onOpenCoverWorkspace: () -> Unit = {},
    onDoubleTapClock: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val isDark = settings.wallpaperPreset.isDark
    val cardBg = PixdeskColors.cardSurface(isDark)
    val textMain = PixdeskColors.primaryText(isDark)
    val textSub = PixdeskColors.secondaryText(isDark)

    val context = androidx.compose.ui.platform.LocalContext.current
    val nowMillis = rememberSystemMinuteClockMillis(context)

    val timeStr = remember(nowMillis) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMillis))
    }
    val dateStr = remember(nowMillis) {
        formatVietnameseShortDate(nowMillis)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(20.dp))
                .background(cardBg)
                .pointerInput(onSelectTab, onDoubleTapClock) {
                    detectTapGestures(
                        onTap = { onSelectTab(PixdeskTab.SETTINGS) },
                        onDoubleTap = { onDoubleTapClock() }
                    )
                }
                .padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = timeStr,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = textMain,
                    lineHeight = 18.sp,
                    maxLines = 1
                )
                Text(text = dateStr, fontSize = 9.5.sp, color = textSub, maxLines = 1)
            }
            Spacer(Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (toggleState.airplaneModeOn) {
                    Icon(Icons.Outlined.AirplanemodeActive, null, Modifier.size(10.dp), tint = Color(0xFFFF9F0A))
                } else {
                    if (toggleState.wifiConnected) {
                        Icon(Icons.Outlined.Wifi, null, Modifier.size(10.dp), tint = Color(0xFF0A84FF))
                    }
                    if (toggleState.mobileDataConnected) {
                        Text(
                            text = toggleState.mobileNetworkType.ifBlank { "4G" },
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF30D158),
                            maxLines = 1
                        )
                    }
                }
                if (toggleState.bluetoothEnabled) {
                    Icon(Icons.Outlined.Bluetooth, null, Modifier.size(10.dp), tint = Color(0xFF0A84FF))
                }
                if (toggleState.locationEnabled) {
                    Icon(Icons.Outlined.LocationOn, null, Modifier.size(10.dp), tint = Color(0xFF30D158))
                }
                if (toggleState.hotspotEnabled) {
                    Icon(Icons.Outlined.WifiTethering, null, Modifier.size(10.dp), tint = Color(0xFFFF9F0A))
                }
                if (toggleState.dndEnabled) {
                    Icon(Icons.Outlined.DoNotDisturbOn, null, Modifier.size(10.dp), tint = Color(0xFFBF5AF2))
                }
                if (toggleState.ringerMode != AudioManager.RINGER_MODE_NORMAL) {
                    Icon(
                        if (toggleState.ringerMode == AudioManager.RINGER_MODE_VIBRATE) Icons.Outlined.Vibration else Icons.Outlined.NotificationsOff,
                        null, Modifier.size(10.dp),
                        tint = if (toggleState.ringerMode == AudioManager.RINGER_MODE_VIBRATE) Color(0xFFFF9F0A) else PixdeskColors.BadgeRed
                    )
                }
                Text(
                    text = "${if (toggleState.isCharging) "⚡" else ""}${toggleState.batteryPercent}%",
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = when {
                        toggleState.batteryPercent <= 15 -> PixdeskColors.BadgeRed
                        toggleState.isCharging -> Color(0xFF30D158)
                        else -> textMain
                    },
                    maxLines = 1
                )
            }
        }

        // Nút chuyển nhanh từ Màn trong -> Màn hình ngoài Flex gọn gàng, không chèn ép thanh điều hướng
        Row(
            modifier = Modifier
                .height(34.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(PixdeskColors.ActiveGlowBrush)
                .clickable(onClick = onOpenCoverWorkspace)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(Icons.Outlined.Smartphone, null, Modifier.size(13.dp), tint = Color(0xFF111827))
            Text(
                text = "Ngoài",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF111827),
                maxLines = 1
            )
        }

        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(22.dp))
                .background(cardBg)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(1.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TopNavIconBtn(Icons.Outlined.Home, activeTab == PixdeskTab.HOME, isDark) { onSelectTab(PixdeskTab.HOME) }
            TopNavIconBtn(Icons.Outlined.GridView, activeTab == PixdeskTab.APPS, isDark) { onSelectTab(PixdeskTab.APPS) }
            TopNavIconBtn(Icons.Outlined.Tune, activeTab == PixdeskTab.SETTINGS, isDark) { onSelectTab(PixdeskTab.SETTINGS) }
            TopNavIconBtn(Icons.Outlined.ViewCarousel, activeTab == PixdeskTab.WINDOWS, isDark) { onSelectTab(PixdeskTab.WINDOWS) }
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
            .size(30.dp)
            .clip(CircleShape)
            .then(if (selected) Modifier.background(PixdeskColors.ActiveGlowBrush) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(17.dp),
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

@Composable
fun SquigglyMediaProgressBar(
    progress: Float,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val activeColor = if (isDark) Color(0xFF93C5FD) else Color(0xFF1E293B)
    val trackColor = if (isDark) Color(0xFF334155) else Color(0xFFCBD5E1)
    val path = remember { Path() }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(10.dp)
    ) {
        val clamped = progress.coerceIn(0.03f, 1f)
        val splitX = size.width * clamped
        val midY = size.height / 2f

        drawLine(
            color = trackColor,
            start = Offset(splitX, midY),
            end = Offset(size.width, midY),
            strokeWidth = 3.2f,
            cap = StrokeCap.Round
        )

        path.reset()
        val amplitude = 2.5f
        val wavelength = 24f
        var x = 0f
        path.moveTo(0f, midY)
        while (x <= splitX) {
            val y = midY + sin((x / wavelength) * 2.0 * Math.PI).toFloat() * amplitude
            path.lineTo(x, y)
            x += 4f
        }
        drawPath(
            path = path,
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
    return "$dow, ${cal.get(Calendar.DAY_OF_MONTH)} Th${cal.get(Calendar.MONTH) + 1}"
}

/**
 * Đồng hồ theo sự kiện hệ thống `Intent.ACTION_TIME_TICK` (0 vòng lặp while(true) -> tiết kiệm pin & không sinh nhiệt!).
 */
@Composable
fun rememberSystemMinuteClockMillis(context: Context): Long {
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    DisposableEffect(context) {
        nowMillis = System.currentTimeMillis()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                nowMillis = System.currentTimeMillis()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
        }
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }
    return nowMillis
}
