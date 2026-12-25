package com.flipafk.hub.ui.pixdesk

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.flipafk.hub.R
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.PixdeskUiStyle
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Hệ thống thiết kế lấy cảm hứng trực tiếp từ https://appllama.io/
 * (Tactile Obsidian Gallery + Champagne #F0DCC8 Accent + Crisp Hairline Rim Borders + Editorial Light Theme).
 */
@Immutable
data class AppllamaPalette(
    val isDark: Boolean,
    val ink: Color,
    val lensCard: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val field: Color,
    val labelPrimary: Color,
    val labelSecondary: Color,
    val labelTertiary: Color,
    val accent: Color,
    val accentInk: Color,
    val brandChampagne: Color,
    val brandInk: Color,
    val hairline: Color,
    val hairlineStrong: Color,
    val rimTop: Color,
    val footerBg: Color,
    val footerInk: Color,
    val footerMuted: Color,
    val footerWatermark: Color,
    val success: Color = Color(0xFF4AB384),
    val warning: Color = Color(0xFFE1A656),
    val critical: Color = Color(0xFFEF7759)
)

object AppllamaTheme {
    // V1.3.0: Xanh Sapphire Đêm Kính Lỏng (KHÔNG để nền đen thui!)
    val Dark = AppllamaPalette(
        isDark = true,
        ink = Color(0xFF14284B),
        lensCard = Color(0xE81A335C),
        surface = Color(0xEC213E6E),
        surfaceRaised = Color(0xF02B4D85),
        field = Color(0xE01F3B68),
        labelPrimary = Color(0xFFFFFFFF),
        labelSecondary = Color(0xFFE0ECFF),
        labelTertiary = Color(0xFFB3CAE8),
        accent = Color(0xFF38BDF8),
        accentInk = Color(0xFF0A192F),
        brandChampagne = Color(0xFF7DD3FC),
        brandInk = Color(0xFF0B1C38),
        hairline = Color(0x30FFFFFF),
        hairlineStrong = Color(0x4DFFFFFF),
        rimTop = Color(0x55FFFFFF),
        footerBg = Color(0xEC183059),
        footerInk = Color(0xFFFFFFFF),
        footerMuted = Color(0xFFBFD6F5),
        footerWatermark = Color(0xFF2B4D85),
        success = Color(0xFF34D399),
        warning = Color(0xFFFBBF24),
        critical = Color(0xFFF87171)
    )

    // V1.3.0: Galaxy S24 Ultra Kính Ngọc Trai & Xanh Bình Minh (Mặc định!)
    val Light = AppllamaPalette(
        isDark = false,
        ink = Color(0xFFEBF3FF),
        lensCard = Color(0xEEFFFFFF),
        surface = Color(0xEBF1F6FF),
        surfaceRaised = Color(0xF2E2EEFF),
        field = Color(0xE8EAF2FF),
        labelPrimary = Color(0xFF0F172A),
        labelSecondary = Color(0xFF334155),
        labelTertiary = Color(0xFF64748B),
        accent = Color(0xFF2563EB),
        accentInk = Color(0xFFFFFFFF),
        brandChampagne = Color(0xFF0284C7),
        brandInk = Color(0xFFFFFFFF),
        hairline = Color(0x222563EB),
        hairlineStrong = Color(0x382563EB),
        rimTop = Color(0xB8FFFFFF),
        footerBg = Color(0xF2FFFFFF),
        footerInk = Color(0xFF0F172A),
        footerMuted = Color(0xFF475569),
        footerWatermark = Color(0xFFDCE8FF),
        success = Color(0xFF10B981),
        warning = Color(0xFFF59E0B),
        critical = Color(0xFFEF4444)
    )

    fun paletteFor(settings: PixdeskSettings): AppllamaPalette {
        // Tự động thích nghi độ tương phản sáng/tối theo đúng hình nền người dùng chọn!
        val darkBackground = if (settings.customWallpaperUri != null) {
            settings.uiStyle.isDarkStyle || settings.wallpaperPreset.isDark
        } else {
            settings.wallpaperPreset.isDark
        }
        return if (darkBackground) Dark else Light
    }
}

/**
 * Chip lọc danh mục chuẩn appllama.io (Active: nền trắng đậm #F7F7F7 chữ đen #141414 + số đếm; Inactive: mờ tối giản).
 */
@Composable
fun AppllamaCategoryChip(
    label: String,
    count: Int?,
    selected: Boolean,
    palette: AppllamaPalette,
    onClick: () -> Unit
) {
    val bg = when {
        selected && palette.isDark -> Color(0xFFF7F7F7)
        selected && !palette.isDark -> Color(0xFF111111)
        else -> Color.Transparent
    }
    val fg = when {
        selected && palette.isDark -> Color(0xFF141414)
        selected && !palette.isDark -> Color(0xFFFFFFFF)
        else -> palette.labelSecondary
    }
    val countColor = when {
        selected && palette.isDark -> Color(0xFF525252)
        selected && !palette.isDark -> Color(0xFFCCCCCC)
        else -> palette.labelTertiary
    }
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .then(
                if (!selected) Modifier.border(1.dp, palette.hairline, CircleShape) else Modifier
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1
        )
        if (count != null) {
            Text(
                text = count.toString(),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = countColor,
                maxLines = 1
            )
        }
    }
}

