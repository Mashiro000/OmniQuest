package com.omniquest.app.installerx

import android.graphics.Bitmap
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class InstallerXAuthorizer(val label: String, val summary: String) {
    GLOBAL("跟随全局", "使用全局默认授权方式"),
    SHIZUKU("内置 Shizuku", "原生 Binder API 静默安装，速度快、支持全部标志位"),
    ROOT("Root (su)", "通过 Root 权限执行安装与系统级操作"),
    LOCAL_ADB("本地 ADB", "通过 OmniQuest 内置无线 ADB 通道执行 pm 安装"),
    NONE("无特权 (系统 API)", "使用标准 Android PackageInstaller（需未知来源权限）")
}

@Serializable
enum class InstallerXInstallMode(val label: String, val summary: String) {
    GLOBAL("跟随全局", "使用全局默认安装模式"),
    DIALOG("对话框安装", "弹出 Quest 玻璃安装确认窗，支持查看权限、签名与分包"),
    AUTO_DIALOG("自动对话框", "弹出确认窗并在分析通过后自动开始安装"),
    NOTIFICATION("通知栏安装", "通过通知栏交互确认并后台安装"),
    AUTO_NOTIFICATION("静默后台安装", "无弹窗直接后台安装并在通知栏展示进度"),
    IGNORE("忽略请求", "拦截并忽略来自此作用域的安装请求")
}

@Serializable
enum class InstallerXInstallerMode(val label: String) {
    SELF("OmniQuest 自身"),
    INITIATOR("发起方应用"),
    CUSTOM("自定义包名")
}

@Serializable
enum class InstallerXPackageSource(val label: String, val androidValue: Int) {
    UNSPECIFIED("未指定", 0),
    OTHER("其他来源", 1),
    STORE("应用商店", 2),
    LOCAL_FILE("本地文件", 3),
    DOWNLOADED_FILE("下载文件", 4)
}

@Serializable
enum class InstallerXInstallReason(val label: String, val androidValue: Int) {
    UNKNOWN("未知", 0),
    POLICY("设备策略", 1),
    DEVICE_RESTORE("设备恢复", 2),
    DEVICE_SETUP("设备初始化", 3),
    USER("用户主动安装", 4)
}

@Serializable
enum class InstallerXDexoptMode(val label: String, val compilerFilter: String) {
    NONE("不执行", ""),
    VERIFY("Verify（快速校验）", "verify"),
    SPEED_PROFILE("Speed-Profile（推荐）", "speed-profile"),
    SPEED("Speed（全量 AOT）", "speed"),
    EVERYTHING("Everything（极致编译）", "everything")
}

@Serializable
enum class SignaturePolicy(val label: String) {
    WARN("警告并提示一键卸载重装"),
    BLOCK("阻止安装"),
    IGNORE("忽略检查")
}

@Serializable
data class InstallerXConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "默认配置",
    val description: String = "",
    val isDefault: Boolean = false,
    val authorizer: InstallerXAuthorizer = InstallerXAuthorizer.GLOBAL,
    val installMode: InstallerXInstallMode = InstallerXInstallMode.GLOBAL,
    val installerMode: InstallerXInstallerMode = InstallerXInstallerMode.SELF,
    val customInstaller: String = "com.android.shell",
    val enableCustomizeUser: Boolean = false,
    val targetUserId: Int = 0,
    // Install Flags
    val replaceExisting: Boolean = true,
    val allowDowngrade: Boolean = false,
    val allowTestOnly: Boolean = true,
    val bypassLowTargetSdk: Boolean = true,
    val grantAllPermissions: Boolean = false,
    val forAllUsers: Boolean = false,
    val dontKillApp: Boolean = false,
    val requestUpdateOwnership: Boolean = false,
    val forceQueryable: Boolean = false,
    val allowInstallWithoutUserAction: Boolean = true,
    val packageSource: InstallerXPackageSource = InstallerXPackageSource.LOCAL_FILE,
    val installReason: InstallerXInstallReason = InstallerXInstallReason.USER,
    // Post-install
    val enableManualDexopt: Boolean = false,
    val dexoptMode: InstallerXDexoptMode = InstallerXDexoptMode.SPEED_PROFILE,
    val forceDexopt: Boolean = false,
    val autoDelete: Boolean = false,
    val autoDeleteZip: Boolean = false,
    // Splits & Security
    val splitChooseAll: Boolean = false,
    val signatureMismatchPolicy: SignaturePolicy = SignaturePolicy.WARN,
    val unknownSignaturePolicy: SignaturePolicy = SignaturePolicy.WARN,
    // Scope bindings: caller package names that automatically use this profile
    val callerPackages: List<String> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Serializable
