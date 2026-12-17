package com.flipafk.hub.dex

import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.service.AfkForegroundService

/**
 * Activity Desktop PC thực thụ chạy độc lập trên Màn hình rời (HDMI / USB-C / TV DeX):
 * - Có taskAffinity riêng (".dex_desktop") & launchMode="singleTask"
 * - Không chặn các app khác (Chrome, YouTube, Zalo, CH Play...) mở lên trên giống Android Presentation
 * - Hỗ trợ đầy đủ chuột vật lý USB/Bluetooth LẪN Chuột Bay / Bàn di chuột từ Z Flip 5
 */
class DexDesktopActivity : ComponentActivity() {

    private lateinit var appRepository: AppRepository
    private lateinit var quickActions: QuickActionsController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        enterImmersiveDesktopMode()

        appRepository = AppRepository(applicationContext)
        quickActions = QuickActionsController(applicationContext)

        setContent {
            val afkState by AfkForegroundService.state.collectAsState()
            val currentDisplayId = display?.displayId ?: Display.DEFAULT_DISPLAY

            MaterialTheme(colorScheme = darkColorScheme()) {
                DexDesktopScreen(
                    targetDisplayId = currentDisplayId,
                    appRepository = appRepository,
                    quickActions = quickActions,
                    afkState = afkState,
                    onExitDesktop = { finish() }
                )
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveDesktopMode()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enterImmersiveDesktopMode()
    }

    @Suppress("DEPRECATION")
    private fun enterImmersiveDesktopMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                )
        }
    }
}
