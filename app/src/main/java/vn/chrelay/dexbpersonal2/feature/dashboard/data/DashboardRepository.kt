package vn.chrelay.dexbpersonal2.feature.dashboard.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import vn.chrelay.dexbpersonal2.core.datastore.DexbPreferences
import vn.chrelay.dexbpersonal2.core.datastore.DexbPreferencesDataStore
import vn.chrelay.dexbpersonal2.core.database.SessionLogEntity
import vn.chrelay.dexbpersonal2.core.model.ExternalDisplayInfo
import vn.chrelay.dexbpersonal2.core.model.PrivilegeBackend
import vn.chrelay.dexbpersonal2.core.model.SystemHealthSnapshot
import vn.chrelay.dexbpersonal2.core.model.VerifiedDexMode
import vn.chrelay.dexbpersonal2.core.model.WirelessDebuggingStatus
import vn.chrelay.dexbpersonal2.feature.automation.data.AutomationRepository
import vn.chrelay.dexbpersonal2.feature.dex.data.DexControllerRepository
import vn.chrelay.dexbpersonal2.feature.display.data.ExternalDisplayRepository
import vn.chrelay.dexbpersonal2.feature.monitor.data.SystemMonitorRepository
import vn.chrelay.dexbpersonal2.feature.shizuku.data.ShizukuRepository
import vn.chrelay.dexbpersonal2.feature.wirelessadb.data.WirelessAdbRepository

data class DashboardAggregate(
    val verifiedDexMode: VerifiedDexMode = VerifiedDexMode.NO_DISPLAY,
    val controllerReady: Boolean = false,
    val activeBackend: PrivilegeBackend = PrivilegeBackend.WIRELESS_ADB,
    val wirelessDebuggingStatus: WirelessDebuggingStatus = WirelessDebuggingStatus.UNKNOWN,
    val isWirelessPaired: Boolean = false,
    val isShizukuRunning: Boolean = false,
    val connectedDisplays: List<ExternalDisplayInfo> = emptyList(),
    val selectedDisplay: ExternalDisplayInfo? = null,
    val softKeyboardEnabled: Boolean = false,
    val phoneScreenOffEnabled: Boolean = false,
    val autoOpenDexEnabled: Boolean = true,
    val smoothWirelessEnabled: Boolean = true,
    val enabledAutomationCount: Int = 0,
    val health: SystemHealthSnapshot = SystemHealthSnapshot(),
    val recentSessions: List<SessionLogEntity> = emptyList(),
    val mirroringDiagnosis: String? = null,
    val isBusy: Boolean = false,
    val lastStatusMessage: String = ""
)

interface DashboardRepository {
    fun observeDashboard(): Flow<DashboardAggregate>
}

