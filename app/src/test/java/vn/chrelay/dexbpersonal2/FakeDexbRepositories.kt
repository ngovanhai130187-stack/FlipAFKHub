package vn.chrelay.dexbpersonal2

import android.app.Activity
import android.view.Display
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import vn.chrelay.dexbpersonal2.core.database.AutomationRuleEntity
import vn.chrelay.dexbpersonal2.core.database.DiagnosticEventEntity
import vn.chrelay.dexbpersonal2.core.database.DisplayProfileEntity
import vn.chrelay.dexbpersonal2.core.database.SessionLogEntity
import vn.chrelay.dexbpersonal2.core.datastore.DexbPreferences
import vn.chrelay.dexbpersonal2.core.ipc.IDesktop
import vn.chrelay.dexbpersonal2.core.model.AdbConnectionState
import vn.chrelay.dexbpersonal2.core.model.AutomationActionType
import vn.chrelay.dexbpersonal2.core.model.AutomationTriggerType
import vn.chrelay.dexbpersonal2.core.model.DexSessionDiagnostics
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity
import vn.chrelay.dexbpersonal2.core.model.ExternalDisplayInfo
import vn.chrelay.dexbpersonal2.core.model.PrivilegeBackend
import vn.chrelay.dexbpersonal2.core.model.ShizukuState
import vn.chrelay.dexbpersonal2.core.model.SystemHealthSnapshot
import vn.chrelay.dexbpersonal2.core.model.ThemeMode
import vn.chrelay.dexbpersonal2.core.model.VerifiedDexMode
import vn.chrelay.dexbpersonal2.core.model.WirelessDebuggingStatus
import vn.chrelay.dexbpersonal2.feature.automation.data.AutomationRepository
import vn.chrelay.dexbpersonal2.feature.dashboard.data.DashboardAggregate
import vn.chrelay.dexbpersonal2.feature.dashboard.data.DashboardRepository
import vn.chrelay.dexbpersonal2.feature.dex.data.DexControllerRepository
import vn.chrelay.dexbpersonal2.feature.dex.data.DexControllerSnapshot
import vn.chrelay.dexbpersonal2.feature.display.data.ExternalDisplayRepository
import vn.chrelay.dexbpersonal2.feature.display.data.ExternalDisplaySnapshot
import vn.chrelay.dexbpersonal2.feature.monitor.data.SystemMonitorRepository
import vn.chrelay.dexbpersonal2.feature.settings.data.SettingsRepository
import vn.chrelay.dexbpersonal2.feature.shizuku.data.ShizukuRepository
import vn.chrelay.dexbpersonal2.feature.shizuku.data.ShizukuSnapshot
import vn.chrelay.dexbpersonal2.feature.wirelessadb.data.WirelessAdbRepository
import vn.chrelay.dexbpersonal2.feature.wirelessadb.data.WirelessAdbSnapshot

class FakeWirelessAdbRepository(
    initial: WirelessAdbSnapshot = WirelessAdbSnapshot()
) : WirelessAdbRepository {
    val mutableState = MutableStateFlow(initial)
    override val state: StateFlow<WirelessAdbSnapshot> = mutableState.asStateFlow()
    override val verifiedController: StateFlow<IDesktop?> = MutableStateFlow(null)

    var nextPairResult: Result<Unit> = Result.success(Unit)
    var nextConnectResult: Result<Unit> = Result.success(Unit)
    var nextProbePort: Int = 39123
    var disconnectCalls: Int = 0
    var resetCalls: Int = 0
    var notificationPairingStarts: Int = 0

    override fun refreshWirelessDebuggingStatus() {
        mutableState.update { it.copy(wirelessDebuggingStatus = WirelessDebuggingStatus.ENABLED) }
    }

    override fun updateDiscoveredPairingPort(port: Int) {
        mutableState.update { it.copy(discoveredPairingPort = port) }
    }

    override suspend fun startPairingNotificationService(): Result<Unit> {
        notificationPairingStarts++
        return Result.success(Unit)
    }

    override suspend fun pairWithCode(port: Int, code: String): Result<Unit> {
        if (nextPairResult.isSuccess) {
            mutableState.update {
                it.copy(
                    isPaired = true,
                    connectionState = AdbConnectionState.PAIRED_DISCONNECTED,
                    lastError = null
                )
            }
        } else {
            mutableState.update {
                it.copy(
                    connectionState = AdbConnectionState.ERROR,
                    lastError = nextPairResult.exceptionOrNull()?.message
                )
            }
        }
        return nextPairResult
    }

    override suspend fun saveManualPort(port: Int): Result<Unit> {
        mutableState.update { it.copy(savedManualPort = port) }
        return Result.success(Unit)
    }

    override suspend fun probeConnectPort(): Int {
        mutableState.update { it.copy(discoveredConnectPort = nextProbePort) }
        return nextProbePort
    }

    override suspend fun connect(forceRetry: Boolean): Result<Unit> {
        if (nextConnectResult.isSuccess) {
            mutableState.update {
                it.copy(
                    connectionState = AdbConnectionState.VERIFIED_CONNECTED,
                    activePort = nextProbePort,
                    lastError = null
                )
            }
        } else {
            mutableState.update {
                it.copy(
                    connectionState = AdbConnectionState.ERROR,
                    lastError = nextConnectResult.exceptionOrNull()?.message
                )
            }
        }
        return nextConnectResult
    }

    override suspend fun disconnect(): Result<Unit> {
        disconnectCalls++
        mutableState.update {
            it.copy(
                connectionState = if (it.isPaired) AdbConnectionState.PAIRED_DISCONNECTED else AdbConnectionState.UNPAIRED,
                activePort = 0
            )
        }
        return Result.success(Unit)
    }

    override suspend fun resetPairing(): Result<Unit> {
        resetCalls++
        mutableState.value = WirelessAdbSnapshot()
        return Result.success(Unit)
    }
}

