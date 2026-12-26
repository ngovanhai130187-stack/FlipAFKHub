package vn.chrelay.dexbpersonal2.ui

import android.app.Activity
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import vn.chrelay.dexbpersonal2.Dexb2Container
import vn.chrelay.dexbpersonal2.core.datastore.DexbPreferences
import vn.chrelay.dexbpersonal2.core.designsystem.DexbPersonal2Theme
import vn.chrelay.dexbpersonal2.core.designsystem.LocalDexbSemantics
import vn.chrelay.dexbpersonal2.core.designsystem.StatusPill
import vn.chrelay.dexbpersonal2.core.designsystem.StatusTone
import vn.chrelay.dexbpersonal2.core.model.DexbModuleRoute
import vn.chrelay.dexbpersonal2.core.model.VerifiedDexMode
import vn.chrelay.dexbpersonal2.feature.automation.ui.AutomationScreen
import vn.chrelay.dexbpersonal2.feature.automation.ui.AutomationViewModel
import vn.chrelay.dexbpersonal2.feature.dashboard.ui.DashboardScreen
import vn.chrelay.dexbpersonal2.feature.dashboard.ui.DashboardViewModel
import vn.chrelay.dexbpersonal2.feature.dex.ui.DexControllerScreen
import vn.chrelay.dexbpersonal2.feature.dex.ui.DexControllerViewModel
import vn.chrelay.dexbpersonal2.feature.display.ui.ExternalDisplayScreen
import vn.chrelay.dexbpersonal2.feature.display.ui.ExternalDisplayViewModel
import vn.chrelay.dexbpersonal2.feature.monitor.ui.SystemMonitorScreen
import vn.chrelay.dexbpersonal2.feature.monitor.ui.SystemMonitorViewModel
import vn.chrelay.dexbpersonal2.feature.settings.ui.SettingsScreen
import vn.chrelay.dexbpersonal2.feature.settings.ui.SettingsViewModel
import vn.chrelay.dexbpersonal2.feature.shizuku.ui.ShizukuScreen
import vn.chrelay.dexbpersonal2.feature.shizuku.ui.ShizukuViewModel
import vn.chrelay.dexbpersonal2.feature.wirelessadb.ui.WirelessAdbScreen
import vn.chrelay.dexbpersonal2.feature.wirelessadb.ui.WirelessAdbViewModel

private data class PrimaryNavItem(
    val route: DexbModuleRoute,
    val label: String,
    val icon: ImageVector
)

/**
 * Giao diện **DexB Personal 2.0** gọn đẹp chuẩn One UI:
 * - Chỉ gồm **3 tab chính siêu gọn** (`DeX`, `Kết nối`, `Cài đặt`) — loại bỏ hoàn toàn thanh chip trùng lặp & nội dung rườm rà.
 * - Các phân hệ nâng cao (`Shizuku`, `Màn hình`, `Tự động`, `Nhật ký`, `DeX nâng cao`) vẫn hoạt động đầy đủ theo kiến trúc 8 module
 *   và chỉ mở khi người dùng chạm vào trong mục Nâng cao.
 */
