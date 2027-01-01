package com.flipafk.hub.ui.pixdesk

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.model.PixdeskUiStyle
import com.flipafk.hub.model.PixdeskWallpaperPreset

private val PixTypography = Typography(bodyLarge = TextStyle.Default)

/** Màu Material 3 dùng chung để công tắc, thanh tiến trình và hộp thoại cùng tông với Pixdesk. */
@Composable
fun PixdeskMaterialTheme(palette: AppllamaPalette, content: @Composable () -> Unit) {
    val scheme = remember(palette) {
        if (palette.isDark) {
            darkColorScheme(
                primary = palette.accent,
                onPrimary = palette.accentInk,
                surfaceContainerHighest = palette.surfaceRaised.copy(alpha = 1f),
                outline = palette.labelTertiary
            )
        } else {
            lightColorScheme(
                primary = palette.accent,
                onPrimary = palette.accentInk,
                surfaceContainerHighest = Color(0xFFDCE4F0),
                outline = Color(0xFF8A99B0)
            )
        }
    }
    // Giữ khoảng cách chữ và dòng mặc định để nhãn nhỏ trên màn ngoài không bị giãn
    CompositionLocalProvider(LocalPixPalette provides palette) {
        MaterialTheme(colorScheme = scheme, typography = PixTypography, content = content)
    }
}

/** Danh sách mờ dần ở mép trên khi đã cuộn, để chữ không bị cắt ngang dưới phần đầu trang. */
fun Modifier.fadeUnderHeader(state: LazyListState): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        if (state.canScrollBackward) {
            val fade = 20.dp.toPx()
            drawRect(
                brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black), endY = fade),
                size = Size(size.width, fade),
                blendMode = BlendMode.DstIn
            )
        }
    }

@Composable
fun PixSectionTitle(text: String, palette: AppllamaPalette) {
    Text(
        text = text,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = palette.labelSecondary,
        modifier = Modifier.padding(start = 6.dp, top = 6.dp)
    )
}

@Composable
fun PixCard(
    palette: AppllamaPalette,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(palette.lensCard)
            .padding(contentPadding),
        content = content
    )
}

@Composable
fun PixDivider(palette: AppllamaPalette) {
    HorizontalDivider(color = palette.hairline, thickness = 0.7.dp)
}

@Composable
fun PixSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    palette: AppllamaPalette,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = palette.labelPrimary)
            if (subtitle != null) {
                Text(subtitle, fontSize = 12.sp, lineHeight = 16.sp, color = palette.labelTertiary)
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
fun PixNavRow(
    icon: ImageVector?,
    title: String,
    value: String?,
    palette: AppllamaPalette,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    val tint = if (danger) palette.critical else palette.labelPrimary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 50.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(20.dp), tint = if (danger) palette.critical else palette.labelSecondary)
        }
        Text(
            text = title,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (value != null) {
            Text(value, fontSize = 13.sp, color = palette.labelTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!danger) {
            Icon(Icons.Outlined.ChevronRight, null, Modifier.size(18.dp), tint = palette.labelTertiary)
        }
    }
}

/** Ô lớn trên Trang chủ: biểu tượng, tên và một dòng trạng thái. [slot] là thứ tự ô, để lấy màu riêng của theme. */
@Composable
fun PixFeatureTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    slot: Int,
    palette: AppllamaPalette,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val tint = palette.tileTints.getOrNull(slot % palette.tileTints.size.coerceAtLeast(1)) ?: palette.accent
    val fill = palette.tileFills.getOrNull(slot % palette.tileFills.size.coerceAtLeast(1))
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(26.dp))
            .background(fill ?: palette.lensCard)
            .clickable(onClick = onClick)
            .heightIn(min = 84.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier.size(44.dp).clip(CircleShape).background(if (fill == null) tint.copy(alpha = 0.14f) else Color.White),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, Modifier.size(23.dp), tint = tint)
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = palette.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, fontSize = 12.sp, color = palette.labelTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun PixRoundAction(
    icon: ImageVector,
    label: String,
    active: Boolean,
    palette: AppllamaPalette,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(if (active) palette.accent else palette.surfaceRaised),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, Modifier.size(21.dp), tint = if (active) palette.accentInk else palette.labelPrimary)
        }
        Text(label, fontSize = 12.sp, color = palette.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Dòng chỉnh số bằng nút trừ và cộng. */
@Composable
fun PixStepperRow(
    title: String,
    value: String,
    palette: AppllamaPalette,
    onMinus: () -> Unit,
    onPlus: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = palette.labelPrimary,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        )
        PixStepButton("−", palette, onMinus)
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.labelPrimary,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.width(64.dp)
        )
        PixStepButton("+", palette, onPlus)
    }
}

@Composable
private fun PixStepButton(label: String, palette: AppllamaPalette, onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(36.dp).clip(CircleShape).background(palette.surfaceRaised).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = palette.labelPrimary)
    }
}

