package com.omniquest.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.omniquest.core.model.FfrLevel
import com.omniquest.core.model.OptimizationPresetMode
import com.omniquest.core.model.OptimizationProfile
import com.omniquest.core.model.QuestModel

@Database(
    entities = [
        OptimizationProfileEntity::class,
        AppCustomMetaEntity::class,
        InstallHistoryEntity::class,
        DownloadRecordEntity::class,
        BackupRecordEntity::class,
        AutomationRuleEntity::class,
        TelemetrySampleEntity::class,
        NetworkBookmarkEntity::class,
        SavedAdbCommandEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class OmniDatabase : RoomDatabase() {
    abstract fun optimizationProfileDao(): OptimizationProfileDao
    abstract fun appCustomMetaDao(): AppCustomMetaDao
    abstract fun installHistoryDao(): InstallHistoryDao
    abstract fun downloadRecordDao(): DownloadRecordDao
    abstract fun backupRecordDao(): BackupRecordDao
    abstract fun automationRuleDao(): AutomationRuleDao
    abstract fun telemetrySampleDao(): TelemetrySampleDao
    abstract fun networkBookmarkDao(): NetworkBookmarkDao
    abstract fun savedAdbCommandDao(): SavedAdbCommandDao

    companion object {
        @Volatile
        private var INSTANCE: OmniDatabase? = null

        private val telemetryMigration = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE telemetry_samples ADD COLUMN measuredMetrics INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): OmniDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    OmniDatabase::class.java,
                    "omniquest.db"
                ).addMigrations(telemetryMigration).build().also { INSTANCE = it }
            }
    }
}

fun OptimizationProfileEntity.toModel(): OptimizationProfile = OptimizationProfile(
    id = id,
    name = name,
    packageName = packageName,
    targetDevice = runCatching { QuestModel.valueOf(targetDevice) }.getOrDefault(QuestModel.QUEST_3),
    appVersionFilter = appVersionFilter,
    presetMode = runCatching { OptimizationPresetMode.valueOf(presetMode) }.getOrDefault(OptimizationPresetMode.CUSTOM),
    resolutionScale = resolutionScale,
    customWidth = customWidth,
    customHeight = customHeight,
    refreshRateHz = refreshRateHz,
    cpuLevel = cpuLevel,
    gpuLevel = gpuLevel,
    ffrLevel = ffrLevel?.let { v -> FfrLevel.entries.firstOrNull { it.value == v } },
    dynamicFfr = dynamicFfr,
    enableSharpening = enableSharpening,
    enableSuperResolution = enableSuperResolution,
    gpuBoost = gpuBoost,
    source = source,
    rating = rating,
    ratingCount = ratingCount,
    notes = notes,
    updatedAtMs = updatedAtMs
)

fun OptimizationProfile.toEntity(): OptimizationProfileEntity = OptimizationProfileEntity(
    id = id,
    name = name,
    packageName = packageName,
    targetDevice = targetDevice.name,
    appVersionFilter = appVersionFilter,
    presetMode = presetMode.name,
    resolutionScale = resolutionScale,
    customWidth = customWidth,
    customHeight = customHeight,
    refreshRateHz = refreshRateHz,
    cpuLevel = cpuLevel,
    gpuLevel = gpuLevel,
    ffrLevel = ffrLevel?.value,
    dynamicFfr = dynamicFfr,
    enableSharpening = enableSharpening,
    enableSuperResolution = enableSuperResolution,
    gpuBoost = gpuBoost,
    source = source,
    rating = rating,
    ratingCount = ratingCount,
    notes = notes,
    updatedAtMs = updatedAtMs
)

/**
 * Original built-in offline profile presets & common Quest ADB command bookmarks.
 */
