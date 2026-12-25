package vn.chrelay.dexbpersonal2.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionLogDao {
    @Query("SELECT * FROM session_logs ORDER BY timestampMs DESC LIMIT :limit")
    fun observeRecent(limit: Int = 40): Flow<List<SessionLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: SessionLogEntity): Long

    @Query("DELETE FROM session_logs WHERE id NOT IN (SELECT id FROM session_logs ORDER BY timestampMs DESC LIMIT :keepCount)")
    suspend fun pruneOld(keepCount: Int = 100)

    @Query("DELETE FROM session_logs")
    suspend fun clearAll()
}

@Dao
interface DisplayProfileDao {
    @Query("SELECT * FROM display_profiles ORDER BY lastSeenMs DESC")
    fun observeAll(): Flow<List<DisplayProfileEntity>>

    @Query("SELECT * FROM display_profiles WHERE displayKey = :key LIMIT 1")
    suspend fun getByKey(key: String): DisplayProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: DisplayProfileEntity)

    @Query("UPDATE display_profiles SET autoLaunchDex = :enabled WHERE displayKey = :key")
    suspend fun updateAutoLaunch(key: String, enabled: Boolean)

    @Query("UPDATE display_profiles SET preferVirtualPresentation = :prefer WHERE displayKey = :key")
    suspend fun updatePreferVirtual(key: String, prefer: Boolean)

    @Query("DELETE FROM display_profiles WHERE displayKey = :key")
    suspend fun deleteByKey(key: String)
}

@Dao
interface AutomationRuleDao {
    @Query("SELECT * FROM automation_rules ORDER BY id ASC")
    fun observeAll(): Flow<List<AutomationRuleEntity>>

    @Query("SELECT * FROM automation_rules WHERE enabled = 1 ORDER BY id ASC")
    suspend fun getEnabledRules(): List<AutomationRuleEntity>

    @Query("SELECT COUNT(*) FROM automation_rules")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(rule: AutomationRuleEntity): Long

    @Update
    suspend fun update(rule: AutomationRuleEntity)

    @Query("UPDATE automation_rules SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    @Query("UPDATE automation_rules SET lastTriggeredMs = :timestampMs WHERE id = :id")
    suspend fun markTriggered(id: Long, timestampMs: Long)

    @Query("DELETE FROM automation_rules WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface DiagnosticEventDao {
    @Query("SELECT * FROM diagnostic_events ORDER BY timestampMs DESC LIMIT :limit")
    fun observeRecent(limit: Int = 120): Flow<List<DiagnosticEventEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(event: DiagnosticEventEntity): Long

    @Query("DELETE FROM diagnostic_events WHERE id NOT IN (SELECT id FROM diagnostic_events ORDER BY timestampMs DESC LIMIT :keepCount)")
    suspend fun pruneOld(keepCount: Int = 250)

    @Query("DELETE FROM diagnostic_events")
    suspend fun clearAll()
}
