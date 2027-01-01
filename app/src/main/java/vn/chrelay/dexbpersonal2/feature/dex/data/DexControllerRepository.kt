package vn.chrelay.dexbpersonal2.feature.dex.data

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.content.ContextCompat
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.model.toSessionOptions
import com.flipafk.hub.data.CoverTvCastManager
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import vn.chrelay.dexbpersonal2.core.datastore.DexbPreferencesDataStore
import vn.chrelay.dexbpersonal2.core.ipc.DesktopDumps
import vn.chrelay.dexbpersonal2.core.ipc.DesktopPresentationHost
import vn.chrelay.dexbpersonal2.core.model.DisplayConnectionType
import vn.chrelay.dexbpersonal2.core.ipc.IDesktop
import vn.chrelay.dexbpersonal2.core.ipc.OutputBackdrop
import vn.chrelay.dexbpersonal2.core.ipc.ShellDesktopProtocol
import vn.chrelay.dexbpersonal2.core.ipc.ShellDesktopService
import vn.chrelay.dexbpersonal2.core.ipc.ShellOpenOutcome
import vn.chrelay.dexbpersonal2.core.ipc.ShellPresentOutcome
import vn.chrelay.dexbpersonal2.core.model.ControllerSessionInfo
import vn.chrelay.dexbpersonal2.core.model.DexSessionDiagnostics
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity
import vn.chrelay.dexbpersonal2.core.model.ExternalDisplayInfo
import vn.chrelay.dexbpersonal2.core.model.PrivilegeBackend
import vn.chrelay.dexbpersonal2.core.model.VerifiedDexMode
import vn.chrelay.dexbpersonal2.feature.automation.service.DisplayMonitorService
import vn.chrelay.dexbpersonal2.feature.display.data.ExternalDisplayRepository
import vn.chrelay.dexbpersonal2.feature.monitor.data.SystemMonitorRepository
import vn.chrelay.dexbpersonal2.feature.shizuku.data.ShizukuRepository
import vn.chrelay.dexbpersonal2.feature.wirelessadb.data.WirelessAdbRepository
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import kotlin.coroutines.resume

data class DexControllerSnapshot(
    val verifiedMode: VerifiedDexMode = VerifiedDexMode.NO_DISPLAY,
    val activeOutputDisplayId: Int = -1,
    val activeVirtualDisplayId: Int = -1,
    val controllerInfo: ControllerSessionInfo = ControllerSessionInfo(PrivilegeBackend.WIRELESS_ADB),
    val softKeyboardEnabled: Boolean = false,
    val phoneScreenOffEnabled: Boolean = false,
    val preferVirtualPresentation: Boolean = false,
    val isBusy: Boolean = false,
    val diagnostics: DexSessionDiagnostics = DexSessionDiagnostics(),
    val statusMessage: String = "",
    val lastError: String? = null
) {
    val isControllerReady: Boolean
        get() = controllerInfo.verifiedAlive

    val isDesktopRunning: Boolean
        get() = verifiedMode.isDesktopActive && activeOutputDisplayId > 0
}

interface DexControllerRepository {
    val state: StateFlow<DexControllerSnapshot>
    fun registerForegroundActivity(activity: Activity?)
    suspend fun startDesktop(displayId: Int? = null, forceVirtual: Boolean? = null): Result<String>
    suspend fun stopDesktop(displayId: Int? = null): Result<String>
    /** Đóng phiên nếu đang chạy, nhưng vẫn giữ bộ điều khiển và chế độ tự mở cho lần cắm sau. */
    suspend fun stopDesktopIfRunning()
    suspend fun toggleDesktop(displayId: Int? = null): Result<String>
    suspend fun setSoftKeyboard(enabled: Boolean): Result<Unit>
    suspend fun setPhoneScreenOff(off: Boolean): Result<Unit>
    /** Tắt/bật tấm nền cho phiên hiện tại, không đổi cài đặt đã lưu của người dùng. */
    suspend fun applyPhoneScreenOff(off: Boolean): Result<Unit>
    suspend fun setPreferVirtualPresentation(prefer: Boolean)
    /** Gửi một thao tác điều khiển tới desktop đang chạy. Có gọi IPC nên không chạy trên Main Thread. */
    fun remoteControl(command: (IDesktop) -> String): Result<Unit>
    /** Hỏi desktop đang chạy và lấy nguyên câu trả lời. Có gọi IPC nên không chạy trên Main Thread. */
    fun remoteQuery(query: (IDesktop) -> String): Result<String> =
        Result.failure(IllegalStateException("One UI Desktop chưa chạy."))
    suspend fun refreshVerifiedState(): DexSessionDiagnostics
    /** Nhật ký từng bước mở DeX lấy từ bộ điều khiển, để người dùng sao chép hoặc chia sẻ. */
    suspend fun sessionLog(): String
    /** Áp dụng lại DPI (tự động hoặc chỉnh tay) cho desktop đang chạy; trả về kết quả để báo cho người dùng. */
    suspend fun reapplyDesktopScale(): String = ""
    /** Gửi các mục cài đặt DeX hiện tại cho bộ điều khiển; trả về lời nhắc khi phải mở lại DeX mới đổi được. */
    suspend fun applySessionOptions(): Result<String> = Result.success("")
    /** Xoay màn rời của phiên đang chạy theo mục "Hướng màn rời". */
    suspend fun reapplyOutputRotation(): Result<Unit> = Result.success(Unit)
    /** Màn rời không hiện desktop dù phiên đang chạy: mở lại bằng cách đưa hình còn lại và nhớ cho màn đó. */
    suspend fun switchOutputRoute(): Result<String> = startDesktop()
    /** Đóng rồi mở lại desktop trên đúng màn đang dùng, cho các cài đặt chỉ đổi được lúc mở. */
    suspend fun reopenDesktop(): Result<String> = startDesktop()
    suspend fun endSession(exiting: Boolean)
}

