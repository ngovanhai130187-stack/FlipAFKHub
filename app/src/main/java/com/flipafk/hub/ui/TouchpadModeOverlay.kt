package com.flipafk.hub.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.mouse.AirMouseGyroController
import com.flipafk.hub.service.FlipControlAccessibilityService
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow

enum class MouseControlMode(val label: String) {
    DEX_TRACKPAD("Trackpad DeX"),
    AIR_GYRO("Chuột bay"),
    HYBRID("Kết hợp")
}

/**
 * Bàn di chuột & Chuột Bay chuẩn Samsung DeX (v11.0):
 * - Mặc định chế độ Trackpad DeX (không bị trôi con trỏ khi đặt máy trên bàn giống laptop/DeX thật!)
 * - Tương thích 100% cả DexComposePresentation trên màn hình rời HDMI/TV lẫn các ứng dụng mở trên màn hình rời
 * - Đầy đủ thao tác PC DeX:
 *   + 1 ngón: Di chuột chính xác, chạm = Click trái, giữ nút "Kéo thả" để kéo thanh trượt/cửa sổ
 *   + 2 ngón: Cuộn dọc & ngang trực tiếp dưới con trỏ, chạm 2 ngón = Chuột phải (Menu ngữ cảnh / Back)
 *   + 3 ngón: Vuốt xuống = Hiện Desktop DeX, vuốt lên = Gần đây, trái/phải = Đổi cửa sổ
 */