/** Tiêu đề và một dãy lựa chọn, chỉ một mục được chọn. */
@Composable
fun <T> PixChoiceRow(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    palette: AppllamaPalette,
    onSelect: (T) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = palette.labelPrimary)
        Row(
            modifier = Modifier.fillMaxWidth().clip(CircleShape).background(palette.surfaceRaised).padding(3.dp)
        ) {
            options.forEach { (value, label) ->
                val active = value == selected
                Text(
                    text = label,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) palette.accentInk else palette.labelPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(if (active) palette.accent else Color.Transparent)
                        .clickable { onSelect(value) }
                        .padding(vertical = 8.dp)
                )
            }
        }
    }
}

/** Chấm tròn nửa nền nửa màu nhấn của một theme, dùng ở chỗ hẹp. */
@Composable
fun PixThemeSwatch(style: PixdeskUiStyle, selected: Boolean, ring: Color, size: Dp, onClick: () -> Unit) {
    val colors = AppllamaTheme.paletteOf(style)
    Row(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .border(if (selected) 2.5.dp else 1.dp, if (selected) ring else Color(0x40808080), CircleShape)
            .semantics { contentDescription = "Theme ${style.label}" }
            .clickable(onClick = onClick)
    ) {
        Box(Modifier.weight(1f).fillMaxHeight().background(Color(style.wallpaper.topRightHex)))
        Box(Modifier.weight(1f).fillMaxHeight().background(colors.accent))
    }
}

/** Các theme dưới dạng hình thu nhỏ của Trang chủ, ba hình mỗi hàng. */
@Composable
fun PixThemePicker(selected: PixdeskUiStyle, palette: AppllamaPalette, onSelect: (PixdeskUiStyle) -> Unit) {
    Column(modifier = Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PixdeskUiStyle.entries.chunked(3).forEach { styles ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                styles.forEach { style ->
                    PixThemeCard(style, style == selected, palette, Modifier.weight(1f)) { onSelect(style) }
                }
                repeat(3 - styles.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun PixThemeCard(
    style: PixdeskUiStyle,
    selected: Boolean,
    palette: AppllamaPalette,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val colors = AppllamaTheme.paletteOf(style)
    val wallpaper = style.wallpaper
    val shape = RoundedCornerShape(18.dp)
    val background = if (wallpaper == PixdeskWallpaperPreset.DUSK_HILLS) {
        Modifier.drawBehind { drawDuskHills() }
    } else {
        Modifier.background(
            Brush.linearGradient(
                listOf(Color(wallpaper.topLeftHex), Color(wallpaper.topRightHex), Color(wallpaper.bottomLeftHex), Color(wallpaper.bottomRightHex))
            )
        )
    }
    Column(
        modifier = modifier.clip(shape).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .then(background)
                .border(if (selected) 2.5.dp else 1.dp, if (selected) palette.accent else palette.hairlineStrong, shape)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            HomePreview(colors)
        }
        Text(
            text = style.label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) palette.accent else palette.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HomePreview(colors: AppllamaPalette) {
    Box(Modifier.fillMaxWidth().height(26.dp).clip(RoundedCornerShape(8.dp)).background(colors.hero).padding(6.dp)) {
        Box(Modifier.align(Alignment.BottomStart).width(22.dp).height(6.dp).clip(CircleShape).background(colors.heroAccent))
    }
    for (row in 0..1) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            for (slot in row * 2..row * 2 + 1) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(20.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.tileFills.getOrNull(slot) ?: colors.lensCard)
                        .padding(5.dp)
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(colors.tileTints.getOrNull(slot) ?: colors.accent))
                }
            }
        }
    }
}

/** Thanh kéo to, biểu tượng nằm trong thanh. Chạm biểu tượng để gọi [onIconClick]. */
@Composable
fun PixBarSlider(
    icon: ImageVector,
    label: String,
    value: Float,
    palette: AppllamaPalette,
    modifier: Modifier = Modifier,
    iconDescription: String = label,
    onIconClick: () -> Unit,
    onValueChange: (Float) -> Unit
) {
    val fraction = value.coerceIn(0f, 1f)
    val change by rememberUpdatedState(onValueChange)
    Box(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(18.dp))
            .drawBehind {
                drawRect(palette.surfaceRaised)
                drawRect(palette.accent, size = Size(size.width * fraction, size.height))
            }
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                setProgress { change(it.coerceIn(0f, 1f)); true }
            }
            .pointerInput(Unit) { detectTapGestures { change((it.x / size.width).coerceIn(0f, 1f)) } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { pointer, _ -> change((pointer.position.x / size.width).coerceIn(0f, 1f)) }
            }
    ) {
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onIconClick), contentAlignment = Alignment.Center) {
            Icon(icon, iconDescription, Modifier.size(21.dp), tint = if (fraction > 0.1f) palette.accentInk else palette.labelPrimary)
        }
    }
}
