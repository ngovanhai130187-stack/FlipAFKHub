package vn.chrelay.dexbpersonal2.feature.dashboard.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import vn.chrelay.dexbpersonal2.feature.automation.data.AutomationRepository
import vn.chrelay.dexbpersonal2.feature.dashboard.data.DashboardAggregate
import vn.chrelay.dexbpersonal2.feature.dashboard.data.DashboardRepository
import vn.chrelay.dexbpersonal2.feature.dex.data.DexControllerRepository
import vn.chrelay.dexbpersonal2.feature.display.data.ExternalDisplayRepository
import vn.chrelay.dexbpersonal2.feature.monitor.data.SystemMonitorRepository
import vn.chrelay.dexbpersonal2.feature.settings.data.SettingsRepository
import vn.chrelay.dexbpersonal2.feature.wirelessadb.data.WirelessAdbRepository

data class DashboardUiState(
    val aggregate: DashboardAggregate = DashboardAggregate(),
    val actionFeedback: String? = null,
    val errorMessage: String? = null
)

class DashboardViewModel(
    dashboardRepository: DashboardRepository,
    private val dexControllerRepository: DexControllerRepository,
    private val wirelessAdbRepository: WirelessAdbRepository,
    private val displayRepository: ExternalDisplayRepository,
    private val monitorRepository: SystemMonitorRepository,
    private val settingsRepository: SettingsRepository? = null,
    private val automationRepository: AutomationRepository? = null
) : ViewModel() {

    private val feedbackFlow = MutableStateFlow<Pair<String?, String?>>(null to null)

    val uiState: StateFlow<DashboardUiState> = combine(
        dashboardRepository.observeDashboard(),
        feedbackFlow
    ) { agg, (feedback, err) ->
        DashboardUiState(
            aggregate = agg,
            actionFeedback = feedback,
            errorMessage = err
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DashboardUiState()
    )

    fun toggleDesktop() {
        viewModelScope.launch {
            feedbackFlow.value = null to null
            val res = dexControllerRepository.toggleDesktop()
            feedbackFlow.value = if (res.isSuccess) {
                res.getOrNull() to null
            } else {
                null to (res.exceptionOrNull()?.message ?: "Không thể chuyển đổi chế độ One UI Desktop.")
            }
        }
    }

    fun startDesktopVirtual() {
        viewModelScope.launch {
            feedbackFlow.value = null to null
            val res = dexControllerRepository.startDesktop(forceVirtual = true)
            feedbackFlow.value = if (res.isSuccess) {
                res.getOrNull() to null
            } else {
                null to (res.exceptionOrNull()?.message ?: "Không thể khởi chạy Trusted VirtualDisplay.")
            }
        }
    }

    fun quickConnectAdb() {
        viewModelScope.launch {
            feedbackFlow.value = null to null
            val res = wirelessAdbRepository.connect(forceRetry = true)
            feedbackFlow.value = if (res.isSuccess) {
                "Đã kết nối & xác minh phiên Wireless ADB (UID 2000)." to null
            } else {
                null to (res.exceptionOrNull()?.message ?: "Kết nối Wireless ADB thất bại.")
            }
        }
    }

    fun toggleSoftKeyboard(enabled: Boolean) {
        viewModelScope.launch {
            val res = dexControllerRepository.setSoftKeyboard(enabled)
            if (res.isFailure) {
                feedbackFlow.value = null to res.exceptionOrNull()?.message
            }
        }
    }

    fun toggleAutoOpenDex(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository?.setAutoOpenDexEnabled(enabled)
            automationRepository?.syncMonitorServiceState(enabled)
            feedbackFlow.value = (if (enabled) "Đã bật: Tự chuyển sang Samsung DeX khi kết nối màn rời/TV." else "Đã tắt tự chuyển DeX.") to null
        }
    }

    fun togglePhoneScreenOff(off: Boolean) {
        viewModelScope.launch {
            val res = dexControllerRepository.setPhoneScreenOff(off)
            if (res.isFailure) {
                feedbackFlow.value = null to res.exceptionOrNull()?.message
            }
        }
    }

    fun refreshAll() {
        viewModelScope.launch {
            wirelessAdbRepository.refreshWirelessDebuggingStatus()
            displayRepository.refreshDisplays()
            monitorRepository.refreshHealth()
            dexControllerRepository.refreshVerifiedState()
        }
    }

    fun openSmartView() {
        val opened = displayRepository.openSmartViewOrCastSettings()
        if (!opened) {
            feedbackFlow.value = null to "Không mở được giao diện Smart View / Cast trên thiết bị này."
        }
    }

    fun clearBanner() {
        feedbackFlow.value = null to null
    }
}
