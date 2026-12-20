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
    val Dark = AppllamaPalette(
        isDark = true,
        ink = Color(0xFF0A0C10),
        lensCard = Color(0xED151821),
        surface = Color(0xF21E2330),
        surfaceRaised = Color(0xF52A3040),
        field = Color(0xEC1D222E),
        labelPrimary = Color(0xFFFFFFFF),
        labelSecondary = Color(0xFFD6DAE3),
        labelTertiary = Color(0xFF9EA6B8),
        accent = Color(0xFF0A84FF),
        accentInk = Color(0xFFFFFFFF),
        brandChampagne = Color(0xFF64D2FF),
        brandInk = Color(0xFF0A0C10),
        hairline = Color(0x22FFFFFF),
        hairlineStrong = Color(0x38FFFFFF),
        rimTop = Color(0x3DFFFFFF),
        footerBg = Color(0xED161B26),
        footerInk = Color(0xFFFFFFFF),
        footerMuted = Color(0xFF9EA6B8),
        footerWatermark = Color(0xFF283144),
        success = Color(0xFF30D158),
        warning = Color(0xFFFF9F0A),
        critical = Color(0xFFFF453A)
    )

    val Light = AppllamaPalette(
        isDark = false,
        ink = Color(0xFFF2F2F7),
        lensCard = Color(0xFAFFFFFF),
        surface = Color(0xF5E5E5EA),
        surfaceRaised = Color(0xF5DCDCE4),
        field = Color(0xF2E5E5EA),
        labelPrimary = Color(0xFF000000),
        labelSecondary = Color(0xFF3A3A3C),
        labelTertiary = Color(0xFF636366),
        accent = Color(0xFF007AFF),
        accentInk = Color(0xFFFFFFFF),
        brandChampagne = Color(0xFF007AFF),
        brandInk = Color(0xFFFFFFFF),
        hairline = Color(0x1F000000),
        hairlineStrong = Color(0x2E000000),
        rimTop = Color(0x24000000),
        footerBg = Color(0xFAFFFFFF),
        footerInk = Color(0xFF000000),
        footerMuted = Color(0xFF636366),
        footerWatermark = Color(0xFFE5E5EA),
        success = Color(0xFF34C759),
        warning = Color(0xFFFF9500),
        critical = Color(0xFFFF3B30)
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
 * Thẻ .AppLens đặc trưng của Appllama: nền #1A1A1A (hoặc #F5F5F5), bo góc lớn 28dp và viền specular mảnh 1dp.
 */
@Composable
fun AppllamaLensCard(
    palette: AppllamaPalette,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 26.dp,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val rimBrush = remember(palette.rimTop, palette.hairline) {
        Brush.verticalGradient(listOf(palette.rimTop, palette.hairline))
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.lensCard)
            .border(1.dp, rimBrush, shape)
            .padding(contentPadding),
        content = content
    )
}

/**
 * Nút CTA chính .btn-accent của Appllama (#F0DCC8 champagne fill, #2B2725 ink, pill bo tròn tuyệt đối).
 */
