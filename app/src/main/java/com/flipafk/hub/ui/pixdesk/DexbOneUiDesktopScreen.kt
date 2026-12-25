package com.flipafk.hub.ui.pixdesk

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.flipafk.hub.dexb.DexbEngineManager

/**
 * Màn hình điều khiển **Desktop One UI (DexB 1.6 Engine)** tích hợp toàn diện trong Pixdesk:
 * Giữ nguyên 100% chức năng & quy trình vận hành của DexB Cá Nhân 1.6:
 * - Thẻ Trạng thái (`Đang chạy / Sẵn sàng / Chờ thiết lập` + nút `Mở DeX / Tắt DeX`)
 * - Thẻ Thiết lập (`ADB không dây / Shizuku`, ghép đôi 1 chạm từ thanh thông báo, cổng dự phòng)
 * - Thẻ Màn hình ngoài (hiển thị độ phân giải & tần số quét, chọn màn hình khi có nhiều màn ngoài)
 * - Công tắc: `Bàn phím ảo`, `Tự mở DeX`, `Tắt màn hình điện thoại khi dùng DeX`
 * - Nút `Thêm` ô `Desktop One UI` vào Cài đặt nhanh (`StatusBarManager.requestAddTileService`)
 * - Nút dự phòng mở DeX Overlay Pixdesk (cho trường hợp chưa ghép ADB)
 */
