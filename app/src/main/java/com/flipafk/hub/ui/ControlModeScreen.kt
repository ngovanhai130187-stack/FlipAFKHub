package com.flipafk.hub.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.BrightnessLow
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DisplayProfile

@Composable
fun ControlModeScreen(
    displayProfile: DisplayProfile,
    selectedTargetDisplayId: Int,
    onSelectTargetDisplayId: (Int) -> Unit,
    onMoveHubToTargetDisplay: () -> Unit,
    quickActions: QuickActionsController,
    toggleState: SystemToggleState,
    enabledTiles: Set<String>,
    onRefreshToggles: () -> Unit,
    onOpenThemeAndTiles: () -> Unit,
    pinnedApps: List<AppItem>,
    recentApps: List<AppItem>,
    onBrightnessStep: (Float) -> Unit,
    onLaunchApp: (AppItem) -> Unit,
    onOpenAppPicker: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 14.dp)
    ) {
        // 1. Chọn màn hình đích để chuyển & chạy app (Flex Window / Màn hình rời / Màn hình chính)
        if (displayProfile.availableDisplays.isNotEmpty()) {
            item(key = "multi_display_bar") {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Đích chạy ứng dụng (Đa màn hình)", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            if (selectedTargetDisplayId != displayProfile.displayId) {
                                TextButton(
                                    onClick = onMoveHubToTargetDisplay,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                    modifier = Modifier.height(26.dp)
                                ) {
                                    Icon(Icons.Default.OpenInNew, null, Modifier.size(13.dp))
                                    Spacer(Modifier.width(3.dp))
                                    Text("Đẩy Hub sang", fontSize = 10.sp)
                                }
                            }
                        }

                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(displayProfile.availableDisplays, key = { it.displayId }) { target ->
                                FilterChip(
                                    selected = selectedTargetDisplayId == target.displayId,
                                    onClick = { onSelectTargetDisplayId(target.displayId) },
                                    label = { Text(target.label, fontSize = 10.sp, maxLines = 1) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Bảng Tác vụ nhanh One UI 9 toàn diện cho Z Flip 5
        item(key = "oneui9_quick_panel") {
            OneUi9QuickTogglesPanel(
                quickActions = quickActions,
                toggleState = toggleState,
                enabledTiles = enabledTiles,
                onRefreshState = onRefreshToggles,
                onCustomizeTiles = onOpenThemeAndTiles,
                compact = displayProfile.isCompactCover
            )
        }

        // 3. Độ sáng nhanh + Nút Đổi màu giao diện One UI 9
        item(key = "bright_and_theme") {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { onBrightnessStep(-0.15f) }) {
                            Icon(Icons.Default.BrightnessLow, "Giảm sáng")
                        }
                        Text("Độ sáng", fontSize = 11.sp)
                        IconButton(onClick = { onBrightnessStep(0.15f) }) {
                            Icon(Icons.Default.BrightnessHigh, "Tăng sáng")
                        }
                    }

                    FilledTonalButton(
                        onClick = onOpenThemeAndTiles,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(Icons.Default.Palette, null, Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Đổi màu", fontSize = 11.sp)
                    }
                }
            }
        }

        // 4. App đã ghim mở 1 chạm lên màn hình đã chọn (Flex Window / External)
        item(key = "pinned_section") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Ghim mở nhanh lên màn hình ngoài", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(
                                modifier = Modifier.width(if (displayProfile.isCompactCover) 66.dp else 78.dp).padding(8.dp),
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
                Text("Chuyển nhanh app đang mở", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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
