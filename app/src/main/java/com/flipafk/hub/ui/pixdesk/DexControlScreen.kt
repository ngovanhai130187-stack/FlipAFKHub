package com.flipafk.hub.ui.pixdesk

import android.widget.Toast
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.dexb.DexbEngineManager
import com.flipafk.hub.dexb.DexbRemote
import com.flipafk.hub.model.*
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.ui.TouchpadModeOverlay
import kotlinx.coroutines.flow.drop

/**
 * Đặt trong giao diện nào có thể hiện phần điều khiển DeX (màn trong và màn ngoài).
 * Khi giao diện đang hiện trước mặt người dùng thì nhận yêu cầu mở và gọi [onOpen]. Gập hoặc mở máy lúc đang
 * điều khiển thì màn vừa sáng cũng mở tiếp phần điều khiển.
 */
@Composable
fun DexControlHost(engine: DexbEngineManager, isOpen: Boolean, onClose: () -> Unit, onOpen: () -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnOpen by rememberUpdatedState(onOpen)
    val latestOnClose by rememberUpdatedState(onClose)
    LaunchedEffect(engine) {
        engine.controlDismissals.drop(1).collect { latestOnClose() }
    }
    var wasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(isOpen) {
        if (isOpen) engine.onControlOpened() else if (wasOpen) engine.onControlClosed()
        wasOpen = isOpen
    }
    LaunchedEffect(engine, lifecycleOwner) {
        val host = Any()
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            engine.setControlHostVisible(host, true)
            if (engine.controlOpen) latestOnOpen()
            try {
                engine.controlRequested.collect { requested ->
                    if (requested) {
                        latestOnOpen()
                        engine.onControlOpened()
                    }
                }
            } finally {
                engine.setControlHostVisible(host, false)
            }
        }
    }
}

/** Báo sắp chuyển sang phần điều khiển, kèm nút để ở lại màn hiện tại. */
@Composable
fun DexControlCountdownBar(seconds: Int, onStay: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(12.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xFF142D57))
            .padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "Mở phần điều khiển DeX sau $seconds giây",
            modifier = Modifier.weight(1f),
            fontSize = 13.sp,
            color = Color.White
        )
        TextButton(onClick = onStay) {
            Text("Ở lại đây", color = Color(0xFF93C5FD))
        }
    }
}

/** Phần điều khiển DeX trên điện thoại, dùng chung cho màn trong và màn ngoài. */
@Composable
fun DexControlScreen(
    displayProfile: DisplayProfile,
    settings: PixdeskSettings,
    quickApps: List<AppItem>,
    quickActions: QuickActionsController,
    onUpdateSettings: (PixdeskSettings) -> Unit,
    onOpenWirelessAdb: () -> Unit,
    onOpenPermissionWizard: () -> Unit,
    onOpenDexSettings: () -> Unit,
    onExit: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val dexbEngine = remember(context) { DexbEngineManager.get(context) }
    val dexbUi by dexbEngine.uiState.collectAsState()
    val wirelessAdbState by WirelessAdbEngine.state.collectAsState()

    if (LocalOnBackPressedDispatcherOwner.current != null) BackHandler(onBack = onExit)

    // Điện thoại khóa thì desktop bị gỡ khỏi màn rời, nên giữ sáng suốt lúc điều khiển.
    DisposableEffect(view) {
        val before = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = before }
    }

    // Desktop chưa chạy nên phím điều khiển không có nơi nhận: mở DeX, hoặc dẫn tới phần ghép đôi nếu chưa có bộ điều khiển.
    val openDex: () -> Unit = {
        val extId = displayProfile.externalDisplayId
        when {
            !dexbUi.isConnected -> onOpenWirelessAdb()
            extId != null -> dexbEngine.ensureDesktop(extId)
            else -> Toast.makeText(context, "Chưa phát hiện màn hình rời Samsung DeX.", Toast.LENGTH_SHORT).show()
        }
    }

    TouchpadModeOverlay(
        connectedTargetName = displayProfile.externalDisplayName ?: "Màn hình rời DeX",
        targetMouseDisplayId = dexbUi.desktopDisplayId.takeIf { it > 0 }
            ?: displayProfile.externalDisplayId ?: android.view.Display.DEFAULT_DISPLAY,
        pinnedApps = quickApps,
        pointerScale = settings.pointerSize.scale,
        initialSensitivity = settings.touchSensitivity,
        onSensitivityChanged = { onUpdateSettings(settings.copy(touchSensitivity = it)) },
        isWirelessAdbConnected = wirelessAdbState.isConnected,
        onOpenWirelessAdb = onOpenWirelessAdb,
        onOpenPermissionWizard = onOpenPermissionWizard,
        onShowDesktopDex = { if (!DexbRemote.key(KeyEvent.KEYCODE_HOME)) openDex() },
        onToggleDexStartMenu = { if (!DexbRemote.key(KeyEvent.KEYCODE_ALL_APPS)) openDex() },
        onToggleDexSearch = { if (!DexbRemote.key(KeyEvent.KEYCODE_SEARCH)) openDex() },
        onToggleDexQuickPanel = { if (!DexbRemote.key(KeyEvent.KEYCODE_NOTIFICATION)) openDex() },
        onToggleDexNotifications = { if (!DexbRemote.key(KeyEvent.KEYCODE_NOTIFICATION)) openDex() },
        onSendBackDex = {
            if (!DexbRemote.key(KeyEvent.KEYCODE_BACK)) displayProfile.externalDisplayId?.let { extId ->
                if (WirelessAdbEngine.isConnected()) {
                    WirelessAdbEngine.sendKeyEventOnDisplayAsync(extId, KeyEvent.KEYCODE_BACK)
                } else {
                    FlipControlAccessibilityService.performBack(extId)
                }
            }
        },
        onSendRecentsDex = {
            val extId = displayProfile.externalDisplayId
            if (!DexbRemote.key(KeyEvent.KEYCODE_APP_SWITCH) && extId != null) {
                if (WirelessAdbEngine.isConnected()) {
                    WirelessAdbEngine.sendKeyEventOnDisplayAsync(extId, KeyEvent.KEYCODE_APP_SWITCH)
                } else {
                    FlipControlAccessibilityService.performRecents(extId)
                }
            }
        },
        onLaunchAppExternal = { app ->
            val extId = displayProfile.externalDisplayId
            if (extId == null) {
                Toast.makeText(context, "Chưa phát hiện màn hình rời Samsung DeX.", Toast.LENGTH_SHORT).show()
            } else {
                CoverAppLauncher.launchAppOnExternalDisplay(
                    context = context,
                    packageName = app.packageName,
                    externalDisplayId = extId,
                    placement = CoverWorkspaceService.activeDexPlacement,
                    activityName = app.activityName
                ) { res ->
                    if (res.launched && res.landedOnTargetDisplay) {
                        CoverSessionStore.recordSession(WindowSessionCard(app.packageName, app.label, "Độc lập trên DeX"))
                    } else if (!res.message.isNullOrBlank()) {
                        Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        },
        onOpenDexSettings = onOpenDexSettings,
        onOpenBluetoothSettings = { quickActions.openBluetoothDetail() },
        onExitMouseMode = onExit
    )
}