@Composable
fun DexbOneUiDesktopScreen(
    isDark: Boolean,
    onFallbackOverlayDex: (() -> Unit)? = null,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val engine = remember(context) { DexbEngineManager.get(context) }
    val ui by engine.uiState.collectAsState()

    var showSetupDialog by remember { mutableStateOf(false) }
    var showScreenPicker by remember { mutableStateOf(false) }
    var showSwitchToWirelessConfirm by remember { mutableStateOf(false) }
    var showSwitchToShizukuConfirm by remember { mutableStateOf(false) }
    var showReconnectSwitchConfirm by remember { mutableStateOf(false) }
    var showNotifRequiredDialog by remember { mutableStateOf(false) }
    var keyboardBusy by remember { mutableStateOf(false) }

    var fallbackPortText by remember(ui.savedConnectionPort) {
        mutableStateOf(if (ui.savedConnectionPort > 0) ui.savedConnectionPort.toString() else "")
    }
    var portErrorText by remember { mutableStateOf<String?>(null) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            engine.startPairingServiceAndOpenWirelessSettings(context)
        } else {
            showNotifRequiredDialog = true
        }
    }

    LaunchedEffect(Unit) {
        engine.connect()
        engine.changed()
    }

    fun beginWirelessPairingFlow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        engine.startPairingServiceAndOpenWirelessSettings(context)
    }

    val bgBrush = if (isDark) {
        Brush.verticalGradient(listOf(Color(0xFF0E131A), Color(0xFF131B26)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFEAF2FF), Color(0xFFF6F9FF)))
    }
    val cardBg = if (isDark) Color(0xFF19222E) else Color.White
    val cardBorder = if (isDark) Color(0xFF283546) else Color(0xFFDCE7F8)
    val innerPillBg = if (isDark) Color(0xFF202A37) else Color(0xFFF1F5FB)
    val textMain = if (isDark) Color(0xFFE8EAED) else Color(0xFF0F172A)
    val textSub = if (isDark) Color(0xFFAAB4BE) else Color(0xFF475569)
    val okGreen = Color(0xFF16A34A)
    val primaryBlue = Color(0xFF2563EB)

    val notificationsEnabled = remember(ui, showSetupDialog) {
        runCatching {
            context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        }.getOrDefault(true)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bgBrush)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Thanh tiêu đề trên cùng
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(cardBg)
                    .border(1.dp, cardBorder, CircleShape)
            ) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Quay lại", tint = textMain)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Desktop One UI · DexB Engine",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = textMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Chế độ máy tính Samsung One UI thật trên màn hình ngoài",
                    fontSize = 11.5.sp,
                    color = textSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (ui.isConnected) Color(0x1F16A34A) else Color(0x1FF59E0B))
                    .border(1.dp, if (ui.isConnected) Color(0x5516A34A) else Color(0x55F59E0B), RoundedCornerShape(14.dp))
                    .clickable { engine.connect() }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = ui.backendLabel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (ui.isConnected) okGreen else Color(0xFFD97706)
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 2.dp, bottom = 24.dp)
        ) {
            // 1. Hai thẻ tóm tắt song song: Trạng thái (Mở/Tắt DeX) & Thiết lập (Xem)
            item(key = "dexb_summary_row") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Thẻ Trạng thái
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(20.dp))
                            .background(cardBg)
                            .border(1.dp, cardBorder, RoundedCornerShape(20.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Trạng thái", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = textMain)
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(if (ui.isConnected || ui.isRunningOnSelected) okGreen else textSub.copy(alpha = 0.45f))
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(innerPillBg)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = ui.stateLabel,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = textMain,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            val canToggle = !ui.isBusy && ui.selectedDisplayId > 0 && !ui.isBinding
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(
                                        when {
                                            ui.isRunningOnSelected -> Color(0xFFDC2626)
                                            canToggle -> primaryBlue
                                            else -> primaryBlue.copy(alpha = 0.4f)
                                        }
                                    )
                                    .clickable(enabled = !ui.isBusy && !ui.isBinding) {
                                        if (!ui.isConnected) {
                                            showSetupDialog = true
                                        } else if (ui.selectedDisplayId <= 0) {
                                            Toast.makeText(
                                                context,
                                                "Hãy cắm cáp USB-C/HDMI hoặc bật Smart View kết nối màn hình ngoài trước.",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        } else {
                                            engine.toggleDesktop(ui.selectedDisplayId) { msg ->
                                                if (msg.isNotBlank()) {
                                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = if (ui.isRunningOnSelected) "Tắt DeX" else "Mở DeX",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }
                    }

                    // Thẻ Thiết lập
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(20.dp))
                            .background(cardBg)
                            .border(1.dp, cardBorder, RoundedCornerShape(20.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Thiết lập", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = textMain)
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(if (ui.isConnected) okGreen else textSub.copy(alpha = 0.45f))
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(innerPillBg)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = ui.setupLabel,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = textMain,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(if (isDark) Color(0xFF2D3A4B) else Color(0xFFE2E8F0))
                                    .clickable { showSetupDialog = true }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "Xem",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = textMain
                                )
                            }
                        }
                    }
                }
            }

            // Thông báo trạng thái / lỗi chi tiết từ DexB engine (nếu có)
            val statusMsg = ui.statusMessage
            if (statusMsg.isNotBlank() && !statusMsg.startsWith("Đã mở") && !statusMsg.startsWith("Đã trả")) {
                item(key = "dexb_status_banner") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0x22F59E0B))
                            .border(1.dp, Color(0x55F59E0B), RoundedCornerShape(16.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Outlined.Info, null, Modifier.size(18.dp), tint = Color(0xFFD97706))
                        Text(statusMsg, fontSize = 12.sp, color = textMain, modifier = Modifier.weight(1f))
                    }
                }
            }

            // 2. Thẻ Màn hình ngoài (hiển thị W × H · Hz, bấm để chọn nếu có ≥ 2 màn hình)
            item(key = "dexb_external_screen") {
                val sel = ui.selectedScreen
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(cardBg)
                        .border(1.dp, cardBorder, RoundedCornerShape(20.dp))
                        .clickable(enabled = ui.screens.size > 1) { showScreenPicker = true }
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.DesktopWindows, null, Modifier.size(20.dp), tint = primaryBlue)
                            Text("Màn hình ngoài", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = textMain)
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (sel != null) Color(0x1F16A34A) else Color(0x1F64748B))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (sel != null) "Đã kết nối" else "Chưa kết nối",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (sel != null) okGreen else textSub
                            )
                        }
                    }
                    Text(
                        text = when {
                            sel != null -> "${sel.name}  •  ${sel.resolutionLabel}" +
                                if (ui.screens.size > 1) "  (chạm để đổi)" else ""
                            ui.screens.isNotEmpty() -> "Chọn màn hình ngoài"
                            else -> "Chưa kết nối màn hình ngoài. Cắm cáp USB-C sang HDMI hoặc bật Smart View."
                        },
                        fontSize = 12.5.sp,
                        color = textSub
                    )
                }
            }

            item(key = "dexb_gboard_tip") {
                Text(
                    text = "Mẹo: Nên dùng Gboard để nhập chữ trên màn hình cảm ứng ngoài.",
                    fontSize = 11.5.sp,
                    color = textSub,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }

            // 3. Các công tắc chuẩn DexB Cá Nhân 1.6
            item(key = "dexb_option_soft_keyboard") {
                DexbOptionSwitchCard(
                    title = "Bàn phím ảo",
                    subtitle = "Cho phép hiện bàn phím ảo khi kết nối phím, chuột. Áp dụng ngay.",
                    checked = ui.softKeyboardEnabled,
                    enabled = !keyboardBusy,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = { checked ->
                        keyboardBusy = true
                        engine.setSoftKeyboard(checked) { err ->
                            keyboardBusy = false
                            if (err.isNotBlank()) {
                                Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                )
            }

            item(key = "dexb_option_auto_open") {
                DexbOptionSwitchCard(
                    title = "Tự mở DeX",
                    subtitle = "Desktop One UI tự động mở ngay khi cắm cáp HDMI hoặc kết nối màn hình ngoài.",
                    checked = ui.autoOpenDexEnabled,
                    enabled = true,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = { engine.setAutoOpenDex(it) }
                )
            }

            item(key = "dexb_option_phone_screen") {
                DexbOptionSwitchCard(
                    title = "Tắt màn hình điện thoại khi dùng DeX",
                    subtitle = "Tắt tấm nền Z Flip 5 giúp tiết kiệm pin & giảm nóng. Để bật lại, bỏ chọn hoặc rút cáp.",
                    checked = ui.phoneScreenOffEnabled,
                    enabled = true,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = { engine.setPhoneScreenOff(it) }
                )
            }

            item(key = "dexb_option_qs_tile") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(cardBg)
                        .border(1.dp, cardBorder, RoundedCornerShape(20.dp))
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Cài đặt nhanh (Quick Settings)", fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = textMain)
                        Text("Thêm ô 'Desktop One UI' để bật/tắt DeX 1 chạm từ thanh thông báo.", fontSize = 11.5.sp, color = textSub)
                    }
                    Button(
                        onClick = {
                            if (activity != null) {
                                engine.requestAddQuickTile(activity)
                            } else {
                                Toast.makeText(context, "Hãy mở từ màn hình chính để thêm ô Cài đặt nhanh.", Toast.LENGTH_SHORT).show()
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text("Thêm", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // 4. Thiết lập ADB không dây & Shizuku (trực tiếp ngay trong màn hình này!)
            item(key = "dexb_wireless_setup_card") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(cardBg)
                        .border(1.dp, cardBorder, RoundedCornerShape(22.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Gỡ lỗi không dây & Shizuku", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = textMain)
                        Text(
                            text = when {
                                ui.useWirelessAdb && ui.isConnected -> "Đã kết nối ADB"
                                ui.useWirelessAdb && ui.isWirelessPaired -> "Đã ghép đôi"
                                !ui.useWirelessAdb && ui.isConnected -> "Đã kết nối Shizuku"
                                else -> "Chưa ghép đôi"
                            },
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (ui.isConnected) okGreen else Color(0xFFD97706)
                        )
                    }

                    Text(
                        text = "Kết nối Wi-Fi và bật Tùy chọn nhà phát triển. Bấm 'Bắt đầu ghép đôi', mở Gỡ lỗi không dây → chọn 'Ghép nối thiết bị bằng mã ghép nối'. Giữ hộp thoại đó mở, kéo thanh thông báo xuống và nhập mã 6 số vào thông báo Pixdesk One UI DeX.",
                        fontSize = 11.5.sp,
                        color = textSub,
                        lineHeight = 16.sp
                    )

                    Button(
                        onClick = {
                            if (ui.sessionOutputId > 0 && !ui.useWirelessAdb) {
                                showSwitchToWirelessConfirm = true
                            } else {
                                beginWirelessPairingFlow()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = primaryBlue)
                    ) {
                        Icon(Icons.Outlined.WifiTethering, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Bắt đầu ghép đôi ADB không dây", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }

                    // Cổng kết nối dự phòng + Kết nối lại
                    Text("Cổng kết nối dự phòng", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = textMain)
                    Text(
                        text = "Nếu điện thoại không tự tìm thấy cổng, nhập cổng ở dòng 'Địa chỉ IP và cổng' trên trang Gỡ lỗi không dây (bỏ trống để tự tìm).",
                        fontSize = 11.sp,
                        color = textSub
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = fallbackPortText,
                            onValueChange = {
                                fallbackPortText = it.filter { ch -> ch.isDigit() }.take(5)
                                portErrorText = null
                            },
                            placeholder = { Text("Tự động tìm cổng", fontSize = 12.sp) },
                            singleLine = true,
                            isError = portErrorText != null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp)
                        )
                        Button(
                            onClick = {
                                if (!ui.useWirelessAdb && ui.sessionOutputId > 0 && ui.isWirelessPaired) {
                                    showReconnectSwitchConfirm = true
                                } else {
                                    val err = engine.saveFallbackPortAndReconnect(fallbackPortText)
                                    portErrorText = err
                                    if (err != null) {
                                        Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("Kết nối lại", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    portErrorText?.let { err ->
                        Text(err, fontSize = 11.sp, color = Color(0xFFDC2626))
                    }

                    HorizontalDivider(color = cardBorder)

                    // Chế độ Shizuku dự phòng (y hệt DexB Cá Nhân 1.6)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (ui.useWirelessAdb) {
                            OutlinedButton(
                                onClick = {
                                    if (ui.sessionOutputId > 0) {
                                        showSwitchToShizukuConfirm = true
                                    } else {
                                        engine.connectOrRequestShizuku(context)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("Dùng Shizuku", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        } else {
                            Button(
                                onClick = { engine.connectOrRequestShizuku(context) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("Kết nối Shizuku", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (onFallbackOverlayDex != null) {
                            OutlinedButton(
                                onClick = onFallbackOverlayDex,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("DeX Overlay", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            // 5. Hướng dẫn sử dụng 2 bước chuẩn DexB Cá Nhân 1.6
            item(key = "dexb_guide_card") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(cardBg)
                        .border(1.dp, cardBorder, RoundedCornerShape(20.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Hướng dẫn sử dụng", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = textMain)
                    DexbGuideStepRow("1", "Ghép đôi ADB không dây ở mục Thiết lập phía trên (chỉ cần làm 1 lần).", textSub)
                    DexbGuideStepRow("2", "Cắm cáp USB-C sang HDMI hoặc kết nối Smart View rồi bấm 'Mở DeX'.", textSub)
                    DexbGuideStepRow("3", "Mọi ứng dụng CH Play, chuột USB/Bluetooth & bàn phím chạy trực tiếp chuẩn Samsung One UI Desktop!", textSub)
                }
            }
        }
    }

    // Hộp thoại Thiết lập nhanh (Thông báo + ADB không dây) — y hệt HomePanel.showSetup()
    if (showSetupDialog) {
        AlertDialog(
            onDismissRequest = { showSetupDialog = false },
            title = { Text("Thiết lập Desktop One UI", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Thông báo", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                            Text(
                                if (notificationsEnabled) "Đã cấp · Dùng để nhập mã ghép đôi" else "Chưa cấp · Cần bật để nhập mã",
                                fontSize = 11.5.sp,
                                color = if (notificationsEnabled) okGreen else Color(0xFFD97706)
                            )
                        }
                        TextButton(onClick = {
                            showSetupDialog = false
                            val intent = Intent("android.settings.APP_NOTIFICATION_SETTINGS")
                                .putExtra("android.provider.extra.APP_PACKAGE", context.packageName)
                            runCatching { context.startActivity(intent) }
                        }) {
                            Text(if (notificationsEnabled) "Xem" else "Cấp quyền")
                        }
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("ADB không dây", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                            Text(
                                if (ui.useWirelessAdb && ui.isConnected) "Đã kết nối sẵn sàng"
                                else "Bật Gỡ lỗi không dây rồi ghép đôi bằng mã 6 số.",
                                fontSize = 11.5.sp,
                                color = if (ui.useWirelessAdb && ui.isConnected) okGreen else Color(0xFFD97706)
                            )
                        }
                        Button(onClick = {
                            showSetupDialog = false
                            beginWirelessPairingFlow()
                        }) {
                            Text(if (ui.isConnected) "Ghép lại" else "Ghép đôi")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSetupDialog = false }) { Text("Đóng") }
            }
        )
    }

    // Bộ chọn màn hình ngoài khi có nhiều màn hình kết nối cùng lúc
    if (showScreenPicker && ui.screens.size > 1) {
        AlertDialog(
            onDismissRequest = { showScreenPicker = false },
            title = { Text("Chọn màn hình ngoài") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ui.screens.forEach { screen ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (screen.displayId == ui.selectedDisplayId) Color(0x222563EB) else Color.Transparent)
                                .clickable {
                                    engine.selectDisplay(screen.displayId)
                                    showScreenPicker = false
                                }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(screen.name, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                                Text(screen.resolutionLabel, fontSize = 11.5.sp, color = textSub)
                            }
                            if (screen.displayId == ui.selectedDisplayId) {
                                Icon(Icons.Outlined.CheckCircle, null, tint = primaryBlue)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showScreenPicker = false }) { Text("Đóng") }
            }
        )
    }

    if (showSwitchToWirelessConfirm) {
        AlertDialog(
            onDismissRequest = { showSwitchToWirelessConfirm = false },
            title = { Text("Chuyển sang Gỡ lỗi không dây?") },
            text = { Text("Sau khi ghép đôi, Pixdesk sẽ đóng phiên desktop hiện tại để chuyển kết nối. Hãy lưu các cửa sổ đang mở.") },
            confirmButton = {
                TextButton(onClick = {
                    showSwitchToWirelessConfirm = false
                    beginWirelessPairingFlow()
                }) { Text("Tiếp tục") }
            },
            dismissButton = {
                TextButton(onClick = { showSwitchToWirelessConfirm = false }) { Text("Hủy") }
            }
        )
    }

    if (showReconnectSwitchConfirm) {
        AlertDialog(
            onDismissRequest = { showReconnectSwitchConfirm = false },
            title = { Text("Đổi kết nối và đóng phiên desktop?") },
            text = { Text("Chuyển sang ADB không dây sẽ đóng phiên Shizuku hiện tại.") },
            confirmButton = {
                TextButton(onClick = {
                    showReconnectSwitchConfirm = false
                    engine.saveFallbackPortAndReconnect(fallbackPortText)
                }) { Text("Tiếp tục") }
            },
            dismissButton = {
                TextButton(onClick = { showReconnectSwitchConfirm = false }) { Text("Hủy") }
            }
        )
    }

    if (showSwitchToShizukuConfirm) {
        AlertDialog(
            onDismissRequest = { showSwitchToShizukuConfirm = false },
            title = { Text("Chuyển sang Shizuku?") },
            text = { Text("Phiên desktop hiện tại sẽ đóng.") },
            confirmButton = {
                TextButton(onClick = {
                    showSwitchToShizukuConfirm = false
                    engine.switchToShizuku()
                    engine.connectOrRequestShizuku(context)
                }) { Text("Chuyển") }
            },
            dismissButton = {
                TextButton(onClick = { showSwitchToShizukuConfirm = false }) { Text("Hủy") }
            }
        )
    }

    if (showNotifRequiredDialog) {
        AlertDialog(
            onDismissRequest = { showNotifRequiredDialog = false },
            title = { Text("Cần quyền Thông báo") },
            text = { Text("Bật quyền thông báo cho Pixdesk để nhập mã ghép đôi 6 số khi hộp thoại Gỡ lỗi không dây đang mở.") },
            confirmButton = {
                TextButton(onClick = {
                    showNotifRequiredDialog = false
                    val intent = Intent("android.settings.APP_NOTIFICATION_SETTINGS")
                        .putExtra("android.provider.extra.APP_PACKAGE", context.packageName)
                    runCatching { context.startActivity(intent) }
                }) { Text("Cài đặt") }
            },
            dismissButton = {
                TextButton(onClick = { showNotifRequiredDialog = false }) { Text("Đóng") }
            }
        )
    }
}

@Composable
private fun DexbOptionSwitchCard(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    cardBg: Color,
    cardBorder: Color,
    textMain: Color,
    textSub: Color,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(cardBg)
            .border(1.dp, cardBorder, RoundedCornerShape(20.dp))
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = textMain)
            Text(subtitle, fontSize = 11.5.sp, color = textSub, lineHeight = 15.5.sp)
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun DexbGuideStepRow(num: String, text: String, textColor: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(Color(0xFF1D3442)),
            contentAlignment = Alignment.Center
        ) {
            Text(num, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
        }
        Text(text, fontSize = 12.5.sp, color = textColor, modifier = Modifier.weight(1f))
    }
}
