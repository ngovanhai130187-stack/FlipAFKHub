package vn.chrelay.dexbpersonal2.core.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.ui.pixdesk.AppllamaPalette
import com.flipafk.hub.ui.pixdesk.LocalPixPalette
import vn.chrelay.dexbpersonal2.core.model.ThemeMode

enum class StatusTone {
    VERIFIED,
    PENDING,
    ERROR,
    INFO,
    NEUTRAL
}

data class DexbSemanticColors(
    val verifiedContainer: Color,
    val verifiedContent: Color,
    val pendingContainer: Color,
    val pendingContent: Color,
    val errorContainer: Color,
    val errorContent: Color,
    val infoContainer: Color,
    val infoContent: Color,
    val neutralContainer: Color,
    val neutralContent: Color,
    val cardBorder: Color,
    val pageBackground: Color
)

private val OneUiDarkScheme = darkColorScheme(
    primary = Color(0xFF4C9BFF),
    onPrimary = Color(0xFF001B3E),
    primaryContainer = Color(0xFF153766),
    onPrimaryContainer = Color(0xFFD6E7FF),
    secondary = Color(0xFF7FD4B0),
    onSecondary = Color(0xFF003824),
    secondaryContainer = Color(0xFF164332),
    onSecondaryContainer = Color(0xFFC3F6DF),
    background = Color(0xFF0B0E14),
    onBackground = Color(0xFFEDF1F7),
    surface = Color(0xFF141923),
    onSurface = Color(0xFFEDF1F7),
    surfaceVariant = Color(0xFF1D2432),
    onSurfaceVariant = Color(0xFF9BA7B8),
    outline = Color(0xFF2E384B),
    error = Color(0xFFFF6E6E),
    onError = Color(0xFF3E0006),
    errorContainer = Color(0xFF4E171B),
    onErrorContainer = Color(0xFFFFD6D6)
)

private val OneUiLightScheme = lightColorScheme(
    primary = Color(0xFF0B63E6),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDEBFF),
    onPrimaryContainer = Color(0xFF072B66),
    secondary = Color(0xFF0E8A5E),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6F5E8),
    onSecondaryContainer = Color(0xFF063A26),
    background = Color(0xFFF3F6FB),
    onBackground = Color(0xFF121824),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF121824),
    surfaceVariant = Color(0xFFE9EFF8),
    onSurfaceVariant = Color(0xFF536074),
    outline = Color(0xFFD4DEEC),
    error = Color(0xFFD32F2F),
    onError = Color.White,
    errorContainer = Color(0xFFFFE5E5),
    onErrorContainer = Color(0xFF7F1414)
)

private val DarkSemantics = DexbSemanticColors(
    verifiedContainer = Color(0xFF14382A),
    verifiedContent = Color(0xFF7CE8B4),
    pendingContainer = Color(0xFF3A2E14),
    pendingContent = Color(0xFFF7CE68),
    errorContainer = Color(0xFF44181D),
    errorContent = Color(0xFFFF8A8A),
    infoContainer = Color(0xFF142E52),
    infoContent = Color(0xFF8BC0FF),
    neutralContainer = Color(0xFF1F2735),
    neutralContent = Color(0xFFA6B2C3),
    cardBorder = Color(0xFF273142),
    pageBackground = Color(0xFF0B0E14)
)

private val LightSemantics = DexbSemanticColors(
    verifiedContainer = Color(0xFFDDF6EA),
    verifiedContent = Color(0xFF0B6E47),
    pendingContainer = Color(0xFFFFF2D6),
    pendingContent = Color(0xFF8C5B00),
    errorContainer = Color(0xFFFFE4E4),
    errorContent = Color(0xFFB71C1C),
    infoContainer = Color(0xFFDFECFF),
    infoContent = Color(0xFF0A4FB8),
    neutralContainer = Color(0xFFEAEFF7),
    neutralContent = Color(0xFF4F5D73),
    cardBorder = Color(0xFFDCE4F0),
    pageBackground = Color(0xFFF3F6FB)
)

val LocalDexbSemantics = staticCompositionLocalOf { DarkSemantics }

private fun ColorScheme.tintedBy(palette: AppllamaPalette): ColorScheme {
    val accent = palette.accent
    val base = if (palette.isDark) Color.Black else Color.White
    val text = if (palette.isDark) Color.White else Color(0xFF17211B)
    return copy(
        primary = accent,
        onPrimary = palette.accentInk,
        primaryContainer = lerp(base, accent, 0.20f),
        onPrimaryContainer = lerp(text, accent, 0.25f),
        secondaryContainer = lerp(base, accent, 0.16f),
        onSecondaryContainer = lerp(text, accent, 0.25f),
        background = lerp(base, accent, 0.07f),
        onBackground = text,
        surface = if (palette.isDark) lerp(base, accent, 0.13f) else base,
        onSurface = text,
        surfaceVariant = lerp(base, accent, 0.18f),
        onSurfaceVariant = lerp(text, base, 0.32f),
        outline = lerp(base, accent, 0.35f)
    )
}

@Composable
fun DexbPersonal2Theme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit
) {
    val pixdesk = LocalPixPalette.current
    val useDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> pixdesk?.isDark ?: isSystemInDarkTheme()
    }
    val baseScheme = if (useDark) OneUiDarkScheme else OneUiLightScheme
    val baseSemantics = if (useDark) DarkSemantics else LightSemantics
    // Cùng tông với theme Pixdesk đang chọn thay vì luôn màu xanh dương.
    val matched = pixdesk?.takeIf { it.isDark == useDark }
    val scheme = if (matched == null) baseScheme else baseScheme.tintedBy(matched)
    val semantics = if (matched == null) baseSemantics else baseSemantics.copy(
        pageBackground = scheme.background,
        cardBorder = Color.Transparent,
        infoContainer = scheme.primaryContainer,
        infoContent = scheme.onPrimaryContainer
    )
    CompositionLocalProvider(LocalDexbSemantics provides semantics) {
        MaterialTheme(
            colorScheme = scheme,
            typography = Typography(bodyLarge = TextStyle.Default),
            content = content
        )
    }
}

@Composable
fun OneUiSectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val semantics = LocalDexbSemantics.current
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, semantics.cardBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (title != null || trailing != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        if (title != null) {
                            Text(
                                text = title,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                    if (trailing != null) {
                        Spacer(Modifier.width(8.dp))
                        trailing()
                    }
                }
            }
            content()
        }
    }
}

@Composable
fun StatusPill(
    label: String,
    tone: StatusTone,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null
) {
    val sem = LocalDexbSemantics.current
    val (bg, fg) = when (tone) {
        StatusTone.VERIFIED -> sem.verifiedContainer to sem.verifiedContent
        StatusTone.PENDING -> sem.pendingContainer to sem.pendingContent
        StatusTone.ERROR -> sem.errorContainer to sem.errorContent
        StatusTone.INFO -> sem.infoContainer to sem.infoContent
        StatusTone.NEUTRAL -> sem.neutralContainer to sem.neutralContent
    }
    Surface(
        modifier = modifier,
        color = bg,
        shape = RoundedCornerShape(999.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
            } else {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(fg)
                )
            }
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun KeyValueRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
