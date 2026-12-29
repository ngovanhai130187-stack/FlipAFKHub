package com.flipafk.hub.ui.pixdesk

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.model.AppItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Một tính năng chính trên Trang chủ. [status] để trống khi không có gì cần báo. */
class PixHomeFeature(val icon: ImageVector, val title: String, val status: String, val onClick: () -> Unit)

/** Dòng nhắc duy nhất trên Trang chủ: chỉ việc cần làm trước nhất. */
class PixHomeNotice(val text: String, val action: String, val onClick: () -> Unit)

/** Trang chủ của hai bố cục gọn: đồng hồ, bốn tính năng, hàng ứng dụng đã ghim. */
@Composable
fun PixMinimalHome(
    palette: AppllamaPalette,
    features: List<PixHomeFeature>,
    notice: PixHomeNotice?,
    pinnedApps: List<AppItem>,
    onDoubleTapClock: () -> Unit,
    onLaunchApp: (AppItem) -> Unit
) {
    val scene = palette.layout == PixLayout.SCENE
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(horizontal = 26.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            HomeClock(palette, scene, onDoubleTapClock)
            Column(verticalArrangement = Arrangement.spacedBy(if (scene) 26.dp else 22.dp)) {
                notice?.let { HomeNotice(it, palette) }
                if (scene) FeatureCircles(features, palette) else FeatureLines(features, palette)
                if (pinnedApps.isNotEmpty()) PinnedApps(pinnedApps, scene, onLaunchApp)
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun HomeClock(palette: AppllamaPalette, centered: Boolean, onDoubleTap: () -> Unit) {
    val now = rememberSystemMinuteClockMillis(LocalContext.current)
    val time = remember(now) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now)) }
    val date = remember(now) {
        SimpleDateFormat("EEEE, d 'tháng' M", Locale("vi", "VN")).format(Date(now)).replaceFirstChar { it.uppercase() }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(onDoubleTap) { detectTapGestures(onDoubleTap = { onDoubleTap() }) }
            .padding(top = if (centered) 44.dp else 28.dp, bottom = 24.dp),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start
    ) {
        Text(
            time,
            fontSize = 84.sp,
            lineHeight = 88.sp,
            letterSpacing = (-2).sp,
            fontWeight = if (centered) FontWeight.Light else FontWeight.Medium,
            color = palette.labelPrimary
        )
        Text(date, fontSize = 17.sp, color = palette.labelSecondary)
    }
}

@Composable
private fun HomeNotice(notice: PixHomeNotice, palette: AppllamaPalette) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(palette.softAccent)
            .clickable(onClick = notice.onClick)
            .padding(horizontal = 20.dp, vertical = 13.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            notice.text,
            fontSize = 14.sp,
            color = palette.softAccentInk,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(notice.action, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = palette.softAccentInk)
    }
}

