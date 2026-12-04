package com.omniquest.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class AppOriginCategory(val label: String) {
    OFFICIAL("官方应用"),
    THIRD_PARTY("第三方应用"),
    UNKNOWN_SOURCE("未知来源"),
    SYSTEM("系统应用")
}

@Serializable
enum class AppDisplayType(val label: String) {
    VR("VR"),
    MR("MR"),
    FLAT_2D("2D")
}

@Serializable
data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val customLabel: String? = null,
    val versionName: String = "",
    val versionCode: Long = 0L,
    val originCategory: AppOriginCategory = AppOriginCategory.THIRD_PARTY,
    val displayType: AppDisplayType = AppDisplayType.FLAT_2D,
    val isEnabled: Boolean = true,
    val isSystemApp: Boolean = false,
    val isFavorite: Boolean = false,
    val isHidden: Boolean = false,
    val inDock: Boolean = false,
    val groupName: String = "",
    val customCoverUri: String? = null,
    val customLaunchArgs: String = "",
    val boundProfileId: String? = null,
    val installedTimeMs: Long = 0L,
    val updatedTimeMs: Long = 0L,
    val apkSizeBytes: Long = 0L,
    val totalUsageMs: Long = 0L,
    val lastUsedMs: Long = 0L,
    val launchCount: Int = 0,
    val sourceApkPath: String = "",
    val grantedPermissions: List<String> = emptyList(),
    val requestedPermissions: List<String> = emptyList()
) {
    val effectiveLabel: String get() = customLabel?.takeIf { it.isNotBlank() } ?: label
}

@Serializable
enum class InstallPackageFormat {
    APK, APKS, XAPK, ZIP, RAR, SEVEN_Z, UNKNOWN
}

@Serializable
enum class InstallTaskStatus {
    QUEUED, INSPECTING, EXTRACTING, INSTALLING, COPYING_OBB, AWAITING_SYSTEM_INSTALL, SUCCEEDED, FAILED, CANCELLED
}

@Serializable
data class InstallTaskItem(
    val id: String,
    val fileName: String,
    val sourcePath: String,
    val format: InstallPackageFormat,
    val packageName: String? = null,
    val versionName: String? = null,
    val versionCode: Long? = null,
    val sha256: String? = null,
    val hasSignatureConflict: Boolean = false,
    val isDowngrade: Boolean = false,
    val deleteAfterInstall: Boolean = false,
    val silentViaAdb: Boolean = false,
    val status: InstallTaskStatus = InstallTaskStatus.QUEUED,
    val progress: Float = 0f,
    val message: String = "",
    val errorDiagnosis: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val completedAtMs: Long? = null
)

@Serializable
enum class DownloadStatus {
    QUEUED, RUNNING, PAUSED, COMPLETED, FAILED, CANCELLED
}

@Serializable
data class DownloadTaskItem(
    val id: String,
    val title: String,
    val url: String,
    val destinationPath: String,
    val priority: Int = 0,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBytesPerSec: Long = 0L,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val autoExtract: Boolean = false,
    val autoInstall: Boolean = false,
    val expectedSha256: String? = null,
    val retryCount: Int = 0,
    val errorMessage: String? = null,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Serializable
data class AppRepoSource(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val lastSyncedMs: Long = 0L
)

@Serializable
data class BackupRecord(
    val id: String,
    val packageName: String,
    val appLabel: String,
    val versionName: String,
    val backupDirPath: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val totalSizeBytes: Long = 0L,
    val sha256: String = "",
    val backedUpApk: Boolean = false,
    val backedUpObb: Boolean = false,
    val backedUpExternalData: Boolean = false,
    val backedUpProfile: Boolean = false,
    val privateDataSandboxBlocked: Boolean = true,
    val sandboxLimitationNote: String = "Android 沙盒限制访问其他应用的私有存档。备份所含内容以此条记录为准。"
)
