package com.omniquest.core.database

import androidx.room.Transaction
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface OptimizationProfileDao {
    @Query("SELECT * FROM optimization_profiles ORDER BY updatedAtMs DESC")
    fun observeAll(): Flow<List<OptimizationProfileEntity>>

    @Query("SELECT * FROM optimization_profiles WHERE packageName = :pkg ORDER BY rating DESC, updatedAtMs DESC")
    suspend fun findByPackage(pkg: String): List<OptimizationProfileEntity>

    @Query("SELECT * FROM optimization_profiles WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): OptimizationProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: OptimizationProfileEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(profiles: List<OptimizationProfileEntity>)

    @Query("DELETE FROM optimization_profiles WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT COUNT(*) FROM optimization_profiles")
    suspend fun count(): Int
}

@Dao
interface AppCustomMetaDao {
    @Transaction
    suspend fun recordLaunch(packageName: String, timeMs: Long) {
        val existing = find(packageName) ?: AppCustomMetaEntity(packageName)
        upsert(existing.copy(launchCount = existing.launchCount + 1, lastLaunchedMs = timeMs))
    }

    @Query("SELECT * FROM app_custom_meta")
    fun observeAll(): Flow<List<AppCustomMetaEntity>>

    @Query("SELECT * FROM app_custom_meta WHERE packageName = :pkg LIMIT 1")
    suspend fun find(pkg: String): AppCustomMetaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(meta: AppCustomMetaEntity)
}

@Dao
interface InstallHistoryDao {
    @Query("SELECT * FROM install_history ORDER BY createdAtMs DESC LIMIT 100")
    fun observeAll(): Flow<List<InstallHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: InstallHistoryEntity)

    @Query("DELETE FROM install_history")
    suspend fun clearAll()
}

@Dao
interface DownloadRecordDao {
    @Query("SELECT * FROM download_records ORDER BY priority DESC, createdAtMs DESC")
    fun observeAll(): Flow<List<DownloadRecordEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: DownloadRecordEntity)

    @Query("DELETE FROM download_records WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface BackupRecordDao {
    @Query("SELECT * FROM backup_records ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<BackupRecordEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: BackupRecordEntity)

    @Query("DELETE FROM backup_records WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface AutomationRuleDao {
    @Query("SELECT * FROM automation_rules ORDER BY name ASC")
    fun observeAll(): Flow<List<AutomationRuleEntity>>

    @Query("SELECT * FROM automation_rules WHERE enabled = 1")
    suspend fun getEnabled(): List<AutomationRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: AutomationRuleEntity)

    @Query("DELETE FROM automation_rules WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface TelemetrySampleDao {
    @Query("SELECT * FROM telemetry_samples ORDER BY timestampMs DESC LIMIT :limit")
    fun observeRecent(limit: Int = 180): Flow<List<TelemetrySampleEntity>>

    @Query("SELECT * FROM telemetry_samples WHERE timestampMs >= :sinceMs ORDER BY timestampMs ASC")
    suspend fun getSince(sinceMs: Long): List<TelemetrySampleEntity>

    @Insert
    suspend fun insert(sample: TelemetrySampleEntity)

    @Query("DELETE FROM telemetry_samples WHERE timestampMs < :beforeMs")
    suspend fun pruneBefore(beforeMs: Long)

    @Query("DELETE FROM telemetry_samples")
    suspend fun clearAll()
}

@Dao
interface NetworkBookmarkDao {
    @Query("SELECT * FROM network_bookmarks ORDER BY name ASC")
    fun observeAll(): Flow<List<NetworkBookmarkEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: NetworkBookmarkEntity)

    @Delete
    suspend fun delete(item: NetworkBookmarkEntity)
}

@Dao
interface SavedAdbCommandDao {
    @Query("SELECT * FROM saved_adb_commands ORDER BY category ASC, title ASC")
    fun observeAll(): Flow<List<SavedAdbCommandEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<SavedAdbCommandEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: SavedAdbCommandEntity)

    @Query("DELETE FROM saved_adb_commands WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT COUNT(*) FROM saved_adb_commands")
    suspend fun count(): Int
}
