package com.flipafk.hub.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.KeyEvent
import com.flipafk.hub.driving.DrivingInbox
import com.flipafk.hub.model.MediaPlaybackSnapshot
import com.flipafk.hub.model.PixdeskNotificationItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

/**
 * Notification Listener & Live Background Media Session Engine v22:
 * - Lắng nghe thời gian thực MediaSessionManager + MediaController.Callback (cập nhật ngay khi đổi bài / phát / tạm dừng / tua!)
 * - Trích xuất ảnh bìa album (256px tiết kiệm RAM), màu nhấn ambient từ bìa nhạc, tên app nhạc & thiết bị đầu ra âm thanh thực tế
 * - Hỗ trợ tua nhạc trực tiếp (seekTo) & điều khiển nền từ Màn hình ngoài Flex Window và DeX!
 */
class PixdeskNotificationListenerService : NotificationListenerService() {

    private val worker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var lastRefreshMs = 0L

    private var mediaSessionManager: MediaSessionManager? = null
    private var observedController: MediaController? = null
    private var activeSessionsListenerRegistered = false

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            runCatching { worker.execute { refreshMediaSessionSync() } }
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            runCatching { worker.execute { refreshMediaSessionSync() } }
        }

        override fun onSessionDestroyed() {
            runCatching { worker.execute { refreshMediaSessionSync() } }
        }
    }

    private val activeSessionsListener = MediaSessionManager.OnActiveSessionsChangedListener {
        runCatching { worker.execute { refreshMediaSessionSync() } }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instanceRef = WeakReference(this)
        _isConnected.value = true
        if (!com.flipafk.hub.data.AppRepository.settingsFlow.value.pixdeskEnabled) {
            unregisterMediaSessionObserver()
            return
        }
        registerMediaSessionObserver()
        scheduleRefresh(force = true)
    }

    override fun onListenerDisconnected() {
        unregisterMediaSessionObserver()
        DrivingInbox.clear()
        _isConnected.value = false
        instanceRef?.clear()
        instanceRef = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        unregisterMediaSessionObserver()
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (!com.flipafk.hub.data.AppRepository.settingsFlow.value.pixdeskEnabled) return
        if (sbn != null) runCatching { worker.execute { runCatching { DrivingInbox.onPosted(this, sbn) } } }
        scheduleRefresh(force = false)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn != null) runCatching { worker.execute { DrivingInbox.onRemoved(sbn.key) } }
        if (!com.flipafk.hub.data.AppRepository.settingsFlow.value.pixdeskEnabled) return
        scheduleRefresh(force = false)
    }

    private fun registerMediaSessionObserver() {
        if (activeSessionsListenerRegistered) return
        runCatching {
            val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            mediaSessionManager = msm
            val comp = ComponentName(this, PixdeskNotificationListenerService::class.java)
            msm.addOnActiveSessionsChangedListener(activeSessionsListener, comp, mainHandler)
            activeSessionsListenerRegistered = true
        }
    }

    private fun unregisterMediaSessionObserver() {
        runCatching {
            observedController?.unregisterCallback(controllerCallback)
            observedController = null
        }
        if (activeSessionsListenerRegistered) {
            runCatching { mediaSessionManager?.removeOnActiveSessionsChangedListener(activeSessionsListener) }
            activeSessionsListenerRegistered = false
        }
    }

    private fun attachCallbackToController(controller: MediaController?) {
        if (observedController?.sessionToken == controller?.sessionToken) return
        runCatching { observedController?.unregisterCallback(controllerCallback) }
        observedController = controller
        if (controller != null) {
            runCatching { controller.registerCallback(controllerCallback, mainHandler) }
        }
    }

    private fun scheduleRefresh(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastRefreshMs < 1200L) return
        lastRefreshMs = now
        runCatching {
            worker.execute { refreshSnapshotsSync() }
        }
    }

    private fun refreshSnapshotsSync() {
        val pm = packageManager
        val list = runCatching {
            activeNotifications
                ?.filter { !it.isOngoing || it.packageName != packageName }
                ?.sortedByDescending { it.postTime }
                ?.take(25)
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
        refreshMediaSessionSync()
    }

    private fun detectAudioOutputLabel(): String {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return "Loa điện thoại"
        return runCatching {
            val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val bt = outs.firstOrNull { d ->
                d.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        (d.type == AudioDeviceInfo.TYPE_BLE_HEADSET || d.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
            }
            if (bt != null) {
                val name = bt.productName?.toString()?.trim().orEmpty()
                return@runCatching if (name.isNotBlank() && !name.equals("samsung", true)) name else "Tai nghe Bluetooth"
            }
            val wired = outs.firstOrNull { d ->
                d.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    d.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    d.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    d.type == AudioDeviceInfo.TYPE_USB_DEVICE
            }
            if (wired != null) return@runCatching "Tai nghe có dây"
            val hdmi = outs.firstOrNull { d ->
                d.type == AudioDeviceInfo.TYPE_HDMI || d.type == AudioDeviceInfo.TYPE_HDMI_ARC
            }
            if (hdmi != null) return@runCatching "Âm thanh HDMI / TV"
            "Loa điện thoại"
        }.getOrDefault("Loa điện thoại")
    }

    private fun refreshMediaSessionSync() {
        runCatching {
            val msm = mediaSessionManager ?: (getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager)
            val controllers = msm.getActiveSessions(ComponentName(this, PixdeskNotificationListenerService::class.java))
            val active = controllers.firstOrNull {
                it.playbackState?.state == PlaybackState.STATE_PLAYING
            } ?: controllers.firstOrNull {
                it.playbackState?.state == PlaybackState.STATE_PAUSED ||
                    it.playbackState?.state == PlaybackState.STATE_BUFFERING
            } ?: controllers.firstOrNull()

            attachCallbackToController(active)
            val outputLabel = detectAudioOutputLabel()

            if (active != null) {
                val meta = active.metadata
                val state = active.playbackState
                val pkg = active.packageName.orEmpty()
                val appLabel = runCatching {
                    val ai = packageManager.getApplicationInfo(pkg, 0)
                    packageManager.getApplicationLabel(ai).toString()
                }.getOrDefault(pkg.substringAfterLast('.'))

                val rawArt = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                val scaledArt = rawArt?.let { scaleArtworkSafe(it, 256) }
                val accentHex = scaledArt?.let { extractVibrantAccentHex(it) } ?: 0xFF3B82F6L

                val titleStr = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: appLabel
                val artistStr = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: appLabel
                val albumStr = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM)?.trim().orEmpty()
                val isPlayingNow = state?.state == PlaybackState.STATE_PLAYING || state?.state == PlaybackState.STATE_BUFFERING
                val posMs = state?.position?.coerceAtLeast(0L) ?: 0L
                val durMs = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
                val speed = (state?.playbackSpeed ?: 1f).takeIf { it > 0f } ?: 1f
                val updateElapsed = state?.lastPositionUpdateTime?.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()

                _mediaSnapshot.value = MediaPlaybackSnapshot(
                    title = titleStr,
                    artist = artistStr,
                    album = albumStr,
                    packageName = pkg,
                    appName = appLabel,
                    outputLabel = outputLabel,
                    isPlaying = isPlayingNow,
                    hasActiveSession = true,
                    positionMs = posMs,
                    durationMs = durMs,
                    playbackSpeed = speed,
                    lastStateUpdateElapsedMs = updateElapsed,
                    artwork = scaledArt,
                    accentColorHex = accentHex
                )
            } else {
                val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                val audioActive = runCatching { am?.isMusicActive == true }.getOrDefault(false)
                _mediaSnapshot.value = MediaPlaybackSnapshot(
                    title = if (audioActive) "Đang phát âm thanh nền" else "Chưa có nhạc đang phát",
                    artist = if (audioActive) "Chạm điều khiển phát / tạm dừng" else "Mở Spotify, YouTube Music, Zing MP3...",
                    outputLabel = outputLabel,
                    isPlaying = audioActive,
                    hasActiveSession = audioActive
                )
            }
        }
    }

    private fun scaleArtworkSafe(src: Bitmap, maxDim: Int): Bitmap {
        if (src.width <= maxDim && src.height <= maxDim) {
            return runCatching { src.copy(Bitmap.Config.ARGB_8888, false) }.getOrDefault(src)
        }
        val ratio = minOf(maxDim.toFloat() / src.width.coerceAtLeast(1), maxDim.toFloat() / src.height.coerceAtLeast(1))
        val w = (src.width * ratio).toInt().coerceAtLeast(32)
        val h = (src.height * ratio).toInt().coerceAtLeast(32)
        return runCatching { Bitmap.createScaledBitmap(src, w, h, true) }.getOrDefault(src)
    }

    private fun extractVibrantAccentHex(bmp: Bitmap): Long {
        return runCatching {
            val w = bmp.width.coerceAtLeast(1)
            val h = bmp.height.coerceAtLeast(1)
            var bestScore = -1f
            var bestColor = Color.parseColor("#3B82F6")
            val hsv = FloatArray(3)
            val stepX = (w / 10).coerceAtLeast(1)
            val stepY = (h / 10).coerceAtLeast(1)
            var y = stepY
            while (y < h - stepY) {
                var x = stepX
                while (x < w - stepX) {
                    val px = bmp.getPixel(x, y)
                    if (Color.alpha(px) > 180) {
                        Color.colorToHSV(px, hsv)
                        val sat = hsv[1]
                        val valLum = hsv[2]
                        val score = sat * 1.6f + (1f - kotlin.math.abs(valLum - 0.65f))
                        if (sat > 0.25f && valLum > 0.28f && score > bestScore) {
                            bestScore = score
                            hsv[1] = sat.coerceIn(0.45f, 0.88f)
                            hsv[2] = valLum.coerceIn(0.50f, 0.86f)
                            bestColor = Color.HSVToColor(255, hsv)
                        }
                    }
                    x += stepX
                }
                y += stepY
            }
            (bestColor.toLong() and 0xFFFFFFFFL)
        }.getOrDefault(0xFF3B82F6L)
    }

    private fun activeMediaController(): MediaController? {
        return runCatching {
            val msm = mediaSessionManager ?: (getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager)
            val controllers = msm.getActiveSessions(ComponentName(this, PixdeskNotificationListenerService::class.java))
            controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                ?: controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PAUSED }
                ?: controllers.firstOrNull()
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
            if (!com.flipafk.hub.data.AppRepository.settingsFlow.value.pixdeskEnabled) return
            instanceRef?.get()?.scheduleRefresh(force = true)
        }

        /** Tạm dừng hoàn toàn theo dõi thông báo & MediaSession khi người dùng tắt Pixdesk (0 chạy ngầm). */
        fun pauseForPowerOff() {
            val svc = instanceRef?.get() ?: return
            svc.mainHandler.post {
                svc.unregisterMediaSessionObserver()
                _notifications.value = emptyList()
                DrivingInbox.clear()
            }
        }

        fun resumeFromPowerOn() {
            val svc = instanceRef?.get() ?: return
            svc.mainHandler.post {
                svc.registerMediaSessionObserver()
                svc.scheduleRefresh(force = true)
            }
        }

        fun dismissNotification(key: String) {
            val svc = instanceRef?.get() ?: return
            runCatching { svc.cancelNotification(key) }
            svc.scheduleRefresh(force = true)
        }

        fun dismissAllNotifications() {
            val svc = instanceRef?.get() ?: return
            runCatching { svc.cancelAllNotifications() }
            svc.scheduleRefresh(force = true)
        }

        fun seekMediaTo(positionMs: Long) {
            val svc = instanceRef?.get() ?: return
            val ctrl = svc.activeMediaController() ?: return
            val clamped = positionMs.coerceAtLeast(0L)
            runCatching { ctrl.transportControls.seekTo(clamped) }
            _mediaSnapshot.value = _mediaSnapshot.value.copy(
                positionMs = clamped,
                lastStateUpdateElapsedMs = SystemClock.elapsedRealtime()
            )
            svc.mainHandler.postDelayed({ svc.scheduleRefresh(force = true) }, 220L)
        }

        fun sendMediaAction(context: Context, keyCode: Int) {
            val svc = instanceRef?.get()
            val ctrl = svc?.activeMediaController()
            if (ctrl != null) {
                when (keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        val wasPlaying = ctrl.playbackState?.state == PlaybackState.STATE_PLAYING
                        if (wasPlaying) {
                            ctrl.transportControls.pause()
                        } else {
                            ctrl.transportControls.play()
                        }
                        _mediaSnapshot.value = _mediaSnapshot.value.copy(
                            isPlaying = !wasPlaying,
                            lastStateUpdateElapsedMs = SystemClock.elapsedRealtime()
                        )
                    }
                    KeyEvent.KEYCODE_MEDIA_NEXT -> ctrl.transportControls.skipToNext()
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS -> ctrl.transportControls.skipToPrevious()
                }
                svc.mainHandler.postDelayed({ svc.scheduleRefresh(force = true) }, 260L)
                return
            }

            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }
}
