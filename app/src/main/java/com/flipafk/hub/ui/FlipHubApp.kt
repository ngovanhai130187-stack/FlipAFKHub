package com.flipafk.hub.ui

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.R
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DexCustomization
import com.flipafk.hub.model.DisplayMode
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.ThemeConfig
import com.flipafk.hub.service.AfkForegroundService
import com.flipafk.hub.service.AfkSessionState
import kotlinx.coroutines.delay

enum class HubTab(val label: String) {
    AFK("AFK"),
    CONTROL("Tác vụ"),
    DEX("DeX 9")
}

@Composable
fun FlipHubApp(
    displayProfile: DisplayProfile,
    afkState: AfkSessionState,
    themeConfig: ThemeConfig,
    onUpdateThemeConfig: (ThemeConfig) -> Unit,
    appRepository: AppRepository,
    quickActions: QuickActionsController,
    onStartAfk: () -> Unit,
    onTogglePauseAfk: () -> Unit,
    onStopAfk: () -> Unit,
    onToggleWakeLock: (Boolean) -> Unit,
    onSetWindowBrightness: (Float) -> Unit,
    onSyncExternalDex: (DexCustomization, Int, Float, String, List<AppItem>) -> Unit,
    onExternalCursorMove: (Float, Float) -> Unit,
    onExternalCursorClick: () -> String?
) {
    val context = LocalContext.current
    var activeTab by remember {
        mutableStateOf(
            if (displayProfile.hasExternalDisplay || displayProfile.mode == DisplayMode.EXTERNAL_DEX) HubTab.DEX else HubTab.CONTROL
        )
    }
    var touchLocked by remember { mutableStateOf(false) }
    var showAppPicker by remember { mutableStateOf(false) }
    var showDexSettings by remember { mutableStateOf(false) }
    var showThemeAndTiles by remember { mutableStateOf(false) }

    var apps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var recentLaunched by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var dexConfig by remember { mutableStateOf(appRepository.loadDexCustomization()) }
    var flexScaleMode by remember { mutableStateOf(appRepository.loadFlexScaleMode()) }
    var toggleState by remember { mutableStateOf(quickActions.readState()) }

    // Ưu tiên đích: Màn hình rời -> Màn hình ngoài Flex -> Màn hình hiện tại
    var selectedTargetDisplayId by remember(displayProfile.externalDisplayId, displayProfile.coverDisplayId, displayProfile.displayId) {
        mutableIntStateOf(
            displayProfile.externalDisplayId ?: displayProfile.coverDisplayId ?: displayProfile.displayId
        )
    }

    var manualCastConnected by remember { mutableStateOf(false) }
    var isMouseModeActive by remember { mutableStateOf(false) }
    var mouseCountdownSeconds by remember { mutableStateOf<Int?>(null) }

    val isExternalConnected = displayProfile.hasExternalDisplay || manualCastConnected
    val connectedTargetName = displayProfile.externalDisplayName ?: if (manualCastConnected) "TV / Smart View" else "Flex / Màn hình ngoài"
    val pinnedApps = remember(apps) { apps.filter { it.isPinned } }

    LaunchedEffect(Unit) {
        apps = appRepository.loadInstalledApps()
        while (true) {
            toggleState = quickActions.readState()
            delay(3_000L)
        }
    }

    // Đồng bộ giao diện sang màn hình rời Presentation theo thời gian thực
    LaunchedEffect(dexConfig, toggleState.batteryPercent, toggleState.batteryTempC, afkState.elapsedSeconds, afkState.isRunning, pinnedApps) {
        val afkLabel = if (afkState.isRunning) "AFK ${AfkForegroundService.formatDuration(afkState.elapsedSeconds)}" else "AFK Sẵn sàng"
        onSyncExternalDex(dexConfig, toggleState.batteryPercent, toggleState.batteryTempC, afkLabel, pinnedApps)
    }

    // Khi kết nối màn hình ngoài bằng cáp hoặc phản chiếu TV -> tự chuyển DeX & đếm ngược 5s sang Chế độ Chuột Bay
    LaunchedEffect(isExternalConnected, dexConfig.autoMouseAfter5s) {
        if (isExternalConnected) {
            activeTab = HubTab.DEX
            if (dexConfig.autoMouseAfter5s && !isMouseModeActive) {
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

    val launchTargetApp: (AppItem) -> Unit = remember(selectedTargetDisplayId, displayProfile.externalDisplayId, flexScaleMode) {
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
                recentLaunched = (listOf(item) + recentLaunched.filterNot { it.packageName == item.packageName }).take(6)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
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
                    CoverAppLauncher.launchApp(
                        context = context,
                        packageName = app.packageName,
                        targetDisplayId = extId,
                        flexScaleMode = flexScaleMode,
                        useFreeformPopup = true
                    )
                },
                onOpenDexSettings = { showDexSettings = true },
                onExitMouseMode = {
                    isMouseModeActive = false
                    manualCastConnected = false
                }
            )
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                if (activeTab != HubTab.DEX) {
                    CompactOneUi9HeaderBar(
                        activeTab = activeTab,
                        onSelectTab = { activeTab = it },
                        onOpenThemeAndTiles = { showThemeAndTiles = true }
                    )
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (activeTab) {
                        HubTab.AFK -> AfkModeScreen(
                            afkState = afkState,
                            isCompact = displayProfile.isCompactCover,
                            afkApps = remember(apps) { apps.filter { it.isAfkTagged || it.isPinned } },
                            onStart = onStartAfk,
                            onTogglePause = onTogglePauseAfk,
                            onStop = onStopAfk,
                            onToggleWakeLock = onToggleWakeLock,
                            onEnableTouchLock = { touchLocked = true },
                            onOpenAppPicker = { showAppPicker = true },
                            onLaunchApp = launchTargetApp
                        )

                        HubTab.CONTROL -> ControlModeScreen(
                            displayProfile = displayProfile,
                            selectedTargetDisplayId = selectedTargetDisplayId,
                            flexScaleMode = flexScaleMode,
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
                            onOpenAirMouseNow = { isMouseModeActive = true },
                            quickActions = quickActions,
                            toggleState = toggleState,
                            enabledTiles = themeConfig.enabledQuickTiles,
                            onRefreshToggles = { toggleState = quickActions.readState() },
                            onFallbackWindowBrightness = onSetWindowBrightness,
                            onOpenThemeAndTiles = { showThemeAndTiles = true },
                            pinnedApps = pinnedApps,
                            recentApps = recentLaunched,
                            onLaunchApp = launchTargetApp,
                            onOpenAppPicker = { showAppPicker = true }
                        )

                        HubTab.DEX -> DexModeScreen(
                            displayProfile = displayProfile,
                            afkState = afkState,
                            dexConfig = dexConfig,
                            toggleState = toggleState,
                            enabledTiles = themeConfig.enabledQuickTiles,
                            quickActions = quickActions,
                            onRefreshToggles = { toggleState = quickActions.readState() },
                            onFallbackWindowBrightness = onSetWindowBrightness,
                            onOpenThemeAndTiles = { showThemeAndTiles = true },
                            pinnedApps = pinnedApps,
                            recentApps = recentLaunched,
                            isExternalConnected = isExternalConnected,
                            connectedTargetName = connectedTargetName,
                            mouseCountdownSeconds = mouseCountdownSeconds,
                            onCancelCountdown = {
                                mouseCountdownSeconds = null
                                manualCastConnected = false
                            },
                            onEnterMouseModeNow = {
                                mouseCountdownSeconds = null
                                isMouseModeActive = true
                            },
                            onConnectCable = {
                                quickActions.openExternalDisplaySettings()
                                if (displayProfile.hasExternalDisplay) {
                                    manualCastConnected = true
                                }
                            },
                            onConnectTvMirror = {
                                quickActions.openTvMirrorOrSmartView()
                                manualCastConnected = true
                            },
                            onOpenDexSettings = { showDexSettings = true },
                            onLaunchApp = launchTargetApp,
                            onOpenAppDrawer = { showAppPicker = true },
                            onToggleAfkQuick = { if (afkState.isRunning) onStopAfk() else onStartAfk() },
                            onExitDexMode = { activeTab = HubTab.CONTROL }
                        )
                    }
                }
            }
        }

        if (showAppPicker) {
            AppPickerDialog(
                apps = apps,
                onDismiss = { showAppPicker = false },
                onLaunch = {
                    showAppPicker = false
                    launchTargetApp(it)
                },
                onTogglePin = { pkg ->
                    appRepository.togglePinned(pkg)
                    apps = apps.map { if (it.packageName == pkg) it.copy(isPinned = !it.isPinned) else it }
                },
                onToggleAfk = { pkg ->
                    appRepository.toggleAfkTag(pkg)
                    apps = apps.map { if (it.packageName == pkg) it.copy(isAfkTagged = !it.isAfkTagged) else it }
                }
            )
        }

        if (showDexSettings) {
            DexSettingsDialog(
                config = dexConfig,
                onUpdate = { updated ->
                    dexConfig = updated
                    appRepository.saveDexCustomization(updated)
                },
                onDismiss = { showDexSettings = false }
            )
        }

        if (showThemeAndTiles) {
            ThemeAndTilesDialog(
                themeConfig = themeConfig,
                onUpdate = onUpdateThemeConfig,
                onDismiss = { showThemeAndTiles = false }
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

@Composable
private fun CompactOneUi9HeaderBar(
    activeTab: HubTab,
    onSelectTab: (HubTab) -> Unit,
    onOpenThemeAndTiles: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(id = R.drawable.app_avatar),
            contentDescription = "FlipAFK Avatar",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .clickable(onClick = onOpenThemeAndTiles)
        )

        HubTab.entries.forEach { tab ->
            val selected = tab == activeTab
            val icon = when (tab) {
                HubTab.AFK -> Icons.Default.Timer
                HubTab.CONTROL -> Icons.Default.Gamepad
                HubTab.DEX -> Icons.Default.DesktopWindows
            }
            FilterChip(
                selected = selected,
                onClick = { onSelectTab(tab) },
                modifier = Modifier.weight(1f).height(34.dp),
                label = {
                    Text(
                        text = tab.label,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                },
                leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp)) }
            )
        }

        IconButton(onClick = onOpenThemeAndTiles, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Default.Palette, "Đổi màu giao diện", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }
}
