package com.flipafk.hub.ui

import android.media.AudioManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.model.QuickTileId
import com.flipafk.hub.service.FlipControlAccessibilityService

private data class TileSpec(
    val id: QuickTileId,
    val icon: ImageVector,
    val label: String,
    val active: Boolean,
    val onClick: () -> Unit,
    val onLongClick: () -> Unit = onClick
)

/**
 * Bảng Tác vụ nhanh One UI 9 v4.0:
 * - Chạm 1 lần: BẬT / TẮT TRỰC TIẾP ngay tại chỗ (không nhảy qua Cài đặt!)
 * - Nhấn giữ: Mở tùy chọn chi tiết của mục đó (chuẩn One UI 9)
 * - Có thanh kéo Độ sáng hệ thống thực + Tự động sáng (A) + Âm lượng + Thanh điều hướng 6 nút
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OneUi9QuickTogglesPanel(
    quickActions: QuickActionsController,
    toggleState: SystemToggleState,
    enabledTiles: Set<String>,
    onRefreshState: () -> Unit,
    onFallbackWindowBrightness: (Float) -> Unit,
    onCustomizeTiles: (() -> Unit)? = null,
    compact: Boolean = false
) {
    val soundIcon = when (toggleState.ringerMode) {
        AudioManager.RINGER_MODE_VIBRATE -> Icons.Default.Vibration
        AudioManager.RINGER_MODE_SILENT -> Icons.Default.NotificationsOff
        else -> Icons.Default.NotificationsActive
    }
    val soundLabel = when (toggleState.ringerMode) {
        AudioManager.RINGER_MODE_VIBRATE -> "Rung"
        AudioManager.RINGER_MODE_SILENT -> "Im lặng"
        else -> "Chuông"
    }

    val allGridTiles = listOf(
        TileSpec(
            id = QuickTileId.MOBILE_DATA,
            icon = Icons.Default.SwapVert,
            label = "Dữ liệu",
            active = toggleState.mobileDataConnected,
            onClick = { quickActions.toggleMobileDataDirect(onRefreshState) },
            onLongClick = { quickActions.openMobileDataDetail() }
        ),
        TileSpec(
            id = QuickTileId.HOTSPOT,
            icon = Icons.Default.WifiTethering,
            label = "Điểm phát",
            active = false,
            onClick = { quickActions.toggleHotspotDirect(onRefreshState) },
            onLongClick = { quickActions.openHotspotDetail() }
        ),
        TileSpec(
            id = QuickTileId.FLASHLIGHT,
            icon = if (toggleState.flashlightOn) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff,
            label = if (toggleState.flashlightOn && toggleState.maxTorchStrength > 1) "Đèn M${toggleState.torchStrength}" else "Đèn pin",
            active = toggleState.flashlightOn,
            onClick = { quickActions.toggleFlashlight(); onRefreshState() }
        ),
        TileSpec(
            id = QuickTileId.SOUND_MODE,
            icon = soundIcon,
            label = soundLabel,
            active = toggleState.ringerMode == AudioManager.RINGER_MODE_NORMAL,
            onClick = { quickActions.cycleSoundMode(); onRefreshState() },
            onLongClick = { quickActions.openDndPolicySettings() }
        ),
        TileSpec(
            id = QuickTileId.AUTO_ROTATE,
            icon = Icons.Default.ScreenRotation,
            label = "Tự xoay",
            active = toggleState.autoRotateEnabled,
            onClick = { quickActions.toggleAutoRotate(); onRefreshState() }
        ),
        TileSpec(
            id = QuickTileId.LOCATION,
            icon = Icons.Default.LocationOn,
            label = "Vị trí",
            active = toggleState.locationEnabled,
            onClick = { quickActions.toggleLocationDirect(onRefreshState) },
            onLongClick = { quickActions.openLocationDetail() }
        ),
        TileSpec(
            id = QuickTileId.POWER_SAVING,
            icon = Icons.Default.BatterySaver,
            label = "Pin eco",
            active = toggleState.powerSaveEnabled,
            onClick = { quickActions.togglePowerSavingDirect(onRefreshState) },
            onLongClick = { quickActions.openBatterySaverDetail() }
        ),
        TileSpec(
            id = QuickTileId.DND,
            icon = Icons.Default.DoNotDisturbOn,
            label = "K.làm phiền",
            active = toggleState.dndEnabled,
            onClick = { quickActions.toggleDnd(); onRefreshState() },
            onLongClick = { quickActions.openDndPolicySettings() }
        ),
        TileSpec(
            id = QuickTileId.NFC,
            icon = Icons.Default.Nfc,
            label = "NFC",
            active = toggleState.nfcEnabled,
            onClick = { quickActions.toggleNfcDirect(onRefreshState) },
            onLongClick = { quickActions.openNfcDetail() }
        ),
        TileSpec(
            id = QuickTileId.AIRPLANE,
            icon = Icons.Default.AirplanemodeActive,
            label = "Máy bay",
            active = toggleState.airplaneModeOn,
            onClick = { quickActions.toggleAirplaneDirect(onRefreshState) },
            onLongClick = { quickActions.openAirplaneDetail() }
        ),
        TileSpec(
            id = QuickTileId.SCREENSHOT,
            icon = Icons.Default.Screenshot,
            label = "Chụp MH",
            active = false,
            onClick = { FlipControlAccessibilityService.performTakeScreenshot() }
        ),
        TileSpec(
            id = QuickTileId.CAMERA_FLEX,
            icon = Icons.Default.CameraAlt,
            label = "Camera",
            active = false,
            onClick = { quickActions.openCameraFlex() }
        ),
        TileSpec(
            id = QuickTileId.SMART_VIEW,
            icon = Icons.Default.Cast,
            label = "Smart View",
            active = false,
            onClick = { quickActions.openTvMirrorOrSmartView() }
        ),
        TileSpec(
            id = QuickTileId.GOOD_LOCK,
            icon = Icons.Default.Extension,
            label = "MultiStar",
            active = false,
            onClick = { quickActions.openGoodLockOrLabs() }
        ),
        TileSpec(
            id = QuickTileId.DISPLAY_SETTINGS,
            icon = Icons.Default.BrightnessAuto,
            label = if (toggleState.autoBrightnessEnabled) "Sáng Tự động" else "Sáng Tay",
            active = toggleState.autoBrightnessEnabled,
            onClick = { quickActions.toggleAutoBrightness(); onRefreshState() },
            onLongClick = { quickActions.openDisplaySettings() }
        ),
        TileSpec(
            id = QuickTileId.POWER_MENU,
            icon = Icons.Default.PowerSettingsNew,
            label = "Nguồn",
            active = false,
            onClick = { FlipControlAccessibilityService.performPowerDialog() }
        )
    ).filter { it.id.id in enabledTiles }

    val columns = if (compact) 4 else 5

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(if (compact) 8.dp else 11.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            // Nhắc nhẹ 1 chạm nếu chưa bật Trợ năng để bật/tắt trực tiếp không nhảy sang Cài đặt
            if (!toggleState.accessibilityReady) {
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { quickActions.openAccessibilitySettings() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.Bolt, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        Text(
                            "Bật Trợ năng 'FlipAFK Quick Control' (1 lần) để bật/tắt trực tiếp Wi-Fi, 4G, Bluetooth & Chuột bay",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            lineHeight = 13.sp
                        )
                    }
                }
            }

            if (onCustomizeTiles != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "One UI 9 • Chạm: Bật/Tắt • Giữ: Chi tiết",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        "Tùy chỉnh ›",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onCustomizeTiles)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            // Hàng 1: 2 viên thuốc lớn Wi-Fi & Bluetooth (bật/tắt trực tiếp 1 chạm, giữ để chọn mạng/thiết bị)
            if (QuickTileId.WIFI.id in enabledTiles || QuickTileId.BLUETOOTH.id in enabledTiles) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (QuickTileId.WIFI.id in enabledTiles) {
                        OneUiPillToggle(
                            icon = Icons.Default.Wifi,
                            title = if (toggleState.wifiConnected) "Wi-Fi • Bật" else "Wi-Fi • Tắt",
                            active = toggleState.wifiConnected,
                            modifier = Modifier.weight(1f),
                            onClick = { quickActions.toggleWifiDirect(onRefreshState) },
                            onLongClick = { quickActions.openWifiDetail() }
                        )
                    }
                    if (QuickTileId.BLUETOOTH.id in enabledTiles) {
                        OneUiPillToggle(
                            icon = Icons.Default.Bluetooth,
                            title = if (toggleState.bluetoothEnabled) "BT • Bật" else "BT • Tắt",
                            active = toggleState.bluetoothEnabled,
                            modifier = Modifier.weight(1f),
                            onClick = { quickActions.toggleBluetoothDirect(onRefreshState) },
                            onLongClick = { quickActions.openBluetoothDetail() }
                        )
                    }
                }
            }

            // Thanh chỉnh mức sáng Đèn pin (API 33+ Z Flip 5 hỗ trợ 5 mức)
            if (toggleState.flashlightOn && toggleState.maxTorchStrength > 1) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.FlashlightOn, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Đèn ${toggleState.torchStrength}/${toggleState.maxTorchStrength}", fontSize = 10.sp)
                        Slider(
                            value = toggleState.torchStrength.toFloat(),
                            onValueChange = {
                                quickActions.setFlashlightStrength(it.toInt())
                                onRefreshState()
                            },
                            valueRange = 1f..toggleState.maxTorchStrength.toFloat(),
                            steps = (toggleState.maxTorchStrength - 2).coerceAtLeast(0),
                            modifier = Modifier.weight(1f).height(26.dp).padding(start = 6.dp)
                        )
                    }
                }
            }

            // Lưới tác vụ tròn One UI 9
            val rows = allGridTiles.chunked(columns)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                rows.forEach { rowTiles ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        rowTiles.forEach { spec ->
                            OneUiCircleToggle(
                                icon = spec.icon,
                                label = spec.label,
                                active = spec.active,
                                onClick = spec.onClick,
                                onLongClick = spec.onLongClick,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(columns - rowTiles.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            // Thanh kéo Độ sáng hệ thống trực tiếp + Thanh kéo Âm lượng Media kiểu One UI 9
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(15.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                        .padding(horizontal = 10.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.BrightnessHigh, null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Slider(
                        value = toggleState.systemBrightnessFraction,
                        onValueChange = { frac ->
                            quickActions.setSystemBrightnessFraction(frac, onFallbackWindowBrightness)
                            onRefreshState()
                        },
                        valueRange = 0.02f..1f,
                        modifier = Modifier.weight(1f).height(28.dp).padding(horizontal = 6.dp)
                    )
                    Text("${(toggleState.systemBrightnessFraction * 100).toInt()}%", fontSize = 10.sp)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(15.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                        .padding(horizontal = 10.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Slider(
                        value = toggleState.mediaVolumeFraction,
                        onValueChange = {
                            quickActions.setMediaVolumeFraction(it)
                            onRefreshState()
                        },
                        modifier = Modifier.weight(1f).height(28.dp).padding(horizontal = 6.dp)
                    )
                    Text("${(toggleState.mediaVolumeFraction * 100).toInt()}%", fontSize = 10.sp)
                }
            }

            // Thanh điều hướng đầy đủ (Back / Home / Recents / Thông báo / Quick Panel / Khóa)
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { FlipControlAccessibilityService.performBack() }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Quay lại", Modifier.size(17.dp))
                    }
                    IconButton(onClick = { FlipControlAccessibilityService.performHome() }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Home, "Trang chủ", Modifier.size(17.dp))
                    }
                    IconButton(onClick = { FlipControlAccessibilityService.performRecents() }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.ViewCarousel, "Đa nhiệm", Modifier.size(17.dp))
                    }
                    IconButton(onClick = { FlipControlAccessibilityService.performNotifications() }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Notifications, "Thông báo", Modifier.size(16.dp))
                    }
                    IconButton(onClick = { FlipControlAccessibilityService.performQuickSettings() }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Tune, "Bảng nhanh", Modifier.size(16.dp))
                    }
                    IconButton(onClick = { FlipControlAccessibilityService.performLockScreen() }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Lock, "Khóa", Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OneUiPillToggle(
    icon: ImageVector,
    title: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val bg = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(bg)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, contentDescription = title, tint = fg, modifier = Modifier.size(17.dp))
        Text(
            text = title,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OneUiCircleToggle(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val iconTint = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 2.dp, horizontal = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(bg),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = iconTint, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 9.sp,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
