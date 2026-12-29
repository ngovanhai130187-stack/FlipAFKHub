package vn.chrelay.dexbpersonal2.feature.monitor.data

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.flipafk.hub.log.AppJournal
import vn.chrelay.dexbpersonal2.core.database.DiagnosticEventDao
import vn.chrelay.dexbpersonal2.core.database.DiagnosticEventEntity
import vn.chrelay.dexbpersonal2.core.database.SessionLogDao
import vn.chrelay.dexbpersonal2.core.database.SessionLogEntity
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity
import vn.chrelay.dexbpersonal2.core.model.SystemHealthSnapshot
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

interface SystemMonitorRepository {
    val healthSnapshot: StateFlow<SystemHealthSnapshot>
    fun observeDiagnosticEvents(): Flow<List<DiagnosticEventEntity>>
    fun observeSessionLogs(): Flow<List<SessionLogEntity>>
    fun recordEvent(module: String, severity: DiagnosticSeverity, title: String, message: String)
    suspend fun recordSessionLog(
        displayId: Int,
        displayName: String,
        connectionType: String,
        sessionMode: String,
        controllerBackend: String,
        success: Boolean,
        detail: String
    )
    fun refreshHealth(
        routedInputs: List<String> = healthSnapshot.value.routedInputDevices,
        controllerUid: Int = healthSnapshot.value.controllerUid,
        controllerPid: Int = healthSnapshot.value.controllerPid
    )
    suspend fun clearDiagnostics()
    suspend fun clearSessionLogs()
    fun formatDiagnosticReport(
        events: List<DiagnosticEventEntity>,
        sessions: List<SessionLogEntity>
    ): String
}

class SystemMonitorRepositoryImpl(
    private val context: Context,
    private val diagnosticEventDao: DiagnosticEventDao,
    private val sessionLogDao: SessionLogDao
) : SystemMonitorRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _healthSnapshot = MutableStateFlow(SystemHealthSnapshot())
    override val healthSnapshot: StateFlow<SystemHealthSnapshot> = _healthSnapshot.asStateFlow()

    init {
        refreshHealth()
    }

    override fun observeDiagnosticEvents(): Flow<List<DiagnosticEventEntity>> =
        diagnosticEventDao.observeRecent(120)

    override fun observeSessionLogs(): Flow<List<SessionLogEntity>> =
        sessionLogDao.observeRecent(40)

    override fun recordEvent(
        module: String,
        severity: DiagnosticSeverity,
        title: String,
        message: String
    ) {
        scope.launch {
            runCatching {
                diagnosticEventDao.insert(
                    DiagnosticEventEntity(
                        timestampMs = System.currentTimeMillis(),
                        module = module,
                        severity = severity.storageKey,
                        title = title,
                        message = message.take(500)
                    )
                )
                diagnosticEventDao.pruneOld(AppJournal.KEEP)
            }
        }
    }

    override suspend fun recordSessionLog(
        displayId: Int,
        displayName: String,
        connectionType: String,
        sessionMode: String,
        controllerBackend: String,
        success: Boolean,
        detail: String
    ) {
        runCatching {
            sessionLogDao.insert(
                SessionLogEntity(
                    timestampMs = System.currentTimeMillis(),
                    displayId = displayId,
                    displayName = displayName,
                    connectionType = connectionType,
                    sessionMode = sessionMode,
                    controllerBackend = controllerBackend,
                    success = success,
                    detail = detail.take(400)
                )
            )
            sessionLogDao.pruneOld(100)
        }
    }

    override fun refreshHealth(
        routedInputs: List<String>,
        controllerUid: Int,
        controllerPid: Int
    ) {
        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val percent = if (level >= 0) (level * 100) / scale else -1
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val tempC = tempTenths / 10f
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val pm = context.getSystemService(PowerManager::class.java)
        val thermalLevel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { pm.currentThermalStatus }.getOrDefault(0)
        } else {
            0
        }
        val thermalLabel = when (thermalLevel) {
            0 -> "Bình thường"
            1 -> "Hơi ấm (Light)"
            2 -> "Ấm (Moderate)"
            3 -> "Nóng (Severe)"
            else -> "Rất nóng (Critical)"
        }

        val am = context.getSystemService(ActivityManager::class.java)
        val memInfo = ActivityManager.MemoryInfo()
        runCatching { am.getMemoryInfo(memInfo) }
        val totalMb = memInfo.totalMem / (1024L * 1024L)
        val usedMb = (memInfo.totalMem - memInfo.availMem).coerceAtLeast(0L) / (1024L * 1024L)

        _healthSnapshot.value = SystemHealthSnapshot(
            batteryPercent = percent,
            batteryTempC = tempC,
            isCharging = charging,
            thermalStatusLabel = thermalLabel,
            thermalSeverityLevel = thermalLevel,
            memoryUsedMb = usedMb,
            memoryTotalMb = totalMb,
            routedInputDevices = routedInputs,
            controllerUid = controllerUid,
            controllerPid = controllerPid,
            lastSampledMs = System.currentTimeMillis()
        )
    }

    override suspend fun clearDiagnostics() {
        diagnosticEventDao.clearAll()
    }

    override suspend fun clearSessionLogs() {
        sessionLogDao.clearAll()
    }

    override fun formatDiagnosticReport(
        events: List<DiagnosticEventEntity>,
        sessions: List<SessionLogEntity>
    ): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val health = _healthSnapshot.value
        val sb = StringBuilder()
        sb.appendLine("=== DEXB PERSONAL 2.0 DIAGNOSTIC REPORT ===")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine("Battery: ${health.batteryPercent}% | Temp: ${health.batteryTempC}°C | Thermal: ${health.thermalStatusLabel}")
        sb.appendLine("RAM: ${health.memoryUsedMb}/${health.memoryTotalMb} MB | UID=${health.controllerUid} PID=${health.controllerPid}")
        sb.appendLine("Routed Inputs: ${health.routedInputDevices.joinToString(", ").ifBlank { "None" }}")
        sb.appendLine()
        sb.appendLine("--- Recent Sessions (${sessions.size}) ---")
        sessions.take(15).forEach { s ->
            sb.appendLine("[${fmt.format(Date(s.timestampMs))}] ${s.displayName} (#${s.displayId}) | ${s.sessionMode} | ok=${s.success} | ${s.detail}")
        }
        sb.appendLine()
        sb.appendLine("--- Diagnostic Events (${events.size}) ---")
        events.take(40).forEach { e ->
            sb.appendLine("[${fmt.format(Date(e.timestampMs))}] [${e.severity}] [${e.module}] ${e.title}: ${e.message}")
        }
        return sb.toString()
    }
}
