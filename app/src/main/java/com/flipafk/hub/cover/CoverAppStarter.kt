package com.flipafk.hub.cover

import android.app.Activity
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Display
import android.widget.Toast
import com.flipafk.hub.R
import com.flipafk.hub.data.AccessibilityGuardManager
import com.flipafk.hub.data.BankingAppCompat
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.WirelessAdbEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Mở app trên màn ngoài: mỗi lần chạm chỉ gửi một lệnh mở, sau đó xem app thật sự nằm ở đâu và chỉ sửa khi nó chưa lên.
 * Không bao giờ buộc dừng app để mở lại, vì đó là lúc màn hình giật và app mất trạng thái.
 */
object CoverAppStarter {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Khoảng nghỉ trước mỗi lần xem lại. Lần đầu đủ để app khởi động nguội có cửa sổ chờ. */
    private val CHECK_DELAYS_MS = longArrayOf(450L, 450L, 700L, 900L)
    private const val NO_SHELL_CHECK_MS = 1_800L
    private const val ALLOW_LIST_SETTLE_MS = 120L
    private const val ALLOW_LIST_RETRY_MS = 60_000L

    @Volatile private var job: Job? = null
    @Volatile private var startingPackage: String? = null
    @Volatile private var allowListFailedAtMs = 0L

    /** Đang mở và theo dõi [packageName]; nơi khác không được mở chồng thêm. */
    fun isStarting(packageName: String): Boolean = job?.isActive == true && startingPackage == packageName

    /** Người dùng đã đi nơi khác: thôi theo dõi để không kéo app cũ trở lại. */
    fun cancel() {
        job?.cancel()
    }

    /** Thêm mọi app vào danh sách cho phép từ trước, để lúc chạm không phải chờ. */
    fun prepareAllowListAsync(context: Context) {
        val ctx = context.applicationContext
        scope.launch(Dispatchers.IO) { syncAllowList(ctx, null) }
    }

    fun start(context: Context, launchIntent: Intent, component: ComponentName?, packageName: String, coverDisplayId: Int) {
        job?.cancel()
        startingPackage = packageName
        CoverSessionStore.recordCoverUserAppLaunch(packageName)
        val appCtx = context.applicationContext
        job = scope.launch {
            val allowed = CoverAllowList.isKnownAllowed(packageName) ||
                withContext(Dispatchers.IO) { syncAllowList(appCtx, packageName) }
            val shellReady = WirelessAdbEngine.isConnected()
            // App chưa được phép mà mở thẳng sẽ bị One UI chặn; lệnh shell thì không bị.
            val started = if (!allowed && shellReady && component != null) {
                withContext(Dispatchers.IO) { startViaShell(component, coverDisplayId) }
            } else {
                startDirect(context, launchIntent, component, coverDisplayId)
            }
            if (shellReady) {
                watch(appCtx, component, packageName, coverDisplayId)
            } else {
                delay(if (started) NO_SHELL_CHECK_MS else 0L)
                if (!started || pixdeskStillFocused(coverDisplayId)) {
                    reportFailure(appCtx, packageName, "Samsung chặn app này ở màn ngoài. Hãy ghép nối Gỡ lỗi không dây một lần trong Pixdesk để mở được.")
                }
            }
        }
    }

    private suspend fun syncAllowList(ctx: Context, packageName: String?): Boolean {
        val privileged = WirelessAdbEngine.isConnected() || AccessibilityGuardManager.hasSecureSettingsPrivilege(ctx)
        if (!privileged) return false
        if (packageName != null && System.currentTimeMillis() - allowListFailedAtMs < ALLOW_LIST_RETRY_MS) return false
        val ok = runCatching { CoverAllowList.sync(ctx, packageName) }.getOrDefault(false)
        allowListFailedAtMs = if (ok) 0L else System.currentTimeMillis()
        // Hệ thống nạp danh sách mới sau khi nhận được thay đổi.
        if (ok && packageName != null) delay(ALLOW_LIST_SETTLE_MS)
        return ok
    }

