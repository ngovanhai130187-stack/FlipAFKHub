package com.flipafk.hub.ui

import android.content.Context
import android.media.AudioManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.BrightnessLow
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.model.AppItem

@Composable
fun ControlModeScreen(
    quickActions: QuickActionsController,
    toggleState: SystemToggleState,
    onRefreshToggles: () -> Unit,
    pinnedApps: List<AppItem>,
    recentApps: List<AppItem>,
    isCompact: Boolean,
    onBrightnessStep: (Float) -> Unit,
    onLaunchApp: (AppItem) -> Unit,
    onOpenAppPicker: () -> Unit
) {
    val context = LocalContext.current
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 12.dp)
    ) {
        // 1. Bảng Tác vụ nhanh One UI 9 đầy đủ (Wi-Fi, Bluetooth, Dữ liệu, Điểm phát, Đèn pin, Tự xoay, Vị trí, Thanh điều hướng)
        item(key = "oneui9_quick_panel") {
            OneUi9QuickTogglesPanel(
                quickActions = quickActions,
                toggleState = toggleState,
                onRefreshState = onRefreshToggles,
                compact = isCompact
            )
        }

        // 2. Âm lượng & Độ sáng nhanh
        item(key = "vol_bright") {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = {
                        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    }) { Icon(Icons.AutoMirrored.Filled.VolumeDown, "Vol-") }

                    IconButton(onClick = {
                        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    }) { Icon(Icons.AutoMirrored.Filled.VolumeUp, "Vol+") }

                    VerticalDivider(modifier = Modifier.height(22.dp), color = Color.DarkGray)

                    IconButton(onClick = { onBrightnessStep(-0.15f) }) {
                        Icon(Icons.Default.BrightnessLow, "Giảm sáng")
                    }
                    IconButton(onClick = { onBrightnessStep(0.15f) }) {
                        Icon(Icons.Default.BrightnessHigh, "Tăng sáng")
                    }
                }
            }
        }

        // 3. App đã ghim mở 1 chạm lên Flex Window
        item(key = "pinned_section") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Ghim mở nhanh (1 chạm)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = onOpenAppPicker) {
                    Text("+ Quản lý", fontSize = 11.sp)
                }
            }

            if (pinnedApps.isEmpty()) {
                Text("Chưa có app nào được ghim. Nhấn '+ Quản lý' để thêm.", fontSize = 11.sp, color = Color.Gray)
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(pinnedApps, key = { it.packageName }) { app ->
                        ElevatedCard(
                            onClick = { onLaunchApp(app) },
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Column(
                                modifier = Modifier.width(if (isCompact) 66.dp else 78.dp).padding(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                app.iconBitmap?.let {
                                    Image(
                                        bitmap = it.asImageBitmap(),
                                        contentDescription = app.label,
                                        modifier = Modifier.size(30.dp).clip(CircleShape)
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(app.label, fontSize = 10.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        if (recentApps.isNotEmpty()) {
            item(key = "recent_switcher") {
                Text("Chuyển nhanh gần đây", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(recentApps, key = { "recent_${it.packageName}" }) { app ->
                        SuggestionChip(
                            onClick = { onLaunchApp(app) },
                            label = { Text(app.label, fontSize = 11.sp, maxLines = 1) }
                        )
                    }
                }
            }
        }
    }
}
