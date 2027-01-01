package vn.auracam.s24.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import vn.auracam.s24.R
import vn.auracam.s24.scene.ScenePack
import vn.auracam.s24.update.UpdateState
import kotlin.math.roundToInt

@Composable
fun ReviewScreen(vm: CameraViewModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack); val r = vm.last ?: return; val context = LocalContext.current; var at by remember(r) { mutableFloatStateOf(0.03f) }
    Column(Modifier.fillMaxSize().background(Ink).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(R.drawable.ic_close, "Đóng", 44, back = Ink, onClick = onBack); Spacer(Modifier.weight(1f))
            Text("${r.w} × ${r.h}", Modifier.padding(end = 12.dp), color = Mist, fontSize = 13.sp)
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            BoxWithConstraints(Modifier.aspectRatio(r.w / r.h.toFloat())) {
                val px = with(LocalDensity.current) { maxWidth.toPx() }
                Image(r.after.asImageBitmap(), "Ảnh đã ghép", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                Image(r.before.asImageBitmap(), null, Modifier.fillMaxSize().drawWithContent { clipRect(right = size.width * at) { this@drawWithContent.drawContent() } }, contentScale = ContentScale.FillBounds)
                SplitHandle(at, px) { at = it }
            }
        }
        Text("Đã lưu vào DCIM/AuraCam" + if (r.original != null) " cùng ảnh gốc." else ".", Modifier.padding(horizontal = 20.dp, vertical = 10.dp), color = Mist, fontSize = 13.sp)
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton({
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(r.composite, "image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.onFailure { vm.say("Máy chưa có ứng dụng xem ảnh.") }
            }, Modifier.weight(1f)) { Text("Mở trong thư viện", color = Moon) }
            Button({
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, r.composite).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
            }, Modifier.weight(1f), colors = ButtonDefaults.buttonColors(Aura, Ink)) { Text("Chia sẻ") }
        }
    }
}

@Composable
fun SettingsScreen(vm: CameraViewModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var exporting by remember { mutableStateOf<ScenePack?>(null) }; var deleting by remember { mutableStateOf<ScenePack?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { u -> val p = exporting; exporting = null; if (u != null && p != null) vm.exportPack(p, u) }
    val add = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) { vm.addPack(u); onBack() } }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> if (u != null) { vm.useExisting(u); onBack() } }
    Column(Modifier.fillMaxSize().background(Ink).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(R.drawable.ic_close, "Đóng", 44, back = Ink, onClick = onBack); Text("Cài đặt", Modifier.padding(start = 8.dp), color = Moon, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            UpdateCard(vm)
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Lưu cả ảnh gốc", color = Moon, fontSize = 16.sp); Text("Giữ thêm tệp JPG chưa ghép. Ở kiểu RAW, tệp DNG luôn được lưu.", color = Mist, fontSize = 13.sp) }
                    Switch(vm.keepOriginal, vm::rememberOriginal, Modifier.padding(start = 12.dp), colors = SwitchDefaults.colors(checkedThumbColor = Ink, checkedTrackColor = Aura))
                }
            }
            Card {
                Text("Ghép ảnh có sẵn", color = Moon, fontSize = 16.sp); Text("Dùng cảnh và thiết lập đang chọn cho một ảnh trong máy.", color = Mist, fontSize = 13.sp)
                OutlinedButton({ choose.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Modifier.padding(top = 8.dp)) { Text("Chọn ảnh", color = Moon) }
            }
            Card {
                Text("Gói cảnh của bạn", color = Moon, fontSize = 16.sp); Text("Thêm ảnh, video hoặc gói .zip. Ứng dụng tự đo hướng sáng và màu của ảnh nền.", color = Mist, fontSize = 13.sp)
                OutlinedButton({ add.launch(arrayOf("image/*", "video/*", "application/zip", "application/octet-stream")) }, Modifier.padding(top = 8.dp)) { Text("Thêm cảnh", color = Moon) }
                vm.scenes.forEach { p ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(p.name, Modifier.weight(1f), color = Moon, fontSize = 15.sp)
                        TextButton({ exporting = p; save.launch("${p.id}.auracam.zip") }) { Text("Xuất", color = Aura) }
                        if (!p.builtin) TextButton({ deleting = p }) { Text("Xóa", color = Mist) }
                    }
                }
            }
            Text("Nhận diện và ghép ảnh chạy hoàn toàn trên máy. Ứng dụng chỉ dùng mạng để xem và tải bản mới từ GitHub.", Modifier.padding(horizontal = 4.dp), color = Mist, fontSize = 13.sp)
        }
    }
    deleting?.let { p ->
        AlertDialog({ deleting = null }, { TextButton({ vm.deletePack(p); deleting = null }) { Text("Xóa cảnh") } }, dismissButton = { TextButton({ deleting = null }) { Text("Giữ lại") } },
            title = { Text("Xóa “${p.name}”?") }, text = { Text("Ảnh đã chụp với cảnh này vẫn còn. Muốn dùng lại cảnh thì bạn phải thêm lại tệp.") })
    }
}

@Composable
private fun UpdateCard(vm: CameraViewModel) = Card {
    val u = vm.updater; Text("AuraCam S24 ${u.current}", color = Moon, fontSize = 16.sp)
    fun line(s: UpdateState) = when (s) {
        UpdateState.Unknown -> "Chưa kiểm tra bản mới."; UpdateState.Checking -> "Đang kiểm tra…"; UpdateState.UpToDate -> "Bạn đang dùng bản mới nhất."
        is UpdateState.Ready -> "Đã có bản ${s.version}. Ảnh và thiết lập được giữ nguyên."; is UpdateState.Downloading -> "Đang tải bản ${s.version}: ${(s.done * 100).roundToInt()}%"
        is UpdateState.Installing -> "Đang cài bản ${s.version}…"; is UpdateState.Failed -> s.why
    }
    val s = u.state; Text(line(s), color = Mist, fontSize = 13.sp)
    if (s is UpdateState.Downloading) LinearProgressIndicator({ s.done }, Modifier.fillMaxWidth().padding(top = 10.dp), color = Aura)
    val version = (s as? UpdateState.Ready)?.version ?: (s as? UpdateState.Failed)?.version
    if (version != null) Button({ u.install(version) }, Modifier.padding(top = 8.dp), colors = ButtonDefaults.buttonColors(Aura, Ink)) { Text("Cập nhật ngay") }
    else if (s is UpdateState.Unknown || s is UpdateState.UpToDate || s is UpdateState.Failed) OutlinedButton({ u.check(quiet = false) }, Modifier.padding(top = 8.dp)) { Text("Kiểm tra bản mới", color = Moon) }
}

@Composable
private fun Card(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).padding(16.dp), content = content)
