package com.flipafk.hub.log

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.flipafk.hub.dexb.dexSafeInsets
import com.flipafk.hub.BuildConfig
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.openOnSameDisplay
import com.flipafk.hub.dexb.DexbEngineManager
import com.flipafk.hub.ui.pixdesk.AppllamaPalette
import com.flipafk.hub.ui.pixdesk.AppllamaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.chrelay.dexbpersonal2.Dexb2Container
import vn.chrelay.dexbpersonal2.core.database.DiagnosticEventEntity
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Nhật ký hoạt động của Pixdesk, có biểu tượng riêng ngoài màn hình chính. */
class PixdeskLogActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppRepository(applicationContext).loadPixdeskSettings()
        enableEdgeToEdge()
        setContent { LogScreen(onClose = ::finish) }
    }

    companion object {
        fun open(context: Context) = context.openOnSameDisplay(PixdeskLogActivity::class.java)
    }
}

private enum class LogTab(val label: String) { ALL("Tất cả"), ATTENTION("Lỗi và cảnh báo"), DEX("Chi tiết DeX") }

@Composable
private fun LogScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val settings by AppRepository.settingsFlow.collectAsState()
    val palette = AppllamaTheme.paletteFor(settings)
    val container = remember { Dexb2Container.get(context.applicationContext) }
    val engine = remember { DexbEngineManager.get(context.applicationContext) }
    val dex by engine.uiState.collectAsState()
    val health by container.monitorRepository.healthSnapshot.collectAsState()
    val events by remember { AppJournal.events(context.applicationContext) }.collectAsState(emptyList())
    var tab by rememberSaveable { mutableStateOf(LogTab.ALL) }
    var dexLog by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }

    // Chỉ đọc máy khi màn này đang hiện, để không tốn pin.
    LaunchedEffect(tab) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                container.monitorRepository.refreshHealth()
                if (tab == LogTab.DEX) dexLog = container.dexControllerRepository.sessionLog()
                delay(REFRESH_MS)
            }
        }
    }
    LaunchedEffect(confirmClear) {
        if (!confirmClear) return@LaunchedEffect
        delay(CONFIRM_MS)
        confirmClear = false
    }

    val state = listOf(
        if (dex.desktopDisplayId > 0) "DeX đang chạy" else "DeX đang tắt",
        if (dex.isConnected) "bộ điều khiển đã nối" else "bộ điều khiển chưa nối",
        "pin ${health.batteryPercent}%, ${health.batteryTempC}°C",
        "RAM ${health.memoryUsedMb}/${health.memoryTotalMb} MB"
    ).joinToString(" · ")

    fun withReport(action: suspend (String) -> Unit) {
        scope.launch {
            val header = "${BuildConfig.VERSION_NAME} · ${Build.MODEL} · Android ${Build.VERSION.RELEASE}\n$state"
            action(AppJournal.report(header, events, container.dexControllerRepository.sessionLog()))
        }
    }

    // Vài theme dùng nền trong suốt đè lên hình nền; màn này không có hình nền nên cần nền đặc.
    val background = if (palette.isDark) Color(0xFF121417) else Color(0xFFF3F4F6)
    Column(Modifier.fillMaxSize().background(background).windowInsetsPadding(dexSafeInsets()).padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Quay lại", tint = palette.labelPrimary) }
            Text("Nhật ký", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = palette.labelPrimary)
            LogButton(Icons.Outlined.ContentCopy, "Chép nhật ký", palette) { withReport { copy(context, it) } }
            LogButton(Icons.Outlined.SaveAlt, "Lưu thành tệp", palette) {
                withReport { text -> toast(context, withContext(Dispatchers.IO) { saveToDownloads(context, text) }) }
            }
            LogButton(Icons.Outlined.Share, "Chia sẻ", palette) { withReport { share(context, it) } }
        }
        Text(state, fontSize = 12.sp, color = palette.labelSecondary, modifier = Modifier.padding(horizontal = 6.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LogTab.entries.forEach { entry ->
                val count = if (entry == LogTab.ATTENTION) events.count(AppJournal::needsAttention) else 0
                LogChip(if (count > 0) "${entry.label} ($count)" else entry.label, entry == tab, palette) { tab = entry }
            }
            LogChip(if (confirmClear) "Bấm lần nữa để xoá" else "Xoá", confirmClear, palette) {
                if (confirmClear) scope.launch { AppJournal.clear(context) }
                confirmClear = !confirmClear
            }
        }
        if (tab == LogTab.DEX) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    SelectionContainer {
                        Text(
                            dexLog.ifBlank { "Đang đọc…" }, fontSize = 11.sp, lineHeight = 16.sp,
                            fontFamily = FontFamily.Monospace, color = palette.labelPrimary
                        )
                    }
                }
            }
        } else {
            val shown = if (tab == LogTab.ATTENTION) events.filter(AppJournal::needsAttention) else events
            LazyColumn(
                Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (shown.isEmpty()) item {
                    Text(
                        if (tab == LogTab.ATTENTION) "Chưa có lỗi hay cảnh báo nào." else "Chưa có hoạt động nào được ghi.",
                        Modifier.padding(6.dp), fontSize = 14.sp, color = palette.labelSecondary
                    )
                }
                items(shown, key = { it.id }) { LogRow(it, palette) }
            }
        }
    }
}