class DashboardRepositoryImpl(
    private val wirelessAdbRepository: WirelessAdbRepository,
    private val shizukuRepository: ShizukuRepository,
    private val dexControllerRepository: DexControllerRepository,
    private val displayRepository: ExternalDisplayRepository,
    private val automationRepository: AutomationRepository,
    private val monitorRepository: SystemMonitorRepository,
    private val preferencesDataStore: DexbPreferencesDataStore
) : DashboardRepository {

    override fun observeDashboard(): Flow<DashboardAggregate> {
        val coreFlow = combine(
            wirelessAdbRepository.state,
            shizukuRepository.state,
            dexControllerRepository.state,
            displayRepository.state
        ) { adb, shi, dex, disp ->
            CoreQuad(adb, shi, dex, disp)
        }
        val auxFlow = combine(
            automationRepository.observeRules(),
            monitorRepository.healthSnapshot,
            monitorRepository.observeSessionLogs(),
            preferencesDataStore.preferencesFlow
        ) { rules, health, sessions, prefs ->
            AuxQuad(rules.count { it.enabled }, health, sessions.take(5), prefs)
        }
        return combine(coreFlow, auxFlow) { core, aux ->
            val diagnosis = buildMirroringDiagnosis(
                dexMode = core.dex.verifiedMode,
                controllerReady = core.dex.isControllerReady,
                isPaired = core.adb.isPaired,
                wifiDebug = core.adb.wirelessDebuggingStatus,
                selectedDisplay = core.disp.selectedDisplay,
                lastError = core.dex.lastError ?: core.adb.lastError
            )
            DashboardAggregate(
                verifiedDexMode = core.dex.verifiedMode,
                controllerReady = core.dex.isControllerReady,
                activeBackend = core.dex.controllerInfo.backend,
                wirelessDebuggingStatus = core.adb.wirelessDebuggingStatus,
                isWirelessPaired = core.adb.isPaired,
                isShizukuRunning = core.shi.isBinderAlive,
                connectedDisplays = core.disp.connectedDisplays,
                selectedDisplay = core.disp.selectedDisplay,
                softKeyboardEnabled = core.dex.softKeyboardEnabled,
                phoneScreenOffEnabled = core.dex.phoneScreenOffEnabled,
                autoOpenDexEnabled = aux.prefs.autoOpenDexEnabled,
                smoothWirelessEnabled = aux.prefs.smoothWirelessEnabled,
                enabledAutomationCount = aux.enabledRuleCount,
                health = aux.health,
                recentSessions = aux.recentSessions,
                mirroringDiagnosis = diagnosis,
                isBusy = core.dex.isBusy,
                lastStatusMessage = core.dex.statusMessage.ifBlank { core.adb.lastStatusMessage }
            )
        }
    }

    private data class CoreQuad(
        val adb: vn.chrelay.dexbpersonal2.feature.wirelessadb.data.WirelessAdbSnapshot,
        val shi: vn.chrelay.dexbpersonal2.feature.shizuku.data.ShizukuSnapshot,
        val dex: vn.chrelay.dexbpersonal2.feature.dex.data.DexControllerSnapshot,
        val disp: vn.chrelay.dexbpersonal2.feature.display.data.ExternalDisplaySnapshot
    )

    private data class AuxQuad(
        val enabledRuleCount: Int,
        val health: SystemHealthSnapshot,
        val recentSessions: List<SessionLogEntity>,
        val prefs: DexbPreferences
    )

    companion object {
        fun buildMirroringDiagnosis(
            dexMode: VerifiedDexMode,
            controllerReady: Boolean,
            isPaired: Boolean,
            wifiDebug: WirelessDebuggingStatus,
            selectedDisplay: ExternalDisplayInfo?,
            lastError: String?
        ): String? {
            if (dexMode.isDesktopActive) return null
            if (selectedDisplay == null) return null
            return when {
                !controllerReady && !isPaired ->
                    "Màn hình '${selectedDisplay.name}' đang chỉ phản chiếu vì chưa ghép đôi Wireless ADB (UID 2000). Vào mục Wireless ADB ghép đôi bằng mã 6 số để mở khóa One UI Desktop."
                !controllerReady && wifiDebug == WirelessDebuggingStatus.DISABLED ->
                    "Công tắc Gỡ lỗi không dây đang TẮT — hãy bật lại trong Tùy chọn nhà phát triển rồi nhấn Kết nối để thoát chế độ phản chiếu."
                !controllerReady ->
                    "Đã ghép đôi nhưng phiên UID 2000 chưa kết nối. Nhấn 'Kết nối ADB' để cấp quyền mở Trusted VirtualDisplay (0x20541)."
                selectedDisplay.canHostTasks == false ->
                    "Màn hình báo canHostTasks=false (đặc trưng Z Flip 5 / TV Smart View). Nhấn 'Khởi chạy One UI Desktop' để dùng Trusted VirtualDisplay 0x20541."
                !lastError.isNullOrBlank() ->
                    "Màn hình đang giữ phản chiếu do: $lastError"
                else ->
                    "Đã xác minh quyền UID 2000 và nhận diện '${selectedDisplay.name}'. Nhấn 'Khởi chạy One UI Desktop' để chuyển từ phản chiếu sang chế độ Desktop độc lập."
            }
        }
    }
}
