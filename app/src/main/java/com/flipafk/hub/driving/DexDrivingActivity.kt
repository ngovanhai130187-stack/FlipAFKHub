package com.flipafk.hub.driving

import android.os.Build
import android.graphics.Rect
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.dexb.DexOnly
import com.flipafk.hub.dexb.DexbEngineManager
import com.flipafk.hub.dexb.DexbRemote
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.service.PixdeskNotificationListenerService
import com.flipafk.hub.ui.driving.DexDrivingActions
import com.flipafk.hub.ui.driving.DexDrivingScreen
import com.flipafk.hub.ui.openDeviceLocationSettings
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import vn.chrelay.dexbpersonal2.core.ipc.DesktopTiling
import vn.chrelay.dexbpersonal2.core.ipc.ShellDesktopProtocol

/**
 * Màn lái xe cho màn rời: bản đồ, tốc độ, nhạc, cuộc gọi và lệnh nói trên một màn hình, nút lớn, ít thao tác.
 * Mở từ biểu tượng "Lái xe" trong DeX hoặc từ màn lái xe trên điện thoại.
 */
class DexDrivingActivity : ComponentActivity(), DexDrivingActions {

    private lateinit var repository: AppRepository
    private lateinit var quickActions: QuickActionsController
    private lateinit var prefs: DrivingPrefs
    private lateinit var copilot: DrivingCopilot

    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        copilot.restartLocation()
        if (!granted(Manifest.permission.ACCESS_COARSE_LOCATION) && !granted(Manifest.permission.ACCESS_FINE_LOCATION)) explainRefused("vị trí")
    }
    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) copilot.startListening() else explainRefused("micro")
    }
    private val callPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pendingCall?.let { placeCall(it, direct = granted) }
        pendingCall = null
    }
    private val contactPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.data?.let(::saveContact)
    }
    private val bluetoothPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) ObdReader.connect(this) else explainRefused("Thiết bị ở gần")
    }
    private var pendingCall: DrivingContact? = null
    private var askedAtMs = 0L

    /** Đã từ chối hai lần thì Android tự đóng hộp xin quyền ngay lập tức; khi đó phải bật trong Cài đặt. */
    private fun explainRefused(name: String) {
        if (SystemClock.elapsedRealtime() - askedAtMs > INSTANT_REFUSAL_MS) {
            copilot.reply("Chưa có quyền $name nên chưa dùng được.")
            return
        }
        copilot.reply("Quyền $name đang bị tắt. Hãy bật trong mục Quyền.")
        startHere(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) notePlacing(intent)
        if (moveToDesktop(DexbEngineManager.get(applicationContext).uiState.value.desktopDisplayId)) return
        repository = AppRepository(applicationContext)
        repository.loadPixdeskSettings()
        quickActions = QuickActionsController(applicationContext)
        prefs = DrivingPrefs.get(this)
        copilot = DrivingCopilot(applicationContext, ::onVoiceCommand)

        enableEdgeToEdge()
        hideSystemBars()
        // Mở trên điện thoại trước rồi mới bật DeX: chuyển sang màn rời ngay khi desktop sẵn sàng.
        lifecycleScope.launch {
            DexbEngineManager.get(applicationContext).uiState.map { it.desktopDisplayId }.distinctUntilChanged()
                .collect { moveToDesktop(it) }
        }
        setContent {
            val drive by copilot.state.collectAsState()
            val route by DrivingRouteEngine.state.collectAsState()
            KeepAwakeWhileDriving(drive.speedKmh, route.isRouteActive || route.isDemoSimulating)
            Box(Modifier.fillMaxSize().background(Color(0xFF05080F)).windowInsetsPadding(WindowInsets.safeDrawing)) {
                DexDrivingScreen(copilot = copilot, prefs = prefs, actions = this@DexDrivingActivity)
            }
        }

        if (savedInstanceState == null && !granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            requestLocation()
            // Tự hỏi lúc mở màn thì không tự nhảy sang Cài đặt khi bị từ chối.
            askedAtMs = 0L
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        notePlacing(intent)
    }

    private fun notePlacing(intent: Intent?) {
        if (intent?.getBooleanExtra(ShellDesktopProtocol.EXTRA_PLACED_BY_DEX, false) == true) placedAtMs = SystemClock.elapsedRealtime()
    }

    /** Bộ điều khiển vừa mở màn này và đang đưa nó lên desktop; tự đóng lúc này là phá ngang việc đó. */
    private val beingPlaced get() = placedAtMs >= 0 && SystemClock.elapsedRealtime() - placedAtMs < PLACING_MS
    private var placedAtMs = -1L

    override fun onStart() {
        super.onStart()
        if (!::copilot.isInitialized) return
        copilot.start()
        PixdeskNotificationListenerService.refreshNow()
    }

    override fun onStop() {
        if (::copilot.isInitialized) {
            copilot.stop()
            ObdReader.stop()
        }
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        hideSystemBars()
    }

    /** Đang nằm trên màn trong hoặc màn ngoài của điện thoại, không phải màn rời. */
    private val onPhone: Boolean
        get() {
            @Suppress("DEPRECATION")
            val here = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else windowManager.defaultDisplay
            return (here?.displayId ?: Display.DEFAULT_DISPLAY) <= COVER_DISPLAY
        }

    /** DeX đang chạy thì màn này chỉ chạy trên màn rời: đóng bản trên điện thoại rồi mở lại ở đó. */
    private fun moveToDesktop(desktopDisplayId: Int): Boolean {
        if (isFinishing || beingPlaced || !onPhone || !DexbRemote.isRunning) return false
        if (!DexOnly.applies(AppRepository.settingsFlow.value.dexOnlyMode, desktopDisplayId, Display.DEFAULT_DISPLAY)) return false
        val app = applicationContext
        finishAndRemoveTask()
        DexOnly.openFeature(app, DexDrivingActivity::class.java) { error ->
            Toast.makeText(app, error ?: "Lái xe đang mở trên màn hình DeX.", Toast.LENGTH_LONG).show()
        }
        return true
    }

    private fun hideSystemBars() {
        // Trên điện thoại giữ thanh hệ thống để luôn thoát ra được, và nút của màn lái xe không nằm đè lên chúng.
        if (onPhone) return
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            // Trong cửa sổ thì chừa thanh tiêu đề của One UI, nếu không nó nằm đè lên màn lái xe.
            hide(
                if (isInMultiWindowMode) WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars()
                else WindowInsetsCompat.Type.systemBars()
            )
        }
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    // region DexDrivingActions

    override fun exit() = finishAndRemoveTask()

    override fun requestLocation() {
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            if (!startHere(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))) openDeviceLocationSettings(this)
        } else {
            askedAtMs = SystemClock.elapsedRealtime()
            locationPermission.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        }
    }

    override fun listen() {
        if (granted(Manifest.permission.RECORD_AUDIO)) {
            copilot.startListening()
        } else {
            askedAtMs = SystemClock.elapsedRealtime()
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    override fun updateSettings(transform: (PixdeskSettings) -> PixdeskSettings) {
        val before = AppRepository.settingsFlow.value
        val after = transform(before)
        repository.savePixdeskSettings(after)
        if (after.drivingVehicleType != before.drivingVehicleType) copilot.setVehicleChanged()
    }

    override fun navigateTo(query: String) {
        val nav = DrivingRouteEngine.state.value
        if (query.isBlank()) return
        if (!nav.hasRealGpsFix) {
            copilot.reply("Chưa có vị trí GPS nên chưa tính được đường đi.")
            return
        }
        copilot.reply("Đang tìm đường tới $query.")
        DrivingRouteEngine.requestRouteToQuery(applicationContext, nav.currentLat, nav.currentLon, query)
    }

    override fun navigateTo(place: PlaceSearchResult) = navigateTo(place.lat, place.lon, place.title)

    private fun navigateTo(lat: Double, lon: Double, label: String) {
        val nav = DrivingRouteEngine.state.value
        if (!nav.hasRealGpsFix) {
            copilot.reply("Chưa có vị trí GPS nên chưa tính được đường đi.")
            return
        }
        DrivingRouteEngine.requestRouteToCoordinate(nav.currentLat, nav.currentLon, lat, lon, label)
    }

    override fun navigateToParkedCar() {
        val parked = prefs.state.value.parkedCar
        if (parked == null) copilot.reply("Chưa lưu chỗ đỗ xe.") else navigateTo(parked.lat, parked.lon, "Chỗ đỗ xe của bạn")
    }

    override fun saveParkedCar() {
        val nav = DrivingRouteEngine.state.value
        if (!nav.hasRealGpsFix) {
            copilot.reply("Chưa có vị trí GPS nên chưa lưu được chỗ đỗ.")
            return
        }
        prefs.update { it.copy(parkedCar = ParkedCar(nav.currentLat, nav.currentLon, System.currentTimeMillis())) }
        copilot.reply("Đã nhớ chỗ đỗ xe.")
    }

    /** Mở Google Maps trên cùng màn hình, kèm điểm đến đang dẫn nếu có. */
    override fun openGoogleMaps() {
        val nav = DrivingRouteEngine.state.value
        val intent = if (nav.isRouteActive && nav.destinationLat != 0.0) {
            Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${nav.destinationLat},${nav.destinationLon}&mode=d"))
                .setPackage(GOOGLE_MAPS)
        } else {
            packageManager.getLaunchIntentForPackage(GOOGLE_MAPS)
        }
        if (intent == null || !startHere(intent)) copilot.reply("Không mở được Google Maps.")
    }

    override fun openMusicApp() {
        val current = PixdeskNotificationListenerService.mediaSnapshot.value.packageName
        val intent = (listOf(current) + MUSIC_APPS).filter { it.isNotBlank() }
            .firstNotNullOfOrNull { packageManager.getLaunchIntentForPackage(it) }
        if (intent == null || !startHere(intent)) copilot.reply("Không tìm thấy ứng dụng nghe nhạc.")
    }

    override fun mediaKey(keyCode: Int) = PixdeskNotificationListenerService.sendMediaAction(applicationContext, keyCode)

    override fun stepVolume(delta: Int) = quickActions.stepMediaVolume(delta)

    override fun chooseVoice(id: String) = copilot.chooseVoice(id)

    override fun refreshFuelPrices() = FuelPrices.refresh(applicationContext, force = true)

    override fun refreshToday() = DrivingToday.refresh(applicationContext, force = true)

    override fun readNews() = copilot.readNews()

    override fun openLink(url: String) {
        if (!url.startsWith("https://")) return
        if (!startHere(Intent(Intent.ACTION_VIEW, Uri.parse(url)))) copilot.reply("Không mở được bài này.")
    }

    override fun connectObd(address: String?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !granted(Manifest.permission.BLUETOOTH_CONNECT)) {
            askedAtMs = SystemClock.elapsedRealtime()
            bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            ObdReader.connect(this, address)
        }
    }

    /** Mở Gemini thành cửa sổ nhỏ ở góc phải khi màn hình cho phép, để bản đồ vẫn hiện. */
    override fun openGemini() {
        val intent = packageManager.getLaunchIntentForPackage(GEMINI)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent == null) {
            copilot.reply("Máy chưa cài ứng dụng Gemini.")
            return
        }
        if (!startHere(intent, widthPart = 0.36f)) copilot.reply("Không mở được Gemini.")
    }

    override fun openNotificationAccess() {
        if (!startHere(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))) quickActions.openNotificationListenerSettings()
    }

    override fun answerCall() {
        if (!DrivingInbox.answerCall(this)) copilot.reply("Không nghe được từ đây. Hãy nghe trên điện thoại.")
    }

    override fun endCall() {
        if (!DrivingInbox.endCall(this)) copilot.reply("Không cúp được từ đây. Hãy cúp trên điện thoại.")
    }

    override fun call(contact: DrivingContact) {
        if (granted(Manifest.permission.CALL_PHONE)) {
            placeCall(contact, direct = true)
        } else {
            pendingCall = contact
            callPermission.launch(Manifest.permission.CALL_PHONE)
        }
    }

    override fun pickContact() {
        val pick = Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)
        try {
            contactPicker.launch(pick)
        } catch (_: ActivityNotFoundException) {
            copilot.reply("Máy không mở được danh bạ.")
        }
    }

    // endregion

    private fun placeCall(contact: DrivingContact, direct: Boolean) {
        val uri = Uri.fromParts("tel", contact.number, null)
        if (!startHere(Intent(if (direct) Intent.ACTION_CALL else Intent.ACTION_DIAL, uri))) {
            copilot.reply("Không gọi được từ màn này. Hãy gọi trên điện thoại.")
        }
    }

    private fun saveContact(uri: Uri) {
        val columns = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val picked = runCatching {
            contentResolver.query(uri, columns, null, null, null)?.use { c ->
                if (c.moveToFirst()) DrivingContact(c.getString(0).orEmpty(), c.getString(1).orEmpty()) else null
            }
        }.getOrNull()?.takeIf { it.number.isNotBlank() } ?: return
        prefs.update { state ->
            state.copy(contacts = (state.contacts.filter { it.number != picked.number } + picked).takeLast(DrivingPrefs.MAX_CONTACTS))
        }
    }

    /** Cửa sổ sát mép phải của desktop, để bản đồ bên trái vẫn thấy được; `null` khi đang chạy trên điện thoại. */
    private fun besideMap(widthPart: Float): Bundle? {
        val here = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else null) ?: return null
        if (here.displayId == Display.DEFAULT_DISPLAY) return null
        val screen = DisplayMetrics()
        @Suppress("DEPRECATION")
        here.getRealMetrics(screen)
        val work = DesktopTiling.work(
            screen.widthPixels, screen.heightPixels, (DesktopTiling.TASKBAR_DP * screen.density).toInt()
        )
        val left = work.right - (work.width * widthPart).toInt()
        return CoverAppLauncher.buildDesktopOptions(here.displayId, Rect(left, work.top, work.right, work.bottom), true).toBundle()
    }

    /** Mở app ngay trên màn đang hiện; nếu One UI từ chối thì nhờ bộ điều khiển DeX mở. */
    private fun startHere(intent: Intent, widthPart: Float = 0.5f): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val beside = besideMap(widthPart)
        if (beside != null && runCatching { startActivity(intent, beside) }.isSuccess) return true
        if (runCatching { startActivity(intent) }.isSuccess) return true
        val component = intent.component ?: intent.`package`
            ?.let { packageManager.getLaunchIntentForPackage(it)?.component } ?: return false
        if (!DexbRemote.isRunning) return false
        return DexbEngineManager.get(applicationContext)
            .launchOnDesktop(DexbRemote.desktopDisplayId, component.flattenToString(), fullscreen = false) { result ->
                if (result.isFailure) copilot.reply("Không mở được ứng dụng trên màn rời.")
            }
    }

    private fun onVoiceCommand(command: DrivingVoiceCommand) {
        val settings = AppRepository.settingsFlow.value
        when (command) {
            DrivingVoiceCommand.GoHome -> goSaved(settings.drivingHomeAddress, "nhà")
            DrivingVoiceCommand.GoWork -> goSaved(settings.drivingWorkAddress, "công ty")
            DrivingVoiceCommand.FindParkedCar -> navigateToParkedCar()
            is DrivingVoiceCommand.GoNearby -> navigateTo(command.place.query)
            is DrivingVoiceCommand.GoTo -> navigateTo(command.destination)
            DrivingVoiceCommand.StopNavigation -> {
                DrivingRouteEngine.clearRoute()
                copilot.reply("Đã dừng dẫn đường.")
            }
            DrivingVoiceCommand.OpenGoogleMaps -> openGoogleMaps()
            DrivingVoiceCommand.ShowTraffic -> {
                prefs.update { it.copy(showTraffic = true, roadView3d = false) }
                copilot.reply("Đã bật lớp giao thông trên bản đồ.")
            }
            DrivingVoiceCommand.MusicPlay ->
                if (!PixdeskNotificationListenerService.mediaSnapshot.value.isPlaying) mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            DrivingVoiceCommand.MusicPause ->
                if (PixdeskNotificationListenerService.mediaSnapshot.value.isPlaying) mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            DrivingVoiceCommand.MusicNext -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            DrivingVoiceCommand.MusicPrevious -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            DrivingVoiceCommand.VolumeUp -> stepVolume(2)
            DrivingVoiceCommand.VolumeDown -> stepVolume(-2)
            is DrivingVoiceCommand.Call -> callByName(command.name)
            DrivingVoiceCommand.AnswerCall -> answerCall()
            DrivingVoiceCommand.RejectCall -> endCall()
            DrivingVoiceCommand.ReadMessage -> copilot.readLatestMessage()
            DrivingVoiceCommand.ReadFuelPrice -> copilot.readFuelPrice()
            DrivingVoiceCommand.ReadNews -> copilot.readNews()
            DrivingVoiceCommand.ReadWeather -> copilot.readWeather()
            DrivingVoiceCommand.OpenGemini -> openGemini()
            is DrivingVoiceCommand.Unknown -> copilot.reply("Tôi chưa hiểu: ${command.heard}.")
        }
    }

    private fun goSaved(address: String, name: String) {
        if (address.isBlank()) copilot.reply("Chưa có địa chỉ $name. Hãy thêm trong Cài đặt khi xe dừng.")
        else navigateTo(address)
    }

    private fun callByName(name: String) {
        val wanted = foldVietnamese(name)
        val match = prefs.state.value.contacts.firstOrNull {
            val saved = foldVietnamese(it.name)
            saved.contains(wanted) || wanted.contains(saved)
        }
        if (match == null) copilot.reply("Không có $name trong danh sách gọi nhanh.") else call(match)
    }

    private companion object {
        const val COVER_DISPLAY = 1
        const val PLACING_MS = 12_000L
        const val INSTANT_REFUSAL_MS = 700L
        const val GEMINI = "com.google.android.apps.bard"
        const val GOOGLE_MAPS = "com.google.android.apps.maps"
        val MUSIC_APPS = listOf(
            "com.spotify.music",
            "com.google.android.apps.youtube.music",
            "com.zing.mp3",
            "ht.nct",
            "com.soundcloud.android",
            "com.sec.android.app.music"
        )
    }
}
