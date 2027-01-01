package vn.auracam.s24

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import vn.auracam.s24.ui.Aura
import vn.auracam.s24.ui.CameraScreen
import vn.auracam.s24.ui.CameraViewModel
import vn.auracam.s24.ui.Ink
import vn.auracam.s24.ui.Mist
import vn.auracam.s24.ui.Moon
import vn.auracam.s24.ui.Panel
import vn.auracam.s24.ui.ReviewScreen
import vn.auracam.s24.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    private val vm: CameraViewModel by viewModels()
    private var allowed by mutableStateOf(false)
    private var onCamera = true
    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it; if (!it && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) blocked = true }
    /** Đã từ chối hẳn: Android không hiện hộp hỏi nữa, phải vào Cài đặt. */
    private var blocked by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0)); window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (savedInstanceState == null && !granted()) ask.launch(Manifest.permission.CAMERA)
        setContent {
            MaterialTheme(darkColorScheme(primary = Aura, onPrimary = Ink, surface = Panel, onSurface = Moon, background = Ink)) {
                var page by rememberSaveable { mutableStateOf("camera") }; val bar = remember { SnackbarHostState() }
                onCamera = page == "camera" && allowed
                LaunchedEffect(allowed) { if (allowed) vm.start(this@MainActivity) }
                LaunchedEffect(vm.message) { vm.message?.let { bar.showSnackbar(it); vm.message = null } }
                Box(Modifier.fillMaxSize().background(Ink)) {
                    when {
                        page == "settings" -> SettingsScreen(vm) { page = "camera" }
                        page == "review" && vm.last != null -> ReviewScreen(vm) { page = "camera" }
                        allowed -> CameraScreen(vm, { page = "review" }, { page = "settings" })
                        else -> Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                            Text("AuraCam cần máy ảnh để chụp", color = Moon, fontSize = 20.sp, textAlign = TextAlign.Center)
                            Text("Ảnh chỉ được xử lý trên máy này.", Modifier.padding(top = 8.dp, bottom = 20.dp), color = Mist, fontSize = 15.sp, textAlign = TextAlign.Center)
                            Button({
                                if (blocked) startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) else ask.launch(Manifest.permission.CAMERA)
                            }, colors = ButtonDefaults.buttonColors(Aura, Ink)) { Text(if (blocked) "Mở Cài đặt" else "Cho phép") }
                        }
                    }
                    SnackbarHost(bar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 104.dp))
                }
            }
        }
    }

    private fun granted() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    override fun onResume() { super.onResume(); allowed = granted(); vm.renderer.pause(false); vm.updater.check(quiet = true) }
    override fun onPause() { vm.renderer.pause(true); super.onPause() }

    /** Phím âm lượng là nút chụp, như máy ảnh Samsung. */
    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        if (onCamera && (code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_CAMERA)) { if (e.repeatCount == 0) vm.shoot(); return true }
        return super.onKeyDown(code, e)
    }
    override fun onKeyUp(code: Int, e: KeyEvent) = onCamera && (code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP) || super.onKeyUp(code, e)
}
