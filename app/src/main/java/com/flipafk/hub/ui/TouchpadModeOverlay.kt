package com.flipafk.hub.ui

import android.content.Context
import android.os.Build
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.View
import android.view.inputmethod.InputMethodManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.dex.DexAppCompatibilityFilter
import com.flipafk.hub.dex.DexPeripheralManager
import com.flipafk.hub.dex.ExternalDisplayManager
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.service.FlipControlAccessibilityService
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow

/**
 * View bắt sự kiện chuột ngoài (USB / Bluetooth) & khóa 100% con trỏ trên màn hình điện thoại:
 * - `onResolvePointerIcon` luôn trả `PointerIcon.TYPE_NULL` -> KHÔNG BAO GIỜ hiện con trỏ chuột trên điện thoại!
 * - Tự động gọi `requestPointerCapture()` ngay khi có chuột ngoài hoặc cửa sổ lấy tiêu điểm -> chuyển toàn bộ
 *   chuyển động, click trái/phải, kéo thả, cuộn bánh xe trực tiếp lên toàn khung màn hình Samsung DeX!
 */
private class DexHardwareMouseCaptureView(
    context: Context,
    private val shouldCaptureExternalMouse: () -> Boolean,
    private val onCaptureStateChanged: (Boolean) -> Unit
) : View(context) {

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            pointerIcon = PointerIcon.getSystemIcon(context, PointerIcon.TYPE_NULL)
        }
    }

    override fun onResolvePointerIcon(event: MotionEvent, pointerIndex: Int): PointerIcon {
        return PointerIcon.getSystemIcon(context, PointerIcon.TYPE_NULL)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus && shouldCaptureExternalMouse()) {
            ensurePointerCaptured()
        } else if (!hasWindowFocus) {
            onCaptureStateChanged(false)
        }
    }

    override fun onPointerCaptureChange(hasCapture: Boolean) {
        super.onPointerCaptureChange(hasCapture)
        onCaptureStateChanged(hasCapture)
    }

    fun ensurePointerCaptured() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isAttachedToWindow && hasWindowFocus()) {
            if (!hasPointerCapture()) {
                requestFocus()
                runCatching { requestPointerCapture() }
            }
        }
    }
}

/**
 * CHẾ ĐỘ ĐIỀU KHIỂN SAMSUNG DeX TOÀN DIỆN (V1.2.1 — thay thế hoàn toàn chế độ chuột cũ):
 * - Bề mặt điều khiển tràn viền 100% trên màn hình điện thoại, KHÔNG giới hạn phạm vi di chuyển.
 * - Gia tốc trượt biên thông minh giúp 1 nét vuốt chạm trọn 4 góc & thanh tác vụ trên màn hình DeX (FHD / 2K / 4K).
 * - Khi cắm chuột ngoài (USB-C Hub / Bluetooth): TỰ ĐỘNG ẩn tuyệt đối con trỏ trên điện thoại (`TYPE_NULL` + `PointerCapture`)
 *   và điều phối toàn diện 100% lên màn hình DeX (không bị kẹt hay cắt biên).
 * - Tích hợp bảng điều khiển từ xa trực tiếp: D-Pad 5 hướng · Âm lượng & Media · Mở ứng dụng độc lập · 4 chế độ cửa sổ · Bàn phím DeX.
 */