/**
 * Nút chuyển chế độ xem Hàng (Lens Row) / Lưới (Grid) chuẩn mobile appllama.io với vòng sáng Champagne #F0DCC8!
 */
@Composable
fun AppllamaSegmentedViewToggle(
    isGridView: Boolean,
    palette: AppllamaPalette,
    onSelectGrid: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(palette.field)
            .border(1.dp, palette.hairlineStrong, RoundedCornerShape(14.dp))
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        val rowSelected = !isGridView
        val gridSelected = isGridView

        Box(
            modifier = Modifier
                .size(width = 36.dp, height = 30.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (rowSelected) palette.surfaceRaised else Color.Transparent)
                .then(
                    if (rowSelected) Modifier.border(1.2.dp, palette.brandChampagne, RoundedCornerShape(10.dp))
                    else Modifier
                )
                .clickable { onSelectGrid(false) },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Outlined.ViewColumn,
                contentDescription = "Dạng thẻ ngang",
                modifier = Modifier.size(17.dp),
                tint = if (rowSelected) palette.brandChampagne else palette.labelTertiary
            )
        }

        Box(
            modifier = Modifier
                .size(width = 36.dp, height = 30.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (gridSelected) palette.surfaceRaised else Color.Transparent)
                .then(
                    if (gridSelected) Modifier.border(1.2.dp, palette.brandChampagne, RoundedCornerShape(10.dp))
                    else Modifier
                )
                .clickable { onSelectGrid(true) },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Outlined.GridView,
                contentDescription = "Dạng lưới",
                modifier = Modifier.size(17.dp),
                tint = if (gridSelected) palette.brandChampagne else palette.labelTertiary
            )
        }
    }
}

/**
 * Thanh đầu trang: đồng hồ và trạng thái máy, nút sang màn ngoài, nút thông báo, rồi bốn tab chính.
 */
@Composable
fun AppllamaMobileTopBar(
    activeTab: PixdeskTab,
    toggleState: SystemToggleState,
    notificationCount: Int,
    settings: PixdeskSettings,
    palette: AppllamaPalette,
    onSelectTab: (PixdeskTab) -> Unit,
    onOpenCoverWorkspace: () -> Unit,
    onDoubleTapClock: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val nowMillis = rememberSystemMinuteClockMillis(context)
    val timeStr = remember(nowMillis) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMillis))
    }
    val network = when {
        toggleState.airplaneModeOn -> "Máy bay"
        toggleState.wifiConnected -> "Wi-Fi"
        toggleState.mobileDataConnected -> toggleState.mobileNetworkType.ifBlank { "4G" }
        else -> "Không có mạng"
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
                    .pointerInput(onDoubleTapClock) { detectTapGestures(onDoubleTap = { onDoubleTapClock() }) }
                    .padding(start = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(timeStr, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = palette.labelPrimary)
                Text(
                    text = "$network · ${toggleState.batteryPercent}%",
                    fontSize = 13.sp,
                    color = palette.labelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TopBarCircle(Icons.Outlined.Smartphone, "Mở màn ngoài", false, palette, onClick = onOpenCoverWorkspace)
            TopBarCircle(
                icon = Icons.Outlined.Notifications,
                description = "Thông báo",
                selected = activeTab == PixdeskTab.NOTIFICATIONS,
                palette = palette,
                badgeCount = if (settings.showNotificationBadge) notificationCount else 0
            ) { onSelectTab(PixdeskTab.NOTIFICATIONS) }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clip(CircleShape)
                .background(palette.lensCard)
                .padding(4.dp)
        ) {
            listOf(
                PixdeskTab.HOME to "Trang chủ",
                PixdeskTab.APPS to "Ứng dụng",
                PixdeskTab.SETTINGS to "Điều khiển",
                PixdeskTab.WINDOWS to "Cửa sổ"
            ).forEach { (tab, title) ->
                val selected = activeTab == tab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(if (selected) palette.accent else Color.Transparent)
                        .clickable { onSelectTab(tab) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = title,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) palette.accentInk else palette.labelSecondary,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun TopBarCircle(
    icon: ImageVector,
    description: String,
    selected: Boolean,
    palette: AppllamaPalette,
    badgeCount: Int = 0,
    onClick: () -> Unit
) {
    Box {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(if (selected) palette.accent else palette.lensCard)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, description, Modifier.size(20.dp), tint = if (selected) palette.accentInk else palette.labelPrimary)
        }
        if (badgeCount > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                    .clip(CircleShape)
                    .background(palette.critical)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (badgeCount > 99) "99" else "$badgeCount",
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }
    }
}
