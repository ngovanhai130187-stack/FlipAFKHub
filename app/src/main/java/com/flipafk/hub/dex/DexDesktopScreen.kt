package com.flipafk.hub.dex

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import com.flipafk.hub.service.AfkSessionState
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PixdeskNotificationListenerService
import kotlinx.coroutines.delay
import java.util.Calendar

/**
 * Giao diện Samsung DeX PC hoàn chỉnh trên Màn hình rời / TV (khớp Ảnh 1):
 * - Hình nền toàn màn hình HD (ảnh của người dùng hoặc nền DeX gradient)
 * - Hàng biểu tượng ứng dụng nổi ở giữa phía trên thanh tác vụ (tự chọn sẵn các app phổ biến trên Z Flip 5 + nút 9 chấm)
 * - Thanh Taskbar mờ chuẩn Samsung DeX PC:
 *     + Trái: III (Gần đây) | ○ (Desktop) | < (Quay lại)
 *     + Giữa: Tìm kiếm (🔍) | Menu 9 chấm (:::) | Các ứng dụng đang chạy / mở gần đây
 *     + Phải: Nhiệt độ (37°C) | Icon hệ thống (Chia màn, Cài đặt, Bàn phím, Wi-Fi, Âm lượng, Thông báo) | Viên pin trắng | Giờ SA/CH & Thứ/Ngày tiếng Việt
 * - Menu Start / Ngăn kéo toàn bộ ứng dụng Z Flip 5 mở thẳng lên màn hình rời (Toàn màn / Cửa sổ nổi / Nửa trái / Nửa phải)
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DexDesktopScreen(
    targetDisplayId: Int,
    appRepository: AppRepository,
    quickActions: QuickActionsController,
    afkState: AfkSessionState,
    onExitDesktop: () -> Unit
) {
    val context = LocalContext.current
    var settings by remember { mutableStateOf(appRepository.loadPixdeskSettings()) }
    var allApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var runningApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var toggleState by remember { mutableStateOf(quickActions.readState()) }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    var showStartMenu by remember { mutableStateOf(false) }
    var showQuickTray by remember { mutableStateOf(false) }
    var startQuery by remember { mutableStateOf("") }
    var launchPlacement by remember {
        mutableStateOf(
            if (settings.floatingWindowsEnabled) DexWindowPlacement.FLOATING else DexWindowPlacement.FULLSCREEN
        )
    }

    val notifications by PixdeskNotificationListenerService.notifications.collectAsState()

    val wallpaperPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val updated = settings.copy(customWallpaperUri = uri.toString())
            settings = updated
            appRepository.savePixdeskSettings(updated)
        }
    }

    LaunchedEffect(Unit) {
        allApps = appRepository.loadInstalledApps()
        while (true) {
            toggleState = quickActions.readState()
            nowMillis = System.currentTimeMillis()
            delay(4_000L)
        }
    }

    // Hình nền HD do người dùng chọn
    val customWallpaperBitmap = remember(settings.customWallpaperUri) {
        settings.customWallpaperUri?.let { uriStr ->
            runCatching {
                context.contentResolver.openInputStream(Uri.parse(uriStr))?.use { stream ->
                    BitmapFactory.decodeStream(stream)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }

    // Tự động chọn sẵn 7 app quen thuộc nhất trên máy Z Flip 5 để thanh Dock giữa LUÔN ĐẸP & ĐẦY ĐỦ như Ảnh 1!
    val centerDockApps = remember(allApps) {
        val pinned = allApps.filter { it.isPinned }
        if (pinned.size >= 4) {
            pinned.take(7)
        } else {
            val preferredKeywords = listOf(
                "gallery", "bộ sưu tập", "calendar", "lịch", "myfiles", "files", "file của bạn",
                "settings", "cài đặt", "youtube", "chrome", "google", "vending", "ch play", "zalo", "browser"
            )
            val autoPicked = allApps.filter { app ->
                val pkg = app.packageName.lowercase()
                val lbl = app.label.lowercase()
                preferredKeywords.any { kw -> pkg.contains(kw) || lbl.contains(kw) }
            }
            (pinned + autoPicked + allApps).distinctBy { it.packageName }.take(7)
        }
    }

    val taskbarActiveApps = remember(runningApps, centerDockApps) {
        if (runningApps.isNotEmpty()) runningApps.take(8) else centerDockApps.take(5)
    }

    fun launchOnMonitor(app: AppItem, placement: DexWindowPlacement = launchPlacement) {
        showStartMenu = false
        showQuickTray = false
        val ok = CoverAppLauncher.launchAppOnDesktop(
            context = context,
            packageName = app.packageName,
            targetDisplayId = targetDisplayId,
            placement = placement
        )
        if (ok) {
            runningApps = (listOf(app) + runningApps.filterNot { it.packageName == app.packageName }).take(8)
        }
    }

    val timeAndDate = remember(nowMillis) { formatDexVietnameseClock(nowMillis) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    listOf(
                        Color(settings.wallpaperPreset.topLeftHex),
                        Color(settings.wallpaperPreset.topRightHex),
                        Color(settings.wallpaperPreset.bottomLeftHex),
                        Color(settings.wallpaperPreset.bottomRightHex)
                    )
                )
            )
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null
            ) {
                // Nhấn ra khoảng trống desktop để đóng menu nổi
                showStartMenu = false
                showQuickTray = false
            }
    ) {
        // 1. Hình nền toàn màn hình (HD Crop giống hệt Ảnh 1)
        if (customWallpaperBitmap != null) {
            Image(
                bitmap = customWallpaperBitmap,
                contentDescription = "DeX Wallpaper",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            // Nền gradient Samsung DeX sâu & sang khi chưa chọn ảnh riêng
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(Color(0xFF1E3A5F), Color(0xFF0F172A), Color(0xFF060B16))
                        )
                    )
            )
        }

        // 2. Hàng biểu tượng ứng dụng nổi ở giữa phía trên thanh Taskbar (khớp Ảnh 1)
        if (!showStartMenu) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 66.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0x33000000))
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

                // Nút 9 chấm mở toàn bộ ứng dụng ở cuối hàng Dock giữa (khớp Ảnh 1)
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xCCFFFFFF))
                        .clickable {
                            showQuickTray = false
                            showStartMenu = !showStartMenu
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.Apps, "Tất cả ứng dụng", tint = Color(0xFF1E293B), modifier = Modifier.size(28.dp))
                }
            }
        }

        // 3. Menu Start / Ngăn kéo toàn bộ ứng dụng Z Flip 5 nổi trên màn hình rời
        AnimatedVisibility(
            visible = showStartMenu,
            enter = fadeIn(tween(180)) + slideInVertically(initialOffsetY = { it / 8 }),
            exit = fadeOut(tween(140)) + slideOutVertically(targetOffsetY = { it / 8 }),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 58.dp, start = 24.dp, end = 24.dp)
        ) {
            val filtered = remember(allApps, startQuery, settings.hiddenPackages) {
                allApps.filter { app ->
                    app.packageName !in settings.hiddenPackages &&
                        (startQuery.isBlank() || app.label.contains(startQuery, ignoreCase = true))
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth(0.84f)
                    .fillMaxHeight(0.72f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xEB111827))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(24.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Thanh tìm kiếm + Chọn kiểu mở cửa sổ (Toàn màn / Cửa sổ nổi / Nửa trái / Nửa phải)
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
                                Text("Tìm ứng dụng trên Galaxy Z Flip 5...", color = Color(0xFF9CA3AF), fontSize = 13.sp)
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

                    // Chọn kiểu cửa sổ mở trên màn rời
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

                // Lưới toàn bộ ứng dụng Z Flip 5
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 92.dp),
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

        // 4. Bảng Quick Tray nổi ở góc dưới phải (khi bấm đồng hồ / pin / cài đặt trên Taskbar)
        AnimatedVisibility(
            visible = showQuickTray,
            enter = fadeIn(tween(180)) + slideInVertically(initialOffsetY = { it / 6 }),
            exit = fadeOut(tween(140)) + slideOutVertically(targetOffsetY = { it / 6 }),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 58.dp)
        ) {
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
                            else "Pin ${toggleState.batteryPercent}% • ${toggleState.batteryTempC.toInt()}°C",
                            fontSize = 11.sp,
                            color = Color(0xFF93C5FD)
                        )
                    }
                    TextButton(onClick = onExitDesktop) {
                        Text("Thoát DeX", fontSize = 11.sp, color = Color(0xFFF87171))
                    }
                }

                // Tác vụ nhanh Wi-Fi / Bluetooth / Đèn pin / Dữ liệu
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TrayQuickChip("Wi-Fi", toggleState.wifiConnected, Modifier.weight(1f)) {
                        quickActions.toggleWifiDirect(onRefreshed = { toggleState = quickActions.readState() })
                    }
                    TrayQuickChip("Bluetooth", toggleState.bluetoothEnabled, Modifier.weight(1f)) {
                        quickActions.toggleBluetoothDirect(onRefreshed = { toggleState = quickActions.readState() })
                    }
                    TrayQuickChip("Dữ liệu", toggleState.mobileDataConnected, Modifier.weight(1f)) {
                        quickActions.toggleMobileDataDirect(onRefreshed = { toggleState = quickActions.readState() })
                    }
                }

                // Thanh kéo Âm lượng trực tiếp
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Outlined.VolumeUp, null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Slider(
                        value = toggleState.mediaVolumeFraction,
                        onValueChange = {
                            quickActions.setMediaVolumeFraction(it)
                            toggleState = quickActions.readState()
                        },
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                    )
                    Text("${(toggleState.mediaVolumeFraction * 100).toInt()}%", fontSize = 11.sp, color = Color.White)
                }

                // Nút Đổi hình nền Desktop ngay trên màn rời
                Button(
                    onClick = { wallpaperPicker.launch("image/*") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Outlined.Image, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Đổi hình nền Desktop từ Thư viện", fontSize = 12.sp)
                }
            }
        }

        // 5. THANH TASKBAR SAMSUNG DeX PC ĐẦY ĐỦ Ở CẠNH DƯỚI (KHỚP 100% ẢNH 1)
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(46.dp)
                .background(Color(0xB81E242E))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Cụm Trái: III (Gần đây), ○ (Desktop), < (Quay lại)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Icon(
                    Icons.Outlined.ViewWeek,
                    contentDescription = "Gần đây",
                    tint = Color.White,
                    modifier = Modifier
                        .size(20.dp)
                        .clickable { FlipControlAccessibilityService.performRecents() }
                )
                Icon(
                    Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = "Desktop",
                    tint = Color.White,
                    modifier = Modifier
                        .size(19.dp)
                        .clickable {
                            showStartMenu = false
                            showQuickTray = false
                        }
                )
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                    contentDescription = "Quay lại",
                    tint = Color.White,
                    modifier = Modifier
                        .size(22.dp)
                        .clickable {
                            if (showStartMenu || showQuickTray) {
                                showStartMenu = false
                                showQuickTray = false
                            } else {
                                FlipControlAccessibilityService.performBack()
                            }
                        }
                )
            }

            // Cụm Giữa: 🔍 (Tìm app) | ::: (Menu Start) | Các ứng dụng đang hoạt động trên màn hình rời
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                IconButton(
                    onClick = {
                        showQuickTray = false
                        showStartMenu = !showStartMenu
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(Icons.Outlined.Search, "Tìm kiếm", tint = Color.White, modifier = Modifier.size(19.dp))
                }

                IconButton(
                    onClick = {
                        showQuickTray = false
                        showStartMenu = !showStartMenu
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(Icons.Outlined.Apps, "Tất cả ứng dụng", tint = Color.White, modifier = Modifier.size(20.dp))
                }

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items(taskbarActiveApps, key = { "tb_${it.packageName}" }) { app ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { launchOnMonitor(app) }
                                .padding(horizontal = 3.dp, vertical = 2.dp)
                        ) {
                            app.iconBitmap?.let {
                                Image(
                                    bitmap = it.asImageBitmap(),
                                    contentDescription = app.label,
                                    modifier = Modifier.size(26.dp).clip(RoundedCornerShape(7.dp))
                                )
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

            // Cụm Phải (System Tray giống hệt Ảnh 1): 37°C | Icons | Pin trắng | Giờ & Ngày
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable {
                        showStartMenu = false
                        showQuickTray = !showQuickTray
                    }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "${toggleState.batteryTempC.toInt()}°C",
                    fontSize = 11.sp,
                    color = Color(0xFFE2E8F0)
                )
                Icon(Icons.Outlined.Settings, "Cài đặt", tint = Color.White, modifier = Modifier.size(16.dp))
                Icon(Icons.Outlined.Keyboard, "Bàn phím", tint = Color.White, modifier = Modifier.size(16.dp))
                Icon(
                    if (toggleState.wifiConnected) Icons.Outlined.Wifi else Icons.Outlined.WifiOff,
                    contentDescription = "Wi-Fi",
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Icon(Icons.AutoMirrored.Outlined.VolumeUp, "Âm lượng", tint = Color.White, modifier = Modifier.size(16.dp))

                // Thông báo
                if (notifications.isNotEmpty()) {
                    Icon(Icons.Outlined.Notifications, "Thông báo", tint = Color(0xFFFDE047), modifier = Modifier.size(16.dp))
                }

                // Viên pin trắng giống hệt Ảnh 1
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${toggleState.batteryPercent}",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF111827)
                    )
                }

                // Giờ SA/CH & Thứ/Ngày tiếng Việt 2 dòng giống hệt Ảnh 1
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = timeAndDate.first,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        lineHeight = 13.sp
                    )
                    Text(
                        text = timeAndDate.second,
                        fontSize = 10.sp,
                        color = Color(0xFFCBD5E1),
                        lineHeight = 12.sp
                    )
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
    val dateText = "$dow, ${cal.get(Calendar.DAY_OF_MONTH)}/${cal.get(Calendar.MONTH) + 1}"
    return timeText to dateText
}
