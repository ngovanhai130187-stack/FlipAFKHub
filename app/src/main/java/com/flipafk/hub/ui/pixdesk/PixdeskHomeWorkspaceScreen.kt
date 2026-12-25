package com.flipafk.hub.ui.pixdesk

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.BuildConfig
import com.flipafk.hub.R
import com.flipafk.hub.data.AppUpdateInfo
import com.flipafk.hub.data.AppUpdateUiState
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.service.FlipControlAccessibilityService

/**
 * Màn hình Chính Pixdesk v21 (One UI 9 DeX & Flex Window) — Đã bỏ chế độ Lối tắt & Treo máy AFK!
 */
@Composable
fun PixdeskHomeWorkspaceScreen(
    displayProfile: DisplayProfile,
    toggleState: SystemToggleState,
    settings: PixdeskSettings,
    updateState: AppUpdateUiState = AppUpdateUiState(),
    totalInstalledApps: Int,
    mouseCountdownSeconds: Int?,
    connectedTargetName: String,
    isCoverServiceActive: Boolean,
    onToggleMasterEnabled: (Boolean) -> Unit,
    onShutdownPixdeskCompletely: () -> Unit = {},
    onUpdateSettings: (PixdeskSettings) -> Unit,
    onSetAutoRotate: (Boolean) -> Unit,
    onToggleAdvancedCoverBar: (Boolean) -> Unit,
    onOpenCoverWorkspace: () -> Unit,
    onOpenCoverAppsPicker: () -> Unit,
    onOpenHiddenApps: () -> Unit = {},
    onOpenWallpaper: () -> Unit = {},
    onOpenPermissionWizard: () -> Unit,
    onCycleUiStyle: () -> Unit = {},
    onCheckAutoUpdate: () -> Unit = {},
    onInstallAutoUpdate: (AppUpdateInfo) -> Unit = {},
    onToggleInnerLock: (Boolean) -> Unit,
    onLaunchDexDesktop: () -> Unit,
    onOpenDexbOneUi: () -> Unit = {},
    onConnectTvMirror: () -> Unit,
    onOpenAirMouse: () -> Unit,
    onOpenDrivingMode: () -> Unit = {},
    onOpenLilyAi: () -> Unit = {},
    onDisableAccessibilityCompat: () -> Unit = {},
    onRepairCoverGeometry: () -> Unit = {},
    onCancelCountdown: () -> Unit
) {
    val isDark = settings.wallpaperPreset.isDark
    val cardBg = PixdeskColors.cardSurface(isDark)
    val btnBg = PixdeskColors.softButtonSurface(isDark)
    val textMain = PixdeskColors.primaryText(isDark)
    val textSub = PixdeskColors.secondaryText(isDark)
    val coverAppCount = if (settings.coverAllowedPackages.isEmpty()) totalInstalledApps else settings.coverAllowedPackages.size

    if (settings.uiStyle.isAppllama) {
        AppllamaHomeWorkspaceContent(
            displayProfile = displayProfile,
            toggleState = toggleState,
            settings = settings,
            updateState = updateState,
            totalInstalledApps = totalInstalledApps,
            coverAppCount = coverAppCount,
            mouseCountdownSeconds = mouseCountdownSeconds,
            connectedTargetName = connectedTargetName,
            isCoverServiceActive = isCoverServiceActive,
            onToggleMasterEnabled = onToggleMasterEnabled,
            onShutdownPixdeskCompletely = onShutdownPixdeskCompletely,
            onUpdateSettings = onUpdateSettings,
            onSetAutoRotate = onSetAutoRotate,
            onToggleAdvancedCoverBar = onToggleAdvancedCoverBar,
            onOpenCoverWorkspace = onOpenCoverWorkspace,
            onOpenCoverAppsPicker = onOpenCoverAppsPicker,
            onOpenHiddenApps = onOpenHiddenApps,
            onOpenWallpaper = onOpenWallpaper,
            onOpenPermissionWizard = onOpenPermissionWizard,
            onCycleUiStyle = onCycleUiStyle,
            onCheckAutoUpdate = onCheckAutoUpdate,
            onInstallAutoUpdate = onInstallAutoUpdate,
            onToggleInnerLock = onToggleInnerLock,
            onLaunchDexDesktop = onLaunchDexDesktop,
            onOpenDexbOneUi = onOpenDexbOneUi,
            onConnectTvMirror = onConnectTvMirror,
            onOpenAirMouse = onOpenAirMouse,
            onOpenDrivingMode = onOpenDrivingMode,
            onOpenLilyAi = onOpenLilyAi,
            onDisableAccessibilityCompat = onDisableAccessibilityCompat,
            onRepairCoverGeometry = onRepairCoverGeometry,
            onCancelCountdown = onCancelCountdown
        )
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(top = 2.dp, bottom = 16.dp)
    ) {
        // Banner đếm ngược 5 giây chuyển sang Chuột DeX khi cắm màn hình rời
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
                        text = "Đã kết nối $connectedTargetName • Điều khiển DeX sau ${mouseCountdownSeconds}s",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF111827),
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "Huỷ",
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

        // Banner tự động cập nhật khi có phiên bản mới trên GitHub Releases!
        updateState.availableUpdate?.let { upd ->
            item(key = "home_auto_update_banner") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(PixdeskColors.ActiveGlowBrush)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Đã có Pixdesk ${upd.tagName}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF111827))
                            Text(
                                text = updateState.statusMessage ?: "Tự tải và cập nhật đè, giữ nguyên mọi cài đặt",
                                fontSize = 11.sp,
                                color = Color(0xFF1E293B),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!updateState.downloading) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0xFF111827))
                                    .clickable { onInstallAutoUpdate(upd) }
                                    .padding(horizontal = 12.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = if (updateState.downloadedReadyToInstall) "Cài đặt ngay" else "Cập nhật",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }
                    }
                    if (updateState.downloading) {
                        LinearProgressIndicator(progress = { updateState.downloadProgress }, modifier = Modifier.fillMaxWidth())
                        Text("Đang tải ${(updateState.downloadProgress * 100).toInt()}%...", fontSize = 11.sp, color = Color(0xFF111827))
                    }
                }
            }
        }

        // 1. Thanh công tắc tổng Bật / Tắt hoàn toàn Pixdesk (0 chạy ngầm, 0 xung đột app khác!)
        item(key = "home_master_toggle") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(if (settings.pixdeskEnabled) PixdeskColors.ToggleOnAmber else cardBg)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggleMasterEnabled(!settings.pixdeskEnabled) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (settings.pixdeskEnabled) "Pixdesk đang BẬT · Màn ngoài & DeX" else "Pixdesk đang TẮT hoàn toàn",
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (settings.pixdeskEnabled) Color(0xFF0F172A) else textMain
                        )
                        Text(
                            text = if (settings.pixdeskEnabled) {
                                if (isCoverServiceActive) "Đang sẵn sàng cho Flex Window & Samsung DeX"
                                else "Gạt tắt hoặc bấm 'Tắt hẳn' để dừng chạy ngầm & tránh xung đột"
                            } else {
                                "0 tiến trình chạy ngầm · Đã tắt Trợ năng · Không xung đột Ngân hàng/Game"
                            },
                            fontSize = 11.sp,
                            color = if (settings.pixdeskEnabled) Color(0xFF1E293B) else textSub
                        )
                    }
                    Switch(
                        checked = settings.pixdeskEnabled,
                        onCheckedChange = onToggleMasterEnabled,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF0F172A),
                            checkedTrackColor = Color(0x440F172A)
                        )
                    )
                }
                if (settings.pixdeskEnabled) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFFDC2626))
                            .clickable(onClick = onShutdownPixdeskCompletely)
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Outlined.PowerSettingsNew, null, Modifier.size(16.dp), tint = Color.White)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Tắt hẳn Pixdesk & Thoát (0 chạy ngầm · 0 xung đột)",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF2563EB))
                            .clickable { onToggleMasterEnabled(true) }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Outlined.PowerSettingsNew, null, Modifier.size(16.dp), tint = Color.White)
                        Spacer(Modifier.width(6.dp))
                        Text("Bật lại Pixdesk ngay", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }
        }

        // 2. Thẻ Trạng thái Avatar gọn đẹp (giống thiết kế mẫu Pixdesk)
        item(key = "home_status_hero") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(cardBg)
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.app_avatar),
                    contentDescription = "Pixdesk",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(74.dp)
                        .clip(RoundedCornerShape(22.dp))
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusLine(
                        title = "Màn hình ngoài",
                        subtitle = when {
                            displayProfile.isCompactCover -> "Đang hoạt động trên Flex ✅"
                            toggleState.flexEdgePillOn -> "Đã gắn thanh mép trái Flex ✅"
                            displayProfile.hasCoverDisplay -> "Sẵn sàng khi gập Z Flip 5"
                            else -> "Nhấn Màn ngoài để mở nhanh"
                        },
                        ok = displayProfile.isCompactCover || toggleState.flexEdgePillOn,
                        textMain = textMain,
                        textSub = textSub
                    )
                    StatusLine(
                        title = "Desktop DeX",
                        subtitle = if (displayProfile.hasExternalDexDisplay) {
                            "Đã cắm ${displayProfile.externalDisplayName} ✅"
                        } else {
                            "Cắm cáp HDMI hoặc chiếu TV"
                        },
                        ok = displayProfile.hasExternalDexDisplay,
                        textMain = textMain,
                        textSub = textSub
                    )

                    if (!toggleState.accessibilityReady || !toggleState.canDrawOverlays) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFFFEF3C7))
                                .clickable(onClick = onOpenPermissionWizard)
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "Mở khoá quyền nhanh (Trợ năng & Overlay) ›",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF92400E)
                            )
                        }
                    } else {
                        Text(
                            text = "Quyền Trợ năng & Overlay: Đã bật đầy đủ ✅",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF059669)
                        )
                    }
                }
            }
        }

        // 3. Hàng 4 nút tròn lớn gọn đẹp (Màn ngoài • PC DeX • Chuột DeX • Khoá trong)
        item(key = "home_circle_actions") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(cardBg)
                    .padding(vertical = 12.dp, horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                HomeCircleButton(
                    icon = Icons.Outlined.Smartphone,
                    label = "Màn ngoài",
                    active = isCoverServiceActive || displayProfile.isCompactCover,
                    btnBg = btnBg,
                    textMain = textMain,
                    onClick = onOpenCoverWorkspace
                )
                HomeCircleButton(
                    icon = Icons.Outlined.DesktopWindows,
                    label = "DexB DeX",
                    active = displayProfile.hasExternalDexDisplay,
                    btnBg = btnBg,
                    textMain = textMain,
                    onClick = onLaunchDexDesktop
                )
                HomeCircleButton(
                    icon = Icons.Outlined.Tv,
                    label = "Chiếu TV",
                    active = displayProfile.hasExternalDexDisplay,
                    btnBg = btnBg,
                    textMain = textMain,
                    onClick = onOpenDexbOneUi
                )
                HomeCircleButton(
                    icon = Icons.Outlined.DoNotTouch,
                    label = "Khoá trong",
                    active = settings.innerTouchLocked,
                    btnBg = btnBg,
                    textMain = textMain,
                    onClick = { onToggleInnerLock(!settings.innerTouchLocked) }
                )
            }
        }

        // 3.2. Thẻ Desktop One UI (DexB 1.6 Engine) — Mở Samsung DeX thật 100% (HDMI & Smart View)
        item(key = "home_dexb_oneui_card") {
            DexbHomeQuickCard(
                onOpenPanel = onOpenDexbOneUi
            )
        }

        // 3.5. Thẻ Hỗ trợ Lái xe Pro & Trợ lý Chatbot Lily AI Box
        item(key = "home_driving_bar") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF047857), Color(0xFF0369A1))))
                        .clickable(onClick = onOpenDrivingMode)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier.size(38.dp).clip(CircleShape).background(Color(0x33FFFFFF)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Outlined.DirectionsCar, null, Modifier.size(21.dp), tint = Color.White)
                        }
                        Column {
                            Text("Lái xe Pro · Google Maps 3D & 46 Biển VN", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                            Text("Xe chân thực · Cảnh báo 30m biển cấm & đèn đỏ · Bản đồ 3D", fontSize = 10.sp, color = Color.White.copy(alpha = 0.9f), maxLines = 1)
                        }
                    }
                    Icon(Icons.Outlined.ChevronRight, null, Modifier.size(20.dp), tint = Color.White)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF6D28D9), Color(0xFFDB2777))))
                        .clickable(onClick = onOpenLilyAi)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier.size(38.dp).clip(CircleShape).background(Color(0x33FFFFFF)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(21.dp), tint = Color.White)
                        }
                        Column {
                            Text("Lily AI Box · Chatbox & Gọi thoại AI", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                            Text("Trò chuyện giọng nói · Điều khiển máy · Bộ nhớ riêng · Gemini/GPT", fontSize = 10.sp, color = Color.White.copy(alpha = 0.9f), maxLines = 1)
                        }
                    }
                    Icon(Icons.Outlined.ChevronRight, null, Modifier.size(20.dp), tint = Color.White)
                }
            }
        }

        // 4. Kích hoạt thực thi Màn hình ngoài & Chiếu TV gọn trong 1 thẻ sạch đẹp
        item(key = "home_cover_switches") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(cardBg)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                CompactToggleRow(
                    title = "An toàn app Ngân hàng màn ngoài",
                    subtitle = "Tự ẩn lớp phủ Pixdesk để dùng VCB, TCB, MB, MoMo không cần mở máy",
                    checked = settings.bankingSafeModeEnabled,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = { onUpdateSettings(settings.copy(bankingSafeModeEnabled = it)) }
                )
                HorizontalDivider(color = if (isDark) Color(0xFF263044) else Color(0xFFE5EAF2), thickness = 0.6.dp)
                CompactToggleRow(
                    title = "Thay mặc định Good Lock khi gập",
                    subtitle = "Nhấn Home ở màn ngoài luôn quay về Pixdesk",
                    checked = settings.replaceSamsungCoverHome,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = { onUpdateSettings(settings.copy(replaceSamsungCoverHome = it)) }
                )
                HorizontalDivider(color = if (isDark) Color(0xFF263044) else Color(0xFFE5EAF2), thickness = 0.6.dp)
                CompactToggleRow(
                    title = "Tự xoay màn hình",
                    subtitle = "Chung với nút Tự xoay của máy, cho cả màn trong và màn ngoài",
                    checked = settings.coverAutoRotateEnabled,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = { onSetAutoRotate(it) }
                )
                HorizontalDivider(color = if (isDark) Color(0xFF263044) else Color(0xFFE5EAF2), thickness = 0.6.dp)
                CompactToggleRow(
                    title = "Nhấp 2 lần để tắt màn hình",
                    subtitle = "Chạm đúp vào nền hoặc thanh giờ để khoá tắt màn nhanh",
                    checked = settings.doubleTapToSleepEnabled,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = { onUpdateSettings(settings.copy(doubleTapToSleepEnabled = it)) }
                )
                HorizontalDivider(color = if (isDark) Color(0xFF263044) else Color(0xFFE5EAF2), thickness = 0.6.dp)
                CompactToggleRow(
                    title = "Thanh mở app mép trái Flex",
                    subtitle = "Chạm mở ngăn kéo app ngay trên màn ngoài",
                    checked = settings.advancedCoverLauncher,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = onToggleAdvancedCoverBar
                )
                HorizontalDivider(color = if (isDark) Color(0xFF263044) else Color(0xFFE5EAF2), thickness = 0.6.dp)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(PixdeskColors.ToggleOnAmber)
                            .clickable(onClick = onOpenWallpaper)
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Hình nền", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0F172A), maxLines = 1)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(btnBg)
                            .clickable(onClick = onOpenHiddenApps)
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (settings.hiddenPackages.isNotEmpty()) "Ẩn app (${settings.hiddenPackages.size})" else "Ẩn app",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = textMain,
                            maxLines = 1
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(btnBg)
                            .clickable(onClick = onConnectTvMirror)
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Chiếu TV", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = textMain, maxLines = 1)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(btnBg)
                            .clickable(onClick = onCheckAutoUpdate)
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (updateState.checking) "Kiểm..." else "Cập nhật",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = textMain,
                            maxLines = 1
                        )
                    }
                }
                updateState.statusMessage?.let { msg ->
                    Text(
                        text = msg,
                        fontSize = 10.sp,
                        color = Color(0xFF2563EB),
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusLine(
    title: String,
    subtitle: String,
    ok: Boolean,
    textMain: Color,
    textSub: Color
) {
    Column {
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = textMain)
        Text(
            text = subtitle,
            fontSize = 11.sp,
            color = if (ok) Color(0xFF059669) else textSub,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HomeCircleButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    btnBg: Color,
    textMain: Color,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(72.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .then(
                    if (active) Modifier.background(PixdeskColors.ToggleOnAmber)
                    else Modifier.background(btnBg)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, Modifier.size(22.dp), tint = if (active) Color(0xFF111827) else textMain)
        }
        Spacer(Modifier.height(6.dp))
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = textMain, textAlign = TextAlign.Center, maxLines = 1)
    }
}

@Composable
private fun CompactToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    textMain: Color,
    textSub: Color,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = textMain)
            Text(subtitle, fontSize = 10.sp, color = textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * Giao diện Trang chủ Điện thoại chuẩn thiết kế https://appllama.io/
 * (Tactile Obsidian Gallery + Champagne #F0DCC8 Accent + .AppLens Bento Metrics + Dual Pill CTAs + Warm Footer).
 */
@Composable
private fun AppllamaHomeWorkspaceContent(
    displayProfile: DisplayProfile,
    toggleState: SystemToggleState,
    settings: PixdeskSettings,
    updateState: AppUpdateUiState,
    totalInstalledApps: Int,
    coverAppCount: Int,
    mouseCountdownSeconds: Int?,
    connectedTargetName: String,
    isCoverServiceActive: Boolean,
    onToggleMasterEnabled: (Boolean) -> Unit,
    onShutdownPixdeskCompletely: () -> Unit = {},
    onUpdateSettings: (PixdeskSettings) -> Unit,
    onSetAutoRotate: (Boolean) -> Unit,
    onToggleAdvancedCoverBar: (Boolean) -> Unit,
    onOpenCoverWorkspace: () -> Unit,
    onOpenCoverAppsPicker: () -> Unit,
    onOpenHiddenApps: () -> Unit = {},
    onOpenWallpaper: () -> Unit = {},
    onOpenPermissionWizard: () -> Unit,
    onCycleUiStyle: () -> Unit,
    onCheckAutoUpdate: () -> Unit,
    onInstallAutoUpdate: (AppUpdateInfo) -> Unit,
    onToggleInnerLock: (Boolean) -> Unit,
    onLaunchDexDesktop: () -> Unit,
    onOpenDexbOneUi: () -> Unit = {},
    onConnectTvMirror: () -> Unit,
    onOpenAirMouse: () -> Unit,
    onOpenDrivingMode: () -> Unit,
    onOpenLilyAi: () -> Unit,
    onDisableAccessibilityCompat: () -> Unit,
    onRepairCoverGeometry: () -> Unit,
    onCancelCountdown: () -> Unit
) {
    val palette = AppllamaTheme.paletteFor(settings)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 22.dp)
    ) {
        // 0. Banner đếm ngược 5s Chuột DeX (nếu đang cắm màn rời)
        if (mouseCountdownSeconds != null) {
            item(key = "al_countdown") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(palette.brandChampagne)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Đã cắm $connectedTargetName · Điều khiển DeX sau ${mouseCountdownSeconds}s",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.brandInk,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "Huỷ",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFB91C1C),
                        modifier = Modifier.clickable(onClick = onCancelCountdown).padding(start = 8.dp)
                    )
                }
            }
        }

        // 0.5. Banner tự cập nhật APK mới
        updateState.availableUpdate?.let { upd ->
            item(key = "al_update") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(palette.brandChampagne)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Bản mới Pixdesk ${upd.tagName}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = palette.brandInk)
                            Text(
                                text = updateState.statusMessage ?: "Tải & cập nhật đè trực tiếp không mất cài đặt",
                                fontSize = 11.sp,
                                color = palette.footerMuted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!updateState.downloading) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(palette.brandInk)
                                    .clickable { onInstallAutoUpdate(upd) }
                                    .padding(horizontal = 13.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = if (updateState.downloadedReadyToInstall) "Cài đặt ngay" else "Cập nhật",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.brandChampagne
                                )
                            }
                        }
                    }
                    if (updateState.downloading) {
                        LinearProgressIndicator(progress = { updateState.downloadProgress }, modifier = Modifier.fillMaxWidth())
                        Text("Đang tải ${(updateState.downloadProgress * 100).toInt()}%...", fontSize = 11.sp, color = palette.brandInk)
                    }
                }
            }
        }

        // 1. COMPACT EDITORIAL HERO SECTION (Gọn gàng, dễ nhìn trên 1 khung hình!)
        item(key = "al_hero") {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(palette.lensCard)
                            .border(1.dp, palette.hairlineStrong, CircleShape)
                            .clickable { onToggleMasterEnabled(!settings.pixdeskEnabled) }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (settings.pixdeskEnabled) palette.success else palette.labelTertiary)
                        )
                        Text(
                            text = if (settings.pixdeskEnabled) "Pixdesk ${BuildConfig.VERSION_NAME} · Đang bật" else "Pixdesk đang tạm tắt",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.labelSecondary
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (settings.pixdeskEnabled) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color(0xFFDC2626))
                                    .clickable(onClick = onShutdownPixdeskCompletely)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Outlined.PowerSettingsNew, "Tắt hẳn Pixdesk", Modifier.size(13.dp), tint = Color.White)
                                Text("Tắt hẳn", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                            }
                        }
                        Switch(
                            checked = settings.pixdeskEnabled,
                            onCheckedChange = onToggleMasterEnabled,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = palette.accentInk,
                                checkedTrackColor = palette.accent
                            )
                        )
                    }
                }

                if (!settings.pixdeskEnabled) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xFF1D4ED8))
                            .clickable { onToggleMasterEnabled(true) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Pixdesk đang TẮT hoàn toàn", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            Text("0 chạy ngầm · Đã dừng Trợ năng · Không xung đột app khác", fontSize = 10.sp, color = Color(0xFFDBEAFE))
                        }
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White)
                                .padding(horizontal = 11.dp, vertical = 5.dp)
                        ) {
                            Text("Bật lại", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1D4ED8))
                        }
                    }
                }

                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(color = palette.labelPrimary)) {
                            append("Làm chủ mọi màn hình ")
                        }
                        withStyle(SpanStyle(color = if (palette.isDark) palette.brandChampagne else Color(0xFFB4783C))) {
                            append("Z Flip 5")
                        }
                    },
                    fontSize = 21.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.5).sp,
                    lineHeight = 25.sp
                )

                Text(
                    text = if (displayProfile.hasExternalDexDisplay) {
                        "Đang liên kết ${displayProfile.externalDisplayName} · DeX độc lập & Chế độ Điều khiển."
                    } else if (isCoverServiceActive) {
                        "Màn ngoài ổn định · $coverAppCount app sẵn sàng · Chạy mát, hạn chế tiến trình nền."
                    } else {
                        "Flex Window mượt mát · DeX độc lập · Chế độ Điều khiển toàn màn hình."
                    },
                    fontSize = 11.5.sp,
                    color = palette.labelSecondary,
                    lineHeight = 16.sp
                )

                // Cặp nút CTA viên thuốc chuẩn appllama.io (.btn-accent + .btn-glass)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AppllamaPrimaryPillButton(
                        text = "Mở Màn Ngoài",
                        palette = palette,
                        icon = Icons.Outlined.Smartphone,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenCoverWorkspace
                    )
                    AppllamaGlassPillButton(
                        text = if (displayProfile.hasExternalDexDisplay) "DexB DeX" else "Chiếu TV DexB",
                        palette = palette,
                        icon = Icons.Outlined.DesktopWindows,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenDexbOneUi
                    )
                }

                // Hàng chip nhanh phụ dạng kính mờ (bổ sung nút Đổi hình nền rõ ràng ngay màn chính!)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AppllamaMiniActionChip(
                        icon = Icons.Outlined.Image,
                        label = "Hình nền",
                        active = true,
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenWallpaper
                    )
                    AppllamaMiniActionChip(
                        icon = Icons.Outlined.Tv,
                        label = "Chiếu TV",
                        active = displayProfile.hasExternalDexDisplay,
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenDexbOneUi
                    )
                    AppllamaMiniActionChip(
                        icon = Icons.Outlined.DoNotTouch,
                        label = if (settings.innerTouchLocked) "Mở trong" else "Khoá trong",
                        active = settings.innerTouchLocked,
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        onClick = { onToggleInnerLock(!settings.innerTouchLocked) }
                    )
                    AppllamaMiniActionChip(
                        icon = Icons.Outlined.VisibilityOff,
                        label = if (settings.hiddenPackages.isNotEmpty()) "Ẩn (${settings.hiddenPackages.size})" else "Ẩn app",
                        active = settings.hiddenPackages.isNotEmpty(),
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenHiddenApps
                    )
                }

                // Thẻ Desktop One UI (DexB 1.6 Engine — Samsung DeX thật 100%)
                DexbHomeQuickCard(
                    onOpenPanel = onOpenDexbOneUi
                )

                // Thẻ Hỗ trợ Lái xe Pro & Trợ lý Chatbot Lily AI Box
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF0A84FF), Color(0xFF047857))))
                        .border(1.dp, Color(0x44FFFFFF), RoundedCornerShape(18.dp))
                        .clickable(onClick = onOpenDrivingMode)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.DirectionsCar, null, Modifier.size(19.dp), tint = Color.White)
                        Column {
                            Text("Lái xe Pro · Google Maps 3D & 46 Biển VN", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                            Text("Xe chân thực · Cảnh báo 30m biển cấm & đèn đỏ · Bản đồ 3D", fontSize = 9.5.sp, color = Color.White.copy(alpha = 0.9f), maxLines = 1)
                        }
                    }
                    Icon(Icons.Outlined.ChevronRight, null, Modifier.size(18.dp), tint = Color.White)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF6D28D9), Color(0xFFEC4899))))
                        .border(1.dp, Color(0x44FFFFFF), RoundedCornerShape(18.dp))
                        .clickable(onClick = onOpenLilyAi)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(19.dp), tint = Color.White)
                        Column {
                            Text("Lily AI Box · Chatbox & Gọi thoại AI", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                            Text("Nói chuyện rảnh tay · Điều khiển máy · Bộ nhớ riêng · Gemini/GPT", fontSize = 9.5.sp, color = Color.White.copy(alpha = 0.9f), maxLines = 1)
                        }
                    }
                    Icon(Icons.Outlined.ChevronRight, null, Modifier.size(18.dp), tint = Color.White)
                }

                // Hàng tiện ích nhanh 1 chạm: Khôi phục gốc Good Lock + Tự bảo vệ Trợ năng
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.lensCard)
                            .border(1.dp, palette.hairlineStrong, RoundedCornerShape(14.dp))
                            .clickable(onClick = onRepairCoverGeometry)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Outlined.AspectRatio, null, Modifier.size(14.dp), tint = palette.brandChampagne)
                        Text("Gốc Good Lock", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = palette.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (toggleState.accessibilityReady) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(palette.lensCard)
                                .border(1.dp, palette.hairlineStrong, RoundedCornerShape(14.dp))
                                .clickable(onClick = onDisableAccessibilityCompat)
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Outlined.VerifiedUser, null, Modifier.size(14.dp), tint = palette.success)
                            Text("Tắt Trợ năng", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = palette.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        // 2. THẺ .AppLens BENTO TRẠNG THÁI & THÔNG SỐ LỚN (TABULAR-NUMS CHAMPAGNE)
        item(key = "al_lens_metrics") {
            AppllamaLensCard(palette = palette) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.app_avatar),
                        contentDescription = "Pixdesk",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .border(1.dp, palette.hairlineStrong, RoundedCornerShape(14.dp))
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Trạng thái hệ thống",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.labelPrimary
                        )
                        Text(
                            text = when {
                                !toggleState.accessibilityReady || !toggleState.canDrawOverlays -> "Cần bật Trợ năng & Overlay để chạy toàn diện"
                                displayProfile.hasExternalDexDisplay -> "Đã kết nối ${displayProfile.externalDisplayName}"
                                else -> "Trợ năng & Overlay đã bật đầy đủ"
                            },
                            fontSize = 11.sp,
                            color = if (!toggleState.accessibilityReady || !toggleState.canDrawOverlays) palette.warning else palette.success,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (!toggleState.accessibilityReady || !toggleState.canDrawOverlays) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(palette.brandChampagne)
                                .clickable(onClick = onOpenPermissionWizard)
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text("Mở quyền", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = palette.brandInk)
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = palette.hairline, thickness = 1.dp)
                Spacer(Modifier.height(12.dp))

                // 3 thông số lớn kiểu .AppLens_num (Champagne tabular numbers!)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    AppllamaMetricTile(
                        value = "${toggleState.batteryPercent}%",
                        caption = "Pin · ${toggleState.batteryTempC.toInt()}°C · Mát máy",
                        highlight = true,
                        palette = palette,
                        modifier = Modifier.weight(1f)
                    )
                    AppllamaMetricTile(
                        value = "$coverAppCount",
                        caption = "App ngoài / $totalInstalledApps",
                        highlight = false,
                        palette = palette,
                        modifier = Modifier.weight(1f)
                    )
                    AppllamaMetricTile(
                        value = if (displayProfile.hasExternalDexDisplay) "DeX" else "One UI 9",
                        caption = if (displayProfile.hasExternalDexDisplay) "Đang chạy độc lập" else "Sẵn sàng màn rời",
                        highlight = displayProfile.hasExternalDexDisplay,
                        palette = palette,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = palette.hairline, thickness = 1.dp)
                Spacer(Modifier.height(6.dp))

                CompactToggleRow(
                    title = "Tự bảo vệ Trợ năng & App Ngân hàng",
                    subtitle = "Tự tạm ẩn Trợ năng & lớp phủ khi mở Ngân hàng/Game, tự bật lại khi thoát",
                    checked = settings.bankingSafeModeEnabled,
                    textMain = palette.labelPrimary,
                    textSub = palette.labelTertiary,
                    onCheckedChange = { onUpdateSettings(settings.copy(bankingSafeModeEnabled = it)) }
                )
                HorizontalDivider(color = palette.hairline, thickness = 0.8.dp)
                CompactToggleRow(
                    title = "Thay mặc định Good Lock khi gập",
                    subtitle = "Nhấn Home ở màn ngoài luôn quay về Pixdesk",
                    checked = settings.replaceSamsungCoverHome,
                    textMain = palette.labelPrimary,
                    textSub = palette.labelTertiary,
                    onCheckedChange = { onUpdateSettings(settings.copy(replaceSamsungCoverHome = it)) }
                )
                HorizontalDivider(color = palette.hairline, thickness = 0.8.dp)
                CompactToggleRow(
                    title = "Tự xoay màn hình",
                    subtitle = "Chung với nút Tự xoay của máy, cho cả màn trong và màn ngoài",
                    checked = settings.coverAutoRotateEnabled,
                    textMain = palette.labelPrimary,
                    textSub = palette.labelTertiary,
                    onCheckedChange = { onSetAutoRotate(it) }
                )
                HorizontalDivider(color = palette.hairline, thickness = 0.8.dp)
                CompactToggleRow(
                    title = "Nhấp 2 lần vào Avatar để tắt màn",
                    subtitle = "Khoá tắt nhanh không chạm nhầm vào nút",
                    checked = settings.doubleTapToSleepEnabled,
                    textMain = palette.labelPrimary,
                    textSub = palette.labelTertiary,
                    onCheckedChange = { onUpdateSettings(settings.copy(doubleTapToSleepEnabled = it)) }
                )
                HorizontalDivider(color = palette.hairline, thickness = 0.8.dp)
                CompactToggleRow(
                    title = "Thanh mở app mép trái Flex",
                    subtitle = "Chạm mở ngăn kéo & nút nhanh ngoài màn hình",
                    checked = settings.advancedCoverLauncher,
                    textMain = palette.labelPrimary,
                    textSub = palette.labelTertiary,
                    onCheckedChange = onToggleAdvancedCoverBar
                )
            }
        }

        // 3. CHÂN TRANG CHAMPAGNE ẤM ÁP ĐẶC TRƯNG APPLLAMA.IO
        item(key = "al_footer") {
            AppllamaWarmFooterBanner(
                currentStyle = settings.uiStyle,
                palette = palette,
                versionLabel = BuildConfig.VERSION_NAME.substringBefore('-'),
                onCycleStyle = onCycleUiStyle,
                onOpenWallpaper = onOpenWallpaper,
                onCheckUpdate = onCheckAutoUpdate
            )
            updateState.statusMessage?.let { msg ->
                Text(
                    text = msg,
                    fontSize = 11.sp,
                    color = palette.labelSecondary,
                    modifier = Modifier.padding(top = 6.dp, start = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun AppllamaMiniActionChip(
    icon: ImageVector,
    label: String,
    active: Boolean,
    palette: AppllamaPalette,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .height(38.dp)
            .clip(CircleShape)
            .background(if (active) palette.accent else palette.lensCard)
            .border(1.dp, if (active) palette.accent else palette.hairlineStrong, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, null, Modifier.size(14.dp), tint = if (active) palette.accentInk else palette.labelSecondary)
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = if (active) palette.accentInk else palette.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DexbHomeQuickCard(
    onOpenPanel: () -> Unit
) {
    val context = LocalContext.current
    val engine = remember(context) { com.flipafk.hub.dexb.DexbEngineManager.get(context) }
    val dexbUi by engine.uiState.collectAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(DexbSkinColors.CardBrush)
            .border(1.dp, DexbSkinColors.Stroke, RoundedCornerShape(18.dp))
            .clickable(onClick = onOpenPanel)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(DexbSkinColors.StepCircle)
                .border(1.dp, DexbSkinColors.Stroke, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Outlined.DesktopWindows, null, Modifier.size(20.dp), tint = DexbSkinColors.White)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "DexB · Desktop One UI",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = DexbSkinColors.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            if (dexbUi.isConnected || dexbUi.isRunningOnSelected) DexbSkinColors.GreenText
                            else DexbSkinColors.AmberText
                        )
                )
            }
            val screenText = dexbUi.selectedScreen?.let { "${it.name} · ${it.resolutionLabel}" }
                ?: "Cắm HDMI hoặc mở Phản chiếu TV (Smart View)"
            Text(
                text = "${dexbUi.stateLabel} · $screenText",
                fontSize = 10.5.sp,
                color = DexbSkinColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(if (dexbUi.isRunningOnSelected) DexbSkinColors.DangerBtn else DexbSkinColors.PrimaryBtn)
                .border(1.dp, DexbSkinColors.Stroke, RoundedCornerShape(20.dp))
                .clickable {
                    if (dexbUi.isConnected && dexbUi.selectedDisplayId > 0) {
                        engine.toggleDesktop(dexbUi.selectedDisplayId) { msg ->
                            if (msg.isNotBlank()) {
                                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    } else {
                        onOpenPanel()
                    }
                }
                .padding(horizontal = 11.dp, vertical = 7.dp)
        ) {
            Text(
                text = when {
                    dexbUi.isRunningOnSelected -> "Tắt DeX"
                    dexbUi.isConnected && dexbUi.selectedDisplayId > 0 -> "Mở DeX"
                    else -> "Mở DexB"
                },
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = DexbSkinColors.White
            )
        }
    }
}

@Composable
private fun AppllamaMetricTile(
    value: String,
    caption: String,
    highlight: Boolean,
    palette: AppllamaPalette,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = value,
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.8).sp,
            color = if (highlight) (if (palette.isDark) palette.brandChampagne else Color(0xFFB4783C)) else palette.labelPrimary,
            maxLines = 1
        )
        Text(
            text = caption,
            fontSize = 10.sp,
            color = palette.labelTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
