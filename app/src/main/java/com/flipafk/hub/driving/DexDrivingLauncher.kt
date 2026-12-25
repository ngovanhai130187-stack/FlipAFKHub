package com.flipafk.hub.driving

import android.content.Context
import com.flipafk.hub.dexb.DexbEngineManager
import com.flipafk.hub.dexb.DexbRemote

/** Mở màn lái xe trên màn rời từ điện thoại hoặc từ desktop của Pixdesk. */
object DexDrivingLauncher {

    val isDexRunning: Boolean get() = DexbRemote.isRunning

    /** [onResult] nhận `null` khi mở được, ngược lại là lý do. Luôn được gọi trên Main Thread. */
    fun open(context: Context, onResult: (String?) -> Unit = {}) {
        val app = context.applicationContext
        val started = isDexRunning && DexbEngineManager.get(app).launchOnDesktop(
            displayId = DexbRemote.desktopDisplayId,
            component = "${app.packageName}/${DexDrivingActivity::class.java.name}",
            fullscreen = true
        ) { result -> onResult(result.exceptionOrNull()?.let { it.message ?: "Không mở được lái xe trên màn rời." }) }
        if (!started) onResult("DeX chưa chạy. Hãy mở DeX trước.")
    }
}
