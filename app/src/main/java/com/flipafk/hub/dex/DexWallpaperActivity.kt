package com.flipafk.hub.dex

import android.app.WallpaperManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.flipafk.hub.dexb.dexSafeInsets
import com.flipafk.hub.data.AppRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Chọn ảnh làm hình nền ngay trên desktop, vì phần đổi hình nền của One UI không mở được trên màn rời. */
class DexWallpaperActivity : ComponentActivity() {

    private var picture by mutableStateOf<Bitmap?>(null)
    private var busy by mutableStateOf(false)

    // Bộ chọn ảnh nhanh của Android chỉ phủ một lớp đen lên cửa sổ khi chạy trên màn rời, nên dùng trình chọn tệp.
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::load) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppRepository(applicationContext).loadPixdeskSettings()
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                DexWallpaperScreen(
                    picture, busy,
                    onPick = {
                        runCatching { picker.launch(arrayOf("image/*")) }.onFailure { say("Máy không có ứng dụng chọn ảnh.") }
                    },
                    onApply = ::apply
                )
            }
        }
    }

    private fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun load(uri: Uri) {
        lifecycleScope.launch {
            busy = true
            val next = withContext(Dispatchers.IO) {
                runCatching {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        val longest = maxOf(info.size.width, info.size.height)
                        if (longest > MAX_PX) decoder.setTargetSize(
                            (info.size.width.toLong() * MAX_PX / longest).toInt().coerceAtLeast(1),
                            (info.size.height.toLong() * MAX_PX / longest).toInt().coerceAtLeast(1)
                        )
                    }
                }.getOrNull()
            }
            busy = false
            if (next == null) say("Không đọc được ảnh này.") else picture = next
        }
    }

    private fun apply() {
        val chosen = picture ?: return
        lifecycleScope.launch {
            busy = true
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (DexDesktopActivity.activeDisplayId != null) useOnPixdeskDesktop(chosen)
                    else WallpaperManager.getInstance(applicationContext).setBitmap(chosen, null, true, WallpaperManager.FLAG_SYSTEM)
                }.onFailure { Log.w("PixdeskWallpaper", "Cannot set wallpaper", it) }
            }
            busy = false
            say(if (result.isSuccess) "Đã đổi hình nền." else "One UI không cho đổi hình nền lúc này.")
            if (result.isSuccess) finish()
        }
    }

    /** Desktop dự phòng của Pixdesk tự vẽ hình nền nên chỉ cần lưu ảnh. */
    private fun useOnPixdeskDesktop(chosen: Bitmap) {
        val file = File(filesDir, "desktop_wallpaper_${System.currentTimeMillis()}.jpg")
        file.outputStream().use { chosen.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        filesDir.listFiles { f -> f.name.startsWith("desktop_wallpaper_") && f != file }?.forEach { it.delete() }
        val repository = AppRepository(applicationContext)
        repository.savePixdeskSettings(repository.loadPixdeskSettings().copy(customWallpaperUri = Uri.fromFile(file).toString()))
    }

    private companion object {
        const val MAX_PX = 2560
    }
}

@Composable
internal fun DexWallpaperScreen(picture: Bitmap?, busy: Boolean, onPick: () -> Unit, onApply: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Color(0xFF17171A)).windowInsetsPadding(dexSafeInsets()).verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Hình nền desktop", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Box(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)).background(Color(0xFF2A2A30)),
            contentAlignment = Alignment.Center
        ) {
            if (picture == null) Text("Chưa chọn ảnh", fontSize = 16.sp, color = Color(0xFFB8B8C0))
            else Image(remember(picture) { picture.asImageBitmap() }, "Ảnh đã chọn", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Text(
            "Android dùng chung một hình nền, nên màn hình chính của điện thoại cũng đổi theo. Ảnh ngang hợp với desktop nhất.",
            Modifier.widthIn(max = 640.dp), fontSize = 14.sp, lineHeight = 20.sp, color = Color(0xFFB8B8C0)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onPick, enabled = !busy) { Text("Chọn ảnh") }
            Button(onApply, enabled = picture != null && !busy) { Text(if (busy) "Đang làm…" else "Đặt làm hình nền") }
        }
    }
}
