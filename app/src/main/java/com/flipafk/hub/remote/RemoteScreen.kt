package com.flipafk.hub.remote

import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.dexb.dexSafeInsets
import com.flipafk.hub.ui.pixdesk.AppllamaPalette
import com.flipafk.hub.ui.pixdesk.AppllamaTheme
import com.flipafk.hub.ui.pixdesk.LocalPixPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun RemoteScreen(hub: RemoteHub, onSelected: (String) -> Unit, onClose: () -> Unit) {
    val devices by hub.devices.collectAsState()
    var chosen by rememberSaveable { mutableStateOf("") }
    var adding by rememberSaveable { mutableStateOf(false) }
    val device = devices.firstOrNull { it.id == chosen } ?: devices.firstOrNull()

    LaunchedEffect(device?.id, device?.kind) {
        onSelected(device?.takeIf { it.kind.overWifi }?.id.orEmpty())
        hub.disconnect()
        if (device?.kind?.overWifi == true) hub.connect(device.id)
    }
    BackHandler(enabled = adding && device != null) { adding = false }

    Column(Modifier.fillMaxSize().background(Pad.ink).windowInsetsPadding(dexSafeInsets()).padding(horizontal = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (adding && device != null) adding = false else onClose() }) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Quay lại", tint = Pad.labelPrimary)
            }
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                devices.forEach { item ->
                    Pill(item.name, selected = item.id == device?.id && !adding) {
                        chosen = item.id
                        adding = false
                    }
                }
            }
            IconButton(onClick = { adding = true }) { Icon(Icons.Outlined.Add, "Thêm thiết bị", tint = Pad.labelPrimary) }
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (adding || device == null) {
                    AddDevice(hub) { added ->
                        chosen = added.id
                        adding = false
                    }
                } else key(device.id) {
                    when (device.kind) {
                        RemoteKind.IR_TV -> LearnedPad(hub, device, IR_TV_BUTTONS)
                        RemoteKind.AIR_CONDITIONER ->
                            AcBrand.fromId(device.acBrand)?.let { AirConditionerPad(hub, device, it) }
                                ?: LearnedPad(hub, device, AC_BUTTONS)
                        else -> TvPad(hub, device)
                    }
                    DeviceFooter(hub, device)
                }
            }
        }
    }
}

// ---- TV qua Wi-Fi ----

@Composable
private fun TvPad(hub: RemoteHub, device: RemoteDevice) {
    val link by hub.link.collectAsState()
    var showDigits by rememberSaveable { mutableStateOf(false) }
    val press: (TvKey) -> Unit = { key -> hub.command(device.id) { it.key(key) } }

    LinkNotice(hub, device, link)

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PadKey("Bật hoặc tắt TV", Modifier.weight(1f), icon = Icons.Outlined.PowerSettingsNew, tint = Pad.critical) { hub.power(device.id) }
        PadKey(TvKey.SOURCE.label, Modifier.weight(1f)) { press(TvKey.SOURCE) }
        PadKey(TvKey.MUTE.label, Modifier.weight(1f)) { press(TvKey.MUTE) }
        PadKey("123", Modifier.weight(1f)) { showDigits = !showDigits }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Rocker("Âm lượng", TvKey.VOLUME_UP, TvKey.VOLUME_DOWN, press)
        if (showDigits) Digits(press) else Arrows(press)
        Rocker("Kênh", TvKey.CHANNEL_UP, TvKey.CHANNEL_DOWN, press)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(TvKey.BACK, TvKey.HOME, TvKey.MENU, TvKey.PLAY_PAUSE).forEach { key ->
            PadKey(key.label, Modifier.weight(1f)) { press(key) }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TvApp.entries.forEach { app ->
            PadKey(app.label, Modifier.weight(1f)) { hub.command(device.id) { it.open(app) } }
        }
    }
    TextSender("Gõ chữ vào ô tìm kiếm trên TV") { text -> hub.command(device.id) { it.text(text) } }
}

@Composable
private fun LinkNotice(hub: RemoteHub, device: RemoteDevice, link: LinkState) {
    when (link) {
        LinkState.Ready -> Unit
        LinkState.Connecting -> Notice("Đang kết nối với ${device.name}…")
        LinkState.WaitingForTv -> Notice("Nhìn lên TV và chọn Cho phép.")
        LinkState.Idle -> Notice("Đã ngắt kết nối.", "Kết nối lại") { hub.connect(device.id) }
        is LinkState.Failed -> Notice(link.message, "Kết nối lại") { hub.connect(device.id) }
        is LinkState.NeedsCode -> {
            Notice(link.error.ifEmpty { "Nhập mã 6 ký tự đang hiện trên TV." })
            TextSender("Mã trên TV", action = "Ghép đôi", code = true) { code -> hub.command(device.id) { it.code(code) } }
        }
    }
}