class FakeShizukuRepository(
    initial: ShizukuSnapshot = ShizukuSnapshot()
) : ShizukuRepository {
    val mutableState = MutableStateFlow(initial)
    override val state: StateFlow<ShizukuSnapshot> = mutableState.asStateFlow()
    override val verifiedController: StateFlow<IDesktop?> = MutableStateFlow(null)

    var permissionRequested = 0
    var bindCalls = 0
    var unbindCalls = 0
    var openAppResult = true

    override fun refreshStatus() = Unit
    override fun requestPermission() {
        permissionRequested++
    }

    override fun bindService() {
        bindCalls++
        if (mutableState.value.isBinderAlive && mutableState.value.isPermissionGranted) {
            mutableState.update { it.copy(state = ShizukuState.VERIFIED_CONNECTED) }
        }
    }

    override fun unbindService() {
        unbindCalls++
        mutableState.update { it.copy(state = ShizukuState.STOPPED) }
    }

    override fun openShizukuApp(): Boolean = openAppResult
}

class FakeExternalDisplayRepository(
    initial: ExternalDisplaySnapshot = ExternalDisplaySnapshot(),
    profiles: List<DisplayProfileEntity> = emptyList()
) : ExternalDisplayRepository {
    val mutableState = MutableStateFlow(initial)
    val mutableProfiles = MutableStateFlow(profiles)
    override val state: StateFlow<ExternalDisplaySnapshot> = mutableState.asStateFlow()

    var refreshCount = 0
    var tvScanCount = 0
    var openSmartViewResult = true

    override fun observeSavedProfiles(): Flow<List<DisplayProfileEntity>> = mutableProfiles
    override fun refreshDisplays() { refreshCount++ }
    override fun selectDisplay(displayId: Int) {
        mutableState.update { it.copy(selectedDisplayId = displayId) }
    }

    override fun updateDisplayCapabilities(displayId: Int, canHostTasks: Boolean?, windowingMode: String?) = Unit

    override suspend fun setProfileAutoLaunch(displayKey: String, enabled: Boolean) {
        mutableProfiles.update { list ->
            list.map { if (it.displayKey == displayKey) it.copy(autoLaunchDex = enabled) else it }
        }
    }

    override suspend fun setProfilePreferVirtual(displayKey: String, prefer: Boolean) {
        mutableProfiles.update { list ->
            list.map { if (it.displayKey == displayKey) it.copy(preferVirtualPresentation = prefer) else it }
        }
    }

    override suspend fun deleteSavedProfile(displayKey: String) {
        mutableProfiles.update { list -> list.filterNot { it.displayKey == displayKey } }
    }

    override suspend fun getSavedProfile(displayKey: String): DisplayProfileEntity? =
        mutableProfiles.value.firstOrNull { it.displayKey == displayKey }

    override fun scanWirelessTvRoutes() { tvScanCount++ }
    override fun openSmartViewOrCastSettings(): Boolean = openSmartViewResult
    override fun getPhysicalDisplay(displayId: Int): Display? = null
}

