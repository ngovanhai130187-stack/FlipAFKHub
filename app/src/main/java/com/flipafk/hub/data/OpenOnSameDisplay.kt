package com.flipafk.hub.data

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.view.Display

/** Mở một màn của Pixdesk ở đúng màn mà người dùng đang chạm: màn ngoài khi gập, màn trong khi mở. */
fun Context.openOnSameDisplay(target: Class<out Activity>) {
    val display = activity()?.let {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) it.display?.displayId else null
    } ?: Display.DEFAULT_DISPLAY
    startActivity(
        Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle()
    )
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