@Composable
private fun Arrows(press: (TvKey) -> Unit) {
    Box(Modifier.size(PAD).clip(CircleShape).background(Pad.lensCard)) {
        ArrowKey(TvKey.UP, Icons.Outlined.KeyboardArrowUp, Alignment.TopCenter, press)
        ArrowKey(TvKey.DOWN, Icons.Outlined.KeyboardArrowDown, Alignment.BottomCenter, press)
        ArrowKey(TvKey.LEFT, Icons.AutoMirrored.Outlined.KeyboardArrowLeft, Alignment.CenterStart, press)
        ArrowKey(TvKey.RIGHT, Icons.AutoMirrored.Outlined.KeyboardArrowRight, Alignment.CenterEnd, press)
        Box(
            Modifier.align(Alignment.Center).size(64.dp).clip(CircleShape).background(Pad.accent)
                .tap(TvKey.OK.label, repeat = false) { press(TvKey.OK) },
            contentAlignment = Alignment.Center
        ) { Text("OK", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Pad.accentInk) }
    }
}

@Composable
private fun BoxScope.ArrowKey(key: TvKey, icon: ImageVector, at: Alignment, press: (TvKey) -> Unit) {
    Box(
        Modifier.align(at).size(56.dp).clip(CircleShape).tap(key.label, repeat = true) { press(key) },
        contentAlignment = Alignment.Center
    ) { Icon(icon, null, Modifier.size(28.dp), tint = Pad.labelPrimary) }
}

@Composable
private fun Digits(press: (TvKey) -> Unit) {
    Column(Modifier.size(PAD), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        TvKey.digits.chunked(3).forEach { row ->
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)) {
                row.forEach { key ->
                    Box(
                        Modifier.width(56.dp).fillMaxHeight().clip(RoundedCornerShape(12.dp)).background(Pad.lensCard)
                            .tap(key.label, repeat = false) { press(key) },
                        contentAlignment = Alignment.Center
                    ) { Text(key.label, fontSize = 18.sp, color = Pad.labelPrimary) }
                }
            }
        }
    }
}

/** Nút hai đầu: trên là tăng, dưới là giảm. Giữ để chạy liên tục. */
@Composable
private fun Rocker(label: String, up: TvKey, down: TvKey, press: (TvKey) -> Unit) {
    Column(
        Modifier.width(62.dp).height(PAD).clip(RoundedCornerShape(24.dp)).background(Pad.lensCard),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.weight(1f).fillMaxWidth().tap(up.label, repeat = true) { press(up) }, contentAlignment = Alignment.Center) {
            Text("+", fontSize = 26.sp, color = Pad.labelPrimary)
        }
        Text(label, fontSize = 11.sp, color = Pad.labelTertiary, maxLines = 1)
        Box(Modifier.weight(1f).fillMaxWidth().tap(down.label, repeat = true) { press(down) }, contentAlignment = Alignment.Center) {
            Text("−", fontSize = 26.sp, color = Pad.labelPrimary)
        }
    }
}

// ---- Máy lạnh và điều khiển học lệnh ----

@Composable
private fun AirConditionerPad(hub: RemoteHub, device: RemoteDevice, brand: AcBrand) {
    val run = rememberIrRunner()
    val state = device.ac
    fun set(next: AcState) {
        hub.update(device.id) { it.copy(ac = next) }
        run.latest { hub.sendPulses(brand.encode(next)) }
    }

    IrHubNotice(hub)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Pad.lensCard).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
    ) {
        RoundKey("−", "Giảm nhiệt độ") { set(state.copy(on = true, temperature = (state.temperature - 1).coerceAtLeast(AcState.MIN_TEMP))) }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${state.temperature}°", fontSize = 46.sp, fontWeight = FontWeight.SemiBold, color = if (state.on) Pad.labelPrimary else Pad.labelTertiary)
            Text(if (state.on) state.mode.label else "Đang tắt", fontSize = 13.sp, color = Pad.labelTertiary)
        }
        RoundKey("+", "Tăng nhiệt độ") { set(state.copy(on = true, temperature = (state.temperature + 1).coerceAtMost(AcState.MAX_TEMP))) }
    }
    PadKey(if (state.on) "Tắt máy lạnh" else "Bật máy lạnh", Modifier.fillMaxWidth(), tint = if (state.on) Pad.critical else Pad.labelPrimary) {
        set(state.copy(on = !state.on))
    }
    RemoteTitle("Chế độ")
    RemoteChoices(AcMode.entries.map { it to it.label }, state.mode) { set(state.copy(on = true, mode = it)) }
    RemoteTitle("Quạt")
    RemoteChoices(AcFan.entries.map { it to it.label }, state.fan) { set(state.copy(on = true, fan = it)) }
    Column {
        RemoteRow("Máy lạnh không phản hồi", "Học từ điều khiển gốc") {
            hub.update(device.id) { it.copy(acBrand = "") }
        }
    }
}

