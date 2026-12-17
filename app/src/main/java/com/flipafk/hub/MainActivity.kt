package com.flipafk.hub

import android.Manifest
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.flipafk.hub.cover.CoverActivity
import com.flipafk.hub.cover.CoverComposePresentation
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.dex.DexExternalPresentation
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.service.AfkForegroundService
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.ui.cover.CoverWorkspaceScreen
import com.flipafk.hub.ui.pixdesk.PixdeskApp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var appRepository: AppRepository
    private lateinit var quickActions: QuickActionsController
    private lateinit var displayManager: DisplayManager
    private val displayProfileState = mutableStateOf<DisplayProfile?>(null)
    private val forceInnerUiState = mutableStateOf(false)

    private var dexPresentation: DexExternalPresentation? = null
    private var coverPresentation: CoverComposePresentation? = null
    private var launchedDexDisplayId: Int? = null
    private var coverServiceStartedOnce = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refreshDisplayAndRouting()
        override fun onDisplayRemoved(displayId: Int) = refreshDisplayAndRouting()
        override fun onDisplayChanged(displayId: Int) = refreshDisplayAndRouting()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        forceInnerUiState.value = intent?.getBooleanExtra(EXTRA_FORCE_INNER, false) == true

        appRepository = AppRepository(applicationContext)
        quickActions = QuickActionsController(applicationContext)
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager

        refreshDisplayAndRouting()
        requestNotificationPermissionIfNeeded()

        lifecycleScope.launch {
            AfkForegroundService.state.collect { state ->
                applyWindowAfkFlags(
                    keepScreenOn = state.isRunning && !state.isPaused && state.keepScreenOn,
                    dimLevel = if (state.isRunning && !state.isPaused) state.dimLevel else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                )
            }
        }

        setContent {
            val profile = displayProfileState.value ?: DisplayProfile.from(this, resources.configuration)
            val forceInner = forceInnerUiState.value

            MaterialTheme(colorScheme = lightColorScheme()) {
                // Khi đang chạy trực tiếp trên màn ngoài Flex Window (Z Flip 5) -> tự động hiển thị Cover Workspace toàn diện!
                if (profile.isCompactCover && !forceInner) {
                    CoverWorkspaceScreen(
                        displayProfile = profile,
                        runningViaPresentation = false,
                        appRepository = appRepository,
                        quickActions = quickActions,
                        onExpandToInnerScreen = {
                            forceInnerUiState.value = true
                            routeToInnerDisplayIfNeeded(profile)
                        },
                        onKeepOnCoverScreen = { launchCoverWorkspacePreferred(profile) },
                        onLaunchExternalDex = {
                            val extId = profile.externalDisplayId
                            if (extId != null) {
                                dismissExternalPresentation()
                                CoverAppLauncher.launchDexDesktopOnDisplay(this, extId)
                            } else {
                                quickActions.openTvMirrorOrSmartView()
                            }
                        },
                        onCloseCoverMode = { forceInnerUiState.value = true }
                    )
                } else {
                    PixdeskApp(
                        displayProfile = profile,
                        appRepository = appRepository,
                        quickActions = quickActions,
                        onStartAfk = { sendServiceAction(AfkForegroundService.ACTION_START) },
                        onTogglePauseAfk = { sendServiceAction(AfkForegroundService.ACTION_TOGGLE_PAUSE) },
                        onStopAfk = { sendServiceAction(AfkForegroundService.ACTION_STOP) },
                        onSetWindowBrightness = { frac -> setWindowBrightness(frac) },
                        onLaunchDexDesktop = { targetId ->
                            dismissExternalPresentation()
                            CoverAppLauncher.launchDexDesktopOnDisplay(this, targetId)
                        },
                        onOpenCoverWorkspace = { launchCoverWorkspacePreferred(profile) },
                        onShowCoverPresentation = { showCoverPresentationFromActivity(profile) },
                        onSyncExternalDex = { dexConfig, batteryPct, tempC, apps ->
                            dexPresentation?.updateVisuals(dexConfig, batteryPct, tempC, apps)
                        },
                        onExternalCursorMove = { x, y ->
                            dexPresentation?.updateCursorPosition(x, y)
                        },
                        onExternalCursorClick = {
                            dexPresentation?.performCursorClick()
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra(EXTRA_FORCE_INNER)) {
            forceInnerUiState.value = intent.getBooleanExtra(EXTRA_FORCE_INNER, false)
        }
        refreshDisplayAndRouting()
    }

    override fun onStart() {
        super.onStart()
        displayManager.registerDisplayListener(displayListener, null)
        refreshDisplayAndRouting()
        ensureCoverKeepAliveServiceIfEnabled()
    }

    override fun onStop() {
        displayManager.unregisterDisplayListener(displayListener)
        dismissExternalPresentation()
        dismissCoverPresentation()
        super.onStop()
    }

    override fun onDestroy() {
        dismissExternalPresentation()
        dismissCoverPresentation()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val updated = DisplayProfile.from(this, newConfig)
        displayProfileState.value = updated
        // Khi người dùng gập máy chuyển sang màn ngoài Flex -> tự reset cờ forceInner để hiện Cover Workspace mượt mà!
        if (updated.isCompactCover) {
            forceInnerUiState.value = false
        }
    }

    /**
     * Đồng bộ trạng thái màn hình (Màn trong / Flex Window / Màn rời DeX):
     * 1. Khi cắm màn hình rời (Dell/HDMI/USB-C/TV): ưu tiên mở DexDesktopActivity lên màn rời.
     * 2. Khi phát hiện màn hình ngoài Flex Window đang bật: cập nhật CoverSessionStore để đồng bộ trạng thái tức thì.
     */
    private fun refreshDisplayAndRouting() {
        val profile = DisplayProfile.from(this, resources.configuration)
        displayProfileState.value = profile

        val settings = appRepository.loadPixdeskSettings()
        val extId = profile.externalDisplayId

        if (profile.hasExternalDexDisplay && extId != null && extId != Display.DEFAULT_DISPLAY && extId != profile.displayId) {
            if (settings.autoStartDesktopOnPlug && launchedDexDisplayId != extId) {
                dismissExternalPresentation()
                val activityStarted = CoverAppLauncher.launchDexDesktopOnDisplay(this, extId)
                if (activityStarted) {
                    launchedDexDisplayId = extId
                } else {
                    val extDisplay = displayManager.getDisplay(extId)
                    if (extDisplay != null && dexPresentation == null) {
                        runCatching {
                            dexPresentation = DexExternalPresentation(this, extDisplay).apply { show() }
                        }
                    }
                }
            }
        } else {
            launchedDexDisplayId = null
            dismissExternalPresentation()
        }
    }

    /**
     * Bật ForegroundService giữ phiên Cover Workspace khi tùy chọn ưu tiên màn ngoài đang bật.
     */
    private fun ensureCoverKeepAliveServiceIfEnabled() {
        val settings = appRepository.loadPixdeskSettings()
        val profile = displayProfileState.value ?: DisplayProfile.from(this, resources.configuration)
        if (!coverServiceStartedOnce && settings.autoMoveToCoverEnabled && (profile.isCompactCover || profile.hasCoverDisplay)) {
            coverServiceStartedOnce = true
            sendCoverServiceAction(CoverWorkspaceService.ACTION_START)
        }
    }

    /**
     * Ưu tiên mở toàn diện Cover Workspace (CoverActivity) trên màn hình ngoài Flex Window bằng launchDisplayId.
     * Nếu thiết bị chưa bật màn ngoài hoặc One UI hạn chế launch trực tiếp, mở CoverActivity an toàn kèm chẩn đoán rõ ràng.
     */
    private fun launchCoverWorkspacePreferred(profile: DisplayProfile) {
        sendCoverServiceAction(CoverWorkspaceService.ACTION_START)
        val coverId = profile.coverDisplayId

        if (coverId != null && coverId != Display.DEFAULT_DISPLAY && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(this, CoverActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val opts = ActivityOptions.makeBasic().apply { launchDisplayId = coverId }
            val launched = runCatching {
                startActivity(intent, opts.toBundle())
                true
            }.getOrDefault(false)

            if (launched) {
                CoverSessionStore.setSystemBlockMessage(null)
                Toast.makeText(this, "Đã mở Pixdesk Cover Workspace trên màn ngoài (#$coverId)", Toast.LENGTH_SHORT).show()
                return
            } else {
                CoverSessionStore.setSystemBlockMessage(
                    "One UI chặn đẩy trực tiếp Activity sang màn ngoài #$coverId. Hãy gập máy và mở Pixdesk từ Good Lock → MultiStar → Launcher Widget."
                )
            }
        } else if (!profile.isCompactCover) {
            CoverSessionStore.setSystemBlockMessage(
                "Chưa phát hiện màn hình ngoài Flex Window đang sáng (máy đang mở màn trong). Bạn đang xem trước Cover Workspace; hãy gập Z Flip 5 hoặc thêm Pixdesk vào Good Lock → MultiStar để mở thẳng ở màn ngoài."
            )
        }

        // Mở CoverActivity cục bộ để xem trước & cấu hình ngay lập tức (không bao giờ im lặng hoặc crash)
        runCatching {
            startActivity(Intent(this, CoverActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            })
        }
    }

    /**
     * Hiển thị CoverComposePresentation (Jetpack Compose trên android.app.Presentation) dùng trực tiếp token Activity
     * để đạt độ tương thích cao nhất trên Android / One UI.
     */
    private fun showCoverPresentationFromActivity(profile: DisplayProfile) {
        val coverId = profile.coverDisplayId
        val coverDisplay = coverId?.let { displayManager.getDisplay(it) }
        if (coverDisplay == null || coverDisplay.state == Display.STATE_OFF) {
            CoverSessionStore.setSystemBlockMessage(
                "Màn hình ngoài Flex Window hiện đang tắt nên Android chưa thể gắn Presentation. Hãy gập Z Flip 5 (hoặc bật chế độ xem trước màn ngoài) rồi thử lại."
            )
            Toast.makeText(this, "Màn ngoài đang tắt — gập máy hoặc mở từ MultiStar", Toast.LENGTH_LONG).show()
            return
        }

        dismissCoverPresentation()
        val shown = runCatching {
            val pres = CoverComposePresentation(
                hostContext = this,
                coverDisplay = coverDisplay,
                appRepository = appRepository,
                quickActions = quickActions,
                onExpandToInnerScreen = {
                    dismissCoverPresentation()
                    forceInnerUiState.value = true
                },
                onClosePresentation = { dismissCoverPresentation() }
            )
            pres.show()
            coverPresentation = pres
            CoverSessionStore.setSystemBlockMessage(null)
            CoverSessionStore.setServiceStatus(
                running = CoverSessionStore.state.value.isCoverServiceActive,
                coverDisplayId = coverDisplay.displayId,
                presentationShowing = true
            )
            true
        }.getOrElse { ex ->
            CoverSessionStore.setSystemBlockMessage(
                "Hệ thống chặn Presentation trực tiếp trên màn ngoài (${ex.javaClass.simpleName}). Dùng Good Lock → MultiStar → Launcher Widget để chạy ổn định nhất trên Z Flip 5."
            )
            false
        }

        if (shown) {
            Toast.makeText(this, "Đã hiển thị Cover Presentation trên màn ngoài Flex!", Toast.LENGTH_SHORT).show()
        } else {
            // Dự phòng thử qua CoverWorkspaceService
            sendCoverServiceAction(CoverWorkspaceService.ACTION_SHOW_PRESENTATION)
        }
    }

    private fun routeToInnerDisplayIfNeeded(profile: DisplayProfile) {
        if (profile.displayId != Display.DEFAULT_DISPLAY && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_FORCE_INNER, true)
            }
            val opts = ActivityOptions.makeBasic().apply { launchDisplayId = Display.DEFAULT_DISPLAY }
            runCatching { startActivity(intent, opts.toBundle()) }
        }
    }

    private fun dismissExternalPresentation() {
        runCatching { dexPresentation?.dismiss() }
        dexPresentation = null
    }

    private fun dismissCoverPresentation() {
        runCatching { coverPresentation?.dismiss() }
        coverPresentation = null
        CoverSessionStore.setServiceStatus(
            running = CoverSessionStore.state.value.isCoverServiceActive,
            coverDisplayId = displayProfileState.value?.coverDisplayId,
            presentationShowing = false
        )
    }

    private fun applyWindowAfkFlags(keepScreenOn: Boolean, dimLevel: Float) {
        if (keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        val lp = window.attributes
        if (lp.screenBrightness != dimLevel) {
            lp.screenBrightness = dimLevel
            window.attributes = lp
        }
    }

    private fun setWindowBrightness(fraction: Float) {
        val lp = window.attributes
        lp.screenBrightness = fraction.coerceIn(0.02f, 1.0f)
        window.attributes = lp
    }

    private fun sendServiceAction(action: String) {
        val intent = Intent(this, AfkForegroundService::class.java).setAction(action)
        runCatching {
            if (action == AfkForegroundService.ACTION_START && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(this, intent)
            } else {
                startService(intent)
            }
        }
    }

    private fun sendCoverServiceAction(action: String) {
        val intent = Intent(this, CoverWorkspaceService::class.java).setAction(action)
        runCatching {
            if (action != CoverWorkspaceService.ACTION_STOP && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(this, intent)
            } else {
                startService(intent)
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    companion object {
        const val EXTRA_FORCE_INNER = "extra_force_inner"
    }
}