    private fun startDirect(context: Context, intent: Intent, component: ComponentName?, coverDisplayId: Int): Boolean {
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        val host = CoverAppLauncher.launchContextFor(context, coverDisplayId)
        val options = ActivityOptions.makeCustomAnimation(host, R.anim.cover_app_open, R.anim.cover_app_hold)
            .setLaunchDisplayId(coverDisplayId)
            .toBundle()
        if (runCatching { host.startActivity(intent, options) }.isSuccess) return true
        if (component == null) return false
        val launcherApps = host.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
        return runCatching { launcherApps.startMainActivity(component, Process.myUserHandle(), null, options) }.isSuccess
    }

    private fun startViaShell(component: ComponentName, coverDisplayId: Int): Boolean =
        WirelessAdbEngine.execShell(
            "am start --user 0 --display $coverDisplayId --windowingMode 1 -a android.intent.action.MAIN " +
                "-c android.intent.category.LAUNCHER -f 0x10200000 -n '${component.flattenToString()}'"
        )?.contains("Error") == false

    private suspend fun watch(ctx: Context, component: ComponentName?, packageName: String, coverDisplayId: Int) {
        var moved = false
        var reopened = false
        for ((index, wait) in CHECK_DELAYS_MS.withIndex()) {
            delay(wait)
            if (!isCoverOn(ctx, coverDisplayId)) return
            val location = withContext(Dispatchers.IO) {
                WirelessAdbEngine.execShell(CoverTaskProbe.DUMP_COMMAND)?.takeIf { it.isNotBlank() }?.let { dump ->
                    CoverTaskProbe.locate(dump, packageName, coverDisplayId) {
                        it == ctx.packageName || BankingAppCompat.isSystemOrSettingsPackage(it)
                    }
                }
            }
            when (location) {
                // Không đọc được trạng thái thì không đoán: mở lại lúc này có thể làm giật app đang chạy tốt.
                null, CoverAppLocation.OnCover, is CoverAppLocation.HandedOver -> return
                is CoverAppLocation.OnOtherDisplay -> if (!moved) {
                    moved = true
                    withContext(Dispatchers.IO) {
                        WirelessAdbEngine.execShell("am display move-stack ${location.rootTaskId} $coverDisplayId")
                    }
                } else if (!reopened && component != null) {
                    reopened = true
                    withContext(Dispatchers.IO) { startViaShell(component, coverDisplayId) }
                }
                CoverAppLocation.Missing -> if (index > 0 && !reopened && component != null) {
                    reopened = true
                    withContext(Dispatchers.IO) { startViaShell(component, coverDisplayId) }
                }
            }
        }
        reportFailure(ctx, packageName, "App này không chịu chạy ở màn ngoài. Hãy thử chạm lại, hoặc mở máy để dùng.")
    }

    private fun isCoverOn(ctx: Context, coverDisplayId: Int): Boolean =
        (ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
            .getDisplay(coverDisplayId)?.state == Display.STATE_ON

    private fun pixdeskStillFocused(coverDisplayId: Int): Boolean {
        val activity: Activity = CoverAppLauncher.getForegroundActivity() ?: return false
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            runCatching { activity.display?.displayId }.getOrNull() == coverDisplayId &&
            activity.hasWindowFocus()
    }

    private fun reportFailure(ctx: Context, packageName: String, reason: String) {
        val label = runCatching {
            ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(packageName, 0)).toString()
        }.getOrDefault(packageName)
        val message = "$label: $reason"
        CoverSessionStore.clearCoverUserAppLaunch()
        CoverSessionStore.closeSession(packageName)
        CoverSessionStore.setSystemBlockMessage(message)
        mainHandler.post { Toast.makeText(ctx, message, Toast.LENGTH_LONG).show() }
    }
}
