package com.flipafk.hub.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Display
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.flipafk.hub.data.GeminiAssistantController
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.model.MediaPlaybackSnapshot
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.service.PixdeskNotificationListenerService
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class DrivingQuickDestination(
    val id: String,
    val label: String,
    val subLabel: String,
    val icon: ImageVector,
    val accent: Color,
    val query: String,
    val isSavedPlace: Boolean = false
)

/**
 * Chế độ Lái xe One UI 9 Pro (tích hợp Google Gemini AI + Google Maps Turn-by-Turn):
 * - Thiết kế chữ lớn, nút cảm ứng rộng, tương phản cao (hỗ trợ nền Đen AMOLED chống chói đêm / Nền Sáng ban ngày)
 * - Tự giữ sáng màn hình (`FLAG_KEEP_SCREEN_ON`) và hỗ trợ bật Không làm phiền khi lái xe
 * - Hoạt động mượt trên cả Màn hình trong, Màn hình ngoài Flex Window (720×748) và Màn hình rời DeX!
 */
@Composable
fun OneUi9DrivingModeScreen(
    settings: PixdeskSettings,
    quickActions: QuickActionsController,
    targetDisplayId: Int = Display.DEFAULT_DISPLAY,
    isCompactCover: Boolean = false,
    onUpdateSettings: (PixdeskSettings) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val toggleState by QuickActionsController.stateFlow.collectAsState()
    val mediaSnapshot by PixdeskNotificationListenerService.mediaSnapshot.collectAsState()

    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var destinationInput by remember { mutableStateOf("") }
    var btCarConnected by remember { mutableStateOf(GeminiAssistantController.isBluetoothAudioConnected(context)) }
    var showPlacesDialog by remember { mutableStateOf(false) }

    val isNight = settings.drivingNightMode
    val bgTop = if (isNight) Color(0xFF060911) else Color(0xFFF4F7FB)
    val bgBottom = if (isNight) Color(0xFF0E1525) else Color(0xFFE5EDF8)
    val cardColor = if (isNight) Color(0xFF141B2B) else Color(0xFFFFFFFF)
    val cardElevated = if (isNight) Color(0xFF1E293B) else Color(0xFFEFF4FA)
    val borderCol = if (isNight) Color(0x28FFFFFF) else Color(0x1F0F172A)
    val textMain = if (isNight) Color(0xFFFFFFFF) else Color(0xFF0F172A)
    val textSub = if (isNight) Color(0xFF94A3B8) else Color(0xFF475569)

    // Giữ màn hình luôn sáng trong lúc lái xe & tự bật DND nếu người dùng chọn
    DisposableEffect(context) {
        val activity = context.findHostActivity()
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val enabledDndHere = settings.drivingAutoDnd && !QuickActionsController.lastKnownState.dndEnabled
        if (enabledDndHere) {
            runCatching { quickActions.toggleDnd() }
        }
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (enabledDndHere && QuickActionsController.lastKnownState.dndEnabled) {
                runCatching { quickActions.toggleDnd() }
            }
        }
    }

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                nowMillis = System.currentTimeMillis()
                btCarConnected = GeminiAssistantController.isBluetoothAudioConnected(context)
                quickActions.readStateAsync()
                delay(15_000L)
            }
        }
    }

    val timeStr = remember(nowMillis) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMillis))
    }

    val quickDestinations = remember(settings.drivingHomeAddress, settings.drivingWorkAddress) {
        listOf(
            DrivingQuickDestination(
                id = "home",
                label = "Về nhà",
                subLabel = settings.drivingHomeAddress.ifBlank { "Chạm đặt địa chỉ" },
                icon = Icons.Outlined.Home,
                accent = Color(0xFF38BDF8),
                query = settings.drivingHomeAddress,
                isSavedPlace = true
            ),
            DrivingQuickDestination(
                id = "work",
                label = "Công ty",
                subLabel = settings.drivingWorkAddress.ifBlank { "Chạm đặt địa chỉ" },
                icon = Icons.Outlined.WorkOutline,
                accent = Color(0xFF818CF8),
                query = settings.drivingWorkAddress,
                isSavedPlace = true
            ),
            DrivingQuickDestination(
                id = "gas",
                label = "Trạm xăng",
                subLabel = "Gần nhất",
                icon = Icons.Outlined.LocalGasStation,
                accent = Color(0xFFF59E0B),
                query = "Trạm xăng gần đây"
            ),
            DrivingQuickDestination(
                id = "parking",
                label = "Bãi đỗ xe",
                subLabel = "Gần nhất",
                icon = Icons.Outlined.LocalParking,
                accent = Color(0xFF34D399),
                query = "Bãi đỗ xe gần đây"
            ),
            DrivingQuickDestination(
                id = "coffee",
                label = "Cà phê",
                subLabel = "Nghỉ chân",
                icon = Icons.Outlined.LocalCafe,
                accent = Color(0xFFFB7185),
                query = "Quán cà phê gần đây"
            ),
            DrivingQuickDestination(
                id = "hospital",
                label = "Bệnh viện",
                subLabel = "Khẩn cấp",
                icon = Icons.Outlined.LocalHospital,
                accent = Color(0xFFEF4444),
                query = "Bệnh viện gần đây"
            )
        )
    }

    val geminiPrompts = remember {
        listOf(
            "Tình trạng giao thông gần tôi hiện tại thế nào?",
            "Thời tiết hôm nay và cảnh báo mưa trên đường?",
            "Tìm quán ăn ngon dọc tuyến đường gần đây",
            "Gợi ý nhạc thư giãn để lái xe an toàn"
        )
    }

    val geminiBrush = remember {
        Brush.linearGradient(
            colors = listOf(Color(0xFF2563EB), Color(0xFF7C3AED), Color(0xFF06B6D4))
        )
    }
    val mapsBrush = remember {
        Brush.linearGradient(
            colors = listOf(Color(0xFF059669), Color(0xFF0D9488), Color(0xFF0284C7))
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(bgTop, bgBottom)))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = if (isCompactCover) 8.dp else 14.dp, vertical = if (isCompactCover) 6.dp else 10.dp)
        ) {
            // 1. THANH ĐẦU TRANG ONE UI 9 LÁI XE (ĐỒNG HỒ LỚN + TRẠNG THÁI BT XE HƠI + ĐÊM/NGÀY + DND)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(if (isCompactCover) 36.dp else 42.dp)
                        .clip(CircleShape)
                        .background(cardColor)
                        .border(1.dp, borderCol, CircleShape)
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Thoát chế độ lái xe",
                        tint = textMain,
                        modifier = Modifier.size(if (isCompactCover) 18.dp else 21.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = timeStr,
                            fontSize = if (isCompactCover) 18.sp else 23.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = textMain,
                            maxLines = 1
                        )
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (btCarConnected) Color(0xFF16A34A) else cardElevated)
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = if (btCarConnected) "BT Xe hơi" else "One UI 9 Lái xe",
                                fontSize = if (isCompactCover) 9.sp else 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (btCarConnected) Color.White else textSub,
                                maxLines = 1
                            )
                        }
                    }
                    if (!isCompactCover) {
                        Text(
                            text = "${GeminiAssistantController.getAssistantStatusLabel(context)} · Pin ${toggleState.batteryPercent}%",
                            fontSize = 11.sp,
                            color = textSub,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Nút bật/tắt Không làm phiền
                Box(
                    modifier = Modifier
                        .size(if (isCompactCover) 34.dp else 40.dp)
                        .clip(CircleShape)
                        .background(if (toggleState.dndEnabled) Color(0xFF6366F1) else cardColor)
                        .border(1.dp, borderCol, CircleShape)
                        .clickable {
                            quickActions.toggleDnd()
                            quickActions.refreshNowAsync()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.DoNotDisturbOn,
                        contentDescription = "Không làm phiền",
                        tint = if (toggleState.dndEnabled) Color.White else textMain,
                        modifier = Modifier.size(if (isCompactCover) 17.dp else 19.dp)
                    )
                }

                // Nút chuyển Chế độ Đêm AMOLED / Ban ngày
                Box(
                    modifier = Modifier
                        .size(if (isCompactCover) 34.dp else 40.dp)
                        .clip(CircleShape)
                        .background(cardColor)
                        .border(1.dp, borderCol, CircleShape)
                        .clickable { onUpdateSettings(settings.copy(drivingNightMode = !isNight)) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (isNight) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                        contentDescription = "Đêm / Ngày",
                        tint = if (isNight) Color(0xFFFBBF24) else Color(0xFF1E293B),
                        modifier = Modifier.size(if (isCompactCover) 17.dp else 19.dp)
                    )
                }
            }

            Spacer(Modifier.height(if (isCompactCover) 8.dp else 12.dp))

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(if (isCompactCover) 8.dp else 12.dp),
                contentPadding = PaddingValues(bottom = 12.dp)
            ) {
                // 2. HAI NÚT HERO KHỔNG LỒ: HỎI GEMINI (GIỌNG NÓI) & DẪN ĐƯỜNG GOOGLE MAPS
                item(key = "driving_hero_actions") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(if (isCompactCover) 8.dp else 10.dp)
                    ) {
                        // Nút Trợ lý ảo Google Gemini
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .height(if (isCompactCover) 74.dp else 94.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(geminiBrush)
                                .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(22.dp))
                                .clickable {
                                    GeminiAssistantController.launchGeminiVoice(context, targetDisplayId)
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Outlined.AutoAwesome,
                                    contentDescription = "Gemini AI",
                                    tint = Color.White,
                                    modifier = Modifier.size(if (isCompactCover) 22.dp else 26.dp)
                                )
                                Icon(
                                    Icons.Outlined.Mic,
                                    contentDescription = "Nói với Gemini",
                                    tint = Color.White.copy(alpha = 0.9f),
                                    modifier = Modifier.size(if (isCompactCover) 18.dp else 22.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "Trợ lý Gemini",
                                    fontSize = if (isCompactCover) 13.sp else 15.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color.White,
                                    maxLines = 1
                                )
                                Text(
                                    text = "Nói rảnh tay AI",
                                    fontSize = if (isCompactCover) 9.5.sp else 11.sp,
                                    color = Color.White.copy(alpha = 0.85f),
                                    maxLines = 1
                                )
                            }
                        }

                        // Nút Google Maps Lái xe
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .height(if (isCompactCover) 74.dp else 94.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(mapsBrush)
                                .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(22.dp))
                                .clickable {
                                    GeminiAssistantController.launchGoogleMapsApp(context, targetDisplayId)
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Outlined.Navigation,
                                    contentDescription = "Google Maps",
                                    tint = Color.White,
                                    modifier = Modifier.size(if (isCompactCover) 22.dp else 26.dp)
                                )
                                Icon(
                                    Icons.Outlined.DirectionsCar,
                                    contentDescription = "Dẫn đường",
                                    tint = Color.White.copy(alpha = 0.9f),
                                    modifier = Modifier.size(if (isCompactCover) 18.dp else 22.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "Google Maps",
                                    fontSize = if (isCompactCover) 13.sp else 15.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color.White,
                                    maxLines = 1
                                )
                                Text(
                                    text = "Mở bản đồ lái xe",
                                    fontSize = if (isCompactCover) 9.5.sp else 11.sp,
                                    color = Color.White.copy(alpha = 0.85f),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // 3. THANH NHẬP ĐIỂM ĐẾN / CÂU HỎI GEMINI NHANH
                item(key = "driving_search_bar") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(cardColor)
                            .border(1.dp, borderCol, RoundedCornerShape(20.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Outlined.Search, null, Modifier.size(18.dp), tint = textSub)
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (destinationInput.isEmpty()) {
                                Text(
                                    text = "Nhập điểm đến hoặc hỏi Gemini...",
                                    fontSize = if (isCompactCover) 11.sp else 13.sp,
                                    color = textSub,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = destinationInput,
                                onValueChange = { destinationInput = it },
                                singleLine = true,
                                textStyle = TextStyle(color = textMain, fontSize = if (isCompactCover) 12.sp else 14.sp),
                                cursorBrush = SolidColor(Color(0xFF38BDF8)),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFF059669))
                                .clickable {
                                    val q = destinationInput.trim()
                                    if (q.isNotEmpty()) {
                                        GeminiAssistantController.launchGoogleMapsNavigation(context, q, targetDisplayId)
                                    } else {
                                        GeminiAssistantController.launchGoogleMapsApp(context, targetDisplayId)
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 7.dp)
                        ) {
                            Text("Đi", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFF4F46E5))
                                .clickable {
                                    val q = destinationInput.trim()
                                    if (q.isNotEmpty()) {
                                        GeminiAssistantController.launchGeminiWithPrompt(context, q, targetDisplayId)
                                    } else {
                                        GeminiAssistantController.launchGeminiVoice(context, targetDisplayId)
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 7.dp)
                        ) {
                            Text("AI", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                }

                // 4. LƯỚI 6 ĐIỂM ĐẾN 1 CHẠM GOOGLE MAPS (VỀ NHÀ, CÔNG TY, TRẠM XĂNG, BÃI ĐỖ XE, CÀ PHÊ, BỆNH VIỆN)
                item(key = "driving_quick_places") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Dẫn đường nhanh Google Maps",
                                fontSize = if (isCompactCover) 11.sp else 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = textSub
                            )
                            Text(
                                text = "Đặt Nhà / Công ty",
                                fontSize = if (isCompactCover) 10.sp else 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF38BDF8),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { showPlacesDialog = true }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }

                        val cols = if (isCompactCover) 2 else 3
                        quickDestinations.chunked(cols).forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                rowItems.forEach { dest ->
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(18.dp))
                                            .background(cardColor)
                                            .border(1.dp, borderCol, RoundedCornerShape(18.dp))
                                            .clickable {
                                                if (dest.isSavedPlace && dest.query.isBlank()) {
                                                    showPlacesDialog = true
                                                    Toast.makeText(context, "Hãy nhập địa chỉ '${dest.label}' để dẫn đường 1 chạm!", Toast.LENGTH_SHORT).show()
                                                } else {
                                                    GeminiAssistantController.launchGoogleMapsNavigation(context, dest.query, targetDisplayId)
                                                }
                                            }
                                            .padding(horizontal = 10.dp, vertical = if (isCompactCover) 8.dp else 11.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(if (isCompactCover) 28.dp else 32.dp)
                                                .clip(CircleShape)
                                                .background(dest.accent.copy(alpha = 0.18f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(dest.icon, null, Modifier.size(if (isCompactCover) 16.dp else 18.dp), tint = dest.accent)
                                        }
                                        Text(
                                            text = dest.label,
                                            fontSize = if (isCompactCover) 11.5.sp else 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = textMain,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = dest.subLabel,
                                            fontSize = if (isCompactCover) 9.sp else 10.sp,
                                            color = textSub,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                repeat(cols - rowItems.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }

                // 5. GỢI Ý CÂU LỆNH GEMINI RẢNH TAY KHI LÁI XE
                item(key = "driving_gemini_chips") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Hỏi nhanh Gemini khi lái xe",
                            fontSize = if (isCompactCover) 11.sp else 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = textSub
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            geminiPrompts.forEach { prompt ->
                                Row(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(cardElevated)
                                        .border(1.dp, Color(0x446366F1), CircleShape)
                                        .clickable {
                                            GeminiAssistantController.launchGeminiWithPrompt(context, prompt, targetDisplayId)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(14.dp), tint = Color(0xFF818CF8))
                                    Text(
                                        text = prompt,
                                        fontSize = if (isCompactCover) 10.5.sp else 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = textMain,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                // 6. TRÌNH PHÁT NHẠC LÁI XE CỠ LỚN (NÚT TO DỄ BẤM KHÔNG MẤT TẬP TRUNG)
                item(key = "driving_media_card") {
                    DrivingMediaCard(
                        media = mediaSnapshot,
                        cardColor = cardColor,
                        elevatedColor = cardElevated,
                        borderColor = borderCol,
                        textMain = textMain,
                        textSub = textSub,
                        compact = isCompactCover,
                        onPrev = { PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS) },
                        onPlayPause = { PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
                        onNext = { PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_NEXT) }
                    )
                }

                // 7. THANH HÀNH ĐỘNG NHANH CUỐI TRANG (GỌI ĐIỆN / GEMINI APP / GOOGLE MAPS)
                item(key = "driving_footer_bar") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DrivingFooterPill(
                            icon = Icons.Outlined.Phone,
                            label = "Gọi điện",
                            bg = cardColor,
                            borderColor = borderCol,
                            tint = Color(0xFF22C55E),
                            textColor = textMain,
                            modifier = Modifier.weight(1f)
                        ) { GeminiAssistantController.openPhoneDialer(context, targetDisplayId) }

                        DrivingFooterPill(
                            icon = Icons.Outlined.AutoAwesome,
                            label = "Mở Gemini",
                            bg = cardColor,
                            borderColor = borderCol,
                            tint = Color(0xFF818CF8),
                            textColor = textMain,
                            modifier = Modifier.weight(1f)
                        ) { GeminiAssistantController.launchGeminiApp(context, targetDisplayId) }

                        DrivingFooterPill(
                            icon = Icons.Outlined.Map,
                            label = "Bản đồ",
                            bg = cardColor,
                            borderColor = borderCol,
                            tint = Color(0xFF38BDF8),
                            textColor = textMain,
                            modifier = Modifier.weight(1f)
                        ) { GeminiAssistantController.launchGoogleMapsApp(context, targetDisplayId) }
                    }
                }
            }
        }
    }

    if (showPlacesDialog) {
        var homeDraft by remember(settings.drivingHomeAddress) { mutableStateOf(settings.drivingHomeAddress) }
        var workDraft by remember(settings.drivingWorkAddress) { mutableStateOf(settings.drivingWorkAddress) }
        Dialog(onDismissRequest = { showPlacesDialog = false }) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = if (isNight) Color(0xFF141B2B) else Color.White,
                contentColor = textMain
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Địa chỉ Lái xe 1 chạm",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = textMain
                    )
                    val fieldColors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = textMain,
                        unfocusedTextColor = textMain,
                        focusedLabelColor = Color(0xFF38BDF8),
                        unfocusedLabelColor = textSub,
                        focusedBorderColor = Color(0xFF38BDF8),
                        unfocusedBorderColor = borderCol
                    )
                    OutlinedTextField(
                        value = homeDraft,
                        onValueChange = { homeDraft = it },
                        label = { Text("Địa chỉ Nhà") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = workDraft,
                        onValueChange = { workDraft = it },
                        label = { Text("Địa chỉ Công ty") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showPlacesDialog = false },
                            modifier = Modifier.weight(1f)
                        ) { Text("Huỷ") }
                        Button(
                            onClick = {
                                onUpdateSettings(
                                    settings.copy(
                                        drivingHomeAddress = homeDraft.trim(),
                                        drivingWorkAddress = workDraft.trim()
                                    )
                                )
                                showPlacesDialog = false
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Lưu") }
                    }
                }
            }
        }
    }
}

