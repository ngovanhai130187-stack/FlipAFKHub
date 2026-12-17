package com.flipafk.hub.ui.pixdesk

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Mouse
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.flipafk.hub.R
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.model.*
import com.flipafk.hub.service.AfkForegroundService
import com.flipafk.hub.service.AfkSessionState
import com.flipafk.hub.service.PixdeskNotificationListenerService
import com.flipafk.hub.ui.TouchLockOverlay
import com.flipafk.hub.ui.TouchpadModeOverlay
import kotlinx.coroutines.delay
import java.util.UUID

@Composable
fun PixdeskApp(
    displayProfile: DisplayProfile,
    afkState: AfkSessionState,
    appRepository: AppRepository,
    quickActions: QuickActionsController,
    onStartAfk: () -> Unit,
    onTogglePauseAfk: () -> Unit,
    onStopAfk: () -> Unit,
    onSetWindowBrightness: (Float) -> Unit,
    onSyncExternalDex: (DexCustomization, Int, Float, String, List<AppItem>) -> Unit,
    onExternalCursorMove: (Float, Float) -> Unit,
    onExternalCursorClick: () -> String?
) {
    val context = LocalContext.current
    var settings by remember { mutableStateOf(appRepository.loadPixdeskSettings()) }
    var flexScaleMode by remember { mutableStateOf(appRepository.loadFlexScaleMode()) }
    var activeTab by remember { mutableStateOf(PixdeskTab.SETTINGS) }

    var allApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var toggleState by remember { mutableStateOf(quickActions.readState()) }
    var sessions by remember {
        mutableStateOf(
            listOf(
                WindowSessionCard(
                    packageName = "com.flipafk.hub",
                    label = "Pixdesk",
                    locationLabel = if (displayProfile.isCompactCover) "Ở màn ngoài Flex" else "Ở màn trong"
                )
            )
        )
    }

    var touchLocked by remember { mutableStateOf(false) }
    var isMouseModeActive by remember { mutableStateOf(false) }
    var manualCastConnected by remember { mutableStateOf(false) }
    var mouseCountdownSeconds by remember { mutableStateOf<Int?>(null) }

    var showWallpaperDialog by remember { mutableStateOf(false) }
    var showHiddenAppsDialog by remember { mutableStateOf(false) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var showFullSettingsDialog by remember { mutableStateOf(false) }
    var openFolder by remember { mutableStateOf<AppFolder?>(null) }

    // Lắng nghe thông báo & MediaSession thực từ hệ thống
    val realNotifications by PixdeskNotificationListenerService.notifications.collectAsState()
    val isNotifListenerConnected by PixdeskNotificationListenerService.isConnected.collectAsState()
    val mediaSnapshot by PixdeskNotificationListenerService.mediaSnapshot.collectAsState()

    var selectedTargetDisplayId by remember(displayProfile.externalDisplayId, displayProfile.coverDisplayId, displayProfile.displayId) {
        mutableIntStateOf(
            displayProfile.externalDisplayId ?: displayProfile.coverDisplayId ?: displayProfile.displayId
        )
    }

    val isExternalConnected = displayProfile.hasExternalDisplay || manualCastConnected
    val connectedTargetName = displayProfile.externalDisplayName ?: if (manualCastConnected) "TV / Smart View" else "Flex / Màn hình ngoài"
    val appsByPackage = remember(allApps) { allApps.associateBy { it.packageName } }
    val pinnedApps = remember(allApps) { allApps.filter { it.isPinned } }

    fun updateSettings(next: PixdeskSettings) {
        settings = next
        appRepository.savePixdeskSettings(next)
    }

    LaunchedEffect(Unit) {
        allApps = appRepository.loadInstalledApps()
        while (true) {
            toggleState = quickActions.readState()
            PixdeskNotificationListenerService.refreshNow()
            delay(3_000L)
        }
    }

    // Đồng bộ màn hình rời DeX Presentation khi cắm cáp HDMI/USB-C
    LaunchedEffect(settings, toggleState.batteryPercent, toggleState.batteryTempC, afkState.elapsedSeconds, afkState.isRunning, pinnedApps) {
        val dexPreset = when (settings.wallpaperPreset) {
            PixdeskWallpaperPreset.AMOLED_PURE -> DexWallpaperPreset.OBSIDIAN_AMOLED
            PixdeskWallpaperPreset.ONE_UI_9_AURORA -> DexWallpaperPreset.ONE_UI_9_AURORA
            PixdeskWallpaperPreset.SAKURA_ROSE -> DexWallpaperPreset.SUNSET_FOLD
            else -> DexWallpaperPreset.OCEAN_GLASS
        }
        val dexCfg = DexCustomization(
            wallpaperPreset = dexPreset,
            customWallpaperUri = settings.customWallpaperUri,
            autoMouseAfter5s = settings.autoMouseAfter5s
        )
        val afkLabel = if (afkState.isRunning) "AFK ${AfkForegroundService.formatDuration(afkState.elapsedSeconds)}" else "Pixdesk Ready"
        onSyncExternalDex(dexCfg, toggleState.batteryPercent, toggleState.batteryTempC, afkLabel, pinnedApps)
    }

    // Tự đếm ngược 5 giây chuyển sang Chế độ Chuột Bay khi kết nối màn hình ngoài/TV
    LaunchedEffect(isExternalConnected, settings.autoMouseAfter5s) {
        if (isExternalConnected) {
            activeTab = PixdeskTab.HOME
            if (settings.autoMouseAfter5s && !isMouseModeActive) {
                for (sec in 5 downTo 1) {
                    mouseCountdownSeconds = sec
                    delay(1000L)
                }
                mouseCountdownSeconds = null
                isMouseModeActive = true
            }
        } else {
            mouseCountdownSeconds = null
        }
    }

    val launchTargetApp: (AppItem) -> Unit = remember(selectedTargetDisplayId, displayProfile.externalDisplayId, displayProfile.coverDisplayId, flexScaleMode) {
        { item ->
            val usePopup = displayProfile.externalDisplayId != null && selectedTargetDisplayId == displayProfile.externalDisplayId
            val ok = CoverAppLauncher.launchApp(
                context = context,
                packageName = item.packageName,
                targetDisplayId = selectedTargetDisplayId,
                flexScaleMode = flexScaleMode,
                useFreeformPopup = usePopup
            )
            if (ok) {
                val locLabel = when {
                    displayProfile.externalDisplayId != null && selectedTargetDisplayId == displayProfile.externalDisplayId -> "Ở màn rời DeX"
                    displayProfile.coverDisplayId != null && selectedTargetDisplayId == displayProfile.coverDisplayId -> "Ở màn ngoài Flex"
                    else -> "Ở màn trong"
                }
                val newCard = WindowSessionCard(item.packageName, item.label, locLabel)
                sessions = (listOf(newCard) + sessions.filterNot { it.packageName == item.packageName }).take(10)
            }
        }
    }

    // Áp dụng "Cỡ giao diện" (70%..120%) thực tế theo thời gian thực qua LocalDensity
    val baseDensity = LocalDensity.current
    val scaledDensity = remember(baseDensity, settings.uiScalePercent) {
        val factor = (settings.uiScalePercent / 100f).coerceIn(0.70f, 1.20f)
        Density(density = baseDensity.density * factor, fontScale = baseDensity.fontScale)
    }

    val badgeCount = if (realNotifications.isNotEmpty()) realNotifications.size else if (!isNotifListenerConnected) 1 else 0

    CompositionLocalProvider(LocalDensity provides scaledDensity) {
        PixdeskBackdrop(
            preset = settings.wallpaperPreset,
            customWallpaperUri = settings.customWallpaperUri
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
            ) {
                if (isMouseModeActive) {
                    TouchpadModeOverlay(
                        connectedTargetName = connectedTargetName,
                        pinnedApps = pinnedApps,
                        onOpenAccessibilitySettings = { quickActions.openAccessibilitySettings() },
                        onCursorMove = onExternalCursorMove,
                        onCursorClick = onExternalCursorClick,
                        onLaunchAppExternal = { app ->
                            val extId = displayProfile.externalDisplayId ?: selectedTargetDisplayId
                            CoverAppLauncher.launchApp(context, app.packageName, extId, flexScaleMode, useFreeformPopup = true)
                        },
                        onOpenDexSettings = { showWallpaperDialog = true },
                        onExitMouseMode = {
                            isMouseModeActive = false
                            manualCastConnected = false
                        }
                    )
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        // Thanh Header 2 cụm viên thuốc nổi chuẩn Pixdesk
                        PixdeskTopBar(
                            activeTab = activeTab,
                            toggleState = toggleState,
                            notificationCount = badgeCount,
                            settings = settings,
                            onSelectTab = { activeTab = it }
                        )

                        // Nội dung 5 màn hình chính
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            when (activeTab) {
                                PixdeskTab.HOME -> PixdeskHomeWorkspaceScreen(
                                    displayProfile = displayProfile,
                                    selectedTargetDisplayId = selectedTargetDisplayId,
                                    flexScaleMode = flexScaleMode,
                                    afkState = afkState,
                                    settings = settings,
                                    pinnedApps = pinnedApps,
                                    mouseCountdownSeconds = mouseCountdownSeconds,
                                    connectedTargetName = connectedTargetName,
                                    onSelectTargetDisplayId = { selectedTargetDisplayId = it },
                                    onSelectFlexScaleMode = { mode ->
                                        flexScaleMode = mode
                                        appRepository.saveFlexScaleMode(mode)
                                    },
                                    onMoveHubToTargetDisplay = {
                                        val moved = CoverAppLauncher.moveHubToDisplay(context, selectedTargetDisplayId)
                                        if (!moved) {
                                            Toast.makeText(context, "Bật Good Lock > MultiStar để đẩy app ra Flex Window", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onStartAfk = onStartAfk,
                                    onTogglePauseAfk = onTogglePauseAfk,
                                    onStopAfk = onStopAfk,
                                    onEnableTouchLock = { touchLocked = true },
                                    onConnectCable = {
                                        quickActions.openExternalDisplaySettings()
                                        if (displayProfile.hasExternalDisplay) manualCastConnected = true
                                    },
                                    onConnectTvMirror = {
                                        quickActions.openTvMirrorOrSmartView()
                                        manualCastConnected = true
                                    },
                                    onOpenAirMouse = { isMouseModeActive = true },
                                    onCancelCountdown = {
                                        mouseCountdownSeconds = null
                                        manualCastConnected = false
                                    },
                                    onLaunchApp = launchTargetApp,
                                    onOpenFolder = { openFolder = it },
                                    onOpenAppDrawer = { activeTab = PixdeskTab.APPS }
                                )

                                PixdeskTab.APPS -> PixdeskAppDrawerScreen(
                                    allApps = allApps,
                                    settings = settings,
                                    widthDp = displayProfile.widthDp,
                                    onLaunchApp = launchTargetApp,
                                    onTogglePin = { pkg ->
                                        appRepository.togglePinned(pkg)
                                        allApps = allApps.map { if (it.packageName == pkg) it.copy(isPinned = !it.isPinned) else it }
                                    },
                                    onToggleAfk = { pkg ->
                                        appRepository.toggleAfkTag(pkg)
                                        allApps = allApps.map { if (it.packageName == pkg) it.copy(isAfkTagged = !it.isAfkTagged) else it }
                                    },
                                    onHideApp = { pkg ->
                                        updateSettings(settings.copy(hiddenPackages = settings.hiddenPackages + pkg))
                                    },
                                    onOpenFolder = { openFolder = it },
                                    onCreateFolderClick = { showCreateFolderDialog = true }
                                )

                                PixdeskTab.WINDOWS -> PixdeskWindowsScreen(
                                    sessions = sessions,
                                    appsByPackage = appsByPackage,
                                    isDark = settings.wallpaperPreset.isDark,
                                    onResumeSession = { card ->
                                        if (card.packageName == "com.flipafk.hub") {
                                            activeTab = PixdeskTab.HOME
                                        } else {
                                            appsByPackage[card.packageName]?.let(launchTargetApp)
                                        }
                                    },
                                    onCloseSession = { pkg ->
                                        sessions = sessions.filterNot { it.packageName == pkg }
                                    },
                                    onCloseAll = {
                                        sessions = emptyList()
                                    }
                                )

                                PixdeskTab.SETTINGS -> PixdeskQuickSettingsScreen(
                                    settings = settings,
                                    toggleState = toggleState,
                                    afkState = afkState,
                                    mediaSnapshot = mediaSnapshot,
                                    quickActions = quickActions,
                                    widthDp = displayProfile.widthDp,
                                    onUpdateSettings = ::updateSettings,
                                    onRefreshToggles = { toggleState = quickActions.readState() },
                                    onActivateInnerLock = {
                                        if (!afkState.isRunning) onStartAfk()
                                        touchLocked = true
                                    },
                                    onActivateVirtualInnerDex = {
                                        isMouseModeActive = true
                                    },
                                    onToggleNavBarOverlay = {
                                        quickActions.toggleFlexEdgePill()
                                        toggleState = quickActions.readState()
                                    },
                                    onOpenWallpaperDialog = { showWallpaperDialog = true },
                                    onOpenHiddenAppsDialog = { showHiddenAppsDialog = true },
                                    onOpenFullPixdeskSettings = { showFullSettingsDialog = true }
                                )

                                PixdeskTab.NOTIFICATIONS -> PixdeskNotificationsScreen(
                                    notifications = realNotifications,
                                    isListenerConnected = isNotifListenerConnected,
                                    toggleState = toggleState,
                                    afkState = afkState,
                                    appsByPackage = appsByPackage,
                                    isDark = settings.wallpaperPreset.isDark,
                                    onDismissOne = { key -> PixdeskNotificationListenerService.dismissNotification(key) },
                                    onDismissAll = { PixdeskNotificationListenerService.dismissAllNotifications() },
                                    onOpenNotificationAccess = { quickActions.openNotificationListenerSettings() },
                                    onOpenBatterySaver = { quickActions.togglePowerSavingDirect { toggleState = quickActions.readState() } },
                                    onLaunchPackage = { pkg -> appsByPackage[pkg]?.let(launchTargetApp) }
                                )
                            }
                        }

                        // Thanh Dock Pixdesk (tuân thủ tuỳ chọn "Ghim thanh Dock": Tự động / Luôn ghim / Ẩn)
                        val showDock = when (settings.dockPinMode) {
                            DockPinMode.ALWAYS -> true
                            DockPinMode.HIDDEN -> false
                            DockPinMode.AUTO -> activeTab == PixdeskTab.HOME || !displayProfile.isCompactCover
                        }
                        if (showDock) {
                            PixdeskFloatingDock(
                                isDark = settings.wallpaperPreset.isDark,
                                pinnedApps = pinnedApps,
                                onHomeClick = { activeTab = PixdeskTab.HOME },
                                onDrawerClick = { activeTab = PixdeskTab.APPS },
                                onAirMouseClick = { isMouseModeActive = true },
                                onLaunchApp = launchTargetApp
                            )
                        }
                    }
                }

                // Các hộp thoại Tuỳ chỉnh Pixdesk
                if (showWallpaperDialog) {
                    PixdeskWallpaperDialog(
                        settings = settings,
                        onUpdate = ::updateSettings,
                        onDismiss = { showWallpaperDialog = false }
                    )
                }

                if (showHiddenAppsDialog) {
                    PixdeskHiddenAppsDialog(
                        allApps = allApps,
                        hiddenPackages = settings.hiddenPackages,
                        onToggleHidden = { pkg ->
                            val next = settings.hiddenPackages.toMutableSet()
                            if (!next.add(pkg)) next.remove(pkg)
                            updateSettings(settings.copy(hiddenPackages = next))
                        },
                        onDismiss = { showHiddenAppsDialog = false }
                    )
                }

                if (showCreateFolderDialog) {
                    PixdeskCreateFolderDialog(
                        visibleApps = allApps.filterNot { it.packageName in settings.hiddenPackages },
                        onCreate = { name, pkgs ->
                            val created = AppFolder(UUID.randomUUID().toString(), name, pkgs)
                            updateSettings(settings.copy(folders = settings.folders + created))
                            showCreateFolderDialog = false
                        },
                        onDismiss = { showCreateFolderDialog = false }
                    )
                }

                openFolder?.let { folder ->
                    PixdeskFolderViewerDialog(
                        folder = folder,
                        appsByPackage = appsByPackage,
                        onLaunchApp = launchTargetApp,
                        onDeleteFolder = { id ->
                            updateSettings(settings.copy(folders = settings.folders.filterNot { it.id == id }))
                        },
                        onDismiss = { openFolder = null }
                    )
                }

                if (showFullSettingsDialog) {
                    PixdeskFullSettingsDialog(
                        settings = settings,
                        toggleState = toggleState,
                        isNotifConnected = isNotifListenerConnected,
                        quickActions = quickActions,
                        onUpdateSettings = ::updateSettings,
                        onOpenAirMouse = { isMouseModeActive = true },
                        onDismiss = { showFullSettingsDialog = false }
                    )
                }

                if (touchLocked) {
                    TouchLockOverlay(
                        afkState = afkState,
                        onUnlock = { touchLocked = false }
                    )
                }
            }
        }
    }
}

@Composable
private fun PixdeskFloatingDock(
    isDark: Boolean,
    pinnedApps: List<AppItem>,
    onHomeClick: () -> Unit,
    onDrawerClick: () -> Unit,
    onAirMouseClick: () -> Unit,
    onLaunchApp: (AppItem) -> Unit
) {
    val cardBg = PixdeskColors.cardSurface(isDark)
    val textMain = PixdeskColors.primaryText(isDark)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(cardBg)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Image(
            painter = painterResource(id = R.drawable.app_avatar),
            contentDescription = "Pixdesk Home",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .clickable(onClick = onHomeClick)
        )

        IconButton(onClick = onDrawerClick, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Outlined.GridView, "Ngăn kéo ứng dụng", tint = textMain, modifier = Modifier.size(20.dp))
        }

        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(pinnedApps.take(6), key = { "pdock_${it.packageName}" }) { app ->
                app.iconBitmap?.let {
                    Image(
                        bitmap = it.asImageBitmap(),
                        contentDescription = app.label,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onLaunchApp(app) }
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(PixdeskColors.ActiveGlowBrush)
                .clickable(onClick = onAirMouseClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Outlined.Mouse, "Chuột Bay DeX", tint = androidx.compose.ui.graphics.Color(0xFF111827), modifier = Modifier.size(18.dp))
        }
    }
}
