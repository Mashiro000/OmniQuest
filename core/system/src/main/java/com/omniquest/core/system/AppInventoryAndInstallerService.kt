package com.omniquest.core.system

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.core.content.FileProvider
import com.omniquest.core.adb.QuestCommandGateway
import com.omniquest.core.database.AppCustomMetaEntity
import com.omniquest.core.database.InstallHistoryEntity
import com.omniquest.core.database.OmniDatabase
import com.omniquest.core.model.AppDisplayType
import com.omniquest.core.model.AppOriginCategory
import com.omniquest.core.model.AppUsageEntry
import com.omniquest.core.model.InstallPackageFormat
import com.omniquest.core.model.InstallTaskItem
import com.omniquest.core.model.InstallTaskStatus
import com.omniquest.core.model.InstalledAppInfo
import com.omniquest.core.model.UsageSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.UUID

class AppInventoryAndInstallerService(
    private val context: Context,
    private val gateway: QuestCommandGateway,
    private val db: OmniDatabase,
    private val archiveExtractor: ArchiveService
) {
    private val pm: PackageManager = context.packageManager

    private val _installQueue = MutableStateFlow<List<InstallTaskItem>>(emptyList())
    val installQueue: StateFlow<List<InstallTaskItem>> = _installQueue.asStateFlow()

    suspend fun loadInstalledApps(customMetaMap: Map<String, AppCustomMetaEntity>): List<InstalledAppInfo> =
        withContext(Dispatchers.IO) {
            val usageMap = queryUsageMap(30L * 24 * 60 * 60 * 1000L)
            val packages = pm.getInstalledPackages(PackageManager.GET_META_DATA or PackageManager.GET_PERMISSIONS)
            packages.mapNotNull { pkgInfo ->
                val appInfo = pkgInfo.applicationInfo ?: return@mapNotNull null
                val pkg = pkgInfo.packageName
                val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val label = runCatching { pm.getApplicationLabel(appInfo).toString() }.getOrDefault(pkg)
                val origin = classifyOrigin(pkg, isSystem)
                val displayType = classifyDisplayType(appInfo)
                val meta = customMetaMap[pkg]
                val usage = usageMap[pkg]
                val apkFile = appInfo.sourceDir?.let { File(it) }
                val reqPerms = pkgInfo.requestedPermissions?.toList().orEmpty()
                val grantedPerms = pkgInfo.requestedPermissions?.mapIndexedNotNull { idx, perm ->
                    val flags = pkgInfo.requestedPermissionsFlags?.getOrNull(idx) ?: 0
                    if ((flags and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0) perm else null
                }.orEmpty()

                val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkgInfo.longVersionCode else {
                    @Suppress("DEPRECATION")
                    pkgInfo.versionCode.toLong()
                }

                InstalledAppInfo(
                    packageName = pkg,
                    label = label,
                    customLabel = meta?.customLabel,
                    versionName = pkgInfo.versionName.orEmpty(),
                    versionCode = vCode,
                    originCategory = origin,
                    displayType = displayType,
                    isEnabled = appInfo.enabled,
                    isSystemApp = isSystem,
                    isFavorite = meta?.isFavorite ?: false,
                    isHidden = meta?.isHidden ?: false,
                    inDock = meta?.inDock ?: false,
                    groupName = meta?.groupName.orEmpty(),
                    customCoverUri = meta?.customCoverUri,
                    customLaunchArgs = meta?.customLaunchArgs.orEmpty(),
                    boundProfileId = meta?.boundProfileId,
                    installedTimeMs = pkgInfo.firstInstallTime,
                    updatedTimeMs = pkgInfo.lastUpdateTime,
                    apkSizeBytes = apkFile?.takeIf { it.exists() }?.length() ?: 0L,
                    totalUsageMs = usage?.first ?: 0L,
                    lastUsedMs = maxOf(usage?.second ?: 0L, meta?.lastLaunchedMs ?: 0L),
                    launchCount = meta?.launchCount ?: 0,
                    sourceApkPath = appInfo.sourceDir.orEmpty(),
                    grantedPermissions = grantedPerms,
                    requestedPermissions = reqPerms
                )
            }.sortedBy { it.effectiveLabel.lowercase() }
        }

    fun launchApp(packageName: String): Result<Unit> = runCatching {
        val intent = pm.getLaunchIntentForPackage(packageName)
            ?: throw IllegalStateException("该应用没有可启动的入口 Activity")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    suspend fun extractApk(app: InstalledAppInfo): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val src = File(app.sourceApkPath)
            require(src.exists()) { "找不到源 APK 文件" }
            val outDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "OmniQuest/ExtractedApks")
            outDir.mkdirs()
            val safeName = "${app.effectiveLabel.replace(Regex("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]"), "_")}_${app.versionName}.apk"
            val dst = File(outDir, safeName)
            src.copyTo(dst, overwrite = true)
            dst
        }
    }

    fun requestUninstallViaSystem(packageName: String) {
        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun openAppDetailsSettings(packageName: String) {
        val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    suspend fun enqueueInstall(
        filePath: String,
        silentViaAdb: Boolean = gateway.isConnected,
        allowDowngrade: Boolean = false,
        deleteAfterInstall: Boolean = false
    ): InstallTaskItem = withContext(Dispatchers.IO) {
        val file = File(filePath)
        val format = detectFormat(file.name)
        val id = UUID.randomUUID().toString()
        var task = InstallTaskItem(
            id = id,
            fileName = file.name,
            sourcePath = filePath,
            format = format,
            deleteAfterInstall = deleteAfterInstall,
            silentViaAdb = silentViaAdb,
            status = InstallTaskStatus.INSPECTING,
            progress = 0.08f,
            message = "正在校验文件完整性与包信息…"
        )
        updateTask(task)

        var tempExtractDir: File? = null
        var keepExtractedApk = false
        val usingAdb = silentViaAdb && gateway.isConnected
        try {
            require(file.exists() && file.length() > 0) { "安装包不存在或为空文件" }
            val sha = computeSha256(file)
            task = task.copy(sha256 = sha, progress = 0.2f)
            updateTask(task)

            val apkFiles = mutableListOf<File>()
            val obbDirs = mutableListOf<File>()

            when (format) {
                InstallPackageFormat.APK -> apkFiles += file
                InstallPackageFormat.APKS,
                InstallPackageFormat.XAPK,
                InstallPackageFormat.ZIP,
                InstallPackageFormat.RAR,
                InstallPackageFormat.SEVEN_Z -> {
                    task = task.copy(status = InstallTaskStatus.EXTRACTING, progress = 0.35f, message = "正在解压 ${format.name} 安装包…")
                    updateTask(task)
                    val stagingRoot = if (usingAdb) {
                        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "OmniQuest/.install")
                    } else context.cacheDir
                    tempExtractDir = File(stagingRoot, "install_$id")
                    check(tempExtractDir.mkdirs()) { "无法创建安装暂存目录" }
                    archiveExtractor.extractArchive(file, tempExtractDir)
                    tempExtractDir.walkTopDown().forEach { entry ->
                        if (entry.isFile && entry.extension.equals("apk", true)) apkFiles += entry
                        if (entry.isFile && entry.extension.equals("obb", true)) obbDirs += entry
                    }
                    require(apkFiles.isNotEmpty()) { "压缩包内未找到任何 .apk 文件" }
                }
                else -> throw IllegalArgumentException("不支持的安装包格式: ${file.extension}")
            }

            // Inspect primary APK for version / signature conflicts
            val primaryApk = apkFiles.singleOrNull()
                ?: apkFiles.firstOrNull { it.name.equals("base.apk", ignoreCase = true) }
                ?: apkFiles.firstOrNull { pm.getPackageArchiveInfo(it.absolutePath, 0) != null }
                ?: error("未找到可识别的基础 APK")
            val archiveInfo = checkNotNull(pm.getPackageArchiveInfo(primaryApk.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)) { "APK 无法解析" }
            val pkgName = archiveInfo.packageName
            val verName = archiveInfo.versionName
            val verCode = archiveInfo.let {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) it.longVersionCode else {
                    @Suppress("DEPRECATION")
                    it.versionCode.toLong()
                }
            }

            var isDowngrade = false
            var sigConflict = false
            run {
                val existing = runCatching {
                    pm.getPackageInfo(pkgName, PackageManager.GET_SIGNING_CERTIFICATES)
                }.getOrNull()
                if (existing != null) {
                    val existingCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) existing.longVersionCode else {
                        @Suppress("DEPRECATION")
                        existing.versionCode.toLong()
                    }
                    if (verCode < existingCode) isDowngrade = true
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val oldSig = existing.signingInfo?.apkContentsSigners?.firstOrNull()?.toCharsString()
                        val newSig = archiveInfo.signingInfo?.apkContentsSigners?.firstOrNull()?.toCharsString()
                        if (oldSig != null && newSig != null && oldSig != newSig) sigConflict = true
                    }
                }
            }

            task = task.copy(
                packageName = pkgName,
                versionName = verName,
                versionCode = verCode,
                isDowngrade = isDowngrade,
                hasSignatureConflict = sigConflict,
                status = InstallTaskStatus.INSTALLING,
                progress = 0.65f,
                message = if (sigConflict) "检测到签名冲突，尝试安装…" else "正在安装 ${pkgName ?: file.name}…"
            )
            updateTask(task)

            require(!isDowngrade || allowDowngrade) { "检测到版本降级，请明确启用降级选项" }
            require(usingAdb || (apkFiles.size == 1 && obbDirs.isEmpty())) {
                "此安装包包含分包或 OBB，需要连接已授权的 ADB"
            }

            // Copy OBB resources if present
            if (obbDirs.isNotEmpty()) {
                task = task.copy(status = InstallTaskStatus.COPYING_OBB, progress = 0.72f, message = "正在部署 ${obbDirs.size} 个 OBB 资源文件…")
                updateTask(task)
                val targetObbDir = File(Environment.getExternalStorageDirectory(), "Android/obb/$pkgName")
                if (!targetObbDir.exists()) targetObbDir.mkdirs()
                for (obb in obbDirs) {
                    val dst = File(targetObbDir, obb.name)
                    val copiedDirect = runCatching { obb.copyTo(dst, overwrite = false); true }.getOrDefault(false)
                    if (!copiedDirect) {
                        gateway.copyInstallObb(obb.absolutePath, dst.absolutePath).getOrThrow()
                    }
                }
            }

            // Perform Install
            if (usingAdb) {
                val res = if (apkFiles.size == 1) {
                    gateway.installApkSilent(primaryApk.absolutePath, allowDowngrade = allowDowngrade)
                } else {
                    gateway.installSplitApks(apkFiles.map(File::getAbsolutePath), allowDowngrade)
                }
                val output = res.getOrElse { throw it }
                if (!output.contains("Success", ignoreCase = true)) {
                    throw IllegalStateException(output.trim().ifBlank { "ADB pm install 返回失败" })
                }
            } else {
                // Trigger standard Android PackageInstaller UI
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", primaryApk)
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(intent)
                keepExtractedApk = true
                task = task.copy(
                    status = InstallTaskStatus.AWAITING_SYSTEM_INSTALL,
                    progress = 0.9f,
                    message = "等待系统安装确认，完成状态由系统安装器显示"
                )
                updateTask(task)
                persistHistory(task)
                return@withContext task
            }

            if (deleteAfterInstall) {
                runCatching { file.delete() }
            }

            task = task.copy(
                status = InstallTaskStatus.SUCCEEDED,
                progress = 1f,
                message = "ADB 已确认安装完成",
                completedAtMs = System.currentTimeMillis()
            )
            updateTask(task)
            persistHistory(task)
            task
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val rawErr = e.message ?: e.javaClass.simpleName
            val diagnosis = diagnoseInstallError(rawErr)
            task = task.copy(
                status = InstallTaskStatus.FAILED,
                message = "安装失败",
                errorDiagnosis = "$diagnosis\n原始信息: $rawErr",
                completedAtMs = System.currentTimeMillis()
            )
            updateTask(task)
            persistHistory(task)
            task
        } finally {
            if (!keepExtractedApk) tempExtractDir?.deleteRecursively()
        }
    }

    fun diagnoseInstallError(raw: String): String = when {
        raw.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE", true) || raw.contains("signatures do not match", true) ->
            "签名冲突：设备中已安装的同名应用使用不同签名，请先备份数据并卸载旧版本后再安装。"
        raw.contains("INSTALL_FAILED_VERSION_DOWNGRADE", true) ->
            "版本降级受限：安装包版本号低于已安装版本，请开启“允许降级”或卸载旧版。"
        raw.contains("INSTALL_FAILED_INSUFFICIENT_STORAGE", true) ->
            "存储空间不足：请清理至少安装包 2.5 倍以上的可用空间。"
        raw.contains("INSTALL_FAILED_NO_MATCHING_ABIS", true) ->
            "架构不兼容：该 APK 不包含 Quest 所需的 arm64-v8a / armeabi-v7a 原生库。"
        raw.contains("INSTALL_PARSE_FAILED", true) ->
            "安装包解析失败：文件可能下载不完整或已损坏，建议重新下载并校验 SHA-256。"
        else -> "安装执行异常，请检查文件权限、ADB 状态或系统空间。"
    }

    suspend fun queryUsageSummary(days: Int, periodLabel: String): UsageSummary = withContext(Dispatchers.IO) {
        val windowMs = days.toLong() * 24 * 60 * 60 * 1000L
        val map = queryUsageMap(windowMs)
        val entries = map.entries
            .filter { it.value.first > 10_000L }
            .map { (pkg, pair) ->
                val label = runCatching {
                    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                }.getOrDefault(pkg)
                AppUsageEntry(pkg, label, pair.first, 0, pair.second)
            }
            .sortedByDescending { it.durationMs }
            .take(30)
        UsageSummary(
            periodLabel = periodLabel,
            totalDurationMs = entries.sumOf { it.durationMs },
            appUsageRanking = entries
        )
    }

    suspend fun queryUsageDurationByPackage(days: Int): Map<String, Long> = withContext(Dispatchers.IO) {
        queryUsageMap(days.toLong() * 24 * 60 * 60 * 1000L).mapValues { it.value.first }
    }

    private fun queryUsageMap(windowMs: Long): Map<String, Pair<Long, Long>> {
        return runCatching {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val end = System.currentTimeMillis()
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST, end - windowMs, end).orEmpty()
            val map = mutableMapOf<String, Pair<Long, Long>>()
            for (s in stats) {
                val prev = map[s.packageName]
                val total = (prev?.first ?: 0L) + s.totalTimeInForeground
                val last = maxOf(prev?.second ?: 0L, s.lastTimeUsed)
                map[s.packageName] = total to last
            }
            map
        }.getOrDefault(emptyMap())
    }

    private fun classifyOrigin(pkg: String, isSystem: Boolean): AppOriginCategory = when {
        isSystem -> AppOriginCategory.SYSTEM
        pkg.startsWith("com.oculus.") || pkg.startsWith("com.meta.") || pkg.startsWith("com.facebook.") -> AppOriginCategory.OFFICIAL
        runCatching {
            val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pm.getInstallSourceInfo(pkg).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                pm.getInstallerPackageName(pkg)
            }
            installer == "com.oculus.ocms"
        }.getOrDefault(false) -> AppOriginCategory.OFFICIAL
        runCatching {
            val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pm.getInstallSourceInfo(pkg).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                pm.getInstallerPackageName(pkg)
            }
            installer.isNullOrBlank()
        }.getOrDefault(true) -> AppOriginCategory.UNKNOWN_SOURCE
        else -> AppOriginCategory.THIRD_PARTY
    }

    private fun classifyDisplayType(appInfo: ApplicationInfo): AppDisplayType {
        val meta = appInfo.metaData
        val hasPassthrough = meta?.containsKey("com.oculus.feature.PASSTHROUGH") == true ||
            meta?.containsKey("com.oculus.ossplash.background") == true
        if (hasPassthrough) return AppDisplayType.MR
        val isVr = meta?.containsKey("com.oculus.vr.focusaware") == true ||
            meta?.containsKey("com.samsung.android.vr.application.mode") == true ||
            meta?.getString("com.oculus.supportedDevices")?.contains("quest", true) == true
        return if (isVr) AppDisplayType.VR else AppDisplayType.FLAT_2D
    }

    private fun detectFormat(name: String): InstallPackageFormat = when (name.substringAfterLast('.', "").lowercase()) {
        "apk" -> InstallPackageFormat.APK
        "apks" -> InstallPackageFormat.APKS
        "xapk" -> InstallPackageFormat.XAPK
        "zip" -> InstallPackageFormat.ZIP
        "rar" -> InstallPackageFormat.RAR
        "7z" -> InstallPackageFormat.SEVEN_Z
        else -> InstallPackageFormat.UNKNOWN
    }

    private fun computeSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(64 * 1024)
            var n: Int
            while (fis.read(buf).also { n = it } > 0) md.update(buf, 0, n)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun updateTask(task: InstallTaskItem) {
        val list = _installQueue.value.toMutableList()
        val idx = list.indexOfFirst { it.id == task.id }
        if (idx >= 0) list[idx] = task else list.add(0, task)
        _installQueue.value = list
    }

    private suspend fun persistHistory(task: InstallTaskItem) {
        db.installHistoryDao().upsert(
            InstallHistoryEntity(
                id = task.id,
                fileName = task.fileName,
                sourcePath = task.sourcePath,
                format = task.format.name,
                packageName = task.packageName,
                versionName = task.versionName,
                status = task.status.name,
                message = task.message,
                errorDiagnosis = task.errorDiagnosis,
                createdAtMs = task.createdAtMs,
                completedAtMs = task.completedAtMs
            )
        )
    }
}
