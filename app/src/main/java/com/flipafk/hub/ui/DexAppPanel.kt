package com.flipafk.hub.ui

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloseFullscreen
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.flipafk.hub.dexb.DexbRemote
import com.flipafk.hub.model.PixdeskSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.chrelay.dexbpersonal2.core.ipc.DesktopTask
import vn.chrelay.dexbpersonal2.core.ipc.DesktopTaskAction

private val PanelText = Color(0xFFE2E8F0)
private val PanelMuted = Color(0xFF94A3B8)
private val PanelCell = Color(0xFF151E2E)
private val PanelSelected = Color(0xFF2563EB)

private class RunningApp(val task: DesktopTask, val label: String, val icon: ImageBitmap?)

/** Danh sách ứng dụng đang mở trên DeX: chạm để đưa lên trước, kèm nút thu nhỏ, phóng to và đóng. */
@Composable
fun DexRunningApps(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<RunningApp>?>(null) }
    var refresh by remember { mutableIntStateOf(0) }

    LaunchedEffect(refresh) {
        val known = HashMap<String, Pair<String, ImageBitmap?>>()
        while (true) {
            apps = withContext(Dispatchers.IO) {
                DexbRemote.tasks().map { task ->
                    val (label, icon) = known.getOrPut(task.packageName) {
                        val pm = context.packageManager
                        val info = runCatching { pm.getApplicationInfo(task.packageName, 0) }.getOrNull()
                        val name = info?.let { pm.getApplicationLabel(it).toString() } ?: task.packageName
                        name to info?.let {
                            runCatching { pm.getApplicationIcon(it).toBitmap(ICON_PX, ICON_PX).asImageBitmap() }.getOrNull()
                        }
                    }
                    RunningApp(task, label, icon)
                }
            }
            delay(2_000L)
        }
    }

    fun act(task: DesktopTask, action: DesktopTaskAction) = scope.launch {
        val error = withContext(Dispatchers.IO) { DexbRemote.taskAction(task.taskId, action) }
        if (error.isNotBlank()) Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
        refresh++
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PanelTitle("Đang mở trên DeX")
        val current = apps
        if (current.isNullOrEmpty()) {
            Text(
                if (current == null) "Đang đọc danh sách…" else "Chưa có ứng dụng nào. Chạm một ứng dụng bên dưới để mở.",
                fontSize = 12.sp,
                color = PanelMuted
            )
        }
        current.orEmpty().forEach { app ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (app.task.focused) Color(0xFF1E3A8A) else PanelCell)
                    .clickable { act(app.task, DesktopTaskAction.FOCUS) }
                    .padding(start = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                app.icon?.let { Image(it, null, Modifier.size(26.dp)) }
                Text(
                    app.label,
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                    fontSize = 13.sp,
                    color = if (app.task.visible) PanelText else PanelMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                WindowButton(Icons.Outlined.Remove, "Thu nhỏ ${app.label}") { act(app.task, DesktopTaskAction.MINIMIZE) }
                if (app.task.fullscreen) {
                    WindowButton(Icons.Outlined.CloseFullscreen, "Đưa ${app.label} về cửa sổ") { act(app.task, DesktopTaskAction.WINDOW) }
                } else {
                    WindowButton(Icons.Outlined.OpenInFull, "Phóng to ${app.label}") { act(app.task, DesktopTaskAction.MAXIMIZE) }
                }
                WindowButton(Icons.Outlined.Close, "Đóng ${app.label}") { act(app.task, DesktopTaskAction.CLOSE) }
            }
        }
    }
}

/** Làm một thao tác với ứng dụng trên cùng của DeX và báo lý do nếu không được. */
fun CoroutineScope.runOnTopDexApp(context: android.content.Context, action: DesktopTaskAction) = launch {
    val error = withContext(Dispatchers.IO) { DexbRemote.taskAction(DesktopTask.TOP, action) }
    if (error.isNotBlank()) Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
}

/** Cỡ icon và chữ của desktop. "Tự động" tính theo số dòng của màn rời và loại màn (màn cáp hay TV). */
@Composable
fun DexDisplaySizeRow(settings: PixdeskSettings, onChange: (PixdeskSettings) -> Unit) {
    val selected = if (settings.autoFitDesktopScreen) null else settings.desktopDpi
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PanelTitle("Cỡ icon và chữ trên DeX")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DESKTOP_SIZES.forEach { (label, dpi) ->
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected == dpi) PanelSelected else PanelCell)
                        .clickable {
                            onChange(
                                if (dpi == null) settings.copy(autoFitDesktopScreen = true)
                                else settings.copy(autoFitDesktopScreen = false, desktopDpi = dpi)
                            )
                        }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun PanelTitle(text: String) =
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = PanelMuted)

@Composable
private fun WindowButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(42.dp)) {
        Icon(icon, description, Modifier.size(18.dp), tint = PanelText)
    }
}

private const val ICON_PX = 96
private val DESKTOP_SIZES = listOf("Tự động" to null, "Nhỏ" to 160, "Vừa" to 200, "Lớn" to 240)
