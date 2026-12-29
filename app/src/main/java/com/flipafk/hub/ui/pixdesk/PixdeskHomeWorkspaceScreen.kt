package com.flipafk.hub.ui.pixdesk

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.R
import com.flipafk.hub.data.AppUpdateInfo
import com.flipafk.hub.data.AppUpdateUiState
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.dexb.DexbEngineManager
import com.flipafk.hub.log.AppJournal
import com.flipafk.hub.log.PixdeskLogActivity
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.remote.RemoteControlActivity

private const val DAY_MS = 24 * 60 * 60_000L

/**
 * Trang chủ Pixdesk: trạng thái, các tính năng chính và nút nhanh, vừa trong một màn hình. Cài đặt nằm ở trang riêng.
 * Mỗi chức năng chỉ xuất hiện một lần. Mọi kiểu giao diện dùng chung bố cục này, chỉ khác bảng màu.
 */
@Composable
fun PixdeskHomeWorkspaceScreen(
    displayProfile: DisplayProfile,
    toggleState: SystemToggleState,
    settings: PixdeskSettings,
    updateState: AppUpdateUiState,
    totalInstalledApps: Int,
    mouseCountdownSeconds: Int?,
    connectedTargetName: String,
    onToggleMasterEnabled: (Boolean) -> Unit,
    onOpenCoverWorkspace: () -> Unit,
    onOpenHiddenApps: () -> Unit,
    onOpenWallpaper: () -> Unit,
    onOpenPermissionWizard: () -> Unit,
    onInstallAutoUpdate: (AppUpdateInfo) -> Unit,
    onToggleInnerLock: (Boolean) -> Unit,
    onOpenDexbOneUi: () -> Unit,
    onOpenDrivingMode: () -> Unit,
    onOpenLilyAi: () -> Unit,
    onOpenSettings: () -> Unit,
    onCancelCountdown: () -> Unit,
    pinnedApps: List<AppItem>,
    onLaunchApp: (AppItem) -> Unit,
    onDoubleTapClock: () -> Unit
) {
    val context = LocalContext.current
    val palette = AppllamaTheme.paletteFor(settings)
    val coverAppCount = if (settings.coverAllowedPackages.isEmpty()) totalInstalledApps else settings.coverAllowedPackages.size
    val dexEngine = remember(context) { DexbEngineManager.get(context) }
    val dexUi by dexEngine.uiState.collectAsState()
    val events by remember(context) { AppJournal.events(context.applicationContext) }.collectAsState(emptyList())
    val logStatus = remember(events) {
        val errors = AppJournal.errorsSince(events, System.currentTimeMillis() - DAY_MS)
        if (errors > 0) "$errors lỗi trong 24 giờ" else "Không có lỗi"
    }
    val canToggleDex = dexUi.isConnected && dexUi.selectedDisplayId > 0
    val toggleDex = {
        val showResult: (String) -> Unit = { msg ->
            if (msg.isNotBlank()) Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
        if (dexUi.isRunningOnSelected) dexEngine.toggleDesktop(dexUi.selectedDisplayId, showResult) else dexEngine.openDesktop(showResult)
    }

    if (palette.isMinimal) {
        val update = updateState.availableUpdate
        val notice = when {
            mouseCountdownSeconds != null ->
                PixHomeNotice("Mở điều khiển DeX sau ${mouseCountdownSeconds}s", "Huỷ", onCancelCountdown)
            !settings.pixdeskEnabled -> PixHomeNotice("Pixdesk đang tắt", "Bật") { onToggleMasterEnabled(true) }
            canToggleDex && dexUi.isRunningOnSelected -> PixHomeNotice("DeX đang chạy trên màn rời", "Tắt", toggleDex)
            canToggleDex -> PixHomeNotice("Đã cắm $connectedTargetName", "Mở DeX", toggleDex)
            !toggleState.accessibilityReady || !toggleState.canDrawOverlays ->
                PixHomeNotice("Còn thiếu quyền", "Cấp quyền", onOpenPermissionWizard)
            updateState.downloading -> PixHomeNotice("Đang tải bản mới", "${(updateState.downloadProgress * 100).toInt()}%") {}
            update != null -> PixHomeNotice(
                "Có bản mới ${update.tagName.substringBefore(" ")}",
                if (updateState.downloadedReadyToInstall) "Cài đặt" else "Cập nhật"
            ) { onInstallAutoUpdate(update) }
            else -> null
        }
        PixMinimalHome(
            palette = palette,
            features = listOf(
                PixHomeFeature(Icons.Outlined.Smartphone, "Màn ngoài", "$coverAppCount ứng dụng", onOpenCoverWorkspace),
                PixHomeFeature(
                    Icons.Outlined.DesktopWindows,
                    "DeX và TV",
                    when {
                        dexUi.isRunningOnSelected -> "Đang chạy"
                        displayProfile.hasExternalDexDisplay -> "Đã cắm"
                        else -> "Chưa cắm"
                    },
                    onOpenDexbOneUi
                ),
                PixHomeFeature(Icons.Outlined.DirectionsCar, "Lái xe", "", onOpenDrivingMode),
                PixHomeFeature(Icons.Outlined.AutoAwesome, "Lily AI", "", onOpenLilyAi),
                PixHomeFeature(Icons.Outlined.SettingsRemote, "Điều khiển", "TV, máy lạnh") { RemoteControlActivity.open(context) },
                PixHomeFeature(Icons.AutoMirrored.Outlined.ReceiptLong, "Nhật ký", logStatus) { PixdeskLogActivity.open(context) }
            ),
            notice = notice,
            pinnedApps = pinnedApps,
            onDoubleTapClock = onDoubleTapClock,
            onLaunchApp = onLaunchApp
        )
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 22.dp)
    ) {
        if (mouseCountdownSeconds != null) {
            item(key = "countdown") {
                PixCard(palette) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 44.dp)) {
                        Text(
                            text = "Đã cắm $connectedTargetName. Mở điều khiển DeX sau ${mouseCountdownSeconds}s",
                            fontSize = 13.sp,
                            color = palette.labelPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "Huỷ",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.accent,
                            modifier = Modifier.clickable(onClick = onCancelCountdown).padding(10.dp)
                        )
                    }
                }
            }
        }

        updateState.availableUpdate?.let { upd ->
            item(key = "update") {
                PixCard(palette, contentPadding = PaddingValues(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Outlined.SystemUpdate, null, Modifier.size(22.dp), tint = palette.accent)
                        Text(
                            text = if (updateState.downloading) {
                                "Đang tải ${(updateState.downloadProgress * 100).toInt()}%"
                            } else {
                                "Có bản mới ${upd.tagName}"
                            },
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.labelPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (!updateState.downloading) {
                            Text(
                                text = if (updateState.downloadedReadyToInstall) "Cài đặt" else "Cập nhật",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.accentInk,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(palette.accent)
                                    .clickable { onInstallAutoUpdate(upd) }
                                    .padding(horizontal = 16.dp, vertical = 9.dp)
                            )
                        }
                    }
                    if (updateState.downloading) {
                        LinearProgressIndicator(
                            progress = { updateState.downloadProgress },
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                        )
                    }
                }
            }
        }

        item(key = "status") {
            PixCard(palette, contentPadding = PaddingValues(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Image(
                        painter = painterResource(id = R.drawable.app_avatar),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(15.dp))
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Pixdesk", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = palette.labelPrimary)
                        Text(
                            text = if (settings.pixdeskEnabled) "Đang bật" else "Đang tắt, không chạy ngầm",
                            fontSize = 13.sp,
                            color = if (settings.pixdeskEnabled) palette.success else palette.labelTertiary
                        )
                    }
                    Switch(checked = settings.pixdeskEnabled, onCheckedChange = onToggleMasterEnabled)
                }
                if (!toggleState.accessibilityReady || !toggleState.canDrawOverlays) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(palette.warning.copy(alpha = 0.18f))
                            .clickable(onClick = onOpenPermissionWizard)
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Outlined.WarningAmber, null, Modifier.size(19.dp), tint = palette.labelPrimary)
                        Text(
                            text = "Còn thiếu quyền để chạy đủ tính năng",
                            fontSize = 13.sp,
                            color = palette.labelPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Text("Cấp quyền", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.accent)
                    }
                }
            }
        }

        item(key = "features") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PixFeatureTile(
                        icon = Icons.Outlined.Smartphone,
                        title = "Màn ngoài",
                        slot = 0,
                        subtitle = "$coverAppCount ứng dụng",
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenCoverWorkspace
                    )
                    PixFeatureTile(
                        icon = Icons.Outlined.DesktopWindows,
                        title = "DeX và TV",
                        slot = 1,
                        subtitle = when {
                            dexUi.isRunningOnSelected -> "Đang chạy"
                            displayProfile.hasExternalDexDisplay -> "Đã cắm $connectedTargetName"
                            else -> "Chưa cắm màn hình"
                        },
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenDexbOneUi
                    )
                }
                if (canToggleDex) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (dexUi.isRunningOnSelected) palette.lensCard else palette.accent)
                            .clickable(onClick = toggleDex)
                            .padding(vertical = 14.dp),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = if (dexUi.isRunningOnSelected) "Tắt DeX trên màn rời" else "Mở DeX trên màn rời",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (dexUi.isRunningOnSelected) palette.critical else palette.accentInk
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PixFeatureTile(
                        icon = Icons.Outlined.DirectionsCar,
                        title = "Lái xe",
                        slot = 2,
                        subtitle = "Bản đồ và biển báo",
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenDrivingMode
                    )
                    PixFeatureTile(
                        icon = Icons.Outlined.AutoAwesome,
                        title = "Lily AI",
                        slot = 3,
                        subtitle = "Trò chuyện, gọi thoại",
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenLilyAi
                    )
                }
                PixFeatureTile(
                    icon = Icons.Outlined.SettingsRemote,
                    title = "Điều khiển TV, máy lạnh",
                    slot = 1,
                    subtitle = "Samsung, LG, Android TV, Broadlink",
                    palette = palette,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { RemoteControlActivity.open(context) }
                )
                PixFeatureTile(
                    icon = Icons.AutoMirrored.Outlined.ReceiptLong,
                    title = "Nhật ký hoạt động",
                    slot = 0,
                    subtitle = logStatus,
                    palette = palette,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { PixdeskLogActivity.open(context) }
                )
            }
        }

        item(key = "quick") {
            PixCard(palette, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    PixRoundAction(Icons.Outlined.Image, "Hình nền", false, palette, Modifier.weight(1f), onOpenWallpaper)
                    PixRoundAction(
                        icon = Icons.Outlined.DoNotTouch,
                        label = "Khoá trong",
                        active = settings.innerTouchLocked,
                        palette = palette,
                        modifier = Modifier.weight(1f)
                    ) { onToggleInnerLock(!settings.innerTouchLocked) }
                    PixRoundAction(
                        icon = Icons.Outlined.VisibilityOff,
                        label = if (settings.hiddenPackages.isEmpty()) "Ẩn app" else "Ẩn app (${settings.hiddenPackages.size})",
                        active = false,
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenHiddenApps
                    )
                    PixRoundAction(Icons.Outlined.Settings, "Cài đặt", false, palette, Modifier.weight(1f), onOpenSettings)
                }
            }
        }
    }
}
