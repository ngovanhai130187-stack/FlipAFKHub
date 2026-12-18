package com.flipafk.hub.dex

import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.service.AfkForegroundService
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PixdeskNotificationListenerService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Giao diện Samsung DeX PC v8.0 tối ưu hiệu năng cao:
 * - Tải ĐẦY ĐỦ 100% ứng dụng cài trên Z Flip 5 bằng LauncherApps + hiện trực tiếp phím tắt trên Desktop & Menu Start
 * - Mặc định mở app chế độ Toàn màn ổn định (tránh lỗi không mở được app trên DeX), hỗ trợ Cửa sổ nổi / Nửa trái / Nửa phải
 * - Tải hình nền & đọc trạng thái hoàn toàn trên Dispatchers.IO (0% giật lag, không nóng máy!)
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DexDesktopScreen(
    targetDisplayId: Int,
    appRepository: AppRepository,
    quickActions: QuickActionsController,
    isRunningInPresentation: Boolean = false,
    externalRefreshTick: Int = 0,
    onBeforeLaunchApp: () -> Unit = {},
    onPickWallpaper: (() -> Unit)? = null,
    onExitDesktop: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var settings by remember { mutableStateOf(appRepository.loadPixdeskSettings()) }
    var allApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var runningApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var toggleState by remember { mutableStateOf(quickActions.readState()) }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    var showStartMenu by remember { mutableStateOf(false) }
    var showQuickTray by remember { mutableStateOf(false) }
    var startQuery by remember { mutableStateOf("") }
    // Mặc định FULLSCREEN để đảm bảo 100% app mở mượt ngay lập tức trên màn hình rời / TV!
    var launchPlacement by remember { mutableStateOf(DexWindowPlacement.FULLSCREEN) }

    val notifications by PixdeskNotificationListenerService.notifications.collectAsState()

    LaunchedEffect(externalRefreshTick) {
        if (externalRefreshTick > 0) {
            settings = appRepository.loadPixdeskSettings()
        }
    }

    // Tải 100% ứng dụng + cập nhật trạng thái nhẹ nhàng trên IO thread mỗi 12 giây (chống nóng máy!)
    LaunchedEffect(Unit) {
        allApps = appRepository.loadInstalledApps()
        while (true) {
            toggleState = quickActions.readStateAsync()
            nowMillis = System.currentTimeMillis()
            delay(12_000L)
        }
    }

    // Giải mã ảnh nền HD an toàn trên Dispatchers.IO (RGB_565, tối đa 1920px -> 0% lag)
    val customWallpaperBitmap by produceState<ImageBitmap?>(initialValue = null, settings.customWallpaperUri) {
        value = appRepository.loadSampledWallpaper(settings.customWallpaperUri, maxDimPx = 1920)?.asImageBitmap()
    }

    val visibleAllApps = remember(allApps, settings.hiddenPackages) {
        allApps.filterNot { it.packageName in settings.hiddenPackages }
    }

    // Lối tắt trên mặt Desktop (bên trái giống máy tính PC/DeX)
    val desktopGridShortcuts = remember(visibleAllApps) {
        visibleAllApps.take(15)
    }

    // 7 icon nổi ở giữa phía trên Taskbar (giống Ảnh 1)
    val centerDockApps = remember(visibleAllApps) {
        val pinned = visibleAllApps.filter { it.isPinned }
        if (pinned.size >= 5) {
            pinned.take(7)
        } else {
            val preferredKeywords = listOf(
                "gallery", "bộ sưu tập", "calendar", "lịch", "myfiles", "files", "file của bạn",
                "settings", "cài đặt", "youtube", "chrome", "google", "vending", "ch play", "zalo", "browser"
            )
            val autoPicked = visibleAllApps.filter { app ->
                val pkg = app.packageName.lowercase()
                val lbl = app.label.lowercase()
                preferredKeywords.any { kw -> pkg.contains(kw) || lbl.contains(kw) }
            }
            (pinned + autoPicked + visibleAllApps).distinctBy { it.packageName }.take(7)
        }
    }

    val taskbarActiveApps = remember(runningApps, centerDockApps) {
        if (runningApps.isNotEmpty()) runningApps.take(8) else centerDockApps.take(5)
    }

    fun launchOnMonitor(app: AppItem, placement: DexWindowPlacement = launchPlacement) {
        showStartMenu = false
        showQuickTray = false
        if (isRunningInPresentation) {
            onBeforeLaunchApp()
        }
        val res = CoverAppLauncher.launchAppDetailed(
            context = context,
            packageName = app.packageName,
            targetDisplayId = targetDisplayId,
            placement = placement,
            activityName = app.activityName
        )
        if (res.launched) {
            runningApps = (listOf(app) + runningApps.filterNot { it.packageName == app.packageName }).take(8)
        } else {
            Toast.makeText(context, res.message ?: "Không mở được ${app.label}", Toast.LENGTH_SHORT).show()
        }
    }

    val timeAndDate = remember(nowMillis) { formatDexVietnameseClock(nowMillis) }

    val defaultBgBrush = remember {
        Brush.linearGradient(listOf(Color(0xFF1A365D), Color(0xFF0F172A), Color(0xFF070B14)))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(defaultBgBrush)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                showStartMenu = false
                showQuickTray = false
            }
    ) {
        // 1. Hình nền toàn màn hình HD
        if (customWallpaperBitmap != null) {
            Image(
                bitmap = customWallpaperBitmap!!,
                contentDescription = "DeX Wallpaper",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        // 2. Lưới biểu tượng lối tắt ứng dụng trực tiếp trên màn hình Desktop (bên trái như máy tính Samsung DeX!)
        if (!showStartMenu && desktopGridShortcuts.isNotEmpty()) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 18.dp, top = 18.dp, bottom = 128.dp)
                    .widthIn(max = 310.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(desktopGridShortcuts, key = { "dsk_${it.packageName}" }) { app ->
                    var menuOpen by remember { mutableStateOf(false) }
                    Box {
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0x45000000))
                                .combinedClickable(
                                    onClick = { launchOnMonitor(app) },
                                    onLongClick = { menuOpen = true }
                                )
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            app.iconBitmap?.let {
                                Image(
                                    bitmap = it.asImageBitmap(),
                                    contentDescription = app.label,
                                    modifier = Modifier.size(42.dp).clip(RoundedCornerShape(12.dp))
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = app.label,
                                fontSize = 11.sp,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }

                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("Mở toàn màn hình") }, onClick = { menuOpen = false; launchOnMonitor(app, DexWindowPlacement.FULLSCREEN) })
                            DropdownMenuItem(text = { Text("Mở cửa sổ nổi") }, onClick = { menuOpen = false; launchOnMonitor(app, DexWindowPlacement.FLOATING) })
                            DropdownMenuItem(text = { Text("Chia nửa trái") }, onClick = { menuOpen = false; launchOnMonitor(app, DexWindowPlacement.LEFT_HALF) })
                            DropdownMenuItem(text = { Text("Chia nửa phải") }, onClick = { menuOpen = false; launchOnMonitor(app, DexWindowPlacement.RIGHT_HALF) })
                            DropdownMenuItem(
                                text = { Text(if (app.isPinned) "Bỏ ghim Taskbar" else "Ghim lên Taskbar") },
                                onClick = {
                                    menuOpen = false
                                    appRepository.togglePinned(app.packageName)
                                    allApps = allApps.map { if (it.packageName == app.packageName) it.copy(isPinned = !it.isPinned) else it }
                                }
                            )
                        }
                    }
                }
            }
        }

        // 3. Hàng icon nổi ở giữa phía trên Taskbar (khớp Ảnh 1) + Nút 9 chấm mở TOÀN BỘ Ứng dụng
        if (!showStartMenu) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 62.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0x4D000000))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                centerDockApps.forEach { app ->
                    var menuOpen by remember { mutableStateOf(false) }
                    Box {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .combinedClickable(
                                    onClick = { launchOnMonitor(app) },
                                    onLongClick = { menuOpen = true }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            app.iconBitmap?.let {
                                Image(
                                    bitmap = it.asImageBitmap(),
                                    contentDescription = app.label,
                                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp))
                                )
                            }
                        }

                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("Mở toàn màn hình") }, onClick = { menuOpen = false; launchOnMonitor(app, DexWindowPlacement.FULLSCREEN) })
                            DropdownMenuItem(text = { Text("Mở cửa sổ nổi") }, onClick = { menuOpen = false; launchOnMonitor(app, DexWindowPlacement.FLOATING) })
                            DropdownMenuItem(text = { Text("Chia nửa trái") }, onClick = { menuOpen = false; launchOnMonitor(app, DexWindowPlacement.LEFT_HALF) })
                            DropdownMenuItem(text = { Text("Chia nửa phải") }, onClick = { menuOpen = false; launchOnMonitor(app, DexWindowPlacement.RIGHT_HALF) })
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xD9FFFFFF))
                        .clickable {
                            showQuickTray = false
                            showStartMenu = !showStartMenu
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.Apps, "Tất cả ứng dụng (${visibleAllApps.size})", tint = Color(0xFF1E293B), modifier = Modifier.size(28.dp))
                }
            }
        }

        // 4. Menu Start hiển thị ĐẦY ĐỦ 100% ỨNG DỤNG Z FLIP 5
        AnimatedVisibility(
            visible = showStartMenu,
            enter = fadeIn(tween(150)) + slideInVertically(initialOffsetY = { it / 10 }),
            exit = fadeOut(tween(120)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 56.dp, start = 20.dp, end = 20.dp)
        ) {
            val filtered = remember(visibleAllApps, startQuery) {
                if (startQuery.isBlank()) visibleAllApps
                else visibleAllApps.filter { it.label.contains(startQuery, ignoreCase = true) }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth(0.88f)
                    .fillMaxHeight(0.76f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xF0111827))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(24.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0xFF1F2937))
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Outlined.Search, null, tint = Color(0xFF9CA3AF), modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            if (startQuery.isEmpty()) {
                                Text("Tìm trong ${visibleAllApps.size} ứng dụng Z Flip 5...", color = Color(0xFF9CA3AF), fontSize = 13.sp)
                            }
                            BasicTextField(
                                value = startQuery,
                                onValueChange = { startQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                                cursorBrush = SolidColor(Color.White),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    DexWindowPlacement.entries.forEach { mode ->
                        val active = launchPlacement == mode
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (active) Color(0xFF3B82F6) else Color(0xFF1F2937))
                                .clickable { launchPlacement = mode }
                                .padding(horizontal = 10.dp, vertical = 7.dp)
                        ) {
                            Text(mode.label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }

                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 90.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(filtered, key = { "dex_grid_${it.packageName}" }) { app ->
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { launchOnMonitor(app) }
                                .padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            app.iconBitmap?.let {
                                Image(
                                    bitmap = it.asImageBitmap(),
                                    contentDescription = app.label,
                                    modifier = Modifier.size(46.dp).clip(RoundedCornerShape(12.dp))
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = app.label,
                                fontSize = 11.sp,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }

        // 5. Bảng Quick Tray góc dưới phải (tự lắng nghe AFK bên trong -> không làm recompose cả Desktop!)
        AnimatedVisibility(
            visible = showQuickTray,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(120)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 56.dp)
        ) {
            val afkState by AfkForegroundService.state.collectAsState()
            Column(
                modifier = Modifier
                    .width(320.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xF0111827))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(22.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("Pixdesk PC • Galaxy Z Flip 5", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Text(
                            if (afkState.isRunning) "AFK: ${AfkForegroundService.formatDuration(afkState.elapsedSeconds)} • Pin ${toggleState.batteryPercent}%"
                            else "Pin ${toggleState.batteryPercent}% • ${toggleState.batteryTempC.toInt()}°C · ${visibleAllApps.size} app",
                            fontSize = 11.sp,
                            color = Color(0xFF93C5FD)
                        )
                    }
                    TextButton(onClick = onExitDesktop) {
                        Text("Thoát DeX", fontSize = 11.sp, color = Color(0xFFF87171))
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TrayQuickChip("Wi-Fi", toggleState.wifiConnected, Modifier.weight(1f)) {
                        quickActions.toggleWifiDirect(onRefreshed = { scope.launch { toggleState = quickActions.readStateAsync() } })
                    }
                    TrayQuickChip("Bluetooth", toggleState.bluetoothEnabled, Modifier.weight(1f)) {
                        quickActions.toggleBluetoothDirect(onRefreshed = { scope.launch { toggleState = quickActions.readStateAsync() } })
                    }
                    TrayQuickChip("Dữ liệu", toggleState.mobileDataConnected, Modifier.weight(1f)) {
                        quickActions.toggleMobileDataDirect(onRefreshed = { scope.launch { toggleState = quickActions.readStateAsync() } })
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Outlined.VolumeUp, null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Slider(
                        value = toggleState.mediaVolumeFraction,
                        onValueChange = {
                            quickActions.setMediaVolumeFraction(it)
                            toggleState = toggleState.copy(mediaVolumeFraction = it)
                        },
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                    )
                    Text("${(toggleState.mediaVolumeFraction * 100).toInt()}%", fontSize = 11.sp, color = Color.White)
                }

                Button(
                    onClick = {
                        if (onPickWallpaper != null) {
                            onPickWallpaper()
                        } else {
                            // Khi chạy trên Presentation màn rời -> đổi nhanh preset hoặc nhắc chọn ảnh trên điện thoại
                            val presets = com.flipafk.hub.model.PixdeskWallpaperPreset.entries
                            val nextPreset = presets[(presets.indexOf(settings.wallpaperPreset) + 1) % presets.size]
                            val updated = settings.copy(wallpaperPreset = nextPreset, customWallpaperUri = null)
                            settings = updated
                            appRepository.savePixdeskSettings(updated)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Outlined.Image, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (onPickWallpaper != null) "Đổi hình nền Desktop từ Thư viện" else "Đổi chủ đề hình nền Desktop", fontSize = 12.sp)
                }
            }
        }

        // 6. Thanh Taskbar Samsung DeX PC ở cạnh dưới (khớp Ảnh 1)
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(46.dp)
                .background(Color(0xC41E242E))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(
                    Icons.Outlined.ViewWeek, "Gần đây", tint = Color.White,
                    modifier = Modifier.size(20.dp).clickable { FlipControlAccessibilityService.performRecents() }
                )
                Icon(
                    Icons.Outlined.RadioButtonUnchecked, "Desktop", tint = Color.White,
                    modifier = Modifier.size(19.dp).clickable { showStartMenu = false; showQuickTray = false }
                )
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Quay lại", tint = Color.White,
                    modifier = Modifier.size(22.dp).clickable {
                        if (showStartMenu || showQuickTray) {
                            showStartMenu = false
                            showQuickTray = false
                        } else {
                            FlipControlAccessibilityService.performBack()
                        }
                    }
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                IconButton(
                    onClick = { showQuickTray = false; showStartMenu = !showStartMenu },
                    modifier = Modifier.size(32.dp)
                ) { Icon(Icons.Outlined.Search, "Tìm kiếm", tint = Color.White, modifier = Modifier.size(19.dp)) }

                IconButton(
                    onClick = { showQuickTray = false; showStartMenu = !showStartMenu },
                    modifier = Modifier.size(32.dp)
                ) { Icon(Icons.Outlined.Apps, "Tất cả ứng dụng", tint = Color.White, modifier = Modifier.size(20.dp)) }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    items(taskbarActiveApps, key = { "tb_${it.packageName}" }) { app ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { launchOnMonitor(app) }
                                .padding(horizontal = 3.dp, vertical = 2.dp)
                        ) {
                            app.iconBitmap?.let {
                                Image(bitmap = it.asImageBitmap(), contentDescription = app.label, modifier = Modifier.size(26.dp).clip(RoundedCornerShape(7.dp)))
                            }
                            Spacer(Modifier.height(2.dp))
                            Box(
                                modifier = Modifier
                                    .width(12.dp)
                                    .height(2.dp)
                                    .clip(CircleShape)
                                    .background(if (runningApps.any { it.packageName == app.packageName }) Color(0xFF60A5FA) else Color.Transparent)
                            )
                        }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { showStartMenu = false; showQuickTray = !showQuickTray }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text("${toggleState.batteryTempC.toInt()}°C", fontSize = 11.sp, color = Color(0xFFE2E8F0))
                Icon(Icons.Outlined.Settings, "Cài đặt", tint = Color.White, modifier = Modifier.size(16.dp))
                Icon(Icons.Outlined.Keyboard, "Bàn phím", tint = Color.White, modifier = Modifier.size(16.dp))
                Icon(
                    if (toggleState.wifiConnected) Icons.Outlined.Wifi else Icons.Outlined.WifiOff,
                    "Wi-Fi", tint = Color.White, modifier = Modifier.size(16.dp)
                )
                Icon(Icons.AutoMirrored.Outlined.VolumeUp, "Âm lượng", tint = Color.White, modifier = Modifier.size(16.dp))
                if (notifications.isNotEmpty()) {
                    Icon(Icons.Outlined.Notifications, "Thông báo", tint = Color(0xFFFDE047), modifier = Modifier.size(16.dp))
                }
                Box(
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Color.White).padding(horizontal = 7.dp, vertical = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("${toggleState.batteryPercent}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF111827))
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(timeAndDate.first, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color.White, lineHeight = 13.sp)
                    Text(timeAndDate.second, fontSize = 10.sp, color = Color(0xFFCBD5E1), lineHeight = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun TrayQuickChip(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) Color(0xFF2563EB) else Color(0xFF1F2937))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
    }
}

private fun formatDexVietnameseClock(millis: Long): Pair<String, String> {
    val cal = Calendar.getInstance().apply { timeInMillis = millis }
    val hour24 = cal.get(Calendar.HOUR_OF_DAY)
    val minute = cal.get(Calendar.MINUTE)
    val amPm = if (hour24 < 12) "SA" else "CH"
    val hour12 = when {
        hour24 == 0 -> 12
        hour24 > 12 -> hour24 - 12
        else -> hour24
    }
    val timeText = "%d:%02d %s".format(hour12, minute, amPm)
    val dow = when (cal.get(Calendar.DAY_OF_WEEK)) {
        Calendar.SUNDAY -> "CN"
        Calendar.MONDAY -> "Thứ 2"
        Calendar.TUESDAY -> "Thứ 3"
        Calendar.WEDNESDAY -> "Thứ 4"
        Calendar.THURSDAY -> "Thứ 5"
        Calendar.FRIDAY -> "Thứ 6"
        Calendar.SATURDAY -> "Thứ 7"
        else -> ""
    }
    return timeText to "$dow, ${cal.get(Calendar.DAY_OF_MONTH)}/${cal.get(Calendar.MONTH) + 1}"
}
