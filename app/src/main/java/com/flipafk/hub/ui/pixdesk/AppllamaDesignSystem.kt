package com.flipafk.hub.ui.pixdesk

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.PixdeskUiStyle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Hệ thống thiết kế lấy cảm hứng trực tiếp từ https://appllama.io/
 * (Tactile Obsidian Gallery + Champagne #F0DCC8 Accent + Crisp Hairline Rim Borders + Editorial Light Theme).
 */
/** Bố cục đi theo theme: thẻ, danh sách phẳng không thẻ, hoặc cảnh nền với các nút tròn. */
enum class PixLayout { CARDS, LIST, SCENE }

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
    val critical: Color = Color(0xFFEF7759),
    /** Nền nhấn nhạt, luôn đi với chữ tối [softAccentInk]. */
    val softAccent: Color = Color(0xFFC5DAFF),
    /** Màu nền và màu biểu tượng của bốn ô tính năng. Rỗng: ô dùng màu thẻ và màu nhấn. */
    val tileFills: List<Color> = emptyList(),
    val tileTints: List<Color> = emptyList(),
    val layout: PixLayout = PixLayout.CARDS
) {
    val isMinimal: Boolean get() = layout != PixLayout.CARDS
    val softAccentInk: Color get() = Color(0xFF111827)
}

