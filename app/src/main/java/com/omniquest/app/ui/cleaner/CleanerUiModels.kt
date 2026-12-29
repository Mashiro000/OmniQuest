package com.omniquest.app.ui.cleaner

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.AutoDelete
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.FolderDelete
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Vrpano
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

/** 空间清理模块内所有页面路由。 */
enum class CleanerRoute {
    HOME,
    SCANNING,
    RESULTS,
    CLEANING,
    CLEAN_REPORT,
    APP_CLEANER,
    INSTALLER_MANAGER,
    RESIDUE_MANAGER,
    SIDELOAD,
    STORAGE_ANALYSIS,
    DUPLICATE_FILES,
    LARGE_FILES,
    GAME_SPACE,
    MEDIA_ANALYSIS,
    SMART_RECLAIM,
    AI_ANALYSIS,
    RULES_CENTER,
    RECYCLE_BIN,
    HISTORY_HUB,
    SETTINGS
}

/** 四级安全等级（绿/黄/橙/红）。 */
enum class SafetyLevel(
    val label: String,
    val shortLabel: String,
    val color: Color,
    val defaultSelected: Boolean,
    val canClean: Boolean
) {
    SAFE_GREEN("推荐清理", "绿灯 · 安全", Color(0xFF4ADE80), true, true),
    REVIEW_YELLOW("建议复核", "黄灯 · 复核", Color(0xFFFBBF24), false, true),
    ANALYZE_ORANGE("仅分析", "橙灯 · 仅分析", Color(0xFFFB923C), false, false),
    PROTECTED_RED("禁止清理", "红灯 · 保护", Color(0xFFF87171), false, false)
}

/** 统一扫描覆盖的普通垃圾与确认分类。 */
enum class UnifiedJunkCategory(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val defaultSafety: SafetyLevel,
    val needsManualConfirm: Boolean,
    val noByteClaim: Boolean = false,
    val hasUnestimableSystemAction: Boolean = false
) {
    APP_CACHE(
        id = "app_cache",
        title = "应用缓存",
        subtitle = "外部缓存、图片/网络/视频临时缓存与 WebView 可再生缓存",
        icon = Icons.Rounded.CleaningServices,
        defaultSafety = SafetyLevel.SAFE_GREEN,
        needsManualConfirm = false
    ),
    SYSTEM_JUNK(
        id = "system_junk",
        title = "系统垃圾",
        subtitle = "通过 Shizuku 按需执行系统缓存回收（容量无法精确估算）",
        icon = Icons.Rounded.Memory,
        defaultSafety = SafetyLevel.SAFE_GREEN,
        needsManualConfirm = false,
        hasUnestimableSystemAction = true
    ),
    TEMP_FILES(
        id = "temp_files",
        title = "临时文件",
        subtitle = ".tmp / .temp / .cache 过期临时文件（.part/.bak 与疑似备份强制保护）",
        icon = Icons.Rounded.AutoDelete,
        defaultSafety = SafetyLevel.SAFE_GREEN,
        needsManualConfirm = false
    ),
    LOG_JUNK(
        id = "log_junk",
        title = "日志垃圾",
        subtitle = "过期运行日志、调试日志、崩溃报告与性能分析记录（保留近期日志）",
        icon = Icons.Rounded.BugReport,
        defaultSafety = SafetyLevel.SAFE_GREEN,
        needsManualConfirm = false
    ),
    TRANSFER_RESIDUE(
        id = "transfer_residue",
        title = "下载与传输残留",
        subtitle = "OmniLink 已完成导入的安装包副本及共享存储中的历史安装包",
        icon = Icons.Rounded.CloudDownload,
        defaultSafety = SafetyLevel.SAFE_GREEN,
        needsManualConfirm = false
    ),
    QUEST_JUNK(
        id = "quest_junk",
        title = "Quest 专项垃圾",
        subtitle = "Quest 浏览器缓存、投屏与录制缓存、OmniQuest 自身缓存",
        icon = Icons.Rounded.Vrpano,
        defaultSafety = SafetyLevel.SAFE_GREEN,
        needsManualConfirm = false
    ),
    EMPTY_ITEMS(
        id = "empty_items",
        title = "空文件与空目录",
        subtitle = "已确认废弃的零字节临时文件与空缓存目录（自动保护 .nomedia）",
        icon = Icons.Rounded.FolderOff,
        defaultSafety = SafetyLevel.SAFE_GREEN,
        needsManualConfirm = false,
        noByteClaim = true
    ),
    UNINSTALL_RESIDUE(
        id = "uninstall_residue",
        title = "卸载残留",
        subtitle = "Shizuku 增强扫描发现的已卸载应用 Android/data 与 obb 目录（保护疑似存档）",
        icon = Icons.Rounded.FolderDelete,
        defaultSafety = SafetyLevel.REVIEW_YELLOW,
        needsManualConfirm = true
    ),
    INSTALLER_JUNK(
        id = "installer_junk",
        title = "历史安装包",
        subtitle = "APK / APKS / APKM / XAPK 安装包，按安装状态与版本关系细分",
        icon = Icons.Rounded.InstallMobile,
        defaultSafety = SafetyLevel.REVIEW_YELLOW,
        needsManualConfirm = true
    ),
    THUMBNAIL_CACHE(
        id = "thumbnail_cache",
        title = "缩略图缓存",
        subtitle = "DCIM / Pictures / Movies 的 .thumbnails 缩略图（24 小时后可复核，不影响原始照片）",
        icon = Icons.Rounded.PhotoLibrary,
        defaultSafety = SafetyLevel.REVIEW_YELLOW,
        needsManualConfirm = true
    ),
    UNKNOWN_FILES(
        id = "unknown_files",
        title = "未知文件",
        subtitle = "规则暂未覆盖的疑难目录与文件，建议结合 AI 智能分析后复核",
        icon = Icons.Rounded.HelpOutline,
        defaultSafety = SafetyLevel.REVIEW_YELLOW,
        needsManualConfirm = true
    )
}