@Composable
private fun LogRow(event: DiagnosticEventEntity, palette: AppllamaPalette) {
    val color = when (DiagnosticSeverity.fromKey(event.severity)) {
        DiagnosticSeverity.ERROR -> palette.critical
        DiagnosticSeverity.WARN -> palette.warning
        DiagnosticSeverity.INFO -> palette.success
    }
    val time = remember(event.timestampMs) { SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(Date(event.timestampMs)) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.padding(top = 6.dp).size(9.dp).clip(CircleShape).background(color))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(event.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = palette.labelPrimary)
            if (event.message.isNotBlank()) Text(event.message, fontSize = 12.sp, lineHeight = 17.sp, color = palette.labelSecondary)
            Text("$time · ${AppJournal.moduleLabel(event.module)}", fontSize = 11.sp, color = palette.labelTertiary)
        }
    }
}

@Composable
private fun LogButton(icon: ImageVector, label: String, palette: AppllamaPalette, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(icon, label, Modifier.size(21.dp), tint = palette.labelPrimary) }
}

@Composable
private fun LogChip(text: String, selected: Boolean, palette: AppllamaPalette, onClick: () -> Unit) {
    Text(
        text, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1,
        color = if (selected) palette.accentInk else palette.labelPrimary,
        modifier = Modifier.clip(CircleShape)
            .background(if (selected) palette.accent else palette.labelPrimary.copy(alpha = 0.08f))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp)
    )
}

private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

private fun copy(context: Context, text: String) {
    val done = runCatching {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Nhật ký Pixdesk", text))
    }.isSuccess
    toast(context, if (done) "Đã chép nhật ký." else "Nhật ký quá dài để chép. Hãy lưu thành tệp.")
}

private fun share(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, "Nhật ký Pixdesk").putExtra(Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(Intent.createChooser(send, "Chia sẻ nhật ký Pixdesk")) }
        .onFailure { toast(context, "Không chia sẻ được. Hãy lưu thành tệp.") }
}

/** Lưu vào thư mục Tải xuống của máy; trả về câu báo cho người dùng. */
private fun saveToDownloads(context: Context, text: String): String {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "Máy này chưa lưu thành tệp được. Hãy dùng Chia sẻ."
    val name = "pixdesk-nhat-ky-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.txt"
    return runCatching {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Pixdesk")
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
        context.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
        "Đã lưu $name trong thư mục Tải xuống, mục Pixdesk."
    }.getOrElse { "Không lưu được tệp: ${it.message}" }
}

private const val REFRESH_MS = 4_000L
private const val CONFIRM_MS = 4_000L
