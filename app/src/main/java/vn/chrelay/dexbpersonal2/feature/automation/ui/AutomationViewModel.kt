package vn.chrelay.dexbpersonal2.feature.automation.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import vn.chrelay.dexbpersonal2.core.database.AutomationRuleEntity
import vn.chrelay.dexbpersonal2.core.model.AutomationActionType
import vn.chrelay.dexbpersonal2.core.model.AutomationTriggerType
import vn.chrelay.dexbpersonal2.feature.automation.data.AutomationRepository

data class AutomationUiState(
    val rules: List<AutomationRuleEntity> = emptyList(),
    val enabledCount: Int = 0,
    val feedbackMessage: String? = null
)

class AutomationViewModel(
    private val automationRepository: AutomationRepository
) : ViewModel() {

    private val feedback = MutableStateFlow<String?>(null)

    val uiState: StateFlow<AutomationUiState> = combine(
        automationRepository.observeRules(),
        feedback
    ) { rules, msg ->
        AutomationUiState(
            rules = rules,
            enabledCount = rules.count { it.enabled },
            feedbackMessage = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AutomationUiState()
    )

    init {
        viewModelScope.launch { automationRepository.ensureSeeded() }
    }

    fun toggleRule(id: Long, enabled: Boolean) {
        viewModelScope.launch {
            automationRepository.toggleRule(id, enabled)
            feedback.value = if (enabled) "Đã bật quy tắc tự động." else "Đã tạm tắt quy tắc tự động."
        }
    }

    fun addRule(
        name: String,
        trigger: AutomationTriggerType,
        action: AutomationActionType,
        delaySeconds: Int
    ) {
        viewModelScope.launch {
            automationRepository.addRule(
                name = name,
                trigger = trigger,
                action = action,
                delaySeconds = delaySeconds
            )
            feedback.value = "Đã thêm quy tắc tự động mới vào Room."
        }
    }

    fun deleteRule(id: Long) {
        viewModelScope.launch {
            automationRepository.deleteRule(id)
            feedback.value = "Đã xóa quy tắc tự động."
        }
    }
}
