package vn.chrelay.dexbpersonal2.feature.monitor.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import vn.chrelay.dexbpersonal2.core.database.DiagnosticEventEntity
import vn.chrelay.dexbpersonal2.core.database.SessionLogEntity
import vn.chrelay.dexbpersonal2.core.model.DexSessionDiagnostics
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity
import vn.chrelay.dexbpersonal2.core.model.SystemHealthSnapshot
import vn.chrelay.dexbpersonal2.feature.dex.data.DexControllerRepository
import vn.chrelay.dexbpersonal2.feature.monitor.data.SystemMonitorRepository

data class SystemMonitorUiState(
    val health: SystemHealthSnapshot = SystemHealthSnapshot(),
    val diagnostics: DexSessionDiagnostics = DexSessionDiagnostics(),
    val selectedSeverityFilter: DiagnosticSeverity? = null,
    val events: List<DiagnosticEventEntity> = emptyList(),
    val sessions: List<SessionLogEntity> = emptyList(),
    val exportedReport: String? = null
)

class SystemMonitorViewModel(
    private val monitorRepository: SystemMonitorRepository,
    private val dexControllerRepository: DexControllerRepository
) : ViewModel() {

    private val severityFilter = MutableStateFlow<DiagnosticSeverity?>(null)
    private val exportedReportFlow = MutableStateFlow<String?>(null)

    val uiState: StateFlow<SystemMonitorUiState> = combine(
        monitorRepository.healthSnapshot,
        dexControllerRepository.state,
        monitorRepository.observeDiagnosticEvents(),
        monitorRepository.observeSessionLogs(),
        combine(severityFilter, exportedReportFlow) { f, r -> f to r }
    ) { health, dex, allEvents, sessions, (filter, report) ->
        val filtered = if (filter == null) {
            allEvents
        } else {
            allEvents.filter { it.severity.equals(filter.storageKey, ignoreCase = true) }
        }
        SystemMonitorUiState(
            health = health,
            diagnostics = dex.diagnostics,
            selectedSeverityFilter = filter,
            events = filtered,
            sessions = sessions,
            exportedReport = report
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SystemMonitorUiState()
    )

    fun setSeverityFilter(severity: DiagnosticSeverity?) {
        severityFilter.value = severity
    }

    fun refreshNow() {
        viewModelScope.launch {
            val diag = dexControllerRepository.refreshVerifiedState()
            monitorRepository.refreshHealth(diag.routedInputs, diag.controllerUid, diag.controllerPid)
        }
    }

    fun clearDiagnosticLogs() {
        viewModelScope.launch {
            monitorRepository.clearDiagnostics()
        }
    }

    fun clearSessionLogs() {
        viewModelScope.launch {
            monitorRepository.clearSessionLogs()
        }
    }

    fun generateReport(): String {
        val snap = uiState.value
        val text = monitorRepository.formatDiagnosticReport(snap.events, snap.sessions)
        exportedReportFlow.value = text
        return text
    }

    fun dismissReport() {
        exportedReportFlow.value = null
    }
}
