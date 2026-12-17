package com.flipafk.hub.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.KeyEvent
import com.flipafk.hub.model.MediaPlaybackSnapshot
import com.flipafk.hub.model.PixdeskNotificationItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

/**
 * Dịch vụ lắng nghe Thông báo & MediaSession chuẩn Android cho Pixdesk:
 * - Đọc danh sách thông báo thực tế + đếm số badge đỏ trên biểu tượng Chuông
 * - Cho phép xóa từng thông báo (X) hoặc Xoá tất cả
 * - Đọc trạng thái phát Media (thời gian, tiến trình, phát/tạm dừng) cho thẻ Media trên Quick Panel
 */
class PixdeskNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        instanceRef = WeakReference(this)
        _isConnected.value = true
        refreshSnapshots()
    }

    override fun onListenerDisconnected() {
        _isConnected.value = false
        instanceRef?.clear()
        instanceRef = null
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        refreshSnapshots()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        refreshSnapshots()
    }

    private fun refreshSnapshots() {
        val pm = packageManager
        val list = runCatching {
            activeNotifications
                ?.filter { !it.isOngoing || it.packageName != packageName }
                ?.sortedByDescending { it.postTime }
                ?.take(30)
                ?.mapNotNull { sbn ->
                    val extras = sbn.notification?.extras ?: return@mapNotNull null
                    val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
                    val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                        ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
                    if (title.isEmpty() && text.isEmpty()) return@mapNotNull null

                    val appName = runCatching {
                        val ai = pm.getApplicationInfo(sbn.packageName, 0)
                        pm.getApplicationLabel(ai).toString()
                    }.getOrDefault(sbn.packageName.substringAfterLast('.'))

                    val firstAction = sbn.notification?.actions?.firstOrNull()?.title?.toString()

                    PixdeskNotificationItem(
                        key = sbn.key,
                        packageName = sbn.packageName,
                        appName = appName,
                        title = title.ifEmpty { appName },
                        text = text,
                        postedAtMillis = sbn.postTime,
                        actionLabel = firstAction
                    )
                } ?: emptyList()
        }.getOrDefault(emptyList())

        _notifications.value = list
        refreshMediaSession()
    }

    private fun refreshMediaSession() {
        runCatching {
            val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val controllers = msm.getActiveSessions(ComponentName(this, PixdeskNotificationListenerService::class.java))
            val active = controllers.firstOrNull {
                it.playbackState?.state == PlaybackState.STATE_PLAYING
            } ?: controllers.firstOrNull()

            if (active != null) {
                val meta = active.metadata
                val state = active.playbackState
                _mediaSnapshot.value = MediaPlaybackSnapshot(
                    title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: active.packageName.substringAfterLast('.'),
                    artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "Điện thoại",
                    outputLabel = "Điện thoại",
                    isPlaying = state?.state == PlaybackState.STATE_PLAYING,
                    positionMs = state?.position?.coerceAtLeast(0L) ?: 0L,
                    durationMs = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
                )
            }
        }
    }

    private fun activeMediaController(): MediaController? {
        return runCatching {
            val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val controllers = msm.getActiveSessions(ComponentName(this, PixdeskNotificationListenerService::class.java))
            controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: controllers.firstOrNull()
        }.getOrNull()
    }

    companion object {
        private var instanceRef: WeakReference<PixdeskNotificationListenerService>? = null

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _notifications = MutableStateFlow<List<PixdeskNotificationItem>>(emptyList())
        val notifications: StateFlow<List<PixdeskNotificationItem>> = _notifications.asStateFlow()

        private val _mediaSnapshot = MutableStateFlow(MediaPlaybackSnapshot())
        val mediaSnapshot: StateFlow<MediaPlaybackSnapshot> = _mediaSnapshot.asStateFlow()

        fun refreshNow() {
            instanceRef?.get()?.refreshSnapshots()
        }

        fun dismissNotification(key: String) {
            val svc = instanceRef?.get() ?: return
            runCatching { svc.cancelNotification(key) }
            svc.refreshSnapshots()
        }

        fun dismissAllNotifications() {
            val svc = instanceRef?.get() ?: return
            runCatching { svc.cancelAllNotifications() }
            svc.refreshSnapshots()
        }

        fun sendMediaAction(context: Context, keyCode: Int) {
            val ctrl = instanceRef?.get()?.activeMediaController()
            if (ctrl != null) {
                when (keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        if (ctrl.playbackState?.state == PlaybackState.STATE_PLAYING) {
                            ctrl.transportControls.pause()
                        } else {
                            ctrl.transportControls.play()
                        }
                    }
                    KeyEvent.KEYCODE_MEDIA_NEXT -> ctrl.transportControls.skipToNext()
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS -> ctrl.transportControls.skipToPrevious()
                }
                instanceRef?.get()?.refreshMediaSession()
                return
            }

            // Fallback chuẩn Android AudioManager không cần NotificationListener
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }
}