enum class InstallerXWindowStyle(val label: String) {
    QUEST_GLASS("Quest 系统风格"),
    VISION_OS("visionOS 风格"),
    ORIGINAL_M3("原版 Material 3"),
    ORIGINAL_MIUIX("原版 Miuix")
}

@Serializable
data class InstallerXPreferences(
    val enabled: Boolean = false,
    val defaultAuthorizer: InstallerXAuthorizer = InstallerXAuthorizer.SHIZUKU,
    val defaultInstallMode: InstallerXInstallMode = InstallerXInstallMode.DIALOG,
    val defaultConfigId: String = "default",
    val verifySignature: Boolean = true,
    val showPermissionsDiff: Boolean = true,
    val showVersionAndSdkDiff: Boolean = true,
    val showOpenButtonAfterInstall: Boolean = true,
    val autoCloseAfterSuccessSeconds: Int = 0,
    val uninstallKeepData: Boolean = false,
    val uninstallAllUsers: Boolean = false,
    val enableNotifications: Boolean = true,
    val packageBlacklist: List<String> = emptyList(),
    val sharedUidBlacklist: List<String> = emptyList(),
    val windowStyle: InstallerXWindowStyle = InstallerXWindowStyle.QUEST_GLASS
)

enum class InstallerXPackageFormat(val label: String) {
    APK("APK"),
    APKS("APKS"),
    APKM("APKM"),
    XAPK("XAPK"),
    ZIP_APKS("ZIP"),
    DM_BUNDLE("APK+DM"),
    BATCH_APK("批量 APK"),
    UNKNOWN("未知格式")
}

enum class SignatureMatchStatus(val label: String) {
    MATCH("签名一致"),
    MISMATCH("签名不匹配"),
    NEW_INSTALL("新安装应用"),
    UNKNOWN_APK_SIG("无法读取签名"),
    UNCHECKED("未校验")
}

enum class SplitKind(val label: String) {
    BASE("主包"),
    ABI("架构"),
    DENSITY("分辨率"),
    LANGUAGE("语言"),
    FEATURE("功能模块"),
    DM("Dex 元数据"),
    OBB("OBB 数据包"),
    OTHER("分包")
}

data class SplitEntry(
    val id: String,
    val entryName: String,
    val displayName: String,
    val kind: SplitKind,
    val sizeBytes: Long,
    val localFilePath: String,
    val abiTag: String? = null,
    val densityTag: String? = null,
    val langTag: String? = null,
    val isOptimal: Boolean = true,
    val selected: Boolean = true,
    val obbTargetRelativePath: String? = null
)

data class InstalledVersionSnapshot(
    val packageName: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val signatureSha256: String?,
    val grantedPermissions: Set<String>,
    val requestedPermissions: Set<String> = grantedPermissions
)

