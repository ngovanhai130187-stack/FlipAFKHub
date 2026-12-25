package vn.chrelay.dexbpersonal2.core.ipc

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder

/**
 * Cầu nối trung gian tách rời ContentProvider khỏi Repository cụ thể để hỗ trợ kiểm thử & vòng đời sạch.
 */
object WirelessBinderBroker {
    @Volatile
    private var receiver: ((token: String?, binder: IBinder?, resumePort: Int) -> Boolean)? = null

    fun registerReceiver(handler: (token: String?, binder: IBinder?, resumePort: Int) -> Boolean) {
        receiver = handler
    }

    fun deliver(token: String?, binder: IBinder?, resumePort: Int): Boolean {
        return receiver?.invoke(token, binder, resumePort) == true
    }
}

/**
 * ContentProvider được bảo vệ bởi `android.permission.DUMP` + kiểm tra cứng `Binder.getCallingUid() == 2000`
 * để nhận Binder `IDesktop` từ tiến trình `WirelessShellBootstrap`.
 */
class WirelessBinderProvider : ContentProvider() {

    companion object {
        const val EXTRA_RESUME_PORT = "resumePort"
    }

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        if (Binder.getCallingUid() != 2000 || method != "attach" || extras == null) {
            throw SecurityException("UID 2000 local ADB controller required")
        }
        val binder = extras.getBinder("desktop")
        val accepted = WirelessBinderBroker.deliver(arg, binder, extras.getInt(EXTRA_RESUME_PORT, 0))
        return Bundle().apply {
            putBoolean("ok", accepted)
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        throw UnsupportedOperationException()
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        throw UnsupportedOperationException()
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int {
        throw UnsupportedOperationException()
    }
}