@Composable
fun TouchpadModeOverlay(
    connectedTargetName: String,
    targetMouseDisplayId: Int,
    pinnedApps: List<AppItem> = emptyList(),
    pointerScale: Float = 1.0f,
    initialSensitivity: Float = 1.45f,
    onSensitivityChanged: (Float) -> Unit = {},
    isWirelessAdbConnected: Boolean = true,
    onOpenWirelessAdb: () -> Unit = {},
    onOpenPermissionWizard: () -> Unit,
    onCursorMove: (Float, Float) -> Unit,
    onCursorClick: () -> Boolean,
    onCursorDoubleClick: () -> Boolean = { false },
    onCursorRightClick: () -> Boolean = { false },
    onCursorScroll: (Float, Float) -> Boolean = { _, _ -> false },
    onCursorDragHold: (Boolean) -> Boolean = { false },
    onShowDesktopDex: () -> Unit = {},
    onToggleDexStartMenu: () -> Unit = {},
    onToggleDexSearch: () -> Unit = {},
    onToggleDexQuickPanel: () -> Unit = {},
    onToggleDexNotifications: () -> Unit = {},
    onSendBackDex: () -> Unit = {},
    onSendRecentsDex: () -> Unit = {},
    onLaunchAppExternal: (AppItem) -> Unit = {},
    onOpenDexSettings: () -> Unit = {},
    onOpenBluetoothSettings: () -> Unit = {},
    onExitMouseMode: () -> Unit
) {
    val context = LocalContext.current
    val hostView = LocalView.current

    remember(context) {
        DexPeripheralManager.start(context)
        ExternalDisplayManager.start(context)
    }
    val peripherals by DexPeripheralManager.state.collectAsState()
    val extDisplaySnap by ExternalDisplayManager.state.collectAsState()
    val compatRev by DexAppCompatibilityFilter.revisionFlow.collectAsState()
    val appSettings by AppRepository.settingsFlow.collectAsState()
    val floatingKbActive by FlipControlAccessibilityService.floatingKeyboardActiveFlow.collectAsState()
    val appRepo = remember(context) { AppRepository(context.applicationContext) }
    val quickActions = remember(context) { QuickActionsController(context.applicationContext) }
    var selectedPlacement by remember { mutableStateOf(CoverWorkspaceService.activeDexPlacement) }

    // Lọc 100% danh sách ứng dụng hiển thị trong khay Điều khiển DeX — chỉ giữ app chạy độc lập trên DeX!
    val compatibleQuickApps = remember(pinnedApps, targetMouseDisplayId, compatRev, appSettings.hiddenPackages) {
        DexAppCompatibilityFilter.filterAppsForExternalDex(
            context = context,
            apps = pinnedApps,
            externalDisplayId = targetMouseDisplayId,
            hiddenPackages = appSettings.hiddenPackages
        )
    }

    var sensitivity by remember(initialSensitivity) { mutableFloatStateOf(initialSensitivity.coerceIn(0.6f, 3.0f)) }
    var naturalScrolling by remember { mutableStateOf(true) }
    var rotatePad90 by remember { mutableStateOf(false) }
    var showGuideAndSettings by remember { mutableStateOf(false) }
    var showRemotePanel by remember { mutableStateOf(false) }
    var hasTouchedOnce by remember { mutableStateOf(false) }
    var isHoldingDrag by remember { mutableStateOf(false) }
    var pointerCaptureActive by remember { mutableStateOf(false) }
    var captureHostView by remember { mutableStateOf<DexHardwareMouseCaptureView?>(null) }

    var cursorXNorm by remember { mutableFloatStateOf(0.5f) }
    var cursorYNorm by remember { mutableFloatStateOf(0.5f) }
    var subtleStatusText by remember { mutableStateOf("") }
    var lastSingleTapTimeMs by remember { mutableLongStateOf(0L) }
    val latestHasMouse by rememberUpdatedState(peripherals.hasMouse)

    // Ẩn con trỏ chuột hệ thống trên TOÀN BỘ cửa sổ điện thoại trong suốt phiên Điều khiển DeX!
    DisposableEffect(hostView) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                hostView.rootView?.pointerIcon = PointerIcon.getSystemIcon(context, PointerIcon.TYPE_NULL)
                hostView.pointerIcon = PointerIcon.getSystemIcon(context, PointerIcon.TYPE_NULL)
            }
        }
        onDispose {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !ExternalDisplayManager.state.value.activeDisplay.isConnected) {
                runCatching {
                    hostView.rootView?.pointerIcon = PointerIcon.getSystemIcon(context, PointerIcon.TYPE_ARROW)
                    hostView.pointerIcon = PointerIcon.getSystemIcon(context, PointerIcon.TYPE_ARROW)
                }
            }
        }
    }

    // Tự động khóa chuột ngoài (USB / Bluetooth) sang màn hình DeX ngay khi phát hiện (0 cần bấm thủ công!)
    LaunchedEffect(peripherals.hasMouse, captureHostView) {
        if (peripherals.hasMouse) {
            captureHostView?.ensurePointerCaptured()
        }
    }

    LaunchedEffect(subtleStatusText, isHoldingDrag) {
        if (subtleStatusText.isNotEmpty() && !isHoldingDrag) {
            delay(1_500L)
            subtleStatusText = ""
        }
    }

    val applyUnrestrictedDelta: (Float, Float) -> Unit = remember(rotatePad90) {
        { rawDx, rawDy ->
            val dxPx = if (rotatePad90) rawDy else rawDx
            val dyPx = if (rotatePad90) -rawDx else rawDy
            val liveDisp = ExternalDisplayManager.state.value.activeDisplay
            val targetW = liveDisp.widthPx.takeIf { it > 0 }?.toFloat() ?: 1920f
            val targetH = liveDisp.heightPx.takeIf { it > 0 }?.toFloat() ?: 1080f
            val overlayNorm = CoverWorkspaceService.moveOverlayCursorBy(dxPx, dyPx)
                ?: FlipControlAccessibilityService.moveSystemCursorBy(dxPx, dyPx)
            if (overlayNorm != null) {
                cursorXNorm = overlayNorm.first
                cursorYNorm = overlayNorm.second
            } else {
                cursorXNorm = (cursorXNorm + dxPx / targetW).coerceIn(0f, 1f)
                cursorYNorm = (cursorYNorm + dyPx / targetH).coerceIn(0f, 1f)
            }
            onCursorMove(cursorXNorm, cursorYNorm)
        }
    }

    val performDragHold: (Boolean) -> Unit = remember {
        { active ->
            val handledByDex = onCursorDragHold(active)
            if (!handledByDex || !active) {
                FlipControlAccessibilityService.setSystemDragHold(active)
            }
        }
    }

    val performSelectAction: () -> Unit = remember(targetMouseDisplayId) {
        {
            val now = System.currentTimeMillis()
            val isDoubleTap = (now - lastSingleTapTimeMs) in 35L..220L
            lastSingleTapTimeMs = if (isDoubleTap) 0L else now
            if (isDoubleTap) {
                val dexDbl = onCursorDoubleClick()
                if (!dexDbl) {
                    val accOk = FlipControlAccessibilityService.doubleClickAtSystemCursor()
                    if (!accOk && WirelessAdbEngine.isConnected()) {
                        val px = CoverWorkspaceService.getOverlayCursorPx()
                            ?: ExternalDisplayManager.mapNormalizedToActiveDisplayPx(cursorXNorm, cursorYNorm)
                        CoverWorkspaceService.pulseOverlayCursorClick()
                        WirelessAdbEngine.dispatchTapOnDisplayAsync(targetMouseDisplayId, px.first, px.second)
                    }
                }
            } else {
                val dexClicked = onCursorClick()
                if (!dexClicked) {
                    val accOk = FlipControlAccessibilityService.clickAtSystemCursor()
                    if (!accOk && WirelessAdbEngine.isConnected()) {
                        val px = CoverWorkspaceService.getOverlayCursorPx()
                            ?: ExternalDisplayManager.mapNormalizedToActiveDisplayPx(cursorXNorm, cursorYNorm)
                        CoverWorkspaceService.pulseOverlayCursorClick()
                        WirelessAdbEngine.dispatchTapOnDisplayAsync(targetMouseDisplayId, px.first, px.second)
                    }
                }
            }
        }
    }

    val performContextAction: () -> Unit = remember(targetMouseDisplayId) {
        {
            val dexMenu = onCursorRightClick()
            if (!dexMenu) {
                val accOk = FlipControlAccessibilityService.longPressAtSystemCursor()
                if (!accOk && WirelessAdbEngine.isConnected()) {
                    val px = CoverWorkspaceService.getOverlayCursorPx()
                        ?: ExternalDisplayManager.mapNormalizedToActiveDisplayPx(cursorXNorm, cursorYNorm)
                    WirelessAdbEngine.dispatchSwipeOnDisplayAsync(
                        targetMouseDisplayId, px.first, px.second, px.first, px.second, 520L
                    )
                }
            }
        }
    }

    val performScroll: (Float, Float) -> Unit = remember(naturalScrolling, rotatePad90, targetMouseDisplayId) {
        { rawDx, rawDy ->
            val sx = if (rotatePad90) rawDy else rawDx
            val sy = if (rotatePad90) -rawDx else rawDy
            val dir = if (naturalScrolling) 1f else -1f
            val dexScrolled = onCursorScroll(sx * dir, sy * dir)
            if (!dexScrolled) {
                val accOk = FlipControlAccessibilityService.scrollAtSystemCursor(sx * dir, sy * dir)
                if (!accOk && WirelessAdbEngine.isConnected()) {
                    val px = CoverWorkspaceService.getOverlayCursorPx()
                        ?: ExternalDisplayManager.mapNormalizedToActiveDisplayPx(cursorXNorm, cursorYNorm)
                    val liveDisp = ExternalDisplayManager.state.value.activeDisplay
                    val maxX = (liveDisp.widthPx.takeIf { it > 0 } ?: 1920) - 10f
                    val maxY = (liveDisp.heightPx.takeIf { it > 0 } ?: 1080) - 10f
                    WirelessAdbEngine.dispatchSwipeOnDisplayAsync(
                        targetMouseDisplayId,
                        px.first, px.second,
                        (px.first + sx * dir).coerceIn(10f, maxX),
                        (px.second + sy * dir).coerceIn(10f, maxY),
                        100L
                    )
                }
            }
        }
    }

    val sendRemoteKeyToDex: (Int, String) -> Unit = remember(targetMouseDisplayId) {
        { keyCode, label ->
            if (WirelessAdbEngine.isConnected() && targetMouseDisplayId != android.view.Display.DEFAULT_DISPLAY) {
                WirelessAdbEngine.sendKeyEventOnDisplayAsync(targetMouseDisplayId, keyCode)
            } else {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> performScroll(0f, 180f)
                    KeyEvent.KEYCODE_DPAD_DOWN -> performScroll(0f, -180f)
                    KeyEvent.KEYCODE_DPAD_LEFT -> performScroll(180f, 0f)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> performScroll(-180f, 0f)
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> performSelectAction()
                    KeyEvent.KEYCODE_BACK -> onSendBackDex()
                }
            }
            subtleStatusText = label
        }
    }

    val recenterControlFocus: () -> Unit = remember {
        {
            val norm = CoverWorkspaceService.recenterOverlayCursor()
                ?: FlipControlAccessibilityService.recenterSystemCursor()
            cursorXNorm = norm?.first ?: 0.5f
            cursorYNorm = norm?.second ?: 0.5f
            onCursorMove(cursorXNorm, cursorYNorm)
            subtleStatusText = "Đã đưa tiêu điểm về giữa màn DeX"
        }
    }

    DisposableEffect(pointerScale, targetMouseDisplayId) {
        if (targetMouseDisplayId != android.view.Display.DEFAULT_DISPLAY) {
            CoverWorkspaceService.setOverlayMouseVisible(true, pointerScale, targetMouseDisplayId)
            if (!CoverWorkspaceService.isOverlayCursorActive) {
                FlipControlAccessibilityService.setSystemMouseVisible(true, pointerScale, targetMouseDisplayId)
            }
            onCursorMove(cursorXNorm, cursorYNorm)
        }
        onDispose {
            if (isHoldingDrag) performDragHold(false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching { captureHostView?.releasePointerCapture() }
            }
            FlipControlAccessibilityService.setSystemMouseVisible(false)
        }
    }

    // Giao diện nền AMOLED thuần (#000000) siêu tiết kiệm pin & không sinh nhiệt GPU
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // =========================================================================
        // 1. THANH TRẠNG THÁI CHẾ ĐỘ ĐIỀU KHIỂN DeX (SIÊU GỌN, TỐI ƯU DIỆN TÍCH)
        // =========================================================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (extDisplaySnap.activeDisplay.isConnected) Color(0xFF38BDF8) else Color(0xFF22C55E))
                )
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = "Điều khiển DeX",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFF8FAFC),
                        maxLines = 1
                    )
                    Text(
                        text = when {
                            peripherals.hasMouse && pointerCaptureActive -> "Chuột ngoài → 100% DeX (đã ẩn trên ĐT)"
                            peripherals.hasMouse -> "${peripherals.shortSummaryVi()} → Toàn màn DeX"
                            extDisplaySnap.activeDisplay.isConnected -> extDisplaySnap.activeDisplay.statusBadgeText()
                            else -> connectedTargetName
                        },
                        fontSize = 10.5.sp,
                        color = Color(0xFF7DD3FC),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CtrlTopIconButton(
                    icon = Icons.Outlined.ScreenRotation,
                    contentDescription = "Xoay vùng điều khiển",
                    active = rotatePad90
                ) {
                    rotatePad90 = !rotatePad90
                    subtleStatusText = if (rotatePad90) "Điều khiển ngang (90°)" else "Điều khiển dọc chuẩn"
                }

                CtrlTopIconButton(
                    icon = Icons.Outlined.Keyboard,
                    contentDescription = "Bàn phím DeX",
                    active = floatingKbActive
                ) {
                    val toggled = FlipControlAccessibilityService.toggleFloatingKeyboard(targetMouseDisplayId)
                    if (toggled) {
                        subtleStatusText = if (!floatingKbActive) "Đã bật bàn phím DeX (${if (appSettings.keyboardVietnameseTelex) "VI" else "EN"})" else "Đã tắt bàn phím DeX"
                    } else {
                        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                        @Suppress("DEPRECATION")
                        imm?.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0)
                        hostView.requestFocus()
                    }
                }

                CtrlTopIconButton(
                    icon = Icons.Outlined.Tune,
                    contentDescription = "Tùy chỉnh điều khiển DeX",
                    active = showGuideAndSettings
                ) {
                    showGuideAndSettings = true
                }

                CtrlTopIconButton(
                    icon = Icons.Outlined.Close,
                    contentDescription = "Thoát chế độ điều khiển DeX",
                    active = false
                ) {
                    onExitMouseMode()
                }
            }
        }

        // Banner Watchdog 15s (chỉ hiện khi đang đổi độ phân giải/DPI)
        if (extDisplaySnap.watchdog.active) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF172554))
                    .border(1.dp, Color(0xFF38BDF8), RoundedCornerShape(14.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "${extDisplaySnap.watchdog.summaryText} · Hoàn tác ${extDisplaySnap.watchdog.secondsRemaining}s",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFE0F2FE),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF16A34A))
                        .clickable { ExternalDisplayManager.confirmKeepGeometry() }
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    Text("✓ Giữ", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFFDC2626))
                        .clickable { ExternalDisplayManager.revertGeometryImmediately("controller_revert") }
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    Text("↺ Hủy", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }

        // =========================================================================
        // 2. BỀ MẶT ĐIỀU KHIỂN TRÀN VIỀN 100% — KHÔNG GIỚI HẠN PHẠM VI TRÊN ĐIỆN THOẠI!
        // =========================================================================
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(if (isHoldingDrag) Color(0xFF0A1426) else Color(0xFF06090F))
                .pointerInput(sensitivity, naturalScrolling, rotatePad90) {
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        hasTouchedOnce = true
                        val downTime = System.currentTimeMillis()
                        val quickTapDragCandidate = (downTime - lastSingleTapTimeMs) in 35L..260L
                        var maxPointers = 1
                        var totalTravel = 0f
                        var scrollAccumY = 0f
                        var scrollAccumX = 0f
                        var dragEngaged = false
                        var lastPositions = mutableMapOf(firstDown.id to firstDown.position)

                        val liveDisp = ExternalDisplayManager.state.value.activeDisplay
                        val extW = liveDisp.widthPx.takeIf { it > 0 }?.toFloat() ?: 1920f
                        val extH = liveDisp.heightPx.takeIf { it > 0 }?.toFloat() ?: 1080f
                        // Hệ số tỉ lệ tự thích ứng theo độ phân giải thực của màn hình DeX (FHD/2K/4K) ->
                        // 1 nét vuốt tự nhiên phủ trọn 100% chiều rộng & chiều cao màn hình DeX, KHÔNG giới hạn phạm vi!
                        val scaleX = (extW / size.width.coerceAtLeast(1).toFloat()).coerceIn(1.15f, 3.6f)
                        val scaleY = (extH / size.height.coerceAtLeast(1).toFloat()).coerceIn(1.15f, 3.6f)
                        val edgeZonePx = 42f

                        while (true) {
                            val event = awaitPointerEvent()
                            val activeChanges = event.changes.filter { it.pressed }
                            if (activeChanges.size > maxPointers) maxPointers = activeChanges.size
                            if (activeChanges.isEmpty()) break

                            if (activeChanges.size == 1 && maxPointers == 1) {
                                val c = activeChanges.first()
                                val prev = lastPositions[c.id] ?: c.position
                                val delta = c.position - prev
                                val dist = hypot(delta.x, delta.y)
                                totalTravel += dist

                                val shouldStartDrag = !dragEngaged && dist > 1.2f && (
                                    (quickTapDragCandidate && totalTravel > 4f) ||
                                        (totalTravel < 15f && (System.currentTimeMillis() - downTime) > 300L)
                                    )
                                if (shouldStartDrag) {
                                    dragEngaged = true
                                    isHoldingDrag = true
                                    performDragHold(true)
                                    subtleStatusText = "Đang kéo thả cửa sổ DeX"
                                }

                                if (dist > 0.12f) {
                                    val accel = (1.0f + (dist / 16f).pow(1.15f)).coerceAtMost(3.4f)
                                    // Tăng lực trượt biên khi ngón tay sát mép điện thoại -> luôn chạm tới 4 góc DeX không bị vướng mép!
                                    val nearEdge = c.position.x < edgeZonePx ||
                                        c.position.x > (size.width - edgeZonePx) ||
                                        c.position.y < edgeZonePx ||
                                        c.position.y > (size.height - edgeZonePx)
                                    val edgeBoost = if (nearEdge) 1.38f else 1.0f
                                    applyUnrestrictedDelta(
                                        delta.x * scaleX * sensitivity * accel * edgeBoost,
                                        delta.y * scaleY * sensitivity * accel * edgeBoost
                                    )
                                }
                                c.consume()
                            } else if (activeChanges.size == 2) {
                                var avgDx = 0f
                                var avgDy = 0f
                                activeChanges.forEach { c ->
                                    val prev = lastPositions[c.id] ?: c.position
                                    avgDx += (c.position.x - prev.x)
                                    avgDy += (c.position.y - prev.y)
                                    c.consume()
                                }
                                avgDx /= 2f
                                avgDy /= 2f
                                totalTravel += hypot(avgDx, avgDy)
                                scrollAccumX += avgDx
                                scrollAccumY += avgDy

                                if (abs(scrollAccumY) > 15f) {
                                    performScroll(0f, scrollAccumY * 3.2f)
                                    scrollAccumY = 0f
                                } else if (abs(scrollAccumX) > 20f) {
                                    performScroll(scrollAccumX * 3.2f, 0f)
                                    scrollAccumX = 0f
                                }
                            } else if (activeChanges.size >= 3) {
                                var avgDx = 0f
                                var avgDy = 0f
                                activeChanges.forEach { c ->
                                    val prev = lastPositions[c.id] ?: c.position
                                    avgDx += (c.position.x - prev.x)
                                    avgDy += (c.position.y - prev.y)
                                    c.consume()
                                }
                                scrollAccumX += avgDx / activeChanges.size
                                scrollAccumY += avgDy / activeChanges.size
                                totalTravel += hypot(avgDx, avgDy)
                            }

                            lastPositions = activeChanges.associate { it.id to it.position }.toMutableMap()
                        }

                        if (dragEngaged) {
                            isHoldingDrag = false
                            performDragHold(false)
                            subtleStatusText = ""
                        } else {
                            val elapsed = System.currentTimeMillis() - downTime
                            if (elapsed < 270L && totalTravel < 24f) {
                                when (maxPointers) {
                                    1 -> performSelectAction()
                                    2 -> {
                                        performContextAction()
                                        subtleStatusText = "Menu ngữ cảnh DeX"
                                    }
                                    3 -> {
                                        onSendBackDex()
                                        subtleStatusText = "Quay lại (DeX)"
                                    }
                                    else -> {
                                        onToggleDexStartMenu()
                                        subtleStatusText = "Ngăn kéo ứng dụng DeX"
                                    }
                                }
                            } else if (maxPointers >= 3) {
                                if (abs(scrollAccumX) > abs(scrollAccumY) && abs(scrollAccumX) > 65f) {
                                    onSendRecentsDex()
                                    subtleStatusText = "Chuyển cửa sổ DeX"
                                } else if (scrollAccumY < -65f) {
                                    onSendRecentsDex()
                                    subtleStatusText = "Đa nhiệm DeX"
                                } else if (scrollAccumY > 65f) {
                                    onShowDesktopDex()
                                    subtleStatusText = "Màn hình chính DeX"
                                }
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            // View bắt chuột ngoài USB / Bluetooth:
            // - Ẩn tuyệt đối con trỏ trên điện thoại (`TYPE_NULL`).
            // - Tự động kích hoạt `requestPointerCapture()` -> toàn bộ chuột ngoài chạy 100% trên màn hình DeX!
            AndroidView(
                factory = { ctx ->
                    var hoverPrevX = Float.NaN
                    var hoverPrevY = Float.NaN
                    DexHardwareMouseCaptureView(
                        context = ctx,
                        shouldCaptureExternalMouse = { latestHasMouse },
                        onCaptureStateChanged = { captured ->
                            pointerCaptureActive = captured
                            if (captured) {
                                subtleStatusText = "Chuột ngoài → 100% màn DeX"
                            }
                        }
                    ).apply {
                        setOnHoverListener { v, ev ->
                            val isExtMouse = (ev.source and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE ||
                                (ev.source and InputDevice.SOURCE_MOUSE_RELATIVE) == InputDevice.SOURCE_MOUSE_RELATIVE
                            if (isExtMouse) {
                                hasTouchedOnce = true
                                (v as? DexHardwareMouseCaptureView)?.ensurePointerCaptured()
                                when (ev.actionMasked) {
                                    MotionEvent.ACTION_HOVER_ENTER -> {
                                        hoverPrevX = ev.x
                                        hoverPrevY = ev.y
                                    }
                                    MotionEvent.ACTION_HOVER_EXIT -> {
                                        hoverPrevX = Float.NaN
                                        hoverPrevY = Float.NaN
                                    }
                                    MotionEvent.ACTION_HOVER_MOVE -> {
                                        if (!hoverPrevX.isNaN() && !hoverPrevY.isNaN()) {
                                            val dx = (ev.x - hoverPrevX) * sensitivity * 1.65f
                                            val dy = (ev.y - hoverPrevY) * sensitivity * 1.65f
                                            if (dx != 0f || dy != 0f) {
                                                applyUnrestrictedDelta(dx, dy)
                                            }
                                        }
                                        hoverPrevX = ev.x
                                        hoverPrevY = ev.y
                                    }
                                }
                                return@setOnHoverListener true
                            }
                            false
                        }
                        setOnGenericMotionListener { v, ev ->
                            val isExtMouse = (ev.source and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE ||
                                (ev.source and InputDevice.SOURCE_MOUSE_RELATIVE) == InputDevice.SOURCE_MOUSE_RELATIVE
                            if (isExtMouse) {
                                (v as? DexHardwareMouseCaptureView)?.ensurePointerCaptured()
                                if (ev.actionMasked == MotionEvent.ACTION_SCROLL) {
                                    val vs = ev.getAxisValue(MotionEvent.AXIS_VSCROLL)
                                    val hs = ev.getAxisValue(MotionEvent.AXIS_HSCROLL)
                                    if (vs != 0f || hs != 0f) {
                                        performScroll(hs * 135f, vs * 155f)
                                    }
                                    return@setOnGenericMotionListener true
                                }
                                if (ev.actionMasked == MotionEvent.ACTION_BUTTON_PRESS) {
                                    when (ev.actionButton) {
                                        MotionEvent.BUTTON_PRIMARY -> performSelectAction()
                                        MotionEvent.BUTTON_SECONDARY -> performContextAction()
                                        MotionEvent.BUTTON_TERTIARY, MotionEvent.BUTTON_BACK -> onSendBackDex()
                                    }
                                    return@setOnGenericMotionListener true
                                }
                                return@setOnGenericMotionListener true
                            }
                            false
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            var capturedPrimaryDown = false
                            var capturedDragActive = false
                            var capturedTravel = 0f
                            setOnCapturedPointerListener { _, ev ->
                                hasTouchedOnce = true
                                pointerCaptureActive = true
                                when (ev.actionMasked) {
                                    MotionEvent.ACTION_MOVE, MotionEvent.ACTION_HOVER_MOVE -> {
                                        val dx = ev.x * sensitivity * 1.45f
                                        val dy = ev.y * sensitivity * 1.45f
                                        if (dx != 0f || dy != 0f) {
                                            if (capturedPrimaryDown) {
                                                capturedTravel += hypot(dx, dy)
                                                if (!capturedDragActive && capturedTravel > 8f) {
                                                    capturedDragActive = true
                                                    isHoldingDrag = true
                                                    performDragHold(true)
                                                }
                                            }
                                            applyUnrestrictedDelta(dx, dy)
                                        }
                                        true
                                    }
                                    MotionEvent.ACTION_SCROLL -> {
                                        val vs = ev.getAxisValue(MotionEvent.AXIS_VSCROLL)
                                        val hs = ev.getAxisValue(MotionEvent.AXIS_HSCROLL)
                                        if (vs != 0f || hs != 0f) performScroll(hs * 135f, vs * 155f)
                                        true
                                    }
                                    MotionEvent.ACTION_BUTTON_PRESS -> {
                                        when (ev.actionButton) {
                                            MotionEvent.BUTTON_PRIMARY -> {
                                                capturedPrimaryDown = true
                                                capturedDragActive = false
                                                capturedTravel = 0f
                                            }
                                            MotionEvent.BUTTON_SECONDARY -> performContextAction()
                                            MotionEvent.BUTTON_TERTIARY, MotionEvent.BUTTON_BACK -> onSendBackDex()
                                        }
                                        true
                                    }
                                    MotionEvent.ACTION_BUTTON_RELEASE -> {
                                        if (ev.actionButton == MotionEvent.BUTTON_PRIMARY) {
                                            if (capturedDragActive) {
                                                capturedDragActive = false
                                                isHoldingDrag = false
                                                performDragHold(false)
                                            } else if (capturedPrimaryDown) {
                                                performSelectAction()
                                            }
                                            capturedPrimaryDown = false
                                            capturedTravel = 0f
                                        }
                                        true
                                    }
                                    MotionEvent.ACTION_DOWN -> {
                                        if (ev.actionButton == 0 && !capturedPrimaryDown) {
                                            if ((ev.buttonState and MotionEvent.BUTTON_SECONDARY) != 0) performContextAction()
                                            else {
                                                capturedPrimaryDown = true
                                                capturedDragActive = false
                                                capturedTravel = 0f
                                            }
                                        }
                                        true
                                    }
                                    MotionEvent.ACTION_UP -> {
                                        if (ev.actionButton == 0 && capturedPrimaryDown) {
                                            if (capturedDragActive) {
                                                capturedDragActive = false
                                                isHoldingDrag = false
                                                performDragHold(false)
                                            } else {
                                                performSelectAction()
                                            }
                                            capturedPrimaryDown = false
                                            capturedTravel = 0f
                                        }
                                        true
                                    }
                                    else -> true
                                }
                            }
                        }
                        captureHostView = this
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            // Hướng dẫn chìm tối giản (tự mờ đi ngay khi chạm vào bề mặt điều khiển!)
            androidx.compose.animation.AnimatedVisibility(visible = !hasTouchedOnce, enter = fadeIn(), exit = fadeOut()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SettingsRemote,
                        contentDescription = null,
                        tint = if (peripherals.hasAnyExternalInput) Color(0xFF38BDF8) else Color(0xFF475569),
                        modifier = Modifier.size(44.dp)
                    )
                    Text(
                        text = if (peripherals.hasMouse) {
                            "Chuột ngoài đang điều khiển toàn màn DeX"
                        } else {
                            "Chế độ Điều khiển DeX Toàn màn hình"
                        },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (peripherals.hasMouse) Color(0xFF93C5FD) else Color(0xFF94A3B8),
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = if (peripherals.hasMouse) {
                            "Con trỏ đã bị ẩn hoàn toàn trên điện thoại và hiển thị toàn diện trên DeX."
                        } else {
                            "Vuốt tự do khắp màn hình không giới hạn phạm vi\n1 ngón: Điều khiển / Chọn · 2 ngón: Cuộn / Menu · 3 ngón: Quay lại / Desktop"
                        },
                        fontSize = 11.5.sp,
                        color = Color(0xFF64748B),
                        textAlign = TextAlign.Center,
                        lineHeight = 17.sp
                    )
                }
            }

            // Viên thuốc trạng thái phản hồi tinh tế (tự ẩn sau 1.5s)
            androidx.compose.animation.AnimatedVisibility(
                visible = subtleStatusText.isNotEmpty(),
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xCC111827))
                        .border(0.8.dp, Color(0x4D38BDF8), RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = subtleStatusText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFFE0F2FE)
                    )
                }
            }
        }

        // =========================================================================
        // 3. KHAY ĐIỀU KHIỂN NÂNG CAO (CHỌN BỐ CỤC CỬA SỔ · D-PAD · ÂM LƯỢNG · APP ĐỘC LẬP)
        // =========================================================================
        AnimatedVisibility(
            visible = showRemotePanel,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0A0F1A))
                    .border(0.8.dp, Color(0xFF1E293B))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Hàng 1: 4 chế độ cửa sổ DeX
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val isPort = extDisplaySnap.activeDisplay.isPortrait
                    listOf(
                        DexWindowPlacement.FLOATING to "Cửa sổ",
                        DexWindowPlacement.LEFT_HALF to if (isPort) "Trên" else "Trái 50%",
                        DexWindowPlacement.RIGHT_HALF to if (isPort) "Dưới" else "Phải 50%",
                        DexWindowPlacement.FULLSCREEN to "Toàn màn"
                    ).forEach { (mode, lbl) ->
                        val sel = selectedPlacement == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (sel) Color(0xFF2563EB) else Color(0xFF161E2E))
                                .clickable {
                                    selectedPlacement = mode
                                    CoverWorkspaceService.activeDexPlacement = mode
                                    subtleStatusText = "Cửa sổ DeX: $lbl"
                                }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(lbl, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
                        }
                    }
                }

                // Hàng 2: Điều khiển D-Pad + Âm lượng DeX nhanh
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RemoteMiniKey("◀", Modifier.weight(1f)) { sendRemoteKeyToDex(KeyEvent.KEYCODE_DPAD_LEFT, "Trái") }
                    RemoteMiniKey("▲", Modifier.weight(1f)) { sendRemoteKeyToDex(KeyEvent.KEYCODE_DPAD_UP, "Lên") }
                    RemoteMiniKey("OK", Modifier.weight(1.1f), highlight = true) { performSelectAction() }
                    RemoteMiniKey("▼", Modifier.weight(1f)) { sendRemoteKeyToDex(KeyEvent.KEYCODE_DPAD_DOWN, "Xuống") }
                    RemoteMiniKey("▶", Modifier.weight(1f)) { sendRemoteKeyToDex(KeyEvent.KEYCODE_DPAD_RIGHT, "Phải") }
                    RemoteMiniKey("Vol−", Modifier.weight(1f)) {
                        quickActions.stepMediaVolume(-1)
                        subtleStatusText = "Giảm âm lượng"
                    }
                    RemoteMiniKey("Vol+", Modifier.weight(1f)) {
                        quickActions.stepMediaVolume(1)
                        subtleStatusText = "Tăng âm lượng"
                    }
                }

                // Hàng 3: Ứng dụng mở độc lập trên màn hình rời DeX (đã lọc 100% app tương thích!)
                if (compatibleQuickApps.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        compatibleQuickApps.forEach { app ->
                            val bmp = remember(app.packageName, app.iconImageBitmap, app.iconBitmap) {
                                app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                            }
                            Column(
                                modifier = Modifier
                                    .width(56.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        onLaunchAppExternal(app)
                                        subtleStatusText = "Mở ${app.label} độc lập trên DeX"
                                        showRemotePanel = false
                                    }
                                    .padding(vertical = 3.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = app.label,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF1E293B)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Outlined.Apps, null, Modifier.size(18.dp), tint = Color.White)
                                    }
                                }
                                Text(
                                    text = app.label,
                                    fontSize = 9.5.sp,
                                    color = Color(0xFFE2E8F0),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        // =========================================================================
        // 4. THANH ĐIỀU KHIỂN ĐÁY GỌN SẠCH (ĐỒNG BỘ 100% MÀN HÌNH DeX)
        // =========================================================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0A0E17))
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            CtrlDockButton(
                icon = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                label = "Quay lại",
                active = false,
                modifier = Modifier.weight(1f)
            ) {
                onSendBackDex()
                subtleStatusText = "Quay lại (DeX)"
            }
            CtrlDockButton(
                icon = Icons.Outlined.RadioButtonUnchecked,
                label = "Desktop",
                active = false,
                modifier = Modifier.weight(1f)
            ) {
                showRemotePanel = false
                onShowDesktopDex()
                subtleStatusText = "Màn hình chính DeX"
            }
            CtrlDockButton(
                icon = Icons.Outlined.ViewWeek,
                label = "Đa nhiệm",
                active = false,
                modifier = Modifier.weight(1f)
            ) {
                onSendRecentsDex()
                subtleStatusText = "Đa nhiệm DeX"
            }
            CtrlDockButton(
                icon = Icons.Outlined.Apps,
                label = "Ứng dụng",
                active = false,
                modifier = Modifier.weight(1f)
            ) {
                onToggleDexStartMenu()
                subtleStatusText = "Ngăn kéo ứng dụng DeX"
            }
            CtrlDockButton(
                icon = Icons.Outlined.SettingsRemote,
                label = "Điều khiển",
                active = showRemotePanel,
                modifier = Modifier.weight(1f)
            ) {
                showRemotePanel = !showRemotePanel
            }
            CtrlDockButton(
                icon = Icons.Outlined.Tune,
                label = "Bảng nhanh",
                active = false,
                modifier = Modifier.weight(1f)
            ) {
                showRemotePanel = false
                onToggleDexQuickPanel()
                subtleStatusText = "Bảng điều khiển nhanh DeX"
            }
        }
    }

    // =========================================================================
    // 5. HỘP THOẠI TÙY CHỈNH CHẾ ĐỘ ĐIỀU KHIỂN DeX
    // =========================================================================
    if (showGuideAndSettings) {
        Dialog(onDismissRequest = { showGuideAndSettings = false }) {
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = Color(0xFF0E1420),
                contentColor = Color.White,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, Color(0xFF24314A), RoundedCornerShape(26.dp))
            ) {
                Column(
                    modifier = Modifier
                        .padding(18.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Chế độ Điều khiển DeX", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            Text("Toàn diện · Không giới hạn phạm vi · Mát máy", fontSize = 11.sp, color = Color(0xFF7DD3FC))
                        }
                        IconButton(onClick = { showGuideAndSettings = false }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Outlined.Close, "Đóng", tint = Color(0xFF94A3B8))
                        }
                    }

                    // Tốc độ điều khiển
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF151E2E))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Độ nhạy điều khiển", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                            Text("${"%.2f".format(sensitivity)}x", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF60A5FA))
                        }
                        Slider(
                            value = sensitivity,
                            onValueChange = { next ->
                                sensitivity = next
                                onSensitivityChanged(next)
                            },
                            valueRange = 0.6f..3.0f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color(0xFF38BDF8),
                                activeTrackColor = Color(0xFF2563EB),
                                inactiveTrackColor = Color(0xFF27344B)
                            )
                        )
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CtrlSheetActionPill("Căn giữa", Icons.Outlined.MyLocation, false, Modifier.weight(1f)) {
                            recenterControlFocus()
                            showGuideAndSettings = false
                        }
                        CtrlSheetActionPill(
                            if (appSettings.keyboardVietnameseTelex) "Gõ: VI Telex" else "Type: EN",
                            Icons.Outlined.Translate,
                            appSettings.keyboardVietnameseTelex,
                            Modifier.weight(1f)
                        ) {
                            val nextVi = !appSettings.keyboardVietnameseTelex
                            appRepo.savePixdeskSettings(appSettings.copy(keyboardVietnameseTelex = nextVi))
                            subtleStatusText = if (nextVi) "Bàn phím DeX: Tiếng Việt (Telex)" else "DeX Keyboard: English"
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CtrlSheetActionPill("Bluetooth", Icons.Outlined.Bluetooth, peripherals.hasAnyExternalInput, Modifier.weight(1f)) {
                            showGuideAndSettings = false
                            onOpenBluetoothSettings()
                        }
                        CtrlSheetActionPill(
                            if (isWirelessAdbConnected) "ADB ✓" else "Gỡ lỗi Wi-Fi",
                            Icons.Outlined.WifiLock,
                            isWirelessAdbConnected,
                            Modifier.weight(1f)
                        ) {
                            showGuideAndSettings = false
                            onOpenWirelessAdb()
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF151E2E))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Cuộn trang tự nhiên (2 ngón)", fontSize = 13.sp, color = Color.White)
                        Switch(checked = naturalScrolling, onCheckedChange = { naturalScrolling = it })
                    }

                    Text(
                        text = "• Toàn màn hình điện thoại là bề mặt điều khiển DeX không giới hạn biên.\n• Khi kết nối chuột ngoài (USB / Bluetooth), con trỏ tự động ẩn trên điện thoại và chạy toàn diện trên DeX.\n• 1 ngón: Điều khiển / Chọn / Kéo thả · 2 ngón: Cuộn / Menu · 3 ngón: Quay lại / Desktop / Đa nhiệm.",
                        fontSize = 11.sp,
                        color = Color(0xFF94A3B8),
                        lineHeight = 16.sp
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { showGuideAndSettings = false; onOpenDexSettings() },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("Hình nền DeX", fontSize = 12.sp) }
                        if (!FlipControlAccessibilityService.isEnabled) {
                            Button(
                                onClick = { showGuideAndSettings = false; onOpenPermissionWizard() },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp)
                            ) { Text("Bật Trợ năng", fontSize = 12.sp) }
                        } else {
                            Button(
                                onClick = { showGuideAndSettings = false; onToggleDexNotifications() },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp)
                            ) { Text("Thông báo DeX", fontSize = 12.sp) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteMiniKey(
    label: String,
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(if (highlight) Color(0xFF2563EB) else Color(0xFF162033))
            .border(0.8.dp, if (highlight) Color(0xFF60A5FA) else Color(0xFF26334D), RoundedCornerShape(11.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 1
        )
    }
}

@Composable
private fun CtrlTopIconButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(if (active) Color(0xFF1D4ED8) else Color(0xFF111622))
            .border(0.8.dp, if (active) Color(0xFF60A5FA) else Color(0xFF222B3E), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (active) Color.White else Color(0xFFCBD5E1),
            modifier = Modifier.size(17.dp)
        )
    }
}

@Composable
private fun CtrlDockButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) Color(0x332563EB) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 5.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) Color(0xFF60A5FA) else Color(0xFFE2E8F0),
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Medium,
            color = if (active) Color(0xFF93C5FD) else Color(0xFF94A3B8),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CtrlSheetActionPill(
    label: String,
    icon: ImageVector,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) Color(0xFF1D4ED8) else Color(0xFF172033))
            .border(0.8.dp, if (active) Color(0xFF60A5FA) else Color(0xFF27344E), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, label, Modifier.size(15.dp), tint = Color.White)
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
