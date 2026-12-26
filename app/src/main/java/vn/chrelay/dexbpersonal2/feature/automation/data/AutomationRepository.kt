package vn.chrelay.dexbpersonal2.feature.automation.data

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import vn.chrelay.dexbpersonal2.core.database.AutomationRuleDao
import vn.chrelay.dexbpersonal2.core.database.AutomationRuleEntity
import vn.chrelay.dexbpersonal2.core.datastore.DexbPreferencesDataStore
import vn.chrelay.dexbpersonal2.core.model.AutomationActionType
import vn.chrelay.dexbpersonal2.core.model.AutomationTriggerType
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity
import vn.chrelay.dexbpersonal2.core.model.ExternalDisplayInfo
import vn.chrelay.dexbpersonal2.feature.automation.service.DisplayMonitorService
import vn.chrelay.dexbpersonal2.feature.dex.data.DexControllerRepository
import vn.chrelay.dexbpersonal2.feature.display.data.ExternalDisplayRepository
import vn.chrelay.dexbpersonal2.feature.monitor.data.SystemMonitorRepository

interface AutomationRepository {
    fun observeRules(): Flow<List<AutomationRuleEntity>>
    suspend fun ensureSeeded()
    suspend fun addRule(
        name: String,
        trigger: AutomationTriggerType,
        action: AutomationActionType,
        targetDisplayKey: String = "*",
        delaySeconds: Int = 0
    ): Long
    suspend fun toggleRule(id: Long, enabled: Boolean)
    suspend fun deleteRule(id: Long)

    /** Mở DeX trên [display] nếu có quy tắc hoặc hồ sơ yêu cầu; `false` khi không có gì áp dụng. */
    suspend fun autoStartDex(display: ExternalDisplayInfo): Boolean
}

