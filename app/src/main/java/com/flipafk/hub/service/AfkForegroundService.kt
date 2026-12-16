package com.flipafk.hub.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.flipafk.hub.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class AfkSessionState(
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val elapsedSeconds: Long = 0L,
    val wakeLockEnabled: Boolean = true,
    val keepScreenOn: Boolean = true,
    val dimLevel: Float = 0.04f,
    val ecoSmoothMode: Boolean = true
)

class AfkForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var timerJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startSession()
            ACTION_TOGGLE_PAUSE -> togglePause()
            ACTION_STOP -> stopSession()
            ACTION_UPDATE_CONFIG -> {
                val keepCpu = intent.getBooleanExtra(EXTRA_WAKELOCK, _state.value.wakeLockEnabled)
                _state.update { it.copy(wakeLockEnabled = keepCpu) }
                syncWakeLock()
            }
        }
        return START_STICKY
    }

    private fun startSession() {
        _state.update { it.copy(isRunning = true, isPaused = false) }
        startForeground(NOTIFICATION_ID, buildNotification())
        syncWakeLock()
        startTicker()
    }

    private fun togglePause() {
        val nowPaused = !_state.value.isPaused
        _state.update { it.copy(isPaused = nowPaused) }
        syncWakeLock()
        updateNotification()
    }

    private fun stopSession() {
        timerJob?.cancel()
        releaseWakeLock()
        _state.update { it.copy(isRunning = false, isPaused = false, elapsedSeconds = 0L) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startTicker() {
        timerJob?.cancel()
        timerJob = serviceScope.launch {
            while (isActive) {
                delay(1000L)
                val current = _state.value
                if (current.isRunning && !current.isPaused) {
                    _state.update { it.copy(elapsedSeconds = it.elapsedSeconds + 1L) }
                    if ((current.elapsedSeconds + 1L) % 15L == 0L) {
                        updateNotification()
                    }
                }
            }
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun syncWakeLock() {
        val shouldHold = _state.value.isRunning && !_state.value.isPaused && _state.value.wakeLockEnabled
        if (shouldHold) {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FlipAFKHub::AfkCpuLock").apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire()
            }
        } else {
            releaseWakeLock()
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val current = _state.value
        val statusText = if (current.isPaused) "Đang tạm dừng" else "Đang treo AFK • ${formatDuration(current.elapsedSeconds)}"

        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val pauseIntent = PendingIntent.getService(
            this, 1,
            Intent(this, AfkForegroundService::class.java).setAction(ACTION_TOGGLE_PAUSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 2,
            Intent(this, AfkForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("FlipAFK Hub • One UI 9")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, if (current.isPaused) "Tiếp tục" else "Tạm dừng", pauseIntent)
            .addAction(0, "Dừng", stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "FlipAFK Session",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Giữ tiến trình AFK ổn định trên Flex Window & DeX"
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        timerJob?.cancel()
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "flip_afk_channel"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.flipafk.hub.ACTION_START"
        const val ACTION_TOGGLE_PAUSE = "com.flipafk.hub.ACTION_TOGGLE_PAUSE"
        const val ACTION_STOP = "com.flipafk.hub.ACTION_STOP"
        const val ACTION_UPDATE_CONFIG = "com.flipafk.hub.ACTION_UPDATE_CONFIG"
        const val EXTRA_WAKELOCK = "extra_wakelock"

        private val _state = MutableStateFlow(AfkSessionState())
        val state: StateFlow<AfkSessionState> = _state.asStateFlow()

        fun updateUiFlags(
            keepScreenOn: Boolean? = null,
            dimLevel: Float? = null,
            ecoSmoothMode: Boolean? = null
        ) {
            _state.update { s ->
                s.copy(
                    keepScreenOn = keepScreenOn ?: s.keepScreenOn,
                    dimLevel = dimLevel ?: s.dimLevel,
                    ecoSmoothMode = ecoSmoothMode ?: s.ecoSmoothMode
                )
            }
        }

        fun formatDuration(seconds: Long): String {
            val h = seconds / 3600
            val m = (seconds % 3600) / 60
            val s = seconds % 60
            return "%02d:%02d:%02d".format(h, m, s)
        }
    }
}
