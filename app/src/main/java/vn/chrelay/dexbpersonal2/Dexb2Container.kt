package vn.chrelay.dexbpersonal2

import android.app.Activity
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import vn.chrelay.dexbpersonal2.core.database.DexbDatabase
import vn.chrelay.dexbpersonal2.core.datastore.DexbPreferencesDataStore
import vn.chrelay.dexbpersonal2.core.model.PrivilegeBackend
import vn.chrelay.dexbpersonal2.feature.automation.data.AutomationRepository
import vn.chrelay.dexbpersonal2.feature.automation.data.AutomationRepositoryImpl
import vn.chrelay.dexbpersonal2.feature.dashboard.data.DashboardRepository
import vn.chrelay.dexbpersonal2.feature.dashboard.data.DashboardRepositoryImpl
import vn.chrelay.dexbpersonal2.feature.dex.data.DexControllerRepository
import vn.chrelay.dexbpersonal2.feature.dex.data.DexControllerRepositoryImpl
import vn.chrelay.dexbpersonal2.feature.display.data.ExternalDisplayRepository
import vn.chrelay.dexbpersonal2.feature.display.data.ExternalDisplayRepositoryImpl
import vn.chrelay.dexbpersonal2.feature.monitor.data.SystemMonitorRepository
import vn.chrelay.dexbpersonal2.feature.monitor.data.SystemMonitorRepositoryImpl
import vn.chrelay.dexbpersonal2.feature.settings.data.SettingsRepository
import vn.chrelay.dexbpersonal2.feature.settings.data.SettingsRepositoryImpl
import vn.chrelay.dexbpersonal2.feature.shizuku.data.ShizukuRepository
import vn.chrelay.dexbpersonal2.feature.shizuku.data.ShizukuRepositoryImpl
import vn.chrelay.dexbpersonal2.feature.wirelessadb.data.WirelessAdbRepository
import vn.chrelay.dexbpersonal2.feature.wirelessadb.data.WirelessAdbRepositoryImpl

/**
 * Container DI chuẩn Clean Architecture cho **DexB Personal 2.0**:
 * Quản lý duy nhất 1 đồ thị phụ thuộc cho cả 8 module (A–H), Room Database và DataStore.
 */
class Dexb2Container private constructor(val appContext: Context) {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: DexbDatabase = DexbDatabase.getInstance(appContext)
    val preferencesDataStore: DexbPreferencesDataStore = DexbPreferencesDataStore(appContext)

    val monitorRepository: SystemMonitorRepository = SystemMonitorRepositoryImpl(
        context = appContext,
        diagnosticEventDao = database.diagnosticEventDao(),
        sessionLogDao = database.sessionLogDao()
    )

    val wirelessAdbRepository: WirelessAdbRepository = WirelessAdbRepositoryImpl(
        context = appContext,
        preferencesDataStore = preferencesDataStore,
        monitorRepository = monitorRepository
    )

    val shizukuRepository: ShizukuRepository = ShizukuRepositoryImpl(
        context = appContext,
        monitorRepository = monitorRepository
    )

    val displayRepository: ExternalDisplayRepository = ExternalDisplayRepositoryImpl(
        context = appContext,
        displayProfileDao = database.displayProfileDao(),
        monitorRepository = monitorRepository
    )

    val dexControllerRepository: DexControllerRepository = DexControllerRepositoryImpl(
        context = appContext,
        preferencesDataStore = preferencesDataStore,
        wirelessAdbRepository = wirelessAdbRepository,
        shizukuRepository = shizukuRepository,
        displayRepository = displayRepository,
        monitorRepository = monitorRepository
    )

    val automationRepository: AutomationRepository = AutomationRepositoryImpl(
        context = appContext,
        ruleDao = database.automationRuleDao(),
        preferencesDataStore = preferencesDataStore,
        dexControllerRepository = dexControllerRepository,
        monitorRepository = monitorRepository
    )

    val settingsRepository: SettingsRepository = SettingsRepositoryImpl(
        context = appContext,
        preferencesDataStore = preferencesDataStore
    )

    val dashboardRepository: DashboardRepository = DashboardRepositoryImpl(
        wirelessAdbRepository = wirelessAdbRepository,
        shizukuRepository = shizukuRepository,
        dexControllerRepository = dexControllerRepository,
        displayRepository = displayRepository,
        automationRepository = automationRepository,
        monitorRepository = monitorRepository,
        preferencesDataStore = preferencesDataStore
    )

    init {
        // Khi phát hiện cắm màn hình ngoài mới (HDMI / Smart View TV) mà UID 2000 chưa nối -> tự kết nối lại ngay để tự chuyển sang DeX!
        appScope.launch {
            var previousCount = 0
            displayRepository.state.collect { snap ->
                val count = snap.connectedDisplays.size
                if (count > previousCount && !dexControllerRepository.state.value.isControllerReady) {
                    tryAutoConnectPreferredBackend()
                }
                previousCount = count
            }
        }
    }

    fun registerForegroundActivity(activity: Activity?) {
        dexControllerRepository.registerForegroundActivity(activity)
    }

    fun tryAutoConnectPreferredBackend() {
        appScope.launch {
            preferencesDataStore.migrateFromLegacyIfNeeded()
            val prefs = preferencesDataStore.current()
            if (prefs.preferredBackend == PrivilegeBackend.WIRELESS_ADB) {
                if (prefs.wirelessPaired) {
                    wirelessAdbRepository.connect(forceRetry = false)
                }
            } else {
                shizukuRepository.refreshStatus()
                if (shizukuRepository.state.value.isPermissionGranted) {
                    shizukuRepository.bindService()
                }
            }
        }
    }

    companion object {
        @Volatile
        private var instance: Dexb2Container? = null

        fun get(context: Context): Dexb2Container {
            return instance ?: synchronized(this) {
                instance ?: Dexb2Container(context.applicationContext).also { instance = it }
            }
        }
    }
}