@Composable
fun DexBPersonal2Root(
    onBack: (() -> Unit)? = null,
    initialRoute: DexbModuleRoute = DexbModuleRoute.DASHBOARD
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val container = remember(context) { Dexb2Container.get(context) }

    DisposableEffect(activity) {
        container.registerForegroundActivity(activity)
        onDispose { }
    }

    LaunchedEffect(container) {
        container.displayRepository.refreshDisplays()
        container.wirelessAdbRepository.refreshWirelessDebuggingStatus()
        container.shizukuRepository.refreshStatus()
        container.tryAutoConnectPreferredBackend()
    }

    val prefs by container.preferencesDataStore.preferencesFlow.collectAsState(initial = DexbPreferences())
    val dexSnap by container.dexControllerRepository.state.collectAsState()

    val dashboardVm = remember(container) {
        DashboardViewModel(
            dashboardRepository = container.dashboardRepository,
            dexControllerRepository = container.dexControllerRepository,
            wirelessAdbRepository = container.wirelessAdbRepository,
            displayRepository = container.displayRepository,
            monitorRepository = container.monitorRepository,
            settingsRepository = container.settingsRepository,
            automationRepository = container.automationRepository
        )
    }
    val wirelessAdbVm = remember(container) {
        WirelessAdbViewModel(
            wirelessAdbRepository = container.wirelessAdbRepository,
            settingsRepository = container.settingsRepository
        )
    }
    val shizukuVm = remember(container) {
        ShizukuViewModel(
            shizukuRepository = container.shizukuRepository,
            settingsRepository = container.settingsRepository
        )
    }
    val dexVm = remember(container) {
        DexControllerViewModel(
            dexControllerRepository = container.dexControllerRepository,
            displayRepository = container.displayRepository
        )
    }
    val displayVm = remember(container) {
        ExternalDisplayViewModel(displayRepository = container.displayRepository)
    }
    val automationVm = remember(container) {
        AutomationViewModel(automationRepository = container.automationRepository)
    }
    val monitorVm = remember(container) {
        SystemMonitorViewModel(
            monitorRepository = container.monitorRepository,
            dexControllerRepository = container.dexControllerRepository
        )
    }
    val settingsVm = remember(container) {
        SettingsViewModel(settingsRepository = container.settingsRepository)
    }

    var currentRoute by rememberSaveable { mutableStateOf(initialRoute) }

    val primaryTabs = remember {
        listOf(
            PrimaryNavItem(DexbModuleRoute.DASHBOARD, "DeX", Icons.Outlined.DesktopWindows),
            PrimaryNavItem(DexbModuleRoute.WIRELESS_ADB, "Kết nối", Icons.Outlined.Wifi),
            PrimaryNavItem(DexbModuleRoute.SETTINGS, "Cài đặt", Icons.Outlined.Settings)
        )
    }

    val isSubPage = currentRoute !in setOf(
        DexbModuleRoute.DASHBOARD,
        DexbModuleRoute.WIRELESS_ADB,
        DexbModuleRoute.SETTINGS
    )

    val handleBack: (() -> Unit)? = when {
        isSubPage -> {
            {
                currentRoute = when (currentRoute) {
                    DexbModuleRoute.SHIZUKU -> DexbModuleRoute.WIRELESS_ADB
                    DexbModuleRoute.DEX_CONTROLLER -> DexbModuleRoute.DASHBOARD
                    else -> DexbModuleRoute.SETTINGS
                }
            }
        }
        onBack != null -> onBack
        else -> null
    }

    val (topBadgeLabel, topBadgeTone) = when {
        dexSnap.verifiedMode.isDesktopActive -> "DeX ✓" to StatusTone.VERIFIED
        dexSnap.verifiedMode == VerifiedDexMode.STARTING -> "Đang mở…" to StatusTone.PENDING
        dexSnap.isControllerReady -> "Sẵn sàng" to StatusTone.INFO
        else -> "Chưa nối" to StatusTone.NEUTRAL
    }

    DexbPersonal2Theme(themeMode = prefs.themeMode) {
        val sem = LocalDexbSemantics.current
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(sem.pageBackground)
        ) {
            val isExpandedScreen = maxWidth >= 680.dp
            // Màn ngoài Z Flip 5 thấp: thanh dưới chỉ còn biểu tượng để nhường chỗ cho nội dung
            val isShortScreen = maxHeight < 480.dp

            if (isExpandedScreen) {
                Row(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        if (handleBack != null) {
                            IconButton(onClick = handleBack, modifier = Modifier.padding(vertical = 6.dp)) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Quay lại")
                            }
                        }
                        primaryTabs.forEach { tab ->
                            NavigationRailItem(
                                selected = activePrimaryRoute(currentRoute) == tab.route,
                                onClick = { currentRoute = tab.route },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label, fontSize = 11.sp) }
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        CompactTopBar(
                            title = if (isSubPage) currentRoute.shortTitleVi else "DeX và TV",
                            badgeLabel = topBadgeLabel,
                            badgeTone = topBadgeTone,
                            onBack = if (isSubPage) handleBack else null
                        )
                        HorizontalDivider(color = sem.cardBorder)
                        ModuleContentHost(
                            route = currentRoute,
                            dashboardVm = dashboardVm,
                            wirelessAdbVm = wirelessAdbVm,
                            shizukuVm = shizukuVm,
                            dexVm = dexVm,
                            displayVm = displayVm,
                            automationVm = automationVm,
                            monitorVm = monitorVm,
                            settingsVm = settingsVm,
                            onNavigate = { currentRoute = it },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            } else {
                Scaffold(
                    containerColor = sem.pageBackground,
                    topBar = {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface)
                                .statusBarsPadding()
                        ) {
                            CompactTopBar(
                                title = if (isSubPage) currentRoute.shortTitleVi else "DeX và TV",
                                badgeLabel = topBadgeLabel,
                                badgeTone = topBadgeTone,
                                onBack = handleBack
                            )
                            HorizontalDivider(color = sem.cardBorder)
                        }
                    },
                    bottomBar = {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            modifier = if (isShortScreen) {
                                // Phần chừa cho thanh hệ thống nằm ngoài chiều cao cố định, để biểu tượng không bị ép tràn lên danh sách.
                                Modifier.background(MaterialTheme.colorScheme.surface).navigationBarsPadding().height(48.dp)
                            } else {
                                Modifier
                            },
                            windowInsets = if (isShortScreen) WindowInsets(0) else NavigationBarDefaults.windowInsets
                        ) {
                            val selectedPrimary = activePrimaryRoute(currentRoute)
                            primaryTabs.forEach { tab ->
                                NavigationBarItem(
                                    selected = selectedPrimary == tab.route,
                                    onClick = { currentRoute = tab.route },
                                    icon = { Icon(tab.icon, contentDescription = tab.label) },
                                    label = if (isShortScreen) null else {
                                        { Text(tab.label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                    }
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    ModuleContentHost(
                        route = currentRoute,
                        dashboardVm = dashboardVm,
                        wirelessAdbVm = wirelessAdbVm,
                        shizukuVm = shizukuVm,
                        dexVm = dexVm,
                        displayVm = displayVm,
                        automationVm = automationVm,
                        monitorVm = monitorVm,
                        settingsVm = settingsVm,
                        onNavigate = { currentRoute = it },
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    )
                }
            }
        }
    }
}

private fun activePrimaryRoute(route: DexbModuleRoute): DexbModuleRoute = when (route) {
    DexbModuleRoute.DASHBOARD, DexbModuleRoute.DEX_CONTROLLER -> DexbModuleRoute.DASHBOARD
    DexbModuleRoute.WIRELESS_ADB, DexbModuleRoute.SHIZUKU -> DexbModuleRoute.WIRELESS_ADB
    else -> DexbModuleRoute.SETTINGS
}

@Composable
private fun CompactTopBar(
    title: String,
    badgeLabel: String,
    badgeTone: StatusTone,
    onBack: (() -> Unit)?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Quay lại")
            }
        }
        Text(
            text = title,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = if (onBack == null) 8.dp else 0.dp)
        )
        StatusPill(label = badgeLabel, tone = badgeTone)
    }
}

