package com.flipafk.hub.ui

import androidx.compose.runtime.derivedStateOf
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import android.view.HapticFeedbackConstants
import android.content.Context
import android.os.Build
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.dex.DexAppCompatibilityFilter
import com.flipafk.hub.dex.DexPeripheralManager
import com.flipafk.hub.dex.ExternalDisplayManager
import com.flipafk.hub.dexb.DexbEngineManager
import com.flipafk.hub.dexb.DexbRemote
import com.flipafk.hub.driving.DexDrivingLauncher
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.service.FlipControlAccessibilityService
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import vn.chrelay.dexbpersonal2.core.ipc.RemoteInputKind

/** Số pixel cuộn trên bàn di tương đương một nấc bánh xe chuột. */
private const val WHEEL_STEP_PX = 60f

/**
 * View bắt chuột ngoài (USB-C Hub / Bluetooth) & triệt tiêu 100% con trỏ trên màn hình điện thoại:
 * - `onResolvePointerIcon` luôn trả `PointerIcon.TYPE_NULL` -> KHÔNG BAO GIỜ hiện mũi tên chuột trên điện thoại!
 * - Tự động khóa `requestPointerCapture()` ngay khi cửa sổ nhận tiêu điểm hoặc chuột ngoài di chuyển ->
 *   chuyển toàn bộ chuyển động, click trái/phải, kéo thả, cuộn bánh xe sang toàn màn hình Samsung DeX!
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
 * Màn điều khiển DeX trên điện thoại, theo cách làm của bàn di chuột Samsung DeX: cả màn hình là mặt chạm phẳng,
 * vài biểu tượng ở mép trên, thanh điều hướng ở mép dưới, phần còn lại nằm trong tấm trượt.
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
    var selectedPlacement by remember { mutableStateOf(CoverWorkspaceService.activeDexPlacement) }

    val compatibleQuickApps = remember(pinnedApps, targetMouseDisplayId, compatRev, appSettings.hiddenPackages) {
        DexAppCompatibilityFilter.filterAppsForExternalDex(
            context = context,
            apps = pinnedApps,
            externalDisplayId = targetMouseDisplayId,
            hiddenPackages = appSettings.hiddenPackages
        )
    }

    val dexbEngine = remember(context) { DexbEngineManager.get(context) }
    val dexbUi by dexbEngine.uiState.collectAsState()
    val dexRunning = dexbUi.desktopDisplayId > 0
    // Con trỏ do bộ điều khiển vẽ trên cùng màn rời; khi máy không cho vẽ thì dùng con trỏ dạng cửa sổ như trước.
    var nativeCursor by remember { mutableStateOf(false) }

    var sensitivity by remember(initialSensitivity) { mutableFloatStateOf(initialSensitivity.coerceIn(0.6f, 3.0f)) }
    var naturalScrolling by remember { mutableStateOf(true) }
    var rotatePad90 by remember { mutableStateOf(false) }
    var showGestureGuideDialog by remember { mutableStateOf(false) }
    var showQuickDockSheet by remember { mutableStateOf(false) }
    var hasTouchedOnce by remember { mutableStateOf(false) }
    var isHoldingDrag by remember { mutableStateOf(false) }
    var showTypingBar by remember { mutableStateOf(false) }
    var remoteDragging by remember { mutableStateOf(false) }
    var activeTouchPoint by remember { mutableStateOf<Offset?>(null) }
    var pointerCaptureActive by remember { mutableStateOf(false) }
    var captureHostView by remember { mutableStateOf<DexHardwareMouseCaptureView?>(null) }

    var cursorXNorm by remember { mutableFloatStateOf(0.5f) }
    var cursorYNorm by remember { mutableFloatStateOf(0.5f) }
    var subtleStatusText by remember { mutableStateOf("") }
    var lastSingleTapTimeMs by remember { mutableLongStateOf(0L) }
    // Bộ điều khiển đã đưa chuột rời thẳng vào desktop thì bàn di không giành chuột nữa: hai bên cùng giữ làm con trỏ
    // nhảy qua lại giữa điện thoại và TV.
    var mouseRouted by remember { mutableStateOf(false) }
    LaunchedEffect(dexRunning, peripherals.hasMouse) {
        mouseRouted = false
        if (!dexRunning || !peripherals.hasMouse) return@LaunchedEffect
        repeat(4) {
            mouseRouted = withContext(Dispatchers.IO) { DexbRemote.mouseRouted() }
            if (mouseRouted) return@LaunchedEffect
            delay(700L)
        }
    }
    val captureMouse = peripherals.hasMouse && !mouseRouted
    val latestHasMouse by rememberUpdatedState(captureMouse)

    // Ẩn tuyệt đối con trỏ chuột hệ thống trên màn hình điện thoại trong suốt phiên Samsung DeX!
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

    // Tự động khóa chuột ngoài USB / Bluetooth sang 100% màn hình Samsung DeX ngay khi phát hiện!
    LaunchedEffect(captureMouse, captureHostView) {
        if (captureMouse) {
            captureHostView?.ensurePointerCaptured()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { captureHostView?.releasePointerCapture() }
        }
    }

    LaunchedEffect(subtleStatusText, isHoldingDrag) {
        if (subtleStatusText.isNotEmpty() && !isHoldingDrag) {
            delay(1_450L)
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
            val overlayNorm = if (nativeCursor) {
                null
            } else {
                CoverWorkspaceService.moveOverlayCursorBy(dxPx, dyPx)
                    ?: FlipControlAccessibilityService.moveSystemCursorBy(dxPx, dyPx)
            }
            if (overlayNorm != null) {
                cursorXNorm = overlayNorm.first
                cursorYNorm = overlayNorm.second
            } else {
                cursorXNorm = (cursorXNorm + dxPx / targetW).coerceIn(0f, 1f)
                cursorYNorm = (cursorYNorm + dyPx / targetH).coerceIn(0f, 1f)
            }
            DexbRemote.move(cursorXNorm, cursorYNorm, remoteDragging)
        }
    }

    val performDragHold: (Boolean) -> Unit = remember {
        performDragHold@{ active ->
            if (remoteDragging || (active && DexbRemote.isRunning)) {
                DexbRemote.pointer(if (active) RemoteInputKind.DRAG_START else RemoteInputKind.DRAG_END, cursorXNorm, cursorYNorm)
                remoteDragging = active
                return@performDragHold
            }
            FlipControlAccessibilityService.setSystemDragHold(active)
        }
    }

    val performSelectAction: () -> Unit = remember(targetMouseDisplayId) {
        performSelect@{
            // Chạm đúp thành hai lần chạm liên tiếp, ứng dụng trên desktop tự nhận ra.
            if (DexbRemote.pointer(RemoteInputKind.TAP, cursorXNorm, cursorYNorm)) {
                lastSingleTapTimeMs = System.currentTimeMillis()
                CoverWorkspaceService.pulseOverlayCursorClick()
                return@performSelect
            }
            val now = System.currentTimeMillis()
            val isDoubleTap = (now - lastSingleTapTimeMs) in 35L..220L
            lastSingleTapTimeMs = if (isDoubleTap) 0L else now
            if (isDoubleTap) {
                val accOk = FlipControlAccessibilityService.doubleClickAtSystemCursor()
                if (!accOk && WirelessAdbEngine.isConnected()) {
                    val px = CoverWorkspaceService.getOverlayCursorPx()
                        ?: ExternalDisplayManager.mapNormalizedToActiveDisplayPx(cursorXNorm, cursorYNorm)
                    CoverWorkspaceService.pulseOverlayCursorClick()
                    WirelessAdbEngine.dispatchTapOnDisplayAsync(targetMouseDisplayId, px.first, px.second)
                }
            } else {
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

    val performContextAction: () -> Unit = remember(targetMouseDisplayId) {
        performContext@{
            if (DexbRemote.pointer(RemoteInputKind.SECONDARY_CLICK, cursorXNorm, cursorYNorm)) return@performContext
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

    val performScroll: (Float, Float) -> Unit = remember(naturalScrolling, rotatePad90, targetMouseDisplayId) {
        performScroll@{ rawDx, rawDy ->
            val sx = if (rotatePad90) rawDy else rawDx
            val sy = if (rotatePad90) -rawDx else rawDy
            val dir = if (naturalScrolling) 1f else -1f
            val sent = DexbRemote.scroll(cursorXNorm, cursorYNorm, -sx * dir / WHEEL_STEP_PX, sy * dir / WHEEL_STEP_PX)
            if (sent) return@performScroll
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

    val recenterControlFocus: () -> Unit = remember {
        {
            val norm = if (nativeCursor) {
                null
            } else {
                CoverWorkspaceService.recenterOverlayCursor() ?: FlipControlAccessibilityService.recenterSystemCursor()
            }
            cursorXNorm = norm?.first ?: 0.5f
            cursorYNorm = norm?.second ?: 0.5f
            DexbRemote.move(cursorXNorm, cursorYNorm, dragging = false)
            subtleStatusText = "Con trỏ đã về giữa"
        }
    }

    val toggleDexKeyboard: () -> Unit = remember(targetMouseDisplayId, floatingKbActive, appSettings.keyboardVietnameseTelex) {
        toggleKeyboard@{
            if (DexbRemote.isRunning) {
                showTypingBar = !showTypingBar
                return@toggleKeyboard
            }
            val toggled = FlipControlAccessibilityService.toggleFloatingKeyboard(targetMouseDisplayId)
            if (toggled) {
                subtleStatusText = if (!floatingKbActive) "Bàn phím DeX (${if (appSettings.keyboardVietnameseTelex) "VI" else "EN"})" else "Đã ẩn bàn phím DeX"
            } else {
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                @Suppress("DEPRECATION")
                imm?.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0)
                hostView.requestFocus()
            }
        }
    }

    DisposableEffect(pointerScale, dexRunning) {
        if (dexRunning) {
            DexbRemote.showPointer(true, pointerScale) { shown ->
                nativeCursor = shown
                if (shown) DexbRemote.move(cursorXNorm, cursorYNorm, dragging = false)
            }
        }
        onDispose {
            nativeCursor = false
            DexbRemote.showPointer(false, pointerScale)
        }
    }

    DisposableEffect(pointerScale, targetMouseDisplayId, nativeCursor) {
        if (!nativeCursor && targetMouseDisplayId != android.view.Display.DEFAULT_DISPLAY) {
            CoverWorkspaceService.setOverlayMouseVisible(true, pointerScale, targetMouseDisplayId)
            if (!CoverWorkspaceService.isOverlayCursorActive) {
                FlipControlAccessibilityService.setSystemMouseVisible(true, pointerScale, targetMouseDisplayId)
            }
        }
        onDispose {
            if (isHoldingDrag) performDragHold(false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching { captureHostView?.releasePointerCapture() }
            }
            CoverWorkspaceService.setOverlayMouseVisible(false)
            FlipControlAccessibilityService.setSystemMouseVisible(false)
        }
    }

    // Đọc điểm chạm ở lúc vẽ chứ không ở lúc dựng giao diện, để mỗi lần nhích ngón tay không phải dựng lại cả màn này.
    val touching by remember { derivedStateOf { activeTouchPoint != null } }
    val chromeAlpha by animateFloatAsState(if (touching) 0.6f else 1f, label = "dex_pad_chrome")

    Box(Modifier.fillMaxSize().background(DexPad.Surface)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(sensitivity, naturalScrolling, rotatePad90) {
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        hasTouchedOnce = true
                        activeTouchPoint = firstDown.position
                        val downTime = System.currentTimeMillis()
                        val quickTapDragCandidate = (downTime - lastSingleTapTimeMs) in 35L..260L
                        var maxPointers = 1
                        var totalTravel = 0f
                        var scrollAccumY = 0f
                        var scrollAccumX = 0f
                        var prevPinchSpan = 0f
                        var dragEngaged = false
                        var restTravel = 0f
                        var lastPositions = mutableMapOf(firstDown.id to firstDown.position)

                        val liveDisp = ExternalDisplayManager.state.value.activeDisplay
                        val extW = liveDisp.widthPx.takeIf { it > 0 }?.toFloat() ?: 1920f
                        val extH = liveDisp.heightPx.takeIf { it > 0 }?.toFloat() ?: 1080f
                        val scaleX = (extW / size.width.coerceAtLeast(1).toFloat()).coerceIn(1.15f, 3.6f)
                        val scaleY = (extH / size.height.coerceAtLeast(1).toFloat()).coerceIn(1.15f, 3.6f)
                        val edgeZonePx = 44f

                        while (true) {
                            val event = awaitPointerEvent()
                            val activeChanges = event.changes.filter { it.pressed }
                            if (activeChanges.size > maxPointers) maxPointers = activeChanges.size
                            if (activeChanges.isEmpty()) break

                            activeTouchPoint = activeChanges.first().position

                            if (activeChanges.size == 1 && maxPointers == 1) {
                                val c = activeChanges.first()
                                val prev = lastPositions[c.id] ?: c.position
                                val delta = c.position - prev
                                val dist = hypot(delta.x, delta.y)
                                totalTravel += dist

                                // Giữ yên một lúc rồi mới kéo thì là kéo thả. Di chậm không tính, kẻo con trỏ cứ tự bôi đen.
                                val heldMs = System.currentTimeMillis() - downTime
                                if (heldMs < HOLD_TO_DRAG_MS) restTravel += dist
                                val shouldStartDrag = !dragEngaged && dist > 1.2f && (
                                    (quickTapDragCandidate && totalTravel > 4f) ||
                                        (heldMs >= HOLD_TO_DRAG_MS && restTravel < HOLD_SLOP_PX && totalTravel < 3 * HOLD_SLOP_PX)
                                    )
                                if (shouldStartDrag) {
                                    hostView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                    dragEngaged = true
                                    isHoldingDrag = true
                                    performDragHold(true)
                                    subtleStatusText = "Đang kéo thả"
                                }

                                if (dist > 0.12f) {
                                    val accel = (1.0f + (dist / 16f).pow(1.15f)).coerceAtMost(3.4f)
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
                                val p0 = activeChanges[0]
                                val p1 = activeChanges[1]
                                val curSpan = hypot(p0.position.x - p1.position.x, p0.position.y - p1.position.y)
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

                                if (prevPinchSpan > 0f && abs(curSpan - prevPinchSpan) > 28f && hypot(avgDx, avgDy) < 12f) {
                                    val zoomDelta = (curSpan - prevPinchSpan) * 2.4f
                                    performScroll(0f, zoomDelta)
                                    prevPinchSpan = curSpan
                                } else {
                                    if (prevPinchSpan == 0f) prevPinchSpan = curSpan
                                    scrollAccumX += avgDx
                                    scrollAccumY += avgDy
                                    if (abs(scrollAccumY) > 15f) {
                                        performScroll(0f, scrollAccumY * 3.2f)
                                        scrollAccumY = 0f
                                    } else if (abs(scrollAccumX) > 20f) {
                                        performScroll(scrollAccumX * 3.2f, 0f)
                                        scrollAccumX = 0f
                                    }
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

                        activeTouchPoint = null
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
                                        subtleStatusText = "Chuột phải"
                                    }
                                    3 -> {
                                        onSendBackDex()
                                        subtleStatusText = "Quay lại"
                                    }
                                    else -> {
                                        onToggleDexStartMenu()
                                        subtleStatusText = "Tất cả ứng dụng"
                                    }
                                }
                            } else if (maxPointers >= 3) {
                                if (abs(scrollAccumX) > abs(scrollAccumY) && abs(scrollAccumX) > 65f) {
                                    onSendRecentsDex()
                                    subtleStatusText = "Chuyển cửa sổ"
                                } else if (scrollAccumY < -65f) {
                                    onSendRecentsDex()
                                    subtleStatusText = "Đa nhiệm"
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
            // Lớp bắt chuột ngoài (USB-C / Bluetooth): ẩn 100% con trỏ điện thoại & chuyển toàn diện sang DeX!
            AndroidView(
                factory = { ctx ->
                    var hoverPrevX = Float.NaN
                    var hoverPrevY = Float.NaN
                    DexHardwareMouseCaptureView(
                        context = ctx,
                        shouldCaptureExternalMouse = { latestHasMouse },
                        onCaptureStateChanged = { captured ->
                            pointerCaptureActive = captured
                            if (captured) subtleStatusText = "Chuột ngoài đang điều khiển DeX"
                        }
                    ).apply {
                        setOnHoverListener { v, ev ->
                            val isExtMouse = (ev.source and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE ||
                                (ev.source and InputDevice.SOURCE_MOUSE_RELATIVE) == InputDevice.SOURCE_MOUSE_RELATIVE
                            if (isExtMouse) {
                                hasTouchedOnce = true
                                if (latestHasMouse) (v as? DexHardwareMouseCaptureView)?.ensurePointerCaptured()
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
                                            if (dx != 0f || dy != 0f) applyUnrestrictedDelta(dx, dy)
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
                                if (latestHasMouse) (v as? DexHardwareMouseCaptureView)?.ensurePointerCaptured()
                                if (ev.actionMasked == MotionEvent.ACTION_SCROLL) {
                                    val vs = ev.getAxisValue(MotionEvent.AXIS_VSCROLL)
                                    val hs = ev.getAxisValue(MotionEvent.AXIS_HSCROLL)
                                    if (vs != 0f || hs != 0f) performScroll(hs * 135f, vs * 155f)
                                } else if (ev.actionMasked == MotionEvent.ACTION_BUTTON_PRESS) {
                                    when (ev.actionButton) {
                                        MotionEvent.BUTTON_PRIMARY -> performSelectAction()
                                        MotionEvent.BUTTON_SECONDARY -> performContextAction()
                                        MotionEvent.BUTTON_TERTIARY, MotionEvent.BUTTON_BACK -> onSendBackDex()
                                    }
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

            run {
                Canvas(Modifier.fillMaxSize()) {
                    val point = activeTouchPoint ?: return@Canvas
                    drawCircle(
                        color = if (isHoldingDrag) DexPad.Selected.copy(alpha = 0.35f) else Color(0x24FFFFFF),
                        radius = if (isHoldingDrag) 34.dp.toPx() else 26.dp.toPx(),
                        center = point
                    )
                }
            }
        }

        // Các nút nằm cạnh mặt chạm chứ không nằm trong nó, để bấm nút không thành một cú nhấp trên DeX.
        DexPadChrome(quarterTurn = rotatePad90, alpha = { chromeAlpha }) {
            androidx.compose.animation.AnimatedVisibility(
                visible = !hasTouchedOnce,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center)
            ) {
                DexPadHint(
                    title = if (peripherals.hasMouse) "Chuột ngoài đang điều khiển DeX" else "Dùng điện thoại làm bàn di chuột",
                    detail = connectedTargetName
                ) { if (dexRunning) OtherOutputButton(dexbEngine) }
            }

            DexPadToolbar(
                keyboardActive = floatingKbActive || showTypingBar,
                onExit = onExitMouseMode,
                onKeyboard = toggleDexKeyboard,
                onGuide = { showGestureGuideDialog = true },
                onRotate = { rotatePad90 = !rotatePad90 }
            )

            DexPadNavBar(
                onApps = { showQuickDockSheet = true },
                onRecents = onSendRecentsDex,
                onHome = onShowDesktopDex,
                onBack = onSendBackDex
            )

            Column(
                Modifier.align(Alignment.TopCenter).padding(top = 58.dp, start = 16.dp, end = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (extDisplaySnap.watchdog.active) {
                    KeepDisplaySizeBar("${extDisplaySnap.watchdog.summaryText} (${extDisplaySnap.watchdog.secondsRemaining}s)")
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = subtleStatusText.isNotEmpty(),
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    Text(
                        text = subtleStatusText,
                        fontSize = 13.sp,
                        color = DexPad.Text,
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(DexPad.Cell)
                            .padding(horizontal = 16.dp, vertical = 7.dp)
                    )
                }
            }
        }

        DexPadChrome(quarterTurn = rotatePad90, alpha = { 1f }) {
            if (showQuickDockSheet) {
                DexPadSheet(onDismiss = { showQuickDockSheet = false }) {
                    if (compatibleQuickApps.isNotEmpty()) {
                        DexPadTitle("Mở trên DeX")
                        DexPadApps(compatibleQuickApps) { app ->
                            onLaunchAppExternal(app)
                            subtleStatusText = "Đang mở ${app.label}"
                            showQuickDockSheet = false
                        }
                    }
                    if (dexRunning) {
                        DexRunningApps()
                        OtherOutputButton(dexbEngine)
                    }

                    Column {
                        DexPadRow("Tất cả ứng dụng") {
                            showQuickDockSheet = false
                            onToggleDexStartMenu()
                        }
                        DexPadRow("CH Play") {
                            showQuickDockSheet = false
                            val store = context.packageManager.getLaunchIntentForPackage("com.android.vending")?.component
                            val sent = dexRunning && store != null && dexbEngine.launchOnDesktop(
                                dexbUi.desktopDisplayId, store.flattenToString(), fullscreen = false
                            ) { result ->
                                result.exceptionOrNull()?.message?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
                            }
                            if (!sent) onToggleDexStartMenu()
                        }
                        DexPadRow("Lái xe") {
                            showQuickDockSheet = false
                            DexDrivingLauncher.open(context) { error ->
                                if (error != null) Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                            }
                        }
                        DexPadRow("Thông báo và cài đặt nhanh") {
                            showQuickDockSheet = false
                            onToggleDexQuickPanel()
                        }
                    }

                    DexPadTitle("Mở ứng dụng ở dạng")
                    val isPort = extDisplaySnap.activeDisplay.isPortrait
                    DexPadChoices(
                        options = listOf(
                            DexWindowPlacement.FLOATING to "Cửa sổ",
                            DexWindowPlacement.LEFT_HALF to if (isPort) "Nửa trên" else "Nửa trái",
                            DexWindowPlacement.RIGHT_HALF to if (isPort) "Nửa dưới" else "Nửa phải",
                            DexWindowPlacement.FULLSCREEN to "Đầy màn"
                        ),
                        selected = selectedPlacement
                    ) { mode ->
                        selectedPlacement = mode
                        CoverWorkspaceService.activeDexPlacement = mode
                    }
                    if (dexRunning) {
                        DexDisplaySizeRow(appSettings) { next ->
                            appRepo.savePixdeskSettings(next)
                            dexbEngine.reapplyDesktopScale()
                        }
                    }
                }
            }

            if (showGestureGuideDialog) {
                DexPadSheet(onDismiss = { showGestureGuideDialog = false }) {
                    DexPadTitle("Cử chỉ trên bàn di")
                    DexPadGesture("Chạm 1 ngón", "Nhấp chuột")
                    DexPadGesture("Chạm đúp hoặc giữ yên, rồi kéo", "Kéo thả")
                    DexPadGesture("Chạm 2 ngón", "Nhấp chuột phải")
                    DexPadGesture("Vuốt 2 ngón", "Cuộn")
                    DexPadGesture("Chạm 3 ngón", "Quay lại")
                    DexPadGesture("Vuốt 3 ngón lên", "Đa nhiệm")
                    DexPadGesture("Vuốt 3 ngón xuống", "Màn hình chính")
                    DexPadGesture("Chạm 4 ngón", "Tất cả ứng dụng")
                    DexPadGesture("Màn điện thoại tắt đen", "Chạm hoặc bấm nút nguồn")

                    Column {
                        DexPadTitle("Tốc độ con trỏ")
                        Slider(
                            value = sensitivity,
                            onValueChange = { next ->
                                sensitivity = next
                                onSensitivityChanged(next)
                            },
                            valueRange = 0.6f..3.0f,
                            colors = SliderDefaults.colors(
                                thumbColor = DexPad.Selected,
                                activeTrackColor = DexPad.Selected,
                                inactiveTrackColor = DexPad.Cell
                            )
                        )
                        DexPadRow("Cuộn tự nhiên", if (naturalScrolling) "Bật" else "Tắt") { naturalScrolling = !naturalScrolling }
                        DexPadRow("Gõ tiếng Việt Telex", if (appSettings.keyboardVietnameseTelex) "Bật" else "Tắt") {
                            appRepo.savePixdeskSettings(
                                appSettings.copy(keyboardVietnameseTelex = !appSettings.keyboardVietnameseTelex)
                            )
                        }
                        DexPadRow("Đưa con trỏ về giữa") {
                            showGestureGuideDialog = false
                            recenterControlFocus()
                        }
                        DexPadRow("Chuột và bàn phím Bluetooth") {
                            showGestureGuideDialog = false
                            onOpenBluetoothSettings()
                        }
                        DexPadRow("Hình nền DeX") {
                            showGestureGuideDialog = false
                            onOpenDexSettings()
                        }
                        if (!dexRunning) {
                            DexPadRow("Mở Samsung DeX") {
                                showGestureGuideDialog = false
                                dexbEngine.openDesktop { msg -> Toast.makeText(context, msg, Toast.LENGTH_LONG).show() }
                            }
                        }
                        DexPadRow("Gỡ lỗi không dây", if (isWirelessAdbConnected) "Đã kết nối" else "Chưa kết nối") {
                            showGestureGuideDialog = false
                            onOpenWirelessAdb()
                        }
                        if (!FlipControlAccessibilityService.isEnabled) {
                            DexPadRow("Trợ năng", "Chưa bật") {
                                showGestureGuideDialog = false
                                onOpenPermissionWizard()
                            }
                        }
                    }
                }
            }
        }

        if (showTypingBar) {
            DexTypingBar(
                onClose = { showTypingBar = false },
                modifier = Modifier.align(Alignment.BottomCenter).imePadding().padding(12.dp)
            )
        }
    }

}

private const val HOLD_TO_DRAG_MS = 550L
private const val HOLD_SLOP_PX = 8f

/** Hỏi có giữ kích thước màn rời vừa đổi không; hết giờ thì tự trả về như cũ. */
@Composable
private fun KeepDisplaySizeBar(text: String) {
    Row(
        Modifier.clip(RoundedCornerShape(18.dp)).background(DexPad.Cell).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, Modifier.weight(1f, fill = false), fontSize = 13.sp, color = DexPad.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        TextButton(onClick = { ExternalDisplayManager.confirmKeepGeometry() }) { Text("Giữ", color = DexPad.Text) }
        TextButton(onClick = { ExternalDisplayManager.revertGeometryImmediately("touchpad_revert") }) { Text("Hủy", color = DexPad.Muted) }
    }
}

/** Android không cho biết TV có thật sự hiện hình hay không, nên để người dùng báo và đổi cách đưa hình. */
@Composable
private fun OtherOutputButton(engine: DexbEngineManager) {
    val context = LocalContext.current
    Text(
        text = "TV không hiện DeX? Thử cách khác",
        fontSize = 14.sp,
        color = DexPad.Text,
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(DexPad.Cell)
            .clickable {
                Toast.makeText(context, "Đang mở lại DeX bằng cách khác…", Toast.LENGTH_SHORT).show()
                engine.switchOutputRoute { message -> Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
            }
            .padding(horizontal = 18.dp, vertical = 11.dp)
    )
}
