package com.flipafk.hub.dexb

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.flipafk.hub.data.AccessibilityGuardManager
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.driving.DexDrivingActivity
import com.flipafk.hub.driving.DexDrivingLauncher
import com.flipafk.hub.driving.DrivingHudOverlayController
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.ui.ai.DexLilyActivity

/** Lúc DeX chạy: ứng dụng, Lái xe và Lily chỉ chạy trên màn rời, điện thoại chỉ làm điều khiển. */
object DexOnly {

    /** [hostDisplayId] là màn đang hiện Pixdesk; Pixdesk mở ngay trên desktop thì không có gì để chuyển. */
    fun applies(enabled: Boolean, desktopDisplayId: Int, hostDisplayId: Int): Boolean =
        enabled && desktopDisplayId > 0 && hostDisplayId != desktopDisplayId

    /** Mở [app] trên màn rời thay cho điện thoại. `false` là nơi gọi cứ mở như thường. */
    fun launch(context: Context, app: AppItem, hostDisplayId: Int): Boolean {
        val settings = AppRepository.settingsFlow.value
        val desktop = if (DexbRemote.isRunning) DexbRemote.desktopDisplayId else 0
        if (!applies(settings.dexOnlyMode, desktop, hostDisplayId)) return false
        // Ngân hàng, ví và game chống can thiệp thường tự thoát trên màn rời.
        if (AccessibilityGuardManager.shouldProtectPackage(context, app.packageName)) return false
        CoverAppLauncher.launchAppOnExternalDisplay(
            context = context,
            packageName = app.packageName,
            externalDisplayId = desktop,
            placement = if (settings.floatingWindowsEnabled) DexWindowPlacement.FLOATING else DexWindowPlacement.FULLSCREEN,
            activityName = app.activityName
        ) { result ->
            if (result.launched && result.landedOnTargetDisplay) DexbEngineManager.get(context).requestControl()
            else Toast.makeText(context, result.message ?: "Không mở được ${app.label} trên DeX.", Toast.LENGTH_LONG).show()
        }
        return true
    }

    /** Lái xe hoặc Lily: trên màn rời khi DeX chạy, ngược lại ngay tại màn đang dùng. */
    fun openFeature(context: Context, activity: Class<*>, onResult: (String?) -> Unit) {
        DexDrivingLauncher.open(context, activity, fullscreen = activity == DexDrivingActivity::class.java) { error ->
            // Lớp chỉ đường nổi của điện thoại thừa ra khi màn lái xe đã nằm trên màn rời.
            if (error == null && activity == DexDrivingActivity::class.java) DrivingHudOverlayController.stop()
            onResult(error)
        }
    }
}

/**
 * Chuyển trang Lái xe hoặc Lily đang mở ở điện thoại sang màn rời khi DeX chạy.
 * Trả về `true` trong lúc chuyển, để điện thoại không dựng trang đó song song. Không chuyển được thì trang vẫn ở điện thoại.
 */
@Composable
fun rememberMovesToDex(open: Boolean, driving: Boolean, hostDisplayId: Int, onMoved: () -> Unit): Boolean {
    val context = LocalContext.current
    val engine = remember(context) { DexbEngineManager.get(context) }
    val dex by engine.uiState.collectAsState()
    val settings by AppRepository.settingsFlow.collectAsState()
    val latestOnMoved by rememberUpdatedState(onMoved)
    var failed by remember(open, dex.desktopDisplayId) { mutableStateOf(false) }
    val moving = open && !failed && DexOnly.applies(settings.dexOnlyMode, dex.desktopDisplayId, hostDisplayId)
    LaunchedEffect(moving) {
        if (!moving) return@LaunchedEffect
        val activity = if (driving) DexDrivingActivity::class.java else DexLilyActivity::class.java
        DexOnly.openFeature(context, activity) { error ->
            if (error == null) {
                latestOnMoved()
                engine.requestControl()
            } else {
                failed = true
                Toast.makeText(context, error, Toast.LENGTH_LONG).show()
            }
        }
    }
    return moving
}
