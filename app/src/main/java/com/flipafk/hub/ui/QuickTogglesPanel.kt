package com.flipafk.hub.ui

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import com.flipafk.hub.service.FlipControlAccessibilityService

/**
 * Bảng Tác vụ nhanh phong cách One UI 9:
 * Wi-Fi, Bluetooth, Dữ liệu di động, Điểm truy cập, Đèn pin, Tự xoay, Vị trí, Thanh điều hướng.
 */
@Composable
fun OneUi9QuickTogglesPanel(
    quickActions: QuickActionsController,
    toggleState: SystemToggleState,
    onRefreshState: () -> Unit,
    compact: Boolean = false
) {
    val context = LocalContext.current

    fun execNav(action: () -> Boolean) {
        if (!action()) {
            Toast.makeText(context, "Bật Trợ năng (FlipAFK Quick Control) để dùng Thanh điều hướng", Toast.LENGTH_SHORT).show()
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(if (compact) 8.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Hàng 1: 2 viên thuốc lớn kiểu One UI 9 (Wi-Fi & Bluetooth)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OneUiPillToggle(
                    icon = Icons.Default.Wifi,
                    title = "Wi-Fi",
                    active = toggleState.wifiConnected,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        quickActions.openWifiPanel()
                        onRefreshState()
                    }
                )
                OneUiPillToggle(
                    icon = Icons.Default.Bluetooth,
                    title = "Bluetooth",
                    active = toggleState.bluetoothEnabled,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        quickActions.openBluetoothSettings()
                        onRefreshState()
                    }
                )
            }

            // Hàng 2: 5 nút tròn tác vụ nhanh (Dữ liệu, Điểm truy cập, Đèn pin, Tự xoay, Vị trí)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                OneUiCircleToggle(
                    icon = Icons.Default.SwapVert,
                    label = "Dữ liệu",
                    active = toggleState.mobileDataConnected,
                    onClick = {
                        quickActions.openMobileDataPanel()
                        onRefreshState()
                    }
                )
                OneUiCircleToggle(
                    icon = Icons.Default.WifiTethering,
                    label = "Điểm phát",
                    active = false,
                    onClick = { quickActions.openHotspotSettings() }
                )
                OneUiCircleToggle(
                    icon = if (toggleState.flashlightOn) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff,
                    label = "Đèn pin",
                    active = toggleState.flashlightOn,
                    onClick = {
                        quickActions.toggleFlashlight()
                        onRefreshState()
                    }
                )
                OneUiCircleToggle(
                    icon = Icons.Default.ScreenRotation,
                    label = "Tự xoay",
                    active = toggleState.autoRotateEnabled,
                    onClick = {
                        quickActions.toggleAutoRotate()
                        onRefreshState()
                    }
                )
                OneUiCircleToggle(
                    icon = Icons.Default.LocationOn,
                    label = "Vị trí",
                    active = toggleState.locationEnabled,
                    onClick = {
                        quickActions.openLocationSettings()
                        onRefreshState()
                    }
                )
            }

            // Hàng 3: Thanh điều hướng (Back / Home / Recents / Quick Panel / Khóa)
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { execNav { FlipControlAccessibilityService.performBack() } }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Quay lại", Modifier.size(18.dp))
                    }
                    IconButton(onClick = { execNav { FlipControlAccessibilityService.performHome() } }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Home, "Màn hình chính", Modifier.size(18.dp))
                    }
                    IconButton(onClick = { execNav { FlipControlAccessibilityService.performRecents() } }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.ViewCarousel, "Đa nhiệm", Modifier.size(18.dp))
                    }
                    IconButton(onClick = { execNav { FlipControlAccessibilityService.performQuickSettings() } }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Tune, "Bảng nhanh", Modifier.size(18.dp))
                    }
                    IconButton(onClick = { execNav { FlipControlAccessibilityService.performLockScreen() } }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Lock, "Khóa màn hình", Modifier.size(17.dp))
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
    Row(
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(21.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(icon, contentDescription = title, tint = Color.White, modifier = Modifier.size(18.dp))
        Text(
            text = title,
            color = Color.White,
            fontSize = 12.sp,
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
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(56.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            fontSize = 9.sp,
            color = if (active) Color.White else Color(0xFF94A3B8),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
