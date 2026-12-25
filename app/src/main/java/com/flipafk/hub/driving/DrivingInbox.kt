package com.flipafk.hub.driving

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** Cuộc gọi đọc được từ thông báo của app gọi điện (điện thoại, Zalo, Messenger...). */
data class DrivingCall(
    val key: String,
    val caller: String,
    val appName: String,
    val isIncoming: Boolean,
    val answer: PendingIntent?,
    val hangUp: PendingIntent?
)

data class DrivingMessage(val key: String, val sender: String, val text: String, val appName: String)

/**
 * Cuộc gọi và tin nhắn cho màn lái xe, lấy từ quyền đọc thông báo sẵn có nên không cần xin quyền danh bạ hay SMS.
 */
object DrivingInbox {

    private val _call = MutableStateFlow<DrivingCall?>(null)
    val call: StateFlow<DrivingCall?> = _call.asStateFlow()

    private val _messages = MutableSharedFlow<DrivingMessage>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val messages: SharedFlow<DrivingMessage> = _messages.asSharedFlow()

    @Volatile
    var latestMessage: DrivingMessage? = null
        private set

    fun onPosted(context: Context, sbn: StatusBarNotification) {
        val n = sbn.notification ?: return
        val extras = n.extras ?: return
        if (isCall(n, extras)) {
            readCall(context, sbn, n, extras)?.let { _call.value = it }
            return
        }
        if (!DrivingCopilot.isActive) return
        val message = readMessage(context, sbn, n, extras) ?: return
        val last = latestMessage
        if (last != null && last.key == message.key && last.text == message.text) return
        latestMessage = message
        _messages.tryEmit(message)
    }

    fun onRemoved(key: String) {
        if (_call.value?.key == key) _call.value = null
    }

    fun clear() {
        _call.value = null
        latestMessage = null
    }

    fun answerCall(context: Context): Boolean = send(context, _call.value?.answer)

    fun endCall(context: Context): Boolean = send(context, _call.value?.hangUp)

    private fun isCall(n: Notification, extras: Bundle): Boolean =
        n.category == Notification.CATEGORY_CALL || extras.containsKey(EXTRA_CALL_TYPE)

    private fun readCall(context: Context, sbn: StatusBarNotification, n: Notification, extras: Bundle): DrivingCall? {
        val actions = n.actions.orEmpty()
        fun actionLike(pattern: Regex) =
            actions.firstOrNull { pattern.containsMatchIn(foldVietnamese(it.title?.toString().orEmpty())) }?.actionIntent

        val answer = extras.pendingIntent(EXTRA_ANSWER) ?: actionLike(ANSWER_LABEL)
        val decline = extras.pendingIntent(EXTRA_DECLINE) ?: actionLike(DECLINE_LABEL)
        val hangUp = extras.pendingIntent(EXTRA_HANG_UP) ?: actionLike(HANG_UP_LABEL)
        // Cuộc gọi nhỡ cũng có thể dùng nhóm "call" nhưng không có nút nào để nghe hay cúp máy.
        if (answer == null && decline == null && hangUp == null) return null
        return DrivingCall(
            key = sbn.key,
            caller = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty().ifEmpty { "Số lạ" },
            appName = appLabel(context, sbn.packageName),
            isIncoming = answer != null,
            answer = answer,
            hangUp = decline ?: hangUp
        )
    }

    private fun readMessage(context: Context, sbn: StatusBarNotification, n: Notification, extras: Bundle): DrivingMessage? {
        if (sbn.isOngoing || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        @Suppress("DEPRECATION")
        val lines = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            ?.let { runCatching { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }.getOrNull() }
            .orEmpty()
        if (n.category != Notification.CATEGORY_MESSAGE && lines.isEmpty()) return null
        val last = lines.lastOrNull()
        // Tin cuối không có người gửi là tin do chính người lái vừa trả lời.
        if (last != null && last.senderPerson == null) return null
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = (last?.text ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return null
        val app = appLabel(context, sbn.packageName)
        return DrivingMessage(sbn.key, last?.senderPerson?.name?.toString() ?: title.ifEmpty { app }, text, app)
    }

    private fun send(context: Context, intent: PendingIntent?): Boolean {
        intent ?: return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val options = ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                )
                intent.send(context, 0, null, null, null, null, options.toBundle())
            } else {
                intent.send()
            }
        }.isSuccess
    }

    private fun appLabel(context: Context, pkg: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg.substringAfterLast('.'))

    @Suppress("DEPRECATION")
    private fun Bundle.pendingIntent(key: String): PendingIntent? = runCatching { getParcelable<PendingIntent>(key) }.getOrNull()

    // Khóa của Notification.CallStyle (Android 12+), khai bằng chuỗi để chạy được từ Android 9.
    private const val EXTRA_CALL_TYPE = "android.callType"
    private const val EXTRA_ANSWER = "android.answerIntent"
    private const val EXTRA_DECLINE = "android.declineIntent"
    private const val EXTRA_HANG_UP = "android.hangUpIntent"

    internal val ANSWER_LABEL = Regex("^(tra loi|nghe|chap nhan|bat may|answer|accept)")
    internal val DECLINE_LABEL = Regex("^(tu choi|decline|reject)")
    internal val HANG_UP_LABEL = Regex("^(ket thuc|cup|gac may|tat may|end|hang up)")
}
