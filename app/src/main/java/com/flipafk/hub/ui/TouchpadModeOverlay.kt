package com.flipafk.hub.ui

import android.content.Context
import android.os.Build
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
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
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.dex.DexPeripheralManager
import com.flipafk.hub.dex.ExternalDisplayManager
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.mouse.AirMouseGyroController
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.service.FlipControlAccessibilityService
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow

/**
 * Bàn di chuột Samsung DeX thiết kế chuẩn Samsung Galaxy S24 Ultra (One UI 9):
 * - Nền đen thuần AMOLED (#000000) chống lưu ảnh + mặt cảm ứng tối giản bo tròn viền mảnh chuẩn S24 Ultra.
 * - Thanh đỉnh tối giản: Trạng thái Samsung DeX + 4 nút tròn (Xoay · Bàn phím · Cài đặt & Cử chỉ · Thoát).
 * - Tích hợp vùng Clickpad vật lý (Chuột trái | Chuột phải) liền mạch ngay đáy mặt bàn di chuột.
 * - Thanh điều khiển Samsung DeX chuyên nghiệp: Quay lại · Desktop · Đa nhiệm · Ứng dụng DeX · Tìm kiếm · Bảng nhanh.
 * - Điện thoại giữ nguyên vai trò Bàn di chuột & Điều khiển DeX — ứng dụng chạy hoàn toàn trên màn hình rời / TV.
 */