/** Bảng màu của theme đang dùng, để các phần nhỏ không phải nhận qua từng tham số. */
val LocalPixPalette = staticCompositionLocalOf<AppllamaPalette?> { null }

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

    private val tileTints = listOf(Color(0xFF2F6BFF), Color(0xFF0B8A5E), Color(0xFFD2601A), Color(0xFF7C4DEB))

    val White = Light.copy(
        lensCard = Color(0xFFFFFFFF),
        surface = Color(0xFFF7F8FA),
        surfaceRaised = Color(0xFFEEF0F4),
        field = Color(0xFFF1F3F6),
        accent = Color(0xFF1F6FEB),
        brandChampagne = Color(0xFFDCE8FF),
        brandInk = Color(0xFF12335F),
        hairline = Color(0xFFEBEDF1),
        hairlineStrong = Color(0xFFE1E4EA),
        softAccent = Color(0xFFD3E3FF),
        tileTints = tileTints
    )

    val Night = Dark.copy(
        ink = Color(0xFF151C2A),
        lensCard = Color(0xFF263044),
        surface = Color(0xFF2B364C),
        surfaceRaised = Color(0xFF36425B),
        field = Color(0xFF2D3850),
        labelSecondary = Color(0xFFD5DBE7),
        labelTertiary = Color(0xFFA9B4C7),
        accent = Color(0xFFF0D6B0),
        accentInk = Color(0xFF241A0C),
        brandChampagne = Color(0xFFF0D6B0),
        brandInk = Color(0xFF241A0C),
        hairline = Color(0x1FFFFFFF),
        hairlineStrong = Color(0x2EFFFFFF),
        softAccent = Color(0xFFF0D6B0)
    )

    /** Dùng ngoài nắng: nền đen, thẻ xám đậm và chữ trắng, cùng một tông trên mọi màn. */
    val HighContrast = Dark.copy(
        ink = Color(0xFF000000),
        lensCard = Color(0xFF17191F),
        surface = Color(0xFF000000),
        surfaceRaised = Color(0xFF2B2E37),
        field = Color(0xFF22252D),
        labelSecondary = Color(0xFFF1F3F6),
        labelTertiary = Color(0xFFD3D7DE),
        accent = Color(0xFF8AB8FF),
        accentInk = Color(0xFF00132E),
        hairline = Color(0x33FFFFFF),
        hairlineStrong = Color(0x66FFFFFF),
        softAccent = Color(0xFF8AB8FF)
    )

    val Colorful = Light.copy(
        lensCard = Color(0xFFF1F3FA),
        surface = Color(0xFFF7F8FC),
        surfaceRaised = Color(0xFFFFFFFF),
        field = Color(0xFFFFFFFF),
        accent = Color(0xFF4F5BFF),
        brandChampagne = Color(0xFFE4E6FF),
        brandInk = Color(0xFF262C8C),
        hairline = Color(0xFFE2E6F0),
        hairlineStrong = Color(0xFFD8DDEA),
        softAccent = Color(0xFFDADDFF),
        tileFills = listOf(Color(0xFFDCE9FF), Color(0xFFD9F5E8), Color(0xFFFFE6D3), Color(0xFFEBE1FF)),
        tileTints = tileTints
    )

    val Meadow = Light.copy(
        ink = Color(0xFFF4F8F5),
        lensCard = Color(0xFFFFFFFF),
        surface = Color(0xFFF4F8F5),
        surfaceRaised = Color(0xFFE2ECE6),
        field = Color(0xFFE9F1EC),
        labelPrimary = Color(0xFF10261D),
        labelSecondary = Color(0xFF41574D),
        labelTertiary = Color(0xFF5C7067),
        accent = Color(0xFF14785A),
        brandChampagne = Color(0xFFCDE9DC),
        brandInk = Color(0xFF0E3B2B),
        hairline = Color(0xFFDFE9E3),
        hairlineStrong = Color(0xFFD3E0D8),
        softAccent = Color(0xFFCDE9DC),
        success = Color(0xFF14785A),
        layout = PixLayout.LIST
    )

    val Dusk = Dark.copy(
        ink = Color(0xFF1D1738),
        lensCard = Color(0xFF332B57),
        surface = Color(0xFF241D43),
        surfaceRaised = Color(0xFF453B6D),
        field = Color(0xFF3A3160),
        labelSecondary = Color(0xFFE6DFF3),
        labelTertiary = Color(0xFFC3B9DB),
        accent = Color(0xFFFFB78F),
        accentInk = Color(0xFF3B1A10),
        brandChampagne = Color(0xFFFFD0B3),
        brandInk = Color(0xFF3B1A10),
        hairline = Color(0x1FFFFFFF),
        hairlineStrong = Color(0x33FFFFFF),
        softAccent = Color(0xFFFFD0B3),
        layout = PixLayout.SCENE
    )

    private val Pastel = Light.copy(accent = Color(0xFF3B74D6), softAccent = Color(0xFFFFE9B8))

    fun paletteOf(style: PixdeskUiStyle): AppllamaPalette = when (style) {
        PixdeskUiStyle.MEADOW -> Meadow
        PixdeskUiStyle.DUSK -> Dusk
        PixdeskUiStyle.WHITE -> White
        PixdeskUiStyle.NIGHT -> Night
        PixdeskUiStyle.COLORFUL -> Colorful
        PixdeskUiStyle.APPLLAMA_LIGHT -> Light
        PixdeskUiStyle.APPLLAMA_DARK -> Dark
        PixdeskUiStyle.PASTEL_CLASSIC -> Pastel
    }

    /** Bảng màu của màn ngoài, có tính công tắc Tương phản cao. */
    fun coverPaletteFor(settings: PixdeskSettings): AppllamaPalette =
        if (settings.coverSunlightHighContrast) HighContrast.copy(layout = paletteFor(settings).layout) else paletteFor(settings)

    /** Bảng màu theo cài đặt: đúng theme, trừ khi nền đang chọn ngược độ sáng tối (ví dụ cài đặt cũ khôi phục lại). */
    fun paletteFor(settings: PixdeskSettings): AppllamaPalette {
        val style = settings.uiStyle
        val darkBackground = settings.wallpaperPreset.isDark
        return when {
            settings.customWallpaperUri != null || style.isDarkStyle == darkBackground -> paletteOf(style)
            darkBackground -> Dark.copy(layout = paletteOf(style).layout)
            else -> Light.copy(layout = paletteOf(style).layout)
        }
    }
}

/**
 * Chip lọc danh mục chuẩn appllama.io (Active: nền trắng đậm #F7F7F7 chữ đen #141414 + số đếm; Inactive: mờ tối giản).
 */
@Composable
fun AppllamaCategoryChip(
    label: String,
    selected: Boolean,
    palette: AppllamaPalette,
    onClick: () -> Unit
) {
    Text(
        text = label,
        fontSize = 13.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        color = if (selected) palette.accentInk else palette.labelPrimary,
        maxLines = 1,
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) palette.accent else palette.lensCard)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp)
    )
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
