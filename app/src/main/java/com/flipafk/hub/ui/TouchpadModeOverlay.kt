package com.flipafk.hub.ui

import android.content.Context
import android.os.Build
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.viewinterop.AndroidView
import com.flipafk.hub.dex.DexPeripheralManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.dex.ExternalDisplayManager
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.mouse.AirMouseGyroController
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.service.FlipControlAccessibilityService
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow

/**
 * Bàn di chuột Samsung DeX thiết kế chuẩn Samsung Galaxy S24 Ultra (One UI):
 * - Toàn màn hình đen thuần OLED (#000000) chống lưu ảnh, tối giản tuyệt đối (không nút màu rườm rà!)
 * - Thanh công cụ góc siêu mảnh: Thông tin màn rời + Nút (?) Hướng dẫn & Tốc độ chuột | Căn giữa · Xoay · Bàn phím ⌨ · Đóng ✕
 * - Đầy đủ cử chỉ đa điểm chuẩn Samsung S24 Ultra DeX:
 *   • 1 ngón trượt: Di chuyển con trỏ mượt với gia tốc tự nhiên trên màn hình rời
 *   • 1 ngón chạm: Nhấp chuột trái (Left click)
 *   • 1 ngón nhấn giữ > 320ms rồi rê: Kéo & thả (Drag & Drop)
 *   • 2 ngón chạm: Nhấp chuột phải (Right click — mở menu ngữ cảnh tại vị trí con trỏ!)
 *   • 2 ngón vuốt: Cuộn trang dọc & ngang mượt mà
 *   • 3 ngón chạm: Quay lại (Back)
 *   • 3 ngón vuốt xuống: Hiện Desktop DeX • Vuốt lên: Gần đây • Trái/Phải: Chuyển ứng dụng
 *   • 4 ngón chạm: Mở / Đóng Ngăn kéo ứng dụng DeX (Start Menu)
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
            subtleStatusText = "Đã đưa con trỏ về giữa"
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
                        subtleStatusText = "Đã khoá chuột USB/BT sang màn DeX (bấm lại icon chuột để thả)"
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
        if (airGyroEnabled) {
            gyroController.start()
        } else {
            gyroController.stop()
        }
        onDispose { gyroController.stop() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // 1. TOÀN BỘ MÀN HÌNH ĐEN AMOLED LÀ BỀ MẶT BÀN DI CHUỘT + BỘ NHẬN CHUỘT USB HUB / BLUETOOTH 1000HZ!
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 48.dp, bottom = 46.dp)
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

                                // Chạm đúp rồi giữ kéo (chuẩn Trackpad PC) HOẶC nhấn giữ > 300ms rồi rê = Kéo thả mượt xuyên app!
                                val shouldStartDrag = !dragEngaged && dist > 1.2f && (
                                    (quickTapDragCandidate && totalTravel > 4f) ||
                                        (totalTravel < 15f && (System.currentTimeMillis() - downTime) > 300L)
                                    )
                                if (shouldStartDrag) {
                                    dragEngaged = true
                                    isHoldingDrag = true
                                    performDragHold(true)
                                    subtleStatusText = "Đang kéo thả"
                                }

                                if (dist > 0.15f) {
                                    // Phản hồi 1:1 không độ trễ với đường cong gia tốc chuẩn PC (nhạy mịn cả khi rê chậm lẫn vẩy nhanh!)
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

                                // Ngưỡng cuộn siêu nhạy 16px -> cuộn 2 ngón mượt liên tục như trackpad laptop!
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
                                        FlipControlAccessibilityService.performBack(targetMouseDisplayId)
                                        subtleStatusText = "Quay lại (DeX)"
                                    }
                                    else -> {
                                        onToggleDexStartMenu()
                                        subtleStatusText = "Ngăn kéo ứng dụng DeX"
                                    }
                                }
                            } else if (maxPointers >= 3) {
                                if (abs(scrollAccumX) > abs(scrollAccumY) && abs(scrollAccumX) > 65f) {
                                    FlipControlAccessibilityService.performRecents(targetMouseDisplayId)
                                    subtleStatusText = "Chuyển cửa sổ (DeX)"
                                } else if (scrollAccumY < -65f) {
                                    FlipControlAccessibilityService.performRecents(targetMouseDisplayId)
                                    subtleStatusText = "Ứng dụng gần đây (DeX)"
                                } else if (scrollAccumY > 65f) {
                                    onShowDesktopDex()
                                    subtleStatusText = "Màn hình chính One UI 9 DeX"
                                }
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            // View nhận PointerCapture (API 26+) cho chuột có dây USB qua Hub & chuột Bluetooth mượt như PC!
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
                                            MotionEvent.BUTTON_TERTIARY -> FlipControlAccessibilityService.performBack(targetMouseDisplayId)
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

            // Hình mờ tối giản chuẩn One UI 9 DeX — tự mờ đi ngay khi chạm để màn đen hoàn toàn
            AnimatedVisibility(visible = !hasTouchedOnce, enter = fadeIn(), exit = fadeOut()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 24.dp)
                ) {
                    Icon(
                        if (peripherals.hasAnyExternalInput) Icons.Outlined.Mouse else Icons.Outlined.TouchApp,
                        contentDescription = null,
                        tint = if (peripherals.hasAnyExternalInput) Color(0xFF60A5FA) else Color(0xFF334155),
                        modifier = Modifier.size(40.dp)
                    )
                    Text(
                        text = if (peripherals.hasAnyExternalInput) {
                            "Đã kết nối: ${peripherals.shortSummaryVi()}"
                        } else {
                            "Bàn di chuột One UI 9 DeX"
                        },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (peripherals.hasAnyExternalInput) Color(0xFF93C5FD) else Color(0xFF64748B),
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = if (peripherals.hasAnyExternalInput) {
                            "Rê chuột USB/BT hoặc dùng ngón tay ngay tại đây · Phím Win: Ứng dụng · Esc: Quay lại"
                        } else {
                            "1 ngón: Di chuyển / Chọn · 2 ngón: Cuộn / Chuột phải\n3 ngón: Quay lại / Desktop · 4 ngón: Tất cả ứng dụng\nHỗ trợ cắm Chuột/Phím có dây qua USB-C Hub hoặc Bluetooth!"
                        },
                        fontSize = 11.sp,
                        color = Color(0xFF475569),
                        textAlign = TextAlign.Center,
                        lineHeight = 16.sp
                    )
                    if (peripherals.hasMouse && !pointerCaptureActive) {
                        Box(
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color(0xFF1D4ED8))
                                .clickable(onClick = requestHardwarePointerCapture)
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                        ) {
                            Text("Khoá chuột USB/BT mượt như PC", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        }
                    }
                }
            }

            if (hasTouchedOnce && subtleStatusText.isNotEmpty()) {
                Text(
                    text = subtleStatusText,
                    fontSize = 11.sp,
                    color = Color(0xFF475569),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp)
                )
            }
        }

        // 2. THANH CÔNG CỤ GÓC TRÊN SIÊU TỐI GIẢN CHUẨN S24 ULTRA (MỜ NHẸ, KHÔNG RƯỜM RÀ)
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF22C55E))
                )
                Text(
                    text = when {
                        extDisplaySnap.activeDisplay.isConnected -> extDisplaySnap.activeDisplay.statusBadgeText()
                        peripherals.hasAnyExternalInput -> "DeX · ${peripherals.shortSummaryVi()}"
                        else -> "DeX · $connectedTargetName"
                    },
                    fontSize = 10.5.sp,
                    color = if (extDisplaySnap.activeDisplay.isConnected || peripherals.hasAnyExternalInput) Color(0xFF93C5FD) else Color(0xFF94A3B8),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 210.dp)
                )
                IconButton(
                    onClick = { showGuideAndSettings = true },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.HelpOutline,
                        contentDescription = "Cử chỉ & Cài đặt chuột",
                        tint = Color(0xFF64748B),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (peripherals.hasMouse) {
                    IconButton(onClick = requestHardwarePointerCapture, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Outlined.Mouse,
                            "Khoá chuột USB/BT sang màn DeX",
                            tint = if (pointerCaptureActive) Color(0xFF22C55E) else Color(0xFF60A5FA),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                IconButton(onClick = onOpenBluetoothSettings, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Outlined.Bluetooth, "Kết nối chuột/phím Bluetooth", tint = Color(0xFF94A3B8), modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = recenterPointer, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Outlined.MyLocation, "Căn giữa", tint = Color(0xFF94A3B8), modifier = Modifier.size(18.dp))
                }
                if (!isWirelessAdbConnected) {
                    IconButton(onClick = onOpenWirelessAdb, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Outlined.WifiLock, "Ghép nối Gỡ lỗi Wi-Fi cho DeX", tint = Color(0xFFF0DCC8), modifier = Modifier.size(18.dp))
                    }
                }
                IconButton(
                    onClick = {
                        rotatePad90 = !rotatePad90
                        subtleStatusText = if (rotatePad90) "Đã xoay ngang bàn di chuột" else "Bàn di chuột hướng chuẩn"
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        Icons.Outlined.ScreenRotation,
                        "Xoay bàn di chuột",
                        tint = if (rotatePad90) Color(0xFF60A5FA) else Color(0xFF94A3B8),
                        modifier = Modifier.size(18.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (appSettings.keyboardVietnameseTelex) Color(0xFF1D4ED8) else Color(0xFF1E293B))
                        .clickable {
                            val nextVi = !appSettings.keyboardVietnameseTelex
                            appRepo.savePixdeskSettings(appSettings.copy(keyboardVietnameseTelex = nextVi))
                            subtleStatusText = if (nextVi) "Bàn phím DeX: Tiếng Việt (Telex)" else "DeX Keyboard: English"
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (appSettings.keyboardVietnameseTelex) "VI" else "EN",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
                IconButton(
                    onClick = {
                        val toggled = FlipControlAccessibilityService.toggleFloatingKeyboard(targetMouseDisplayId)
                        if (toggled) {
                            subtleStatusText = if (!floatingKbActive) "Đã bật bàn phím ảo EN/VI trên DeX" else "Đã tắt bàn phím ảo DeX"
                        } else {
                            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                            @Suppress("DEPRECATION")
                            imm?.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0)
                            hostView.requestFocus()
                        }
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        Icons.Outlined.Keyboard,
                        "Bàn phím ảo DeX (EN/VI Telex)",
                        tint = if (floatingKbActive) Color(0xFF60A5FA) else Color(0xFF94A3B8),
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(onClick = onExitMouseMode, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Outlined.Close, "Đóng bàn di chuột", tint = Color(0xFF94A3B8), modifier = Modifier.size(20.dp))
                }
            }
        }

        // 3. THANH REMOTE CHỌN CÔNG CỤ SAMSUNG DeX + THANH MỞ NHANH APP + VÙNG CLICKPAD TRÁI / DESKTOP / PHẢI
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xFF07090D))
                .border(0.5.dp, Color(0xFF1A1F2B))
        ) {
            // Banner Auto-Revert Watchdog 15 giây hiển thị ngay trên điện thoại khi áp wm size / wm density!
            if (extDisplaySnap.watchdog.active) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF172554))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "${extDisplaySnap.watchdog.summaryText} · Tự hoàn tác ${extDisplaySnap.watchdog.secondsRemaining}s",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFBAE6FD),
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
                        Text("✓ Giữ", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFFDC2626))
                            .clickable { ExternalDisplayManager.revertGeometryImmediately("touchpad_revert") }
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    ) {
                        Text("↺ Hủy", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }

            // Thanh chọn nhanh ứng dụng + 4 chế độ cửa sổ trực tiếp từ Remote điện thoại!
            AnimatedVisibility(visible = showRemoteAppsBar && pinnedApps.isNotEmpty(), enter = fadeIn(), exit = fadeOut()) {
                Column(modifier = Modifier.fillMaxWidth().background(Color(0xFF0C101B))) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val isPort = extDisplaySnap.activeDisplay.isPortrait
                        listOf(
                            DexWindowPlacement.FULLSCREEN to "Toàn màn",
                            DexWindowPlacement.FLOATING to "Cửa sổ",
                            DexWindowPlacement.LEFT_HALF to if (isPort) "Trên" else "Trái",
                            DexWindowPlacement.RIGHT_HALF to if (isPort) "Dưới" else "Phải"
                        ).forEach { (mode, lbl) ->
                            val sel = selectedPlacement == mode
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (sel) Color(0xFF2563EB) else Color(0xFF1E293B))
                                    .clickable {
                                        selectedPlacement = mode
                                        CoverWorkspaceService.activeDexPlacement = mode
                                    }
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                            ) {
                                Text(lbl, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        pinnedApps.forEach { app ->
                            val bmp = remember(app.packageName, app.iconImageBitmap, app.iconBitmap) {
                                app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                            }
                            Column(
                                modifier = Modifier
                                    .width(54.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        onLaunchAppExternal(app)
                                        subtleStatusText = "Đang mở ${app.label} trên DeX"
                                        showRemoteAppsBar = false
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
                                        modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp))
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF1E293B)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Outlined.Apps, null, Modifier.size(16.dp), tint = Color.White)
                                    }
                                }
                                Text(
                                    text = app.label,
                                    fontSize = 9.sp,
                                    color = Color(0xFFE2E8F0),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // Hàng Remote điều khiển & chọn nhanh mọi công cụ trên giao diện Samsung DeX TV
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                @Composable
                fun RemoteToolChip(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, highlight: Boolean = false, onClick: () -> Unit) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (highlight) Color(0xFF1D4ED8) else Color(0xFF131824))
                            .border(0.8.dp, if (highlight) Color(0xFF60A5FA) else Color(0xFF232B3D), RoundedCornerShape(12.dp))
                            .clickable(onClick = onClick)
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(icon, label, Modifier.size(14.dp), tint = if (highlight) Color.White else Color(0xFFCBD5E1))
                        Text(label, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = if (highlight) Color.White else Color(0xFFCBD5E1), maxLines = 1)
                    }
                }
                RemoteToolChip(Icons.Outlined.Apps, "Mở App", highlight = showRemoteAppsBar || pinnedApps.isEmpty()) {
                    if (pinnedApps.isNotEmpty()) {
                        showRemoteAppsBar = !showRemoteAppsBar
                    } else {
                        onToggleDexStartMenu()
                        subtleStatusText = "Mở ngăn kéo ứng dụng trên DeX"
                    }
                }
                RemoteToolChip(Icons.Outlined.GridView, "Menu DeX") {
                    showRemoteAppsBar = false
                    onToggleDexStartMenu()
                    subtleStatusText = "Mở ngăn kéo ứng dụng trên DeX"
                }
                RemoteToolChip(Icons.Outlined.Search, "Tìm kiếm") {
                    onToggleDexSearch()
                    subtleStatusText = "Mở tìm kiếm trên DeX"
                }
                RemoteToolChip(Icons.AutoMirrored.Outlined.ArrowBack, "Quay lại") {
                    onSendBackDex()
                    subtleStatusText = "Quay lại trên màn hình DeX"
                }
                RemoteToolChip(Icons.Outlined.DesktopWindows, "Desktop") {
                    onShowDesktopDex()
                    subtleStatusText = "Về màn hình chính DeX"
                }
                RemoteToolChip(Icons.Outlined.ViewCarousel, "Đa nhiệm") {
                    onSendRecentsDex()
                    subtleStatusText = "Đa nhiệm trên DeX"
                }
                RemoteToolChip(Icons.Outlined.Tune, "Nhanh") {
                    onToggleDexQuickPanel()
                    subtleStatusText = "Bảng điều khiển nhanh trên DeX"
                }
                RemoteToolChip(Icons.Outlined.Notifications, "Thông báo") {
                    onToggleDexNotifications()
                    subtleStatusText = "Trung tâm thông báo trên DeX"
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .border(0.5.dp, Color(0xFF1A1F2B))
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(onClick = performLeftClick),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Chuột trái", fontSize = 11.sp, color = Color(0xFF94A3B8))
                }

                Box(
                    modifier = Modifier
                        .width(0.8.dp)
                        .fillMaxHeight(0.5f)
                        .align(Alignment.CenterVertically)
                        .background(Color(0xFF1E2433))
                )

                Box(
                    modifier = Modifier
                        .width(64.dp)
                        .fillMaxHeight()
                        .clickable(onClick = onShowDesktopDex),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.DesktopWindows, "Desktop DeX", tint = Color(0xFF60A5FA), modifier = Modifier.size(17.dp))
                }

                Box(
                    modifier = Modifier
                        .width(0.8.dp)
                        .fillMaxHeight(0.5f)
                        .align(Alignment.CenterVertically)
                        .background(Color(0xFF1E2433))
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(onClick = performRightClick),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Chuột phải", fontSize = 11.sp, color = Color(0xFF94A3B8))
                }
            }
        }

        // 4. HỘP THOẠI CÀI ĐẶT & HƯỚNG DẪN CỬ CHỈ S24 ULTRA (CHỈ HIỆN KHI BẤM DẤU ?)
        if (showGuideAndSettings) {
            Dialog(onDismissRequest = { showGuideAndSettings = false }) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = Color(0xFF12161F),
                    contentColor = Color.White,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Bàn di chuột Samsung DeX", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            IconButton(onClick = { showGuideAndSettings = false }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Outlined.Close, "Đóng", tint = Color(0xFF94A3B8))
                            }
                        }

                        Text(
                            text = "• Bàn di chuột: 1 ngón chọn/kéo · 2 ngón cuộn/chuột phải · 3 ngón quay lại/Desktop · 4 ngón Ứng dụng\n• Chuột & Phím USB (Hub) / Bluetooth: Cắm hoặc ghép nối là dùng ngay! Bấm icon 🖱 để khoá chuột mượt như PC.\n• Phím tắt: Win = Ứng dụng · Win+S = Tìm kiếm · Win+D = Desktop · Alt+Tab = Chuyển app · Esc = Quay lại",
                            fontSize = 11.5.sp,
                            color = Color(0xFFCBD5E1),
                            lineHeight = 17.sp
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Độ nhạy con trỏ", fontSize = 12.5.sp, color = Color(0xFFCBD5E1))
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF1E293B))
                                        .clickable {
                                            val next = (sensitivity - 0.15f).coerceIn(0.6f, 3.0f)
                                            sensitivity = next
                                            onSensitivityChanged(next)
                                        },
                                    contentAlignment = Alignment.Center
                                ) { Text("−", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Color.White) }
                                Text("${"%.2f".format(sensitivity)}x", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF2563EB))
                                        .clickable {
                                            val next = (sensitivity + 0.15f).coerceIn(0.6f, 3.0f)
                                            sensitivity = next
                                            onSensitivityChanged(next)
                                        },
                                    contentAlignment = Alignment.Center
                                ) { Text("+", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Color.White) }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Cuộn tự nhiên", fontSize = 13.sp, color = Color.White)
                            Switch(checked = naturalScrolling, onCheckedChange = { naturalScrolling = it })
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Chuột bay cảm biến nghiêng (TV)", fontSize = 13.sp, color = Color.White)
                            Switch(checked = airGyroEnabled, onCheckedChange = { airGyroEnabled = it })
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { showGuideAndSettings = false; onOpenDexSettings() },
                                modifier = Modifier.weight(1f)
                            ) { Text("Hình nền DeX", fontSize = 12.sp) }
                            if (!FlipControlAccessibilityService.isEnabled) {
                                Button(
                                    onClick = { showGuideAndSettings = false; onOpenPermissionWizard() },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Bật Trợ năng", fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }
        }
    }
}
