package com.flipafk.hub.driving

import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.ui.hasFineOrCoarseLocationPermission
import com.flipafk.hub.ui.isBetterLocation
import com.flipafk.hub.ui.startAccurateLocationTracking
import com.flipafk.hub.voice.VietnameseVoice
import com.flipafk.hub.voice.VoiceOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

data class DrivingCopilotState(
    val hasLocationPermission: Boolean = true,
    val hasFreshGps: Boolean = false,
    val speedKmh: Int = 0,
    val limitKmh: Int = 60,
    /** `true` khi giới hạn lấy từ dữ liệu bản đồ, `false` khi là mức người lái tự đặt. */
    val limitFromMap: Boolean = false,
    val drivenMinutes: Int = 0,
    val breakDue: Boolean = false,
    val listening: Boolean = false,
    val heard: String = "",
    val vietnameseVoiceMissing: Boolean = false,
    val voices: List<VoiceOption> = emptyList(),
    val voiceId: String? = null,
    /** Xe đang chạy: khóa gõ chữ, người lái dùng giọng nói. */
    val isMoving: Boolean = false
) {
    val isOverSpeed: Boolean get() = speedKmh >= limitKmh + 3

    companion object {
        /** Từ tốc độ này trở lên thì khóa gõ chữ, người lái dùng giọng nói. */
        const val TYPING_LOCK_KMH = 10
    }
}

/**
 * Phần chạy nền của màn lái xe trên DeX: định vị, giọng đọc, cảnh báo, nhắc nghỉ và nhận lệnh nói.
 * Chỉ chạy khi màn lái xe đang hiện. Mọi hàm gọi trên Main Thread.
 */
