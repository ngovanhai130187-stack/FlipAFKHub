package com.flipafk.hub.ui

import android.content.Context
import android.os.Build
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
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
import vn.chrelay.dexbpersonal2.core.ipc.DesktopTaskAction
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
 * GIAO DIỆN ĐIỀU KHIỂN / BÀN DI CHUỘT CHUẨN SAMSUNG DeX CHÍNH HÃNG (Galaxy S24 Ultra / S25 Ultra / Z Fold — One UI 7/8/9):
 * - Thiết kế tối giản tuyệt đối giống hệt tính năng "Sử dụng điện thoại làm bàn di chuột" của các dòng Samsung được hỗ trợ DeX:
 *   + Nền AMOLED đen thuần (#000000) chống lưu ảnh & cực mát máy trên Snapdragon 8 Gen 2.
 *   + Bề mặt điều khiển tràn gần trọn 100% màn hình, bo viền mảnh chuẩn One UI, KHÔNG giới hạn phạm vi di chuyển.
 *   + Thanh công cụ nổi siêu tối giản ở cạnh trên (hoặc cạnh trái khi xoay 90°): Xoay hướng · Hướng dẫn cử chỉ (?) · Bàn phím · Thanh nhanh · Thoát.
 *   + Hỗ trợ ĐỦ 100% cử chỉ chuẩn Samsung DeX: 1 ngón chọn/di/kéo thả · 2 ngón chuột phải/cuộn/phóng to-thu nhỏ · 3 ngón Quay lại/Đa nhiệm/Desktop · 4 ngón Ứng dụng.
 *   + Thanh ứng dụng & điều hướng thu gọn mặc định thành gạch kéo mỏng ở đáy (chỉ bung ra khi bấm) để giữ đúng giao diện tinh khiết của Samsung DeX!
 *   + Khi kết nối chuột ngoài USB/Bluetooth: ẩn 100% con trỏ trên điện thoại và điều khiển toàn diện trên màn hình DeX!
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
    var selectedPlacement by remember { mutableStateOf(CoverWorkspaceService.activeDexPlacement) }

    val compatibleQuickApps = remember(pinnedApps, targetMouseDisplayId, compatRev, appSettings.hiddenPackages) {
        DexAppCompatibilityFilter.filterAppsForExternalDex(
            context = context,
            apps = pinnedApps,
            externalDisplayId = targetMouseDisplayId,
            hiddenPackages = appSettings.hiddenPackages
        )
    }

    val scope = rememberCoroutineScope()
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
    val latestHasMouse by rememberUpdatedState(peripherals.hasMouse)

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
    LaunchedEffect(peripherals.hasMouse, captureHostView) {
        if (peripherals.hasMouse) {
            captureHostView?.ensurePointerCaptured()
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
            if (!nativeCursor) onCursorMove(cursorXNorm, cursorYNorm)
        }
    }

    val performDragHold: (Boolean) -> Unit = remember {
        performDragHold@{ active ->
            if (remoteDragging || (active && DexbRemote.isRunning)) {
                DexbRemote.pointer(if (active) RemoteInputKind.DRAG_START else RemoteInputKind.DRAG_END, cursorXNorm, cursorYNorm)
                remoteDragging = active
                return@performDragHold
            }
            val handledByDex = onCursorDragHold(active)
            if (!handledByDex || !active) {
                FlipControlAccessibilityService.setSystemDragHold(active)
            }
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
        performContext@{
            if (DexbRemote.pointer(RemoteInputKind.SECONDARY_CLICK, cursorXNorm, cursorYNorm)) return@performContext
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
        performScroll@{ rawDx, rawDy ->
            val sx = if (rotatePad90) rawDy else rawDx
            val sy = if (rotatePad90) -rawDx else rawDy
            val dir = if (naturalScrolling) 1f else -1f
            val sent = DexbRemote.pointer(
                RemoteInputKind.SCROLL, cursorXNorm, cursorYNorm,
                scrollX = -sx * dir / WHEEL_STEP_PX, scrollY = sy * dir / WHEEL_STEP_PX
            )
            if (sent) return@performScroll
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
            if (!nativeCursor) onCursorMove(cursorXNorm, cursorYNorm)
            subtleStatusText = "Đã đưa con trỏ về giữa màn hình DeX"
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
            onCursorMove(cursorXNorm, cursorYNorm)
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

    // Nền Galaxy S24 Ultra Xanh Aurora Kính Lỏng sang trọng (V1.3.0 — KHÔNG để nền đen thui!)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                androidx.compose.ui.graphics.Brush.linearGradient(
                    listOf(Color(0xFF153462), Color(0xFF1E4E8C), Color(0xFF28437C), Color(0xFF173A6B))
                )
            )
    ) {
        // =========================================================================
        // 1. BỀ MẶT ĐIỀU KHIỂN SAMSUNG DeX FULL-SCREEN (KHÔNG GIỚI HẠN PHẠM VI!)
        // =========================================================================
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(Color(0x38FFFFFF), Color(0x1E93C5FD), Color(0x281E3A8A))
                    )
                )
                .border(
                    width = if (isHoldingDrag) 1.8.dp else 1.2.dp,
                    color = if (isHoldingDrag) Color(0xFF7DD3FC) else Color(0x66BFDBFE),
                    shape = RoundedCornerShape(28.dp)
                )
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
                            if (captured) subtleStatusText = "Chuột ngoài → 100% màn hình DeX"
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
                                (v as? DexHardwareMouseCaptureView)?.ensurePointerCaptured()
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

            // Vòng sáng phản hồi chạm siêu nhẹ chuẩn One UI Touchpad (chỉ vẽ đúng lúc ngón tay đang chạm!)
            activeTouchPoint?.let { pt ->
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawCircle(
                        color = if (isHoldingDrag) Color(0x3838BDF8) else Color(0x22FFFFFF),
                        radius = if (isHoldingDrag) 38.dp.toPx() else 28.dp.toPx(),
                        center = pt
                    )
                    drawCircle(
                        color = if (isHoldingDrag) Color(0x9938BDF8) else Color(0x44FFFFFF),
                        radius = if (isHoldingDrag) 38.dp.toPx() else 28.dp.toPx(),
                        center = pt,
                        style = Stroke(width = 1.2.dp.toPx())
                    )
                }
            }

            // Biểu tượng chìm chuẩn Samsung DeX Touchpad chính hãng (tự ẩn hoàn toàn ngay khi bắt đầu chạm!)
            androidx.compose.animation.AnimatedVisibility(
                visible = !hasTouchedOnce,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(horizontal = 32.dp)
                ) {
                    Canvas(modifier = Modifier.size(68.dp)) {
                        val strokeCol = if (peripherals.hasMouse) Color(0xFF7DD3FC) else Color(0xCCFFFFFF)
                        drawRoundRect(
                            color = strokeCol,
                            topLeft = Offset(size.width * 0.10f, size.height * 0.16f),
                            size = Size(size.width * 0.80f, size.height * 0.68f),
                            cornerRadius = CornerRadius(16.dp.toPx(), 16.dp.toPx()),
                            style = Stroke(width = 2.dp.toPx())
                        )
                        drawCircle(
                            color = Color(0xFF7DD3FC),
                            radius = 5.5.dp.toPx(),
                            center = Offset(size.width * 0.50f, size.height * 0.44f)
                        )
                        drawLine(
                            color = strokeCol.copy(alpha = 0.7f),
                            start = Offset(size.width * 0.34f, size.height * 0.68f),
                            end = Offset(size.width * 0.66f, size.height * 0.68f),
                            strokeWidth = 2.dp.toPx()
                        )
                    }
                    Text(
                        text = if (peripherals.hasMouse) {
                            "Chuột ngoài đang điều khiển Samsung DeX"
                        } else {
                            "Bàn điều khiển Samsung DeX · S24 Ultra"
                        },
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = if (peripherals.hasMouse) {
                            "Con trỏ trên điện thoại đã được ẩn hoàn toàn · Di chuyển toàn diện trên màn hình DeX"
                        } else {
                            "1 ngón: Chọn / Kéo thả · 2 ngón: Chuột phải / Cuộn / Phóng to\n3 ngón: Quay lại / Đa nhiệm / Desktop · 4 ngón: Tất cả ứng dụng"
                        },
                        fontSize = 11.5.sp,
                        color = Color(0xFFE0F2FE),
                        textAlign = TextAlign.Center,
                        lineHeight = 17.sp
                    )
                    if (dexRunning) OtherOutputButton(dexbEngine)
                }
            }

            // =========================================================================
            // 2. THANH CÔNG CỤ NỔI TỐI GIẢN CHUẨN ONE UI SAMSUNG DeX TOUCHPAD
            //    (Nằm gọn cạnh trên khi dọc, hoặc cạnh trái khi xoay ngang 90°!)
            // =========================================================================
            if (!rotatePad90) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (extDisplaySnap.activeDisplay.isConnected) Color(0xFF38BDF8) else Color(0xFF22C55E))
                        )
                        Text(
                            text = when {
                                peripherals.hasMouse && pointerCaptureActive -> "Chuột ngoài · DeX"
                                extDisplaySnap.activeDisplay.isConnected -> extDisplaySnap.activeDisplay.statusBadgeText()
                                else -> "Samsung DeX · $connectedTargetName"
                            },
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFE0F2FE),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SamsungTouchpadIconBtn(Icons.Outlined.ScreenRotation, "Xoay ngang", false) {
                            rotatePad90 = true
                            subtleStatusText = "Đã xoay ngang (90°)"
                        }
                        SamsungTouchpadIconBtn(Icons.Outlined.HelpOutline, "Hướng dẫn cử chỉ & Cài đặt", showGestureGuideDialog) {
                            showGestureGuideDialog = true
                        }
                        SamsungTouchpadIconBtn(Icons.Outlined.Keyboard, "Bàn phím DeX", floatingKbActive) {
                            toggleDexKeyboard()
                        }
                        SamsungTouchpadIconBtn(Icons.Outlined.Apps, "Thanh điều hướng & Ứng dụng", showQuickDockSheet) {
                            showQuickDockSheet = !showQuickDockSheet
                        }
                        SamsungTouchpadIconBtn(Icons.Outlined.Close, "Đóng bàn điều khiển", false) {
                            onExitMouseMode()
                        }
                    }
                }
            } else {
                // Bố cục dọc bên cạnh trái giống hệt Samsung DeX Touchpad khi xoay ngang!
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    SamsungTouchpadIconBtn(Icons.Outlined.ScreenRotation, "Xoay dọc lại", true) {
                        rotatePad90 = false
                        subtleStatusText = "Đã xoay dọc chuẩn"
                    }
                    SamsungTouchpadIconBtn(Icons.Outlined.HelpOutline, "Hướng dẫn cử chỉ & Cài đặt", showGestureGuideDialog) {
                        showGestureGuideDialog = true
                    }
                    SamsungTouchpadIconBtn(Icons.Outlined.Keyboard, "Bàn phím DeX", floatingKbActive) {
                        toggleDexKeyboard()
                    }
                    SamsungTouchpadIconBtn(Icons.Outlined.Apps, "Thanh điều hướng & Ứng dụng", showQuickDockSheet) {
                        showQuickDockSheet = !showQuickDockSheet
                    }
                    SamsungTouchpadIconBtn(Icons.Outlined.Close, "Đóng bàn điều khiển", false) {
                        onExitMouseMode()
                    }
                }
            }

            // Banner Watchdog 15s (chỉ xuất hiện khi đang xác nhận độ phân giải/DPI)
            if (extDisplaySnap.watchdog.active) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 56.dp, start = 14.dp, end = 14.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xE6172554))
                        .border(1.dp, Color(0xFF38BDF8), RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${extDisplaySnap.watchdog.summaryText} (${extDisplaySnap.watchdog.secondsRemaining}s)",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFE0F2FE),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "✓ Giữ",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF4ADE80),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { ExternalDisplayManager.confirmKeepGeometry() }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                    Text(
                        text = "↺ Hủy",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF87171),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { ExternalDisplayManager.revertGeometryImmediately("touchpad_revert") }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            // Viên thuốc phản hồi tinh tế (tự mờ sau 1.45s)
            androidx.compose.animation.AnimatedVisibility(
                visible = subtleStatusText.isNotEmpty(),
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = if (rotatePad90) 14.dp else 56.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xCC0F172A))
                        .border(0.8.dp, Color(0x4438BDF8), RoundedCornerShape(18.dp))
                        .padding(horizontal = 14.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = subtleStatusText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFFE0F2FE)
                    )
                }
            }

            // Tay cầm tối giản ở cạnh đáy để mở nhanh Thanh điều hướng & Ứng dụng DeX khi cần (giữ bề mặt sạch bóng chuẩn Samsung DeX!)
            if (!showQuickDockSheet && dexRunning) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(10.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xF0142D57))
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                ) {
                    SamsungDockMiniBtn(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Quay lại", Modifier.weight(1f)) {
                        onSendBackDex()
                    }
                    SamsungDockMiniBtn(Icons.Outlined.RadioButtonUnchecked, "Desktop", Modifier.weight(1f)) {
                        onShowDesktopDex()
                    }
                    SamsungDockMiniBtn(Icons.Outlined.Remove, "Thu nhỏ", Modifier.weight(1f)) {
                        scope.runOnTopDexApp(context, DesktopTaskAction.MINIMIZE)
                    }
                    SamsungDockMiniBtn(Icons.Outlined.Close, "Đóng app", Modifier.weight(1f)) {
                        scope.runOnTopDexApp(context, DesktopTaskAction.CLOSE)
                    }
                    SamsungDockMiniBtn(Icons.Outlined.Apps, "Mở app", Modifier.weight(1f)) {
                        showQuickDockSheet = true
                    }
                }
            } else if (!showQuickDockSheet) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { showQuickDockSheet = true }
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(46.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(Color(0x99E0F2FE))
                    )
                }
            }

            // =========================================================================
            // 3. NGĂN ĐIỀU HƯỚNG & ỨNG DỤNG NHANH (THU GỌN MẶC ĐỊNH — TRƯỢT LÊN KHI CHẠM)
            // =========================================================================
            androidx.compose.animation.AnimatedVisibility(
                visible = showQuickDockSheet,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(10.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xF0142D57))
                        .border(1.dp, Color(0x6693C5FD), RoundedCornerShape(22.dp))
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (dexRunning) {
                        OtherOutputButton(dexbEngine)
                        DexRunningApps()
                        DexDisplaySizeRow(appSettings) { next ->
                            appRepo.savePixdeskSettings(next)
                            dexbEngine.reapplyDesktopScale()
                        }
                    }
                    // 4 chế độ cửa sổ trên màn hình rời
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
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
                                    .background(if (sel) Color(0xFF2563EB) else Color(0xFF151E2E))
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

                    // Ứng dụng mở trực tiếp lên Samsung DeX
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
                                            subtleStatusText = "Đang mở ${app.label} trên DeX"
                                            showQuickDockSheet = false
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

                    // Hàng điều hướng DeX (Quay lại · Desktop · Đa nhiệm · Ứng dụng · Bảng nhanh · Thu gọn)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SamsungDockMiniBtn(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Quay lại", Modifier.weight(1f)) {
                            onSendBackDex()
                        }
                        SamsungDockMiniBtn(Icons.Outlined.RadioButtonUnchecked, "Desktop", Modifier.weight(1f)) {
                            showQuickDockSheet = false
                            onShowDesktopDex()
                        }
                        SamsungDockMiniBtn(Icons.Outlined.ViewWeek, "Đa nhiệm", Modifier.weight(1f)) {
                            onSendRecentsDex()
                        }
                        SamsungDockMiniBtn(Icons.Outlined.Apps, "Ứng dụng", Modifier.weight(1f)) {
                            showQuickDockSheet = false
                            onToggleDexStartMenu()
                        }
                        SamsungDockMiniBtn(Icons.Outlined.ShoppingBag, "CH Play", Modifier.weight(1f)) {
                            showQuickDockSheet = false
                            val store = context.packageManager.getLaunchIntentForPackage("com.android.vending")?.component
                            val sent = dexRunning && store != null && dexbEngine.launchOnDesktop(
                                dexbUi.desktopDisplayId, store.flattenToString(), fullscreen = false
                            ) { result ->
                                result.exceptionOrNull()?.message?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
                            }
                            if (!sent) CoverWorkspaceService.activeDexPresentation?.openPlayStoreFromRemote()
                            subtleStatusText = "Đang mở Kho CH Play trên DeX"
                        }
                        SamsungDockMiniBtn(Icons.Outlined.DirectionsCar, "Lái xe", Modifier.weight(1f)) {
                            showQuickDockSheet = false
                            DexDrivingLauncher.open(context) { error ->
                                if (error != null) Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                            }
                        }
                        SamsungDockMiniBtn(Icons.Outlined.Tune, "Nhanh", Modifier.weight(1f)) {
                            showQuickDockSheet = false
                            onToggleDexQuickPanel()
                        }
                        SamsungDockMiniBtn(Icons.Outlined.KeyboardArrowDown, "Ẩn", Modifier.weight(0.8f)) {
                            showQuickDockSheet = false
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

    // =========================================================================
    // 4. HỘP THOẠI HƯỚNG DẪN CỬ CHỈ & CÀI ĐẶT CHUẨN SAMSUNG DeX ONE UI
    // =========================================================================
    if (showGestureGuideDialog) {
        Dialog(onDismissRequest = { showGestureGuideDialog = false }) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = Color(0xFF0E1420),
                contentColor = Color.White,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, Color(0xFF233049), RoundedCornerShape(28.dp))
            ) {
                Column(
                    modifier = Modifier
                        .padding(20.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Cử chỉ bàn điều khiển Samsung DeX", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            Text("Chuẩn One UI (Galaxy S24 / S25 Ultra · Z Fold)", fontSize = 11.sp, color = Color(0xFF7DD3FC))
                        }
                        IconButton(onClick = { showGestureGuideDialog = false }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Outlined.Close, "Đóng", tint = Color(0xFF94A3B8))
                        }
                    }

                    // Bảng cử chỉ chuẩn Samsung DeX (1 / 2 / 3 / 4 ngón)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xFF141C2C))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        SamsungGestureRow("1 ngón", "Chạm để chọn · Chạm đúp & giữ để kéo thả cửa sổ")
                        SamsungGestureRow("2 ngón", "Chạm để chuột phải · Vuốt để cuộn · Chụm/mở để phóng to")
                        SamsungGestureRow("3 ngón", "Chạm để Quay lại · Vuốt lên Đa nhiệm · Vuốt xuống Desktop")
                        SamsungGestureRow("4 ngón", "Chạm để mở Ngăn kéo Ứng dụng Samsung DeX")
                        SamsungGestureRow("Chuột ngoài", "Tự động ẩn con trỏ trên ĐT · Chạy 100% trên màn hình DeX")
                    }

                    // Thanh trượt tốc độ con trỏ
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xFF141C2C))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Tốc độ con trỏ", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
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
                                inactiveTrackColor = Color(0xFF26334A)
                            )
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xFF141C2C))
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Cuộn tự nhiên (2 ngón)", fontSize = 13.sp, color = Color.White)
                        Switch(checked = naturalScrolling, onCheckedChange = { naturalScrolling = it })
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SamsungGuideActionPill("Căn giữa", Icons.Outlined.MyLocation, false, Modifier.weight(1f)) {
                            recenterControlFocus()
                            showGestureGuideDialog = false
                        }
                        SamsungGuideActionPill(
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
                        SamsungGuideActionPill(
                            if (isWirelessAdbConnected) "Gỡ lỗi Wi-Fi ✓" else "Kết nối ADB",
                            Icons.Outlined.WifiLock,
                            isWirelessAdbConnected,
                            Modifier.weight(1f)
                        ) {
                            showGestureGuideDialog = false
                            onOpenWirelessAdb()
                        }
                        SamsungGuideActionPill(
                            "Mở Samsung DeX",
                            Icons.Outlined.DesktopWindows,
                            false,
                            Modifier.weight(1f)
                        ) {
                            showGestureGuideDialog = false
                            DexbEngineManager.get(context).openDesktop { msg ->
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { showGestureGuideDialog = false; onOpenBluetoothSettings() },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("Bluetooth", fontSize = 12.sp) }
                        if (!FlipControlAccessibilityService.isEnabled) {
                            Button(
                                onClick = { showGestureGuideDialog = false; onOpenPermissionWizard() },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp)
                            ) { Text("Bật Trợ năng", fontSize = 12.sp) }
                        } else {
                            Button(
                                onClick = { showGestureGuideDialog = false; onOpenDexSettings() },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp)
                            ) { Text("Hình nền DeX", fontSize = 12.sp) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SamsungTouchpadIconBtn(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(if (active) Color(0xFF2563EB) else Color(0x40FFFFFF))
            .border(0.8.dp, if (active) Color(0xFF93C5FD) else Color(0x66FFFFFF), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(17.dp)
        )
    }
}

/** Android không cho biết TV có thật sự hiện hình hay không, nên để người dùng báo và đổi cách đưa hình. */
@Composable
private fun OtherOutputButton(engine: DexbEngineManager) {
    val context = LocalContext.current
    Text(
        text = "TV không hiện DeX? Thử cách khác",
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = Color.White,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF2563EB))
            .clickable {
                Toast.makeText(context, "Đang mở lại DeX bằng cách khác…", Toast.LENGTH_SHORT).show()
                engine.switchOutputRoute { message -> Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
            }
            .padding(horizontal = 14.dp, vertical = 8.dp)
    )
}

@Composable
private fun SamsungDockMiniBtn(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 5.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(icon, label, Modifier.size(18.dp), tint = Color(0xFFE2E8F0))
        Text(
            text = label,
            fontSize = 9.5.sp,
            color = Color(0xFF94A3B8),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SamsungGestureRow(tag: String, desc: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .width(74.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF1E293B))
                .padding(horizontal = 6.dp, vertical = 3.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(tag, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF7DD3FC), maxLines = 1)
        }
        Text(
            text = desc,
            fontSize = 11.sp,
            color = Color(0xFFCBD5E1),
            lineHeight = 15.sp,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun SamsungGuideActionPill(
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
