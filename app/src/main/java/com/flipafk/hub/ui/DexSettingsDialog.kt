package com.flipafk.hub.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flipafk.hub.model.DexCustomization
import com.flipafk.hub.model.DexWallpaperPreset

/**
 * Cài đặt DeX luôn truy cập được trực tiếp trên màn hình DeX:
 * - Tùy chỉnh Hình nền (Preset One UI 9 hoặc chọn ảnh từ thư viện)
 * - Bật/tắt Tiện ích (Widgets): Đồng hồ, Pin/Nhiệt độ, Tác vụ nhanh, AFK mini, Ghi chú
 * - Bật/tắt tự chuyển Chế độ Chuột sau 5 giây kết nối màn hình ngoài/TV
 */
@Composable
fun DexSettingsDialog(
    config: DexCustomization,
    onUpdate: (DexCustomization) -> Unit,
    onDismiss: () -> Unit
) {
    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            onUpdate(config.copy(customWallpaperUri = uri.toString()))
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(0.94f),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Cài đặt DeX • Hình nền & Tiện ích", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, "Đóng")
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp), color = Color(0xFF1F2937))

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 1. Hình nền DeX
                    item(key = "wallpapers") {
                        Text("Hình nền DeX (One UI 9)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(6.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(DexWallpaperPreset.entries, key = { it.id }) { preset ->
                                val selected = config.customWallpaperUri == null && config.wallpaperPreset == preset
                                Box(
                                    modifier = Modifier
                                        .size(width = 96.dp, height = 56.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Brush.linearGradient(preset.colors.map { Color(it) }))
                                        .border(
                                            width = if (selected) 2.dp else 1.dp,
                                            color = if (selected) MaterialTheme.colorScheme.primary else Color.DarkGray,
                                            shape = RoundedCornerShape(12.dp)
                                        )
                                        .clickable {
                                            onUpdate(config.copy(wallpaperPreset = preset, customWallpaperUri = null))
                                        }
                                        .padding(6.dp),
                                    contentAlignment = Alignment.BottomStart
                                ) {
                                    Text(preset.title, fontSize = 9.sp, color = Color.White, maxLines = 1)
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = { imagePicker.launch("image/*") },
                            modifier = Modifier.fillMaxWidth().height(36.dp)
                        ) {
                            Icon(Icons.Default.Image, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (config.customWallpaperUri != null) "Đổi ảnh nền từ Thư viện (Đang dùng ảnh riêng)" else "Chọn hình nền từ Thư viện máy",
                                fontSize = 11.sp
                            )
                        }
                    }

                    // 2. Tiện ích (Widgets) trên Desktop DeX
                    item(key = "widgets") {
                        Text("Tiện ích hiển thị trên DeX", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(4.dp))
                        DexSettingToggleRow("Widget Đồng hồ & Ngày giờ One UI 9", config.showClockWidget) {
                            onUpdate(config.copy(showClockWidget = it))
                        }
                        DexSettingToggleRow("Widget Pin & Nhiệt độ máy", config.showBatteryTempWidget) {
                            onUpdate(config.copy(showBatteryTempWidget = it))
                        }
                        DexSettingToggleRow("Widget Bảng Tác vụ nhanh (Wi-Fi, Đèn pin...)", config.showQuickTogglesWidget) {
                            onUpdate(config.copy(showQuickTogglesWidget = it))
                        }
                        DexSettingToggleRow("Widget Bộ đếm AFK mini", config.showAfkWidget) {
                            onUpdate(config.copy(showAfkWidget = it))
                        }
                        DexSettingToggleRow("Widget Ghi chú nhanh (Sticky Note)", config.showStickyNoteWidget) {
                            onUpdate(config.copy(showStickyNoteWidget = it))
                        }

                        if (config.showStickyNoteWidget) {
                            OutlinedTextField(
                                value = config.stickyNoteText,
                                onValueChange = { onUpdate(config.copy(stickyNoteText = it)) },
                                label = { Text("Nội dung ghi chú DeX", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                            )
                        }
                    }

                    // 3. Hành vi kết nối màn hình ngoài
                    item(key = "external_behavior") {
                        Text("Kết nối Cáp / Phản chiếu TV", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                        DexSettingToggleRow("Tự chuyển Chế độ Chuột sau 5s kết nối", config.autoMouseAfter5s) {
                            onUpdate(config.copy(autoMouseAfter5s = it))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DexSettingToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