class AutomationRepositoryImpl(
    private val context: Context,
    private val ruleDao: AutomationRuleDao,
    private val preferencesDataStore: DexbPreferencesDataStore,
    private val dexControllerRepository: DexControllerRepository,
    private val displayRepository: ExternalDisplayRepository,
    private val monitorRepository: SystemMonitorRepository
) : AutomationRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        scope.launch {
            ensureSeeded()
            launch { syncRulesWithAutoOpenSwitch() }
            launch { keepMonitorServiceWhenNeeded() }
            launch { runPhoneScreenOffRules() }
        }
    }

    /**
     * Công tắc "Tự chuyển sang DeX" và quy tắc tự mở DeX là hai mặt của cùng một lựa chọn:
     * đổi công tắc ở bất kỳ màn hình nào (hay nhập/đặt lại cấu hình) thì quy tắc đổi theo.
     */
    private suspend fun syncRulesWithAutoOpenSwitch() {
        preferencesDataStore.preferencesFlow.map { it.autoOpenDexEnabled }.distinctUntilChanged().collect { enabled ->
            val startRules = ruleDao.observeAll().first().filter(AutomationPolicy::isAutoStartRule)
            when {
                !enabled -> startRules.filter { it.enabled }.forEach { ruleDao.setEnabled(it.id, false) }
                startRules.isEmpty() -> ruleDao.insert(defaultStartRule(enabled = true))
                startRules.none { it.enabled } -> {
                    val general = startRules.filter { it.targetDisplayKey == AutomationPolicy.ANY_DISPLAY }
                    general.ifEmpty { startRules }.forEach { ruleDao.setEnabled(it.id, true) }
                }
            }
        }
    }

    private suspend fun keepMonitorServiceWhenNeeded() {
        combine(
            preferencesDataStore.preferencesFlow.map { it.autoOpenDexEnabled },
            displayRepository.observeSavedProfiles().map { profiles -> profiles.any { it.autoLaunchDex } },
            dexControllerRepository.state.map { it.isDesktopRunning || it.isBusy }
        ) { autoOpen, profileAuto, sessionActive -> autoOpen || profileAuto || sessionActive }
            .distinctUntilChanged()
            .collect { needed -> syncMonitorServiceState(needed) }
    }

    /** Chạy cho mọi phiên DeX, kể cả phiên mở bằng tay. */
    private suspend fun runPhoneScreenOffRules() {
        dexControllerRepository.state
            .map { if (it.isDesktopRunning) it.activeOutputDisplayId else -1 }
            .distinctUntilChanged()
            .collectLatest { displayId ->
                val display = displayRepository.state.value.connectedDisplays
                    .firstOrNull { it.displayId == displayId } ?: return@collectLatest
                val rule = AutomationPolicy.phoneScreenOffRules(ruleDao.getEnabledRules(), display.uniqueKey)
                    .firstOrNull() ?: return@collectLatest
                delay(rule.delaySeconds * 1000L)
                val result = dexControllerRepository.applyPhoneScreenOff(true)
                if (result.isSuccess) {
                    ruleDao.markTriggered(rule.id, System.currentTimeMillis())
                } else {
                    monitorRepository.recordEvent(
                        "Automation", DiagnosticSeverity.WARN, "Quy tắc không chạy được: ${rule.name}",
                        result.exceptionOrNull()?.message.orEmpty()
                    )
                }
            }
    }

    override suspend fun autoStartDex(display: ExternalDisplayInfo): Boolean {
        ensureSeeded()
        val decision = AutomationPolicy.decideAutoStart(
            enabledRules = ruleDao.getEnabledRules(),
            displayKey = display.uniqueKey,
            autoOpenEnabled = preferencesDataStore.current().autoOpenDexEnabled,
            profileAutoLaunch = displayRepository.getSavedProfile(display.uniqueKey)?.autoLaunchDex == true
        )
        if (decision !is AutomationPolicy.AutoStart.Start) return false
        delay(decision.delaySeconds * 1000L)
        // Màn vừa nối có thể từ chối trong vài giây đầu nên thử lại, trừ khi đã rút hoặc người dùng đã tự mở DeX.
        for (waitMs in AUTO_START_WAITS_MS) {
            delay(waitMs)
            if (displayRepository.state.value.connectedDisplays.none { it.displayId == display.displayId }) return true
            val session = dexControllerRepository.state.value
            if (session.isDesktopRunning || session.isBusy) return true
            if (dexControllerRepository.startDesktop(display.displayId).isSuccess) {
                decision.ruleId?.let { ruleDao.markTriggered(it, System.currentTimeMillis()) }
                return true
            }
        }
        return true
    }

    override fun observeRules(): Flow<List<AutomationRuleEntity>> = ruleDao.observeAll()

    override suspend fun ensureSeeded() {
        if (ruleDao.count() > 0) return
        val prefs = preferencesDataStore.current()
        ruleDao.insert(defaultStartRule(enabled = prefs.autoOpenDexEnabled))
        ruleDao.insert(
            AutomationRuleEntity(
                name = "Tự tắt tấm nền điện thoại khi DeX đã xác minh",
                triggerType = AutomationTriggerType.ON_DEX_VERIFIED_ACTIVE.storageKey,
                targetDisplayKey = "*",
                actionType = AutomationActionType.TURN_OFF_PHONE_SCREEN.storageKey,
                delaySeconds = 2,
                enabled = prefs.phoneScreenOffEnabled
            )
        )
        ruleDao.insert(
            AutomationRuleEntity(
                name = "Tự khôi phục màn hình & dọn phiên khi rút cáp",
                triggerType = AutomationTriggerType.ON_EXTERNAL_DISPLAY_DISCONNECTED.storageKey,
                targetDisplayKey = "*",
                actionType = AutomationActionType.RESTORE_DEFAULT_DISPLAY.storageKey,
                delaySeconds = 0,
                enabled = prefs.autoRestoreOnDisconnect
            )
        )
        ruleDao.insert(
            AutomationRuleEntity(
                name = "Tự đồng bộ bàn phím ảo theo bàn phím cứng rời",
                triggerType = AutomationTriggerType.ON_HARDWARE_KEYBOARD_CHANGED.storageKey,
                targetDisplayKey = "*",
                actionType = AutomationActionType.SYNC_SOFT_KEYBOARD.storageKey,
                delaySeconds = 0,
                enabled = true
            )
        )
    }

    private fun defaultStartRule(enabled: Boolean) = AutomationRuleEntity(
        name = "Tự mở One UI Desktop khi kết nối màn hình / TV",
        triggerType = AutomationTriggerType.ON_EXTERNAL_DISPLAY_CONNECTED.storageKey,
        actionType = AutomationActionType.START_ONEUI_DESKTOP.storageKey,
        delaySeconds = 1,
        enabled = enabled
    )

    override suspend fun addRule(
        name: String,
        trigger: AutomationTriggerType,
        action: AutomationActionType,
        targetDisplayKey: String,
        delaySeconds: Int
    ): Long {
        val cleanName = name.trim().ifBlank { "${trigger.labelVi} → ${action.labelVi}" }
        val id = ruleDao.insert(
            AutomationRuleEntity(
                name = cleanName,
                triggerType = trigger.storageKey,
                targetDisplayKey = targetDisplayKey.ifBlank { "*" },
                actionType = action.storageKey,
                delaySeconds = delaySeconds.coerceIn(0, 30),
                enabled = true
            )
        )
        monitorRepository.recordEvent("Automation", DiagnosticSeverity.INFO, "Thêm quy tắc tự động", cleanName)
        syncAutoOpenSwitchFromRules()
        return id
    }

    override suspend fun toggleRule(id: Long, enabled: Boolean) {
        ruleDao.setEnabled(id, enabled)
        syncAutoOpenSwitchFromRules()
    }

    override suspend fun deleteRule(id: Long) {
        ruleDao.deleteById(id)
        syncAutoOpenSwitchFromRules()
    }

    private suspend fun syncAutoOpenSwitchFromRules() {
        preferencesDataStore.setAutoOpenDexEnabled(ruleDao.getEnabledRules().any(AutomationPolicy::isAutoStartRule))
    }

    private fun syncMonitorServiceState(keepRunning: Boolean) {
        val intent = Intent(context, DisplayMonitorService::class.java)
        runCatching {
            if (keepRunning) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
            } else {
                context.stopService(intent)
            }
        }
    }

    private companion object {
        val AUTO_START_WAITS_MS = longArrayOf(0L, 4_000L, 10_000L)
    }
}
