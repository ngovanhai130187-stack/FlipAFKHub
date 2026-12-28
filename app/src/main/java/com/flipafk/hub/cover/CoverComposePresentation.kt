package com.flipafk.hub.cover

import android.app.Presentation
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.OrientationEventListener
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemAutoRotate
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.ui.cover.CoverWorkspaceScreen
import com.flipafk.hub.ui.cover.useRotationAwareFling
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Presentation chuyên biệt hỗ trợ Jetpack Compose trên màn hình ngoài (Flex Window) của Galaxy Z Flip 5:
 * Quản lý đầy đủ LifecycleOwner, ViewModelStoreOwner và SavedStateRegistryOwner để Compose hoạt động
 * ổn định, không crash và giải phóng bộ nhớ sạch khi đóng.
 */
class CoverComposePresentation(
    private val hostContext: Context,
    private val coverDisplay: Display,
    private val appRepository: AppRepository,
    private val quickActions: QuickActionsController,
    private val useOverlayWindowType: Boolean = false,
    private val onExpandToInnerScreen: () -> Unit,
    private val onClosePresentation: () -> Unit
) : Presentation(hostContext, coverDisplay),
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val fallbackRotationState = mutableIntStateOf(0)
    private var autoRotateSensorEnabled = true
    private var manualRotationDeg = 0
    private var lastSensorDeg = 0
    private var lastSensorUpdateMs = 0L
    private var orientationListener: OrientationEventListener? = null
    private var rotationPolicyJob: Job? = null
    private var destroyed = false

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    init {
        // Phải đặt TYPE_APPLICATION_OVERLAY TRƯỚC khi show() được gọi từ Service trên Android 8+!
        if (useOverlayWindowType && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Settings.canDrawOverlays(hostContext)) {
            window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        }
    }

    private fun applyOrientationPolicy(autoSensor: Boolean, manualDegrees: Int) {
        autoRotateSensorEnabled = autoSensor
        manualRotationDeg = manualDegrees
        if (autoSensor) {
            runCatching { orientationListener?.enable() }
            mainHandler.post { updateUiRotation() }
        } else {
            runCatching { orientationListener?.disable() }
            mainHandler.post { updateUiRotation() }
        }
    }

    private fun updateUiRotation() {
        fallbackRotationState.intValue = CoverScreenRotator.uiRotation(if (autoRotateSensorEnabled) lastSensorDeg else manualRotationDeg, coverDisplay)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        savedStateController.performAttach()
        savedStateController.performRestore(savedInstanceState)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        val initSettings = appRepository.loadPixdeskSettings()
        autoRotateSensorEnabled = initSettings.coverAutoRotateEnabled
        orientationListener = object : OrientationEventListener(hostContext) {
            override fun onOrientationChanged(orientation: Int) {
                if (!autoRotateSensorEnabled || orientation == ORIENTATION_UNKNOWN) return
                val now = System.currentTimeMillis()
                if (now - lastSensorUpdateMs < 220L) return
                val snapped = when {
                    orientation >= 330 || orientation <= 30 -> 0
                    orientation in 60..120 -> 270
                    orientation in 150..210 -> 180
                    orientation in 240..300 -> 90
                    else -> lastSensorDeg
                }
                if (snapped != lastSensorDeg) {
                    lastSensorDeg = snapped
                    lastSensorUpdateMs = now
                    mainHandler.post { updateUiRotation() }
                }
            }
        }

        val displayCtx = hostContext.createDisplayContext(coverDisplay)
        val profile = DisplayProfile.from(displayCtx, displayCtx.resources.configuration)

        useRotationAwareFling()
        val composeView = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setViewTreeLifecycleOwner(this@CoverComposePresentation)
            setViewTreeViewModelStoreOwner(this@CoverComposePresentation)
            setViewTreeSavedStateRegistryOwner(this@CoverComposePresentation)
            setContent {
                MaterialTheme(colorScheme = lightColorScheme()) {
                    CoverWorkspaceScreen(
                        displayProfile = profile,
                        runningViaPresentation = true,
                        appRepository = appRepository,
                        quickActions = quickActions,
                        fallbackRotationDegrees = fallbackRotationState.intValue,
                        onCoverRotationChanged = { autoSensor, degrees -> applyOrientationPolicy(autoSensor, degrees) },
                        onExpandToInnerScreen = onExpandToInnerScreen,
                        onKeepOnCoverScreen = { /* Đang chạy trực tiếp trên Cover Presentation */ },
                        onLaunchExternalDex = {
                            val dexb = com.flipafk.hub.dexb.DexbEngineManager.get(hostContext)
                            val extId = dexb.uiState.value.selectedDisplayId.takeIf { it > 0 }
                                ?: profile.externalDisplayId
                            if (dexb.isReady && extId != null && extId > 0) {
                                dexb.toggleDesktop(extId)
                            } else {
                                com.flipafk.hub.data.CoverTvCastManager.triggerSmartViewStrictlyOnCover(
                                    context = hostContext,
                                    quickActions = quickActions,
                                    coverDisplayId = coverDisplay.displayId,
                                    preferQuickTile = false
                                )
                            }
                        },
                        onAppLaunched = {
                            // Giữ Presentation thêm 260ms để ứng dụng vừa mở vẽ xong khung hình đầu tiên -> 0 chớp/lắc về màn mặc định!
                            mainHandler.postDelayed({ onClosePresentation() }, 260L)
                        },
                        onCloseCoverMode = onClosePresentation
                    )
                }
            }
        }

        window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(this)
            decor.setViewTreeViewModelStoreOwner(this)
            decor.setViewTreeSavedStateRegistryOwner(this)
        }

        // Đóng khung hình vuông vức an toàn trên Màn hình ngoài Flex Window — KHÔNG tràn vào góc trái camera & thanh điều hướng!
        @Suppress("DEPRECATION")
        runCatching {
            window?.let { w ->
                w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))
                w.statusBarColor = android.graphics.Color.BLACK
                w.navigationBarColor = android.graphics.Color.BLACK
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    w.isNavigationBarContrastEnforced = false
                    w.isStatusBarContrastEnforced = false
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    w.attributes = w.attributes.apply {
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    w.setDecorFitsSystemWindows(true)
                    w.insetsController?.let { c ->
                        c.hide(WindowInsets.Type.statusBars())
                        c.show(WindowInsets.Type.navigationBars())
                        c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    }
                }
            }
        }

        setContentView(composeView)
    }

    override fun onStart() {
        super.onStart()
        if (!destroyed) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
            SystemAutoRotate.start(hostContext)
            rotationPolicyJob?.cancel()
            rotationPolicyJob = lifecycleScope.launch {
                launch { CoverScreenRotator.handles.collect { updateUiRotation() } }
                SystemAutoRotate.coverPolicyFlow.collect { applyOrientationPolicy(it.autoSensor, it.manualDegrees) }
            }
        }
    }

    override fun onStop() {
        rotationPolicyJob?.cancel()
        runCatching { orientationListener?.disable() }
        if (!destroyed && lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
        super.onStop()
    }

    override fun dismiss() {
        runCatching { orientationListener?.disable() }
        mainHandler.removeCallbacksAndMessages(null)
        super.dismiss()
        if (!destroyed) {
            destroyed = true
            if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.CREATED)) {
                lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            }
            store.clear()
        }
    }
}