class FakeDexControllerRepository(
    initial: DexControllerSnapshot = DexControllerSnapshot()
) : DexControllerRepository {
    val mutableState = MutableStateFlow(initial)
    override val state: StateFlow<DexControllerSnapshot> = mutableState.asStateFlow()

    var nextStartResult: Result<String> = Result.success("Đã xác minh One UI Desktop.")
    var nextStopResult: Result<String> = Result.success("Đã trả màn hình về mặc định.")
    var lastForceVirtual: Boolean? = null

    override fun registerForegroundActivity(activity: Activity?) = Unit

    override suspend fun startDesktop(displayId: Int?, forceVirtual: Boolean?): Result<String> {
        lastForceVirtual = forceVirtual
        if (nextStartResult.isSuccess) {
            mutableState.update {
                it.copy(
                    verifiedMode = if (forceVirtual == true) VerifiedDexMode.DEX_ACTIVE_VIRTUAL else VerifiedDexMode.DEX_ACTIVE_DIRECT,
                    activeOutputDisplayId = displayId ?: 2
                )
            }
        }
        return nextStartResult
    }

    override suspend fun stopDesktop(displayId: Int?): Result<String> {
        mutableState.update {
            it.copy(verifiedMode = VerifiedDexMode.MIRRORING_ONLY, activeOutputDisplayId = -1)
        }
        return nextStopResult
    }

    override suspend fun stopDesktopIfRunning() {
        if (mutableState.value.isDesktopRunning) stopDesktop(null)
    }

    override suspend fun applyPhoneScreenOff(off: Boolean): Result<Unit> = Result.success(Unit)

    override fun remoteControl(command: (IDesktop) -> String): Result<Unit> = Result.success(Unit)

    override suspend fun sessionLog(): String = "LOG"

    override suspend fun toggleDesktop(displayId: Int?): Result<String> =
        if (mutableState.value.isDesktopRunning) stopDesktop(displayId) else startDesktop(displayId)

    override suspend fun setSoftKeyboard(enabled: Boolean): Result<Unit> {
        mutableState.update { it.copy(softKeyboardEnabled = enabled) }
        return Result.success(Unit)
    }

    override suspend fun setPhoneScreenOff(off: Boolean): Result<Unit> {
        mutableState.update { it.copy(phoneScreenOffEnabled = off) }
        return Result.success(Unit)
    }

    override suspend fun setPreferVirtualPresentation(prefer: Boolean) {
        mutableState.update { it.copy(preferVirtualPresentation = prefer) }
    }

    override suspend fun refreshVerifiedState(): DexSessionDiagnostics = mutableState.value.diagnostics

    override suspend fun endSession(exiting: Boolean) {
        mutableState.update { it.copy(verifiedMode = VerifiedDexMode.NO_DISPLAY, activeOutputDisplayId = -1) }
    }
}

class FakeAutomationRepository(
    initialRules: List<AutomationRuleEntity> = emptyList()
) : AutomationRepository {
    val rulesFlow = MutableStateFlow(initialRules)
    private var nextId = 100L

    override fun observeRules(): Flow<List<AutomationRuleEntity>> = rulesFlow
    override suspend fun ensureSeeded() = Unit

    override suspend fun addRule(
        name: String,
        trigger: AutomationTriggerType,
        action: AutomationActionType,
        targetDisplayKey: String,
        delaySeconds: Int
    ): Long {
        val id = nextId++
        rulesFlow.update {
            it + AutomationRuleEntity(
                id = id,
                name = name.ifBlank { trigger.labelVi },
                triggerType = trigger.storageKey,
                targetDisplayKey = targetDisplayKey,
                actionType = action.storageKey,
                delaySeconds = delaySeconds,
                enabled = true
            )
        }
        return id
    }

    override suspend fun toggleRule(id: Long, enabled: Boolean) {
        rulesFlow.update { list -> list.map { if (it.id == id) it.copy(enabled = enabled) else it } }
    }

    override suspend fun deleteRule(id: Long) {
        rulesFlow.update { list -> list.filterNot { it.id == id } }
    }

    override suspend fun autoStartDex(display: ExternalDisplayInfo): Boolean = false
}

