package com.flipafk.hub.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.service.AfkForegroundService
import com.flipafk.hub.service.AfkSessionState
import kotlinx.coroutines.delay

@Composable
fun AfkModeScreen(
    afkState: AfkSessionState,
    isCompact: Boolean,
    afkApps: List<AppItem>,
    onStart: () -> Unit,
    onTogglePause: () -> Unit,
    onStop: () -> Unit,
    onToggleWakeLock: (Boolean) -> Unit,
    onEnableTouchLock: () -> Unit,
    onOpenAppPicker: () -> Unit,
    onLaunchApp: (AppItem) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 12.dp)
    ) {
        item(key = "afk_timer_card") {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = when {
                            !afkState.isRunning -> "ONE UI 9 • SẴN SÀNG TREO MÁY"
                            afkState.isPaused -> "ĐANG TẠM DỪNG"
                            else -> "ĐANG TREO AFK • ỔN ĐỊNH"
                        },
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (afkState.isRunning && !afkState.isPaused) MaterialTheme.colorScheme.secondary else Color.Gray
                    )
                    Text(
                        text = AfkForegroundService.formatDuration(afkState.elapsedSeconds),
                        fontSize = if (isCompact) 32.sp else 42.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )

                    Spacer(Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!afkState.isRunning) {
                            Button(
                                onClick = onStart,
                                modifier = Modifier.weight(1f).height(40.dp)
                            ) {
                                Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Bắt đầu AFK", fontSize = 12.sp)
                            }
                        } else {
                            FilledTonalButton(
                                onClick = onTogglePause,
                                modifier = Modifier.weight(1f).height(40.dp)
                            ) {
                                Icon(if (afkState.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (afkState.isPaused) "Tiếp" else "Tạm dừng", fontSize = 12.sp)
                            }
                            Button(
                                onClick = onStop,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                                modifier = Modifier.weight(0.8f).height(40.dp)
                            ) {
                                Icon(Icons.Default.Stop, null, Modifier.size(18.dp))
                                Text("Dừng", fontSize = 12.sp)
                            }
                        }

                        FilledTonalIconButton(
                            onClick = onEnableTouchLock,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = "Khóa chạm nhầm")
                        }
                    }
                }
            }
        }

        item(key = "afk_settings") {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Giữ màn hình sáng (Keep On)", fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Switch(
                            checked = afkState.keepScreenOn,
                            onCheckedChange = { AfkForegroundService.updateUiFlags(keepScreenOn = it) }
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("CPU WakeLock (ổn định nền)", fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Switch(
                            checked = afkState.wakeLockEnabled,
                            onCheckedChange = onToggleWakeLock
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Chế độ mượt / AMOLED tối", fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Switch(
                            checked = afkState.ecoSmoothMode,
                            onCheckedChange = { AfkForegroundService.updateUiFlags(ecoSmoothMode = it) }
                        )
                    }
                    Text(
                        text = "Giới hạn độ sáng AFK: ${(afkState.dimLevel * 100).toInt()}% (chống lưu ảnh)",
                        fontSize = 11.sp,
                        color = Color.LightGray
                    )
                    Slider(
                        value = afkState.dimLevel,
                        onValueChange = { AfkForegroundService.updateUiFlags(dimLevel = it) },
                        valueRange = 0.01f..0.40f
                    )
                }
            }
        }

        item(key = "afk_quick_apps") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("App AFK / Ghim nhanh", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = onOpenAppPicker, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Icon(Icons.Default.Add, null, Modifier.size(16.dp))
                    Text("Chọn app", fontSize = 11.sp)
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(afkApps, key = { it.packageName }) { app ->
                    AssistChip(
                        onClick = { onLaunchApp(app) },
                        label = { Text(app.label, fontSize = 11.sp, maxLines = 1) },
                        leadingIcon = {
                            app.iconBitmap?.let { bmp ->
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp).clip(CircleShape)
                                )
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun TouchLockOverlay(
    afkState: AfkSessionState,
    onUnlock: () -> Unit
) {
    var shiftX by remember { mutableIntStateOf(0) }
    var shiftY by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        val offsets = listOf(0 to 0, 14 to -10, -12 to 12, 10 to 14, -14 to -8)
        var idx = 0
        while (true) {
            delay(30_000L)
            idx = (idx + 1) % offsets.size
            shiftX = offsets[idx].first
            shiftY = offsets[idx].second
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.offset { IntOffset(shiftX, shiftY) },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = AfkForegroundService.formatDuration(afkState.elapsedSeconds),
                fontSize = 26.sp,
                fontFamily = FontFamily.Monospace,
                color = Color(0xFF475569)
            )
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF111827))
                    .pointerInput(Unit) {
                        detectTapGestures(onLongPress = { onUnlock() })
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = Color(0xFF64748B))
            }
            Text(
                text = "Nhấn GIỮ để mở khóa chạm",
                fontSize = 11.sp,
                color = Color(0xFF475569)
            )
        }
    }
}