/** AI 智能分析运行模式（6 种）。 */
enum class CleanerAiMode(val title: String, val desc: String) {
    DISABLED("关闭 AI", "仅使用本地与在线规则库进行垃圾识别"),
    MANUAL("手动 AI 分析", "扫描完成后由用户按需触发 AI 逐项分析"),
    AUTO_AFTER_SCAN("扫描后自动分析", "每次扫描完成后自动分析疑难与未知项目"),
    SPECIFIC_APP("指定应用分析", "针对选中的单个应用进行深度缓存与数据判断"),
    SPECIFIC_CATEGORY("指定分类分析", "仅对选定的垃圾分类执行 AI 复核"),
    UNKNOWN_ONLY("未知文件分析", "仅对规则未命中的未知文件进行 AI 识别")
}

/** AI 结构化判断结果。 */
enum class AiDecision(val label: String, val color: Color) {
    CLEAN("建议清理", Color(0xFF4ADE80)),
    REVIEW("需要确认", Color(0xFFFBBF24)),
    KEEP("建议保留", Color(0xFF60A5FA)),
    UNKNOWN("无法确定", Color(0xFFCBD5E1))
}

/** 单个可清理/可检查条目。 */
data class CleanerUiItem(
    val id: String,
    val category: UnifiedJunkCategory,
    val appName: String,
    val packageName: String,
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val fileCount: Int = 1,
    val modifiedText: String,
    val subTypeTag: String,
    val safety: SafetyLevel,
    val reason: String,
    val impact: String,
    val matchedRuleId: String? = null,
    val aiDecision: AiDecision? = null,
    val aiConfidence: Float? = null,
    val aiReason: String? = null,
    val isSystemTrimAction: Boolean = false
)

/** 按应用聚合分组（用于结果页展开）。 */
data class CleanerAppGroup(
    val appName: String,
    val packageName: String,
    val items: List<CleanerUiItem>
) {
    val totalBytes: Long get() = items.sumOf { it.sizeBytes }
    val totalFileCount: Int get() = items.sumOf { it.fileCount }
}

/** AI 单项分析展示模型。 */
data class AiAnalysisEntry(
    val candidateId: String,
    val anonymizedLabel: String,
    val categoryTitle: String,
    val sizeRange: String,
    val decision: AiDecision,
    val confidence: Float,
    val reason: String,
    val impact: String,
    val riskLabel: String,
    val adopted: Boolean = false
)

/** 在线规则包模型。 */
data class RulePackUi(
    val id: String,
    val fileName: String,
    val name: String,
    val source: String,
    val version: String,
    val ruleCount: Int,
    val enabled: Boolean,
    val hasUpdate: Boolean,
    val latestVersion: String,
    val sha256Short: String,
    val updatedAt: String,
    val changelog: String,
    val rules: List<RuleItemUi>
)

data class RuleItemUi(
    val id: String,
    val name: String,
    val category: String,
    val risk: SafetyLevel,
    val matchSummary: String,
    val impact: String,
    val enabled: Boolean,
    val dryRunHits: Int
)

/** 存储空间分类切片。 */
data class StorageSliceUi(
    val id: String,
    val label: String,
    val bytes: Long,
    val color: Color
)