@Composable
fun TouchpadModeOverlay(
    connectedTargetName: String,
    targetMouseDisplayId: Int = android.view.Display.DEFAULT_DISPLAY,
    pinnedApps: List<AppItem>,
    pointerScale: Float = 1.0f,
    onOpenPermissionWizard: () -> Unit,
    onCursorMove: (Float, Float) -> Unit,
    onCursorClick: () -> Boolean,
    onCursorDoubleClick: () -> Boolean = { false },
    onCursorRightClick: () -> Boolean = { false },
    onCursorScroll: (Float, Float) -> Boolean = { _, _ -> false },
    onCursorDragHold: (Boolean) -> Boolean = { false },
    onShowDesktopDex: () -> Unit = {},
    onLaunchAppExternal: (AppItem) -> Unit,
    onOpenDexSettings: () -> Unit,
    onExitMouseMode: () -> Unit
) {
    val context = LocalContext.current
    // Mặc định Trackpad DeX chuẩn Samsung DeX -> con trỏ đứng yên chuẩn xác, không bị trôi do rung tay!
    var controlMode by remember { mutableStateOf(MouseControlMode.DEX_TRACKPAD) }
    var sensitivity by remember { mutableFloatStateOf(1.35f) }
    var rightClickIsContextMenu by remember { mutableStateOf(true) }
    var dragLockActive by remember { mutableStateOf(false) }
    var cursorXNorm by remember { mutableFloatStateOf(0.5f) }
    var cursorYNorm by remember { mutableFloatStateOf(0.5f) }
    var lastAction by remember { mutableStateOf("Trackpad DeX sẵn sàng • Rê 1 ngón để di chuyển, chạm để Click") }

    val accessibilityReady = FlipControlAccessibilityService.isEnabled

    val applyRelativeDelta: (Float, Float) -> Unit = remember {
        { dxPx, dyPx ->
            val sysNorm = FlipControlAccessibilityService.moveSystemCursorBy(dxPx, dyPx)
            if (sysNorm != null) {
                cursorXNorm = sysNorm.first
                cursorYNorm = sysNorm.second
            } else {
                cursorXNorm = (cursorXNorm + dxPx / 1280f).coerceIn(0f, 1f)
                cursorYNorm = (cursorYNorm + dyPx / 720f).coerceIn(0f, 1f)
            }
            onCursorMove(cursorXNorm, cursorYNorm)
        }
    }

    val performLeftClick: () -> Unit = remember {
        {
            val dexClicked = onCursorClick()
            val sysOk = if (!dexClicked) FlipControlAccessibilityService.clickAtSystemCursor() else true
            lastAction = when {
                dexClicked -> "Click trái trên DeX (${(cursorXNorm * 100).toInt()}%, ${(cursorYNorm * 100).toInt()}%)"
                sysOk -> "Click trái (${(cursorXNorm * 100).toInt()}%, ${(cursorYNorm * 100).toInt()}%)"
                else -> "Cần bật Trợ năng để click xuyên app hệ thống"
            }
        }
    }

    val performDoubleClick: () -> Unit = remember {
        {
            val dexOk = onCursorDoubleClick()
            if (!dexOk) FlipControlAccessibilityService.doubleClickAtSystemCursor()
            lastAction = "Click Đúp"
        }
    }

    val performRightClick: () -> Unit = remember(rightClickIsContextMenu) {
        {
            if (rightClickIsContextMenu) {
                val dexMenu = onCursorRightClick()
                if (!dexMenu) FlipControlAccessibilityService.longPressAtSystemCursor()
                lastAction = "Chuột phải → Menu ngữ cảnh"
            } else {
                FlipControlAccessibilityService.performBack()
                lastAction = "Chuột phải → Quay lại (Back)"
            }
        }
    }

    val performScroll: (Float, Float) -> Unit = remember {
        { dx, dy ->
            val dexScrolled = onCursorScroll(dx, dy)
            if (!dexScrolled) {
                FlipControlAccessibilityService.scrollAtSystemCursor(dx, dy)
            }
        }
    }

    val recenterPointer: () -> Unit = remember {
        {
            val norm = FlipControlAccessibilityService.recenterSystemCursor()
            cursorXNorm = norm?.first ?: 0.5f
            cursorYNorm = norm?.second ?: 0.5f
            onCursorMove(cursorXNorm, cursorYNorm)
            lastAction = "Đã đưa con trỏ về giữa màn hình"
        }
    }

    DisposableEffect(pointerScale, targetMouseDisplayId) {
        FlipControlAccessibilityService.setSystemMouseVisible(true, pointerScale, targetMouseDisplayId)
        onCursorMove(cursorXNorm, cursorYNorm)
        onDispose {
            if (dragLockActive) onCursorDragHold(false)
            FlipControlAccessibilityService.setSystemMouseVisible(false)
        }
    }

    val gyroController = remember {
        AirMouseGyroController(context) { dx, dy -> applyRelativeDelta(dx, dy) }
    }

    LaunchedEffect(sensitivity) { gyroController.sensitivity = sensitivity }

    DisposableEffect(controlMode) {
        val useGyro = controlMode == MouseControlMode.AIR_GYRO || controlMode == MouseControlMode.HYBRID
        if (useGyro && !gyroController.start()) {
            lastAction = "Thiết bị không có Gyroscope • Đang dùng Trackpad DeX"
        } else if (!useGyro) {
            gyroController.stop()
        }
        onDispose { gyroController.stop() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF05080F))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Thanh tiêu đề gọn
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.Mouse, null, tint = Color(0xFF60A5FA), modifier = Modifier.size(18.dp))
                Column {
                    Text("Chuột điều khiển DeX", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Text(connectedTargetName, fontSize = 9.sp, color = Color(0xFF34D399))
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                FilledTonalIconButton(onClick = recenterPointer, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.MyLocation, "Giữa tâm", Modifier.size(15.dp))
                }
                FilledTonalIconButton(onClick = onShowDesktopDex, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.DesktopWindows, "Hiện DeX", Modifier.size(15.dp))
                }
                FilledTonalButton(
                    onClick = onExitMouseMode,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(30.dp)
                ) { Text("Thoát", fontSize = 10.sp) }
            }
        }

        if (!accessibilityReady) {
            Surface(
                color = Color(0xFF92400E),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenPermissionWizard)
            ) {
                Text(
                    "Bấm bật Trợ năng (2 bước) để chuột bấm được xuyên mọi ứng dụng ngoài màn hình rời",
                    fontSize = 10.sp,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }

        // 3 chế độ điều khiển (mặc định Trackpad DeX chuẩn xác)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            MouseControlMode.entries.forEach { m ->
                FilterChip(
                    selected = controlMode == m,
                    onClick = { controlMode = m },
                    label = { Text(m.label, fontSize = 10.sp, maxLines = 1) },
                    modifier = Modifier.weight(1f).height(30.dp)
                )
            }
        }

        // Vùng Trackpad đa điểm 1/2/3 ngón + Thanh cuộn cạnh phải
        Row(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Brush.radialGradient(listOf(Color(0xFF152036), Color(0xFF070B13))))
                    .border(
                        width = if (dragLockActive) 2.dp else 1.dp,
                        color = if (dragLockActive) Color(0xFFFACC15) else Color(0xFF3B82F6).copy(alpha = 0.45f),
                        shape = RoundedCornerShape(22.dp)
                    )
                    .pointerInput(controlMode, sensitivity, rightClickIsContextMenu) {
                        awaitEachGesture {
                            val firstDown = awaitFirstDown(requireUnconsumed = false)
                            val downTime = System.currentTimeMillis()
                            var maxPointers = 1
                            var totalTravel = 0f
                            var scrollAccumY = 0f
                            var scrollAccumX = 0f
                            var lastPositions = mutableMapOf(firstDown.id to firstDown.position)

                            while (true) {
                                val event = awaitPointerEvent()
                                val activeChanges = event.changes.filter { it.pressed }
                                if (activeChanges.size > maxPointers) maxPointers = activeChanges.size
                                if (activeChanges.isEmpty()) break

                                if (activeChanges.size == 1) {
                                    val c = activeChanges.first()
                                    val prev = lastPositions[c.id] ?: c.position
                                    val delta = c.position - prev
                                    val dist = hypot(delta.x, delta.y)
                                    totalTravel += dist
                                    if (controlMode != MouseControlMode.AIR_GYRO && dist > 0.4f) {
                                        // Gia tốc chuẩn laptop/Samsung DeX: rê chậm cực chính xác, vuốt nhanh sang hết màn
                                        val accel = (1f + (dist / 18f).pow(1.12f)).coerceAtMost(3.2f)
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

                                    if (abs(scrollAccumY) > 55f) {
                                        performScroll(0f, scrollAccumY * 2.4f)
                                        lastAction = if (scrollAccumY > 0) "Cuộn 2 ngón ↓" else "Cuộn 2 ngón ↑"
                                        scrollAccumY = 0f
                                    } else if (abs(scrollAccumX) > 65f) {
                                        performScroll(scrollAccumX * 2.4f, 0f)
                                        lastAction = "Cuộn ngang 2 ngón ↔"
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
                                }

                                lastPositions = activeChanges.associate { it.id to it.position }.toMutableMap()
                            }

                            val elapsed = System.currentTimeMillis() - downTime
                            if (elapsed < 260L && totalTravel < 22f) {
                                when (maxPointers) {
                                    1 -> performLeftClick()
                                    2 -> performRightClick()
                                    else -> {
                                        performDoubleClick()
                                        lastAction = "Chạm 3 ngón → Click Đúp"
                                    }
                                }
                            } else if (maxPointers >= 3) {
                                if (abs(scrollAccumX) > abs(scrollAccumY) && abs(scrollAccumX) > 70f) {
                                    FlipControlAccessibilityService.performRecents()
                                    lastAction = "3 ngón trái/phải → Đổi cửa sổ"
                                } else if (scrollAccumY < -70f) {
                                    FlipControlAccessibilityService.performRecents()
                                    lastAction = "3 ngón lên → Gần đây"
                                } else if (scrollAccumY > 70f) {
                                    onShowDesktopDex()
                                    lastAction = "3 ngón xuống → Về Desktop DeX"
                                }
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(10.dp)) {
                    Icon(
                        if (controlMode == MouseControlMode.AIR_GYRO) Icons.Default.ScreenRotation else Icons.Default.TouchApp,
                        contentDescription = null,
                        tint = if (dragLockActive) Color(0xFFFACC15) else Color(0xFF60A5FA).copy(alpha = 0.55f),
                        modifier = Modifier.size(30.dp)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(lastAction, fontSize = 10.sp, color = Color(0xFFE2E8F0), maxLines = 2)
                    Text(
                        "1 ngón: Di/Click • 2 ngón: Cuộn/Phải • 3 ngón: Desktop/Gần đây",
                        fontSize = 8.sp,
                        color = Color(0xFF64748B)
                    )
                }
            }

            // Thanh cuộn dọc 1 tay cạnh phải
            var edgeScrollAccum by remember { mutableFloatStateOf(0f) }
            Box(
                modifier = Modifier
                    .width(34.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF111827))
                    .border(1.dp, Color(0xFF1F2937), RoundedCornerShape(14.dp))
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(onDragEnd = { edgeScrollAccum = 0f }) { change, dragAmount ->
                            change.consume()
                            edgeScrollAccum += dragAmount
                            if (abs(edgeScrollAccum) > 48f) {
                                performScroll(0f, edgeScrollAccum * 2.5f)
                                lastAction = if (edgeScrollAccum > 0) "Cuộn xuống ↓" else "Cuộn lên ↑"
                                edgeScrollAccum = 0f
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxHeight().padding(vertical = 8.dp)
                ) {
                    Icon(Icons.Default.KeyboardArrowUp, null, tint = Color(0xFF64748B), modifier = Modifier.size(16.dp))
                    Text("Cuộn", fontSize = 8.sp, color = Color(0xFF64748B))
                    Icon(Icons.Default.KeyboardArrowDown, null, tint = Color(0xFF64748B), modifier = Modifier.size(16.dp))
                }
            }
        }

        // Thanh DPI + Chuyển chức năng Chuột Phải + Kéo thả
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("DPI ${"%.1f".format(sensitivity)}x", fontSize = 9.sp, color = Color(0xFF94A3B8))
            Slider(
                value = sensitivity,
                onValueChange = { sensitivity = it },
                valueRange = 0.5f..3.0f,
                modifier = Modifier.weight(1f).height(24.dp)
            )
            TextButton(
                onClick = { rightClickIsContextMenu = !rightClickIsContextMenu },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                modifier = Modifier.height(24.dp)
            ) { Text(if (rightClickIsContextMenu) "Phải: Menu" else "Phải: Back", fontSize = 9.sp) }
        }

        // Phím tắt app ghim mở nhanh lên màn rời
        if (pinnedApps.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(pinnedApps.take(6), key = { "tp_${it.packageName}" }) { app ->
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color(0xFF1E293B))
                            .clickable { onLaunchAppExternal(app) },
                        contentAlignment = Alignment.Center
                    ) {
                        app.iconBitmap?.let {
                            Image(bitmap = it.asImageBitmap(), contentDescription = app.label, modifier = Modifier.size(21.dp).clip(CircleShape))
                        }
                    }
                }
            }
        }

        // 4 nút chuột chuẩn PC: Chuột Trái / Kéo thả / Đúp / Chuột Phải
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Button(
                onClick = performLeftClick,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.weight(1.2f).height(40.dp)
            ) { Text("Chuột Trái", fontSize = 11.sp, fontWeight = FontWeight.Bold) }

            FilledTonalButton(
                onClick = {
                    dragLockActive = !dragLockActive
                    onCursorDragHold(dragLockActive)
                    lastAction = if (dragLockActive) "Đang giữ kéo thả (rê 1 ngón để kéo)" else "Đã thả chuột"
                },
                colors = if (dragLockActive) ButtonDefaults.filledTonalButtonColors(containerColor = Color(0xFFFACC15), contentColor = Color(0xFF111827))
                else ButtonDefaults.filledTonalButtonColors(),
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.weight(0.85f).height(40.dp)
            ) { Text(if (dragLockActive) "Thả" else "Kéo", fontSize = 10.sp) }

            FilledTonalButton(
                onClick = performDoubleClick,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.weight(0.75f).height(40.dp)
            ) { Text("Đúp", fontSize = 10.sp) }

            FilledTonalButton(
                onClick = performRightClick,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.weight(1f).height(40.dp)
            ) { Text("Chuột Phải", fontSize = 11.sp) }
        }

        // Thanh điều hướng DeX ở đáy
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            IconButton(onClick = { FlipControlAccessibilityService.performBack() }, modifier = Modifier.size(30.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", Modifier.size(17.dp), tint = Color.White)
            }
            IconButton(onClick = onShowDesktopDex, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.DesktopWindows, "Desktop DeX", Modifier.size(17.dp), tint = Color(0xFF60A5FA))
            }
            IconButton(onClick = onOpenDexSettings, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.Wallpaper, "Hình nền DeX", Modifier.size(17.dp), tint = Color.White)
            }
            IconButton(onClick = { FlipControlAccessibilityService.performRecents() }, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.ViewCarousel, "Recents", Modifier.size(17.dp), tint = Color.White)
            }
        }
    }
}
