package com.flipafk.hub.ui.pixdesk

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.R
import com.flipafk.hub.data.FlexScaleMode
import com.flipafk.hub.model.AppFolder
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.service.AfkForegroundService
import com.flipafk.hub.service.AfkSessionState

/**
 * Màn hình Trang chủ Desktop / DeX-like Workspace của Pixdesk (Tab Home):
 * - Thẻ trạng thái Pixdesk + Avatar + Bộ đếm treo máy AFK ổn định & Khóa chạm chống lưu ảnh
 * - Thanh kết nối DeX nhanh: Cáp HDMI/C, Phản chiếu TV (Smart View), Chuột Bay DeX (Air Mouse + Trackpad)
 * - Bộ chọn đích màn hình (Flex Window / Màn hình rời / Chính) & Tỷ lệ khung hình ngoài
 * - Ứng dụng ghim & Thư mục Desktop
 */
@Composable
fun PixdeskHomeWorkspaceScreen(
    displayProfile: DisplayProfile,
    selectedTargetDisplayId: Int,
    flexScaleMode: FlexScaleMode,
    afkState: AfkSessionState,
    settings: PixdeskSettings,
    pinnedApps: List<AppItem>,
    mouseCountdownSeconds: Int?,
    connectedTargetName: String,
    onSelectTargetDisplayId: (Int) -> Unit,
    onSelectFlexScaleMode: (FlexScaleMode) -> Unit,
    onMoveHubToTargetDisplay: () -> Unit,
    onStartAfk: () -> Unit,
    onTogglePauseAfk: () -> Unit,
    onStopAfk: () -> Unit,
    onEnableTouchLock: () -> Unit,
    onConnectCable: () -> Unit,
    onOpenCoverWorkspace: () -> Unit,
    onShowCoverPresentation: () -> Unit,
    coverBlockNotice: String?,
    isCoverServiceActive: Boolean,
    onConnectTvMirror: () -> Unit,
    onOpenAirMouse: () -> Unit,
    onCancelCountdown: () -> Unit,
    onLaunchApp: (AppItem) -> Unit,
    onOpenFolder: (AppFolder) -> Unit,
    onOpenAppDrawer: () -> Unit
) {
    val isDark = settings.wallpaperPreset.isDark
    val cardBg = PixdeskColors.cardSurface(isDark)
    val btnBg = PixdeskColors.softButtonSurface(isDark)
    val textMain = PixdeskColors.primaryText(isDark)
    val textSub = PixdeskColors.secondaryText(isDark)
    val iconDp = (40f * (settings.iconScalePercent / 100f)).dp

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        // Banner đếm ngược 5 giây chuyển sang Chuột Bay sau khi kết nối TV/Màn hình ngoài
        if (mouseCountdownSeconds != null) {
            item(key = "countdown_banner") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(PixdeskColors.ActiveGlowBrush)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Đã kết nối $connectedTargetName • Chuột Bay sau ${mouseCountdownSeconds}s",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF111827),
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "Hủy",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFB91C1C),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onCancelCountdown)
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }

        // 1. Thẻ Pixdesk Desktop & Treo máy AFK
        item(key = "home_afk_hero") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(cardBg)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Image(
                            painter = painterResource(id = R.drawable.app_avatar),
                            contentDescription = "Pixdesk",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(44.dp).clip(CircleShape)
                        )
                        Column {
                            Text("Pixdesk Desktop", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = textMain)
                            Text(
                                text = if (afkState.isRunning) {
                                    "Đang treo AFK • ${AfkForegroundService.formatDuration(afkState.elapsedSeconds)}"
                                } else {
                                    "Z Flip 5 • ${displayProfile.widthDp}×${displayProfile.heightDp}dp"
                                },
                                fontSize = 11.sp,
                                fontFamily = if (afkState.isRunning) FontFamily.Monospace else FontFamily.Default,
                                color = if (afkState.isRunning) Color(0xFF059669) else textSub
                            )
                        }
                    }

                    // Nút Bật/Dừng AFK + Khoá chạm
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .then(
                                    if (afkState.isRunning) Modifier.background(PixdeskColors.ToggleOnAmber)
                                    else Modifier.background(PixdeskColors.ActiveGlowBrush)
                                )
                                .clickable {
                                    if (!afkState.isRunning) onStartAfk() else onTogglePauseAfk()
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = when {
                                    !afkState.isRunning -> "Bật AFK"
                                    afkState.isPaused -> "Tiếp"
                                    else -> "Tạm dừng"
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF111827)
                            )
                        }
                        if (afkState.isRunning) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFFEE2E2))
                                    .clickable(onClick = onStopAfk),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Outlined.Stop, "Dừng", Modifier.size(18.dp), tint = Color(0xFFDC2626))
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(btnBg)
                                .clickable(onClick = onEnableTouchLock),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Outlined.Lock, "Khoá chạm", Modifier.size(17.dp), tint = textMain)
                        }
                    }
                }

                // Thanh giảm sáng chống lưu ảnh khi AFK đang chạy
                if (afkState.isRunning) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Sáng AFK ${(afkState.dimLevel * 100).toInt()}%", fontSize = 11.sp, color = textSub)
                        Slider(
                            value = afkState.dimLevel,
                            onValueChange = { AfkForegroundService.updateUiFlags(dimLevel = it) },
                            valueRange = 0.01f..0.40f,
                            modifier = Modifier.weight(1f).height(24.dp).padding(start = 8.dp)
                        )
                    }
                }

                // 3 nút DeX nhanh: Mở PC DeX / Phản chiếu TV / Chuột Bay
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HomeActionPill(
                        icon = Icons.Outlined.DesktopWindows,
                        label = "Mở PC DeX",
                        bg = btnBg,
                        fg = textMain,
                        modifier = Modifier.weight(1f),
                        onClick = onConnectCable
                    )
                    HomeActionPill(
                        icon = Icons.Outlined.Cast,
                        label = "Chiếu TV",
                        bg = btnBg,
                        fg = textMain,
                        modifier = Modifier.weight(1f),
                        onClick = onConnectTvMirror
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(18.dp))
                            .background(PixdeskColors.ActiveGlowBrush)
                            .clickable(onClick = onOpenAirMouse)
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Outlined.Mouse, null, Modifier.size(16.dp), tint = Color(0xFF111827))
                            Text("Chuột Bay", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF111827), maxLines = 1)
                        }
                    }
                }
            }
        }

        // 1.5. Thẻ Chế độ Màn hình ngoài toàn diện (Z Flip 5 Flex Window Pro)
        item(key = "home_cover_workspace_card") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(cardBg)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Màn hình ngoài Z Flip 5 (Flex Window)",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = textMain
                        )
                        Text(
                            text = when {
                                displayProfile.isCompactCover -> "Đang chạy trực tiếp trên Flex Window ✅"
                                displayProfile.hasCoverDisplay -> "Đã phát hiện màn phụ #${displayProfile.coverDisplayId} • Sẵn sàng đẩy ra ngoài"
                                else -> "Màn hình trong • Tự chuyển Cover Workspace khi gập máy"
                            },
                            fontSize = 10.sp,
                            color = if (displayProfile.hasCoverDisplay || displayProfile.isCompactCover) Color(0xFF059669) else textSub
                        )
                    }
                    Text(
                        text = if (isCoverServiceActive) "Nền: BẬT" else "Nền: TẮT",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isCoverServiceActive) Color(0xFF059669) else textSub
                    )
                }

                coverBlockNotice?.let { warn ->
                    Text(
                        text = warn,
                        fontSize = 10.sp,
                        color = Color(0xFFB45309),
                        lineHeight = 14.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFFFEF3C7))
                            .padding(8.dp)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(18.dp))
                            .background(PixdeskColors.ActiveGlowBrush)
                            .clickable(onClick = onOpenCoverWorkspace)
                            .padding(vertical = 8.dp, horizontal = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Outlined.Smartphone, null, Modifier.size(16.dp), tint = Color(0xFF111827))
                            Text("Cover Workspace", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF111827), maxLines = 1)
                        }
                    }
                    HomeActionPill(
                        icon = Icons.Outlined.SmartDisplay,
                        label = "Cover Presentation",
                        bg = btnBg,
                        fg = textMain,
                        modifier = Modifier.weight(1f),
                        onClick = onShowCoverPresentation
                    )
                }
            }
        }

        // 2. Chọn Màn hình đích & Tỷ lệ chạy App ngoài Flex Window
        item(key = "home_display_router") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(cardBg)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Đưa App ra màn hình ngoài / DeX", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = textSub)
                    if (selectedTargetDisplayId != displayProfile.displayId) {
                        Text(
                            text = "Đẩy Pixdesk sang ›",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF2563EB),
                            modifier = Modifier.clickable(onClick = onMoveHubToTargetDisplay)
                        )
                    }
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(displayProfile.availableDisplays, key = { it.displayId }) { target ->
                        val active = target.displayId == selectedTargetDisplayId
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (active) PixdeskColors.ToggleOnAmber else btnBg)
                                .clickable { onSelectTargetDisplayId(target.displayId) }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = target.label,
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) Color(0xFF111827) else textMain
                            )
                        }
                    }
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(FlexScaleMode.entries, key = { it.id }) { mode ->
                        val active = mode == flexScaleMode
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .then(
                                    if (active) Modifier.background(PixdeskColors.ActiveGlowBrush)
                                    else Modifier.background(btnBg)
                                )
                                .clickable { onSelectFlexScaleMode(mode) }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = mode.label,
                                fontSize = 10.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) Color(0xFF111827) else textMain
                            )
                        }
                    }
                }
            }
        }

        // 3. Thư mục & App ghim trên màn hình chính Pixdesk
        item(key = "home_pinned_workspace") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(cardBg)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Lối tắt Desktop & Màn ngoài", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = textSub)
                    Text(
                        text = "+ Tất cả app",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF2563EB),
                        modifier = Modifier.clickable(onClick = onOpenAppDrawer)
                    )
                }

                if (pinnedApps.isEmpty() && settings.folders.isEmpty()) {
                    Text(
                        text = "Nhấn giữ bất kỳ biểu tượng nào trong Ngăn kéo ứng dụng để ghim lên đây & thanh Dock.",
                        fontSize = 12.sp,
                        color = textSub
                    )
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(settings.folders, key = { "hf_${it.id}" }) { folder ->
                            Column(
                                modifier = Modifier
                                    .width(58.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { onOpenFolder(folder) }
                                    .padding(4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(iconDp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(btnBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Outlined.Folder, null, tint = textMain)
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(folder.name, fontSize = 10.sp, color = textMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }

                        items(pinnedApps, key = { "hp_${it.packageName}" }) { app ->
                            Column(
                                modifier = Modifier
                                    .width(58.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { onLaunchApp(app) }
                                    .padding(4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                app.iconBitmap?.let {
                                    Image(
                                        bitmap = it.asImageBitmap(),
                                        contentDescription = app.label,
                                        modifier = Modifier.size(iconDp).clip(RoundedCornerShape(13.dp))
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(app.label, fontSize = 10.sp, color = textMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    bg: Color,
    fg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, null, Modifier.size(16.dp), tint = fg)
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = fg, maxLines = 1)
        }
    }
}
