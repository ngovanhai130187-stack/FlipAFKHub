package com.flipafk.hub

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.os.Process
import com.flipafk.hub.log.AppJournal
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity

/** Chỉ lo phần nhật ký: lần văng, lý do bị đóng và màn nào được mở ở đâu. */
class PixdeskApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        // Bộ điều khiển chạy dưới quyền shell, không có thư mục dữ liệu của ứng dụng.
        if (Process.myUid() == Process.SHELL_UID) return
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { AppJournal.saveCrash(this, thread, error) }
            system?.uncaughtException(thread, error)
        }
        AppJournal.onProcessStart(this, BuildConfig.VERSION_NAME)
        registerActivityLifecycleCallbacks(ScreenJournal)
    }

    private object ScreenJournal : ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            if (savedInstanceState != null) return
            val name = AppJournal.screenName(activity.javaClass.name) ?: return
            val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) runCatching { activity.display?.displayId }.getOrNull() else null
            val place = when (display) {
                null -> ""
                0 -> "Trên màn chính của điện thoại"
                1 -> "Trên màn ngoài"
                else -> "Trên màn rời #$display"
            }
            AppJournal.add(activity, "Màn hình", DiagnosticSeverity.INFO, "Mở $name", place)
        }

        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}
