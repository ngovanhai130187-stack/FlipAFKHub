package vn.chrelay.dexbpersonal2.feature.monitor.ui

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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.chrelay.dexbpersonal2.FakeDexControllerRepository
import vn.chrelay.dexbpersonal2.FakeSystemMonitorRepository
import vn.chrelay.dexbpersonal2.core.database.DiagnosticEventEntity
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity

@OptIn(ExperimentalCoroutinesApi::class)
class SystemMonitorViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() = Dispatchers.setMain(testDispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun filtersEventsBySeverityGeneratesReportAndClearsLogs() = runTest {
        val events = listOf(
            DiagnosticEventEntity(1, 100L, "WirelessADB", "ERROR", "Timeout", "mDNS port 0"),
            DiagnosticEventEntity(2, 200L, "DexController", "INFO", "OK", "VirtualDisplay #7")
        )
        val monRepo = FakeSystemMonitorRepository(initialEvents = events)
        val dexRepo = FakeDexControllerRepository()
        val vm = SystemMonitorViewModel(monRepo, dexRepo)
        val job = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        assertEquals(2, vm.uiState.value.events.size)

        vm.setSeverityFilter(DiagnosticSeverity.ERROR)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.events.size)
        assertEquals("WirelessADB", vm.uiState.value.events.first().module)

        val report = vm.generateReport()
        advanceUntilIdle()
        assertTrue(report.contains("events=1"))
        assertNotNull(vm.uiState.value.exportedReport)

        vm.dismissReport()
        vm.clearDiagnosticLogs()
        advanceUntilIdle()
        assertNull(vm.uiState.value.exportedReport)
        assertTrue(vm.uiState.value.events.isEmpty())
        job.cancel()
    }
}
