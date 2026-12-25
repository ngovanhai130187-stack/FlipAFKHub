package vn.chrelay.dexbpersonal2.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "session_logs")
data class SessionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestampMs: Long,
    val displayId: Int,
    val displayName: String,
    val connectionType: String,
    val sessionMode: String,
    val controllerBackend: String,
    val success: Boolean,
    val detail: String
)

@Entity(tableName = "display_profiles")
data class DisplayProfileEntity(
    @PrimaryKey val displayKey: String,
    val displayName: String,
    val connectionType: String,
    val lastWidth: Int,
    val lastHeight: Int,
    val lastRefreshHz: Int,
    val canHostTasks: Boolean?,
    val autoLaunchDex: Boolean = false,
    val preferVirtualPresentation: Boolean = false,
    val customDpi: Int = 0,
    val lastSeenMs: Long
)

@Entity(tableName = "automation_rules")
data class AutomationRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val triggerType: String,
    val targetDisplayKey: String = "*",
    val actionType: String,
    val delaySeconds: Int = 0,
    val enabled: Boolean = true,
    val lastTriggeredMs: Long = 0L
)

@Entity(tableName = "diagnostic_events")
data class DiagnosticEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestampMs: Long,
    val module: String,
    val severity: String,
    val title: String,
    val message: String
)
