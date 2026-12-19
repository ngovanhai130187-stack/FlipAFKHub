package com.flipafk.hub.ui.pixdesk

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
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
import com.flipafk.hub.model.AppFolder
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.service.AfkForegroundService
import com.flipafk.hub.service.AfkSessionState

/**
 * Màn hình Chính Pixdesk v11.0 — Gọn đẹp, tập trung kích hoạt Màn hình ngoài Flex Window & PC DeX ngay khi mở app:
 * 1. Thanh công tắc lớn màu Vàng Amber "Đang bật" kích hoạt toàn hệ thống Màn ngoài + DeX
 * 2. Thẻ Trạng thái Avatar gọn đẹp (Màn ngoài Flex / Màn rời DeX / Trạng thái quyền)
 * 3. Hàng 4 nút tròn lớn: Màn ngoài • PC DeX • Chuột DeX • Khoá trong
 * 4. 3 công tắc Màn hình ngoài chạy THẬT qua Trợ năng + nút chọn App màn ngoài
 * 5. Thanh treo máy AFK thu gọn & Lối tắt App ghim
 */
@Composable
fun PixdeskHomeWorkspaceScreen(
    displayProfile: DisplayProfile,
    toggleState: SystemToggleState,
    afkState: AfkSessionState,
    settings: PixdeskSettings,
    updateState: AppUpdateUiState = AppUpdateUiState(),
    totalInstalledApps: Int,
    pinnedApps: List<AppItem>,
    mouseCountdownSeconds: Int?,
    connectedTargetName: String,
    isCoverServiceActive: Boolean,
    onToggleMasterEnabled: (Boolean) -> Unit,
    onUpdateSettings: (PixdeskSettings) -> Unit,
    onToggleAdvancedCoverBar: (Boolean) -> Unit,
    onOpenCoverWorkspace: () -> Unit,
    onOpenCoverAppsPicker: () -> Unit,
    onOpenPermissionWizard: () -> Unit,
    onCycleUiStyle: () -> Unit = {},
    onCheckAutoUpdate: () -> Unit = {},
    onInstallAutoUpdate: (AppUpdateInfo) -> Unit = {},
    onStartAfk: () -> Unit,
    onTogglePauseAfk: () -> Unit,
    onStopAfk: () -> Unit,
    onToggleInnerLock: (Boolean) -> Unit,
    onLaunchDexDesktop: () -> Unit,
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
    val iconDp = (42f * (settings.iconScalePercent / 100f)).dp
    val coverAppCount = if (settings.coverAllowedPackages.isEmpty()) totalInstalledApps else settings.coverAllowedPackages.size

    if (settings.uiStyle.isAppllama) {
        AppllamaHomeWorkspaceContent(
            displayProfile = displayProfile,
            toggleState = toggleState,
            afkState = afkState,
            settings = settings,
            updateState = updateState,
            totalInstalledApps = totalInstalledApps,
            coverAppCount = coverAppCount,
            pinnedApps = pinnedApps,
            mouseCountdownSeconds = mouseCountdownSeconds,
            connectedTargetName = connectedTargetName,
            isCoverServiceActive = isCoverServiceActive,
            onToggleMasterEnabled = onToggleMasterEnabled,
            onUpdateSettings = onUpdateSettings,
            onToggleAdvancedCoverBar = onToggleAdvancedCoverBar,
            onOpenCoverWorkspace = onOpenCoverWorkspace,
            onOpenCoverAppsPicker = onOpenCoverAppsPicker,
            onOpenPermissionWizard = onOpenPermissionWizard,
            onCycleUiStyle = onCycleUiStyle,
            onCheckAutoUpdate = onCheckAutoUpdate,
            onInstallAutoUpdate = onInstallAutoUpdate,
            onStartAfk = onStartAfk,
            onTogglePauseAfk = onTogglePauseAfk,
            onStopAfk = onStopAfk,
            onToggleInnerLock = onToggleInnerLock,
            onLaunchDexDesktop = onLaunchDexDesktop,
            onConnectTvMirror = onConnectTvMirror,
            onOpenAirMouse = onOpenAirMouse,
            onCancelCountdown = onCancelCountdown,
            onLaunchApp = onLaunchApp,
            onOpenFolder = onOpenFolder,
            onOpenAppDrawer = onOpenAppDrawer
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
                        text = "Đã kết nối $connectedTargetName • Chuột DeX sau ${mouseCountdownSeconds}s",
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
                            Text("Tự tải và cập nhật đè, giữ nguyên mọi cài đặt", fontSize = 11.sp, color = Color(0xFF1E293B))
                        }
                        if (!updateState.downloading) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0xFF111827))
                                    .clickable { onInstallAutoUpdate(upd) }
                                    .padding(horizontal = 12.dp, vertical = 7.dp)
                            ) {
                                Text("Cập nhật", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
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

        // 1. Thanh công tắc tổng màu Vàng Amber — mở app là kích hoạt ngay Màn ngoài & DeX!
        item(key = "home_master_toggle") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(if (settings.pixdeskEnabled) PixdeskColors.ToggleOnAmber else cardBg)
                    .clickable { onToggleMasterEnabled(!settings.pixdeskEnabled) }
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (settings.pixdeskEnabled) "Đang bật · Màn ngoài & DeX" else "Đang tắt Pixdesk",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (settings.pixdeskEnabled) Color(0xFF111827) else textMain
                    )
                    Text(
                        text = if (settings.pixdeskEnabled) {
                            if (isCoverServiceActive) "Đã kích hoạt chạy nền khi gập máy & cắm màn rời"
                            else "Sẵn sàng chạy trên Flex Window & màn hình rời"
                        } else {
                            "Gạt bật để kích hoạt toàn bộ tính năng màn ngoài & DeX"
                        },
                        fontSize = 11.sp,
                        color = if (settings.pixdeskEnabled) Color(0xFF334155) else textSub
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
                    label = "PC DeX",
                    active = displayProfile.hasExternalDexDisplay,
                    btnBg = btnBg,
                    textMain = textMain,
                    onClick = onLaunchDexDesktop
                )
                HomeCircleButton(
                    icon = Icons.Outlined.Mouse,
                    label = "Chuột DeX",
                    active = false,
                    btnBg = btnBg,
                    textMain = textMain,
                    onClick = onOpenAirMouse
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
                    title = "Thay mặc định Good Lock khi gập",
                    subtitle = "Nhấn Home ở màn ngoài luôn quay về Pixdesk",
                    checked = settings.replaceSamsungCoverHome,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = { onUpdateSettings(settings.copy(replaceSamsungCoverHome = it)) }
                )
                HorizontalDivider(color = if (isDark) Color(0xFF263044) else Color(0xFFE5EAF2), thickness = 0.6.dp)
                CompactToggleRow(
                    title = "Tự xoay màn hình ngoài Flex",
                    subtitle = "Xoay linh hoạt 4 chiều theo cảm biến khi gập máy",
                    checked = settings.coverAutoRotateEnabled,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = { onUpdateSettings(settings.copy(coverAutoRotateEnabled = it, coverRotationDegrees = 0)) }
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
                            .background(btnBg)
                            .clickable(onClick = onOpenCoverAppsPicker)
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("App ngoài ($coverAppCount)", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = textMain, maxLines = 1)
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
                        Text("Chiếu TV DeX", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = textMain, maxLines = 1)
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
                            text = if (updateState.checking) "Đang kiểm..." else "Cập nhật",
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

        // 5. Thanh Treo máy AFK gọn 1 dòng + Lối tắt App ghim
        item(key = "home_afk_and_shortcuts") {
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = if (afkState.isRunning) "AFK • ${AfkForegroundService.formatDuration(afkState.elapsedSeconds)}" else "Lối tắt & Treo máy AFK",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = if (afkState.isRunning) FontFamily.Monospace else FontFamily.Default,
                            color = if (afkState.isRunning) Color(0xFF059669) else textMain
                        )
                        Text("Mở nhanh ứng dụng đã ghim", fontSize = 11.sp, color = textSub)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .then(
                                    if (afkState.isRunning) Modifier.background(PixdeskColors.ToggleOnAmber)
                                    else Modifier.background(PixdeskColors.ActiveGlowBrush)
                                )
                                .clickable { if (!afkState.isRunning) onStartAfk() else onTogglePauseAfk() }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = when {
                                    !afkState.isRunning -> "Bật AFK"
                                    afkState.isPaused -> "Tiếp"
                                    else -> "Tạm dừng"
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF111827)
                            )
                        }
                        if (afkState.isRunning) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFFEE2E2))
                                    .clickable(onClick = onStopAfk),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Outlined.Stop, "Dừng", Modifier.size(16.dp), tint = Color(0xFFDC2626))
                            }
                        }
                        Text(
                            text = "Tất cả ›",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF2563EB),
                            modifier = Modifier.clickable(onClick = onOpenAppDrawer).padding(start = 4.dp)
                        )
                    }
                }

                if (afkState.isRunning) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Sáng ${(afkState.dimLevel * 100).toInt()}%", fontSize = 11.sp, color = textSub)
                        Slider(
                            value = afkState.dimLevel,
                            onValueChange = { AfkForegroundService.updateUiFlags(dimLevel = it) },
                            valueRange = 0.01f..0.40f,
                            modifier = Modifier.weight(1f).height(24.dp).padding(start = 8.dp)
                        )
                    }
                }

                if (pinnedApps.isNotEmpty() || settings.folders.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(settings.folders, key = { "hf_${it.id}" }) { folder ->
                            Column(
                                modifier = Modifier
                                    .width(56.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { onOpenFolder(folder) }
                                    .padding(4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier.size(iconDp).clip(RoundedCornerShape(14.dp)).background(btnBg),
                                    contentAlignment = Alignment.Center
                                ) { Icon(Icons.Outlined.Folder, null, tint = textMain) }
                                Spacer(Modifier.height(4.dp))
                                Text(folder.name, fontSize = 10.sp, color = textMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }

                        items(pinnedApps, key = { "hp_${it.packageName}" }) { app ->
                            Column(
                                modifier = Modifier
                                    .width(56.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { onLaunchApp(app) }
                                    .padding(4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                                cachedImg?.let {
                                    Image(bitmap = it, contentDescription = app.label, modifier = Modifier.size(iconDp).clip(RoundedCornerShape(13.dp)))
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
    afkState: AfkSessionState,
    settings: PixdeskSettings,
    updateState: AppUpdateUiState,
    totalInstalledApps: Int,
    coverAppCount: Int,
    pinnedApps: List<AppItem>,
    mouseCountdownSeconds: Int?,
    connectedTargetName: String,
    isCoverServiceActive: Boolean,
    onToggleMasterEnabled: (Boolean) -> Unit,
    onUpdateSettings: (PixdeskSettings) -> Unit,
    onToggleAdvancedCoverBar: (Boolean) -> Unit,
    onOpenCoverWorkspace: () -> Unit,
    onOpenCoverAppsPicker: () -> Unit,
    onOpenPermissionWizard: () -> Unit,
    onCycleUiStyle: () -> Unit,
    onCheckAutoUpdate: () -> Unit,
    onInstallAutoUpdate: (AppUpdateInfo) -> Unit,
    onStartAfk: () -> Unit,
    onTogglePauseAfk: () -> Unit,
    onStopAfk: () -> Unit,
    onToggleInnerLock: (Boolean) -> Unit,
    onLaunchDexDesktop: () -> Unit,
    onConnectTvMirror: () -> Unit,
    onOpenAirMouse: () -> Unit,
    onCancelCountdown: () -> Unit,
    onLaunchApp: (AppItem) -> Unit,
    onOpenFolder: (AppFolder) -> Unit,
    onOpenAppDrawer: () -> Unit
) {
    val palette = AppllamaTheme.paletteFor(settings)
    val iconDp = (44f * (settings.iconScalePercent / 100f)).dp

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
                        text = "Đã cắm $connectedTargetName · Bàn di chuột sau ${mouseCountdownSeconds}s",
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
                            Text("Tải & cập nhật đè trực tiếp không mất cài đặt", fontSize = 11.sp, color = palette.footerMuted)
                        }
                        if (!updateState.downloading) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(palette.brandInk)
                                    .clickable { onInstallAutoUpdate(upd) }
                                    .padding(horizontal = 13.dp, vertical = 7.dp)
                            ) {
                                Text("Cập nhật", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = palette.brandChampagne)
                            }
                        }
                    }
                    if (updateState.downloading) {
                        LinearProgressIndicator(progress = { updateState.downloadProgress }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        // 1. EDITORIAL HERO SECTION (Lấy cảm hứng trực tiếp từ "Discover the designs that win." trên appllama.io!)
        item(key = "al_hero") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                            .padding(horizontal = 11.dp, vertical = 5.dp),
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
                            text = if (settings.pixdeskEnabled) "Pixdesk đang hoạt động" else "Pixdesk đang tạm tắt",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.labelSecondary
                        )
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

                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(color = palette.labelPrimary)) {
                            append("Làm chủ mọi màn hình\ntrên ")
                        }
                        withStyle(SpanStyle(color = if (palette.isDark) palette.brandChampagne else Color(0xFFB4783C))) {
                            append("Z Flip 5.")
                        }
                    },
                    fontSize = 27.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.8).sp,
                    lineHeight = 32.sp
                )

                Text(
                    text = if (displayProfile.hasExternalDexDisplay) {
                        "Đang liên kết ${displayProfile.externalDisplayName} · Sẵn sàng xuất PC DeX & Flex Window."
                    } else if (isCoverServiceActive) {
                        "Chế độ gập máy tự động đã bật · $coverAppCount ứng dụng sẵn sàng ngoài màn hình."
                    } else {
                        "Mở màn ngoài Flex Window, bật nhanh tiện ích và chiếu Samsung DeX 1 chạm."
                    },
                    fontSize = 13.sp,
                    color = palette.labelSecondary,
                    lineHeight = 18.sp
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
                        text = if (displayProfile.hasExternalDexDisplay) "Xuất PC DeX" else "Chiếu TV DeX",
                        palette = palette,
                        icon = Icons.Outlined.DesktopWindows,
                        modifier = Modifier.weight(1f),
                        onClick = if (displayProfile.hasExternalDexDisplay) onLaunchDexDesktop else onConnectTvMirror
                    )
                }

                // Hàng chip nhanh phụ dạng kính mờ
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppllamaMiniActionChip(
                        icon = Icons.Outlined.Mouse,
                        label = "Chuột DeX",
                        active = displayProfile.hasExternalDexDisplay,
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenAirMouse
                    )
                    AppllamaMiniActionChip(
                        icon = Icons.Outlined.DoNotTouch,
                        label = if (settings.innerTouchLocked) "Mở khoá trong" else "Khoá trong",
                        active = settings.innerTouchLocked,
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        onClick = { onToggleInnerLock(!settings.innerTouchLocked) }
                    )
                    AppllamaMiniActionChip(
                        icon = Icons.Outlined.Apps,
                        label = "App ($coverAppCount)",
                        active = false,
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenCoverAppsPicker
                    )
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
                        caption = "Pin · ${toggleState.batteryTempC.toInt()}°C",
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
                        value = if (afkState.isRunning) AfkForegroundService.formatDuration(afkState.elapsedSeconds) else "Sẵn",
                        caption = if (afkState.isRunning) "Đang treo AFK" else "Chế độ AFK",
                        highlight = afkState.isRunning,
                        palette = palette,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = palette.hairline, thickness = 1.dp)
                Spacer(Modifier.height(6.dp))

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
                    title = "Tự xoay màn hình ngoài Flex",
                    subtitle = "Xoay 4 chiều linh hoạt theo cảm biến",
                    checked = settings.coverAutoRotateEnabled,
                    textMain = palette.labelPrimary,
                    textSub = palette.labelTertiary,
                    onCheckedChange = { onUpdateSettings(settings.copy(coverAutoRotateEnabled = it, coverRotationDegrees = 0)) }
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

        // 3. THẺ LỐI TẮT ỨNG DỤNG GHIM (SQUIRCLE GLASS TILES) & TREO MÁY AFK
        item(key = "al_shortcuts_afk") {
            AppllamaLensCard(palette = palette) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = if (afkState.isRunning) "AFK · ${AfkForegroundService.formatDuration(afkState.elapsedSeconds)}" else "Lối tắt & Treo máy AFK",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.labelPrimary
                        )
                        Text("Mở nhanh ứng dụng yêu thích", fontSize = 11.sp, color = palette.labelTertiary)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (afkState.isRunning) palette.success else palette.accent)
                                .clickable { if (!afkState.isRunning) onStartAfk() else onTogglePauseAfk() }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = when {
                                    !afkState.isRunning -> "Bật AFK"
                                    afkState.isPaused -> "Tiếp"
                                    else -> "Tạm dừng"
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (afkState.isRunning) Color.White else palette.accentInk
                            )
                        }
                        if (afkState.isRunning) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(palette.critical.copy(alpha = 0.2f))
                                    .clickable(onClick = onStopAfk),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Outlined.Stop, "Dừng", Modifier.size(15.dp), tint = palette.critical)
                            }
                        }
                        Text(
                            text = "Tất cả ›",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (palette.isDark) palette.brandChampagne else palette.labelPrimary,
                            modifier = Modifier.clickable(onClick = onOpenAppDrawer).padding(start = 2.dp)
                        )
                    }
                }

                if (afkState.isRunning) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Sáng ${(afkState.dimLevel * 100).toInt()}%", fontSize = 11.sp, color = palette.labelSecondary)
                        Slider(
                            value = afkState.dimLevel,
                            onValueChange = { AfkForegroundService.updateUiFlags(dimLevel = it) },
                            valueRange = 0.01f..0.40f,
                            modifier = Modifier.weight(1f).height(24.dp).padding(start = 8.dp)
                        )
                    }
                }

                if (pinnedApps.isNotEmpty() || settings.folders.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(settings.folders, key = { "al_fld_${it.id}" }) { folder ->
                            Column(
                                modifier = Modifier
                                    .width(60.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { onOpenFolder(folder) }
                                    .padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(iconDp)
                                        .clip(RoundedCornerShape(percent = 24))
                                        .background(palette.surfaceRaised)
                                        .border(1.dp, palette.hairlineStrong, RoundedCornerShape(percent = 24)),
                                    contentAlignment = Alignment.Center
                                ) { Icon(Icons.Outlined.Folder, null, tint = palette.brandChampagne) }
                                Spacer(Modifier.height(5.dp))
                                Text(folder.name, fontSize = 10.sp, color = palette.labelSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }

                        items(pinnedApps, key = { "al_pin_${it.packageName}" }) { app ->
                            Column(
                                modifier = Modifier
                                    .width(60.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { onLaunchApp(app) }
                                    .padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(iconDp + 4.dp)
                                        .clip(RoundedCornerShape(percent = 25))
                                        .background(palette.surface)
                                        .border(1.dp, palette.hairlineStrong, RoundedCornerShape(percent = 25))
                                        .padding(2.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                                    cachedImg?.let {
                                        Image(
                                            bitmap = it,
                                            contentDescription = app.label,
                                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(percent = 23))
                                        )
                                    }
                                }
                                Spacer(Modifier.height(5.dp))
                                Text(app.label, fontSize = 10.sp, color = palette.labelSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }

        // 4. CHÂN TRANG CHAMPAGNE ẤM ÁP ĐẶC TRƯNG APPLLAMA.IO
        item(key = "al_footer") {
            AppllamaWarmFooterBanner(
                currentStyle = settings.uiStyle,
                palette = palette,
                versionLabel = BuildConfig.VERSION_NAME.substringBefore('-'),
                onCycleStyle = onCycleUiStyle,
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
