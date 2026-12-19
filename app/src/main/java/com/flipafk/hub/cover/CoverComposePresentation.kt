package com.flipafk.hub.cover

import android.app.Presentation
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.WindowManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.ui.cover.CoverWorkspaceScreen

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        savedStateController.performAttach()
        savedStateController.performRestore(savedInstanceState)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        val displayCtx = hostContext.createDisplayContext(coverDisplay)
        val profile = DisplayProfile.from(displayCtx, displayCtx.resources.configuration)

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
                        onExpandToInnerScreen = onExpandToInnerScreen,
                        onKeepOnCoverScreen = { /* Đang chạy trực tiếp trên Cover Presentation */ },
                        onLaunchExternalDex = {
                            val extId = profile.externalDisplayId
                            if (extId != null) {
                                CoverAppLauncher.launchDexDesktopOnDisplay(hostContext, extId)
                            } else {
                                quickActions.openTvMirrorOrSmartView()
                            }
                        },
                        onAppLaunched = { onClosePresentation() },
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

        setContentView(composeView)
    }

    override fun onStart() {
        super.onStart()
        if (!destroyed) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
    }

    override fun onStop() {
        if (!destroyed && lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
        super.onStop()
    }

    override fun dismiss() {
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