@Composable
fun TouchpadModeOverlay(
    connectedTargetName: String,
    targetMouseDisplayId: Int,
    pinnedApps: List<AppItem> = emptyList(),
    pointerScale: Float = 1.0f,
    initialSensitivity: Float = 1.35f,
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
    val appSettings by AppRepository.settingsFlow.collectAsState()
    val floatingKbActive by FlipControlAccessibilityService.floatingKeyboardActiveFlow.collectAsState()
    val appRepo = remember(context) { AppRepository(context.applicationContext) }
    var selectedPlacement by remember { mutableStateOf(CoverWorkspaceService.activeDexPlacement) }

    var sensitivity by remember(initialSensitivity) { mutableFloatStateOf(initialSensitivity.coerceIn(0.6f, 3.0f)) }
    var naturalScrolling by remember { mutableStateOf(true) }
    var rotatePad90 by remember { mutableStateOf(false) }
    var airGyroEnabled by remember { mutableStateOf(false) }
    var showGuideAndSettings by remember { mutableStateOf(false) }
    var showRemoteAppsBar by remember { mutableStateOf(false) }
    var hasTouchedOnce by remember { mutableStateOf(false) }
    var isHoldingDrag by remember { mutableStateOf(false) }
    var pointerCaptureActive by remember { mutableStateOf(false) }
    var captureHostView by remember { mutableStateOf<View?>(null) }

    var cursorXNorm by remember { mutableFloatStateOf(0.5f) }
    var cursorYNorm by remember { mutableFloatStateOf(0.5f) }
    var subtleStatusText by remember { mutableStateOf("") }
    var lastSingleTapTimeMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(subtleStatusText, isHoldingDrag) {
        if (subtleStatusText.isNotEmpty() && !isHoldingDrag) {
            delay(1_600L)
            subtleStatusText = ""
        }
    }

    val applyRelativeDelta: (Float, Float) -> Unit = remember(rotatePad90) {
        { rawDx, rawDy ->
            val dxPx = if (rotatePad90) rawDy else rawDx
            val dyPx = if (rotatePad90) -rawDx else rawDy
            val liveDisp = ExternalDisplayManager.state.value.activeDisplay
            val targetW = liveDisp.widthPx.takeIf { it > 0 }?.toFloat() ?: 1280f
            val targetH = liveDisp.heightPx.takeIf { it > 0 }?.toFloat() ?: 720f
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

    val performLeftClick: () -> Unit = remember(targetMouseDisplayId) {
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

    val performRightClick: () -> Unit = remember(targetMouseDisplayId) {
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
                    val maxX = (liveDisp.widthPx.takeIf { it > 0 } ?: 1280) - 10f
                    val maxY = (liveDisp.heightPx.takeIf { it > 0 } ?: 720) - 10f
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

    val recenterPointer: () -> Unit = remember {
        {
            val norm = CoverWorkspaceService.recenterOverlayCursor()
                ?: FlipControlAccessibilityService.recenterSystemCursor()
            cursorXNorm = norm?.first ?: 0.5f
            cursorYNorm = norm?.second ?: 0.5f
            onCursorMove(cursorXNorm, cursorYNorm)
            subtleStatusText = "Đã đưa con trỏ về giữa màn DeX"
        }
    }

    DisposableEffect(pointerScale, targetMouseDisplayId) {
        CoverWorkspaceService.setOverlayMouseVisible(true, pointerScale, targetMouseDisplayId)
        if (!CoverWorkspaceService.isOverlayCursorActive) {
            FlipControlAccessibilityService.setSystemMouseVisible(true, pointerScale, targetMouseDisplayId)
        }
        onCursorMove(cursorXNorm, cursorYNorm)
        onDispose {
            if (isHoldingDrag) performDragHold(false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching { captureHostView?.releasePointerCapture() }
            }
            FlipControlAccessibilityService.setSystemMouseVisible(false)
        }
    }

    val requestHardwarePointerCapture: () -> Unit = remember {
        {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                captureHostView?.let { v ->
                    if (v.hasPointerCapture()) {
                        runCatching { v.releasePointerCapture() }
                        pointerCaptureActive = false
                        subtleStatusText = "Đã thả chuột USB/BT"
                    } else {
                        v.requestFocus()
                        runCatching { v.requestPointerCapture() }
                        pointerCaptureActive = true
                        subtleStatusText = "Đã khoá chuột USB/BT sang màn DeX"
                    }
                }
            }
        }
    }

    val gyroController = remember {
        AirMouseGyroController(context) { dx, dy -> applyRelativeDelta(dx, dy) }
    }
    LaunchedEffect(sensitivity) { gyroController.sensitivity = sensitivity }
    DisposableEffect(airGyroEnabled) {
        if (airGyroEnabled) gyroController.start() else gyroController.stop()
        onDispose { gyroController.stop() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        // =========================================================================
        // 1. THANH ĐỈNH CHUẨN SAMSUNG GALAXY S24 ULTRA DeX TOUCHPAD (SIÊU GỌN)
        // =========================================================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(if (extDisplaySnap.activeDisplay.isConnected) Color(0xFF38BDF8) else Color(0xFF22C55E))
                )
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = "Samsung DeX",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFF8FAFC),
                        letterSpacing = 0.2.sp,
                        maxLines = 1
                    )
                    Text(
                        text = when {
                            extDisplaySnap.activeDisplay.isConnected -> extDisplaySnap.activeDisplay.statusBadgeText()
                            peripherals.hasAnyExternalInput -> peripherals.shortSummaryVi()
                            else -> connectedTargetName
                        },
                        fontSize = 11.sp,
                        color = Color(0xFF7DD3FC),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                S24TopIconButton(
                    icon = Icons.Outlined.ScreenRotation,
                    contentDescription = "Xoay bàn di chuột",
                    active = rotatePad90
                ) {
                    rotatePad90 = !rotatePad90
                    subtleStatusText = if (rotatePad90) "Bàn di chuột ngang (90°)" else "Bàn di chuột dọc chuẩn"
                }

                S24TopIconButton(
                    icon = Icons.Outlined.Keyboard,
                    contentDescription = "Bàn phím ảo DeX",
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

                S24TopIconButton(
                    icon = Icons.Outlined.Tune,
                    contentDescription = "Cài đặt & Cử chỉ bàn di chuột",
                    active = showGuideAndSettings || pointerCaptureActive
                ) {
                    showGuideAndSettings = true
                }

                S24TopIconButton(
                    icon = Icons.Outlined.Close,
                    contentDescription = "Thoát bàn di chuột DeX",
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
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF172554))
                    .border(1.dp, Color(0xFF38BDF8), RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "${extDisplaySnap.watchdog.summaryText} · Tự hoàn tác ${extDisplaySnap.watchdog.secondsRemaining}s",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFE0F2FE),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF16A34A))
                        .clickable { ExternalDisplayManager.confirmKeepGeometry() }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text("✓ Giữ", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFDC2626))
                        .clickable { ExternalDisplayManager.revertGeometryImmediately("touchpad_revert") }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text("↺ Hủy", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }

        // =========================================================================
        // 2. MẶT BÀN DI CHUỘT CẢM ỨNG CHUẨN S24 ULTRA + CLICKPAD VẬT LÝ Ở ĐÁY
        // =========================================================================
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF0C1018), Color(0xFF070A10))
                    )
                )
                .border(
                    width = if (isHoldingDrag) 1.5.dp else 1.dp,
                    color = if (isHoldingDrag) Color(0xFF38BDF8) else Color(0xFF1E2638),
                    shape = RoundedCornerShape(26.dp)
                )
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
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
                                        subtleStatusText = "Đang kéo thả cửa sổ"
                                    }

                                    if (dist > 0.15f) {
                                        val accel = (1.28f + (dist / 13f).pow(1.18f)).coerceAtMost(3.8f)
                                        applyRelativeDelta(delta.x * sensitivity * accel, delta.y * sensitivity * accel)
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

                                    if (abs(scrollAccumY) > 16f) {
                                        performScroll(0f, scrollAccumY * 3.1f)
                                        scrollAccumY = 0f
                                    } else if (abs(scrollAccumX) > 22f) {
                                        performScroll(scrollAccumX * 3.1f, 0f)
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
                                        1 -> performLeftClick()
                                        2 -> {
                                            performRightClick()
                                            subtleStatusText = "Menu chuột phải"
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
                                        subtleStatusText = "Màn hình chính Samsung DeX"
                                    }
                                }
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                // View bắt PointerCapture (API 26+) cho chuột USB Hub & chuột Bluetooth mượt 1000Hz
                AndroidView(
                    factory = { ctx ->
                        View(ctx).apply {
                            isFocusable = true
                            isFocusableInTouchMode = true
                            setOnHoverListener { v, ev ->
                                if ((ev.source and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE && v.width > 0 && v.height > 0) {
                                    hasTouchedOnce = true
                                    val nx = (ev.x / v.width.toFloat()).coerceIn(0f, 1f)
                                    val ny = (ev.y / v.height.toFloat()).coerceIn(0f, 1f)
                                    cursorXNorm = nx
                                    cursorYNorm = ny
                                    FlipControlAccessibilityService.setSystemCursorNormalized(nx, ny)
                                    CoverWorkspaceService.setOverlayCursorNormalized(nx, ny)
                                    onCursorMove(nx, ny)
                                }
                                false
                            }
                            setOnGenericMotionListener { _, ev ->
                                if ((ev.source and InputDevice.SOURCE_CLASS_POINTER) != 0 && ev.actionMasked == MotionEvent.ACTION_SCROLL) {
                                    val vs = ev.getAxisValue(MotionEvent.AXIS_VSCROLL)
                                    val hs = ev.getAxisValue(MotionEvent.AXIS_HSCROLL)
                                    if (vs != 0f || hs != 0f) {
                                        performScroll(hs * 130f, vs * 150f)
                                        return@setOnGenericMotionListener true
                                    }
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
                                                applyRelativeDelta(dx, dy)
                                            }
                                            true
                                        }
                                        MotionEvent.ACTION_SCROLL -> {
                                            val vs = ev.getAxisValue(MotionEvent.AXIS_VSCROLL)
                                            val hs = ev.getAxisValue(MotionEvent.AXIS_HSCROLL)
                                            if (vs != 0f || hs != 0f) performScroll(hs * 130f, vs * 150f)
                                            true
                                        }
                                        MotionEvent.ACTION_BUTTON_PRESS -> {
                                            when (ev.actionButton) {
                                                MotionEvent.BUTTON_PRIMARY -> {
                                                    capturedPrimaryDown = true
                                                    capturedDragActive = false
                                                    capturedTravel = 0f
                                                }
                                                MotionEvent.BUTTON_SECONDARY -> performRightClick()
                                                MotionEvent.BUTTON_TERTIARY -> onSendBackDex()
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
                                                    performLeftClick()
                                                }
                                                capturedPrimaryDown = false
                                                capturedTravel = 0f
                                            }
                                            true
                                        }
                                        MotionEvent.ACTION_DOWN -> {
                                            if (ev.actionButton == 0 && !capturedPrimaryDown) {
                                                if ((ev.buttonState and MotionEvent.BUTTON_SECONDARY) != 0) performRightClick()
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
                                                    performLeftClick()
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

                // Biểu tượng chìm chuẩn bàn di chuột Samsung Galaxy S24 Ultra (tự mờ đi ngay khi chạm!)
                androidx.compose.animation.AnimatedVisibility(visible = !hasTouchedOnce, enter = fadeIn(), exit = fadeOut()) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 28.dp)
                    ) {
                        Canvas(modifier = Modifier.size(64.dp)) {
                            val strokeCol = if (peripherals.hasAnyExternalInput) Color(0xFF60A5FA) else Color(0xFF334155)
                            drawRoundRect(
                                color = strokeCol,
                                topLeft = Offset(size.width * 0.12f, size.height * 0.16f),
                                size = Size(size.width * 0.76f, size.height * 0.68f),
                                cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                                style = Stroke(width = 2.dp.toPx())
                            )
                            drawLine(
                                color = strokeCol.copy(alpha = 0.6f),
                                start = Offset(size.width * 0.14f, size.height * 0.64f),
                                end = Offset(size.width * 0.86f, size.height * 0.64f),
                                strokeWidth = 1.5.dp.toPx()
                            )
                            drawLine(
                                color = strokeCol.copy(alpha = 0.6f),
                                start = Offset(size.width * 0.5f, size.height * 0.64f),
                                end = Offset(size.width * 0.5f, size.height * 0.84f),
                                strokeWidth = 1.5.dp.toPx()
                            )
                            drawCircle(
                                color = Color(0xFF38BDF8).copy(alpha = 0.85f),
                                radius = 5.dp.toPx(),
                                center = Offset(size.width * 0.5f, size.height * 0.40f)
                            )
                        }
                        Text(
                            text = if (peripherals.hasAnyExternalInput) {
                                "Đã kết nối: ${peripherals.shortSummaryVi()}"
                            } else {
                                "Bàn di chuột Samsung DeX"
                            },
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (peripherals.hasAnyExternalInput) Color(0xFF93C5FD) else Color(0xFF94A3B8),
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "1 ngón: Di chuyển / Chọn · 2 ngón: Cuộn / Chuột phải\n3 ngón: Quay lại / Desktop · 4 ngón: Tất cả ứng dụng",
                            fontSize = 11.5.sp,
                            color = Color(0xFF52627A),
                            textAlign = TextAlign.Center,
                            lineHeight = 17.sp
                        )
                        if (peripherals.hasMouse && !pointerCaptureActive) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(Color(0xFF1D4ED8))
                                    .clickable(onClick = requestHardwarePointerCapture)
                                    .padding(horizontal = 16.dp, vertical = 8.dp)
                            ) {
                                Text("Khoá chuột USB/BT sang màn DeX", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                            }
                        }
                    }
                }

                // Viên thuốc trạng thái phản hồi tinh tế (tự ẩn sau 1.6s)
                androidx.compose.animation.AnimatedVisibility(
                    visible = subtleStatusText.isNotEmpty(),
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xCC111827))
                            .border(0.8.dp, Color(0x4D38BDF8), RoundedCornerShape(18.dp))
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = subtleStatusText,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFFE0F2FE)
                        )
                    }
                }
            }

            // Vùng Clickpad vật lý liền khối đáy mặt cảm ứng (Chuột trái | Chuột phải)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color(0xFF192232))
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .background(Color(0xFF0A0E16)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable {
                            hasTouchedOnce = true
                            performLeftClick()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Chuột trái",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFF94A3B8)
                    )
                }
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(22.dp)
                        .background(Color(0xFF1E293B))
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable {
                            hasTouchedOnce = true
                            performRightClick()
                            subtleStatusText = "Menu chuột phải"
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Chuột phải",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFF94A3B8)
                    )
                }
            }
        }

        // Khay chọn nhanh ứng dụng từ Remote (chỉ trượt lên khi bấm nút Mở nhanh, giữ bàn di chuột sạch bóng!)
        AnimatedVisibility(
            visible = showRemoteAppsBar && pinnedApps.isNotEmpty(),
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xFF0D121D))
                    .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(20.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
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
                                }
                                .padding(vertical = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(lbl, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    pinnedApps.forEach { app ->
                        val bmp = remember(app.packageName, app.iconImageBitmap, app.iconBitmap) {
                            app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                        }
                        Column(
                            modifier = Modifier
                                .width(58.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    onLaunchAppExternal(app)
                                    subtleStatusText = "Đang mở ${app.label} trên DeX"
                                    showRemoteAppsBar = false
                                }
                                .padding(vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = app.label,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                                )
                            } else {
                                Box(
                                    modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF1E293B)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Outlined.Apps, null, Modifier.size(18.dp), tint = Color.White)
                                }
                            }
                            Text(
                                text = app.label,
                                fontSize = 10.sp,
                                color = Color(0xFFE2E8F0),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // =========================================================================
        // 3. THANH ĐIỀU KHIỂN SAMSUNG DeX S24 ULTRA (ĐẸP, ĐỒNG BỘ 100% TASKBAR DeX)
        // =========================================================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 2.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF0C1019))
                .border(0.8.dp, Color(0xFF1E2738), RoundedCornerShape(22.dp))
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            S24DockButton(
                icon = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                label = "Quay lại",
                active = false,
                modifier = Modifier.weight(1f)
            ) {
                onSendBackDex()
                subtleStatusText = "Quay lại (DeX)"
            }
            S24DockButton(
                icon = Icons.Outlined.RadioButtonUnchecked,
                label = "Desktop",
                active = false,
                modifier = Modifier.weight(1f)
            ) {
                showRemoteAppsBar = false
                onShowDesktopDex()
                subtleStatusText = "Màn hình chính DeX"
            }
            S24DockButton(
                icon = Icons.Outlined.ViewWeek,
                label = "Đa nhiệm",
                active = false,
                modifier = Modifier.weight(1f)
            ) {
                onSendRecentsDex()
                subtleStatusText = "Đa nhiệm DeX"
            }
            S24DockButton(
                icon = Icons.Outlined.Apps,
                label = "Ứng dụng",
                active = showRemoteAppsBar,
                modifier = Modifier.weight(1f)
            ) {
                onToggleDexStartMenu()
                subtleStatusText = "Ngăn kéo ứng dụng trên DeX"
            }
            S24DockButton(
                icon = Icons.Outlined.GridView,
                label = "Mở nhanh",
                active = showRemoteAppsBar,
                modifier = Modifier.weight(1f)
            ) {
                if (pinnedApps.isNotEmpty()) {
                    showRemoteAppsBar = !showRemoteAppsBar
                } else {
                    onToggleDexSearch()
                }
            }
            S24DockButton(
                icon = Icons.Outlined.Tune,
                label = "Bảng nhanh",
                active = false,
                modifier = Modifier.weight(1f)
            ) {
                showRemoteAppsBar = false
                onToggleDexQuickPanel()
                subtleStatusText = "Bảng điều khiển nhanh DeX"
            }
        }
    }

    // =========================================================================
    // 4. HỘP THOẠI CÀI ĐẶT BÀN DI CHUỘT CHUẨN SAMSUNG GALAXY S24 ULTRA
    // =========================================================================
    if (showGuideAndSettings) {
        Dialog(onDismissRequest = { showGuideAndSettings = false }) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = Color(0xFF0E1420),
                contentColor = Color.White,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, Color(0xFF24314A), RoundedCornerShape(28.dp))
            ) {
                Column(
                    modifier = Modifier
                        .padding(20.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Bàn di chuột Samsung DeX", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            Text("Chuẩn Samsung Galaxy S24 Ultra · One UI 9", fontSize = 11.sp, color = Color(0xFF7DD3FC))
                        }
                        IconButton(onClick = { showGuideAndSettings = false }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Outlined.Close, "Đóng", tint = Color(0xFF94A3B8))
                        }
                    }

                    // Tốc độ con trỏ mượt
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xFF151E2E))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Tốc độ con trỏ chuột", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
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

                    // Các nút thao tác nhanh (Căn giữa · Chuột USB/BT · Bluetooth · Ngôn ngữ gõ)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        S24SheetActionPill("Căn giữa", Icons.Outlined.MyLocation, false, Modifier.weight(1f)) {
                            recenterPointer()
                            showGuideAndSettings = false
                        }
                        S24SheetActionPill(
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
                        S24SheetActionPill("Bluetooth", Icons.Outlined.Bluetooth, peripherals.hasAnyExternalInput, Modifier.weight(1f)) {
                            showGuideAndSettings = false
                            onOpenBluetoothSettings()
                        }
                        if (peripherals.hasMouse) {
                            S24SheetActionPill(
                                if (pointerCaptureActive) "Thả chuột" else "Khoá chuột",
                                Icons.Outlined.Mouse,
                                pointerCaptureActive,
                                Modifier.weight(1f)
                            ) {
                                requestHardwarePointerCapture()
                                showGuideAndSettings = false
                            }
                        } else {
                            S24SheetActionPill(
                                if (isWirelessAdbConnected) "ADB ✓" else "Gỡ lỗi Wi-Fi",
                                Icons.Outlined.WifiLock,
                                isWirelessAdbConnected,
                                Modifier.weight(1f)
                            ) {
                                showGuideAndSettings = false
                                onOpenWirelessAdb()
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xFF151E2E))
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Cuộn trang tự nhiên (2 ngón)", fontSize = 13.sp, color = Color.White)
                            Switch(checked = naturalScrolling, onCheckedChange = { naturalScrolling = it })
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Chuột bay cảm biến nghiêng", fontSize = 13.sp, color = Color.White)
                            Switch(checked = airGyroEnabled, onCheckedChange = { airGyroEnabled = it })
                        }
                    }

                    Text(
                        text = "• 1 ngón: Di chuyển / Chạm chọn / Nhấn giữ để kéo thả\n• 2 ngón: Cuộn trang / Chạm mở menu chuột phải\n• 3 ngón: Chạm quay lại · Vuốt xuống về Desktop · Vuốt lên Đa nhiệm\n• 4 ngón: Mở Ngăn kéo Ứng dụng DeX · Phím tắt Win / Alt+Tab / Esc",
                        fontSize = 11.5.sp,
                        color = Color(0xFF94A3B8),
                        lineHeight = 17.sp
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
private fun S24TopIconButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(36.dp)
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
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun S24DockButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) Color(0x332563EB) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) Color(0xFF60A5FA) else Color(0xFFE2E8F0),
            modifier = Modifier.size(19.dp)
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
private fun S24SheetActionPill(
    label: String,
    icon: ImageVector,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (active) Color(0xFF1D4ED8) else Color(0xFF172033))
            .border(0.8.dp, if (active) Color(0xFF60A5FA) else Color(0xFF27344E), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, label, Modifier.size(15.dp), tint = Color.White)
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