class FakeSystemMonitorRepository(
    initialHealth: SystemHealthSnapshot = SystemHealthSnapshot(),
    initialEvents: List<DiagnosticEventEntity> = emptyList(),
    initialSessions: List<SessionLogEntity> = emptyList()
) : SystemMonitorRepository {
    val mutableHealth = MutableStateFlow(initialHealth)
    val mutableEvents = MutableStateFlow(initialEvents)
    val mutableSessions = MutableStateFlow(initialSessions)

    override val healthSnapshot: StateFlow<SystemHealthSnapshot> = mutableHealth.asStateFlow()
    override fun observeDiagnosticEvents(): Flow<List<DiagnosticEventEntity>> = mutableEvents
    override fun observeSessionLogs(): Flow<List<SessionLogEntity>> = mutableSessions

    override fun recordEvent(module: String, severity: DiagnosticSeverity, title: String, message: String) {
        mutableEvents.update {
            listOf(
                DiagnosticEventEntity(
                    id = it.size + 1L,
                    timestampMs = 1_000L,
                    module = module,
                    severity = severity.storageKey,
                    title = title,
                    message = message
                )
            ) + it
        }
    }

    override suspend fun recordSessionLog(
        displayId: Int,
        displayName: String,
        connectionType: String,
        sessionMode: String,
        controllerBackend: String,
        success: Boolean,
        detail: String
    ) = Unit

    override fun refreshHealth(routedInputs: List<String>, controllerUid: Int, controllerPid: Int) {
        mutableHealth.update {
            it.copy(routedInputDevices = routedInputs, controllerUid = controllerUid, controllerPid = controllerPid)
        }
    }

    override suspend fun clearDiagnostics() { mutableEvents.value = emptyList() }
    override suspend fun clearSessionLogs() { mutableSessions.value = emptyList() }

    override fun formatDiagnosticReport(
        events: List<DiagnosticEventEntity>,
        sessions: List<SessionLogEntity>
    ): String = "REPORT events=${events.size} sessions=${sessions.size}"
}

class FakeSettingsRepository(
    initial: DexbPreferences = DexbPreferences()
) : SettingsRepository {
    val mutablePrefs = MutableStateFlow(initial)
    override val preferencesFlow: Flow<DexbPreferences> = mutablePrefs

    var openedDevOptions = false
    var tileRequestMessage = "TILE_OK"

    override suspend fun setThemeMode(mode: ThemeMode) {
        mutablePrefs.update { it.copy(themeMode = mode) }
    }

    override suspend fun setPreferredBackend(backend: PrivilegeBackend) {
        mutablePrefs.update { it.copy(preferredBackend = backend) }
    }

    override suspend fun setAutoOpenDexEnabled(enabled: Boolean) {
        mutablePrefs.update { it.copy(autoOpenDexEnabled = enabled) }
    }

    override suspend fun setAutoRestoreOnDisconnect(enabled: Boolean) {
        mutablePrefs.update { it.copy(autoRestoreOnDisconnect = enabled) }
    }

    override suspend fun setSmoothWirelessEnabled(enabled: Boolean) {
        mutablePrefs.update { it.copy(smoothWirelessEnabled = enabled) }
    }

    override suspend fun setPreferVirtualPresentation(prefer: Boolean) {
        mutablePrefs.update { it.copy(preferVirtualPresentation = prefer) }
    }

    override suspend fun exportConfigJson(): String = """{"themeMode":"${mutablePrefs.value.themeMode.storageKey}"}"""

    override suspend fun importConfigJson(rawJson: String): Result<Unit> {
        return if (rawJson.contains("dark")) {
            mutablePrefs.update { it.copy(themeMode = ThemeMode.DARK) }
            Result.success(Unit)
        } else if (rawJson.trim().startsWith("{")) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalArgumentException("Invalid JSON"))
        }
    }

    override suspend fun resetDefaults() {
        mutablePrefs.value = DexbPreferences(wirelessPaired = mutablePrefs.value.wirelessPaired)
    }

    override fun requestAddQuickSettingsTile(onResult: (String) -> Unit) = onResult(tileRequestMessage)
    override fun openDeveloperOptions(): Boolean { openedDevOptions = true; return true }
    override fun openOverlayPermissionSettings(): Boolean = true
    override fun openNotificationSettings(): Boolean = true
}

class FakeDashboardRepository(
    initial: DashboardAggregate = DashboardAggregate()
) : DashboardRepository {
    val mutableAggregate = MutableStateFlow(initial)
    override fun observeDashboard(): Flow<DashboardAggregate> = mutableAggregate
}
