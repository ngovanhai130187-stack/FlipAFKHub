package com.flipafk.hub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DisplayMode
import com.flipafk.hub.model.DisplayProfile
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
    appRepository: AppRepository,
    quickActions: QuickActionsController,
    onStartAfk: () -> Unit,
    onTogglePauseAfk: () -> Unit,
    onStopAfk: () -> Unit,
    onToggleWakeLock: (Boolean) -> Unit,
    onWindowBrightnessStep: (Float) -> Unit
) {
    val context = LocalContext.current
    var activeTab by remember {
        mutableStateOf(
            if (displayProfile.hasExternalDisplay || displayProfile.mode == DisplayMode.EXTERNAL_DEX) HubTab.DEX else HubTab.AFK
        )
    }
    var touchLocked by remember { mutableStateOf(false) }
    var showAppPicker by remember { mutableStateOf(false) }
    var showDexSettings by remember { mutableStateOf(false) }

    var apps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var recentLaunched by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var dexConfig by remember { mutableStateOf(appRepository.loadDexCustomization()) }
    var toggleState by remember { mutableStateOf(quickActions.readState()) }

    // Trạng thái kết nối DeX (cáp thật hoặc người dùng bấm kết nối TV/Smart View) + đếm ngược 5s sang Chế độ Chuột
    var manualCastConnected by remember { mutableStateOf(false) }
    var isMouseModeActive by remember { mutableStateOf(false) }
    var mouseCountdownSeconds by remember { mutableStateOf<Int?>(null) }

    val isExternalConnected = displayProfile.hasExternalDisplay || manualCastConnected
    val connectedTargetName = displayProfile.externalDisplayName ?: if (manualCastConnected) "TV / Smart View" else "Màn hình rời"

    LaunchedEffect(Unit) {
        apps = appRepository.loadInstalledApps()
        while (true) {
            toggleState = quickActions.readState()
            delay(5_000L)
        }
    }

    // Khi phát hiện kết nối màn hình ngoài bằng cáp hoặc phản chiếu TV -> tự chuyển DeX & đếm ngược 5s sang Chế độ Chuột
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
            isMouseModeActive = false
        }
    }

    val launchTargetApp: (AppItem) -> Unit = remember(displayProfile.displayId, displayProfile.externalDisplayId) {
        { item ->
            val targetId = displayProfile.externalDisplayId ?: displayProfile.displayId
            val ok = CoverAppLauncher.launchApp(context, item.packageName, targetId)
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
                onOpenDexSettings = { showDexSettings = true },
                onExitMouseMode = {
                    isMouseModeActive = false
                    manualCastConnected = false
                }
            )
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                if (activeTab != HubTab.DEX) {
                    CompactTopTabBar(
                        activeTab = activeTab,
                        onSelectTab = { activeTab = it }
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
                            quickActions = quickActions,
                            toggleState = toggleState,
                            onRefreshToggles = { toggleState = quickActions.readState() },
                            pinnedApps = remember(apps) { apps.filter { it.isPinned } },
                            recentApps = recentLaunched,
                            isCompact = displayProfile.isCompactCover,
                            onBrightnessStep = onWindowBrightnessStep,
                            onLaunchApp = launchTargetApp,
                            onOpenAppPicker = { showAppPicker = true }
                        )

                        HubTab.DEX -> DexModeScreen(
                            displayProfile = displayProfile,
                            afkState = afkState,
                            dexConfig = dexConfig,
                            toggleState = toggleState,
                            quickActions = quickActions,
                            onRefreshToggles = { toggleState = quickActions.readState() },
                            pinnedApps = remember(apps) { apps.filter { it.isPinned } },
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
                                // Đánh dấu phiên phản chiếu để tự đếm ngược 5s sang chế độ chuột khi quay lại
                                manualCastConnected = true
                            },
                            onOpenDexSettings = { showDexSettings = true },
                            onLaunchApp = launchTargetApp,
                            onOpenAppDrawer = { showAppPicker = true },
                            onToggleAfkQuick = { if (afkState.isRunning) onStopAfk() else onStartAfk() },
                            onExitDexMode = { activeTab = HubTab.AFK }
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

        if (touchLocked) {
            TouchLockOverlay(
                afkState = afkState,
                onUnlock = { touchLocked = false }
            )
        }
    }
}

@Composable
private fun CompactTopTabBar(
    activeTab: HubTab,
    onSelectTab: (HubTab) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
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
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                },
                leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp)) }
            )
        }
    }
}
