package com.flipafk.hub.dex

import android.media.AudioManager
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.PixdeskWallpaperPreset
import com.flipafk.hub.model.QuickToolId
import com.flipafk.hub.ui.pixdesk.HighContrastIconLabel
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PixdeskNotificationListenerService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

private data class DexComposeTile(
    val icon: ImageVector,
    val label: String,
    val active: Boolean,
    val onClick: () -> Unit
)

/**
 * Giao diện ONE UI 8 SAMSUNG DeX (Bản Jetpack Compose dùng cho TV phản chiếu Mirror / DexDesktopActivity):
 * Khớp 100% 5 ảnh mẫu:
 * - Taskbar đáy 3 vùng: [III ○ <] bên trái · [🔍 ⋮⋮⋮ App ghim | App mở có vạch trên đầu] chính giữa · [📷 🔊 💬 | Wi-Fi Pin viên thuốc 96 | Giờ/Ngày] bên phải
 * - Popup Finder Tìm kiếm căn giữa (Ảnh 1) + Ngăn kéo Ứng dụng 7–8 cột căn giữa có thanh Search ở đáy (Ảnh 2 & 5)
 * - Bảng Cài đặt nhanh One UI 8 góc dưới phải (Ảnh 4): 2 viên thuốc Wi-Fi & Bluetooth + Lưới icon tròn + Thanh âm lượng + Ngõ ra âm thanh + DPI/Taskbar + Trạng thái Chuột/Phím USB & Bluetooth!
 * - Hỗ trợ đầy đủ phím tắt bàn phím có dây USB Hub & Bluetooth (Win/Meta, Win+S, Alt+Tab, Esc, Enter).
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
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(appRepository, context) {
        DexPeripheralManager.start(context)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { appRepository.loadPixdeskSettings() }
        }
    }
    val settings by AppRepository.settingsFlow.collectAsState()
    val peripherals by DexPeripheralManager.state.collectAsState()
    val toggleState by QuickActionsController.stateFlow.collectAsState()
    val isFloatingKbOn by FlipControlAccessibilityService.floatingKeyboardActiveFlow.collectAsState()
    var allApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var runningApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    var showSearchPopup by remember { mutableStateOf(false) }
    var showAppsDrawer by remember { mutableStateOf(false) }
    var showQuickPanel by remember { mutableStateOf(false) }
    var showNotifPanel by remember { mutableStateOf(false) }
    var darkPopupTheme by remember { mutableStateOf(settings.wallpaperPreset.isDark) }
    var searchQuery by remember { mutableStateOf("") }
    var pinnedOnlyFilter by remember { mutableStateOf(false) }
    var launchPlacement by remember {
        mutableStateOf(if (settings.floatingWindowsEnabled) DexWindowPlacement.FLOATING else DexWindowPlacement.FULLSCREEN)
    }

    val notifications by PixdeskNotificationListenerService.notifications.collectAsState()

    fun updateSettings(next: PixdeskSettings) {
        appRepository.savePixdeskSettings(next)
        FlipControlAccessibilityService.syncCoverConfig()
    }

    fun hideAllPanels() {
        showSearchPopup = false
        showAppsDrawer = false
        showQuickPanel = false
        showNotifPanel = false
    }

    LaunchedEffect(externalRefreshTick) {
        if (externalRefreshTick > 0) appRepository.loadPixdeskSettings()
    }

    val compatRev by DexAppCompatibilityFilter.revisionFlow.collectAsState()
    LaunchedEffect(lifecycleOwner, targetDisplayId, compatRev) {
        val raw = appRepository.loadInstalledApps()
        allApps = if (targetDisplayId != android.view.Display.DEFAULT_DISPLAY) {
            DexAppCompatibilityFilter.filterAppsForExternalDex(
                context = context,
                apps = raw,
                externalDisplayId = targetDisplayId,
                hiddenPackages = settings.hiddenPackages
            )
        } else raw
        quickActions.readStateAsync()
        nowMillis = System.currentTimeMillis()
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(60_000L)
                nowMillis = System.currentTimeMillis()
                quickActions.readStateAsync()
            }
        }
    }

    val customWallpaperBitmap by produceState<ImageBitmap?>(initialValue = null, settings.customWallpaperUri) {
        value = appRepository.loadSampledWallpaper(settings.customWallpaperUri, maxDimPx = 1920)?.asImageBitmap()
    }

    val visibleAllApps = remember(allApps, settings.hiddenPackages) {
        allApps.filterNot { it.packageName in settings.hiddenPackages }
    }

    val pinnedApps = remember(visibleAllApps) {
        val pinned = visibleAllApps.filter { it.isPinned }
        if (pinned.size >= 5) pinned.take(7)
        else {
            val kw = listOf("dialer", "phone", "gallery", "bộ sưu tập", "internet", "chrome", "camera", "settings", "cài đặt", "vending", "youtube")
            val auto = visibleAllApps.filter { a ->
                val p = a.packageName.lowercase()
                val l = a.label.lowercase()
                kw.any { p.contains(it) || l.contains(it) }
            }
            (pinned + auto + visibleAllApps).distinctBy { it.packageName }.take(7)
        }
    }

    fun launchOnMonitor(app: AppItem, placement: DexWindowPlacement = launchPlacement) {
        hideAllPanels()
        searchQuery = ""
        if (targetDisplayId != android.view.Display.DEFAULT_DISPLAY) {
            CoverAppLauncher.launchAppIndependentOnDex(
                context = context,
                packageName = app.packageName,
                externalDisplayId = targetDisplayId,
                placement = placement,
                activityName = app.activityName
            ) { res ->
                if (res.launched && res.landedOnTargetDisplay) {
                    runningApps = (listOf(app) + runningApps.filterNot { it.packageName == app.packageName }).take(8)
                    if (isRunningInPresentation) onBeforeLaunchApp()
                } else {
                    Toast.makeText(
                        context,
                        res.message ?: "Không mở được độc lập ${app.label} trên màn DeX",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            return
        }
        val res = CoverAppLauncher.launchAppDetailed(
            context = context,
            packageName = app.packageName,
            targetDisplayId = targetDisplayId,
            placement = placement,
            activityName = app.activityName,
            allowFallbackToPhone = targetDisplayId == android.view.Display.DEFAULT_DISPLAY
        )
        if (res.launched) {
            runningApps = (listOf(app) + runningApps.filterNot { it.packageName == app.packageName }).take(8)
        } else {
            Toast.makeText(context, res.message ?: "Không mở được ${app.label}", Toast.LENGTH_SHORT).show()
        }
    }

    val clockMeta = remember(nowMillis) { formatOneUi8DexClock(nowMillis) }
    val baseDensity = LocalDensity.current
    val dexDensity = remember(baseDensity, settings.desktopDpi) {
        val factor = (settings.desktopDpi / 240f).coerceIn(0.70f, 1.45f)
        Density(density = baseDensity.density * factor, fontScale = baseDensity.fontScale)
    }
    val taskScale = (settings.taskScalePercent / 100f).coerceIn(0.75f, 1.35f)
    val iconDp = (58f * (settings.iconScalePercent / 100f)).coerceIn(40f, 88f).dp
    val iconLabelSp = (11.5f + (settings.iconScalePercent - 80) * 0.032f).coerceIn(11f, 14.5f).sp
    var editingDexTools by remember { mutableStateOf(false) }

    val bgBrush = remember(settings.wallpaperPreset) {
        val wp = settings.wallpaperPreset
        if (wp == PixdeskWallpaperPreset.AMOLED_PURE || wp == PixdeskWallpaperPreset.APPLLAMA_OBSIDIAN) {
            Brush.linearGradient(listOf(Color(0xFF060914), Color(0xFF0F1D3D), Color(0xFF0B253B), Color(0xFF171230)))
        } else {
            Brush.linearGradient(listOf(Color(wp.topLeftHex), Color(wp.topRightHex), Color(wp.bottomLeftHex), Color(wp.bottomRightHex)))
        }
    }

    val sheetBg = if (darkPopupTheme) Color(0xF41E2024) else Color(0xF2E4E6EB)
    val sheetBorder = if (darkPopupTheme) Color(0x2EFFFFFF) else Color(0x1F000000)
    val innerCardBg = if (darkPopupTheme) Color(0xFF2A2D33) else Color(0xFFF3F4F6)
    val searchFieldBg = if (darkPopupTheme) Color(0xFF343840) else Color.White
    val sheetPrimaryText = if (darkPopupTheme) Color.White else Color(0xFF111827)
    val sheetSubText = if (darkPopupTheme) Color(0xFF9CA3AF) else Color(0xFF6B7280)

    CompositionLocalProvider(LocalDensity provides dexDensity) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(bgBrush)
                .onPreviewKeyEvent { keyEv ->
                    if (keyEv.type == KeyEventType.KeyDown) {
                        when {
                            keyEv.key == Key.MetaLeft || keyEv.key == Key.MetaRight -> {
                                val next = !showAppsDrawer
                                hideAllPanels()
                                showAppsDrawer = next
                                true
                            }
                            keyEv.key == Key.Search || (keyEv.key == Key.S && keyEv.isMetaPressed) || (keyEv.key == Key.F && keyEv.isCtrlPressed) -> {
                                val next = !showSearchPopup
                                hideAllPanels()
                                showSearchPopup = next
                                true
                            }
                            keyEv.key == Key.D && keyEv.isMetaPressed -> {
                                hideAllPanels()
                                true
                            }
                            keyEv.key == Key.Tab && keyEv.isAltPressed -> {
                                FlipControlAccessibilityService.performRecents(targetDisplayId)
                                true
                            }
                            keyEv.key == Key.Escape -> {
                                if (showSearchPopup || showAppsDrawer || showQuickPanel || showNotifPanel) {
                                    hideAllPanels()
                                    true
                                } else {
                                    false
                                }
                            }
                            else -> false
                        }
                    } else false
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { hideAllPanels() }
        ) {
            // 1. Hình nền toàn màn hình
            if (customWallpaperBitmap != null) {
                Image(
                    bitmap = customWallpaperBitmap!!,
                    contentDescription = "DeX Wallpaper",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // 2. Huy hiệu Chuột / Bàn phím USB Hub hoặc Bluetooth đang kết nối (tối giản góc trên phải)
            if (peripherals.hasAnyExternalInput) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 16.dp, end = 18.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xB816181D))
                        .border(1.dp, Color(0x2BFFFFFF), RoundedCornerShape(18.dp))
                        .clickable {
                            hideAllPanels()
                            showQuickPanel = true
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Outlined.Mouse, null, Modifier.size(14.dp), tint = Color(0xFF93C5FD))
                    Text(peripherals.shortSummaryVi(), fontSize = 11.sp, color = Color(0xFFE2E8F0), fontWeight = FontWeight.Medium)
                }
            }

            // 3. Lưới ứng dụng Desktop 60dp + Widget Đồng hồ Kính lỏng chuẩn Samsung Galaxy S24 Ultra One UI 9!
            val desktopShortcuts = remember(visibleAllApps, pinnedApps) {
                (pinnedApps + visibleAllApps).distinctBy { it.packageName }.take(12)
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 26.dp, top = 24.dp, bottom = (78f * taskScale).dp)
                    .width(356.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(desktopShortcuts, key = { "s24_desk_${it.packageName}" }) { app ->
                    val bmp = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0x2A0F182D))
                            .border(0.8.dp, Color(0x32FFFFFF), RoundedCornerShape(20.dp))
                            .clickable { launchOnMonitor(app) }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(60.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color(0x2EFFFFFF))
                                .border(0.8.dp, Color(0x42FFFFFF), RoundedCornerShape(18.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            bmp?.let {
                                Image(bitmap = it, contentDescription = app.label, contentScale = ContentScale.Fit, modifier = Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)))
                            }
                        }
                        Text(
                            text = app.label,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = TextStyle(shadow = Shadow(Color(0xE6000000), Offset(0f, 1.5f), 4f))
                        )
                    }
                }
            }

            // Widget Đồng hồ & Điều khiển nhanh Samsung Galaxy S24 Ultra góc trên phải
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 24.dp, end = 26.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xB80F182D), Color(0xCC080E1C))))
                    .border(1.dp, Color(0x58FFFFFF), RoundedCornerShape(26.dp))
                    .clickable { hideAllPanels(); showQuickPanel = true }
                    .padding(horizontal = 22.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.End
            ) {
                Text("SAMSUNG DeX · S24 ULTRA", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF7DD3FC), letterSpacing = 1.5.sp)
                Text(clockMeta.time24, fontSize = 46.sp, fontWeight = FontWeight.Light, color = Color.White)
                Text("${clockMeta.shortDate} · Display #$targetDisplayId", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = Color(0xFFE2E8F0))
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier.clip(RoundedCornerShape(13.dp)).background(Color(0x38FFFFFF)).border(0.8.dp, Color(0x48FFFFFF), RoundedCornerShape(13.dp))
                            .clickable { hideAllPanels(); showAppsDrawer = true }.padding(horizontal = 11.dp, vertical = 5.dp)
                    ) { Text("⊞ Ứng dụng", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White) }
                    Box(
                        modifier = Modifier.clip(RoundedCornerShape(13.dp)).background(Color(0x38FFFFFF)).border(0.8.dp, Color(0x48FFFFFF), RoundedCornerShape(13.dp))
                            .clickable { hideAllPanels(); showQuickPanel = true }.padding(horizontal = 11.dp, vertical = 5.dp)
                    ) { Text("⚙ Bảng nhanh", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White) }
                }
            }

            // 4. POPUP TÌM KIẾM FINDER ONE UI 9 CĂN GIỮA
            AnimatedVisibility(
                visible = showSearchPopup,
                enter = fadeIn(tween(150)) + slideInVertically(initialOffsetY = { it / 10 }),
                exit = fadeOut(tween(110)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = (56f * taskScale).dp, start = 16.dp, end = 16.dp)
            ) {
                val matched = remember(visibleAllApps, searchQuery) {
                    if (searchQuery.isBlank()) pinnedApps.take(8)
                    else visibleAllApps.filter { it.label.contains(searchQuery, ignoreCase = true) }.take(8)
                }
                Column(
                    modifier = Modifier
                        .widthIn(min = 340.dp, max = 520.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .background(sheetBg)
                        .border(1.dp, sheetBorder, RoundedCornerShape(28.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(innerCardBg)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Tìm kiếm ứng dụng, cài đặt và tệp trên thiết bị.", fontSize = 11.5.sp, color = sheetPrimaryText, modifier = Modifier.weight(1f))
                        Text(
                            "Đóng",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = sheetPrimaryText,
                            modifier = Modifier.clickable { showSearchPopup = false }.padding(start = 10.dp)
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(innerCardBg)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            if (searchQuery.isBlank()) "Ứng dụng đề xuất" else "Kết quả cho \"$searchQuery\"",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = sheetPrimaryText
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(matched, key = { "sug_${it.packageName}" }) { app ->
                                val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                                Column(
                                    modifier = Modifier
                                        .width(56.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { launchOnMonitor(app) }
                                        .padding(vertical = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    cachedImg?.let {
                                        Image(bitmap = it, contentDescription = app.label, modifier = Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)))
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    Text(app.label, fontSize = 9.5.sp, color = sheetPrimaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(innerCardBg)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Chủ đề cài đặt nhanh", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = sheetPrimaryText)
                        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OneUi8TopicChip("Chế độ tối", darkPopupTheme, sheetPrimaryText) { darkPopupTheme = !darkPopupTheme }
                            OneUi8TopicChip("DPI & Giao diện", darkPopupTheme, sheetPrimaryText) { showSearchPopup = false; showQuickPanel = true }
                            OneUi8TopicChip("Chuột/Phím BT", darkPopupTheme, sheetPrimaryText) { quickActions.openBluetoothDetail() }
                            OneUi8TopicChip("Hình nền DeX", darkPopupTheme, sheetPrimaryText) {
                                if (onPickWallpaper != null) onPickWallpaper()
                                else {
                                    val list = PixdeskWallpaperPreset.entries
                                    val next = list[(list.indexOf(settings.wallpaperPreset) + 1) % list.size]
                                    updateSettings(settings.copy(wallpaperPreset = next, customWallpaperUri = null))
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                            .clip(CircleShape)
                            .background(searchFieldBg)
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Outlined.Search, null, tint = sheetSubText, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(8.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            if (searchQuery.isEmpty()) Text("Tìm kiếm...", color = sheetSubText, fontSize = 13.sp)
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = sheetPrimaryText, fontSize = 13.sp),
                                cursorBrush = SolidColor(sheetPrimaryText),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(22.dp)) {
                                Icon(Icons.Outlined.Close, null, tint = sheetSubText, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                }
            }

            // 5. NGĂN KÉO ỨNG DỤNG CĂN GIỮA ONE UI 8 (KHỚP ẢNH MẪU 2 & 5!)
            AnimatedVisibility(
                visible = showAppsDrawer,
                enter = fadeIn(tween(150)) + slideInVertically(initialOffsetY = { it / 10 }),
                exit = fadeOut(tween(110)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = (56f * taskScale).dp, start = 16.dp, end = 16.dp)
            ) {
                val filtered = remember(visibleAllApps, searchQuery, pinnedOnlyFilter) {
                    visibleAllApps.filter { app ->
                        (!pinnedOnlyFilter || app.isPinned) &&
                            (searchQuery.isBlank() || app.label.contains(searchQuery, ignoreCase = true))
                    }
                }

                Column(
                    modifier = Modifier
                        .widthIn(min = 360.dp, max = 600.dp)
                        .fillMaxHeight(0.74f)
                        .clip(RoundedCornerShape(28.dp))
                        .background(sheetBg)
                        .border(1.dp, sheetBorder, RoundedCornerShape(28.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(
                                modifier = Modifier.clickable { pinnedOnlyFilter = false },
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text("Cá nhân", fontSize = 13.sp, fontWeight = if (!pinnedOnlyFilter) FontWeight.Bold else FontWeight.Normal, color = if (!pinnedOnlyFilter) sheetPrimaryText else sheetSubText)
                                Spacer(Modifier.height(3.dp))
                                Box(Modifier.width(if (!pinnedOnlyFilter) 36.dp else 0.dp).height(2.dp).background(sheetPrimaryText))
                            }
                            Column(
                                modifier = Modifier.clickable { pinnedOnlyFilter = true },
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text("Đã ghim", fontSize = 13.sp, fontWeight = if (pinnedOnlyFilter) FontWeight.Bold else FontWeight.Normal, color = if (pinnedOnlyFilter) sheetPrimaryText else sheetSubText)
                                Spacer(Modifier.height(3.dp))
                                Box(Modifier.width(if (pinnedOnlyFilter) 36.dp else 0.dp).height(2.dp).background(sheetPrimaryText))
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            DexWindowPlacement.entries.forEach { mode ->
                                val active = launchPlacement == mode
                                val shortName = when (mode) {
                                    DexWindowPlacement.FULLSCREEN -> "Toàn màn"
                                    DexWindowPlacement.FLOATING -> "Cửa sổ"
                                    DexWindowPlacement.LEFT_HALF -> "Trái"
                                    DexWindowPlacement.RIGHT_HALF -> "Phải"
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (active) Color(0xFF2563EB) else Color(0xFF334155))
                                        .clickable { launchPlacement = mode }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(shortName, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }

                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = (iconDp + 24.dp).coerceAtLeast(66.dp)),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(filtered, key = { "oneui9_grid_${it.packageName}" }) { app ->
                            val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                            Column(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.Transparent)
                                    .clickable { launchOnMonitor(app) }
                                    .padding(4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                cachedImg?.let {
                                    Image(bitmap = it, contentDescription = app.label, contentScale = ContentScale.Fit, modifier = Modifier.size(iconDp))
                                }
                                Spacer(Modifier.height(5.dp))
                                HighContrastIconLabel(text = app.label, fontSize = iconLabelSp)
                            }
                        }
                    }

                    // Ô Search nằm ngay đáy ngăn kéo (khớp Ảnh mẫu 2 & 5!)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp)
                            .clip(CircleShape)
                            .background(searchFieldBg)
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Outlined.Search, null, tint = sheetSubText, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            if (searchQuery.isEmpty()) Text("Tìm kiếm...", color = sheetSubText, fontSize = 12.sp)
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = sheetPrimaryText, fontSize = 12.sp),
                                cursorBrush = SolidColor(sheetPrimaryText),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            // 6. BẢNG CÀI ĐẶT NHANH ONE UI 8 GÓC DƯỚI PHẢI (KHỚP ẢNH MẪU 4!)
            AnimatedVisibility(
                visible = showQuickPanel,
                enter = fadeIn(tween(150)),
                exit = fadeOut(tween(110)),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 14.dp, bottom = (56f * taskScale).dp)
            ) {
                Column(
                    modifier = Modifier
                        .width(336.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .background(Color(0xF51C1E22))
                        .border(1.dp, Color(0x2AFFFFFF), RoundedCornerShape(28.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 2 viên thuốc lớn Wi-Fi & Bluetooth
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OneUi8WidePillToggle(
                            icon = Icons.Outlined.Wifi,
                            title = "Wi-Fi",
                            subtitle = if (toggleState.wifiConnected) "Đã kết nối" else "Đang tắt",
                            active = toggleState.wifiConnected,
                            modifier = Modifier.weight(1f)
                        ) { quickActions.toggleWifiDirect() }

                        val btCount = peripherals.btMouseNames.size + peripherals.btKeyboardNames.size
                        OneUi8WidePillToggle(
                            icon = Icons.Outlined.Bluetooth,
                            title = "Bluetooth",
                            subtitle = when {
                                btCount > 0 -> "$btCount chuột/phím"
                                toggleState.bluetoothEnabled -> "Đang bật"
                                else -> "Đang tắt"
                            },
                            active = toggleState.bluetoothEnabled,
                            modifier = Modifier.weight(1f)
                        ) { quickActions.toggleBluetoothDirect() }
                    }

                    // Khối lưới nút tròn TUỲ CHỈNH THÊM / BỚT công cụ One UI 9
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color(0xFF26292E))
                            .padding(vertical = 8.dp, horizontal = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Công cụ DeX", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF9CA3AF))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (editingDexTools) Color(0xFF2563EB) else Color(0xFF333842))
                                    .clickable { editingDexTools = !editingDexTools }
                                    .padding(horizontal = 9.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    if (editingDexTools) "Xong ✓" else "+ / − Công cụ",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }

                        if (editingDexTools) {
                            val editable = QuickToolId.entries.filter {
                                it != QuickToolId.WIFI && it != QuickToolId.BLUETOOTH && it != QuickToolId.INNER_LOCK && it != QuickToolId.VIRTUAL_NAV && it != QuickToolId.WIRELESS_ADB
                            }
                            editable.chunked(3).forEach { r ->
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    r.forEach { t ->
                                        val en = t.id in settings.dexPanelToolIds
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (en) Color(0xFFF59E0B) else Color(0xFF363A42))
                                                .clickable {
                                                    val cur = settings.dexPanelToolIds.toMutableList()
                                                    if (en) {
                                                        if (cur.size > 3) cur.remove(t.id)
                                                    } else cur.add(t.id)
                                                    updateSettings(settings.copy(dexPanelToolIds = cur))
                                                }
                                                .padding(vertical = 5.dp, horizontal = 4.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                "${if (en) "✓ " else "+ "}${t.shortLabel}",
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (en) Color(0xFF111827) else Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    repeat(3 - r.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }

                        val dexTiles = buildList {
                            settings.dexPanelToolIds.filter { it != QuickToolId.WIFI.id && it != QuickToolId.BLUETOOTH.id }.forEach { id ->
                                when (id) {
                                    QuickToolId.SOUND.id -> add(DexComposeTile(Icons.AutoMirrored.Outlined.VolumeUp, "Âm thanh", toggleState.ringerMode == AudioManager.RINGER_MODE_NORMAL) { quickActions.cycleSoundMode() })
                                    QuickToolId.MOBILE_DATA.id -> add(DexComposeTile(Icons.Outlined.SwapVert, "Dữ liệu", toggleState.mobileDataConnected) { quickActions.toggleMobileDataDirect() })
                                    QuickToolId.HOTSPOT.id -> add(DexComposeTile(Icons.Outlined.WifiTethering, "Điểm phát", toggleState.hotspotEnabled) { quickActions.toggleHotspotDirect() })
                                    QuickToolId.FLASHLIGHT.id -> add(DexComposeTile(Icons.Outlined.FlashlightOn, "Đèn pin", toggleState.flashlightOn) { quickActions.toggleFlashlight() })
                                    QuickToolId.DND.id -> add(DexComposeTile(Icons.Outlined.DoNotDisturbOn, "K.làm phiền", toggleState.dndEnabled) { quickActions.toggleDnd() })
                                    QuickToolId.LOCATION.id -> add(DexComposeTile(Icons.Outlined.LocationOn, "Vị trí", toggleState.locationEnabled) { quickActions.toggleLocationDirect() })
                                    QuickToolId.AIRPLANE.id -> add(DexComposeTile(Icons.Outlined.AirplanemodeActive, "Máy bay", toggleState.airplaneModeOn) { quickActions.toggleAirplaneDirect() })
                                    QuickToolId.POWER_SAVE.id -> add(DexComposeTile(Icons.Outlined.BatterySaver, "T.kiệm pin", toggleState.powerSaveEnabled) { quickActions.togglePowerSavingDirect() })
                                    QuickToolId.NFC.id -> add(DexComposeTile(Icons.Outlined.Nfc, "NFC", toggleState.nfcEnabled) { quickActions.toggleNfcDirect() })
                                    QuickToolId.DARK_MODE.id -> add(DexComposeTile(Icons.Outlined.DarkMode, "Chế độ tối", darkPopupTheme) { darkPopupTheme = !darkPopupTheme })
                                    QuickToolId.SCREENSHOT.id -> add(DexComposeTile(Icons.Outlined.Screenshot, "Chụp màn", false) { hideAllPanels(); FlipControlAccessibilityService.performTakeScreenshot() })
                                    QuickToolId.LOCK_SCREEN.id -> add(DexComposeTile(Icons.Outlined.PowerSettingsNew, "Khoá màn", false) { hideAllPanels(); FlipControlAccessibilityService.performLockScreen() })
                                    QuickToolId.AUTO_ROTATE.id -> add(DexComposeTile(Icons.Outlined.ScreenRotation, "Tự xoay", toggleState.autoRotateEnabled) { quickActions.toggleAutoRotate() })
                                    QuickToolId.FLOATING_KB.id -> add(DexComposeTile(Icons.Outlined.Keyboard, "Phím ảo", isFloatingKbOn) { FlipControlAccessibilityService.toggleFloatingKeyboard(targetDisplayId) })
                                    QuickToolId.KB_LANG.id -> add(DexComposeTile(Icons.Outlined.Translate, if (settings.keyboardVietnameseTelex) "VI Telex" else "EN", settings.keyboardVietnameseTelex) { updateSettings(settings.copy(keyboardVietnameseTelex = !settings.keyboardVietnameseTelex)) })
                                }
                            }
                            add(DexComposeTile(Icons.Outlined.DesktopWindows, "Thoát DeX", true) { hideAllPanels(); onExitDesktop() })
                        }

                        dexTiles.chunked(4).forEach { rowTiles ->
                            Row(modifier = Modifier.fillMaxWidth()) {
                                rowTiles.forEach { t ->
                                    OneUi8CircleQsTile(t.icon, t.label, t.active, Modifier.weight(1f), t.onClick)
                                }
                                repeat(4 - rowTiles.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }

                    // Chỉnh Âm lượng, DPI & Cỡ Icon bằng nút Tăng/Giảm (− / +) siêu gọn!
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(Color(0xFF26292E))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Âm lượng", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFE5E7EB))
                            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(34.dp).clip(CircleShape).background(Color(0xFF3A3F49)).clickable { quickActions.setMediaVolumeFraction((toggleState.mediaVolumeFraction - 0.1f).coerceIn(0f, 1f)) }, contentAlignment = Alignment.Center) { Text("−", fontSize = 17.sp, color = Color.White, fontWeight = FontWeight.Bold) }
                                Text("${(toggleState.mediaVolumeFraction * 100).toInt()}%", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.widthIn(min = 40.dp), textAlign = TextAlign.Center)
                                Box(Modifier.size(34.dp).clip(CircleShape).background(Color(0xFF3A3F49)).clickable { quickActions.setMediaVolumeFraction((toggleState.mediaVolumeFraction + 0.1f).coerceIn(0f, 1f)) }, contentAlignment = Alignment.Center) { Text("+", fontSize = 17.sp, color = Color.White, fontWeight = FontWeight.Bold) }
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("DPI màn rời", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFE5E7EB))
                            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(34.dp).clip(CircleShape).background(Color(0xFF3A3F49)).clickable {
                                    val nextDpi = (settings.desktopDpi - 16).coerceIn(160, 360)
                                    updateSettings(settings.copy(desktopDpi = nextDpi))
                                    WirelessAdbEngine.applyDisplayDensityAsync(targetDisplayId, nextDpi)
                                }, contentAlignment = Alignment.Center) { Text("−", fontSize = 17.sp, color = Color.White, fontWeight = FontWeight.Bold) }
                                Text("${settings.desktopDpi}", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.widthIn(min = 40.dp), textAlign = TextAlign.Center)
                                Box(Modifier.size(34.dp).clip(CircleShape).background(Color(0xFF3A3F49)).clickable {
                                    val nextDpi = (settings.desktopDpi + 16).coerceIn(160, 360)
                                    updateSettings(settings.copy(desktopDpi = nextDpi))
                                    WirelessAdbEngine.applyDisplayDensityAsync(targetDisplayId, nextDpi)
                                }, contentAlignment = Alignment.Center) { Text("+", fontSize = 17.sp, color = Color.White, fontWeight = FontWeight.Bold) }
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Cỡ Icon", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFE5E7EB))
                            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(34.dp).clip(CircleShape).background(Color(0xFF3A3F49)).clickable { updateSettings(settings.copy(iconScalePercent = (settings.iconScalePercent - 10).coerceIn(50, 160))) }, contentAlignment = Alignment.Center) { Text("−", fontSize = 17.sp, color = Color.White, fontWeight = FontWeight.Bold) }
                                Text("${settings.iconScalePercent}%", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.widthIn(min = 40.dp), textAlign = TextAlign.Center)
                                Box(Modifier.size(34.dp).clip(CircleShape).background(Color(0xFF3A3F49)).clickable { updateSettings(settings.copy(iconScalePercent = (settings.iconScalePercent + 10).coerceIn(50, 160))) }, contentAlignment = Alignment.Center) { Text("+", fontSize = 17.sp, color = Color.White, fontWeight = FontWeight.Bold) }
                            }
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color(0xFF2A2D33))
                                .clickable { quickActions.openSoundOutputSettings() }
                                .padding(vertical = 9.dp, horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) { Text("Ngõ ra âm thanh", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1) }

                        Box(
                            modifier = Modifier
                                .weight(1.15f)
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color(0xFF2A2D33))
                                .clickable { quickActions.openBluetoothDetail() }
                                .padding(vertical = 9.dp, horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) { Text(peripherals.shortSummaryVi(), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF93C5FD), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }

            // 7. BẢNG THÔNG BÁO GÓC DƯỚI PHẢI
            AnimatedVisibility(
                visible = showNotifPanel,
                enter = fadeIn(tween(150)),
                exit = fadeOut(tween(110)),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 14.dp, bottom = (56f * taskScale).dp)
            ) {
                Column(
                    modifier = Modifier
                        .width(320.dp)
                        .heightIn(max = 360.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(Color(0xF51C1E22))
                        .border(1.dp, Color(0x2AFFFFFF), RoundedCornerShape(26.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Thông báo (${notifications.size})", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        if (notifications.isNotEmpty()) {
                            Text(
                                "Xoá tất cả",
                                fontSize = 11.sp,
                                color = Color(0xFF93C5FD),
                                modifier = Modifier.clickable { PixdeskNotificationListenerService.dismissAllNotifications() }
                            )
                        }
                    }
                    if (notifications.isEmpty()) {
                        Text("Không có thông báo mới", fontSize = 12.sp, color = Color(0xFF9CA3AF), modifier = Modifier.padding(vertical = 24.dp))
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(notifications.take(10), key = { it.key }) { n ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color(0xFF2A2D33))
                                        .clickable { PixdeskNotificationListenerService.dismissNotification(n.key) }
                                        .padding(10.dp)
                                ) {
                                    Text("${n.appName} · ${n.title}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (n.text.isNotBlank()) {
                                        Text(n.text, fontSize = 10.sp, color = Color(0xFFCBD5E1), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 8. THANH TASKBAR SAMSUNG GALAXY S24 ULTRA (ONE UI 9 LIQUID GLASS)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .height((58f * taskScale).dp)
                    .clip(RoundedCornerShape((22f * taskScale).dp))
                    .background(Brush.verticalGradient(listOf(Color(0xEB0E1628), Color(0xF5070B16))))
                    .border(1.dp, Color(0x58FFFFFF), RoundedCornerShape((22f * taskScale).dp))
                    .padding(horizontal = 14.dp)
            ) {
                // BÊN TRÁI: Cụm điều hướng III ○ <
                Row(
                    modifier = Modifier.align(Alignment.CenterStart),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Outlined.ViewWeek, "Gần đây", tint = Color.White, modifier = Modifier.size((17f * taskScale).dp).clickable { FlipControlAccessibilityService.performRecents(targetDisplayId) })
                    Icon(Icons.Outlined.RadioButtonUnchecked, "Desktop", tint = Color.White, modifier = Modifier.size((16f * taskScale).dp).clickable { hideAllPanels() })
                    Icon(
                        Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                        "Quay lại",
                        tint = Color.White,
                        modifier = Modifier.size((19f * taskScale).dp).clickable {
                            if (showSearchPopup || showAppsDrawer || showQuickPanel || showNotifPanel) hideAllPanels()
                            else FlipControlAccessibilityService.performBack(targetDisplayId)
                        }
                    )
                }

                // CHÍNH GIỮA: [🔍] [⋮⋮⋮ 9 chấm] [App ghim | App mở có vạch trên đầu]
                val pinnedTop = remember(pinnedApps) { pinnedApps.take(5) }
                val pinnedSet = remember(pinnedTop) { pinnedTop.map { it.packageName }.toSet() }
                val extraRunning = remember(runningApps, pinnedSet) { runningApps.filterNot { it.packageName in pinnedSet }.take(4) }

                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = {
                            val next = !showSearchPopup
                            hideAllPanels()
                            showSearchPopup = next
                        },
                        modifier = Modifier.size((32f * taskScale).dp)
                    ) { Icon(Icons.Outlined.Search, "Tìm kiếm", tint = Color.White, modifier = Modifier.size((18f * taskScale).dp)) }

                    Box(
                        modifier = Modifier
                            .size((32f * taskScale).dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (showAppsDrawer) Color(0x2BFFFFFF) else Color.Transparent)
                            .clickable {
                                val next = !showAppsDrawer
                                hideAllPanels()
                                showAppsDrawer = next
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(modifier = Modifier.size((16f * taskScale).dp)) {
                            val step = size.width / 3f
                            val r = size.width * 0.09f
                            for (row in 0..2) {
                                for (col in 0..2) {
                                    drawCircle(Color.White, r, Offset(step * (col + 0.5f), step * (row + 0.5f)))
                                }
                            }
                        }
                    }

                    pinnedTop.forEach { app ->
                        val isRun = runningApps.any { it.packageName == app.packageName }
                        OneUi8TaskbarAppIcon(app, isRun, taskScale) { launchOnMonitor(app) }
                    }

                    if (extraRunning.isNotEmpty()) {
                        Box(Modifier.width(1.dp).height((18f * taskScale).dp).background(Color(0x33FFFFFF)))
                        extraRunning.forEach { app ->
                            OneUi8TaskbarAppIcon(app, true, taskScale) { launchOnMonitor(app) }
                        }
                    }
                }

                // BÊN PHẢI: [Chụp màn] [Loa] [Thông báo] | [Wi-Fi Pin viên thuốc 96] | [Giờ / Ngày]
                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Outlined.AspectRatio, "Chụp màn hình", tint = Color.White,
                        modifier = Modifier.size((16f * taskScale).dp).clickable {
                            hideAllPanels()
                            FlipControlAccessibilityService.performTakeScreenshot()
                        }
                    )
                    Icon(
                        Icons.Outlined.Keyboard, "Bàn phím ảo EN/VI Telex",
                        tint = if (isFloatingKbOn) Color(0xFF60A5FA) else Color.White,
                        modifier = Modifier.size((16f * taskScale).dp).clickable {
                            FlipControlAccessibilityService.toggleFloatingKeyboard(targetDisplayId)
                        }
                    )
                    Icon(
                        Icons.AutoMirrored.Outlined.VolumeUp, "Âm lượng", tint = Color.White,
                        modifier = Modifier.size((16f * taskScale).dp).clickable {
                            val next = !showQuickPanel
                            hideAllPanels()
                            showQuickPanel = next
                        }
                    )
                    Icon(
                        if (notifications.isNotEmpty()) Icons.Outlined.NotificationsActive else Icons.Outlined.Notifications,
                        "Thông báo",
                        tint = if (notifications.isNotEmpty()) Color(0xFF60A5FA) else Color.White,
                        modifier = Modifier.size((16f * taskScale).dp).clickable {
                            val next = !showNotifPanel
                            hideAllPanels()
                            showNotifPanel = next
                        }
                    )

                    Box(Modifier.width(1.dp).height((18f * taskScale).dp).background(Color(0x2EFFFFFF)))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.clickable {
                            val next = !showQuickPanel
                            hideAllPanels()
                            showQuickPanel = next
                        }
                    ) {
                        if (peripherals.hasAnyExternalInput) {
                            Icon(Icons.Outlined.Mouse, null, tint = Color(0xFF93C5FD), modifier = Modifier.size((14f * taskScale).dp))
                        }
                        Icon(if (toggleState.wifiConnected) Icons.Outlined.Wifi else Icons.Outlined.WifiOff, null, tint = Color.White, modifier = Modifier.size((14f * taskScale).dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFFF8FAFC))
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        ) {
                            Text("${toggleState.batteryPercent}", fontSize = (9.5f * taskScale).sp, fontWeight = FontWeight.Bold, color = Color(0xFF111827))
                        }
                    }

                    Box(Modifier.width(1.dp).height((18f * taskScale).dp).background(Color(0x2EFFFFFF)))

                    Column(
                        horizontalAlignment = Alignment.End,
                        modifier = Modifier.clickable {
                            val next = !showQuickPanel
                            hideAllPanels()
                            showQuickPanel = next
                        }
                    ) {
                        Text(clockMeta.time24, fontSize = (10f * taskScale).sp, fontWeight = FontWeight.SemiBold, color = Color.White, lineHeight = (11f * taskScale).sp)
                        Text(clockMeta.shortDate, fontSize = (9f * taskScale).sp, color = Color(0xFFD1D5DB), lineHeight = (10f * taskScale).sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun OneUi8TaskbarAppIcon(app: AppItem, isRunning: Boolean, taskScale: Float, onClick: () -> Unit) {
    val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 3.dp)
    ) {
        cachedImg?.let {
            Image(bitmap = it, contentDescription = app.label, modifier = Modifier.size((36f * taskScale).dp).clip(RoundedCornerShape(10.dp)))
        }
        Spacer(Modifier.height(3.dp))
        Box(
            modifier = Modifier
                .width((16f * taskScale).dp)
                .height(3.dp)
                .clip(CircleShape)
                .background(if (isRunning) Color(0xFF38BDF8) else Color.Transparent)
        )
    }
}

@Composable
private fun OneUi8TopicChip(label: String, isDark: Boolean, textColor: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (isDark) Color(0xFF373B44) else Color(0xFFE2E4EA))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp)
    ) {
        Text(label, fontSize = 10.5.sp, color = textColor, maxLines = 1)
    }
}

@Composable
private fun OneUi8WidePillToggle(
    icon: ImageVector,
    title: String,
    subtitle: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(if (active) Color(0xFF323742) else Color(0xFF26292E))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(if (active) Color(0xFFF8FAFC) else Color(0xFF3A3F49)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, Modifier.size(16.dp), tint = if (active) Color(0xFF111827) else Color.White)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
            Text(subtitle, fontSize = 9.5.sp, color = Color(0xFF9CA3AF), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun OneUi8CircleQsTile(
    icon: ImageVector,
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier.clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(if (active) Color(0xFFF8FAFC) else Color(0xFF363A42)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, label, Modifier.size(18.dp), tint = if (active) Color(0xFF111827) else Color.White)
        }
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 9.5.sp, color = Color(0xFFE5E7EB), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private data class OneUi8ClockMeta(val time24: String, val shortDate: String)

private fun formatOneUi8DexClock(millis: Long): OneUi8ClockMeta {
    val cal = Calendar.getInstance().apply { timeInMillis = millis }
    val time24 = "%02d:%02d".format(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
    val dowShort = when (cal.get(Calendar.DAY_OF_WEEK)) {
        Calendar.SUNDAY -> "CN"
        Calendar.MONDAY -> "T2"
        Calendar.TUESDAY -> "T3"
        Calendar.WEDNESDAY -> "T4"
        Calendar.THURSDAY -> "T5"
        Calendar.FRIDAY -> "T6"
        Calendar.SATURDAY -> "T7"
        else -> ""
    }
    return OneUi8ClockMeta(time24, "$dowShort, ${cal.get(Calendar.DAY_OF_MONTH)}/${cal.get(Calendar.MONTH) + 1}")
}
