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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.flipafk.hub.data.CoverTvCastManager
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.dexb.DexbEngineManager

/**
 * Bảng màu & ngôn ngữ thị giác chuẩn nguyên bản **DeskSkin.java** của DexB Cá Nhân 1.6.
 */
object DexbSkinColors {
    val BgTop = Color(0xFF101214)
    val BgBottom = Color(0xFF14171B)
    val CardTop = Color(0xFF1E232A)
    val CardBottom = Color(0xFF222830)
    val PillTop = Color(0xFF1F252C)
    val PillBottom = Color(0xFF222830)
    val Stroke = Color(0xFF424B56)
    val PrimaryBtn = Color(0xFF2F5368)
    val SecondaryBtn = Color(0xFF222830)
    val DangerBtn = Color(0xFF7F1D1D)
    val StepCircle = Color(0xFF1D3442)
    val GreenBg = Color(0xFF21372D)
    val GreenText = Color(0xFF81C995)
    val AmberBg = Color(0xFF36332A)
    val AmberText = Color(0xFFEECB83)
    val White = Color(0xFFE8EAED)
    val Muted = Color(0xFFAAB4BE)

    val PageBrush = Brush.verticalGradient(listOf(BgTop, BgBottom))
    val CardBrush = Brush.verticalGradient(listOf(CardTop, CardBottom))
    val PillBrush = Brush.verticalGradient(listOf(PillTop, PillBottom))
}

/**
 * Giao diện xuất DeX & phản chiếu Tivi **100% nguyên bản theo DexB Cá Nhân 1.6** (`DeskSkin` + `HomePanel` + `WirelessSettings`):
 * - Thay thế hoàn toàn giao diện xuất DeX / phản chiếu TV cũ trong Pixdesk (hoạt động đồng nhất trên cả màn hình chính & màn hình ngoài Z Flip 5).
 * - Tích hợp ngay quét/kết nối TV không dây (Smart View / Miracast) trong thẻ **Màn hình ngoài & Phản chiếu Tivi**.
 * - Mọi thao tác, điều khiển, định tuyến chuột/phím rời, tắt màn hình điện thoại, bàn phím ảo, tự mở DeX và ô Cài đặt nhanh
 *   vận hành hoàn toàn qua **DexbEngineManager** chuẩn Samsung One UI Desktop thật 100%!
 */