class DexControllerRepositoryImpl(
    private val context: Context,
    private val preferencesDataStore: DexbPreferencesDataStore,
    private val wirelessAdbRepository: WirelessAdbRepository,
    private val shizukuRepository: ShizukuRepository,
    private val displayRepository: ExternalDisplayRepository,
    private val monitorRepository: SystemMonitorRepository
) : DexControllerRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ipcWorker = Executors.newSingleThreadExecutor()
    private val ownerToken: IBinder = Binder()
    private val sessionMutex = Mutex()
    private val wifiStreamLock = WifiStreamLock(context)

    private val _state = MutableStateFlow(DexControllerSnapshot())
    override val state: StateFlow<DexControllerSnapshot> = _state.asStateFlow()

    @Volatile
    private var activeService: IDesktop? = null
    @Volatile
    private var activePresentation: DesktopPresentationHost? = null
    @Volatile
    private var outputBackdrop: OutputBackdrop? = null
    @Volatile
    private var foregroundActivityRef: WeakReference<Activity>? = null
    @Volatile
    private var manuallyStoppedDisplayId: Int = -1
    @Volatile
    private var autoLaunchAttemptedDisplayId: Int = -1
    @Volatile
    private var autoLaunchJob: Job? = null

    /**
     * Quyết định tự mở DeX cho một màn vừa nối (quy tắc Tự động hóa + hồ sơ màn hình).
     * Trả về `false` khi không có quy tắc nào áp dụng, để lần đổi cài đặt sau được xét lại.
     */
    @Volatile
    var autoStartHandler: (suspend (ExternalDisplayInfo) -> Boolean)? = null

    init {
        scope.launch {
            _state.map { if (it.isDesktopRunning) it.activeOutputDisplayId else -1 }
                .distinctUntilChanged()
                .collect { outputId ->
                    displayRepository.holdSelection(outputId)
                    val output = displayRepository.state.value.connectedDisplays.firstOrNull { it.displayId == outputId }
                    wifiStreamLock.hold(output?.connectionType == DisplayConnectionType.WIRELESS_SMART_VIEW)
                }
        }
        scope.launch {
            combine(
                preferencesDataStore.preferencesFlow,
                wirelessAdbRepository.verifiedController,
                shizukuRepository.verifiedController,
                displayRepository.state
            ) { prefs, adbSvc, shiSvc, dispState ->
                QuadState(prefs, adbSvc, shiSvc, dispState)
            }.collect { (prefs, adbSvc, shiSvc, dispState) ->
                val adbAlive = adbSvc != null && runCatching { adbSvc.asBinder().pingBinder() }.getOrDefault(false)
                val shiAlive = shiSvc != null && runCatching { shiSvc.asBinder().pingBinder() }.getOrDefault(false)

                val chosenBackend: PrivilegeBackend
                val chosenService: IDesktop?
                if (prefs.preferredBackend == PrivilegeBackend.WIRELESS_ADB) {
                    if (adbAlive) {
                        chosenBackend = PrivilegeBackend.WIRELESS_ADB
                        chosenService = adbSvc
                    } else if (shiAlive) {
                        chosenBackend = PrivilegeBackend.SHIZUKU
                        chosenService = shiSvc
                    } else {
                        chosenBackend = PrivilegeBackend.WIRELESS_ADB
                        chosenService = null
                    }
                } else {
                    if (shiAlive) {
                        chosenBackend = PrivilegeBackend.SHIZUKU
                        chosenService = shiSvc
                    } else if (adbAlive) {
                        chosenBackend = PrivilegeBackend.WIRELESS_ADB
                        chosenService = adbSvc
                    } else {
                        chosenBackend = PrivilegeBackend.SHIZUKU
                        chosenService = null
                    }
                }

                val controllerChanged = chosenService !== activeService
                activeService = chosenService
                if (controllerChanged) {
                    // Màn ảo thuộc về bộ điều khiển cũ và đã mất theo nó: đóng cửa sổ cũ và cho phép tự mở lại DeX.
                    dismissPresentationSafe()
                    autoLaunchAttemptedDisplayId = -1
                }
                if (controllerChanged && chosenService != null) {
                    runCatching {
                        chosenService.attachOwner(ownerToken)
                        chosenService.setSoftKeyboard(prefs.softKeyboardEnabled)
                    }
                }

                val hasDisplays = dispState.connectedDisplays.isNotEmpty()
                val curOutput = _state.value.activeOutputDisplayId
                val outputStillPresent = curOutput > 0 && !controllerChanged && chosenService != null && dispState.connectedDisplays.any { it.displayId == curOutput }
                if (curOutput > 0 && !outputStillPresent) {
                    dismissPresentationSafe()
                    if (!controllerChanged && chosenService != null) {
                        // Rút cáp/ngắt TV: trả lại cài đặt hệ thống mà phiên DeX đã đổi tạm.
                        scope.launch { sessionMutex.withLock { runCatching { chosenService.endSession() } } }
                    }
                }
                if (manuallyStoppedDisplayId > 0 && dispState.connectedDisplays.none { it.displayId == manuallyStoppedDisplayId }) {
                    manuallyStoppedDisplayId = -1
                }
                if (autoLaunchAttemptedDisplayId > 0 && dispState.connectedDisplays.none { it.displayId == autoLaunchAttemptedDisplayId }) {
                    autoLaunchAttemptedDisplayId = -1
                    autoLaunchJob?.cancel()
                }

                val adbSnap = wirelessAdbRepository.state.value
                val shiSnap = shizukuRepository.state.value
                val controllerInfo = ControllerSessionInfo(
                    backend = chosenBackend,
                    verifiedAlive = chosenService != null,
                    uid = if (chosenBackend == PrivilegeBackend.SHIZUKU) shiSnap.shizukuUid else if (chosenService != null) 2000 else -1,
                    pid = _state.value.diagnostics.controllerPid,
                    port = if (chosenBackend == PrivilegeBackend.WIRELESS_ADB) adbSnap.activePort else 0,
                    connectedSinceMs = if (chosenBackend == PrivilegeBackend.WIRELESS_ADB) adbSnap.connectedSinceMs else shiSnap.connectedSinceMs,
                    lastError = if (chosenBackend == PrivilegeBackend.WIRELESS_ADB) adbSnap.lastError else shiSnap.lastError
                )

                _state.update { cur ->
                    val nextMode = when {
                        cur.isBusy -> cur.verifiedMode
                        !hasDisplays -> VerifiedDexMode.NO_DISPLAY
                        chosenService == null -> VerifiedDexMode.MIRRORING_ONLY
                        !outputStillPresent && cur.verifiedMode.isDesktopActive -> VerifiedDexMode.MIRRORING_ONLY
                        cur.verifiedMode == VerifiedDexMode.NO_DISPLAY -> VerifiedDexMode.MIRRORING_ONLY
                        else -> cur.verifiedMode
                    }
                    cur.copy(
                        verifiedMode = nextMode,
                        activeOutputDisplayId = if (outputStillPresent) cur.activeOutputDisplayId else -1,
                        activeVirtualDisplayId = if (outputStillPresent) cur.activeVirtualDisplayId else -1,
                        controllerInfo = controllerInfo,
                        softKeyboardEnabled = prefs.softKeyboardEnabled,
                        phoneScreenOffEnabled = prefs.phoneScreenOffEnabled,
                        preferVirtualPresentation = prefs.preferVirtualPresentation
                    )
                }

                if (controllerChanged && chosenService != null && hasDisplays) {
                    refreshVerifiedState()
                }

                // TỰ ĐỘNG CHUYỂN TỪ CHẾ ĐỘ PHẢN CHIẾU SANG SAMSUNG ONE UI DEX NGAY KHI CẮM MÀN RỜI / TV!
                val candidate = dispState.selectedDisplay
                val handler = autoStartHandler
                if (candidate != null && handler != null &&
                    chosenService != null &&
                    !_state.value.isBusy &&
                    !_state.value.isDesktopRunning &&
                    autoLaunchJob?.isActive != true &&
                    candidate.displayId != manuallyStoppedDisplayId &&
                    candidate.displayId != autoLaunchAttemptedDisplayId
                ) {
                    autoLaunchAttemptedDisplayId = candidate.displayId
                    autoLaunchJob = scope.launch {
                        if (!handler(candidate) && autoLaunchAttemptedDisplayId == candidate.displayId) {
                            autoLaunchAttemptedDisplayId = -1
                        }
                    }
                }
            }
        }
    }

    private data class QuadState(
        val prefs: vn.chrelay.dexbpersonal2.core.datastore.DexbPreferences,
        val adbSvc: IDesktop?,
        val shiSvc: IDesktop?,
        val dispState: vn.chrelay.dexbpersonal2.feature.display.data.ExternalDisplaySnapshot
    )

    override fun registerForegroundActivity(activity: Activity?) {
        foregroundActivityRef = activity?.let { WeakReference(it) }
    }

    private fun resolveTargetDisplayId(explicitId: Int?): Int {
        val snap = displayRepository.state.value
        return explicitId?.takeIf { id -> snap.connectedDisplays.any { it.displayId == id } }
            ?: snap.selectedDisplay?.displayId
            ?: -1
    }

    // Chạy trong scope của repository để việc rời màn hình cài đặt hay gập máy giữa chừng không hủy phiên đang mở;
    // sessionMutex giữ cho tự động mở, quy tắc và nút bấm không mở/đóng chồng lên nhau.
    override suspend fun startDesktop(displayId: Int?, forceVirtual: Boolean?): Result<String> =
        scope.async { sessionMutex.withLock { startDesktopLocked(displayId, forceVirtual) } }.await()

    private suspend fun startDesktopLocked(displayId: Int?, forceVirtual: Boolean?): Result<String> =
        withContext(Dispatchers.IO) {
            val targetId = resolveTargetDisplayId(displayId)
            val displayInfo = displayRepository.state.value.connectedDisplays.firstOrNull { it.displayId == targetId }
            if (targetId <= 0 || displayInfo == null) {
                val msg = "Chưa có màn hình ngoài (HDMI / USB-C / TV Smart View) đang kết nối."
                _state.update { it.copy(verifiedMode = VerifiedDexMode.NO_DISPLAY, statusMessage = msg, lastError = msg) }
                return@withContext Result.failure(IllegalStateException(msg))
            }

            val svc = activeService
            if (svc == null || !runCatching { svc.asBinder().pingBinder() }.getOrDefault(false)) {
                val msg = "Bộ điều khiển UID 2000 chưa kết nối — màn hình đang ở chế độ phản chiếu. Hãy kết nối Wireless ADB hoặc Shizuku trước."
                _state.update {
                    it.copy(
                        verifiedMode = VerifiedDexMode.MIRRORING_ONLY,
                        statusMessage = msg,
                        lastError = msg
                    )
                }
                monitorRepository.recordEvent("DexController", DiagnosticSeverity.WARN, "Chưa có quyền UID 2000", msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            val running = _state.value
            if (running.isDesktopRunning && running.activeOutputDisplayId == targetId &&
                ShellDesktopProtocol.resolveVerifiedMode(targetId, queryDiagnosticsSafe(svc, targetId)).isDesktopActive
            ) {
                return@withContext Result.success(running.statusMessage)
            }

            manuallyStoppedDisplayId = -1
            keepProcessAliveForSession()
            _state.update {
                it.copy(
                    isBusy = true,
                    verifiedMode = VerifiedDexMode.STARTING,
                    statusMessage = "Đang chuyển ${displayInfo.name} (#$targetId) từ phản chiếu sang One UI Desktop…",
                    lastError = null
                )
            }

            val savedProfile = displayRepository.getSavedProfile(displayInfo.uniqueKey)
            val useVirtualFirst = forceVirtual
                ?: (savedProfile?.preferVirtualPresentation == true || _state.value.preferVirtualPresentation)

            val rotationError = applyOutputRotation(svc, targetId).exceptionOrNull()?.message
            val wireless = displayInfo.connectionType == DisplayConnectionType.WIRELESS_SMART_VIEW
            if (wireless) CoverTvCastManager.stopAllScanning()
            runCatching { svc.setSessionOptions(pixdeskSettings().toSessionOptions().encode()) }
            runCatching { svc.setSmoothWireless(preferencesDataStore.current().smoothWirelessEnabled) }
            val outcomeResult = openOnFirstWorkingRoute(
                routes = DesktopRoute.order(
                    preferWindow = usesWindowRoute(displayInfo.uniqueKey),
                    directAllowed = !useVirtualFirst && !wireless
                ),
                open = { route ->
                    if (wireless && route != DesktopRoute.WINDOW) {
                        // Tách TV khỏi hình phản chiếu trước, chờ luồng hình ổn định rồi mới đưa desktop lên.
                        showOutputBackdrop(targetId)
                        delay(WIRELESS_SETTLE_MS)
                    }
                    val opened = when (route) {
                        DesktopRoute.DIRECT -> mapOpenOutcome(targetId, svc.openDesktop(targetId))
                        DesktopRoute.LAYER -> mapOpenOutcome(targetId, svc.openVirtualDesktop(targetId))
                        DesktopRoute.WINDOW -> launchViaVirtualPresentation(targetId, svc)
                    }
                    if (opened.isSuccess && stillMirroring(svc, targetId)) {
                        // Desktop đã nằm trên lớp hình mà màn rời vẫn phản chiếu thì mở lại lớp hình cũng vô ích.
                        val onLayer = opened.getOrThrow().first != VerifiedDexMode.DEX_ACTIVE_DIRECT
                        Result.failure(DesktopRouteException(STILL_MIRRORING_MESSAGE, layerRuledOut = onLayer))
                    } else {
                        opened
                    }
                },
                onFailed = { route, error ->
                    monitorRepository.recordEvent(
                        "DexController", DiagnosticSeverity.WARN, "${route.label} không hiện được DeX", error.message.orEmpty()
                    )
                    dismissPresentationAndWait()
                    runCatching { svc.restoreDisplay(targetId) }
                    applyOutputRotation(svc, targetId)
                }
            )

            if (outcomeResult.isSuccess) {
                val (verifiedMode, openedMsg) = outcomeResult.getOrThrow()
                val successMsg = if (rotationError == null) openedMsg else "$openedMsg $rotationError"
                if (activePresentation == null && !pixdeskSettings().autoFitDesktopScreen) {
                    runCatching {
                        svc.setDisplayScale(targetId, displayInfo.width, displayInfo.height, pixdeskSettings().desktopDpi)
                    }
                }
                val diag = queryDiagnosticsSafe(svc, targetId)
                if (_state.value.phoneScreenOffEnabled) {
                    val refused = runCatching { svc.setPhoneScreenOff(true) }.getOrElse { it.message.orEmpty() }
                    if (refused.isNotBlank()) {
                        monitorRepository.recordEvent("DexController", DiagnosticSeverity.WARN, "Giữ màn điện thoại sáng", refused)
                    }
                }
                runCatching { svc.setSoftKeyboard(_state.value.softKeyboardEnabled) }

                _state.update {
                    it.copy(
                        isBusy = false,
                        verifiedMode = verifiedMode,
                        activeOutputDisplayId = targetId,
                        activeVirtualDisplayId = diag.virtualDisplayId,
                        diagnostics = diag,
                        statusMessage = successMsg,
                        lastError = null
                    )
                }
                displayRepository.updateDisplayCapabilities(targetId, diag.canHostTasks, diag.windowingMode)
                monitorRepository.refreshHealth(diag.routedInputs, diag.controllerUid, diag.controllerPid)
                monitorRepository.recordSessionLog(
                    displayId = targetId,
                    displayName = displayInfo.name,
                    connectionType = displayInfo.connectionType.labelVi,
                    sessionMode = verifiedMode.labelVi,
                    controllerBackend = _state.value.controllerInfo.backend.labelVi,
                    success = true,
                    detail = successMsg
                )
                monitorRepository.recordEvent("DexController", DiagnosticSeverity.INFO, "One UI Desktop đã xác minh", successMsg)
                Result.success(successMsg)
            } else {
                val errMsg = outcomeResult.exceptionOrNull()?.message ?: "Không thể khởi chạy One UI Desktop."
                dismissPresentationSafe()
                runCatching { svc.setOutputRotation(targetId, 0) }
                releaseProcessKeepAlive()
                val diag = queryDiagnosticsSafe(svc, targetId)
                _state.update {
                    it.copy(
                        isBusy = false,
                        verifiedMode = VerifiedDexMode.MIRRORING_ONLY,
                        activeOutputDisplayId = -1,
                        activeVirtualDisplayId = -1,
                        diagnostics = diag,
                        statusMessage = errMsg,
                        lastError = errMsg
                    )
                }
                monitorRepository.recordSessionLog(
                    displayId = targetId,
                    displayName = displayInfo.name,
                    connectionType = displayInfo.connectionType.labelVi,
                    sessionMode = VerifiedDexMode.MIRRORING_ONLY.labelVi,
                    controllerBackend = _state.value.controllerInfo.backend.labelVi,
                    success = false,
                    detail = errMsg
                )
                monitorRepository.recordEvent("DexController", DiagnosticSeverity.ERROR, "Khởi chạy DeX thất bại", errMsg)
                Result.failure(IllegalStateException(errMsg))
            }
        }

    private val routePrefs by lazy { context.getSharedPreferences("dex_output_route", Context.MODE_PRIVATE) }

    /** `true` khi màn này hợp với cách đưa hình qua cửa sổ của ứng dụng hơn là lớp hình của bộ điều khiển. */
    private fun usesWindowRoute(displayKey: String): Boolean = routePrefs.getBoolean(displayKey, false)

    override suspend fun switchOutputRoute(): Result<String> = scope.async {
        sessionMutex.withLock {
            val targetId = _state.value.activeOutputDisplayId.takeIf { it > 0 } ?: resolveTargetDisplayId(null)
            val key = displayRepository.state.value.connectedDisplays.firstOrNull { it.displayId == targetId }?.uniqueKey
            if (key != null) routePrefs.edit().putBoolean(key, !usesWindowRoute(key)).apply()
            stopDesktopLocked(targetId)
            delay(WIRELESS_SETTLE_MS)
            startDesktopLocked(targetId, null)
        }
    }.await()

    override suspend fun reopenDesktop(): Result<String> = scope.async {
        sessionMutex.withLock {
            val targetId = _state.value.activeOutputDisplayId
            if (targetId <= 0) return@withLock Result.failure(IllegalStateException("DeX chưa chạy."))
            stopDesktopLocked(targetId)
            delay(WIRELESS_SETTLE_MS)
            startDesktopLocked(targetId, null)
        }
    }.await()

    /** Hỏi hệ thống xem màn rời còn phản chiếu điện thoại không; không đọc được thì coi như đã ổn. */
    private suspend fun stillMirroring(svc: IDesktop, displayId: Int): Boolean {
        repeat(4) {
            val dump = runCatching { svc.exec("dumpsys display | grep -E 'mDisplayId=|mHasContent='") }.getOrDefault("")
            if (DesktopDumps.hasOwnContent(dump, displayId) != false) return false
            delay(500L)
        }
        return true
    }

    private suspend fun mapOpenOutcome(
        targetId: Int,
        reply: String
    ): Result<Pair<VerifiedDexMode, String>> = when (val parsed = ShellDesktopProtocol.parseOpenResult(reply)) {
        is ShellOpenOutcome.DirectActive ->
            Result.success(VerifiedDexMode.DEX_ACTIVE_DIRECT to "Samsung DeX đang chạy trực tiếp trên màn rời.")
        is ShellOpenOutcome.VirtualAlreadyActive -> {
            showOutputBackdrop(targetId)
            Result.success(VerifiedDexMode.DEX_ACTIVE_VIRTUAL to "Samsung DeX đang chạy trên màn rời.")
        }
        is ShellOpenOutcome.FallbackActive -> {
            showOutputBackdrop(targetId)
            Result.success(VerifiedDexMode.DEX_ACTIVE_FALLBACK to FALLBACK_MESSAGE)
        }
        is ShellOpenOutcome.PresentationRequired -> Result.failure(
            DesktopRouteException("Bộ điều khiển không tạo được lớp hình (${parsed.reason}).", layerRuledOut = true)
        )
        is ShellOpenOutcome.Error -> Result.failure(IllegalStateException(parsed.message))
    }

    private suspend fun showOutputBackdrop(displayId: Int) = withContext(Dispatchers.Main) {
        if (activePresentation != null || outputBackdrop?.display?.displayId == displayId) return@withContext
        val display = displayRepository.getPhysicalDisplay(displayId) ?: return@withContext
        outputBackdrop?.dismiss()
        val shown = OutputBackdrop.show(context, display)
        outputBackdrop = shown.getOrNull()
        shown.exceptionOrNull()?.let {
            monitorRepository.recordEvent(
                "DexController", DiagnosticSeverity.WARN, "Không giữ được nội dung riêng trên màn rời",
                "${it.javaClass.simpleName}: ${it.message}. Hãy cấp quyền Hiển thị trên ứng dụng khác nếu màn rời vẫn phản chiếu."
            )
        }
    }

    private suspend fun launchViaVirtualPresentation(
        displayId: Int,
        svc: IDesktop
    ): Result<Pair<VerifiedDexMode, String>> {
        val physicalDisplay = displayRepository.getPhysicalDisplay(displayId)
            ?: return Result.failure(IllegalStateException("Màn hình ngoài #$displayId đã ngắt."))

        return suspendCancellableCoroutine { cont ->
            mainHandler.post {
                val existing = activePresentation
                if (existing != null && existing.outputDisplayId == displayId &&
                    existing.controllerBinder === svc.asBinder()
                ) {
                    existing.whenReady { out ->
                        if (cont.isActive) cont.resume(mapPresentOutcome(out))
                    }
                    return@post
                }
                dismissPresentationSafe()

                val created = DesktopPresentationHost.showWithFallback(
                    appContext = context,
                    foregroundActivity = foregroundActivityRef?.get(),
                    display = physicalDisplay,
                    controller = svc,
                    worker = ipcWorker,
                    mainHandler = mainHandler,
                    onReady = { out ->
                        if (cont.isActive) cont.resume(mapPresentOutcome(out))
                    },
                    onClosed = { closed ->
                        val closedId = closed.outputDisplayId
                        val replaced = activePresentation != null && activePresentation !== closed
                        if (activePresentation === closed) {
                            activePresentation = null
                        }
                        if (!replaced && _state.value.activeOutputDisplayId == closedId) {
                            _state.update { cur ->
                                cur.copy(
                                    activeOutputDisplayId = -1,
                                    activeVirtualDisplayId = -1,
                                    verifiedMode = if (displayRepository.state.value.connectedDisplays.isNotEmpty()) {
                                        VerifiedDexMode.MIRRORING_ONLY
                                    } else {
                                        VerifiedDexMode.NO_DISPLAY
                                    }
                                )
                            }
                        }
                    }
                )
                if (created.isFailure) {
                    val ex = created.exceptionOrNull()
                    if (cont.isActive) {
                        cont.resume(
                            Result.failure(
                                IllegalStateException(
                                    "Không thể mở cửa sổ Presentation trên #$displayId: ${ex?.message ?: ex?.javaClass?.simpleName}"
                                )
                            )
                        )
                    }
                    return@post
                }
                activePresentation = created.getOrThrow()
            }
        }
    }

    private fun mapPresentOutcome(outcome: ShellPresentOutcome): Result<Pair<VerifiedDexMode, String>> {
        return when (outcome) {
            is ShellPresentOutcome.VirtualActive -> Result.success(
                if (outcome.isFallback) VerifiedDexMode.DEX_ACTIVE_FALLBACK to FALLBACK_MESSAGE
                else VerifiedDexMode.DEX_ACTIVE_VIRTUAL to "Samsung DeX đang chạy trên màn rời."
            )
            is ShellPresentOutcome.Error -> Result.failure(IllegalStateException(outcome.message))
        }
    }

    override suspend fun stopDesktop(displayId: Int?): Result<String> =
        scope.async { sessionMutex.withLock { stopDesktopLocked(displayId) } }.await()

    private suspend fun stopDesktopLocked(displayId: Int?): Result<String> = withContext(Dispatchers.IO) {
        val targetId = displayId
            ?: _state.value.activeOutputDisplayId.takeIf { it > 0 }
            ?: resolveTargetDisplayId(null)
        if (targetId > 0) {
            manuallyStoppedDisplayId = targetId
        }
        _state.update { it.copy(isBusy = true, verifiedMode = VerifiedDexMode.STOPPING) }

        dismissPresentationSafe()
        val svc = activeService
        val reply = if (svc != null && targetId > 0) {
            runCatching { svc.restoreDisplay(targetId) }.getOrElse { "Lỗi khôi phục: ${it.message}" }
        } else {
            "Đã đóng phiên One UI Desktop."
        }
        val hasDisplays = displayRepository.state.value.connectedDisplays.isNotEmpty()
        val diag = if (svc != null && targetId > 0) queryDiagnosticsSafe(svc, targetId) else DexSessionDiagnostics()

        _state.update {
            it.copy(
                isBusy = false,
                verifiedMode = if (hasDisplays) VerifiedDexMode.MIRRORING_ONLY else VerifiedDexMode.NO_DISPLAY,
                activeOutputDisplayId = -1,
                activeVirtualDisplayId = -1,
                diagnostics = diag,
                statusMessage = reply,
                lastError = null
            )
        }
        releaseProcessKeepAlive()
        monitorRepository.recordEvent("DexController", DiagnosticSeverity.INFO, "Đã dừng phiên DeX", reply)
        Result.success(reply)
    }

    override suspend fun stopDesktopIfRunning() {
        val snap = _state.value
        if (snap.isDesktopRunning) stopDesktop(snap.activeOutputDisplayId)
    }

    override suspend fun toggleDesktop(displayId: Int?): Result<String> {
        val targetId = resolveTargetDisplayId(displayId)
        val currentlyActiveOnTarget = _state.value.isDesktopRunning && _state.value.activeOutputDisplayId == targetId
        return if (currentlyActiveOnTarget) {
            stopDesktop(targetId)
        } else {
            startDesktop(targetId)
        }
    }

    override suspend fun setSoftKeyboard(enabled: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        preferencesDataStore.setSoftKeyboardEnabled(enabled)
        val svc = activeService ?: return@withContext Result.success(Unit)
        val err = runCatching { svc.setSoftKeyboard(enabled) }.getOrElse { it.message.orEmpty() }
        if (err.isBlank()) {
            _state.update { it.copy(softKeyboardEnabled = enabled, statusMessage = if (enabled) "Đã bật bàn phím ảo trên DeX" else "Đã tắt bàn phím ảo khi gắn phím cứng") }
            Result.success(Unit)
        } else {
            _state.update { it.copy(lastError = err, statusMessage = err) }
            Result.failure(IllegalStateException(err))
        }
    }

    override suspend fun setPhoneScreenOff(off: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        preferencesDataStore.setPhoneScreenOffEnabled(off)
        if (activeService == null) return@withContext Result.success(Unit)
        if (!_state.value.isDesktopRunning && off) {
            _state.update { it.copy(phoneScreenOffEnabled = true, statusMessage = "Đã lưu: khi DeX chạy, màn điện thoại sẽ tắt sau vài giây không chạm.") }
            return@withContext Result.success(Unit)
        }
        _state.update { it.copy(phoneScreenOffEnabled = off) }
        applyPhoneScreenOff(off)
    }

    override suspend fun applyPhoneScreenOff(off: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        val svc = activeService
            ?: return@withContext Result.failure(IllegalStateException("Bộ điều khiển chưa kết nối."))
        val err = runCatching { svc.setPhoneScreenOff(off) }.getOrElse { it.message.orEmpty() }
        if (err.isBlank()) {
            _state.update { it.copy(statusMessage = if (off) "Màn điện thoại sẽ tắt sau vài giây không chạm. Bấm nút nguồn để bật lại." else "Đã bật lại màn hình điện thoại") }
            Result.success(Unit)
        } else {
            _state.update { it.copy(lastError = err, statusMessage = err) }
            Result.failure(IllegalStateException(err))
        }
    }

    override fun remoteQuery(query: (IDesktop) -> String): Result<String> {
        val svc = activeService
        if (svc == null || !_state.value.isDesktopRunning) {
            return Result.failure(IllegalStateException("One UI Desktop chưa chạy."))
        }
        return runCatching { query(svc) }
    }

    override fun remoteControl(command: (IDesktop) -> String): Result<Unit> {
        val error = remoteQuery(command).getOrElse { it.message ?: it.javaClass.simpleName }
        return if (error.isBlank()) Result.success(Unit) else Result.failure(IllegalStateException(error))
    }

    override suspend fun sessionLog(): String = withContext(Dispatchers.IO) {
        val snap = _state.value
        val summary = "Trạng thái: ${snap.verifiedMode.labelVi}\nThông báo: ${snap.lastError ?: snap.statusMessage}"
        val detail = activeService?.let { svc -> runCatching { svc.getSessionLog() }.getOrElse { "Không đọc được nhật ký: ${it.message}" } }
            ?: "Bộ điều khiển chưa kết nối nên chưa có nhật ký. Hãy kết nối ADB không dây hoặc Shizuku trước."
        "$summary\n$detail"
    }

    override suspend fun setPreferVirtualPresentation(prefer: Boolean) {
        preferencesDataStore.setPreferVirtualPresentation(prefer)
        _state.update { it.copy(preferVirtualPresentation = prefer) }
    }

    override suspend fun refreshVerifiedState(): DexSessionDiagnostics = withContext(Dispatchers.IO) {
        displayRepository.refreshDisplays()
        val targetId = resolveTargetDisplayId(null)
        val svc = activeService
        if (svc == null || !runCatching { svc.asBinder().pingBinder() }.getOrDefault(false)) {
            val empty = DexSessionDiagnostics(note = "Chưa có kết nối UID 2000 được xác minh.")
            _state.update {
                it.copy(
                    verifiedMode = if (targetId > 0) VerifiedDexMode.MIRRORING_ONLY else VerifiedDexMode.NO_DISPLAY,
                    diagnostics = empty
                )
            }
            return@withContext empty
        }

        val diag = queryDiagnosticsSafe(svc, targetId)
        // Đang mở/đóng phiên: để luồng đó tự cập nhật trạng thái, không ghi đè giữa chừng.
        if (_state.value.isBusy) return@withContext diag
        val modeNow = ShellDesktopProtocol.resolveVerifiedMode(targetId, diag)
        _state.update {
            it.copy(
                verifiedMode = modeNow,
                activeOutputDisplayId = if (modeNow.isDesktopActive) targetId else -1,
                activeVirtualDisplayId = diag.virtualDisplayId,
                diagnostics = diag,
                controllerInfo = it.controllerInfo.copy(
                    uid = diag.controllerUid.takeIf { u -> u >= 0 } ?: it.controllerInfo.uid,
                    pid = diag.controllerPid.takeIf { p -> p > 0 } ?: it.controllerInfo.pid
                )
            )
        }
        if (targetId > 0) {
            displayRepository.updateDisplayCapabilities(targetId, diag.canHostTasks, diag.windowingMode)
        }
        monitorRepository.refreshHealth(diag.routedInputs, diag.controllerUid, diag.controllerPid)
        diag
    }

    override suspend fun endSession(exiting: Boolean) = withContext(Dispatchers.IO) {
        dismissPresentationSafe()
        val svc = activeService
        if (svc != null) {
            runCatching {
                if (exiting) svc.destroy() else svc.endSession()
            }
        }
        _state.update {
            it.copy(
                isBusy = false,
                activeOutputDisplayId = -1,
                activeVirtualDisplayId = -1,
                verifiedMode = if (displayRepository.state.value.connectedDisplays.isNotEmpty()) {
                    VerifiedDexMode.MIRRORING_ONLY
                } else {
                    VerifiedDexMode.NO_DISPLAY
                }
            )
        }
    }

    /** Giữ tiến trình ở chế độ foreground trong lúc xuất DeX, vì cửa sổ Presentation thuộc về tiến trình này. */
    private fun keepProcessAliveForSession() {
        runCatching {
            ContextCompat.startForegroundService(context, Intent(context, DisplayMonitorService::class.java))
        }
    }

    /** Khi không có tự động mở DeX nào, dịch vụ giám sát chỉ cần chạy trong lúc có phiên. */
    private suspend fun releaseProcessKeepAlive() {
        if (preferencesDataStore.current().autoOpenDexEnabled) return
        if (displayRepository.observeSavedProfiles().first().any { it.autoLaunchDex }) return
        runCatching { context.stopService(Intent(context, DisplayMonitorService::class.java)) }
    }

    private fun pixdeskSettings() = AppRepository(context).loadPixdeskSettings()

    override suspend fun applySessionOptions(): Result<String> = withContext(Dispatchers.IO) {
        val svc = activeService ?: return@withContext Result.success("")
        runCatching { svc.setSessionOptions(pixdeskSettings().toSessionOptions().encode()) }
    }

    override suspend fun reapplyOutputRotation(): Result<Unit> = withContext(Dispatchers.IO) {
        val snap = _state.value
        val svc = activeService
        if (!snap.isDesktopRunning || svc == null) {
            Result.success(Unit)
        } else {
            applyOutputRotation(svc, snap.activeOutputDisplayId)
        }
    }

    private fun applyOutputRotation(svc: IDesktop, displayId: Int): Result<Unit> = runCatching {
        val error = svc.setOutputRotation(displayId, pixdeskSettings().desktopRotationDegrees)
        if (error.isNotEmpty()) throw IllegalStateException(error)
    }.onFailure {
        if (ShellDesktopService.REOPEN_NEEDED in it.message.orEmpty()) return@onFailure
        monitorRepository.recordEvent("DexController", DiagnosticSeverity.WARN, "Chưa xoay được màn rời", it.message.orEmpty())
    }

    override suspend fun reapplyDesktopScale(): String {
        val snap = _state.value
        if (!snap.isDesktopRunning) return ""
        val window = activePresentation
        if (window != null) {
            mainHandler.post { window.reapplyDesktopScale() }
            return ""
        }
        return withContext(Dispatchers.IO) {
            val svc = activeService ?: return@withContext ""
            val info = displayRepository.state.value.connectedDisplays
                .firstOrNull { it.displayId == snap.activeOutputDisplayId } ?: return@withContext ""
            val settings = pixdeskSettings()
            runCatching {
                if (settings.autoFitDesktopScreen) {
                    svc.setDisplayScale(info.displayId, 0, 0, 0)
                } else {
                    svc.setDisplayScale(info.displayId, info.width, info.height, settings.desktopDpi)
                }
            }.getOrElse { "Chưa đổi được cỡ hiển thị: ${it.message}" }
        }
    }

    private fun queryDiagnosticsSafe(svc: IDesktop, displayId: Int): DexSessionDiagnostics {
        return runCatching {
            ShellDesktopProtocol.parseDiagnosticsJson(svc.getDiagnostics(displayId))
        }.getOrDefault(DexSessionDiagnostics(displayId = displayId))
    }

    /** Cửa sổ cũ đóng xong sẽ nhờ bộ điều khiển dọn màn ảo; phải chờ lệnh đó chạy hết kẻo nó đóng nhầm phiên mở kế tiếp. */
    private suspend fun dismissPresentationAndWait() {
        dismissPresentationSafe()
        val drained = CompletableDeferred<Unit>()
        mainHandler.post { ipcWorker.execute { drained.complete(Unit) } }
        withTimeoutOrNull(DISMISS_TIMEOUT_MS) { drained.await() }
    }

    private fun dismissPresentationSafe() {
        val current = activePresentation
        val backdrop = outputBackdrop
        activePresentation = null
        outputBackdrop = null
        if (current == null && backdrop == null) return
        mainHandler.post {
            runCatching { current?.dismiss() }
            runCatching { backdrop?.dismiss() }
        }
    }

    private companion object {
        const val WIRELESS_SETTLE_MS = 800L
        const val DISMISS_TIMEOUT_MS = 5_000L
        const val STILL_MIRRORING_MESSAGE =
            "Màn rời vẫn chỉ phản chiếu điện thoại nên DeX chưa hiện được. Hãy cho Pixdesk quyền Hiển thị trên ứng dụng khác, " +
                "ngắt rồi nối lại TV và thử lại."
        const val FALLBACK_MESSAGE =
            "One UI không mở Samsung DeX nên Pixdesk đã mở desktop riêng trên màn rời. Hãy gửi nhật ký DeX để biết lý do."
    }
}