@Composable
private fun ModuleContentHost(
    route: DexbModuleRoute,
    dashboardVm: DashboardViewModel,
    wirelessAdbVm: WirelessAdbViewModel,
    shizukuVm: ShizukuViewModel,
    dexVm: DexControllerViewModel,
    displayVm: ExternalDisplayViewModel,
    automationVm: AutomationViewModel,
    monitorVm: SystemMonitorViewModel,
    settingsVm: SettingsViewModel,
    onNavigate: (DexbModuleRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier) {
        Crossfade(
            targetState = route,
            animationSpec = tween(durationMillis = 160),
            label = "dexb2_compact_nav"
        ) { target ->
            when (target) {
                DexbModuleRoute.DASHBOARD -> DashboardScreen(dashboardVm, onNavigateModule = onNavigate)
                DexbModuleRoute.WIRELESS_ADB -> WirelessAdbScreen(
                    viewModel = wirelessAdbVm,
                    onOpenShizuku = { onNavigate(DexbModuleRoute.SHIZUKU) }
                )
                DexbModuleRoute.SHIZUKU -> ShizukuScreen(shizukuVm)
                DexbModuleRoute.DEX_CONTROLLER -> DexControllerScreen(dexVm)
                DexbModuleRoute.EXTERNAL_DISPLAY -> ExternalDisplayScreen(displayVm)
                DexbModuleRoute.AUTOMATION -> AutomationScreen(automationVm)
                DexbModuleRoute.SYSTEM_MONITOR -> SystemMonitorScreen(monitorVm)
                DexbModuleRoute.SETTINGS -> SettingsScreen(
                    viewModel = settingsVm,
                    onOpenSubModule = onNavigate
                )
            }
        }
    }
}
