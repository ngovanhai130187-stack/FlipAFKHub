package vn.thucungnoi.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private lateinit var settings: PetSettings
    private var config by mutableStateOf(PetConfig())
    private var canDraw by mutableStateOf(false)
    /** Người dùng đã bấm bật và đang đi cấp quyền; quay lại là bật luôn. */
    private var pendingStart = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        settings = PetSettings(this)
        pendingStart = savedInstanceState?.getBoolean("pendingStart") ?: false
        setContent {
            val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
            AppTheme {
                SettingsScreen(
                    config = config,
                    canDraw = canDraw,
                    onChange = ::change,
                    onToggle = { on ->
                        if (on && Build.VERSION.SDK_INT >= 33) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                        turn(on)
                    },
                    onAskOverlay = ::askOverlay,
                    onAppInfo = { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri())) },
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("pendingStart", pendingStart)
    }

    override fun onResume() {
        super.onResume()
        // Có thể vừa bị tắt từ thông báo, nên luôn đọc lại.
        config = settings.load()
        canDraw = Settings.canDrawOverlays(this)
        if (canDraw && pendingStart) turn(true) else if (canDraw && config.enabled) PetService.start(this)
    }

    private fun change(next: PetConfig) { config = settings.update { next } }

    private fun turn(on: Boolean) {
        if (on && !canDraw) { pendingStart = true; askOverlay(); return }
        pendingStart = false
        change(config.copy(enabled = on))
        if (on) PetService.start(this)
    }

    private fun askOverlay() = startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri()))
    private fun packageUri(): Uri = "package:$packageName".toUri()
}

private val Light = lightColorScheme(
    primary = Color(0xFF2F6B5E), onPrimary = Color.White,
    primaryContainer = Color(0xFFCBE6DC), onPrimaryContainer = Color(0xFF12362E),
    secondaryContainer = Color(0xFFCBE6DC), onSecondaryContainer = Color(0xFF12362E),
    background = Color(0xFFF5F8F6), onBackground = Color(0xFF1B2421),
    surface = Color(0xFFF5F8F6), onSurface = Color(0xFF1B2421),
    surfaceVariant = Color(0xFFE1EAE6), surfaceContainerHighest = Color(0xFFE1EAE6), onSurfaceVariant = Color(0xFF4A5853),
    outline = Color(0xFF84938D), outlineVariant = Color(0xFFCAD6D1),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF8FD0BE), onPrimary = Color(0xFF0B332A),
    primaryContainer = Color(0xFF234F45), onPrimaryContainer = Color(0xFFD2F0E6),
    secondaryContainer = Color(0xFF234F45), onSecondaryContainer = Color(0xFFD2F0E6),
    background = Color(0xFF121816), onBackground = Color(0xFFE3EAE7),
    surface = Color(0xFF121816), onSurface = Color(0xFFE3EAE7),
    surfaceVariant = Color(0xFF26302D), surfaceContainerHighest = Color(0xFF26302D), onSurfaceVariant = Color(0xFFB3C1BB),
    outline = Color(0xFF7E8D87), outlineVariant = Color(0xFF3A4743),
)

@Composable
private fun AppTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsScreen(
    config: PetConfig,
    canDraw: Boolean,
    onChange: (PetConfig) -> Unit,
    onToggle: (Boolean) -> Unit,
    onAskOverlay: () -> Unit,
    onAppInfo: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.verticalScroll(rememberScrollState()).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Text("Thú Cưng Nổi", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Stage(config)
                SwitchRow("Cho ra màn hình", "Con vật đi lại trên mọi ứng dụng", config.enabled && canDraw, onToggle)
                if (!canDraw) PermissionNote(onAskOverlay, onAppInfo)

                Section("Con vật") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Species.entries.forEach { s ->
                            FilterChip(config.species == s, { onChange(config.copy(species = s, coat = 0)) }, { Text(s.label) })
                        }
                    }
                    CoatPicker(config, onChange)
                    // Giữ chữ đang gõ tại chỗ để con trỏ nhập không nhảy.
                    var name by remember { mutableStateOf(config.name) }
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(16); onChange(config.copy(name = name)) },
                        label = { Text("Tên") },
                        placeholder = { Text("Ví dụ: Mướp") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SwitchRow("Hiện tên", "Hiện trên đầu lúc nó ngồi yên", config.showName) { onChange(config.copy(showName = it)) }
                    var size by remember { mutableFloatStateOf(config.size) }
                    Column {
                        Text("Cỡ: ${size.roundToInt()}")
                        Slider(
                            value = size,
                            onValueChange = { size = it },
                            onValueChangeFinished = { onChange(config.copy(size = size)) },
                            valueRange = PetSettings.MIN_SIZE..PetSettings.MAX_SIZE,
                            modifier = Modifier.semantics { contentDescription = "Cỡ con vật" },
                        )
                    }
                }

                Section("Đồ chơi") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Toy.entries.forEach { t ->
                            FilterChip(config.toy == t, { onChange(config.copy(toy = t)) }, { Text(t.label) })
                        }
                    }
                    Text(
                        when (config.toy) {
                            Toy.NONE -> "Con vật tự đi dạo rồi ngủ khi không ai chơi cùng."
                            Toy.LASER -> "Kéo chấm đỏ đi đâu, con vật chạy theo tới đó."
                            Toy.BALL, Toy.YARN ->
                                if (config.species == Species.DOG) "Vuốt mạnh để ném. Chó chạy theo rồi tha về chỗ bạn thả tay."
                                else "Vuốt mạnh để ném. Con vật đuổi theo và hất đi vài lần rồi nghỉ."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Section("Tính nết") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Energy.entries.forEach { e ->
                            FilterChip(config.energy == e, { onChange(config.copy(energy = e)) }, { Text(e.label) })
                        }
                    }
                    SwitchRow("Tiếng kêu", "Theo âm lượng nhạc của máy", config.sound) { onChange(config.copy(sound = it)) }
                    SwitchRow("Ẩn khi xoay ngang", "Để không che phim và trò chơi", config.hideLandscape) { onChange(config.copy(hideLandscape = it)) }
                    SwitchRow("Ra cùng lúc mở máy", "Tự xuất hiện sau khi khởi động lại", config.startOnBoot) { onChange(config.copy(startOnBoot = it)) }
                }

                Section("Cách chơi") {
                    Hint("Chạm", "nó giơ chân và kêu một tiếng")
                    Hint("Xoa qua lại trên người", "nó lim dim mắt, thả tim")
                    Hint("Kéo ra xa", "nhấc nó sang chỗ khác")
                    Hint("Nhấc lên rồi lắc mạnh", "nó chóng mặt")
                    Hint("Đổi âm lượng", "nó nghe thấy và lên tiếng")
                }
                Text(
                    "Ứng dụng không có quyền Internet và không đọc được nội dung màn hình.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PermissionNote(onAskOverlay: () -> Unit, onAppInfo: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Cần quyền hiển thị trên ứng dụng khác", fontWeight = FontWeight.SemiBold)
        Text(
            "Nếu công tắc của Thú Cưng Nổi bị mờ, mở Thông tin ứng dụng, bấm ⋮ ở góc trên rồi chọn Cho phép cài đặt bị hạn chế.",
            style = MaterialTheme.typography.bodyMedium,
        )
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onAskOverlay) { Text("Cấp quyền") }
            TextButton(onAppInfo) { Text("Thông tin ứng dụng") }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun SwitchRow(title: String, note: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, null)
    }
}