class DrivingCopilot(
    private val context: Context,
    private val onCommand: (DrivingVoiceCommand) -> Unit
) {
    private enum class Speech { ALERT, MESSAGE, NAVIGATION, CRITICAL, REPLY }

    private val _state = MutableStateFlow(DrivingCopilotState())
    val state: StateFlow<DrivingCopilotState> = _state.asStateFlow()

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val settings get() = AppRepository.settingsFlow.value
    private val prefs = DrivingPrefs.get(context)
    private val breakTimer = DriveBreakTimer()
    private val motion = MotionGate(DrivingCopilotState.TYPING_LOCK_KMH)

    private var scope: CoroutineScope? = null
    private var locationManager: LocationManager? = null
    private var locationCancel: CancellationSignal? = null
    private var bestLocation: Location? = null
    private var gpsSpeedKmh = 0
    private var lastFixAtMs = 0L
    private val parked = ParkedFixFilter()

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val pendingSpeech = LinkedHashMap<String, Speech>()
    private var speechSeq = 0L
    private var recognizer: SpeechRecognizer? = null

    private var lastNavCueSeq = 0L
    private var lastOverSpeedAtMs = -OVERSPEED_REPEAT_MS
    private val spokenHazards = LinkedHashSet<String>()

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) = onFix(location)
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    fun start() {
        if (scope != null) return
        isActive = true
        VietnamTrafficRadarEngine.setActiveVehicleType(settings.drivingVehicleType)
        lastNavCueSeq = DrivingRouteEngine.state.value.voiceCueSeq
        startTts()
        startLocation()
        DrivingRefreshJobService.schedule(context)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { s ->
            s.launch {
                while (true) {
                    tick()
                    delay(1_000L)
                }
            }
            s.launch {
                // Mỗi nguồn tự nhớ giờ kiểm tra gần nhất, nhịp này chỉ để không bỏ lỡ lúc GPS hoặc mạng vừa có.
                while (true) {
                    DrivingToday.refresh(context)
                    delay(REFRESH_CHECK_MS)
                }
            }
            s.launch { DrivingRouteEngine.state.collect(::speakNavigation) }
            s.launch {
                DrivingInbox.messages.collect { if (prefs.state.value.readMessages && !inCall()) readMessage(it) }
            }
        }
    }

    fun stop() {
        isActive = false
        scope?.cancel()
        scope = null
        stopLocation()
        cancelListening()
        runCatching { tts?.stop(); tts?.shutdown() }
        tts = null
        ttsReady = false
        pendingSpeech.clear()
        releaseAudioFocus()
    }

    fun restartLocation() {
        stopLocation()
        startLocation()
    }

    fun setVehicleChanged() {
        VietnamTrafficRadarEngine.setActiveVehicleType(settings.drivingVehicleType)
        spokenHazards.clear()
    }

    fun dismissBreakReminder() = _state.update { it.copy(breakDue = false) }

    /** Đọc câu trả lời cho thao tác của người lái, kể cả khi đã tắt cảnh báo tự động. */
    fun reply(text: String) {
        _state.update { it.copy(heard = text) }
        speak(text, Speech.REPLY)
    }

    fun readFuelPrice() {
        FuelPrices.refresh(context)
        val board = FuelPrices.board.value
        val price = board.mainFor(settings.drivingVehicleType)
        if (price == null || board.priceDate == null) {
            reply("Chưa tải được giá xăng dầu.")
            return
        }
        val amount = price.forZone(prefs.state.value.fuelZone2)
        val old = if (board.isOld(System.currentTimeMillis())) " Giá này có thể đã cũ." else ""
        reply("${price.name} giá ${formatDong(amount)} đồng một lít, cập nhật ngày ${board.priceDate.dayOfMonth} tháng ${board.priceDate.monthValue}.$old")
    }

    fun readNews() {
        val now = System.currentTimeMillis()
        DrivingNews.refresh(context)
        val board = DrivingNews.board.value
        val today = board.today(now)
        when {
            today.isNotEmpty() -> reply("Tin hôm nay. " + today.take(3).joinToString(" ") { "${it.source}: ${it.title.trimEnd('.')}." })
            board.items.isNotEmpty() -> reply("Chưa có tin mới hôm nay. Tin gần nhất: ${board.items.first().title}.")
            else -> reply("Chưa tải được tin tức.")
        }
    }

    fun readWeather() {
        DrivingWeather.refresh()
        val w = DrivingWeather.report.value
        if (w == null) reply("Chưa có dữ liệu thời tiết. Cần có mạng và vị trí GPS.")
        else reply("${w.summary}, ${w.temperature} độ. Khả năng mưa trong 6 giờ tới là ${w.rainChance} phần trăm.")
    }

    fun readLatestMessage() {
        val message = DrivingInbox.latestMessage
        if (message == null) reply("Chưa có tin nhắn mới.") else speak(message.spoken(), Speech.REPLY)
    }

    // region Vị trí

    private fun startLocation() {
        val granted = hasFineOrCoarseLocationPermission(context)
        _state.update { it.copy(hasLocationPermission = granted) }
        if (!granted) return
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        locationManager = lm
        locationCancel = startAccurateLocationTracking(context, lm, locationListener, ::onFix)
    }

    private fun stopLocation() {
        runCatching { locationCancel?.cancel() }
        runCatching { locationManager?.removeUpdates(locationListener) }
        locationCancel = null
        locationManager = null
        bestLocation = null
        parked.reset()
    }

    private fun onFix(location: Location) {
        if (!isBetterLocation(location, bestLocation)) return
        bestLocation = location
        val ageMs = (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000L
        val fresh = ageMs < GPS_STALE_MS
        gpsSpeedKmh = if (fresh && location.hasSpeed() && (!location.hasAccuracy() || location.accuracy <= SPEED_ACCURACY_M)) (location.speed * 3.6f).roundToInt().coerceAtLeast(0) else 0
        if (fresh) lastFixAtMs = SystemClock.elapsedRealtime()
        val accuracy = if (location.hasAccuracy()) location.accuracy else 0f
        if (DrivingRouteEngine.state.value.isDemoSimulating) parked.reset()
        else if (!parked.accepts(SystemClock.elapsedRealtime(), location.latitude, location.longitude, gpsSpeedKmh, accuracy)) return
        val bearing = if (location.hasBearing()) location.bearing else null
        VietnamTrafficRadarEngine.updateLocation(location.latitude, location.longitude, bearing)
        DrivingRouteEngine.updateLiveGps(
            lat = location.latitude,
            lon = location.longitude,
            bearingDeg = bearing,
            speedKmh = gpsSpeedKmh,
            accuracyMeters = accuracy,
            context = context
        )
    }

    // endregion

    // region Cảnh báo

    private fun tick() {
        val now = SystemClock.elapsedRealtime()
        val nav = DrivingRouteEngine.state.value
        val radar = VietnamTrafficRadarEngine.state.value
        // Khi xe đứng yên hệ thống ngừng gửi vị trí mới, nên tốc độ cũ không còn đúng.
        val fresh = lastFixAtMs > 0 && now - lastFixAtMs < GPS_STALE_MS
        val speed = when {
            nav.isDemoSimulating -> nav.simulatedSpeedKmh
            fresh -> gpsSpeedKmh
            else -> 0
        }
        val roadLimit = radar.detectedRoadMaxSpeedKmh
        val moving = motion.onTick(now, speed)
        val breakNow = breakTimer.onTick(now, speed >= 5)
        _state.update {
            it.copy(
                hasFreshGps = fresh || nav.isDemoSimulating,
                speedKmh = speed,
                isMoving = moving,
                limitKmh = roadLimit ?: settings.drivingSpeedLimitKmh,
                limitFromMap = roadLimit != null,
                drivenMinutes = (breakTimer.drivenMs / 60_000L).toInt(),
                breakDue = (it.breakDue || breakNow) && breakTimer.drivenMs > 0
            )
        }
        if (breakNow) speak("Bạn đã lái xe lâu. Hãy tìm chỗ an toàn để nghỉ một chút.", Speech.ALERT)
        speakOverSpeed(now)
        speakHazard(radar.activeProximityAlert, speed)
    }

    private fun speakOverSpeed(now: Long) {
        val s = _state.value
        if (!s.isOverSpeed || now - lastOverSpeedAtMs < OVERSPEED_REPEAT_MS) return
        lastOverSpeedAtMs = now
        speak(
            VietnamTrafficRadarEngine.buildOverspeedVoicePrompt(s.speedKmh, s.limitKmh, settings.drivingVehicleType),
            Speech.CRITICAL
        )
    }

    private fun speakHazard(point: TrafficHazardPoint?, speedKmh: Int) {
        val vehicle = settings.drivingVehicleType
        if (point == null || speedKmh < 5 || !ttsReady || point.id in spokenHazards) return
        // Sắp rẽ ngay tại giao lộ này thì câu chỉ đường đã đủ.
        val nav = DrivingRouteEngine.state.value
        if (point.type == TrafficHazardType.JUNCTION && nav.isRouteActive && nav.distanceToNextManeuverMeters <= point.distanceMeters + 60) return
        if (!VietnamTrafficRadarEngine.shouldAutoSpeakHazard(point, vehicle, speedKmh)) return
        if (point.distanceMeters !in 12..VietnamTrafficRadarEngine.effectiveAlertRadiusMeters(point.type, vehicle)) return
        val prompt = VietnamTrafficRadarEngine.buildProximityVoicePrompt(point, _state.value.limitKmh, vehicle)
        if (!speak(prompt, if (point.type.isCriticalSafety) Speech.CRITICAL else Speech.ALERT)) return
        spokenHazards.add(point.id)
        if (spokenHazards.size > 60) spokenHazards.remove(spokenHazards.first())
    }

    private fun speakNavigation(nav: DrivingNavigationSnapshot) {
        if (nav.voiceCueSeq <= lastNavCueSeq || nav.latestVoiceCue.isBlank()) return
        lastNavCueSeq = nav.voiceCueSeq
        speak(nav.latestVoiceCue, Speech.NAVIGATION)
    }

    private fun readMessage(message: DrivingMessage) {
        speak(message.spoken(), Speech.MESSAGE)
    }

    private fun DrivingMessage.spoken() = "Tin nhắn $appName từ $sender: ${text.take(MAX_MESSAGE_CHARS)}"

    private fun inCall(): Boolean =
        audioManager.mode == AudioManager.MODE_IN_CALL || audioManager.mode == AudioManager.MODE_IN_COMMUNICATION

    // endregion

    // region Giọng đọc

    private fun startTts(enginePackage: String? = null) {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context, { status ->
            val ready = engine
            if (ready == null || tts !== ready) return@TextToSpeech
            if (status != TextToSpeech.SUCCESS) {
                _state.update { it.copy(vietnameseVoiceMissing = true) }
                return@TextToSpeech
            }
            val missing = !VietnameseVoice.apply(ready, context)
            // Bộ đọc của Samsung thường không có tiếng Việt, trong khi bộ đọc của Google thì có.
            val fallback = if (missing && enginePackage == null) VietnameseVoice.fallbackEngine(ready) else null
            if (fallback != null) {
                ready.shutdown()
                startTts(fallback)
                return@TextToSpeech
            }
            _state.update {
                it.copy(
                    vietnameseVoiceMissing = missing,
                    voices = if (missing) emptyList() else VietnameseVoice.options(ready),
                    voiceId = VietnameseVoice.selectedId(context) ?: ready.voice?.name
                )
            }
            ready.setAudioAttributes(SPEECH_ATTRIBUTES)
            ready.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) = finished(utteranceId)
                override fun onStop(utteranceId: String?, interrupted: Boolean) = finished(utteranceId)

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = finished(utteranceId)

                private fun finished(id: String?) {
                    scope?.launch {
                        pendingSpeech.remove(id)
                        if (pendingSpeech.isEmpty() && !_state.value.listening) releaseAudioFocus()
                    }
                }
            })
            ttsReady = !missing
        }, enginePackage)
        tts = engine
    }

    /** Đổi giọng rồi đọc thử một câu để người lái nghe và chọn. */
    fun chooseVoice(id: String) {
        val engine = tts ?: return
        VietnameseVoice.select(context, id)
        VietnameseVoice.apply(engine, context)
        _state.update { it.copy(voiceId = id) }
        speak(VietnameseVoice.SAMPLE, Speech.REPLY)
    }

    /** Câu quan trọng hơn sẽ ngắt câu đang đọc; cảnh báo thường bị bỏ qua nếu đang đọc câu khác để không dồn tiếng. */
    private fun speak(text: String, kind: Speech): Boolean {
        val engine = tts
        if (engine == null || !ttsReady || _state.value.listening) return false
        if (kind != Speech.REPLY && !settings.drivingVoiceEnabled) return false
        val current = pendingSpeech.values.maxOrNull()
        val queueMode = when {
            current == null || kind > current -> TextToSpeech.QUEUE_FLUSH
            kind == Speech.ALERT -> return false
            else -> TextToSpeech.QUEUE_ADD
        }
        if (queueMode == TextToSpeech.QUEUE_FLUSH) pendingSpeech.clear()
        requestAudioFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        engine.setSpeechRate(settings.drivingVoiceRate)
        val id = "pixdesk_dex_drive_${speechSeq++}"
        pendingSpeech[id] = kind
        if (engine.speak(text, queueMode, null, id) == TextToSpeech.SUCCESS) return true
        pendingSpeech.remove(id)
        if (pendingSpeech.isEmpty()) releaseAudioFocus()
        return false
    }

    // endregion

    // region Lệnh nói

    fun startListening() {
        if (_state.value.listening) {
            cancelListening()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            reply("Máy chưa có bộ nhận giọng nói. Hãy cài hoặc bật ứng dụng Google.")
            return
        }
        runCatching { tts?.stop() }
        pendingSpeech.clear()
        requestAudioFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
        _state.update { it.copy(listening = true, heard = "") }
        recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onPartialResults(partialResults: Bundle?) {
                    partialResults.bestText()?.let { text -> _state.update { it.copy(heard = text) } }
                }

                override fun onResults(results: Bundle?) {
                    val text = results.bestText().orEmpty()
                    cancelListening()
                    if (text.isBlank()) {
                        reply("Chưa nghe rõ, hãy nói lại.")
                    } else {
                        _state.update { it.copy(heard = text) }
                        onCommand(DrivingVoiceCommand.parse(text))
                    }
                }

                override fun onError(error: Int) {
                    cancelListening()
                    reply(
                        when (error) {
                            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Mất mạng nên chưa nhận được giọng nói."
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Chưa có quyền dùng micro."
                            else -> "Chưa nghe rõ, hãy nói lại."
                        }
                    )
                }

                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            )
        }
    }

    private fun cancelListening() {
        val active = recognizer ?: return
        recognizer = null
        runCatching { active.cancel(); active.destroy() }
        _state.update { it.copy(listening = false) }
        releaseAudioFocus()
    }

    private fun Bundle?.bestText(): String? =
        this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    // endregion

    // region Nhường âm thanh cho nhạc

    private var focusRequest: AudioFocusRequest? = null
    private var focusGain = 0

    private fun requestAudioFocus(gain: Int) {
        if (focusRequest != null && focusGain == gain) return
        releaseAudioFocus()
        val request = AudioFocusRequest.Builder(gain).setAudioAttributes(SPEECH_ATTRIBUTES).build()
        focusRequest = request
        focusGain = gain
        audioManager.requestAudioFocus(request)
    }

    private fun releaseAudioFocus() {
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
    }

    // endregion

    companion object {
        /** `true` khi màn lái xe trên DeX đang đọc cảnh báo, để màn lái xe trên điện thoại không đọc trùng. */
        @Volatile
        var isActive: Boolean = false
            private set
        /** Vị trí mờ hơn mức này (thường là trong nhà) thì tốc độ đi kèm không đáng tin. */
        private const val SPEED_ACCURACY_M = 40f
        private const val REFRESH_CHECK_MS = 60_000L

        private const val GPS_STALE_MS = 5_000L
        private const val OVERSPEED_REPEAT_MS = 20_000L
        private const val MAX_MESSAGE_CHARS = 200

        private val SPEECH_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }
}