@Composable
private fun LearnedPad(hub: RemoteHub, device: RemoteDevice, buttons: List<Pair<String, String>>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val run = rememberIrRunner()
    val irHub by hub.irHub.collectAsState()
    var relearn by remember { mutableStateOf(false) }
    var learning by remember { mutableStateOf<String?>(null) }

    IrHubNotice(hub, learning = true)
    val waiting = learning
    Notice(
        when {
            waiting != null -> "Chĩa điều khiển gốc vào bộ phát và bấm \"${buttons.first { it.first == waiting }.second}\" một lần."
            relearn -> "Chạm nút muốn học lại."
            else -> "Nút mờ là chưa học. Chạm vào để học từ điều khiển gốc."
        },
        if (waiting == null) (if (relearn) "Xong" else "Học lại") else null
    ) { relearn = !relearn }

    fun learn(id: String) {
        if (learning != null) return
        if (irHub == null) {
            Toast.makeText(context, "Hãy thêm bộ phát Broadlink trước.", Toast.LENGTH_SHORT).show()
            return
        }
        learning = id
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { hub.learn() } }
            learning = null
            result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            val code = result.getOrNull()
            if (code != null) hub.update(device.id) { it.copy(codes = it.codes + (id to code)) }
            val message = when {
                code != null -> "Đã học xong."
                result.isFailure -> result.exceptionOrNull()?.message ?: "Không học được nút này."
                else -> "Chưa nhận được tín hiệu. Đưa điều khiển lại gần bộ phát rồi thử lại."
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    buttons.chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (id, label) ->
                val code = device.codes[id]
                PadKey(
                    if (learning == id) "Đang chờ…" else label, Modifier.weight(1f),
                    tint = if (code == null) Pad.labelTertiary else Pad.labelPrimary
                ) { if (code == null || relearn) learn(id) else run.each { hub.sendCode(code) } }
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** Chạy lệnh hồng ngoại ở luồng nền và báo lỗi ngắn gọn. */
private class IrRunner(private val launch: (suspend () -> Unit) -> Job) {
    private var job: Job? = null

    /** Chỉ gửi trạng thái cuối khi người dùng bấm liên tiếp. */
    fun latest(block: suspend () -> Unit) {
        job?.cancel()
        job = launch {
            delay(250L)
            block()
        }
    }

    fun each(block: suspend () -> Unit) {
        launch(block)
    }
}

@Composable
private fun rememberIrRunner(): IrRunner {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    return remember(scope) {
        IrRunner { block ->
            scope.launch {
                val error = runCatching { withContext(Dispatchers.IO) { block() } }.exceptionOrNull() ?: return@launch
                if (error is CancellationException) throw error
                Toast.makeText(context, error.message ?: "Không phát được lệnh.", Toast.LENGTH_LONG).show()
            }
        }
    }
}

@Composable
private fun IrHubNotice(hub: RemoteHub, learning: Boolean = false) {
    val irHub by hub.irHub.collectAsState()
    if (irHub != null || (hub.phoneHasIr && !learning)) return
    val reason = if (hub.phoneHasIr) "Điện thoại chỉ phát được, không học được lệnh." else "Điện thoại này không có cổng hồng ngoại."
    Notice("$reason Cần một bộ phát Broadlink RM cùng mạng Wi-Fi. Bấm dấu + để thêm.")
}

// ---- Thêm và xóa thiết bị ----

@Composable
private fun AddDevice(hub: RemoteHub, onAdded: (RemoteDevice) -> Unit) {
    val context = LocalContext.current
    val finder = remember(hub) { RemoteFinder(context, hub.net) }
    val irHub by hub.irHub.collectAsState()
    var scan by remember { mutableIntStateOf(1) }
    var scanning by remember { mutableStateOf(false) }
    val found = remember { mutableStateListOf<FoundTv>() }
    val hubs = remember { mutableStateListOf<HubInfo>() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(scan) {
        scanning = true
        try {
            finder.scan(
                onTv = { tv -> scope.launch { if (tv !in found) found.add(tv) } },
                onHub = { info -> scope.launch { if (hubs.none { it.mac == info.mac }) hubs.add(info) } }
            )
        } finally {
            scanning = false
        }
    }

    Notice(
        when {
            scanning -> "Đang tìm TV trong mạng Wi-Fi…"
            found.isEmpty() -> "Chưa thấy TV nào. Bật TV và để cùng mạng Wi-Fi với điện thoại."
            else -> "Chọn thiết bị để thêm."
        },
        if (scanning) null else "Tìm lại"
    ) { scan++ }

    if (found.isNotEmpty()) Column {
        found.forEach { tv -> RemoteRow(tv.name, tv.kind.label) { onAdded(hub.add(tv.kind, tv.name, tv.host)) } }
    }

    RemoteTitle("Bộ phát hồng ngoại Broadlink")
    Column {
        irHub?.let { current -> RemoteRow(current.name.ifBlank { "Broadlink" }, "Đang dùng, chạm để bỏ") { hub.useHub(null) } }
        hubs.filter { it.mac != irHub?.mac }.forEach { info ->
            RemoteRow(info.name.ifBlank { "Broadlink" }, if (info.locked) "Đang khóa" else "Chạm để dùng") { hub.useHub(info) }
        }
        if (irHub == null && hubs.isEmpty()) {
            Text("Chưa thấy bộ phát nào. Hãy đưa bộ phát vào Wi-Fi bằng ứng dụng Broadlink trước.", fontSize = 13.sp, color = Pad.labelTertiary)
        }
    }

    RemoteTitle("Máy lạnh, qua hồng ngoại")
    Column {
        AcBrand.entries.forEach { brand ->
            RemoteRow(brand.label) { onAdded(hub.add(RemoteKind.AIR_CONDITIONER, "Máy lạnh ${brand.label}", brand = brand.id)) }
        }
        RemoteRow("Hãng khác", "Học từ điều khiển gốc") { onAdded(hub.add(RemoteKind.AIR_CONDITIONER, "Máy lạnh")) }
    }
    RemoteTitle("TV đời cũ, qua hồng ngoại")
    Column { RemoteRow("TV bất kỳ", "Học từ điều khiển gốc") { onAdded(hub.add(RemoteKind.IR_TV, "TV")) } }

    RemoteTitle("Nhập địa chỉ IP của TV")
    var kind by rememberSaveable { mutableStateOf(RemoteKind.ANDROID_TV) }
    RemoteChoices(
        listOf(RemoteKind.ANDROID_TV to "Android", RemoteKind.SAMSUNG to "Samsung", RemoteKind.LG to "LG"), kind
    ) { kind = it }
    TextSender("Ví dụ 192.168.1.20", action = "Thêm") { text ->
        if (IP.matches(text.trim())) onAdded(hub.add(kind, kind.label, text.trim()))
        else Toast.makeText(context, "Địa chỉ IP chưa đúng.", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun DeviceFooter(hub: RemoteHub, device: RemoteDevice) {
    var confirming by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            listOf(device.kind.label, device.host).filter { it.isNotEmpty() }.joinToString(", "),
            Modifier.weight(1f), fontSize = 12.sp, color = Pad.labelTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        if (confirming) {
            TextButton(onClick = { hub.remove(device.id) }) { Text("Xóa ${device.name}", color = Pad.critical, maxLines = 1) }
            TextButton(onClick = { confirming = false }) { Text("Giữ lại", color = Pad.labelPrimary) }
        } else {
            IconButton(onClick = { confirming = true }) { Icon(Icons.Outlined.DeleteOutline, "Xóa ${device.name}", tint = Pad.labelTertiary) }
        }
    }
}

// ---- Thành phần dùng chung ----

@Composable
private fun Pill(text: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text,
        Modifier.clip(CircleShape).background(if (selected) Pad.accent else Pad.lensCard)
            .clickable(role = Role.Tab, onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp).widthIn(max = 150.dp),
        fontSize = 13.sp, color = if (selected) Pad.accentInk else Pad.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun Notice(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Pad.lensCard)
            .padding(start = 14.dp, end = 4.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, Modifier.weight(1f).padding(vertical = 8.dp), fontSize = 13.sp, lineHeight = 18.sp, color = Pad.labelPrimary)
        if (action != null) TextButton(onClick = onAction) { Text(action, color = Pad.labelPrimary, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun PadKey(
    label: String, modifier: Modifier = Modifier, icon: ImageVector? = null, tint: Color = Pad.labelPrimary, onClick: () -> Unit
) {
    Box(
        modifier.height(50.dp).clip(RoundedCornerShape(16.dp)).background(Pad.lensCard).tap(label, repeat = false, onTap = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(24.dp), tint = tint)
        } else {
            Text(label, Modifier.padding(horizontal = 4.dp), fontSize = 13.sp, color = tint, maxLines = 2, lineHeight = 16.sp, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun RoundKey(symbol: String, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(68.dp).clip(CircleShape).background(Pad.lensCard).tap(label, repeat = false, onTap = onClick),
        contentAlignment = Alignment.Center
    ) { Text(symbol, fontSize = 30.sp, color = Pad.labelPrimary) }
}

@Composable
private fun TextSender(hint: String, action: String = "Gửi", code: Boolean = false, onSend: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val send = {
        if (text.isNotBlank()) {
            onSend(text)
            text = ""
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = if (code) it.filter(Char::isLetterOrDigit).take(6) else it },
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(hint, color = Pad.labelTertiary, fontSize = 14.sp) },
        trailingIcon = { TextButton(onClick = send) { Text(action, color = Pad.labelPrimary) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            capitalization = if (code) KeyboardCapitalization.Characters else KeyboardCapitalization.None,
            imeAction = ImeAction.Send
        ),
        keyboardActions = KeyboardActions(onSend = { send() }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Pad.labelPrimary, unfocusedTextColor = Pad.labelPrimary, cursorColor = Pad.accent,
            focusedBorderColor = Pad.accent, unfocusedBorderColor = Pad.hairlineStrong
        ),
        shape = RoundedCornerShape(16.dp)
    )
}

/** Bấm có rung nhẹ. Khi [repeat], giữ tay sẽ gửi lặp lại như điều khiển thật. */
@Composable
private fun Modifier.tap(label: String, repeat: Boolean, onTap: () -> Unit): Modifier {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(onTap)
    val action = {
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        latest()
    }
    val named = semantics {
        contentDescription = label
        role = Role.Button
    }
    if (!repeat) return named.clickable { action() }
    return named
        .semantics { onClick { action(); true } }
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown()
                action()
                val holding = scope.launch {
                    delay(420L)
                    while (true) {
                        latest()
                        delay(140L)
                    }
                }
                waitForUpOrCancellation()
                holding.cancel()
            }
        }
}

private val PAD: Dp = 176.dp
/** Màu của theme đang chọn trong Pixdesk. */
private val Pad: AppllamaPalette @Composable get() = LocalPixPalette.current ?: AppllamaTheme.OneDark
private val IP = Regex("""(?:(?:25[0-5]|2[0-4]\d|1?\d?\d)(?:\.(?!$)|$)){4}""")

/** Tên lưu của nút và chữ trên nút. */
private val IR_TV_BUTTONS = (listOf(
    TvKey.POWER, TvKey.SOURCE, TvKey.MUTE, TvKey.VOLUME_DOWN, TvKey.VOLUME_UP, TvKey.MENU, TvKey.CHANNEL_DOWN, TvKey.CHANNEL_UP,
    TvKey.HOME, TvKey.LEFT, TvKey.UP, TvKey.RIGHT, TvKey.BACK, TvKey.DOWN, TvKey.OK
) + TvKey.digits).map { it.name to it.label }

private val AC_BUTTONS = listOf(
    "ON" to "Bật", "OFF" to "Tắt", "MODE" to "Chế độ",
    "TEMP_DOWN" to "Giảm nhiệt độ", "TEMP_UP" to "Tăng nhiệt độ", "FAN" to "Tốc độ quạt",
    "SWING" to "Đảo gió", "TIMER" to "Hẹn giờ", "SLEEP" to "Ngủ"
)

@Composable
private fun RemoteTitle(text: String) = Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Pad.labelTertiary)

/** Hàng lựa chọn một trong nhiều. */
@Composable
private fun <T> RemoteChoices(options: List<Pair<T, String>>, selected: T?, onSelect: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(CircleShape).background(Pad.lensCard).padding(3.dp)) {
        options.forEach { (value, label) ->
            val active = value == selected
            Text(
                label,
                Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (active) Pad.accent else Color.Transparent)
                    .clickable(role = Role.RadioButton) { onSelect(value) }
                    .padding(vertical = 10.dp),
                fontSize = 13.sp,
                color = if (active) Pad.accentInk else Pad.labelPrimary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun RemoteRow(label: String, value: String = "", onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f), fontSize = 15.sp, color = Pad.labelPrimary)
        if (value.isNotEmpty()) Text(value, fontSize = 13.sp, color = Pad.labelTertiary)
    }
}