@Composable
private fun Hint(what: String, result: String) {
    Column {
        Text(what, fontWeight = FontWeight.Medium)
        Text(result, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CoatPicker(config: PetConfig, onChange: (PetConfig) -> Unit) {
    val art = remember { PetArt() }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        config.species.coats.forEachIndexed { i, coat ->
            val picked = config.coat == i
            val shape = RoundedCornerShape(14.dp)
            Column(
                Modifier.clip(shape)
                    .border(
                        if (picked) 2.dp else 1.dp,
                        if (picked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, shape,
                    )
                    .selectable(picked, role = Role.RadioButton) { onChange(config.copy(coat = i)) }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val still = remember(config.species) { PetSim().apply { species = config.species; step(0.2f) } }
                Canvas(Modifier.size(56.dp)) {
                    drawIntoCanvas { art.drawPet(it.nativeCanvas, still, coat, size.width / 2, size.height / 2, size.width) }
                }
                Text(coat.label, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** Khung chơi thử ngay trong ứng dụng, dùng đúng bộ hành vi và hình vẽ của con vật nổi. */
@Composable
private fun Stage(config: PetConfig) {
    val density = LocalDensity.current.density
    val current by rememberUpdatedState(config)
    val art = remember { PetArt() }
    val touch = remember { PetTouch() }
    val sim = remember { PetSim().apply { energy = Energy.PLAYFUL } }
    var frame by remember { mutableLongStateOf(0L) }
    val shape = RoundedCornerShape(24.dp)
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) withFrameNanos { now ->
            if (last != 0L) sim.step((now - last) / 1e9f)
            last = now
            frame = now
        }
    }
    LaunchedEffect(config.species, config.size) { sim.species = config.species; sim.size = config.size }
    Canvas(
        Modifier.fillMaxWidth().height(190.dp).clip(shape)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .semantics { contentDescription = "Khung chơi thử với ${config.species.label}" }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val d = awaitFirstDown()
                    val half = current.size / 2
                    val x0 = d.position.x / density; val y0 = d.position.y / density
                    if (x0 !in sim.x - half..sim.x + half || y0 !in sim.y - half..sim.y + half) return@awaitEachGesture
                    d.consume()
                    touch.down(x0, y0)
                    while (true) {
                        val p = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                        val x = p.position.x / density; val y = p.position.y / density
                        p.consume()
                        if (!p.pressed) {
                            when (touch.up(p.uptimeMillis)) {
                                PetTouch.Result.TAP -> sim.tap()
                                PetTouch.Result.DROP -> sim.release(false)
                                PetTouch.Result.DROP_SHAKEN -> sim.release(true)
                                else -> Unit
                            }
                            break
                        }
                        when (touch.move(x, y, p.uptimeMillis, current.size)) {
                            PetTouch.Result.STROKE -> sim.stroke()
                            PetTouch.Result.HOLD -> sim.hold(x, y)
                            else -> Unit
                        }
                    }
                    sim.release(false)
                }
            },
    ) {
        frame // Đọc để vẽ lại mỗi khung hình.
        sim.setBounds(8f, 28f, size.width / density - 8f, size.height / density - 10f)
        drawIntoCanvas {
            art.drawPet(it.nativeCanvas, sim, config.coatStyle, sim.x * density, sim.y * density, config.size * density)
            if (config.showName && config.name.isNotBlank() && sim.act == Act.SIT) {
                val top = (sim.y - config.size * 0.5f - 18f) * density
                art.drawName(it.nativeCanvas, config.name, sim.x * density, top, 160 * density, 12f * density)
            }
        }
    }
}