@Composable
fun DexbOneUiDesktopScreen(
    isCompactCover: Boolean = false,
    coverDisplayId: Int? = null,
    quickActions: QuickActionsController? = null,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val engine = remember(context) { DexbEngineManager.get(context) }
    val resolvedQuickActions = remember(context, quickActions) {
        quickActions ?: QuickActionsController(context.applicationContext)
    }
    val ui by engine.uiState.collectAsState()
    val tvCastState by CoverTvCastManager.state.collectAsState()

    var showWirelessPage by remember { mutableStateOf(false) }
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

    DisposableEffect(context) {
        engine.connect()
        engine.changed()
        CoverTvCastManager.startScanning(context)
        onDispose {
            CoverTvCastManager.stopScanning()
        }
    }

    // Đồng bộ lại danh sách màn hình DexB mỗi khi TV không dây vừa kết nối hoặc ngắt kết nối
    LaunchedEffect(tvCastState.connectedExternalDisplayId) {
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

    val notificationsEnabled = remember(ui, showSetupDialog, showWirelessPage) {
        runCatching {
            context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        }.getOrDefault(true)
    }

    val pageHorizontalPad = if (isCompactCover) 8.dp else 17.dp
    val cardPad = if (isCompactCover) 10.dp else 16.dp
    val itemGap = if (isCompactCover) 7.dp else 8.dp

    // Trang con "Gỡ lỗi không dây" nguyên bản WirelessSettings.java của DexB 1.6
    if (showWirelessPage) {
        DexbWirelessSettingsSubPage(
            isCompactCover = isCompactCover,
            ui = ui,
            fallbackPortText = fallbackPortText,
            portErrorText = portErrorText,
            onPortTextChange = {
                fallbackPortText = it.filter { ch -> ch.isDigit() }.take(5)
                portErrorText = null
            },
            onStartPairing = {
                if (ui.sessionOutputId > 0 && !ui.useWirelessAdb) {
                    showSwitchToWirelessConfirm = true
                } else {
                    beginWirelessPairingFlow()
                }
            },
            onReconnect = {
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
            onUseShizuku = {
                if (ui.sessionOutputId > 0) {
                    showSwitchToShizukuConfirm = true
                } else {
                    engine.connectOrRequestShizuku(context)
                }
            },
            onConnectShizuku = { engine.connectOrRequestShizuku(context) },
            onBackToDesktop = { showWirelessPage = false }
        )
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(DexbSkinColors.PageBrush)
                .then(if (isCompactCover) Modifier else Modifier.statusBarsPadding().navigationBarsPadding())
        ) {
            // Thanh quay lại gọn + Tiêu đề căn giữa chuẩn HomePanel.java của DexB 1.6
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = pageHorizontalPad, vertical = if (isCompactCover) 6.dp else 10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .size(if (isCompactCover) 32.dp else 38.dp)
                        .clip(CircleShape)
                        .background(DexbSkinColors.SecondaryBtn)
                        .border(1.dp, DexbSkinColors.Stroke, CircleShape)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Quay lại",
                        tint = DexbSkinColors.White,
                        modifier = Modifier.size(if (isCompactCover) 17.dp else 20.dp)
                    )
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 42.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "DexB",
                        fontSize = if (isCompactCover) 18.sp else 25.sp,
                        fontWeight = FontWeight.Bold,
                        color = DexbSkinColors.White,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "Chế độ máy tính trên màn hình ngoài & phản chiếu Tivi",
                        fontSize = if (isCompactCover) 10.sp else 13.sp,
                        color = DexbSkinColors.Muted,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = pageHorizontalPad),
                verticalArrangement = Arrangement.spacedBy(itemGap),
                contentPadding = PaddingValues(top = 4.dp, bottom = if (isCompactCover) 16.dp else 28.dp)
            ) {
                // 1. Hàng 2 thẻ tóm tắt song song: Trạng thái (Mở DeX / Tắt DeX) + Thiết lập (Xem) — y hệt HomePanel.summary()
                item(key = "dexb_summary_row") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val canToggle = !ui.isBusy && ui.selectedDisplayId > 0 && !ui.isBinding
                        DexbSummaryCard(
                            title = "Trạng thái",
                            lightOn = ui.isConnected || ui.isRunningOnSelected,
                            valueText = ui.stateLabel,
                            actionLabel = if (ui.isRunningOnSelected) "Tắt DeX" else "Mở DeX",
                            primaryAction = true,
                            dangerAction = ui.isRunningOnSelected,
                            actionEnabled = canToggle || !ui.isConnected,
                            actionAlpha = if (canToggle || !ui.isConnected) 1f else 0.55f,
                            compact = isCompactCover,
                            modifier = Modifier.weight(1f),
                            onAction = {
                                if (!ui.isConnected) {
                                    showSetupDialog = true
                                } else if (ui.selectedDisplayId <= 0) {
                                    Toast.makeText(
                                        context,
                                        "Chưa kết nối màn hình ngoài hoặc TV. Hãy cắm cáp HDMI hoặc bấm Phản chiếu TV bên dưới.",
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
                        )

                        DexbSummaryCard(
                            title = "Thiết lập",
                            lightOn = ui.isConnected,
                            valueText = ui.setupLabel,
                            actionLabel = "Xem",
                            primaryAction = false,
                            dangerAction = false,
                            actionEnabled = true,
                            actionAlpha = 1f,
                            compact = isCompactCover,
                            modifier = Modifier.weight(1f),
                            onAction = { showSetupDialog = true }
                        )
                    }
                }

                // 2. Thẻ Màn hình ngoài & Phản chiếu Tivi (HDMI / USB-C / Smart View / Miracast)
                item(key = "dexb_output_card") {
                    val sel = ui.selectedScreen
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(DexbSkinColors.CardBrush)
                            .border(1.dp, DexbSkinColors.Stroke, RoundedCornerShape(18.dp))
                            .clickable(enabled = ui.screens.size > 1) { showScreenPicker = true }
                            .padding(cardPad),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Màn hình ngoài",
                                fontSize = if (isCompactCover) 13.5.sp else 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = DexbSkinColors.White,
                                modifier = Modifier.weight(1f)
                            )
                            DexbStatusBadge(
                                text = if (sel != null) "Đã kết nối" else "Chưa kết nối",
                                positive = sel != null
                            )
                        }

                        Text(
                            text = when {
                                sel != null -> "${sel.name} · ${sel.resolutionLabel}" +
                                    if (sel.isWireless) " · TV không dây" else ""
                                ui.screens.isNotEmpty() -> "Chọn màn hình ngoài"
                                else -> "Chưa kết nối màn hình ngoài hoặc Tivi."
                            },
                            fontSize = if (isCompactCover) 11.5.sp else 13.sp,
                            color = DexbSkinColors.Muted
                        )

                        if (ui.screens.size > 1) {
                            Text(
                                text = "Chạm vào thẻ này để chọn màn hình đích (${ui.screens.size} màn hình đang kết nối).",
                                fontSize = 11.sp,
                                color = DexbSkinColors.GreenText
                            )
                        }

                        HorizontalDivider(color = DexbSkinColors.Stroke.copy(alpha = 0.55f))

                        // Hàng điều khiển Phản chiếu Tivi không dây (Smart View / Miracast) ngay trong thẻ Màn hình ngoài của DexB
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            DexbActionPill(
                                label = "Phản chiếu TV (Smart View)",
                                primary = sel == null,
                                compact = isCompactCover,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    CoverTvCastManager.triggerSmartViewStrictlyOnCover(
                                        context = context,
                                        quickActions = resolvedQuickActions,
                                        coverDisplayId = coverDisplayId,
                                        preferQuickTile = false
                                    )
                                }
                            )
                            DexbActionPill(
                                label = "Quét TV",
                                primary = false,
                                compact = isCompactCover,
                                onClick = {
                                    CoverTvCastManager.rescanNow(context)
                                    engine.changed()
                                }
                            )
                        }

                        // Danh sách Tivi Miracast/Smart View phát hiện trực tiếp (chạm 1 phát kết nối -> tự hiện trong DexB!)
                        if (tvCastState.routes.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                tvCastState.routes.take(4).forEach { route ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(DexbSkinColors.PillBrush)
                                            .border(
                                                1.dp,
                                                if (route.isSelected) DexbSkinColors.GreenText.copy(alpha = 0.7f) else DexbSkinColors.Stroke,
                                                RoundedCornerShape(14.dp)
                                            )
                                            .clickable {
                                                if (route.isSelected) {
                                                    CoverTvCastManager.disconnectWirelessRoute()
                                                } else {
                                                    CoverTvCastManager.connectToRoute(route.id)
                                                }
                                            }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Tv,
                                                contentDescription = null,
                                                tint = if (route.isSelected) DexbSkinColors.GreenText else DexbSkinColors.White,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = route.name,
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = DexbSkinColors.White,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = route.statusText,
                                                    fontSize = 10.5.sp,
                                                    color = if (route.isSelected) DexbSkinColors.GreenText else DexbSkinColors.Muted,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        Text(
                                            text = if (route.isSelected) "Ngắt" else "Kết nối",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (route.isSelected) DexbSkinColors.AmberText else DexbSkinColors.GreenText
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Gợi ý Gboard y nguyên DexB 1.6
                item(key = "dexb_gboard_tip") {
                    Text(
                        text = "Nên dùng Gboard để nhập chữ trên màn hình cảm ứng.",
                        fontSize = if (isCompactCover) 10.5.sp else 12.sp,
                        color = DexbSkinColors.Muted,
                        modifier = Modifier.padding(horizontal = 2.dp)
                    )
                }

                // 3. Bốn thẻ tùy chọn chuẩn DexB 1.6
                item(key = "dexb_opt_keyboard") {
                    DexbOptionCard(
                        title = "Bàn phím ảo",
                        subtitle = "Cho phép hiện bàn phím ảo khi kết nối phím, chuột. Áp dụng ngay.",
                        checked = ui.softKeyboardEnabled,
                        enabled = !keyboardBusy,
                        compact = isCompactCover,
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

                item(key = "dexb_opt_auto") {
                    DexbOptionCard(
                        title = "Tự mở DeX",
                        subtitle = "DeX tự mở khi kết nối màn hình ngoài hoặc phản chiếu Tivi.",
                        checked = ui.autoOpenDexEnabled,
                        enabled = true,
                        compact = isCompactCover,
                        onCheckedChange = { engine.setAutoOpenDex(it) }
                    )
                }

                item(key = "dexb_opt_phone_screen") {
                    DexbOptionCard(
                        title = "Tắt màn hình điện thoại khi dùng DeX",
                        subtitle = "Để bật sáng lại, bỏ chọn trong ứng dụng trên màn hình ngoài hoặc rút cáp.",
                        checked = ui.phoneScreenOffEnabled,
                        enabled = true,
                        compact = isCompactCover,
                        onCheckedChange = { engine.setPhoneScreenOff(it) }
                    )
                }

                item(key = "dexb_opt_tile") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(DexbSkinColors.CardBrush)
                            .border(1.dp, DexbSkinColors.Stroke, RoundedCornerShape(18.dp))
                            .padding(cardPad),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Cài đặt nhanh",
                                fontSize = if (isCompactCover) 13.5.sp else 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = DexbSkinColors.White
                            )
                            Text(
                                text = "Mở hoặc tắt DeX từ Cài đặt nhanh.",
                                fontSize = if (isCompactCover) 10.5.sp else 12.sp,
                                color = DexbSkinColors.Muted
                            )
                        }
                        DexbActionPill(
                            label = "Thêm",
                            primary = false,
                            compact = isCompactCover,
                            modifier = Modifier.widthIn(min = if (isCompactCover) 68.dp else 88.dp),
                            onClick = {
                                if (activity != null) {
                                    engine.requestAddQuickTile(activity)
                                } else {
                                    Toast.makeText(
                                        context,
                                        "Kéo Cài đặt nhanh xuống để thêm ô 'Desktop One UI'.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        )
                    }
                }

                // 4. Thẻ Hướng dẫn sử dụng chuẩn DexB 1.6
                item(key = "dexb_guide") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(DexbSkinColors.CardBrush)
                            .border(1.dp, DexbSkinColors.Stroke, RoundedCornerShape(18.dp))
                            .padding(cardPad),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Hướng dẫn sử dụng",
                            fontSize = if (isCompactCover) 14.sp else 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = DexbSkinColors.White
                        )
                        DexbNumberStep("1", "Ghép đôi ADB không dây trong Thiết lập (chỉ làm 1 lần).")
                        DexbNumberStep("2", "Cắm cáp HDMI hoặc kết nối Phản chiếu TV (Smart View) rồi bấm Mở DeX.")
                    }
                }

                // 5. Dòng trạng thái / lỗi chi tiết ở chân trang (y hệt HomePanel.message)
                val statusMsg = ui.statusMessage
                if (statusMsg.isNotBlank() && !statusMsg.startsWith("Đã mở") && !statusMsg.startsWith("Đã trả")) {
                    item(key = "dexb_status_msg") {
                        Text(
                            text = statusMsg,
                            fontSize = 13.sp,
                            color = DexbSkinColors.AmberText,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }

    // Hộp thoại Thiết lập (Thông báo + ADB không dây) — 100% nguyên bản HomePanel.showSetup()
    if (showSetupDialog) {
        AlertDialog(
            onDismissRequest = { showSetupDialog = false },
            containerColor = DexbSkinColors.CardTop,
            titleContentColor = DexbSkinColors.White,
            textContentColor = DexbSkinColors.Muted,
            title = { Text("Thiết lập", fontSize = 18.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DexbSetupDialogRow(
                        title = "Thông báo",
                        badgeText = if (notificationsEnabled) "Đã cấp" else "Chưa cấp",
                        positive = notificationsEnabled,
                        description = "Dùng để nhập mã ghép đôi.",
                        actionLabel = if (notificationsEnabled) "Xem" else "Cấp quyền",
                        primary = false,
                        onAction = {
                            showSetupDialog = false
                            val intent = Intent("android.settings.APP_NOTIFICATION_SETTINGS")
                                .putExtra("android.provider.extra.APP_PACKAGE", context.packageName)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(intent) }
                        }
                    )
                    DexbSetupDialogRow(
                        title = "ADB không dây",
                        badgeText = if (ui.useWirelessAdb && ui.isConnected) "Đã kết nối" else "Chưa kết nối",
                        positive = ui.useWirelessAdb && ui.isConnected,
                        description = "Bật Gỡ lỗi không dây rồi ghép đôi bằng mã.",
                        actionLabel = if (ui.useWirelessAdb && ui.isConnected) "Ghép lại" else "Ghép đôi",
                        primary = true,
                        onAction = {
                            showSetupDialog = false
                            showWirelessPage = true
                        }
                    )
                }
            },
            confirmButton = {
                DexbActionPill(
                    label = "Đóng",
                    primary = false,
                    compact = true,
                    onClick = { showSetupDialog = false }
                )
            }
        )
    }

    // Chọn màn hình ngoài khi kết nối ≥ 2 màn hình
    if (showScreenPicker && ui.screens.size > 1) {
        AlertDialog(
            onDismissRequest = { showScreenPicker = false },
            containerColor = DexbSkinColors.CardTop,
            titleContentColor = DexbSkinColors.White,
            title = { Text("Màn hình ngoài", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ui.screens.forEach { screen ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (screen.displayId == ui.selectedDisplayId) DexbSkinColors.PrimaryBtn.copy(alpha = 0.45f)
                                    else DexbSkinColors.PillTop
                                )
                                .border(1.dp, DexbSkinColors.Stroke, RoundedCornerShape(14.dp))
                                .clickable {
                                    engine.selectDisplay(screen.displayId)
                                    showScreenPicker = false
                                }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(screen.name, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, color = DexbSkinColors.White)
                                Text(
                                    "${screen.resolutionLabel} · ${screen.connectionTypeLabel}",
                                    fontSize = 11.5.sp,
                                    color = DexbSkinColors.Muted
                                )
                            }
                            if (screen.displayId == ui.selectedDisplayId) {
                                Icon(Icons.Outlined.CheckCircle, null, tint = DexbSkinColors.GreenText)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showScreenPicker = false }) {
                    Text("Đóng", color = DexbSkinColors.White)
                }
            }
        )
    }

    if (showSwitchToWirelessConfirm) {
        AlertDialog(
            onDismissRequest = { showSwitchToWirelessConfirm = false },
            containerColor = DexbSkinColors.CardTop,
            titleContentColor = DexbSkinColors.White,
            textContentColor = DexbSkinColors.Muted,
            title = { Text("Chuyển sang Gỡ lỗi không dây?") },
            text = { Text("Sau khi ghép đôi, DexB sẽ đóng phiên desktop hiện tại để chuyển kết nối. Hãy lưu các cửa sổ đang mở.") },
            confirmButton = {
                TextButton(onClick = {
                    showSwitchToWirelessConfirm = false
                    beginWirelessPairingFlow()
                }) { Text("Tiếp tục", color = DexbSkinColors.GreenText) }
            },
            dismissButton = {
                TextButton(onClick = { showSwitchToWirelessConfirm = false }) {
                    Text("Hủy", color = DexbSkinColors.Muted)
                }
            }
        )
    }

    if (showReconnectSwitchConfirm) {
        AlertDialog(
            onDismissRequest = { showReconnectSwitchConfirm = false },
            containerColor = DexbSkinColors.CardTop,
            titleContentColor = DexbSkinColors.White,
            textContentColor = DexbSkinColors.Muted,
            title = { Text("Đổi kết nối và đóng phiên desktop?") },
            text = { Text("Phiên desktop Shizuku hiện tại sẽ đóng để chuyển sang ADB không dây.") },
            confirmButton = {
                TextButton(onClick = {
                    showReconnectSwitchConfirm = false
                    engine.saveFallbackPortAndReconnect(fallbackPortText)
                }) { Text("Tiếp tục", color = DexbSkinColors.GreenText) }
            },
            dismissButton = {
                TextButton(onClick = { showReconnectSwitchConfirm = false }) {
                    Text("Hủy", color = DexbSkinColors.Muted)
                }
            }
        )
    }

    if (showSwitchToShizukuConfirm) {
        AlertDialog(
            onDismissRequest = { showSwitchToShizukuConfirm = false },
            containerColor = DexbSkinColors.CardTop,
            titleContentColor = DexbSkinColors.White,
            textContentColor = DexbSkinColors.Muted,
            title = { Text("Chuyển sang Shizuku?") },
            text = { Text("Phiên desktop hiện tại sẽ đóng.") },
            confirmButton = {
                TextButton(onClick = {
                    showSwitchToShizukuConfirm = false
                    engine.switchToShizuku()
                    engine.connectOrRequestShizuku(context)
                }) { Text("Chuyển", color = DexbSkinColors.GreenText) }
            },
            dismissButton = {
                TextButton(onClick = { showSwitchToShizukuConfirm = false }) {
                    Text("Hủy", color = DexbSkinColors.Muted)
                }
            }
        )
    }

    if (showNotifRequiredDialog) {
        AlertDialog(
            onDismissRequest = { showNotifRequiredDialog = false },
            containerColor = DexbSkinColors.CardTop,
            titleContentColor = DexbSkinColors.White,
            textContentColor = DexbSkinColors.Muted,
            title = { Text("Cần quyền Thông báo") },
            text = { Text("Bật quyền thông báo cho Pixdesk để nhập mã khi hộp thoại ghép đôi đang mở.") },
            confirmButton = {
                TextButton(onClick = {
                    showNotifRequiredDialog = false
                    val intent = Intent("android.settings.APP_NOTIFICATION_SETTINGS")
                        .putExtra("android.provider.extra.APP_PACKAGE", context.packageName)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(intent) }
                }) { Text("Cài đặt", color = DexbSkinColors.GreenText) }
            },
            dismissButton = {
                TextButton(onClick = { showNotifRequiredDialog = false }) {
                    Text("Đóng", color = DexbSkinColors.Muted)
                }
            }
        )
    }
}

