package com.flipafk.hub.cover

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.view.Display
import androidx.core.content.ContextCompat
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.dexb.DexbEngineManager
import com.flipafk.hub.dexb.DexbRemote
import com.flipafk.hub.model.DisplayProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Quyết định một lần bấm Home trên màn ngoài đưa về Pixdesk hay để nguyên màn ngoài của Samsung. */
internal class HomePressPolicy {
    private var lastPressMs = Long.MIN_VALUE / 2

    enum class Action { RETURN_TO_PIXDESK, STAY_ON_SAMSUNG, SAME_PRESS }

    /** Bấm Home lần hai trong [DOUBLE_PRESS_MS] là muốn ra màn ngoài của Samsung. */
    fun onPress(nowMs: Long): Action {
        val gap = nowMs - lastPressMs
        // Android có thể báo một lần bấm nhiều lần.
        if (gap < SAME_PRESS_MS) return Action.SAME_PRESS
        lastPressMs = nowMs
        return if (gap > DOUBLE_PRESS_MS) Action.RETURN_TO_PIXDESK else Action.STAY_ON_SAMSUNG
    }

    /** Lần bấm vừa rồi đã được xử lý bằng tín hiệu khác. */
    fun handledRecently(nowMs: Long): Boolean = nowMs - lastPressMs < DOUBLE_PRESS_MS

    companion object {
        const val SAME_PRESS_MS = 350L
        const val DOUBLE_PRESS_MS = 2_500L
    }
}

/** Khi máy gập, nút Home trên màn ngoài về trang chính của Pixdesk thay vì màn ngoài mặc định của Samsung. */
object CoverHomeGuard {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val policy = HomePressPolicy()
    private var started = false
    private var returnJob: Job? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getStringExtra("reason") != "homekey") return
            if (SystemClock.elapsedRealtime() - DexbRemote.lastHomeSentMs < REMOTE_HOME_MS) return
            when (policy.onPress(SystemClock.elapsedRealtime())) {
                HomePressPolicy.Action.RETURN_TO_PIXDESK -> returnToPixdesk(context.applicationContext)
                HomePressPolicy.Action.STAY_ON_SAMSUNG -> returnJob?.cancel()
                HomePressPolicy.Action.SAME_PRESS -> Unit
            }
        }
    }

    /** Gọi trên main thread; chỉ đăng ký một lần cho cả tiến trình. */
    fun start(context: Context) {
        if (started) return
        started = true
        runCatching {
            ContextCompat.registerReceiver(
                context.applicationContext, receiver,
                IntentFilter(@Suppress("DEPRECATION") Intent.ACTION_CLOSE_SYSTEM_DIALOGS),
                ContextCompat.RECEIVER_EXPORTED
            )
        }.onFailure { started = false }
    }

    /**
     * Người dùng vừa rời Pixdesk trên màn ngoài. Dự phòng cho bản One UI không báo nút Home:
     * nếu không có ứng dụng nào khác hiện lên thì đó là nút Home.
     */
    fun onUserLeftCover(context: Context) {
        val app = context.applicationContext
        scope.launch {
            delay(900L)
            val now = SystemClock.elapsedRealtime()
            if (policy.handledRecently(now) || DexbEngineManager.get(app).isPixdeskVisible) return@launch
            val coverId = foldedCoverId(app) ?: return@launch
            if (System.currentTimeMillis() - CoverSessionStore.state.value.lastCoverUserAppLaunchMs < APP_OPENING_MS) return@launch
            val userApp = withContext(Dispatchers.IO) { CoverTaskGuard.isUserAppOnCover(app, coverId) }
            if (userApp != false) return@launch
            if (policy.onPress(SystemClock.elapsedRealtime()) == HomePressPolicy.Action.RETURN_TO_PIXDESK) returnToPixdesk(app)
        }
    }

    private fun returnToPixdesk(app: Context) {
        returnJob?.cancel()
        returnJob = scope.launch {
            if (!AppRepository.settingsFlow.value.pixdeskEnabled) return@launch
            delay(450L)
            val engine = DexbEngineManager.get(app)
            // Pixdesk vẫn đang hiện: Home vừa rồi thuộc về màn rời, không phải điện thoại.
            if (engine.isPixdeskVisible) return@launch
            val coverId = foldedCoverId(app) ?: return@launch
            engine.dismissControl()
            CoverSessionStore.clearCoverUserAppLaunch()
            CoverSessionStore.returnToHomePage()
            CoverTaskGuard.bringCoverLauncherToFront(app, coverId)
            // Android có thể chặn ứng dụng tự mở lại ngay sau khi bấm Home; bộ điều khiển thì không bị chặn.
            delay(800L)
            if (!engine.isPixdeskVisible) WirelessAdbEngine.launchCoverActivityOnDisplayAsync(coverId)
        }
    }

    /** Id màn ngoài khi máy đang gập, mở khóa và màn ngoài đang sáng. */
    private fun foldedCoverId(app: Context): Int? {
        if (app.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return null
        val displays = app.getSystemService(DisplayManager::class.java).displays
        if (displays.any { it.displayId == Display.DEFAULT_DISPLAY && it.state == Display.STATE_ON }) return null
        return displays.firstOrNull { it.state == Display.STATE_ON && DisplayProfile.isBuiltInCoverDisplay(it) }?.displayId
    }

    private const val REMOTE_HOME_MS = 1_500L
    private const val APP_OPENING_MS = 3_000L
}