object OmniSeedData {
    suspend fun seedIfEmpty(db: OmniDatabase, detectedModel: QuestModel) {
        val now = System.currentTimeMillis()
        if (db.optimizationProfileDao().count() == 0) {
            val highHz = if (120 in detectedModel.supportedRefreshRates) 120 else 90
            val profiles = listOf(
                OptimizationProfile(
                    id = "preset_original",
                    name = "原始画质（恢复默认）",
                    packageName = null,
                    targetDevice = detectedModel,
                    presetMode = OptimizationPresetMode.ORIGINAL,
                    resolutionScale = 1.0f,
                    refreshRateHz = null,
                    cpuLevel = null,
                    gpuLevel = null,
                    ffrLevel = null,
                    dynamicFfr = null,
                    source = "OFFICIAL_PRESET",
                    rating = 5.0f,
                    ratingCount = 1,
                    notes = "清除全部 debug.oculus.* 覆写，完全使用系统默认参数",
                    updatedAtMs = now
                ),
                OptimizationProfile(
                    id = "preset_battery",
                    name = "续航优先（低功耗）",
                    packageName = null,
                    targetDevice = detectedModel,
                    presetMode = OptimizationPresetMode.BATTERY,
                    resolutionScale = 0.85f,
                    refreshRateHz = 72,
                    cpuLevel = 2,
                    gpuLevel = 2,
                    ffrLevel = FfrLevel.HIGH,
                    dynamicFfr = true,
                    source = "OFFICIAL_PRESET",
                    rating = 4.7f,
                    ratingCount = 1,
                    notes = "降低渲染负载并开启高档动态注视点渲染，显著延长观影与轻度游戏续航",
                    updatedAtMs = now
                ),
                OptimizationProfile(
                    id = "preset_balanced",
                    name = "均衡推荐（日常首选）",
                    packageName = null,
                    targetDevice = detectedModel,
                    presetMode = OptimizationPresetMode.BALANCED,
                    resolutionScale = 1.15f,
                    refreshRateHz = 90,
                    cpuLevel = 3,
                    gpuLevel = 3,
                    ffrLevel = FfrLevel.LOW,
                    dynamicFfr = true,
                    source = "OFFICIAL_PRESET",
                    rating = 4.9f,
                    ratingCount = 1,
                    notes = "兼顾清晰度与 90Hz 流畅度，适合绝大多数 VR/MR 应用",
                    updatedAtMs = now
                ),
                OptimizationProfile(
                    id = "preset_hd",
                    name = "高清锐利（1.35x 超采样）",
                    packageName = null,
                    targetDevice = detectedModel,
                    presetMode = OptimizationPresetMode.HD,
                    resolutionScale = 1.35f,
                    refreshRateHz = 72,
                    cpuLevel = 3,
                    gpuLevel = detectedModel.maxGpuLevel,
                    ffrLevel = FfrLevel.MEDIUM,
                    dynamicFfr = true,
                    enableSharpening = true,
                    source = "OFFICIAL_PRESET",
                    rating = 4.8f,
                    ratingCount = 1,
                    notes = "大幅提升纹理与远景文字锐度，适合解谜、模拟、桌面串流与影音",
                    updatedAtMs = now
                ),
                OptimizationProfile(
                    id = "preset_performance",
                    name = "性能优先（高刷竞技）",
                    packageName = null,
                    targetDevice = detectedModel,
                    presetMode = OptimizationPresetMode.PERFORMANCE,
                    resolutionScale = 1.0f,
                    refreshRateHz = highHz,
                    cpuLevel = detectedModel.maxCpuLevel,
                    gpuLevel = detectedModel.maxGpuLevel,
                    ffrLevel = FfrLevel.MEDIUM,
                    dynamicFfr = true,
                    gpuBoost = true,
                    source = "OFFICIAL_PRESET",
                    rating = 4.8f,
                    ratingCount = 1,
                    notes = "面向音游与 FPS 竞技的高帧率低延迟方案",
                    updatedAtMs = now
                ),
                OptimizationProfile(
                    id = "preset_ultra",
                    name = "极致画质（1.55x 极限清晰）",
                    packageName = null,
                    targetDevice = detectedModel,
                    presetMode = OptimizationPresetMode.ULTRA,
                    resolutionScale = 1.55f,
                    refreshRateHz = 72,
                    cpuLevel = detectedModel.maxCpuLevel,
                    gpuLevel = detectedModel.maxGpuLevel,
                    ffrLevel = FfrLevel.HIGH,
                    dynamicFfr = true,
                    enableSharpening = true,
                    gpuBoost = true,
                    source = "OFFICIAL_PRESET",
                    rating = 4.6f,
                    ratingCount = 1,
                    notes = "高发热高耗电，推荐 Quest 3 / 3S 搭配外接电源使用",
                    updatedAtMs = now
                ),
                OptimizationProfile(
                    id = "preset_home_shell",
                    name = "Horizon 系统主界面高清方案",
                    packageName = "SYSTEM_HOME",
                    targetDevice = detectedModel,
                    presetMode = OptimizationPresetMode.HD,
                    resolutionScale = 1.25f,
                    refreshRateHz = 90,
                    cpuLevel = 3,
                    gpuLevel = 3,
                    ffrLevel = FfrLevel.LOW,
                    dynamicFfr = true,
                    source = "OFFICIAL_PRESET",
                    rating = 4.9f,
                    ratingCount = 1,
                    notes = "系统桌面与 2D 空间窗口专属清晰度增强",
                    updatedAtMs = now
                ),
                OptimizationProfile(
                    id = "game_beatsaber_q3",
                    name = "Beat Saber · 高刷高清",
                    packageName = "com.beatgames.beatsaber",
                    targetDevice = detectedModel,
                    presetMode = OptimizationPresetMode.PERFORMANCE,
                    resolutionScale = 1.25f,
                    refreshRateHz = highHz,
                    cpuLevel = 4,
                    gpuLevel = detectedModel.maxGpuLevel,
                    ffrLevel = FfrLevel.LOW,
                    dynamicFfr = false,
                    source = "OFFICIAL_PRESET",
                    rating = 4.9f,
                    ratingCount = 1,
                    notes = "高刷新率与清晰光剑边缘兼顾",
                    updatedAtMs = now
                ),
                OptimizationProfile(
                    id = "game_vrchat_q3",
                    name = "VRChat · 流畅稳帧",
                    packageName = "com.vrchat.oculus.quest",
                    targetDevice = detectedModel,
                    presetMode = OptimizationPresetMode.BALANCED,
                    resolutionScale = 1.1f,
                    refreshRateHz = 72,
                    cpuLevel = detectedModel.maxCpuLevel,
                    gpuLevel = detectedModel.maxGpuLevel,
                    ffrLevel = FfrLevel.HIGH,
                    dynamicFfr = true,
                    source = "OFFICIAL_PRESET",
                    rating = 4.7f,
                    ratingCount = 1,
                    notes = "优先拉满 CPU/GPU 等级与动态 FFR 以应对多人房间负载",
                    updatedAtMs = now
                )
            )
            db.optimizationProfileDao().upsertAll(profiles.map { it.toEntity() })
        }

        if (db.savedAdbCommandDao().count() == 0) {
            db.savedAdbCommandDao().upsertAll(
                listOf(
                    SavedAdbCommandEntity("cmd_1", "查看当前刷新率与渲染属性", "getprop | grep debug.oculus", "画质诊断", false),
                    SavedAdbCommandEntity("cmd_2", "查看左右手柄与追踪状态", "dumpsys OVRRemoteService | head -n 35", "硬件诊断", false),
                    SavedAdbCommandEntity("cmd_3", "查看系统温控与传感器温度", "dumpsys thermalservice | head -n 30", "硬件诊断", false),
                    SavedAdbCommandEntity("cmd_4", "查看当前前台活动窗口", "dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity'", "系统调试", false),
                    SavedAdbCommandEntity("cmd_5", "重置全部 Oculus 画质覆写", "setprop debug.oculus.textureWidth \"\" && setprop debug.oculus.textureHeight \"\" && setprop debug.oculus.refreshRate \"\" && setprop debug.oculus.cpuLevel \"\" && setprop debug.oculus.gpuLevel \"\"", "画质诊断", false),
                    SavedAdbCommandEntity("cmd_6", "清理后台空闲进程缓存", "am kill-all", "系统维护", false),
                    SavedAdbCommandEntity("cmd_7", "打开 Android 原生系统设置", "am start -a android.settings.SETTINGS", "快捷入口", false),
                    SavedAdbCommandEntity("cmd_8", "重启 Quest 头显", "reboot", "高风险操作", true)
                )
            )
        }
    }
}
