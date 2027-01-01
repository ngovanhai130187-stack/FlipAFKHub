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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.data.SystemToggleState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private class NavItem(val tab: PixdeskTab, val title: String, val icon: ImageVector)

private val NAV_ITEMS = listOf(
    NavItem(PixdeskTab.HOME, "Trang chủ", Icons.Outlined.Home),
    NavItem(PixdeskTab.APPS, "Ứng dụng", Icons.Outlined.GridView),
    NavItem(PixdeskTab.SETTINGS, "Nút nhanh", Icons.Outlined.Tune),
    NavItem(PixdeskTab.WINDOWS, "Cửa sổ", Icons.Outlined.ViewCarousel)
)

/** Đầu trang: giờ, ngày và pin ở Trang chủ; tên trang ở các trang khác. */
@Composable
fun PixTopBar(
    activeTab: PixdeskTab,
    toggleState: SystemToggleState,
    notificationCount: Int,
    palette: AppllamaPalette,
    onOpenNotifications: () -> Unit,
    onOpenSettings: () -> Unit,
    onDoubleTapClock: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 22.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (activeTab == PixdeskTab.HOME) {
            val now = rememberSystemMinuteClockMillis(LocalContext.current)
            val time = remember(now) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now)) }
            val date = remember(now) {
                SimpleDateFormat("EEEE, d 'tháng' M", Locale("vi", "VN")).format(Date(now)).replaceFirstChar { it.uppercase() }
            }
            Column(
                Modifier
                    .weight(1f)
                    .pointerInput(onDoubleTapClock) { detectTapGestures(onDoubleTap = { onDoubleTapClock() }) }
            ) {
                Text(time, fontSize = 38.sp, lineHeight = 42.sp, fontWeight = FontWeight.SemiBold, color = palette.labelPrimary)
                Text("$date · ${toggleState.batteryPercent}%", fontSize = 14.sp, color = palette.labelSecondary, maxLines = 1)
            }
        } else {
            Text(
                text = if (activeTab == PixdeskTab.NOTIFICATIONS) "Thông báo" else NAV_ITEMS.first { it.tab == activeTab }.title,
                fontSize = 30.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.labelPrimary,
                maxLines = 1,
                modifier = Modifier.weight(1f)
            )
        }
        Box {
            RoundIcon(Icons.Outlined.Notifications, "Thông báo", palette, onOpenNotifications)
            if (notificationCount > 0) {
                Box(Modifier.align(Alignment.TopEnd).padding(top = 3.dp, end = 3.dp).size(10.dp).clip(CircleShape).background(palette.critical))
            }
        }
        RoundIcon(Icons.Outlined.Settings, "Cài đặt", palette, onOpenSettings)
    }
}

@Composable
private fun RoundIcon(icon: ImageVector, description: String, palette: AppllamaPalette, onClick: () -> Unit) {
    Box(
        Modifier.size(46.dp).clip(CircleShape).background(palette.lensCard).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, description, Modifier.size(22.dp), tint = palette.labelPrimary)
    }
}

/** Bốn trang chính, nằm dưới cùng để ngón cái với tới. */
@Composable
fun PixBottomNav(activeTab: PixdeskTab, palette: AppllamaPalette, onSelectTab: (PixdeskTab) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .clip(CircleShape)
            .background(palette.lensCard)
            .padding(5.dp)
    ) {
        NAV_ITEMS.forEach { item ->
            val selected = item.tab == activeTab
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .then(if (selected) Modifier.background(palette.softAccent) else Modifier)
                    .clickable(role = Role.Tab) { onSelectTab(item.tab) }
                    .padding(vertical = 7.dp)
                    .semantics { contentDescription = if (selected) "${item.title}, đang mở" else item.title },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                val color = if (selected) palette.softAccentInk else palette.labelSecondary
                Icon(item.icon, null, Modifier.size(22.dp), tint = color)
                Text(
                    item.title,
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = color,
                    maxLines = 1
                )
            }
        }
    }
}
