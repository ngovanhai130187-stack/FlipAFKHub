package com.flipafk.hub.ui

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.mouse.AirMouseGyroController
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
    onLaunchAppExternal: (AppItem) -> Unit = {},
    onOpenDexSettings: () -> Unit = {},
    onExitMouseMode: () -> Unit
) {
    val context = LocalContext.current
    val hostView = LocalView.current

    var sensitivity by remember { mutableFloatStateOf(1.35f) }
    var naturalScrolling by remember { mutableStateOf(true) }
    var rotatePad90 by remember { mutableStateOf(false) }
    var airGyroEnabled by remember { mutableStateOf(false) }
    var showGuideAndSettings by remember { mutableStateOf(false) }
    var hasTouchedOnce by remember { mutableStateOf(false) }
    var isHoldingDrag by remember { mutableStateOf(false) }

    var cursorXNorm by remember { mutableFloatStateOf(0.5f) }
    var cursorYNorm by remember { mutableFloatStateOf(0.5f) }
    var subtleStatusText by remember { mutableStateOf("") }

    val applyRelativeDelta: (Float, Float) -> Unit = remember(rotatePad90) {
        { rawDx, rawDy ->
            val dxPx = if (rotatePad90) rawDy else rawDx
            val dyPx = if (rotatePad90) -rawDx else rawDy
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
            if (!dexClicked) FlipControlAccessibilityService.clickAtSystemCursor()
        }
    }

    val performRightClick: () -> Unit = remember {
        {
            val dexMenu = onCursorRightClick()
            if (!dexMenu) FlipControlAccessibilityService.longPressAtSystemCursor()
        }
    }

    val performScroll: (Float, Float) -> Unit = remember(naturalScrolling, rotatePad90) {
        { rawDx, rawDy ->
            val sx = if (rotatePad90) rawDy else rawDx
            val sy = if (rotatePad90) -rawDx else rawDy
            val dir = if (naturalScrolling) 1f else -1f
            val dexScrolled = onCursorScroll(sx * dir, sy * dir)
            if (!dexScrolled) {
                FlipControlAccessibilityService.scrollAtSystemCursor(sx * dir, sy * dir)
            }
        }
    }

    val recenterPointer: () -> Unit = remember {
        {
            val norm = FlipControlAccessibilityService.recenterSystemCursor()
            cursorXNorm = norm?.first ?: 0.5f
            cursorYNorm = norm?.second ?: 0.5f
            onCursorMove(cursorXNorm, cursorYNorm)
            subtleStatusText = "Đã đưa con trỏ về giữa"
        }
    }

    DisposableEffect(pointerScale, targetMouseDisplayId) {
        FlipControlAccessibilityService.setSystemMouseVisible(true, pointerScale, targetMouseDisplayId)
        onCursorMove(cursorXNorm, cursorYNorm)
        onDispose {
            if (isHoldingDrag) onCursorDragHold(false)
            FlipControlAccessibilityService.setSystemMouseVisible(false)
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
        // 1. TOÀN BỘ MÀN HÌNH ĐEN AMOLED LÀ BỀ MẶT BÀN DI CHUỘT S24 ULTRA
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 48.dp, bottom = 46.dp)
                .pointerInput(sensitivity, naturalScrolling, rotatePad90) {
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        hasTouchedOnce = true
                        val downTime = System.currentTimeMillis()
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

                                // Nhấn giữ tại chỗ > 340ms rồi bắt đầu di chuyển = Kéo thả (Drag & Drop chuẩn S24 Ultra!)
                                if (!dragEngaged && totalTravel < 14f && (System.currentTimeMillis() - downTime) > 340L && dist > 1.2f) {
                                    dragEngaged = true
                                    isHoldingDrag = true
                                    onCursorDragHold(true)
                                    subtleStatusText = "Đang kéo thả"
                                }

                                if (dist > 0.35f) {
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

                                if (abs(scrollAccumY) > 48f) {
                                    performScroll(0f, scrollAccumY * 2.5f)
                                    scrollAccumY = 0f
                                } else if (abs(scrollAccumX) > 58f) {
                                    performScroll(scrollAccumX * 2.5f, 0f)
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
                            onCursorDragHold(false)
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
                                        FlipControlAccessibilityService.performBack()
                                        subtleStatusText = "Quay lại"
                                    }
                                    else -> {
                                        onToggleDexStartMenu()
                                        subtleStatusText = "Ngăn kéo ứng dụng DeX"
                                    }
                                }
                            } else if (maxPointers >= 3) {
                                if (abs(scrollAccumX) > abs(scrollAccumY) && abs(scrollAccumX) > 65f) {
                                    FlipControlAccessibilityService.performRecents()
                                    subtleStatusText = "Chuyển cửa sổ"
                                } else if (scrollAccumY < -65f) {
                                    FlipControlAccessibilityService.performRecents()
                                    subtleStatusText = "Ứng dụng gần đây"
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
            // Hình mờ tối giản chuẩn S24 Ultra — tự mờ đi ngay khi chạm để màn đen hoàn toàn
            AnimatedVisibility(visible = !hasTouchedOnce, enter = fadeIn(), exit = fadeOut()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 24.dp)
                ) {
                    Icon(
                        Icons.Outlined.TouchApp,
                        contentDescription = null,
                        tint = Color(0xFF334155),
                        modifier = Modifier.size(40.dp)
                    )
                    Text(
                        text = "Bàn di chuột Samsung DeX",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFF64748B)
                    )
                    Text(
                        text = "1 ngón: Di chuyển / Chọn · 2 ngón: Cuộn / Chuột phải\n3 ngón: Quay lại / Desktop · 4 ngón: Tất cả ứng dụng",
                        fontSize = 11.sp,
                        color = Color(0xFF475569),
                        textAlign = TextAlign.Center,
                        lineHeight = 16.sp
                    )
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
                    text = "DeX · $connectedTargetName",
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8),
                    maxLines = 1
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
                IconButton(
                    onClick = {
                        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                        @Suppress("DEPRECATION")
                        imm?.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0)
                        hostView.requestFocus()
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(Icons.Outlined.Keyboard, "Bàn phím ảo", tint = Color(0xFF94A3B8), modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = onExitMouseMode, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Outlined.Close, "Đóng bàn di chuột", tint = Color(0xFF94A3B8), modifier = Modifier.size(20.dp))
                }
            }
        }

        // 3. VÙNG CLICKPAD MẢNH Ở CẠNH ĐÁY GIỐNG BÀN DI CHUỘT LAPTOP / S24 ULTRA (KHÔNG MÀU TÍM!)
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(46.dp)
                .background(Color(0xFF07090D))
                .border(0.5.dp, Color(0xFF1A1F2B))
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(onClick = performLeftClick),
                contentAlignment = Alignment.Center
            ) {
                Text("Trái", fontSize = 11.sp, color = Color(0xFF64748B))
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
                Icon(Icons.Outlined.DesktopWindows, "Desktop DeX", tint = Color(0xFF64748B), modifier = Modifier.size(17.dp))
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
                Text("Phải", fontSize = 11.sp, color = Color(0xFF64748B))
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
                            text = "• 1 ngón: Di chuyển / Chạm chọn / Nhấn giữ rồi rê để Kéo thả\n• 2 ngón: Chạm = Chuột phải · Vuốt = Cuộn trang\n• 3 ngón: Chạm = Quay lại · Vuốt xuống = Desktop · Lên = Gần đây\n• 4 ngón: Chạm = Mở tất cả ứng dụng DeX",
                            fontSize = 12.sp,
                            color = Color(0xFFCBD5E1),
                            lineHeight = 18.sp
                        )

                        Column {
                            Text("Tốc độ con trỏ: ${"%.1f".format(sensitivity)}x", fontSize = 12.sp, color = Color(0xFF94A3B8))
                            Slider(
                                value = sensitivity,
                                onValueChange = { sensitivity = it },
                                valueRange = 0.6f..2.8f
                            )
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
