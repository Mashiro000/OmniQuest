package com.omniquest.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "optimization_profiles")
data class OptimizationProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val packageName: String?,
    val targetDevice: String,
    val appVersionFilter: String,
    val presetMode: String,
    val resolutionScale: Float,
    val customWidth: Int?,
    val customHeight: Int?,
    val refreshRateHz: Int?,
    val cpuLevel: Int?,
    val gpuLevel: Int?,
    val ffrLevel: Int?,
    val dynamicFfr: Boolean?,
    val enableSharpening: Boolean,
    val enableSuperResolution: Boolean,
    val gpuBoost: Boolean,
    val source: String,
    val rating: Float,
    val ratingCount: Int,
    val notes: String,
    val updatedAtMs: Long
)

@Entity(tableName = "app_custom_meta")
data class AppCustomMetaEntity(
    @PrimaryKey val packageName: String,
    val customLabel: String? = null,
    val isFavorite: Boolean = false,
    val isHidden: Boolean = false,
    val inDock: Boolean = false,
    val groupName: String = "",
    val customCoverUri: String? = null,
    val customLaunchArgs: String = "",
    val boundProfileId: String? = null,
    val launchCount: Int = 0,
    val lastLaunchedMs: Long = 0L
)

@Entity(tableName = "install_history")
data class InstallHistoryEntity(
    @PrimaryKey val id: String,
    val fileName: String,
    val sourcePath: String,
    val format: String,
    val packageName: String?,
    val versionName: String?,
    val status: String,
    val message: String,
    val errorDiagnosis: String?,
    val createdAtMs: Long,
    val completedAtMs: Long?
)

@Entity(tableName = "download_records")
data class DownloadRecordEntity(
    @PrimaryKey val id: String,
    val title: String,
    val url: String,
    val destinationPath: String,
    val priority: Int,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val status: String,
    val autoExtract: Boolean,
    val autoInstall: Boolean,
    val expectedSha256: String?,
    val errorMessage: String?,
    val createdAtMs: Long
)

@Entity(tableName = "backup_records")
data class BackupRecordEntity(
    @PrimaryKey val id: String,
    val packageName: String,
    val appLabel: String,
    val versionName: String,
    val backupDirPath: String,
    val createdAtMs: Long,
    val totalSizeBytes: Long,
    val sha256: String,
    val backedUpApk: Boolean,
    val backedUpObb: Boolean,
    val backedUpExternalData: Boolean,
    val backedUpProfile: Boolean
)

@Entity(tableName = "automation_rules")
data class AutomationRuleEntity(
    @PrimaryKey val id: String,
    val name: String,
    val enabled: Boolean,
    val triggerType: String,
    val triggerParam: String,
    val conditionExpr: String,
    val actionsJson: String,
    val lastRunMs: Long?,
    val lastRunResult: String
)

@Entity(tableName = "telemetry_samples")
data class TelemetrySampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long,
    val packageName: String,
    val fps: Float,
    val frameTimeMs: Float,
    val cpuUsage: Float,
    val gpuUsage: Float,
    val ramUsedMb: Int,
    val batteryPercent: Int,
    val batteryTempC: Float,
    val socTempC: Float,
    val refreshRateHz: Float,
    @androidx.room.ColumnInfo(defaultValue = "0") val measuredMetrics: Boolean = false
)

@Entity(tableName = "network_bookmarks")
data class NetworkBookmarkEntity(
    @PrimaryKey val id: String,
    val name: String,
    val protocol: String,
    val host: String,
    val port: Int,
    val shareOrPath: String,
    val username: String,
    val password: String
)

@Entity(tableName = "saved_adb_commands")
data class SavedAdbCommandEntity(
    @PrimaryKey val id: String,
    val title: String,
    val command: String,
    val category: String,
    val dangerous: Boolean = false
)
