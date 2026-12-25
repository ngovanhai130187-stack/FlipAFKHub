package com.flipafk.hub.data

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.telecom.TelecomManager
import android.widget.Toast
import com.flipafk.hub.model.WindowSessionCard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Đóng thật các ứng dụng trong màn Đa nhiệm.
 *
 * Android 14+ không cho ứng dụng thường dừng tiến trình của ứng dụng khác, nên việc đóng thật
 * phải đi qua Gỡ lỗi Wi-Fi (`am force-stop`). Khi chưa kết nối, giao diện chỉ được hứa "Xóa danh sách".
 * Thẻ chỉ biến mất khi ứng dụng đã dừng; ứng dụng không đóng được vẫn giữ thẻ.
 */
object SessionCloser {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val busy = AtomicBoolean(false)

    fun closeAllLabel(adbConnected: Boolean): String =
        if (adbConnected) "Đóng tất cả" else "Xóa danh sách"

    fun closeOneLabel(adbConnected: Boolean): String =
        if (adbConnected) "Đóng ứng dụng" else "Bỏ khỏi danh sách"

    fun closeAll(context: Context, adbConnected: Boolean) {
        if (adbConnected) {
            forceStop(context, CoverSessionStore.state.value.sessions)
        } else {
            CoverSessionStore.closeAllSessions()
        }
    }

    fun closeOne(context: Context, packageName: String, adbConnected: Boolean) {
        val card = CoverSessionStore.state.value.sessions.firstOrNull { it.packageName == packageName } ?: return
        if (adbConnected) {
            forceStop(context, listOf(card))
        } else {
            CoverSessionStore.closeSession(packageName)
        }
    }

    private fun forceStop(context: Context, cards: List<WindowSessionCard>) {
        if (!busy.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        scope.launch {
            try {
                val message = forceStopCards(appContext, cards)
                if (message.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
                    }
                }
            } finally {
                busy.set(false)
            }
        }
    }

    /**
     * Buộc dừng từng ứng dụng, bỏ thẻ của ứng dụng đã dừng thật và trả về câu tóm tắt kết quả.
     * Có gọi shell nên phải chạy ngoài Main Thread.
     */
    fun forceStopCards(context: Context, cards: List<WindowSessionCard>): String {
        val protectedPackages = findProtectedPackages(context)
        val kept = mutableListOf<String>()
        val failed = mutableListOf<String>()
        var closed = 0
        cards.forEach { card ->
            when {
                // Pixdesk không tự dừng chính mình, chỉ bỏ thẻ.
                card.packageName == context.packageName ->
                    CoverSessionStore.closeSession(card.packageName)
                card.packageName in protectedPackages -> kept += card.label
                WirelessAdbEngine.forceStopPackage(card.packageName) -> {
                    CoverSessionStore.closeSession(card.packageName)
                    closed++
                }
                else -> failed += card.label
            }
        }
        return buildList {
            if (closed > 0) add("Đã đóng $closed ứng dụng")
            if (kept.isNotEmpty()) add("Giữ lại ứng dụng hệ thống: ${kept.joinToString()}")
            if (failed.isNotEmpty()) add("Chưa đóng được: ${failed.joinToString()}")
        }.joinToString(". ")
    }

    /** Dừng các ứng dụng này có thể làm mất màn hình chính, bàn phím hoặc cuộc gọi đang diễn ra. */
    private fun findProtectedPackages(context: Context): Set<String> = buildSet {
        add("android")
        add("com.android.systemui")
        add("com.android.phone")
        runCatching {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            context.packageManager.resolveActivity(home, 0)?.activityInfo?.packageName
        }.getOrNull()?.let(::add)
        runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        }.getOrNull()?.substringBefore('/')?.takeIf { it.isNotBlank() }?.let(::add)
        runCatching {
            (context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager)?.defaultDialerPackage
        }.getOrNull()?.let(::add)
    }
}
