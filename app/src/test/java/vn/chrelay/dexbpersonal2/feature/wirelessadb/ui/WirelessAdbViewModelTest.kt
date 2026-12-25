package vn.chrelay.dexbpersonal2.feature.wirelessadb.ui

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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.chrelay.dexbpersonal2.FakeSettingsRepository
import vn.chrelay.dexbpersonal2.FakeWirelessAdbRepository
import vn.chrelay.dexbpersonal2.core.model.AdbConnectionState

@OptIn(ExperimentalCoroutinesApi::class)
class WirelessAdbViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun invalidPairingCodeRejectedBeforeCallingRepository() = runTest {
        val adbRepo = FakeWirelessAdbRepository()
        val settingsRepo = FakeSettingsRepository()
        val vm = WirelessAdbViewModel(adbRepo, settingsRepo)
        val job = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        vm.onPairingPortChanged("38415")
        vm.onPairingCodeChanged("123")
        vm.submitDirectPairing()
        advanceUntilIdle()

        assertNotNull(vm.uiState.value.validationError)
        assertFalse(vm.uiState.value.snapshot.isPaired)
        job.cancel()
    }

    @Test
    fun validPairingThenConnectAndDisconnectFollowsRealStateMachine() = runTest {
        val adbRepo = FakeWirelessAdbRepository()
        val settingsRepo = FakeSettingsRepository()
        val vm = WirelessAdbViewModel(adbRepo, settingsRepo)
        val job = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        vm.onPairingPortChanged("38415")
        vm.onPairingCodeChanged("123456")
        vm.submitDirectPairing()
        advanceUntilIdle()

        assertNull(vm.uiState.value.validationError)
        assertTrue(vm.uiState.value.snapshot.isPaired)

        vm.connect(forceRetry = true)
        advanceUntilIdle()
        assertEquals(AdbConnectionState.VERIFIED_CONNECTED, vm.uiState.value.snapshot.connectionState)

        vm.disconnect()
        advanceUntilIdle()
        assertEquals(AdbConnectionState.PAIRED_DISCONNECTED, vm.uiState.value.snapshot.connectionState)
        assertEquals(1, adbRepo.disconnectCalls)
        job.cancel()
    }
}
