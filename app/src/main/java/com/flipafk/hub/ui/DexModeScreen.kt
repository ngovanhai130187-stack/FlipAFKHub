package com.flipafk.hub.ui

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.R
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DexCustomization
import com.flipafk.hub.model.DisplayMode
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.service.AfkForegroundService
import com.flipafk.hub.service.AfkSessionState
import com.flipafk.hub.service.FlipControlAccessibilityService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DexModeScreen(
    displayProfile: DisplayProfile,
    afkState: AfkSessionState,
    dexConfig: DexCustomization,
    toggleState: SystemToggleState,
    enabledTiles: Set<String>,
    quickActions: QuickActionsController,
    onRefreshToggles: () -> Unit,
    onFallbackWindowBrightness: (Float) -> Unit,
    onOpenThemeAndTiles: () -> Unit,
    pinnedApps: List<AppItem>,
    recentApps: List<AppItem>,
    isExternalConnected: Boolean,
    connectedTargetName: String,
    mouseCountdownSeconds: Int?,
    onCancelCountdown: () -> Unit,
    onEnterMouseModeNow: () -> Unit,
    onConnectCable: () -> Unit,
    onConnectTvMirror: () -> Unit,
    onOpenDexSettings: () -> Unit,
    onLaunchApp: (AppItem) -> Unit,
    onOpenAppDrawer: () -> Unit,
    onToggleAfkQuick: () -> Unit,
    onExitDexMode: () -> Unit
) {
    val context = LocalContext.current
    val customBgBitmap = remember(dexConfig.customWallpaperUri) {
        dexConfig.customWallpaperUri?.let { uriStr ->
            runCatching {
                context.contentResolver.openInputStream(Uri.parse(uriStr))?.use { stream ->
                    BitmapFactory.decodeStream(stream)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }

    val timeStr = remember(toggleState.batteryPercent, afkState.elapsedSeconds) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
    }
    val dateStr = remember {
        SimpleDateFormat("EEE, dd/MM", Locale("vi", "VN")).format(Date())
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(dexConfig.wallpaperPreset.colors.map { Color(it) }))
    ) {
        if (customBgBitmap != null) {
            Image(
                bitmap = customBgBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                alpha = 0.72f
            )
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Thanh trạng thái DeX One UI 9
            Surface(color = Color(0xCC0A0F1A)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Image(
                            painter = painterResource(id = R.drawable.app_avatar),
                            contentDescription = "Avatar",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(22.dp).clip(CircleShape)
                        )
                        Text(
                            text = when (displayProfile.mode) {
                                DisplayMode.FLEX_COVER -> "One UI 9 DeX • Flex"
                                DisplayMode.EXTERNAL_DEX -> "One UI 9 DeX • Display"
                                DisplayMode.MAIN_FOLDABLE -> "One UI 9 DeX"
                            },
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (isExternalConnected) {
                            Icon(Icons.Default.ConnectedTv, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(14.dp))
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onOpenThemeAndTiles, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Palette, "Đổi màu", tint = Color.White, modifier = Modifier.size(15.dp))
                        }
                        IconButton(onClick = onOpenDexSettings, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Wallpaper, "Cài đặt DeX", tint = Color.White, modifier = Modifier.size(15.dp))
                        }
                        IconButton(onClick = onEnterMouseModeNow, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Mouse, "Chuột Bay DeX", tint = Color.White, modifier = Modifier.size(15.dp))
                        }
                        TextButton(
                            onClick = onExitDexMode,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(26.dp)
                        ) {
                            Text("Thoát", fontSize = 10.sp, color = Color(0xFFF87171))
                        }
                    }
                }
            }

            // 2. Banner đếm ngược 5 giây chuyển sang Chế độ Chuột Bay
            if (mouseCountdownSeconds != null) {
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.94f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Đã kết nối $connectedTargetName • Chuột Bay sau ${mouseCountdownSeconds}s",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = onCancelCountdown,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(24.dp)
                        ) {
                            Text("Hủy", fontSize = 10.sp, color = Color.White)
                        }
                    }
                }
            }

            // 3. Workspace DeX
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                // Kết nối nhanh Cáp / Phản chiếu TV / Mở Chuột Bay ngay
                item(key = "dex_connect_bar") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilledTonalButton(
                            onClick = onConnectCable,
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f).height(36.dp)
                        ) {
                            Icon(Icons.Default.Usb, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("Cáp HDMI", fontSize = 10.sp, maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = onConnectTvMirror,
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f).height(36.dp)
                        ) {
                            Icon(Icons.Default.Cast, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("Phản chiếu TV", fontSize = 10.sp, maxLines = 1)
                        }
                        Button(
                            onClick = onEnterMouseModeNow,
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Icon(Icons.Default.Mouse, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("Chuột Bay", fontSize = 10.sp, maxLines = 1)
                        }
                    }
                }

                // Widget Đồng hồ + Pin/Nhiệt độ
                if (dexConfig.showClockWidget || dexConfig.showBatteryTempWidget) {
                    item(key = "dex_clock_battery_widget") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (dexConfig.showClockWidget) {
                                Surface(
                                    color = Color(0x99121826),
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Text(timeStr, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                        Text(dateStr, fontSize = 10.sp, color = Color(0xFF94A3B8))
                                    }
                                }
                            }
                            if (dexConfig.showBatteryTempWidget) {
                                Surface(
                                    color = Color(0x99121826),
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        val chargeTag = if (toggleState.isCharging) " ⚡" else ""
                                        Text("${toggleState.batteryPercent}%$chargeTag", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                                        Text("Nhiệt độ: ${"%.1f".format(toggleState.batteryTempC)}°C", fontSize = 10.sp, color = Color(0xFFCBD5E1))
                                    }
                                }
                            }
                        }
                    }
                }

                if (dexConfig.showAfkWidget) {
                    item(key = "dex_afk_widget") {
                        Surface(
                            color = Color(0x99121826),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text("AFK Session", fontSize = 10.sp, color = Color(0xFF94A3B8))
                                    Text(
                                        text = if (afkState.isRunning) AfkForegroundService.formatDuration(afkState.elapsedSeconds) else "Đang tắt",
                                        fontSize = 16.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = if (afkState.isRunning) MaterialTheme.colorScheme.secondary else Color.White
                                    )
                                }
                                Button(
                                    onClick = onToggleAfkQuick,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    Text(if (afkState.isRunning) "Dừng AFK" else "Bật AFK", fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }

                if (dexConfig.showQuickTogglesWidget) {
                    item(key = "dex_quick_toggles_widget") {
                        OneUi9QuickTogglesPanel(
                            quickActions = quickActions,
                            toggleState = toggleState,
                            enabledTiles = enabledTiles,
                            onRefreshState = onRefreshToggles,
                            onFallbackWindowBrightness = onFallbackWindowBrightness,
                            onCustomizeTiles = onOpenThemeAndTiles,
                            compact = true
                        )
                    }
                }

                if (dexConfig.showStickyNoteWidget) {
                    item(key = "dex_note_widget") {
                        Surface(
                            color = Color(0xAA292524),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().clickable { onOpenDexSettings() }
                        ) {
                            Text(
                                text = dexConfig.stickyNoteText,
                                fontSize = 12.sp,
                                color = Color(0xFFFDE68A),
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }

                item(key = "dex_desktop_apps") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Ứng dụng DeX / Màn hình ngoài", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        TextButton(onClick = onOpenDexSettings, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("Hình nền & Tiện ích", fontSize = 10.sp)
                        }
                    }

                    if (pinnedApps.isEmpty()) {
                        OutlinedButton(onClick = onOpenAppDrawer, modifier = Modifier.fillMaxWidth()) {
                            Text("+ Đưa ứng dụng lên DeX", fontSize = 11.sp)
                        }
                    } else {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(pinnedApps, key = { "dex_app_${it.packageName}" }) { app ->
                                Column(
                                    modifier = Modifier
                                        .width(56.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color(0x66000000))
                                        .clickable { onLaunchApp(app) }
                                        .padding(6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    app.iconBitmap?.let {
                                        Image(
                                            bitmap = it.asImageBitmap(),
                                            contentDescription = app.label,
                                            modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp))
                                        )
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    Text(app.label, fontSize = 9.sp, maxLines = 1, color = Color.White)
                                }
                            }
                        }
                    }
                }
            }

            // 4. Taskbar / Dock DeX
            Surface(
                color = Color(0xE60D1320),
                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onOpenAppDrawer, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Apps, "Tất cả ứng dụng", tint = Color.White)
                    }

                    LazyRow(
                        modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val dockItems = (recentApps + pinnedApps).distinctBy { it.packageName }.take(6)
                        items(dockItems, key = { "dock_${it.packageName}" }) { app ->
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF1E293B))
                                    .clickable { onLaunchApp(app) },
                                contentAlignment = Alignment.Center
                            ) {
                                app.iconBitmap?.let {
                                    Image(
                                        bitmap = it.asImageBitmap(),
                                        contentDescription = app.label,
                                        modifier = Modifier.size(22.dp).clip(CircleShape)
                                    )
                                }
                            }
                        }
                    }

                    IconButton(onClick = onOpenDexSettings, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Settings, "Cài đặt DeX", Modifier.size(16.dp), tint = Color.White)
                    }
                    IconButton(onClick = { FlipControlAccessibilityService.performBack() }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", Modifier.size(16.dp), tint = Color.White)
                    }
                    IconButton(onClick = { FlipControlAccessibilityService.performRecents() }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.ViewCarousel, "Recents", Modifier.size(16.dp), tint = Color.White)
                    }
                }
            }
        }
    }
}