@Composable
fun AppllamaPrimaryPillButton(
    text: String,
    palette: AppllamaPalette,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    onClick: () -> Unit
) {
    val topSheen = remember(palette.isDark) {
        Brush.verticalGradient(
            if (palette.isDark) listOf(Color(0xFF2E9BFF), Color(0xFF0A84FF))
            else listOf(Color(0xFF1E8FFF), Color(0xFF007AFF))
        )
    }
    Row(
        modifier = modifier
            .height(48.dp)
            .clip(CircleShape)
            .background(topSheen)
            .border(1.dp, if (palette.isDark) Color(0x55FFFFFF) else Color(0x22FFFFFF), CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(17.dp), tint = palette.accentInk)
            Spacer(Modifier.width(7.dp))
        }
        Text(
            text = text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.accentInk,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Nút phụ .btn-glass của Appllama (kính mờ tối đa với viền sáng 1dp ở cạnh trên giống "Browse apps").
 */
@Composable
fun AppllamaGlassPillButton(
    text: String,
    palette: AppllamaPalette,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    onClick: () -> Unit
) {
    val glassFill = remember(palette.isDark) {
        Brush.verticalGradient(
            if (palette.isDark) listOf(Color(0xFF262C3B), Color(0xFF191E2A))
            else listOf(Color(0xFFFFFFFF), Color(0xFFECECF2))
        )
    }
    val glassBorder = remember(palette.isDark) {
        Brush.verticalGradient(
            if (palette.isDark) listOf(Color(0x3DFFFFFF), Color(0x14FFFFFF))
            else listOf(Color(0x26000000), Color(0x12000000))
        )
    }
    Row(
        modifier = modifier
            .height(48.dp)
            .clip(CircleShape)
            .background(glassFill)
            .border(1.dp, glassBorder, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(17.dp), tint = palette.labelPrimary)
            Spacer(Modifier.width(7.dp))
        }
        Text(
            text = text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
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
 * Thanh đầu trang 2 tầng chuẩn Mobile appllama.io:
 * - Hàng 1: Avatar vuông bo góc (nhấp đúp khoá màn) + Thanh tìm kiếm viên thuốc + Vòng tròn Pin/Thông báo
 * - Hàng 2: Thanh tab chữ cuộn ngang (Trang chủ / Ứng dụng / Cửa sổ / Điều khiển / Thông báo) có gạch chân 2dp sắc nét!
 */
@Composable
fun AppllamaMobileTopBar(
    activeTab: PixdeskTab,
    toggleState: SystemToggleState,
    notificationCount: Int,
    settings: PixdeskSettings,
    palette: AppllamaPalette,
    onSelectTab: (PixdeskTab) -> Unit,
    onSearchBarClick: () -> Unit,
    onQuickStyleCycle: () -> Unit,
    onOpenWallpaper: () -> Unit = onQuickStyleCycle,
    onOpenCoverWorkspace: () -> Unit = {},
    onDoubleTapAvatar: () -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                nowMillis = System.currentTimeMillis()
                delay(30_000L)
            }
        }
    }
    val timeStr = remember(nowMillis) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMillis))
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (palette.isDark) Color(0xB8141414) else Color(0xC2FFFFFF))
    ) {
        // Hàng 1: Avatar squircle + Pill Search Bar + Nút Màn ngoài + Thông báo (cân đối, gọn gàng tuyệt đối trên 360dp!)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Avatar squircle (chạm -> Home, nhấp đúp -> tắt màn)
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.brandChampagne)
                    .border(1.dp, palette.hairlineStrong, RoundedCornerShape(10.dp))
                    .pointerInput(onSelectTab, onDoubleTapAvatar) {
                        detectTapGestures(
                            onTap = { onSelectTab(PixdeskTab.HOME) },
                            onDoubleTap = { onDoubleTapAvatar() }
                        )
                    }
                    .padding(2.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.app_avatar),
                    contentDescription = "Pixdesk",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp))
                )
            }

            // Thanh tìm kiếm viên thuốc gọn gàng + hiển thị nhanh giờ/pin
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(palette.field)
                    .border(1.dp, palette.hairlineStrong, CircleShape)
                    .clickable(onClick = onSearchBarClick)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.Search, null, Modifier.size(15.dp), tint = palette.labelTertiary)
                Spacer(Modifier.width(6.dp))
                val netBadge = when {
                    toggleState.airplaneModeOn -> "✈"
                    toggleState.wifiConnected -> "Wi-Fi"
                    toggleState.mobileDataConnected && toggleState.mobileNetworkType.isNotEmpty() -> toggleState.mobileNetworkType
                    toggleState.mobileDataConnected -> "4G"
                    else -> ""
                }
                Text(
                    text = listOfNotNull(
                        timeStr,
                        netBadge.ifBlank { null },
                        "${toggleState.batteryPercent}%"
                    ).joinToString(" · "),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.Outlined.Image,
                    contentDescription = "Đổi hình nền",
                    modifier = Modifier
                        .size(17.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onOpenWallpaper),
                    tint = palette.accent
                )
            }

            // Nút chuyển thẳng sang Màn hình ngoài Flex rõ ràng, không chèn ép thanh công cụ
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(palette.accent)
                    .border(1.dp, palette.hairlineStrong, CircleShape)
                    .clickable(onClick = onOpenCoverWorkspace)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(Icons.Outlined.Smartphone, null, Modifier.size(13.dp), tint = palette.accentInk)
                Text(
                    text = "Ngoài",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.accentInk,
                    maxLines = 1
                )
            }

            // Vòng tròn Thông báo góc phải
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (activeTab == PixdeskTab.NOTIFICATIONS) palette.accent else palette.surfaceRaised)
                    .border(1.dp, palette.hairlineStrong, CircleShape)
                    .clickable { onSelectTab(PixdeskTab.NOTIFICATIONS) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Outlined.Notifications,
                    contentDescription = "Thông báo",
                    modifier = Modifier.size(17.dp),
                    tint = if (activeTab == PixdeskTab.NOTIFICATIONS) palette.accentInk else palette.labelPrimary
                )
                if (settings.showNotificationBadge && notificationCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 2.dp, y = (-2).dp)
                            .defaultMinSize(minWidth = 15.dp, minHeight = 15.dp)
                            .clip(CircleShape)
                            .background(palette.critical)
                            .padding(horizontal = 3.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (notificationCount > 99) "99" else "$notificationCount",
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            lineHeight = 10.sp
                        )
                    }
                }
            }
        }

        // Hàng 2: Thanh tab chữ cuộn ngang có gạch chân 2dp màu trắng sắc nét giống appllama.io!
        val tabMeta = listOf(
            PixdeskTab.HOME to "Trang chủ",
            PixdeskTab.APPS to "Ứng dụng",
            PixdeskTab.SETTINGS to "Điều khiển",
            PixdeskTab.WINDOWS to "Cửa sổ",
            PixdeskTab.NOTIFICATIONS to "Thông báo"
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabMeta.forEach { (tab, title) ->
                val selected = activeTab == tab
                Column(
                    modifier = Modifier
                        .clickable { onSelectTab(tab) }
                        .padding(top = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = title,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) palette.labelPrimary else palette.labelTertiary,
                        maxLines = 1
                    )
                    Spacer(Modifier.height(7.dp))
                    Box(
                        modifier = Modifier
                            .width(if (selected) 36.dp else 0.dp)
                            .height(2.dp)
                            .clip(CircleShape)
                            .background(if (selected) palette.labelPrimary else Color.Transparent)
                    )
                }
            }
        }
        HorizontalDivider(color = palette.hairline, thickness = 1.dp)
    }
}