/**
 * Trang "Gỡ lỗi không dây" nguyên bản từ `WirelessSettings.java` trong DexB Cá Nhân 1.6.
 */
@Composable
private fun DexbWirelessSettingsSubPage(
    isCompactCover: Boolean,
    ui: com.flipafk.hub.dexb.DexbUiState,
    fallbackPortText: String,
    portErrorText: String?,
    onPortTextChange: (String) -> Unit,
    onStartPairing: () -> Unit,
    onReconnect: () -> Unit,
    onUseShizuku: () -> Unit,
    onConnectShizuku: () -> Unit,
    onBackToDesktop: () -> Unit
) {
    val statusLine = buildString {
        append(
            when {
                ui.useWirelessAdb && ui.isConnected -> "Đã kết nối qua Gỡ lỗi không dây"
                ui.isWirelessPaired -> "Đã ghép đôi với điện thoại này"
                else -> "Chưa ghép đôi"
            }
        )
        if (ui.useWirelessAdb && ui.statusMessage.isNotBlank()) {
            append("\n")
            append(ui.statusMessage)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(DexbSkinColors.PageBrush)
            .then(if (isCompactCover) Modifier else Modifier.statusBarsPadding().navigationBarsPadding())
            .padding(horizontal = if (isCompactCover) 10.dp else 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 14.dp)
    ) {
        item {
            Text(
                text = "Gỡ lỗi không dây",
                fontSize = if (isCompactCover) 20.sp else 26.sp,
                fontWeight = FontWeight.Bold,
                color = DexbSkinColors.White
            )
        }
        item {
            Text(
                text = statusLine,
                fontSize = if (isCompactCover) 13.sp else 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (ui.isConnected) DexbSkinColors.GreenText else DexbSkinColors.AmberText
            )
        }
        item {
            Text(
                text = "Kết nối Wi-Fi và bật Tùy chọn nhà phát triển. Chọn Bắt đầu ghép đôi, mở Gỡ lỗi không dây và chọn Ghép nối thiết bị bằng mã ghép nối. Giữ hộp thoại đó mở, kéo thanh thông báo xuống và nhập mã vào thông báo Pixdesk One UI DeX.",
                fontSize = if (isCompactCover) 11.5.sp else 14.sp,
                color = DexbSkinColors.Muted,
                lineHeight = if (isCompactCover) 16.sp else 20.sp
            )
        }
        item {
            DexbActionPill(
                label = "Bắt đầu ghép đôi",
                primary = true,
                compact = isCompactCover,
                modifier = Modifier.fillMaxWidth(),
                onClick = onStartPairing
            )
        }
        item {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Cổng kết nối dự phòng",
                fontSize = if (isCompactCover) 14.sp else 17.sp,
                fontWeight = FontWeight.Bold,
                color = DexbSkinColors.White
            )
            Text(
                text = "Nếu điện thoại không tìm được cổng tự động, nhập cổng ở dòng Địa chỉ IP và cổng trên trang Gỡ lỗi không dây. Cổng trong hộp thoại mã chỉ dùng để ghép đôi.",
                fontSize = if (isCompactCover) 11.sp else 13.5.sp,
                color = DexbSkinColors.Muted,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        item {
            OutlinedTextField(
                value = fallbackPortText,
                onValueChange = onPortTextChange,
                placeholder = { Text("Tự động tìm cổng", color = DexbSkinColors.Muted) },
                singleLine = true,
                isError = portErrorText != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = DexbSkinColors.White,
                    unfocusedTextColor = DexbSkinColors.White,
                    focusedBorderColor = DexbSkinColors.PrimaryBtn,
                    unfocusedBorderColor = DexbSkinColors.Stroke,
                    focusedContainerColor = DexbSkinColors.CardTop,
                    unfocusedContainerColor = DexbSkinColors.CardTop
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
            portErrorText?.let { err ->
                Text(err, fontSize = 11.5.sp, color = Color(0xFFF87171), modifier = Modifier.padding(top = 4.dp))
            }
        }
        item {
            DexbActionPill(
                label = "Kết nối lại",
                primary = true,
                compact = isCompactCover,
                modifier = Modifier.fillMaxWidth(),
                onClick = onReconnect
            )
        }
        item {
            if (ui.useWirelessAdb) {
                DexbActionPill(
                    label = "Dùng Shizuku",
                    primary = false,
                    compact = isCompactCover,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onUseShizuku
                )
            } else {
                DexbActionPill(
                    label = "Kết nối Shizuku",
                    primary = false,
                    compact = isCompactCover,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onConnectShizuku
                )
            }
        }
        item {
            DexbActionPill(
                label = "Quay lại desktop",
                primary = false,
                compact = isCompactCover,
                modifier = Modifier.fillMaxWidth(),
                onClick = onBackToDesktop
            )
        }
    }
}

@Composable
private fun DexbSummaryCard(
    title: String,
    lightOn: Boolean,
    valueText: String,
    actionLabel: String,
    primaryAction: Boolean,
    dangerAction: Boolean,
    actionEnabled: Boolean,
    actionAlpha: Float,
    compact: Boolean,
    modifier: Modifier = Modifier,
    onAction: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(DexbSkinColors.CardBrush)
            .border(1.dp, DexbSkinColors.Stroke, RoundedCornerShape(18.dp))
            .padding(if (compact) 9.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 7.dp else 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                fontSize = if (compact) 11.5.sp else 13.sp,
                fontWeight = FontWeight.Bold,
                color = DexbSkinColors.White
            )
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (lightOn) DexbSkinColors.GreenText else DexbSkinColors.Muted)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(15.dp))
                .background(DexbSkinColors.PillBrush)
                .border(1.dp, DexbSkinColors.Stroke, RoundedCornerShape(15.dp))
                .padding(start = 7.dp, top = 3.dp, end = 4.dp, bottom = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = valueText,
                fontSize = if (compact) 10.5.sp else 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = DexbSkinColors.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            val btnColor = when {
                dangerAction -> DexbSkinColors.DangerBtn
                primaryAction -> DexbSkinColors.PrimaryBtn
                else -> DexbSkinColors.SecondaryBtn
            }
            Box(
                modifier = Modifier
                    .alpha(actionAlpha)
                    .clip(RoundedCornerShape(22.dp))
                    .background(btnColor)
                    .border(1.dp, DexbSkinColors.Stroke, RoundedCornerShape(22.dp))
                    .clickable(enabled = actionEnabled, onClick = onAction)
                    .padding(horizontal = if (compact) 8.dp else 10.dp, vertical = if (compact) 6.dp else 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = actionLabel,
                    fontSize = if (compact) 10.5.sp else 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = DexbSkinColors.White,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun DexbStatusBadge(text: String, positive: Boolean) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (positive) DexbSkinColors.GreenBg else DexbSkinColors.AmberBg)
            .border(1.dp, DexbSkinColors.Stroke, RoundedCornerShape(20.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = if (positive) DexbSkinColors.GreenText else DexbSkinColors.AmberText
        )
    }
}

@Composable
private fun DexbActionPill(
    label: String,
    primary: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = if (compact) 34.dp else 38.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(if (primary) DexbSkinColors.PrimaryBtn else DexbSkinColors.SecondaryBtn)
            .border(1.dp, DexbSkinColors.Stroke, RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 10.dp else 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = if (compact) 11.sp else 12.5.sp,
            fontWeight = FontWeight.Bold,
            color = DexbSkinColors.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DexbOptionCard(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    compact: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(DexbSkinColors.CardBrush)
            .border(1.dp, DexbSkinColors.Stroke, RoundedCornerShape(18.dp))
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(if (compact) 10.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = title,
                fontSize = if (compact) 13.sp else 15.sp,
                fontWeight = FontWeight.Bold,
                color = DexbSkinColors.White
            )
            Text(
                text = subtitle,
                fontSize = if (compact) 10.5.sp else 12.sp,
                color = DexbSkinColors.Muted,
                lineHeight = if (compact) 14.sp else 16.sp
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = DexbSkinColors.White,
                checkedTrackColor = DexbSkinColors.PrimaryBtn,
                uncheckedThumbColor = DexbSkinColors.Muted,
                uncheckedTrackColor = DexbSkinColors.PillTop
            )
        )
    }
}

@Composable
private fun DexbSetupDialogRow(
    title: String,
    badgeText: String,
    positive: Boolean,
    description: String,
    actionLabel: String,
    primary: Boolean,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(DexbSkinColors.PillBrush)
            .border(1.dp, DexbSkinColors.Stroke, RoundedCornerShape(16.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = DexbSkinColors.White)
            DexbStatusBadge(text = badgeText, positive = positive)
            Text(description, fontSize = 11.5.sp, color = DexbSkinColors.Muted)
        }
        DexbActionPill(
            label = actionLabel,
            primary = primary,
            compact = true,
            modifier = Modifier.widthIn(min = 80.dp),
            onClick = onAction
        )
    }
}

@Composable
private fun DexbNumberStep(number: String, text: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(DexbSkinColors.StepCircle)
                .border(1.dp, DexbSkinColors.Stroke, RoundedCornerShape(15.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(number, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = DexbSkinColors.White)
        }
        Text(text, fontSize = 13.sp, color = DexbSkinColors.Muted, modifier = Modifier.weight(1f))
    }
}
