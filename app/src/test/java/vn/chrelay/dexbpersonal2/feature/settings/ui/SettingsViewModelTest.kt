package vn.chrelay.dexbpersonal2.feature.settings.ui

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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.chrelay.dexbpersonal2.FakeSettingsRepository
import vn.chrelay.dexbpersonal2.core.model.PrivilegeBackend
import vn.chrelay.dexbpersonal2.core.model.ThemeMode

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() = Dispatchers.setMain(testDispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun themeSwitchingBackupExportAndInvalidImportHandledCleanly() = runTest {
        val repo = FakeSettingsRepository()
        val vm = SettingsViewModel(repo)
        val job = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        vm.setThemeMode(ThemeMode.LIGHT)
        vm.setPreferredBackend(PrivilegeBackend.SHIZUKU)
        vm.setPreferVirtualPresentation(true)
        advanceUntilIdle()

        assertEquals(ThemeMode.LIGHT, vm.uiState.value.preferences.themeMode)
        assertEquals(PrivilegeBackend.SHIZUKU, vm.uiState.value.preferences.preferredBackend)
        assertTrue(vm.uiState.value.preferences.preferVirtualPresentation)

        vm.exportConfig()
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.exportedJson)

        vm.importConfig("NOT_JSON")
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isError)

        vm.importConfig("""{"themeMode":"dark"}""")
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isError)
        assertEquals(ThemeMode.DARK, vm.uiState.value.preferences.themeMode)
        job.cancel()
    }
}
