package vn.chrelay.dexbpersonal2.feature.dex.data

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build

/**
 * Giữ Wi-Fi ở chế độ độ trễ thấp khi đang phát DeX lên TV không dây: Android ngừng tiết kiệm pin Wi-Fi và bớt quét mạng,
 * hai việc làm luồng hình khựng lại từng nhịp. Android chỉ áp dụng khi Pixdesk đang hiện và màn điện thoại đang sáng.
 */
internal class WifiStreamLock(private val context: Context) {

    private var lock: WifiManager.WifiLock? = null

    fun hold(streaming: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            if (streaming) {
                if (lock != null) return
                val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
                lock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "pixdesk:dex-tv").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            } else {
                lock?.release()
                lock = null
            }
        }
    }
}
