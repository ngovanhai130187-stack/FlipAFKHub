package com.flipafk.hub.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.TouchApp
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
import com.flipafk.hub.data.FlexScaleMode
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DisplayProfile

@Composable
fun ControlModeScreen(
    displayProfile: DisplayProfile,
    selectedTargetDisplayId: Int,
    flexScaleMode: FlexScaleMode,
    onSelectTargetDisplayId: (Int) -> Unit,
    onSelectFlexScaleMode: (FlexScaleMode) -> Unit,
    onMoveHubToTargetDisplay: () -> Unit,
    onOpenAirMouseNow: () -> Unit,
    quickActions: QuickActionsController,
    toggleState: SystemToggleState,
    enabledTiles: Set<String>,
    onRefreshToggles: () -> Unit,
    onFallbackWindowBrightness: (Float) -> Unit,
    onOpenThemeAndTiles: () -> Unit,
    pinnedApps: List<AppItem>,
    recentApps: List<AppItem>,
    onLaunchApp: (AppItem) -> Unit,
    onOpenAppPicker: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        // 1. Bảng Tác vụ nhanh One UI 9 v4.0 (Bật/tắt TRỰC TIẾP không nhảy sang Cài đặt!)
        item(key = "oneui9_quick_panel") {
            OneUi9QuickTogglesPanel(
                quickActions = quickActions,
                toggleState = toggleState,
                enabledTiles = enabledTiles,
                onRefreshState = onRefreshToggles,
                onFallbackWindowBrightness = onFallbackWindowBrightness,
                onCustomizeTiles = onOpenThemeAndTiles,
                compact = displayProfile.isCompactCover
            )
        }

        // 2. Trung tâm Màn hình ngoài Flex Window: Đưa App trong ra ngoài + Tỷ lệ khung hình + Nút nổi chuyển App
        item(key = "flex_outer_hub_card") {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Màn hình ngoài Flex (${displayProfile.widthDp}×${displayProfile.heightDp}dp)",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                "Chọn đích & tỷ lệ để đưa app trong chạy mượt ở màn hình ngoài",
                                fontSize = 9.sp,
                                color = Color.Gray
                            )
                        }

                        if (selectedTargetDisplayId != displayProfile.displayId) {
                            FilledTonalButton(
                                onClick = onMoveHubToTargetDisplay,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp)
                            ) {
                                Icon(Icons.Default.OpenInNew, null, Modifier.size(13.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("Ra ngoài", fontSize = 10.sp)
                            }
                        }
                    }

                    // Chọn màn hình đích
                    if (displayProfile.availableDisplays.isNotEmpty()) {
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

                    // Chọn tỷ lệ kích thước app trên Flex Window (720x748 / Gọn tránh camera / Mặc định)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(FlexScaleMode.entries, key = { it.id }) { mode ->
                            FilterChip(
                                selected = flexScaleMode == mode,
                                onClick = { onSelectFlexScaleMode(mode) },
                                label = { Text(mode.label, fontSize = 10.sp, maxLines = 1) }
                            )
                        }
                    }

                    // Hàng tiện ích nhanh: Nút nổi Flex Edge Pill + Chuột Bay + Đổi màu
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                quickActions.toggleFlexEdgePill()
                                onRefreshToggles()
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.weight(1f).height(34.dp)
                        ) {
                            Icon(Icons.Default.TouchApp, null, Modifier.size(14.dp))
                            Spacer(Modifier.width(3.dp))
                            Text(if (toggleState.flexEdgePillOn) "Tắt Nút nổi" else "Nút nổi Flex", fontSize = 10.sp, maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = onOpenAirMouseNow,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.weight(1f).height(34.dp)
                        ) {
                            Icon(Icons.Default.Mouse, null, Modifier.size(14.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("Chuột Bay", fontSize = 10.sp, maxLines = 1)
                        }
                        FilledTonalIconButton(
                            onClick = onOpenThemeAndTiles,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Default.Palette, "Đổi màu", Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        // 3. Kho App đưa từ Màn hình trong → ra Màn hình ngoài (Mở 1 chạm đúng kích thước Flex)
        item(key = "pinned_section") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("App chạy trên màn hình ngoài", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                FilledTonalButton(
                    onClick = onOpenAppPicker,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(28.dp)
                ) {
                    Icon(Icons.Default.Add, null, Modifier.size(14.dp))
                    Text("Đưa App ra ngoài", fontSize = 10.sp)
                }
            }

            Spacer(Modifier.height(6.dp))

            if (pinnedApps.isEmpty()) {
                Text(
                    "Bấm '+ Đưa App ra ngoài' để chọn Zalo, YouTube, Game AFK... từ màn hình trong và chạy ngay trên Flex Window.",
                    fontSize = 11.sp,
                    color = Color.Gray
                )
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(pinnedApps, key = { it.packageName }) { app ->
                        ElevatedCard(
                            onClick = { onLaunchApp(app) },
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(
                                modifier = Modifier.width(if (displayProfile.isCompactCover) 64.dp else 76.dp).padding(7.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                app.iconBitmap?.let {
                                    Image(
                                        bitmap = it.asImageBitmap(),
                                        contentDescription = app.label,
                                        modifier = Modifier.size(32.dp).clip(CircleShape)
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
                Text("Chuyển nhanh app vừa chạy ngoài", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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
