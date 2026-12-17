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
    AIR_GYRO("Chuột bay"),
    DEX_TRACKPAD("Trackpad"),
    HYBRID("Kết hợp")
}

/**
 * Bảng điều khiển Chuột Bay & Bàn di chuột đa điểm chuẩn Samsung DeX (khớp Ảnh 5):
 * - 1 ngón: di chuyển có gia tốc / chạm = Click trái
 * - 2 ngón: vuốt cuộn dọc & ngang / chạm 2 ngón = Bấm phải
 * - 3 ngón: chạm 3 ngón = Bấm giữa / vuốt xuống = Hiện Desktop (Home) / vuốt lên = Gần đây (Recents) / trái-phải = Đổi cửa sổ
 * - Kết hợp Gyroscope Air Mouse + kích thước con trỏ tuỳ chỉnh (Nhỏ/Vừa/Lớn)
 */
@Composable
fun TouchpadModeOverlay(
    connectedTargetName: String,
    targetMouseDisplayId: Int = android.view.Display.DEFAULT_DISPLAY,
    pinnedApps: List<AppItem>,
    pointerScale: Float = 1.0f,
    onOpenPermissionWizard: () -> Unit,
    onCursorMove: (Float, Float) -> Unit,
    onCursorClick: () -> String?,
    onShowDesktopDex: () -> Unit = {},
    onLaunchAppExternal: (AppItem) -> Unit,
    onOpenDexSettings: () -> Unit,
    onExitMouseMode: () -> Unit
) {
    val context = LocalContext.current
    var controlMode by remember { mutableStateOf(MouseControlMode.HYBRID) }
    var sensitivity by remember { mutableFloatStateOf(1.45f) }
    var rightClickIsBack by remember { mutableStateOf(true) }
    var cursorXNorm by remember { mutableFloatStateOf(0.5f) }
    var cursorYNorm by remember { mutableFloatStateOf(0.5f) }
    var lastAction by remember { mutableStateOf("Sẵn sàng • Vẫy máy (Chuột bay) hoặc dùng Trackpad 1/2/3 ngón") }

    val accessibilityReady = FlipControlAccessibilityService.isEnabled

    val applyRelativeDelta: (Float, Float) -> Unit = remember {
        { dxPx, dyPx ->
            val sysNorm = FlipControlAccessibilityService.moveSystemCursorBy(dxPx, dyPx)
            if (sysNorm != null) {
                cursorXNorm = sysNorm.first
                cursorYNorm = sysNorm.second
            } else {
                cursorXNorm = (cursorXNorm + dxPx / 900f).coerceIn(0f, 1f)
                cursorYNorm = (cursorYNorm + dyPx / 1600f).coerceIn(0f, 1f)
            }
            onCursorMove(cursorXNorm, cursorYNorm)
        }
    }

    val performLeftClick: () -> Unit = remember {
        {
            val extOpened = onCursorClick()
            val sysOk = FlipControlAccessibilityService.clickAtSystemCursor()
            lastAction = when {
                extOpened != null -> "Đã click mở $extOpened trên màn hình rời"
                sysOk -> "Click trái (${(cursorXNorm * 100).toInt()}%, ${(cursorYNorm * 100).toInt()}%)"
                else -> "Click trái (Mở khoá Trợ năng để click xuyên app)"
            }
        }
    }

    val performRightClick: () -> Unit = remember(rightClickIsBack) {
        {
            if (rightClickIsBack) {
                FlipControlAccessibilityService.performBack()
                lastAction = "Chuột phải → Quay lại (Back)"
            } else {
                FlipControlAccessibilityService.longPressAtSystemCursor()
                lastAction = "Chuột phải → Menu ngữ cảnh (Giữ)"
            }
        }
    }

    val recenterPointer: () -> Unit = remember {
        {
            val norm = FlipControlAccessibilityService.recenterSystemCursor()
            cursorXNorm = norm?.first ?: 0.5f
            cursorYNorm = norm?.second ?: 0.5f
            onCursorMove(cursorXNorm, cursorYNorm)
            lastAction = "Đã căn giữa tâm con trỏ"
        }
    }

    DisposableEffect(pointerScale, targetMouseDisplayId) {
        FlipControlAccessibilityService.setSystemMouseVisible(true, pointerScale, targetMouseDisplayId)
        onDispose {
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
            lastAction = "Không có cảm biến Gyroscope • Đang dùng Trackpad"
        } else if (!useGyro) {
            gyroController.stop()
        }
        onDispose { gyroController.stop() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF04070C))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.Mouse, null, tint = Color(0xFF60A5FA), modifier = Modifier.size(18.dp))
                Column {
                    Text("Pixdesk DeX Air Mouse", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Text(connectedTargetName, fontSize = 9.sp, color = Color(0xFF34D399))
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                FilledTonalIconButton(onClick = recenterPointer, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.MyLocation, "Căn giữa tâm", Modifier.size(15.dp))
                }
                FilledTonalIconButton(onClick = onOpenDexSettings, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Wallpaper, "Hình nền DeX", Modifier.size(15.dp))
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
                    "Bấm vào đây để mở khoá Trợ năng (2 bước) → Hiện con trỏ Chuột Bay thật trên mọi app & TV",
                    fontSize = 10.sp,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            MouseControlMode.entries.forEach { m ->
                FilterChip(
                    selected = controlMode == m,
                    onClick = { controlMode = m },
                    label = { Text(m.label, fontSize = 9.sp, maxLines = 1) },
                    modifier = Modifier.weight(1f).height(30.dp)
                )
            }
        }

        // Bề mặt Trackpad đa điểm 1/2/3 ngón + Thanh cuộn cạnh phải
        Row(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Brush.radialGradient(listOf(Color(0xFF141E30), Color(0xFF06090F))))
                    .border(1.dp, Color(0xFF3B82F6).copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                    .pointerInput(controlMode, sensitivity, rightClickIsBack) {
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
                                    if (controlMode != MouseControlMode.AIR_GYRO && dist > 0.5f) {
                                        val accel = (1f + (dist / 16f).pow(1.15f)).coerceAtMost(3.4f)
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

                                    if (abs(scrollAccumY) > 65f) {
                                        FlipControlAccessibilityService.scrollAtSystemCursor(0f, scrollAccumY * 2.2f)
                                        lastAction = if (scrollAccumY > 0) "Cuộn 2 ngón ↓" else "Cuộn 2 ngón ↑"
                                        scrollAccumY = 0f
                                    } else if (abs(scrollAccumX) > 75f) {
                                        FlipControlAccessibilityService.scrollAtSystemCursor(scrollAccumX * 2.2f, 0f)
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
                            if (elapsed < 270L && totalTravel < 24f) {
                                when (maxPointers) {
                                    1 -> performLeftClick()
                                    2 -> performRightClick()
                                    else -> {
                                        FlipControlAccessibilityService.doubleClickAtSystemCursor()
                                        lastAction = "Chạm 3 ngón → Bấm giữa"
                                    }
                                }
                            } else if (maxPointers >= 3) {
                                if (abs(scrollAccumX) > abs(scrollAccumY) && abs(scrollAccumX) > 75f) {
                                    FlipControlAccessibilityService.performRecents()
                                    lastAction = "3 ngón trái/phải → Đổi cửa sổ"
                                } else if (scrollAccumY < -75f) {
                                    FlipControlAccessibilityService.performRecents()
                                    lastAction = "3 ngón vuốt lên → Gần đây"
                                } else if (scrollAccumY > 75f) {
                                    FlipControlAccessibilityService.performHome()
                                    lastAction = "3 ngón vuốt xuống → Desktop"
                                }
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(8.dp)) {
                    Icon(
                        if (controlMode == MouseControlMode.AIR_GYRO) Icons.Default.ScreenRotation else Icons.Default.TouchApp,
                        contentDescription = null,
                        tint = Color(0xFF60A5FA).copy(alpha = 0.55f),
                        modifier = Modifier.size(30.dp)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(lastAction, fontSize = 10.sp, color = Color(0xFFE2E8F0), maxLines = 2)
                    Text(
                        "1 ngón: Di/Chạm • 2 ngón: Cuộn/Phải • 3 ngón: Giữa/Desktop/Gần đây/Đổi cửa sổ",
                        fontSize = 8.sp,
                        color = Color(0xFF64748B)
                    )
                }
            }

            // Thanh kéo cuộn dọc 1 tay cạnh phải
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
                            if (abs(edgeScrollAccum) > 55f) {
                                FlipControlAccessibilityService.scrollAtSystemCursor(0f, edgeScrollAccum * 2.5f)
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
                onClick = { rightClickIsBack = !rightClickIsBack },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                modifier = Modifier.height(24.dp)
            ) { Text(if (rightClickIsBack) "Phải: Back" else "Phải: Menu", fontSize = 9.sp) }
        }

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

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(
                onClick = performLeftClick,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 6.dp),
                modifier = Modifier.weight(1.2f).height(40.dp)
            ) { Text("Chuột Trái", fontSize = 11.sp, fontWeight = FontWeight.Bold) }

            FilledTonalButton(
                onClick = {
                    FlipControlAccessibilityService.doubleClickAtSystemCursor()
                    lastAction = "Click Đúp"
                },
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 6.dp),
                modifier = Modifier.weight(0.8f).height(40.dp)
            ) { Text("Đúp", fontSize = 10.sp) }

            FilledTonalButton(
                onClick = performRightClick,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 6.dp),
                modifier = Modifier.weight(1f).height(40.dp)
            ) { Text("Chuột Phải", fontSize = 11.sp) }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            IconButton(onClick = { FlipControlAccessibilityService.performBack() }, modifier = Modifier.size(30.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", Modifier.size(17.dp), tint = Color.White)
            }
            IconButton(onClick = onShowDesktopDex, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.DesktopWindows, "Hiện Desktop DeX", Modifier.size(17.dp), tint = Color(0xFF60A5FA))
            }
            IconButton(onClick = { FlipControlAccessibilityService.performHome() }, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.Home, "Home", Modifier.size(17.dp), tint = Color.White)
            }
            IconButton(onClick = { FlipControlAccessibilityService.performRecents() }, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.ViewCarousel, "Recents", Modifier.size(17.dp), tint = Color.White)
            }
        }
    }
}
