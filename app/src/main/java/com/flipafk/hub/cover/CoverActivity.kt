package com.flipafk.hub.cover

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateOf
import com.flipafk.hub.MainActivity
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.ui.cover.CoverWorkspaceScreen

/**
 * Activity chuyên biệt chạy toàn diện trên Màn hình ngoài (Flex Window 720x748) của Galaxy Z Flip 5:
 * - Có taskAffinity riêng (".cover_workspace"), launchMode="singleTask", resizeableActivity="true"
 * - Không bị hủy/mất trạng thái khi gập/mở nhờ configChanges + CoverSessionStore dùng chung
 * - Hỗ trợ chuyển linh hoạt giữa Tiếp tục trên màn ngoài ↔ Mở rộng sang màn trong / Màn rời DeX
 */
class CoverActivity : ComponentActivity() {

    private lateinit var appRepository: AppRepository
    private lateinit var quickActions: QuickActionsController
    private lateinit var displayManager: DisplayManager
    private val displayProfileState = mutableStateOf<DisplayProfile?>(null)

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refreshProfile()
        override fun onDisplayRemoved(displayId: Int) = refreshProfile()
        override fun onDisplayChanged(displayId: Int) = refreshProfile()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        appRepository = AppRepository(applicationContext)
        quickActions = QuickActionsController(applicationContext)
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        refreshProfile()

        setContent {
            val profile = displayProfileState.value ?: DisplayProfile.from(this, resources.configuration)

            MaterialTheme(colorScheme = lightColorScheme()) {
                CoverWorkspaceScreen(
                    displayProfile = profile,
                    runningViaPresentation = false,
                    appRepository = appRepository,
                    quickActions = quickActions,
                    onExpandToInnerScreen = { expandToInnerScreen() },
                    onKeepOnCoverScreen = { routeToCoverIfAvailable(profile) },
                    onLaunchExternalDex = {
                        val extId = profile.externalDisplayId
                        if (extId != null && extId != Display.DEFAULT_DISPLAY) {
                            val svcIntent = Intent(this, com.flipafk.hub.service.CoverWorkspaceService::class.java)
                                .setAction(com.flipafk.hub.service.CoverWorkspaceService.ACTION_SHOW_DEX_PRESENTATION)
                            runCatching {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svcIntent) else startService(svcIntent)
                            }
                            Toast.makeText(this, "Đang xuất DeX lên màn hình rời #$extId", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, "DeX chỉ chạy khi kết nối màn hình rời hoặc chiếu TV — đang mở Smart View", Toast.LENGTH_LONG).show()
                            quickActions.openTvMirrorOrSmartView()
                        }
                    },
                    onCloseCoverMode = { finish() }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        displayManager.registerDisplayListener(displayListener, null)
        refreshProfile()
    }

    override fun onStop() {
        displayManager.unregisterDisplayListener(displayListener)
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        displayProfileState.value = DisplayProfile.from(this, newConfig)
    }

    private fun refreshProfile() {
        displayProfileState.value = DisplayProfile.from(this, resources.configuration)
    }

    private fun expandToInnerScreen() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_FORCE_INNER, true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val opts = ActivityOptions.makeBasic().apply { launchDisplayId = Display.DEFAULT_DISPLAY }
            runCatching { startActivity(intent, opts.toBundle()) }
        } else {
            runCatching { startActivity(intent) }
        }
    }

    private fun routeToCoverIfAvailable(profile: DisplayProfile) {
        val coverId = profile.coverDisplayId ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && coverId != profile.displayId) {
            val intent = Intent(this, CoverActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val opts = ActivityOptions.makeBasic().apply { launchDisplayId = coverId }
            runCatching { startActivity(intent, opts.toBundle()) }
        }
    }
}
