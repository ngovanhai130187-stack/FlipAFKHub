package com.flipafk.hub.dexb

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle

/**
 * ContentProvider nhận Binder `IDexbDesktop` được gửi về từ `DexbWirelessController` (`UID 2000`).
 * Khai báo `android:permission="android.permission.DUMP"` + `android:exported="true"`,
 * kiểm tra nghiêm ngặt `Binder.getCallingUid() == 2000` và mã thông báo phiên 32 ký tự hex 1 lần.
 */
class DexbWirelessProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        if (Binder.getCallingUid() != 2000 || method != "attach" || extras == null) {
            throw SecurityException("Local ADB controller required")
        }
        val binder = extras.getBinder("desktop")
        val ctx = context ?: throw SecurityException("Provider context unavailable")
        val accepted = DexbEngineManager.get(ctx).wireless.accept(arg, binder)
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
