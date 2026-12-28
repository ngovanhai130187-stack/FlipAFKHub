package vn.chrelay.dexbpersonal2.core.ipc

import android.annotation.SuppressLint
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import androidx.annotation.Keep
import java.lang.reflect.Proxy

/**
 * Nghe hệ thống báo danh sách cửa sổ vừa đổi. Không cần biết đổi gì, vì nơi dùng luôn hỏi lại danh sách.
 * Máy không cho đăng ký thì thôi: bộ điều phối vẫn tự kiểm tra theo nhịp.
 */
@Keep
@SuppressLint("PrivateApi")
internal class TaskChanges(private val onChange: () -> Unit) {

    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code !in FIRST_CALL_TRANSACTION..LAST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
            onChange()
            return true
        }
    }
    private var listener: Any? = null

    fun register(atm: Any) {
        runCatching {
            val type = Class.forName("android.app.ITaskStackListener")
            val proxy = Proxy.newProxyInstance(TaskChanges::class.java.classLoader, arrayOf(type)) { self, method, args ->
                when (method.name) {
                    "asBinder" -> binder as IBinder
                    "hashCode" -> System.identityHashCode(self)
                    "equals" -> self === args?.firstOrNull()
                    "toString" -> "PixdeskTaskChanges"
                    else -> null
                }
            }
            atmType().getMethod("registerTaskStackListener", type).invoke(atm, proxy)
            listener = proxy
        }.onFailure { Log.w("Dexb2WindowOrch", "Task change callbacks unavailable, polling only", it) }
    }

    fun unregister(atm: Any) {
        val proxy = listener ?: return
        listener = null
        runCatching {
            atmType().getMethod("unregisterTaskStackListener", Class.forName("android.app.ITaskStackListener")).invoke(atm, proxy)
        }
    }

    private fun atmType() = Class.forName("android.app.IActivityTaskManager")
}
