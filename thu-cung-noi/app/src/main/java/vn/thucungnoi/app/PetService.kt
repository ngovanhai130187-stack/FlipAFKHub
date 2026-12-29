package vn.thucungnoi.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.WindowManager
import androidx.core.content.ContextCompat

/** Giữ con vật sống trên màn hình khi người dùng đang ở ứng dụng khác. */
class PetService : Service() {
    private lateinit var settings: PetSettings
    private lateinit var windowContext: Context
    private var overlay: PetOverlay? = null
    private var hidden = false
    private var screenOn = true

    private val onSettings = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        apply()
        // Thông báo có ghi tên con vật.
        if ((key == "name" || key == "species") && settings.load().enabled) {
            getSystemService(NotificationManager::class.java).notify(NOTE_ID, notification())
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> { screenOn = false; apply() }
                Intent.ACTION_SCREEN_ON -> { screenOn = true; apply() }
                VOLUME_CHANGED -> if (intent.getIntExtra(VOLUME_STREAM, -1) == android.media.AudioManager.STREAM_MUSIC) overlay?.heardVolume()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        settings = PetSettings(this)
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        windowContext = createWindowContext(display, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Con vật đang chạy", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        ContextCompat.registerReceiver(
            this, receiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(VOLUME_CHANGED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        settings.listen(onSettings)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> hidden = !hidden
            ACTION_QUIT -> settings.update { it.copy(enabled = false) }
        }
        startForeground(NOTE_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        apply()
        return START_STICKY
    }

    private fun apply() {
        val config = settings.load()
        if (!config.enabled || !Settings.canDrawOverlays(this)) {
            removeOverlay()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (hidden || landscape && config.hideLandscape) { removeOverlay(); return }
        val current = overlay
        if (current != null) { current.apply(config); current.setPaused(!screenOn); return }
        val next = PetOverlay(windowContext, config)
        try {
            next.show()
            overlay = next
            next.setPaused(!screenOn)
        } catch (e: WindowManager.BadTokenException) {
            Log.w(TAG, "Hệ thống không cho vẽ nổi", e)
            next.remove()
        }
    }

    private fun removeOverlay() { overlay?.remove(); overlay = null }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        apply()
        // Hệ thống có thể chưa kịp đổi kích thước màn, nên đo lại ở nhịp sau.
        overlay?.remeasureSoon()
    }

    override fun onDestroy() {
        settings.unlisten(onSettings)
        unregisterReceiver(receiver)
        removeOverlay()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val config = settings.load()
        val who = config.name.ifBlank { config.species.label }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (hidden) "$who đang trốn" else "$who đang chơi trên màn hình")
            .setContentText("Bấm để đổi con vật, đồ chơi và cỡ")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(action(if (hidden) "Hiện lại" else "Tạm ẩn", ACTION_TOGGLE))
            .addAction(action("Tắt", ACTION_QUIT))
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun action(label: String, action: String): Notification.Action {
        val pi = PendingIntent.getService(
            this, action.hashCode(), Intent(this, PetService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Action.Builder(null, label, pi).build()
    }

    companion object {
        private const val TAG = "PetService"
        private const val CHANNEL = "pet"
        private const val NOTE_ID = 1
        private const val ACTION_TOGGLE = "vn.thucungnoi.app.TOGGLE"
        private const val ACTION_QUIT = "vn.thucungnoi.app.QUIT"
        private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val VOLUME_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE"

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, PetService::class.java))
    }
}