@Composable
private fun FeatureLines(features: List<PixHomeFeature>, palette: AppllamaPalette) {
    Column {
        features.forEach { feature ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(onClick = feature.onClick)
                    .heightIn(min = 66.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Icon(feature.icon, null, Modifier.size(26.dp), tint = palette.accent)
                Text(feature.title, fontSize = 22.sp, fontWeight = FontWeight.Medium, color = palette.labelPrimary)
                Text(
                    feature.status,
                    fontSize = 14.sp,
                    color = palette.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun FeatureCircles(features: List<PixHomeFeature>, palette: AppllamaPalette) {
    // Sáu biểu tượng một hàng thì chật trên màn hẹp.
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        features.chunked(if (features.size > 5) 3 else 5).forEach { row ->
            Row {
                row.forEach { feature ->
                    val main = feature === features.first()
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(20.dp))
                            .clickable(onClick = feature.onClick),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Box(
                            modifier = Modifier.size(64.dp).clip(CircleShape).background(if (main) palette.accent else Color(0x38FFFFFF)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(feature.icon, null, Modifier.size(27.dp), tint = if (main) palette.accentInk else Color.White)
                        }
                        Text(feature.title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun PinnedApps(apps: List<AppItem>, centered: Boolean, onLaunchApp: (AppItem) -> Unit) {
    val arrangement = if (centered) Arrangement.SpaceAround else Arrangement.SpaceBetween
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = arrangement) {
        apps.take(PINNED_SLOTS).forEach { app ->
            val image = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
            Box(Modifier.size(50.dp).clip(RoundedCornerShape(15.dp)).clickable { onLaunchApp(app) }) {
                image?.let { Image(it, app.label, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            }
        }
        if (!centered) repeat(PINNED_SLOTS - apps.size) { Spacer(Modifier.size(50.dp)) }
    }
}

private const val PINNED_SLOTS = 5

private class NavItem(val tab: PixdeskTab, val title: String, val icon: ImageVector)

private val NAV_ITEMS = listOf(
    NavItem(PixdeskTab.HOME, "Trang chủ", Icons.Outlined.Home),
    NavItem(PixdeskTab.APPS, "Ứng dụng", Icons.Outlined.GridView),
    NavItem(PixdeskTab.SETTINGS, "Điều khiển", Icons.Outlined.Tune),
    NavItem(PixdeskTab.WINDOWS, "Cửa sổ", Icons.Outlined.ViewCarousel)
)

/** Đầu trang của bố cục gọn: tên trang, hoặc mạng và pin khi ở Trang chủ. */
@Composable
fun PixMinimalTopBar(
    activeTab: PixdeskTab,
    toggleState: SystemToggleState,
    notificationCount: Int,
    palette: AppllamaPalette,
    onOpenNotifications: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val home = activeTab == PixdeskTab.HOME
    val network = when {
        toggleState.airplaneModeOn -> "Máy bay"
        toggleState.wifiConnected -> "Wi-Fi"
        toggleState.mobileDataConnected -> toggleState.mobileNetworkType.ifBlank { "4G" }
        else -> "Không có mạng"
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = if (home) 26.dp else 18.dp, end = 8.dp, top = 6.dp).height(56.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = when {
                home -> "$network · ${toggleState.batteryPercent}%"
                activeTab == PixdeskTab.NOTIFICATIONS -> "Thông báo"
                else -> NAV_ITEMS.first { it.tab == activeTab }.title
            },
            fontSize = if (home) 14.sp else 28.sp,
            fontWeight = if (home) FontWeight.Normal else FontWeight.SemiBold,
            color = if (home) palette.labelSecondary else palette.labelPrimary,
            maxLines = 1,
            modifier = Modifier.weight(1f)
        )
        Box {
            PlainIcon(Icons.Outlined.Notifications, "Thông báo", palette.labelPrimary, onOpenNotifications)
            if (notificationCount > 0) {
                Box(Modifier.align(Alignment.TopEnd).padding(11.dp).size(8.dp).clip(CircleShape).background(palette.critical))
            }
        }
        PlainIcon(Icons.Outlined.Settings, "Cài đặt", palette.labelPrimary, onOpenSettings)
    }
}

@Composable
private fun PlainIcon(icon: ImageVector, description: String, tint: Color, onClick: () -> Unit) {
    Box(Modifier.size(46.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, description, Modifier.size(23.dp), tint = tint)
    }
}

/** Bốn trang chính, nằm dưới cùng để ngón cái với tới. */
@Composable
fun PixBottomNav(activeTab: PixdeskTab, palette: AppllamaPalette, onSelectTab: (PixdeskTab) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
        NAV_ITEMS.forEach { item ->
            val color = if (item.tab == activeTab) palette.accent else palette.labelTertiary
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onSelectTab(item.tab) }
                    .padding(vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(item.icon, null, Modifier.size(23.dp), tint = color)
                Text(
                    item.title,
                    fontSize = 12.sp,
                    fontWeight = if (item.tab == activeTab) FontWeight.SemiBold else FontWeight.Normal,
                    color = color,
                    maxLines = 1
                )
            }
        }
    }
}
