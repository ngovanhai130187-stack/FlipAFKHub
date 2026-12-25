package vn.chrelay.dexbpersonal2.ui

import android.app.Activity
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.DisplaySettings
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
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
import vn.chrelay.dexbpersonal2.core.model.DexbModuleRoute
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

/**
 * Giao diện chính **DexB Personal 2.0** chuẩn Android One UI:
 * - Hỗ trợ đầy đủ **8 module độc lập (A–H)**, mỗi module có ViewModel + Repository + StateFlow riêng.
 * - Hỗ trợ **Dark Mode / Light Mode / Theo hệ thống**.
 * - **Responsive**: Dùng Bottom Navigation + thanh chọn nhanh module trên điện thoại, tự động chuyển sang
 *   **NavigationRail 8 mục** trên màn hình ngang / màn hình lớn / DeX (`>= 680dp`).
 * - Hiệu ứng chuyển trang `Crossfade` mượt nhẹ.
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

    val dashboardVm = remember(container) {
        DashboardViewModel(
            dashboardRepository = container.dashboardRepository,
            dexControllerRepository = container.dexControllerRepository,
            wirelessAdbRepository = container.wirelessAdbRepository,
            displayRepository = container.displayRepository,
            monitorRepository = container.monitorRepository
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

    DexbPersonal2Theme(themeMode = prefs.themeMode) {
        val sem = LocalDexbSemantics.current
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(sem.pageBackground)
        ) {
            val isExpandedScreen = maxWidth >= 680.dp

            if (isExpandedScreen) {
                Row(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                    NavigationRail(
                        modifier = Modifier
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        if (onBack != null) {
                            IconButton(onClick = onBack, modifier = Modifier.padding(vertical = 8.dp)) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Quay lại")
                            }
                        }
                        DexbModuleRoute.entries.forEach { route ->
                            NavigationRailItem(
                                selected = currentRoute == route,
                                onClick = { currentRoute = route },
                                icon = { Icon(iconForRoute(route), contentDescription = route.shortTitleVi) },
                                label = { Text(route.shortTitleVi, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        OneUiModuleHeader(
                            route = currentRoute,
                            onBack = null
                        )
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
                            OneUiModuleHeader(route = currentRoute, onBack = onBack)
                            // Thanh chọn nhanh toàn bộ 8 module (A–H) 1 chạm
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(DexbModuleRoute.entries, key = { it.routeId }) { route ->
                                    FilterChip(
                                        selected = currentRoute == route,
                                        onClick = { currentRoute = route },
                                        leadingIcon = {
                                            Icon(iconForRoute(route), null, modifier = Modifier.size(16.dp))
                                        },
                                        label = { Text(route.shortTitleVi, fontSize = 12.sp) }
                                    )
                                }
                            }
                            HorizontalDivider(color = sem.cardBorder)
                        }
                    },
                    bottomBar = {
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                            val bottomItems = listOf(
                                DexbModuleRoute.DASHBOARD,
                                DexbModuleRoute.WIRELESS_ADB,
                                DexbModuleRoute.DEX_CONTROLLER,
                                DexbModuleRoute.EXTERNAL_DISPLAY,
                                DexbModuleRoute.SETTINGS
                            )
                            bottomItems.forEach { itemRoute ->
                                val isSelected = when (itemRoute) {
                                    DexbModuleRoute.WIRELESS_ADB ->
                                        currentRoute == DexbModuleRoute.WIRELESS_ADB || currentRoute == DexbModuleRoute.SHIZUKU
                                    DexbModuleRoute.EXTERNAL_DISPLAY ->
                                        currentRoute == DexbModuleRoute.EXTERNAL_DISPLAY || currentRoute == DexbModuleRoute.AUTOMATION
                                    DexbModuleRoute.SETTINGS ->
                                        currentRoute == DexbModuleRoute.SETTINGS || currentRoute == DexbModuleRoute.SYSTEM_MONITOR
                                    else -> currentRoute == itemRoute
                                }
                                NavigationBarItem(
                                    selected = isSelected,
                                    onClick = { currentRoute = itemRoute },
                                    icon = { Icon(iconForRoute(itemRoute), contentDescription = itemRoute.shortTitleVi) },
                                    label = { Text(itemRoute.shortTitleVi, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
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

@Composable
private fun OneUiModuleHeader(
    route: DexbModuleRoute,
    onBack: (() -> Unit)?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Quay lại")
            }
        }
        Column(modifier = Modifier.weight(1f).padding(start = if (onBack == null) 8.dp else 0.dp)) {
            Text(
                text = "DexB Personal 2.0",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "${route.moduleCode}. ${route.fullTitleVi}",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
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
            animationSpec = tween(durationMillis = 180),
            label = "dexb2_module_transition"
        ) { target ->
            when (target) {
                DexbModuleRoute.DASHBOARD -> DashboardScreen(dashboardVm, onNavigateModule = onNavigate)
                DexbModuleRoute.WIRELESS_ADB -> WirelessAdbScreen(wirelessAdbVm)
                DexbModuleRoute.SHIZUKU -> ShizukuScreen(shizukuVm)
                DexbModuleRoute.DEX_CONTROLLER -> DexControllerScreen(dexVm)
                DexbModuleRoute.EXTERNAL_DISPLAY -> ExternalDisplayScreen(displayVm)
                DexbModuleRoute.AUTOMATION -> AutomationScreen(automationVm)
                DexbModuleRoute.SYSTEM_MONITOR -> SystemMonitorScreen(monitorVm)
                DexbModuleRoute.SETTINGS -> SettingsScreen(settingsVm)
            }
        }
    }
}

private fun iconForRoute(route: DexbModuleRoute): ImageVector = when (route) {
    DexbModuleRoute.DASHBOARD -> Icons.Outlined.Dashboard
    DexbModuleRoute.WIRELESS_ADB -> Icons.Outlined.Wifi
    DexbModuleRoute.SHIZUKU -> Icons.Outlined.Security
    DexbModuleRoute.DEX_CONTROLLER -> Icons.Outlined.DesktopWindows
    DexbModuleRoute.EXTERNAL_DISPLAY -> Icons.Outlined.DisplaySettings
    DexbModuleRoute.AUTOMATION -> Icons.Outlined.AutoAwesome
    DexbModuleRoute.SYSTEM_MONITOR -> Icons.Outlined.MonitorHeart
    DexbModuleRoute.SETTINGS -> Icons.Outlined.Settings
}