/**
 * Thẻ chân trang Champagne ấm áp đặc trưng của appllama.io (#F0DCC8 + chữ mờ debossed pixdesk)
 * cho phép chuyển nhanh phong cách giao diện (Appllama Đen / Sáng / Pastel) chỉ 1 chạm!
 */
@Composable
fun AppllamaWarmFooterBanner(
    currentStyle: PixdeskUiStyle,
    palette: AppllamaPalette,
    versionLabel: String,
    onCycleStyle: () -> Unit,
    onOpenWallpaper: () -> Unit = {},
    onCheckUpdate: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(palette.footerBg)
            .border(1.dp, palette.hairlineStrong, RoundedCornerShape(26.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Pixdesk Pro · $versionLabel",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.4).sp,
                    color = palette.footerInk
                )
                Text(
                    text = "Giao diện: ${currentStyle.label}",
                    fontSize = 11.sp,
                    color = palette.footerMuted
                )
            }
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(palette.accent)
                    .clickable(onClick = onCycleStyle)
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text("Đổi style", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = palette.accentInk)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(palette.footerWatermark)
                    .clickable(onClick = onOpenWallpaper)
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text("Đổi hình nền", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = palette.footerInk)
            }
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(palette.footerWatermark)
                    .clickable(onClick = onCheckUpdate)
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text("Kiểm tra cập nhật APK", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = palette.footerInk)
            }
        }
    }
}
