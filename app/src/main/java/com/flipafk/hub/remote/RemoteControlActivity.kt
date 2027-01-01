package com.flipafk.hub.remote

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.openOnSameDisplay
import com.flipafk.hub.ui.pixdesk.AppllamaTheme
import com.flipafk.hub.ui.pixdesk.PixdeskMaterialTheme
import com.flipafk.hub.ui.pixdesk.solid

/** Điều khiển TV và máy lạnh. Dùng được ở màn ngoài, màn trong và trên DeX. */
class RemoteControlActivity : ComponentActivity() {

    private lateinit var hub: RemoteHub
    private var selected: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hub = RemoteHub.get(this)
        val palette = AppllamaTheme.paletteFor(AppRepository(this).loadPixdeskSettings()).solid()
        val bars = if (palette.isDark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        setContent {
            PixdeskMaterialTheme(palette) { RemoteScreen(hub, onSelected = { selected = it }, onClose = ::finish) }
        }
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
        fun open(context: Context) = context.openOnSameDisplay(RemoteControlActivity::class.java)
    }
}
