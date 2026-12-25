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
    suspend fun evaluateOnDisplayConnected(display: ExternalDisplayInfo): Int
    suspend fun evaluateOnDisplayDisconnected(displayId: Int): Int
    fun syncMonitorServiceState(keepRunning: Boolean)
}

class AutomationRepositoryImpl(
    private val context: Context,
    private val ruleDao: AutomationRuleDao,
    private val preferencesDataStore: DexbPreferencesDataStore,
    private val dexControllerRepository: DexControllerRepository,
    private val monitorRepository: SystemMonitorRepository
) : AutomationRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        scope.launch {
            ensureSeeded()
            val prefs = preferencesDataStore.current()
            if (prefs.autoOpenDexEnabled) {
                syncMonitorServiceState(true)
            }
        }
    }

    override fun observeRules(): Flow<List<AutomationRuleEntity>> = ruleDao.observeAll()

    override suspend fun ensureSeeded() {
        if (ruleDao.count() > 0) return
        val prefs = preferencesDataStore.current()
        ruleDao.insert(
            AutomationRuleEntity(
                name = "Tự mở One UI Desktop khi kết nối màn hình / TV",
                triggerType = AutomationTriggerType.ON_EXTERNAL_DISPLAY_CONNECTED.storageKey,
                targetDisplayKey = "*",
                actionType = AutomationActionType.START_ONEUI_DESKTOP.storageKey,
                delaySeconds = 1,
                enabled = prefs.autoOpenDexEnabled
            )
        )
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
        syncMonitorServiceFromEnabledRules()
        return id
    }

    override suspend fun toggleRule(id: Long, enabled: Boolean) {
        ruleDao.setEnabled(id, enabled)
        syncMonitorServiceFromEnabledRules()
    }

    override suspend fun deleteRule(id: Long) {
        ruleDao.deleteById(id)
        syncMonitorServiceFromEnabledRules()
    }

    private suspend fun syncMonitorServiceFromEnabledRules() {
        val enabled = ruleDao.getEnabledRules()
        val hasAutoStart = enabled.any {
            it.triggerType == AutomationTriggerType.ON_EXTERNAL_DISPLAY_CONNECTED.storageKey
        }
        preferencesDataStore.setAutoOpenDexEnabled(hasAutoStart)
        syncMonitorServiceState(hasAutoStart || dexControllerRepository.state.value.isDesktopRunning)
    }

    override suspend fun evaluateOnDisplayConnected(display: ExternalDisplayInfo): Int {
        ensureSeeded()
        val rules = ruleDao.getEnabledRules().filter {
            it.triggerType == AutomationTriggerType.ON_EXTERNAL_DISPLAY_CONNECTED.storageKey &&
                (it.targetDisplayKey == "*" || it.targetDisplayKey == display.uniqueKey)
        }
        var executed = 0
        for (rule in rules) {
            if (rule.delaySeconds > 0) delay(rule.delaySeconds * 1000L)
            when (AutomationActionType.fromKey(rule.actionType)) {
                AutomationActionType.START_ONEUI_DESKTOP -> {
                    val res = dexControllerRepository.startDesktop(display.displayId)
                    if (res.isSuccess) {
                        ruleDao.markTriggered(rule.id, System.currentTimeMillis())
                        executed++
                        evaluateOnDexVerifiedActive(display)
                    }
                }
                AutomationActionType.TURN_OFF_PHONE_SCREEN -> {
                    if (dexControllerRepository.state.value.isDesktopRunning) {
                        dexControllerRepository.setPhoneScreenOff(true)
                        ruleDao.markTriggered(rule.id, System.currentTimeMillis())
                        executed++
                    }
                }
                else -> Unit
            }
        }
        return executed
    }

    private suspend fun evaluateOnDexVerifiedActive(display: ExternalDisplayInfo) {
        val postRules = ruleDao.getEnabledRules().filter {
            it.triggerType == AutomationTriggerType.ON_DEX_VERIFIED_ACTIVE.storageKey &&
                (it.targetDisplayKey == "*" || it.targetDisplayKey == display.uniqueKey)
        }
        for (rule in postRules) {
            if (rule.delaySeconds > 0) delay(rule.delaySeconds * 1000L)
            if (AutomationActionType.fromKey(rule.actionType) == AutomationActionType.TURN_OFF_PHONE_SCREEN) {
                dexControllerRepository.setPhoneScreenOff(true)
                ruleDao.markTriggered(rule.id, System.currentTimeMillis())
            }
        }
    }

    override suspend fun evaluateOnDisplayDisconnected(displayId: Int): Int {
        ensureSeeded()
        val rules = ruleDao.getEnabledRules().filter {
            it.triggerType == AutomationTriggerType.ON_EXTERNAL_DISPLAY_DISCONNECTED.storageKey
        }
        var executed = 0
        for (rule in rules) {
            if (AutomationActionType.fromKey(rule.actionType) == AutomationActionType.RESTORE_DEFAULT_DISPLAY) {
                dexControllerRepository.endSession(exiting = false)
                ruleDao.markTriggered(rule.id, System.currentTimeMillis())
                executed++
            }
        }
        return executed
    }

    override fun syncMonitorServiceState(keepRunning: Boolean) {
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
}
