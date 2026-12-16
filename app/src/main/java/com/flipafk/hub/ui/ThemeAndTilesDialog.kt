package com.flipafk.hub.ui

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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flipafk.hub.model.AppColorPalette
import com.flipafk.hub.model.AppSurfaceMode
import com.flipafk.hub.model.QuickTileId
import com.flipafk.hub.model.ThemeConfig

/**
 * Hộp thoại Đổi màu giao diện One UI 9 & Tùy chọn các Tác vụ nhanh hiển thị trên Z Flip 5.
 */
@Composable
fun ThemeAndTilesDialog(
    themeConfig: ThemeConfig,
    onUpdate: (ThemeConfig) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(0.94f),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Màu sắc One UI 9 & Tác vụ nhanh", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, "Đóng")
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 1. Chế độ nền Sáng / Tối / AMOLED Đen tuyền
                    item(key = "surface_mode") {
                        Text("Kiểu nền giao diện", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AppSurfaceMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = themeConfig.surfaceMode == mode,
                                    onClick = { onUpdate(themeConfig.copy(surfaceMode = mode)) },
                                    label = { Text(mode.title, fontSize = 10.sp, maxLines = 1) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    // 2. Bảng màu chủ đạo (gồm cả Material You & Rose Avatar khớp ảnh đại diện)
                    item(key = "color_palette") {
                        Text("Bảng màu chủ đạo (One UI 9 Palette)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(6.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(AppColorPalette.entries, key = { it.id }) { pal ->
                                val selected = themeConfig.palette == pal
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .width(72.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { onUpdate(themeConfig.copy(palette = pal)) }
                                        .padding(4.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(Color(pal.primaryHex))
                                            .border(
                                                width = if (selected) 2.5.dp else 1.dp,
                                                color = if (selected) MaterialTheme.colorScheme.onSurface else Color.Gray,
                                                shape = CircleShape
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (selected) {
                                            Icon(Icons.Default.Check, null, tint = Color.White, modifier = Modifier.size(20.dp))
                                        }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(pal.title, fontSize = 9.sp, maxLines = 2)
                                }
                            }
                        }
                    }

                    // 3. Tùy chọn các tác vụ nhanh hiển thị trên Quick Panel
                    item(key = "quick_tiles_select") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Chọn tác vụ mở nhanh Z Flip 5", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                            TextButton(
                                onClick = { onUpdate(themeConfig.copy(enabledQuickTiles = QuickTileId.defaultEnabled)) },
                                contentPadding = PaddingValues(horizontal = 6.dp)
                            ) {
                                Text("Bật tất cả", fontSize = 10.sp)
                            }
                        }

                        val rows = QuickTileId.entries.chunked(3)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            rows.forEach { chunk ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    chunk.forEach { tile ->
                                        val enabled = tile.id in themeConfig.enabledQuickTiles
                                        FilterChip(
                                            selected = enabled,
                                            onClick = {
                                                val next = themeConfig.enabledQuickTiles.toMutableSet()
                                                if (!next.add(tile.id)) next.remove(tile.id)
                                                onUpdate(themeConfig.copy(enabledQuickTiles = next))
                                            },
                                            label = { Text(tile.label, fontSize = 10.sp, maxLines = 1) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(3 - chunk.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
