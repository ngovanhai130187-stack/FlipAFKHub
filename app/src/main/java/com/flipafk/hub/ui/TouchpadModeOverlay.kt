package com.flipafk.hub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.service.FlipControlAccessibilityService

/**
 * Chế độ Chuột / Bàn di chuột (DeX Touchpad Mode):
 * Tự động kích hoạt sau 5 giây kể từ khi kết nối cáp màn hình ngoài hoặc phản chiếu TV.
 * Vẫn cho phép mở Cài đặt DeX (Hình nền & Tiện ích) ngay từ thanh công cụ phía trên.
 */
@Composable
fun TouchpadModeOverlay(
    connectedTargetName: String,
    onOpenDexSettings: () -> Unit,
    onExitMouseMode: () -> Unit
) {
    var cursorX by remember { mutableFloatStateOf(0.5f) }
    var cursorY by remember { mutableFloatStateOf(0.5f) }
    var lastAction by remember { mutableStateOf("Sẵn sàng • Di chuyển 1 ngón để rê chuột") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF05070B))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Thanh tiêu đề Chế độ Chuột + nút Cài đặt DeX luôn sẵn sàng
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.Mouse, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Column {
                    Text("Chế độ Chuột DeX", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Text(connectedTargetName, fontSize = 9.sp, color = MaterialTheme.colorScheme.secondary)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                FilledTonalIconButton(
                    onClick = onOpenDexSettings,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(Icons.Default.Wallpaper, contentDescription = "Cài đặt DeX", modifier = Modifier.size(17.dp))
                }
                FilledTonalButton(
                    onClick = onExitMouseMode,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp)
                ) {
                    Text("Về DeX", fontSize = 11.sp)
                }
            }
        }

        // Bề mặt Touchpad cảm ứng chính
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(
                    Brush.radialGradient(
                        listOf(Color(0xFF151C2C), Color(0xFF0A0E17))
                    )
                )
                .border(1.dp, Color(0xFF263248), RoundedCornerShape(20.dp))
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        cursorX = (cursorX + dragAmount.x / 600f).coerceIn(0f, 1f)
                        cursorY = (cursorY + dragAmount.y / 600f).coerceIn(0f, 1f)
                        lastAction = "Con trỏ: ${(cursorX * 100).toInt()}%, ${(cursorY * 100).toInt()}%"
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { lastAction = "Click trái" },
                        onDoubleTap = { lastAction = "Double Click" },
                        onLongPress = { lastAction = "Click phải (Menu ngữ cảnh)" }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.TouchApp, null, tint = Color(0xFF334155), modifier = Modifier.size(36.dp))
                Spacer(Modifier.height(6.dp))
                Text(lastAction, fontSize = 11.sp, color = Color(0xFF94A3B8))
                Text("Chạm: Click trái • Nhấn giữ: Click phải", fontSize = 9.sp, color = Color(0xFF475569))
            }
        }

        // Nút chuột trái / phải + Thanh điều hướng nhanh
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { lastAction = "Click trái" },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f).height(42.dp)
            ) {
                Text("Chuột trái", fontSize = 11.sp)
            }
            FilledTonalButton(
                onClick = { lastAction = "Click phải" },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f).height(42.dp)
            ) {
                Text("Chuột phải", fontSize = 11.sp)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            IconButton(onClick = { FlipControlAccessibilityService.performBack() }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", Modifier.size(18.dp))
            }
            IconButton(onClick = { FlipControlAccessibilityService.performHome() }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Default.Home, "Home", Modifier.size(18.dp))
            }
            IconButton(onClick = { FlipControlAccessibilityService.performRecents() }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Default.ViewCarousel, "Recents", Modifier.size(18.dp))
            }
        }
    }
}
