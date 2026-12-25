package com.flipafk.hub.ui.pixdesk

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val PixTypography = Typography(bodyLarge = TextStyle.Default)

/** Màu Material 3 dùng chung để công tắc, thanh tiến trình và hộp thoại cùng tông với Pixdesk. */
@Composable
fun PixdeskMaterialTheme(palette: AppllamaPalette, content: @Composable () -> Unit) {
    val scheme = remember(palette) {
        if (palette.isDark) {
            darkColorScheme(
                primary = palette.accent,
                onPrimary = palette.accentInk,
                surfaceContainerHighest = Color(0xFF2B4D85),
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
    MaterialTheme(colorScheme = scheme, typography = PixTypography, content = content)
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
            .clip(RoundedCornerShape(24.dp))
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

/** Ô lớn trên Trang chủ: biểu tượng, tên và một dòng trạng thái. */
@Composable
fun PixFeatureTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    palette: AppllamaPalette,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    onClick: () -> Unit
) {
    val bg = if (primary) palette.accent else palette.lensCard
    val ink = if (primary) palette.accentInk else palette.labelPrimary
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, null, Modifier.size(26.dp), tint = if (primary) ink else palette.accent)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = ink, maxLines = 1)
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = if (primary) ink.copy(alpha = 0.88f) else palette.labelTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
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
