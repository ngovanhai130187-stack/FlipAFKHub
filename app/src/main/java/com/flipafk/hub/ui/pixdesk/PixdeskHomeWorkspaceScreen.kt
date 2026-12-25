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
import com.flipafk.hub.BuildConfig
import com.flipafk.hub.R
import com.flipafk.hub.data.AppUpdateInfo
import com.flipafk.hub.data.AppUpdateUiState
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.dexb.DexbEngineManager
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.PixdeskSettings

/**
 * Trang chủ Pixdesk: trạng thái, các tính năng chính, nút nhanh, rồi cài đặt màn ngoài.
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
    onShutdownPixdeskCompletely: () -> Unit,
    onUpdateSettings: (PixdeskSettings) -> Unit,
    onSetAutoRotate: (Boolean) -> Unit,
    onToggleAdvancedCoverBar: (Boolean) -> Unit,
    onOpenCoverWorkspace: () -> Unit,
    onOpenHiddenApps: () -> Unit,
    onOpenWallpaper: () -> Unit,
    onOpenPermissionWizard: () -> Unit,
    onCycleUiStyle: () -> Unit,
    onCheckAutoUpdate: () -> Unit,
    onInstallAutoUpdate: (AppUpdateInfo) -> Unit,
    onToggleInnerLock: (Boolean) -> Unit,
    onOpenDexbOneUi: () -> Unit,
    onOpenDrivingMode: () -> Unit,
    onOpenLilyAi: () -> Unit,
    onDisableAccessibilityCompat: () -> Unit,
    onRepairCoverGeometry: () -> Unit,
    onCancelCountdown: () -> Unit
) {
    val context = LocalContext.current
    val palette = AppllamaTheme.paletteFor(settings)
    val coverAppCount = if (settings.coverAllowedPackages.isEmpty()) totalInstalledApps else settings.coverAllowedPackages.size
    val dexEngine = remember(context) { DexbEngineManager.get(context) }
    val dexUi by dexEngine.uiState.collectAsState()
    val canToggleDex = dexUi.isConnected && dexUi.selectedDisplayId > 0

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
                        subtitle = "$coverAppCount ứng dụng",
                        palette = palette,
                        primary = true,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenCoverWorkspace
                    )
                    PixFeatureTile(
                        icon = Icons.Outlined.DesktopWindows,
                        title = "DeX và TV",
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
                            .clickable {
                                val showResult: (String) -> Unit = { msg ->
                                    if (msg.isNotBlank()) Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                                if (dexUi.isRunningOnSelected) {
                                    dexEngine.toggleDesktop(dexUi.selectedDisplayId, showResult)
                                } else {
                                    dexEngine.openDesktop(showResult)
                                }
                            }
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
                        subtitle = "Bản đồ và biển báo",
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenDrivingMode
                    )
                    PixFeatureTile(
                        icon = Icons.Outlined.AutoAwesome,
                        title = "Lily AI",
                        subtitle = "Trò chuyện, gọi thoại",
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenLilyAi
                    )
                }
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
                    PixRoundAction(Icons.Outlined.AspectRatio, "Khung gốc", false, palette, Modifier.weight(1f), onRepairCoverGeometry)
                }
            }
        }

        item(key = "cover_title") { PixSectionTitle("Màn hình ngoài", palette) }
        item(key = "cover_settings") {
            PixCard(palette) {
                PixSwitchRow(
                    title = "Dùng Pixdesk khi gập máy",
                    subtitle = "Nút Home ở màn ngoài về Pixdesk thay cho Good Lock",
                    checked = settings.replaceSamsungCoverHome,
                    palette = palette
                ) { onUpdateSettings(settings.copy(replaceSamsungCoverHome = it)) }
                PixDivider(palette)
                PixSwitchRow(
                    title = "An toàn cho app ngân hàng",
                    subtitle = "Tự ẩn lớp phủ khi mở ngân hàng hoặc game",
                    checked = settings.bankingSafeModeEnabled,
                    palette = palette
                ) { onUpdateSettings(settings.copy(bankingSafeModeEnabled = it)) }
                PixDivider(palette)
                PixSwitchRow(
                    title = "Tự xoay màn hình",
                    subtitle = "Chung với nút Tự xoay của máy",
                    checked = settings.coverAutoRotateEnabled,
                    palette = palette
                ) { onSetAutoRotate(it) }
                PixDivider(palette)
                PixSwitchRow(
                    title = "Thanh mở app ở mép trái",
                    subtitle = null,
                    checked = settings.advancedCoverLauncher,
                    palette = palette,
                    onCheckedChange = onToggleAdvancedCoverBar
                )
                PixDivider(palette)
                PixSwitchRow(
                    title = "Chạm hai lần để tắt màn hình",
                    subtitle = "Chạm vào đồng hồ ở góc trên bên trái",
                    checked = settings.doubleTapToSleepEnabled,
                    palette = palette
                ) { onUpdateSettings(settings.copy(doubleTapToSleepEnabled = it)) }
            }
        }

        item(key = "system_title") { PixSectionTitle("Ứng dụng", palette) }
        item(key = "system") {
            PixCard(palette) {
                PixNavRow(Icons.Outlined.Palette, "Kiểu giao diện", settings.uiStyle.label, palette, onClick = onCycleUiStyle)
                PixDivider(palette)
                PixNavRow(
                    icon = Icons.Outlined.SystemUpdate,
                    title = "Kiểm tra cập nhật",
                    value = if (updateState.checking) "Đang tìm…" else BuildConfig.VERSION_NAME.substringBefore('-'),
                    palette = palette,
                    onClick = onCheckAutoUpdate
                )
                updateState.statusMessage?.takeIf { updateState.availableUpdate == null }?.let { msg ->
                    Text(msg, fontSize = 12.sp, color = palette.labelTertiary, modifier = Modifier.padding(start = 32.dp, bottom = 10.dp))
                }
                if (toggleState.accessibilityReady) {
                    PixDivider(palette)
                    PixNavRow(Icons.Outlined.VerifiedUser, "Tạm tắt Trợ năng", null, palette, onClick = onDisableAccessibilityCompat)
                }
                if (settings.pixdeskEnabled) {
                    PixDivider(palette)
                    PixNavRow(Icons.Outlined.PowerSettingsNew, "Tắt hẳn Pixdesk", null, palette, danger = true, onClick = onShutdownPixdeskCompletely)
                }
            }
        }
    }
}
