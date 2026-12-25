package vn.chrelay.dexbpersonal2.feature.automation.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import vn.chrelay.dexbpersonal2.FakeAutomationRepository
import vn.chrelay.dexbpersonal2.core.model.AutomationActionType
import vn.chrelay.dexbpersonal2.core.model.AutomationTriggerType

@OptIn(ExperimentalCoroutinesApi::class)
class AutomationViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() = Dispatchers.setMain(testDispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun addToggleAndDeleteRulesUpdatesEnabledCount() = runTest {
        val repo = FakeAutomationRepository()
        val vm = AutomationViewModel(repo)
        val job = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        vm.addRule(
            name = "Mở DeX cho TV phòng khách",
            trigger = AutomationTriggerType.ON_EXTERNAL_DISPLAY_CONNECTED,
            action = AutomationActionType.START_ONEUI_DESKTOP,
            delaySeconds = 2
        )
        advanceUntilIdle()

        assertEquals(1, vm.uiState.value.rules.size)
        assertEquals(1, vm.uiState.value.enabledCount)

        val ruleId = vm.uiState.value.rules.first().id
        vm.toggleRule(ruleId, false)
        advanceUntilIdle()
        assertEquals(0, vm.uiState.value.enabledCount)
        assertFalse(vm.uiState.value.rules.first().enabled)

        vm.deleteRule(ruleId)
        advanceUntilIdle()
        assertEquals(0, vm.uiState.value.rules.size)
        job.cancel()
    }
}