/** 大文件展示模型。 */
data class LargeFileUi(
    val id: String,
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val category: String,
    val appName: String,
    val modifiedText: String,
    val protectedNote: String? = null
)

/** 重复文件组模型。 */
data class DuplicateGroupUi(
    val id: String,
    val title: String,
    val type: String,
    val singleSizeBytes: Long,
    val sha256Short: String,
    val copies: List<DuplicateCopyUi>
)

data class DuplicateCopyUi(
    val id: String,
    val fileName: String,
    val path: String,
    val modifiedText: String,
    val isRecommendedKeep: Boolean = false,
    val identity: String? = null,
    val modifiedMs: Long = 0L
)

/** 应用专项清理项。 */
data class AppCleanProfileUi(
    val appName: String,
    val packageName: String,
    val totalBytes: Long,
    val cacheBytes: Long,
    val junkBytes: Long,
    val residueNote: String,
    val items: List<CleanerUiItem>
)

/** Quest 游戏空间分析项。 */
data class GameSpaceUi(
    val id: String,
    val name: String,
    val packageName: String,
    val apkBytes: Long,
    val obbBytes: Long,
    val dataBytes: Long,
    val cacheBytes: Long,
    val cleanableBytes: Long,
    val lastPlayed: String,
    val hasModsOrSaves: Boolean
) {
    val totalBytes: Long get() = apkBytes + obbBytes + dataBytes + cacheBytes
}

/** Quest 截图与录屏媒体项。 */
data class QuestMediaUi(
    val id: String,
    val name: String,
    val path: String,
    val isVideo: Boolean,
    val durationText: String?,
    val resolution: String,
    val sizeBytes: Long,
    val capturedAt: String,
    val timeBucket: String,
    val shortClip: Boolean = false
)

/** 清理历史记录。 */
@kotlinx.serialization.Serializable
data class CleanHistoryUi(
    val id: String,
    val timestamp: String,
    val deletedCount: Int,
    val deletedBytes: Long,
    val freeSpaceDeltaBytes: Long,
    val categories: List<String>,
    val appsAffected: Int,
    val skippedCount: Int,
    val failedCount: Int,
    val failureReason: String? = null
)

/** 忽略名单与保护项。 */
@kotlinx.serialization.Serializable
data class IgnoreEntryUi(
    val id: String,
    val scopeType: String, // 应用 / 目录 / 文件 / 规则
    val targetName: String,
    val targetPathOrId: String,
    val isBuiltInMandatory: Boolean,
    val addedAt: String
)

/** 回收站项目。 */
@kotlinx.serialization.Serializable
data class TrashEntryUi(
    val id: String,
    val name: String,
    val originalPath: String,
    val sizeBytes: Long,
    val deletedAt: String,
    val expiresInDays: Int
)

/** 清理完成报告数据。 */
data class CleanReportUi(
    val freedBytes: Long,
    val deletedCount: Int,
    val processedApps: Int,
    val completedCategories: List<String>,
    val skippedCount: Int,
    val failedCount: Int,
    val failedSummary: String?,
    val remainingFreeBytes: Long,
    val processedIds: Set<String> = emptySet(),
    val movedToTrash: Boolean,
    val logicalDeletedBytes: Long = 0,
    val trashBytes: Long = 0,
    val volumeDelta: Long? = null,
    val cancelled: Boolean = false,
    /** 预演结果：未真正删除，processedIds 为“将会处理”的集合。 */
    val dryRun: Boolean = false
)

/** 自动化与设置状态。 */
@kotlinx.serialization.Serializable
data class CleanerSettingsUi(
    val scheduledScanEnabled: Boolean = false,
    val scanIntervalIndex: Int = 1, // 0=每天, 1=每3天, 2=每周
    val lowSpaceAlertEnabled: Boolean = true,
    val lowSpaceThresholdGb: Float = 10f,
    val junkThresholdAlertEnabled: Boolean = true,
    val junkThresholdGb: Float = 2f,
    val autoUpdateRulesEnabled: Boolean = true,
    val autoAiAnalyzeEnabled: Boolean = false,
    val autoSafeCacheMaintenance: Boolean = false,
    val vrGamingDndEnabled: Boolean = true,
    val useRecycleBin: Boolean = false,
    val trashRetentionIndex: Int = 1, // 0=7天, 1=14天, 2=30天
    /** v2 默认 0：除 10 分钟写入保护外不额外按年龄拖延；24/72/168 可选“更保守”。 */
    val cacheRetentionHours: Int = 0,
    val logRetentionIndex: Int = 1 // 0=3天, 1=7天, 2=14天
)
