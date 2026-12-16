package com.flipafk.hub.ui

import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalContext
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
    val onClick: () -> Unit
)

/**
 * Bảng Tác vụ nhanh One UI 9 toàn diện cho Z Flip 5:
 * - Hàng viên thuốc lớn (Wi-Fi / Bluetooth)
 * - Lưới đầy đủ các tác vụ máy Z Flip 5 (tùy chọn ẩn/hiện được): Dữ liệu, Điểm phát, Đèn pin (+ chỉnh độ sáng 5 mức),
 *   Âm thanh (Chuông/Rung/Im lặng), Tự xoay, Vị trí, Tiết kiệm pin, Không làm phiền, NFC, Máy bay, Chụp MH, Camera Flex,
 *   Smart View, Good Lock MultiStar, Hiển thị, Menu nguồn.
 * - Thanh kéo Âm lượng trực tiếp + Thanh điều hướng đầy đủ.
 */
@Composable
fun OneUi9QuickTogglesPanel(
    quickActions: QuickActionsController,
    toggleState: SystemToggleState,
    enabledTiles: Set<String>,
    onRefreshState: () -> Unit,
    onCustomizeTiles: (() -> Unit)? = null,
    compact: Boolean = false
) {
    val context = LocalContext.current

    fun execNav(action: () -> Boolean) {
        if (!action()) {
            Toast.makeText(context, "Bật Trợ năng (FlipAFK Quick Control) để dùng nút hệ thống", Toast.LENGTH_SHORT).show()
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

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
        TileSpec(QuickTileId.MOBILE_DATA, Icons.Default.SwapVert, "Dữ liệu", toggleState.mobileDataConnected) {
            quickActions.openMobileDataPanel(); onRefreshState()
        },
        TileSpec(QuickTileId.HOTSPOT, Icons.Default.WifiTethering, "Điểm phát", false) {
            quickActions.openHotspotSettings()
        },
        TileSpec(
            QuickTileId.FLASHLIGHT,
            if (toggleState.flashlightOn) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff,
            if (toggleState.flashlightOn && toggleState.maxTorchStrength > 1) "Đèn M${toggleState.torchStrength}" else "Đèn pin",
            toggleState.flashlightOn
        ) {
            quickActions.toggleFlashlight(); onRefreshState()
        },
        TileSpec(QuickTileId.SOUND_MODE, soundIcon, soundLabel, toggleState.ringerMode == AudioManager.RINGER_MODE_NORMAL) {
            quickActions.cycleSoundMode(); onRefreshState()
        },
        TileSpec(QuickTileId.AUTO_ROTATE, Icons.Default.ScreenRotation, "Tự xoay", toggleState.autoRotateEnabled) {
            quickActions.toggleAutoRotate(); onRefreshState()
        },
        TileSpec(QuickTileId.LOCATION, Icons.Default.LocationOn, "Vị trí", toggleState.locationEnabled) {
            quickActions.openLocationSettings(); onRefreshState()
        },
        TileSpec(QuickTileId.POWER_SAVING, Icons.Default.BatterySaver, "Pin eco", toggleState.powerSaveEnabled) {
            quickActions.openBatterySaverSettings(); onRefreshState()
        },
        TileSpec(QuickTileId.DND, Icons.Default.DoNotDisturbOn, "K.làm phiền", toggleState.dndEnabled) {
            quickActions.toggleDnd(); onRefreshState()
        },
        TileSpec(QuickTileId.NFC, Icons.Default.Nfc, "NFC", toggleState.nfcEnabled) {
            quickActions.openNfcSettings(); onRefreshState()
        },
        TileSpec(QuickTileId.AIRPLANE, Icons.Default.AirplanemodeActive, "Máy bay", toggleState.airplaneModeOn) {
            quickActions.openAirplaneSettings(); onRefreshState()
        },
        TileSpec(QuickTileId.SCREENSHOT, Icons.Default.Screenshot, "Chụp MH", false) {
            execNav { FlipControlAccessibilityService.performTakeScreenshot() }
        },
        TileSpec(QuickTileId.CAMERA_FLEX, Icons.Default.CameraAlt, "Camera", false) {
            quickActions.openCameraFlex()
        },
        TileSpec(QuickTileId.SMART_VIEW, Icons.Default.Cast, "Smart View", false) {
            quickActions.openTvMirrorOrSmartView()
        },
        TileSpec(QuickTileId.GOOD_LOCK, Icons.Default.Extension, "MultiStar", false) {
            quickActions.openGoodLockOrLabs()
        },
        TileSpec(QuickTileId.DISPLAY_SETTINGS, Icons.Default.BrightnessMedium, "Hiển thị", false) {
            quickActions.openDisplaySettings()
        },
        TileSpec(QuickTileId.POWER_MENU, Icons.Default.PowerSettingsNew, "Nguồn", false) {
            execNav { FlipControlAccessibilityService.performPowerDialog() }
        }
    ).filter { it.id.id in enabledTiles }

    val columns = if (compact) 4 else 5

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(if (compact) 8.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Tiêu đề nhỏ + nút tùy chỉnh tác vụ
            if (onCustomizeTiles != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "One UI 9 Quick Panel",
                        fontSize = 11.sp,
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

            // Hàng 1: 2 viên thuốc lớn Wi-Fi & Bluetooth kiểu One UI 9
            if (QuickTileId.WIFI.id in enabledTiles || QuickTileId.BLUETOOTH.id in enabledTiles) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (QuickTileId.WIFI.id in enabledTiles) {
                        OneUiPillToggle(
                            icon = Icons.Default.Wifi,
                            title = if (toggleState.wifiConnected) "Wi-Fi • Bật" else "Wi-Fi",
                            active = toggleState.wifiConnected,
                            modifier = Modifier.weight(1f),
                            onClick = { quickActions.openWifiPanel(); onRefreshState() }
                        )
                    }
                    if (QuickTileId.BLUETOOTH.id in enabledTiles) {
                        OneUiPillToggle(
                            icon = Icons.Default.Bluetooth,
                            title = if (toggleState.bluetoothEnabled) "BT • Bật" else "Bluetooth",
                            active = toggleState.bluetoothEnabled,
                            modifier = Modifier.weight(1f),
                            onClick = { quickActions.openBluetoothSettings(); onRefreshState() }
                        )
                    }
                }
            }

            // Hàng 2: Thanh chỉnh mức sáng Đèn pin (chỉ hiện khi đèn pin đang bật & Z Flip 5 hỗ trợ nhiều mức)
            if (toggleState.flashlightOn && toggleState.maxTorchStrength > 1) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.FlashlightOn, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Mức ${toggleState.torchStrength}/${toggleState.maxTorchStrength}", fontSize = 10.sp)
                        Slider(
                            value = toggleState.torchStrength.toFloat(),
                            onValueChange = {
                                quickActions.setFlashlightStrength(it.toInt())
                                onRefreshState()
                            },
                            valueRange = 1f..toggleState.maxTorchStrength.toFloat(),
                            steps = (toggleState.maxTorchStrength - 2).coerceAtLeast(0),
                            modifier = Modifier.weight(1f).height(28.dp).padding(start = 6.dp)
                        )
                    }
                }
            }

            // Hàng 3: Lưới tác vụ tròn One UI 9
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
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(columns - rowTiles.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            // Hàng 4: Thanh kéo Âm lượng Media kiểu One UI 9
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                    .padding(horizontal = 10.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.AutoMirrored.Filled.VolumeUp, null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Slider(
                    value = toggleState.mediaVolumeFraction,
                    onValueChange = {
                        quickActions.setMediaVolumeFraction(it)
                        onRefreshState()
                    },
                    modifier = Modifier.weight(1f).height(30.dp).padding(horizontal = 6.dp)
                )
                Text("${(toggleState.mediaVolumeFraction * 100).toInt()}%", fontSize = 10.sp)
            }

            // Hàng 5: Thanh điều hướng đầy đủ (Back / Home / Recents / Thông báo / Quick Panel / Khóa)
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { execNav { FlipControlAccessibilityService.performBack() } }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Quay lại", Modifier.size(17.dp))
                    }
                    IconButton(onClick = { execNav { FlipControlAccessibilityService.performHome() } }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Home, "Trang chủ", Modifier.size(17.dp))
                    }
                    IconButton(onClick = { execNav { FlipControlAccessibilityService.performRecents() } }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.ViewCarousel, "Đa nhiệm", Modifier.size(17.dp))
                    }
                    IconButton(onClick = { execNav { FlipControlAccessibilityService.performNotifications() } }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Notifications, "Thông báo", Modifier.size(16.dp))
                    }
                    IconButton(onClick = { execNav { FlipControlAccessibilityService.performQuickSettings() } }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Tune, "Bảng nhanh", Modifier.size(16.dp))
                    }
                    IconButton(onClick = { execNav { FlipControlAccessibilityService.performLockScreen() } }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Lock, "Khóa", Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun OneUiPillToggle(
    icon: ImageVector,
    title: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bg = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(bg)
            .clickable(onClick = onClick)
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

@Composable
private fun OneUiCircleToggle(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val iconTint = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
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
