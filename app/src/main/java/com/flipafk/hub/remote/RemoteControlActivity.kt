package com.flipafk.hub.remote

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.app.Activity
import android.app.ActivityOptions
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

/** Điều khiển TV và máy lạnh. Dùng được ở màn ngoài, màn trong và trên DeX. */
class RemoteControlActivity : ComponentActivity() {

    private lateinit var hub: RemoteHub
    private var selected: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hub = RemoteHub.get(this)
        enableEdgeToEdge()
        setContent { RemoteScreen(hub, onSelected = { selected = it }, onClose = ::finish) }
    }

    override fun onStart() {
        super.onStart()
        if (selected.isNotEmpty()) hub.connect(selected)
    }

    override fun onStop() {
        // Rời màn này thì thả kết nối, để TV không thấy hai điều khiển và máy đỡ tốn pin.
        if (!isChangingConfigurations) hub.disconnect()
        super.onStop()
    }

    /** Nút âm lượng cứng của điện thoại chỉnh âm lượng TV khi đang nối. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val key = when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> TvKey.VOLUME_UP
            KeyEvent.KEYCODE_VOLUME_DOWN -> TvKey.VOLUME_DOWN
            else -> null
        }
        if (key == null || hub.link.value != LinkState.Ready) return super.onKeyDown(keyCode, event)
        hub.command(selected) { it.key(key) }
        return true
    }

    companion object {
        /** Mở ở đúng màn mà người dùng đang chạm: màn ngoài khi gập, màn trong khi mở. */
        fun open(context: Context) {
            val display = context.activity()?.let {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) it.display?.displayId else null
            } ?: Display.DEFAULT_DISPLAY
            context.startActivity(
                Intent(context, RemoteControlActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle()
            )
        }

        private tailrec fun Context.activity(): Activity? = when (this) {
            is Activity -> this
            is ContextWrapper -> baseContext.activity()
            else -> null
        }
    }
}