data class AnalyzedPackage(
    val packageName: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val sharedUserId: String?,
    val format: InstallerXPackageFormat,
    val totalSizeBytes: Long,
    val sourcePaths: List<String>,
    val iconBitmap: Bitmap?,
    val declaredAbis: List<String>,
    val requestedPermissions: List<String>,
    val newPermissions: List<String>,
    val splits: List<SplitEntry>,
    val apkSignatureSha256: String?,
    val installedSnapshot: InstalledVersionSnapshot?,
    val signatureStatus: SignatureMatchStatus,
    val isBlacklisted: Boolean,
    val blacklistReason: String?,
    val selectedForBatch: Boolean = true
) {
    val isUpgrade: Boolean
        get() = installedSnapshot != null && versionCode > installedSnapshot.versionCode

    val isDowngrade: Boolean
        get() = installedSnapshot != null && versionCode < installedSnapshot.versionCode

    val isSameVersion: Boolean
        get() = installedSnapshot != null && versionCode == installedSnapshot.versionCode

    val versionDiffLabel: String
        get() = when {
            installedSnapshot == null -> "全新安装 · v$versionName ($versionCode)"
            isUpgrade -> "升级 · v${installedSnapshot.versionName} (${installedSnapshot.versionCode}) → v$versionName ($versionCode)"
            isDowngrade -> "降级 · v${installedSnapshot.versionName} (${installedSnapshot.versionCode}) → v$versionName ($versionCode)"
            else -> "同版本覆盖 · v$versionName ($versionCode)"
        }
}

data class AnalysisResult(
    val sessionId: String,
    val format: InstallerXPackageFormat,
    val packages: List<AnalyzedPackage>,
    val sourceDisplayName: String,
    val tempWorkDir: String?,
    val callerPackageName: String?,
    val warnings: List<String> = emptyList()
)

enum class InstallPhase(val label: String) {
    PREPARING("准备安装会话"),
    WRITING("写入安装包数据"),
    DEPLOYING_OBB("部署 OBB 数据文件"),
    COMMITTING("提交系统安装"),
    DEXOPT("执行 DexOpt 编译优化"),
    CLEANING("清理临时文件与源包"),
    DONE("安装完成")
}

data class InstallProgressState(
    val phase: InstallPhase = InstallPhase.PREPARING,
    val fraction: Float = 0f,
    val currentFile: String = "",
    val writtenBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val detail: String = ""
)

enum class SmartRetryAction(val label: String) {
    ENABLE_DOWNGRADE("启用允许降级 (-d) 并重试"),
    ENABLE_BYPASS_LOW_SDK("绕过低 Target SDK 限制并重试"),
    ENABLE_TEST_ONLY("允许测试包 (-t) 并重试"),
    UNINSTALL_AND_REINSTALL("卸载旧版本并重新安装（解决签名冲突）"),
    SWITCH_TO_NONE("切换无特权系统安装器重试"),
    RETRY_NORMAL("重新尝试安装")
}

data class InstallFailureDiagnosis(
    val title: String,
    val summary: String,
    val rawError: String,
    val suggestedAction: SmartRetryAction? = null
)

@Serializable
enum class HistoryOperationType(val label: String) {
    INSTALL("安装"),
    UPGRADE("升级"),
    DOWNGRADE("降级"),
    REINSTALL("覆盖安装"),
    UNINSTALL("卸载")
}

@Serializable
data class InstallerXHistoryItem(
    val id: String = UUID.randomUUID().toString(),
    val timestampMs: Long = System.currentTimeMillis(),
    val operation: HistoryOperationType,
    val packageName: String,
    val appLabel: String,
    val fromVersion: String? = null,
    val toVersion: String? = null,
    val authorizer: InstallerXAuthorizer,
    val formatLabel: String = "APK",
    val success: Boolean,
    val errorSummary: String? = null,
    val rawError: String? = null
)

data class UninstallTargetInfo(
    val packageName: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val isSystemApp: Boolean,
    val apkSizeBytes: Long,
    val iconBitmap: Bitmap?
)

data class DefaultInstallerStatus(
    val isOmniQuestDefault: Boolean,
    val currentHandlerPackage: String?,
    val currentHandlerLabel: String?,
    val canLockWithCurrentPrivilege: Boolean
)