@Composable
private fun DrivingMediaCard(
    media: MediaPlaybackSnapshot,
    cardColor: Color,
    elevatedColor: Color,
    borderColor: Color,
    textMain: Color,
    textSub: Color,
    compact: Boolean,
    onPrev: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit
) {
    val artBitmap = remember(media.artwork) { media.artwork?.asImageBitmap() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(cardColor)
            .border(1.dp, borderColor, RoundedCornerShape(22.dp))
            .padding(if (compact) 10.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(if (compact) 42.dp else 50.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(elevatedColor),
                contentAlignment = Alignment.Center
            ) {
                if (artBitmap != null) {
                    Image(
                        bitmap = artBitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(Icons.Outlined.MusicNote, null, Modifier.size(22.dp), tint = Color(0xFF38BDF8))
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = media.title.ifBlank { "Nhạc lái xe" },
                    fontSize = if (compact) 12.5.sp else 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = textMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = media.artist.ifBlank { "Điều khiển nhạc rảnh tay" },
                    fontSize = if (compact) 10.sp else 11.5.sp,
                    color = textSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(if (compact) 44.dp else 52.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(elevatedColor)
                    .clickable(onClick = onPrev),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.SkipPrevious, "Bài trước", Modifier.size(26.dp), tint = textMain)
            }
            Box(
                modifier = Modifier
                    .weight(1.3f)
                    .height(if (compact) 44.dp else 52.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF2563EB))
                    .clickable(onClick = onPlayPause),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (media.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    "Phát / Tạm dừng",
                    Modifier.size(28.dp),
                    tint = Color.White
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(if (compact) 44.dp else 52.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(elevatedColor)
                    .clickable(onClick = onNext),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.SkipNext, "Bài tiếp", Modifier.size(26.dp), tint = textMain)
            }
        }
    }
}

@Composable
private fun DrivingFooterPill(
    icon: ImageVector,
    label: String,
    bg: Color,
    borderColor: Color,
    tint: Color,
    textColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, null, Modifier.size(17.dp), tint = tint)
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}
