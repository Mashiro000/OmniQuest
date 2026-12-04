package com.omniquest.app.installerx

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.IIntentReceiver
import android.content.IIntentSender
import android.content.Intent
import android.content.IntentFilter
import android.content.IntentSender
import android.content.pm.IPackageInstaller
import android.content.pm.IPackageInstallerSession
import android.content.pm.IPackageManager
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.VersionedPackage
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.IBinder
import android.os.IInterface
import android.os.Process
import android.os.ServiceManager
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.omniquest.app.shizuku.ShizukuController
import com.omniquest.core.adb.QuestCommandGateway
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import java.io.File
import java.io.FileInputStream
import java.util.UUID

internal class InstallerXExecutor(
    private val context: Context,
    private val shizuku: ShizukuController,
    private val gateway: QuestCommandGateway,
    private val store: InstallerXStore
) {
    // Hidden Android PackageManager.INSTALL_* flags
    companion object {
        const val INSTALL_REPLACE_EXISTING = 0x00000002
        const val INSTALL_ALLOW_TEST = 0x00000004
        const val INSTALL_ALL_USERS = 0x00000040
        const val INSTALL_ALLOW_DOWNGRADE = 0x00000080
        const val INSTALL_GRANT_ALL_REQUESTED_PERMISSIONS = 0x00000100
        const val INSTALL_DONT_KILL_APP = 0x00001000
        const val INSTALL_REQUEST_DOWNGRADE = 0x00100000
        const val INSTALL_BYPASS_LOW_TARGET_SDK_BLOCK = 0x01000000
        const val INSTALL_REQUEST_UPDATE_OWNERSHIP = 0x02000000
        const val INSTALL_FORCE_QUERYABLE = 0x04000000

        const val DELETE_KEEP_DATA = 0x00000001
        const val DELETE_ALL_USERS = 0x00000002

        private const val RESULT_TIMEOUT_MS = 5 * 60 * 1000L
    }

    suspend fun installPackage(
        pkg: AnalyzedPackage,
        config: InstallerXConfig,
        callerPackageName: String?,
        onProgress: suspend (InstallProgressState) -> Unit,
        onPendingUserAction: ((Intent) -> Unit)? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val authorizer = store.resolveEffectiveAuthorizer(config)
        val selected = pkg.splits.filter { it.selected && it.kind != SplitKind.OBB }
        val apkNames = selected.filter { it.kind != SplitKind.DM }.map { it.displayName.substringBeforeLast('.') }.toSet()
        val selectedApks = selected.filter { it.kind != SplitKind.DM || it.displayName.substringBeforeLast('.') in apkNames }
        val selectedObbs = pkg.splits.filter { it.selected && it.kind == SplitKind.OBB }

        val opType = when {
            pkg.installedSnapshot == null -> HistoryOperationType.INSTALL
            pkg.isUpgrade -> HistoryOperationType.UPGRADE
            pkg.isDowngrade -> HistoryOperationType.DOWNGRADE
            else -> HistoryOperationType.REINSTALL
        }

        val outcome = runCatching {
            require(selectedApks.any { it.kind == SplitKind.BASE }) { "未选择主 APK" }
            require(pkg.packageName.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*"))) { "无效的应用包名" }

            // 1. Deploy OBB files if present (XAPK)
            if (selectedObbs.isNotEmpty()) {
                onProgress(
                    InstallProgressState(
                        phase = InstallPhase.DEPLOYING_OBB,
                        fraction = 0.05f,
                        detail = "正在部署 ${selectedObbs.size} 个 OBB 数据包…"
                    )
                )
                deployObbFiles(selectedObbs, authorizer)
            }

            // 2. Execute install via chosen authorizer
            when (authorizer) {
                InstallerXAuthorizer.SHIZUKU -> installViaShizukuBinder(
                    pkg = pkg,
                    splits = selectedApks,
                    config = config,
                    callerPackageName = callerPackageName,
                    onProgress = onProgress,
                    onPendingUserAction = onPendingUserAction
                )
                InstallerXAuthorizer.ROOT -> {
                    if (Shizuku.pingBinder() && runCatching { Shizuku.getUid() }.getOrDefault(-1) == 0) {
                        installViaShizukuBinder(pkg, selectedApks, config, callerPackageName, onProgress, onPendingUserAction)
                    } else {
                        installViaShell(selectedApks, config, callerPackageName, useRoot = true, onProgress = onProgress)
                    }
                }
                InstallerXAuthorizer.LOCAL_ADB -> installViaShell(
                    splits = selectedApks,
                    config = config,
                    callerPackageName = callerPackageName,
                    useRoot = false,
                    onProgress = onProgress
                )
                InstallerXAuthorizer.NONE, InstallerXAuthorizer.GLOBAL -> installViaStandardPackageInstaller(
                    pkg = pkg,
                    splits = selectedApks,
                    config = config,
                    onProgress = onProgress,
                    onPendingUserAction = onPendingUserAction
                )
            }

            // 3. Post-install DexOpt
            if (config.enableManualDexopt && config.dexoptMode != InstallerXDexoptMode.NONE) {
                onProgress(
                    InstallProgressState(
                        phase = InstallPhase.DEXOPT,
                        fraction = 0.92f,
                        detail = "正在执行 DexOpt (${config.dexoptMode.compilerFilter})…"
                    )
                )
                runDexopt(pkg.packageName, config, authorizer)
            }

            // 4. Auto-delete source file(s)
            val shouldDelete = when (pkg.format) {
                InstallerXPackageFormat.ZIP_APKS,
                InstallerXPackageFormat.APKS,
                InstallerXPackageFormat.APKM,
                InstallerXPackageFormat.XAPK -> config.autoDelete || config.autoDeleteZip
                else -> config.autoDelete
            }
            if (shouldDelete && pkg.sourcePaths.isNotEmpty()) {
                onProgress(
                    InstallProgressState(
                        phase = InstallPhase.CLEANING,
                        fraction = 0.97f,
                        detail = "正在清理源安装包文件…"
                    )
                )
                pkg.sourcePaths.forEach { path ->
                    runCatching { File(path).delete() }
                }
            }

            onProgress(InstallProgressState(phase = InstallPhase.DONE, fraction = 1f, detail = "安装成功"))
        }

        val diag = outcome.exceptionOrNull()?.let { diagnoseFailure(it) }
        store.addHistory(
            InstallerXHistoryItem(
                operation = opType,
                packageName = pkg.packageName,
                appLabel = pkg.label,
                fromVersion = pkg.installedSnapshot?.let { "${it.versionName} (${it.versionCode})" },
                toVersion = "${pkg.versionName} (${pkg.versionCode})",
                authorizer = authorizer,
                formatLabel = pkg.format.label,
                success = outcome.isSuccess,
                errorSummary = diag?.summary,
                rawError = diag?.rawError
            )
        )

        outcome
    }

    // -------------------------------------------------------------------------
    // 1. Native Shizuku Binder PackageInstaller (InstallerX IBinder path)
    // -------------------------------------------------------------------------

    private suspend fun installViaShizukuBinder(
        pkg: AnalyzedPackage,
        splits: List<SplitEntry>,
        config: InstallerXConfig,
        callerPackageName: String?,
        onProgress: suspend (InstallProgressState) -> Unit,
        onPendingUserAction: ((Intent) -> Unit)?
    ) {
        check(Shizuku.pingBinder()) { "内置 Shizuku 服务未连接，请先在「Shizuku」页面启动服务，或在配置中切换授权方式" }

        val pmBinder = ShizukuBinderWrapper(ServiceManager.getService("package"))
        val iPackageManager = IPackageManager.Stub.asInterface(pmBinder)
        val iPackageInstaller = IPackageInstaller.Stub.asInterface(
            ShizukuBinderWrapper(iPackageManager.packageInstaller.asBinder())
        )

        val userId = if (config.enableCustomizeUser) config.targetUserId else Process.myUid() / 100000
        val installerPkg = resolveInstallerPackageName(config, callerPackageName)

        val packageInstaller = constructPrivilegedPackageInstaller(iPackageInstaller, installerPkg, userId)
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(pkg.packageName)
            setInstallReason(config.installReason.androidValue)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                setPackageSource(config.packageSource.androidValue)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && config.allowInstallWithoutUserAction) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            applyHiddenInstallFlags(this, config)
        }

        onProgress(InstallProgressState(phase = InstallPhase.PREPARING, fraction = 0.08f, detail = "正在创建系统安装会话…"))
        val sessionId = packageInstaller.createSession(params)
        var session: PackageInstaller.Session? = null

        try {
            session = packageInstaller.openSession(sessionId)
            wrapSessionBinder(session)

            val totalBytes = splits.sumOf { it.sizeBytes }.coerceAtLeast(1L)
            var writtenTotal = 0L
            val buf = ByteArray(128 * 1024)

            splits.forEachIndexed { idx, split ->
                val file = File(split.localFilePath)
                require(file.exists()) { "分包文件不存在：${split.displayName}" }
                val writeName = sessionEntryName(split, splits, idx)
                session.openWrite(writeName, 0, file.length()).use { out ->
                    FileInputStream(file).use { input ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            writtenTotal += read
                            val frac = (0.10f + 0.72f * (writtenTotal.toFloat() / totalBytes.toFloat())).coerceIn(0.10f, 0.82f)
                            onProgress(
                                InstallProgressState(
                                    phase = InstallPhase.WRITING,
                                    fraction = frac,
                                    currentFile = split.displayName,
                                    writtenBytes = writtenTotal,
                                    totalBytes = totalBytes,
                                    detail = "写入分包 (${idx + 1}/${splits.size})：${split.displayName}"
                                )
                            )
                        }
                    }
                    session.fsync(out)
                }
            }

            onProgress(
                InstallProgressState(
                    phase = InstallPhase.COMMITTING,
                    fraction = 0.86f,
                    writtenBytes = totalBytes,
                    totalBytes = totalBytes,
                    detail = "正在校验并提交安装…"
                )
            )
            val receiver = LocalIntentReceiver()
            session.commit(receiver.getIntentSender())
            withTimeout(RESULT_TIMEOUT_MS) {
                var resultIntent = receiver.awaitResult()
                while (resultIntent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE) ==
                    PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    val confirm = androidx.core.content.IntentCompat.getParcelableExtra(resultIntent, Intent.EXTRA_INTENT, Intent::class.java)
                        ?: error("系统安装确认窗口不可用")
                    onPendingUserAction?.invoke(confirm) ?: error("需要系统确认安装")
                    resultIntent = receiver.awaitResult()
                }
                verifyPackageInstallerIntent(resultIntent)
            }
        } catch (t: Throwable) {
            runCatching { session?.abandon() }
            throw t
        } finally {
            runCatching { session?.close() }
        }
    }

    private fun constructPrivilegedPackageInstaller(
        iPackageInstaller: IPackageInstaller,
        installerPackageName: String,
        userId: Int
    ): PackageInstaller {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val ctor = PackageInstaller::class.java.getDeclaredConstructor(
                IPackageInstaller::class.java,
                String::class.java,
                String::class.java,
                Int::class.javaPrimitiveType
            )
            ctor.isAccessible = true
            ctor.newInstance(iPackageInstaller, installerPackageName, null, userId)
        } else {
            val ctor = PackageInstaller::class.java.getDeclaredConstructor(
                IPackageInstaller::class.java,
                String::class.java,
                Int::class.javaPrimitiveType
            )
            ctor.isAccessible = true
            ctor.newInstance(iPackageInstaller, installerPackageName, userId)
        }
    }

    private fun wrapSessionBinder(session: PackageInstaller.Session) {
        val field = PackageInstaller.Session::class.java.getDeclaredField("mSession")
        field.isAccessible = true
        val raw = field.get(session) as? IInterface ?: return
        val wrapped = IPackageInstallerSession.Stub.asInterface(ShizukuBinderWrapper(raw.asBinder()))
        field.set(session, wrapped)
    }

    private fun applyHiddenInstallFlags(params: PackageInstaller.SessionParams, config: InstallerXConfig) {
        runCatching {
            val field = PackageInstaller.SessionParams::class.java.getDeclaredField("installFlags")
            field.isAccessible = true
            var flags = field.getInt(params)
            if (config.replaceExisting) flags = flags or INSTALL_REPLACE_EXISTING
            if (config.allowTestOnly) flags = flags or INSTALL_ALLOW_TEST
            if (config.forAllUsers) flags = flags or INSTALL_ALL_USERS
            if (config.allowDowngrade) flags = flags or INSTALL_ALLOW_DOWNGRADE or INSTALL_REQUEST_DOWNGRADE
            if (config.grantAllPermissions) flags = flags or INSTALL_GRANT_ALL_REQUESTED_PERMISSIONS
            if (config.dontKillApp) flags = flags or INSTALL_DONT_KILL_APP
            if (config.bypassLowTargetSdk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                flags = flags or INSTALL_BYPASS_LOW_TARGET_SDK_BLOCK
            }
            if (config.requestUpdateOwnership && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                flags = flags or INSTALL_REQUEST_UPDATE_OWNERSHIP
            }
            if (config.forceQueryable) flags = flags or INSTALL_FORCE_QUERYABLE
            field.setInt(params, flags)
        }
    }

    private fun sessionEntryName(split: SplitEntry, splits: List<SplitEntry>, index: Int): String {
        val safeName = split.displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        if (split.kind == SplitKind.DM) {
            val apk = split.entryName.removeSuffix(".dm") + ".apk"
            val apkIndex = splits.indexOfFirst { it.entryName == apk || it.displayName == apk.substringAfterLast('/') }
            if (apkIndex >= 0) return "${apkIndex}_$safeName"
        }
        return "${index}_$safeName"
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun resolveInstallerPackageName(config: InstallerXConfig, callerPackageName: String?): String =
        when (config.installerMode) {
            InstallerXInstallerMode.SELF -> context.packageName
            InstallerXInstallerMode.INITIATOR -> callerPackageName?.takeIf { it.isNotBlank() } ?: context.packageName
            InstallerXInstallerMode.CUSTOM -> config.customInstaller.takeIf { it.isNotBlank() } ?: "com.android.shell"
        }

    // -------------------------------------------------------------------------
    // 2. Standard Android PackageInstaller (None / No privilege)
    // -------------------------------------------------------------------------

    @SuppressLint("RequestInstallPackagesPolicy")
    private suspend fun installViaStandardPackageInstaller(
        pkg: AnalyzedPackage,
        splits: List<SplitEntry>,
        config: InstallerXConfig,
        onProgress: suspend (InstallProgressState) -> Unit,
        onPendingUserAction: ((Intent) -> Unit)?
    ) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            error("MISSING_INSTALL_PERMISSION: 请先授予 OmniQuest「安装未知应用」权限")
        }
        val pi = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(pkg.packageName)
            setInstallReason(config.installReason.androidValue)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setPackageSource(config.packageSource.androidValue)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && config.allowInstallWithoutUserAction) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = pi.createSession(params)
        val action = "${context.packageName}.INSTALLERX_COMMIT_${UUID.randomUUID()}"
        val deferred = CompletableDeferred<Intent>()

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent == null) return
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    @Suppress("DEPRECATION")
                    val confirmIntent = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    if (confirmIntent != null) {
                        if (onPendingUserAction != null) {
                            onPendingUserAction(confirmIntent)
                        } else {
                            confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(confirmIntent)
                        }
                    }
                    return
                }
                deferred.complete(intent)
            }
        }

        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        var session: PackageInstaller.Session? = null
        try {
            session = pi.openSession(sessionId)
            val totalBytes = splits.sumOf { it.sizeBytes }.coerceAtLeast(1L)
            var writtenTotal = 0L
            val buf = ByteArray(128 * 1024)
            splits.forEachIndexed { idx, split ->
                val file = File(split.localFilePath)
                val writeName = sessionEntryName(split, splits, idx)
                session.openWrite(writeName, 0, file.length()).use { out ->
                    FileInputStream(file).use { input ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            writtenTotal += read
                            val frac = (0.10f + 0.72f * (writtenTotal.toFloat() / totalBytes.toFloat())).coerceIn(0.10f, 0.82f)
                            onProgress(
                                InstallProgressState(
                                    phase = InstallPhase.WRITING,
                                    fraction = frac,
                                    currentFile = split.displayName,
                                    writtenBytes = writtenTotal,
                                    totalBytes = totalBytes,
                                    detail = "写入分包 (${idx + 1}/${splits.size})：${split.displayName}"
                                )
                            )
                        }
                    }
                    session.fsync(out)
                }
            }

            onProgress(InstallProgressState(phase = InstallPhase.COMMITTING, fraction = 0.86f, detail = "等待系统确认安装…"))
            val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val piIntent = PendingIntent.getBroadcast(context, sessionId, Intent(action).setPackage(context.packageName), pendingFlags)
            session.commit(piIntent.intentSender)

            val resultIntent = withTimeout(RESULT_TIMEOUT_MS) { deferred.await() }
            verifyPackageInstallerIntent(resultIntent)
        } catch (t: Throwable) {
            runCatching { session?.abandon() }
            throw t
        } finally {
            runCatching { session?.close() }
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    // -------------------------------------------------------------------------
    // 3. Root / Local ADB Shell pm install-create/write/commit
    // -------------------------------------------------------------------------

    private suspend fun installViaShell(
        splits: List<SplitEntry>,
        config: InstallerXConfig,
        callerPackageName: String?,
        useRoot: Boolean,
        onProgress: suspend (InstallProgressState) -> Unit
    ) {
        val totalSize = splits.sumOf { File(it.localFilePath).length() }
        val flags = buildList {
            if (config.replaceExisting) add("-r")
            if (config.allowDowngrade) add("-d")
            if (config.allowTestOnly) add("-t")
            if (config.grantAllPermissions) add("-g")
            if (config.bypassLowTargetSdk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                add("--bypass-low-target-sdk-block")
            }
            when {
                config.forAllUsers -> addAll(listOf("--user", "all"))
                config.enableCustomizeUser -> addAll(listOf("--user", config.targetUserId.toString()))
            }
            if (config.dontKillApp) add("--dont-kill")
            if (config.forceQueryable) add("--force-queryable")
            if (config.requestUpdateOwnership && Build.VERSION.SDK_INT >= 34) add("--update-ownership")
            add("-i")
            add(shellQuote(resolveInstallerPackageName(config, callerPackageName)))
            add("--install-reason")
            add(config.installReason.androidValue.toString())
            add("-S")
            add(totalSize.toString())
        }.joinToString(" ")

        onProgress(InstallProgressState(phase = InstallPhase.PREPARING, fraction = 0.1f, detail = "创建 pm 安装会话…"))
        val createOut = runPrivilegedShell("pm install-create $flags", useRoot).getOrThrow()
        val sessionId = Regex("\\[(\\d+)]").find(createOut)?.groupValues?.get(1)
            ?: error("无法解析 pm install-create 会话 ID：$createOut")

        var stageDir: File? = null
        try {
            if (!useRoot) {
                val external = checkNotNull(context.externalCacheDir) { "无法访问外部缓存" }
                stageDir = File(external, "installerx-${UUID.randomUUID()}").apply {
                    check(mkdirs()) { "无法创建本机 ADB 安装缓存" }
                }
            }
            var written = 0L
            splits.forEachIndexed { idx, split ->
                val original = File(split.localFilePath)
                val safeName = sessionEntryName(split, splits, idx)
                val file = if (stageDir == null) original else original.copyTo(File(stageDir, safeName))
                onProgress(InstallProgressState(
                    phase = InstallPhase.WRITING,
                    fraction = 0.15f + 0.65f * written.toFloat() / totalSize.coerceAtLeast(1),
                    currentFile = split.displayName,
                    writtenBytes = written,
                    totalBytes = totalSize
                ))
                val output = runPrivilegedShell(
                    "pm install-write -S ${file.length()} $sessionId $safeName ${shellQuote(file.absolutePath)}", useRoot
                ).getOrThrow()
                check(output.contains("Success", ignoreCase = true)) { output.ifBlank { "写入分包失败" } }
                written += file.length()
            }

            onProgress(InstallProgressState(phase = InstallPhase.COMMITTING, fraction = 0.86f, detail = "提交 pm 安装会话…"))
            val commitOut = runPrivilegedShell("pm install-commit $sessionId", useRoot).getOrThrow()
            if (!commitOut.contains("Success", ignoreCase = true)) {
                error(commitOut.ifBlank { "pm install-commit 未返回 Success" })
            }
        } catch (t: Throwable) {
            runCatching { runPrivilegedShell("pm install-abandon $sessionId", useRoot) }
            throw t
        } finally {
            stageDir?.deleteRecursively()
        }
    }

    // -------------------------------------------------------------------------
    // 4. Session Confirmation (CONFIRM_INSTALL / CONFIRM_PERMISSIONS)
    // -------------------------------------------------------------------------

    suspend fun approvePlatformSession(sessionId: Int, granted: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            check(Shizuku.pingBinder()) { "需要内置 Shizuku 连接才能直接批准系统安装会话" }
            val pmBinder = ShizukuBinderWrapper(ServiceManager.getService("package"))
            val iPm = IPackageManager.Stub.asInterface(pmBinder)
            val iPi = IPackageInstaller.Stub.asInterface(ShizukuBinderWrapper(iPm.packageInstaller.asBinder()))
            try {
                iPi.setPermissionsResult(sessionId, granted)
            } catch (e: Throwable) {
                if (!granted) runCatching { iPi.abandonSession(sessionId) }
                throw e
            }
        }
    }

    // -------------------------------------------------------------------------
    // 5. Uninstaller (Shizuku Native Binder / Root / ADB / Standard)
    // -------------------------------------------------------------------------

    fun loadUninstallTarget(packageName: String): UninstallTargetInfo? {
        val pm = context.packageManager
        val info = runCatching { pm.getPackageInfo(packageName, 0) }.getOrNull() ?: return null
        val appInfo = info.applicationInfo ?: return null
        val label = runCatching { pm.getApplicationLabel(appInfo).toString() }.getOrDefault(packageName)
        val icon = runCatching { pm.getApplicationIcon(appInfo).toBitmap(128, 128) }.getOrNull()
        val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()
        val isSys = (appInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
        val size = appInfo.sourceDir?.let { File(it).takeIf(File::exists)?.length() } ?: 0L
        return UninstallTargetInfo(
            packageName = packageName,
            label = label,
            versionName = info.versionName.orEmpty(),
            versionCode = vCode,
            isSystemApp = isSys,
            apkSizeBytes = size,
            iconBitmap = icon
        )
    }

    fun systemUninstallIntent(packageName: String): Intent {
        val intent = Intent(Intent.ACTION_DELETE, Uri.fromParts("package", packageName, null))
            .putExtra(Intent.EXTRA_RETURN_RESULT, true)
        val handler = context.packageManager.queryIntentActivities(
            intent, PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_SYSTEM_ONLY
        ).firstOrNull()?.activityInfo ?: error("未找到系统卸载程序")
        return intent.setClassName(handler.packageName, handler.name)
    }

    suspend fun uninstallPackage(
        packageName: String,
        label: String,
        versionSummary: String?,
        keepData: Boolean,
        allUsers: Boolean,
        authorizer: InstallerXAuthorizer = store.preferences.value.defaultAuthorizer
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val effective = if (authorizer == InstallerXAuthorizer.GLOBAL) store.preferences.value.defaultAuthorizer else authorizer
        val userId = Process.myUid() / 100000
        val flags = (if (keepData) DELETE_KEEP_DATA else 0) or (if (allUsers) DELETE_ALL_USERS else 0)

        val outcome = runCatching {
            when (effective) {
                InstallerXAuthorizer.SHIZUKU -> {
                    check(Shizuku.pingBinder()) { "内置 Shizuku 未连接" }
                    val pmBinder = ShizukuBinderWrapper(ServiceManager.getService("package"))
                    val iPm = IPackageManager.Stub.asInterface(pmBinder)
                    val iPi = IPackageInstaller.Stub.asInterface(ShizukuBinderWrapper(iPm.packageInstaller.asBinder()))
                    val receiver = LocalIntentReceiver()
                    iPi.uninstall(
                        VersionedPackage(packageName, PackageManager.VERSION_CODE_HIGHEST),
                        context.packageName,
                        flags,
                        receiver.getIntentSender(),
                        userId
                    )
                    verifyPackageInstallerIntent(receiver.awaitResult())
                }
                InstallerXAuthorizer.ROOT, InstallerXAuthorizer.LOCAL_ADB -> {
                    val cmd = buildString {
                        append("pm uninstall ")
                        if (keepData) append("-k ")
                        if (!allUsers) append("--user $userId ")
                        append(shellQuote(packageName))
                    }
                    val out = runPrivilegedShell(cmd, useRoot = effective == InstallerXAuthorizer.ROOT).getOrThrow()
                    if (!out.contains("Success", ignoreCase = true)) error(out.ifBlank { "卸载失败" })
                }
                else -> {
                    error("无特权卸载需要通过系统窗口确认")
                }
            }
        }

        store.addHistory(
            InstallerXHistoryItem(
                operation = HistoryOperationType.UNINSTALL,
                packageName = packageName,
                appLabel = label,
                fromVersion = versionSummary,
                authorizer = effective,
                formatLabel = "UNINSTALL",
                success = outcome.isSuccess,
                errorSummary = outcome.exceptionOrNull()?.message,
                rawError = outcome.exceptionOrNull()?.stackTraceToString()?.take(600)
            )
        )
        outcome
    }

    // -------------------------------------------------------------------------
    // 6. Lock / Unlock Default Installer (InstallerX DefaultPrivilegedService)
    // -------------------------------------------------------------------------

    fun queryDefaultInstallerStatus(): DefaultInstallerStatus {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            setDataAndType(Uri.parse("content://storage/emulated/0/test.apk"), "application/vnd.android.package-archive")
        }
        val resolved = runCatching { pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) }.getOrNull()
        val pkg = resolved?.activityInfo?.packageName
        val label = resolved?.loadLabel(pm)?.toString()
        val isSelf = pkg == context.packageName
        val canLock = Shizuku.pingBinder()
        return DefaultInstallerStatus(
            isOmniQuestDefault = isSelf,
            currentHandlerPackage = pkg,
            currentHandlerLabel = label,
            canLockWithCurrentPrivilege = canLock
        )
    }

    suspend fun setDefaultInstaller(lock: Boolean): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            check(Shizuku.pingBinder()) { "锁定默认安装器需要先在「Shizuku」页面启动内置 Shizuku 服务" }
            val userId = Process.myUid() / 100000
            val component = ComponentName(context.packageName, InstallerXActivity::class.java.name)
            val pmBinder = ShizukuBinderWrapper(ServiceManager.getService("package"))
            val iPm = IPackageManager.Stub.asInterface(pmBinder)

            runCatching { iPm.clearPackagePreferredActivities(context.packageName) }
            runCatching { iPm.clearPackagePersistentPreferredActivities(context.packageName, userId) }

            if (!lock) {
                return@runCatching "已取消 OmniQuest 默认安装器锁定"
            }

            val actions = listOf(Intent.ACTION_VIEW, @Suppress("DEPRECATION") Intent.ACTION_INSTALL_PACKAGE)
            for (action in actions) {
                val probe = Intent(action).apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    setDataAndType(Uri.parse("content://storage/emulated/0/test.apk"), "application/vnd.android.package-archive")
                }
                val handlers = context.packageManager.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY)
                val names = handlers.map { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }.toTypedArray()

                val filter = IntentFilter().apply {
                    addAction(action)
                    addCategory(Intent.CATEGORY_DEFAULT)
                    addDataType("application/vnd.android.package-archive")
                }
                val match = IntentFilter.MATCH_CATEGORY_TYPE or IntentFilter.MATCH_ADJUSTMENT_MASK
                val persistentOk = runCatching {
                    iPm.addPersistentPreferredActivity(filter, component, userId)
                }.isSuccess
                if (!persistentOk) {
                    iPm.addPreferredActivity(filter, match, names, component, userId)
                }
            }
            "已将 OmniQuest (InstallerX) 锁定为系统默认 APK 安装器"
        }
    }

    // -------------------------------------------------------------------------
    // Helpers: OBB, DexOpt, Shell, LocalIntentReceiver, Error Diagnosis
    // -------------------------------------------------------------------------

    private suspend fun deployObbFiles(obbs: List<SplitEntry>, authorizer: InstallerXAuthorizer) {
        val obbRoot = File(Environment.getExternalStorageDirectory(), "Android/obb")
        for (obb in obbs) {
            val rel = obb.obbTargetRelativePath ?: continue
            val src = File(obb.localFilePath)
            val dst = File(obbRoot, rel).canonicalFile
            require(dst.path.startsWith(obbRoot.canonicalPath + File.separator)) { "无效的 OBB 目标路径" }
            val directOk = runCatching {
                dst.parentFile?.mkdirs()
                src.copyTo(dst, overwrite = true)
            }.isSuccess
            if (!directOk) {
                when (authorizer) {
                    InstallerXAuthorizer.SHIZUKU, InstallerXAuthorizer.LOCAL_ADB -> {
                        val external = checkNotNull(context.externalCacheDir) { "无法访问外部缓存" }
                        val stage = File.createTempFile("obb-", ".obb", external)
                        try {
                            src.copyTo(stage, overwrite = true)
                            val cmd = "mkdir -p ${shellQuote(dst.parent.orEmpty())} && cp -f ${shellQuote(stage.absolutePath)} ${shellQuote(dst.absolutePath)}"
                            if (authorizer == InstallerXAuthorizer.SHIZUKU) shizuku.runShell(cmd).getOrThrow()
                            else runPrivilegedShell(cmd, useRoot = false).getOrThrow()
                        } finally {
                            stage.delete()
                        }
                    }
                    InstallerXAuthorizer.ROOT -> {
                        val cmd = "mkdir -p ${shellQuote(dst.parent.orEmpty())} && cp -f ${shellQuote(src.absolutePath)} ${shellQuote(dst.absolutePath)}"
                        runPrivilegedShell(cmd, useRoot = true).getOrThrow()
                    }
                    else -> error("系统限制写入 OBB，请选择支持 OBB 部署的授权方式")
                }
            }
        }
    }

    private suspend fun runDexopt(packageName: String, config: InstallerXConfig, authorizer: InstallerXAuthorizer) {
        val filter = config.dexoptMode.compilerFilter
        if (filter.isBlank()) return
        val forceFlag = if (config.forceDexopt) "-f " else ""
        val cmd = "cmd package compile -m $filter $forceFlag$packageName"
        runCatching {
            when (authorizer) {
                InstallerXAuthorizer.SHIZUKU -> shizuku.runShell(cmd)
                InstallerXAuthorizer.ROOT -> runPrivilegedShell(cmd, useRoot = true)
                InstallerXAuthorizer.LOCAL_ADB -> runPrivilegedShell(cmd, useRoot = false)
                else -> Unit
            }
        }
    }

    private suspend fun runPrivilegedShell(command: String, useRoot: Boolean): Result<String> {
        if (!useRoot) {
            return gateway.runShell(command, source = "INSTALLERX", timeoutMs = 120_000, localOnly = true)
        }
        return runCatching {
            val proc = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().use { it.readText() }
            val code = proc.waitFor()
            if (code != 0) error(out.ifBlank { "su exit code $code" })
            out
        }
    }

    private fun verifyPackageInstallerIntent(intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_SUCCESS) return
        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        val legacyStatus = intent.getIntExtra("android.content.pm.extra.LEGACY_STATUS", 0)
        error("STATUS=$status LEGACY=$legacyStatus MSG=$msg")
    }

    fun diagnoseFailure(throwable: Throwable): InstallFailureDiagnosis {
        val raw = throwable.message ?: throwable.toString()
        val upper = raw.uppercase()
        return when {
            "INSTALL_FAILED_UPDATE_INCOMPATIBLE" in upper || "SIGNATURES DO NOT MATCH" in upper ->
                InstallFailureDiagnosis(
                    title = "签名冲突",
                    summary = "安装包签名与设备上已安装的旧版本不一致，无法直接覆盖安装。",
                    rawError = raw,
                    suggestedAction = SmartRetryAction.UNINSTALL_AND_REINSTALL
                )
            "INSTALL_FAILED_VERSION_DOWNGRADE" in upper || "DOWNGRADE" in upper ->
                InstallFailureDiagnosis(
                    title = "版本降级被拒绝",
                    summary = "待安装版本号低于当前已安装版本，开启「允许降级 (-d)」后可重试。",
                    rawError = raw,
                    suggestedAction = SmartRetryAction.ENABLE_DOWNGRADE
                )
            "INSTALL_FAILED_DEPRECATED_SDK_VERSION" in upper || "TARGETSDK" in upper || "LOW_TARGET_SDK" in upper ->
                InstallFailureDiagnosis(
                    title = "目标 SDK 版本过低",
                    summary = "Android 14+ 默认拦截过旧的 targetSdk，开启「绕过低 Target SDK 限制」后可重试。",
                    rawError = raw,
                    suggestedAction = SmartRetryAction.ENABLE_BYPASS_LOW_SDK
                )
            "INSTALL_FAILED_TEST_ONLY" in upper ->
                InstallFailureDiagnosis(
                    title = "测试版安装包被拒绝",
                    summary = "该 APK 标记了 android:testOnly=\"true\"，开启「允许测试包 (-t)」后可安装。",
                    rawError = raw,
                    suggestedAction = SmartRetryAction.ENABLE_TEST_ONLY
                )
            "INSTALL_FAILED_NO_MATCHING_ABIS" in upper ->
                InstallFailureDiagnosis(
                    title = "CPU 架构不兼容",
                    summary = "安装包不含当前 Quest 兼容的 ABI（通常需要 arm64-v8a / armeabi-v7a）。",
                    rawError = raw
                )
            "INSTALL_FAILED_INSUFFICIENT_STORAGE" in upper || "STATUS=6" in upper ->
                InstallFailureDiagnosis(
                    title = "存储空间不足",
                    summary = "设备可用空间不足，请先在「文件 → 空间清理」释放空间后重试。",
                    rawError = raw
                )
            "STATUS=3" in upper || "ABORTED" in upper ->
                InstallFailureDiagnosis(
                    title = "安装已取消",
                    summary = "用户取消了本次安装，或系统终止了安装会话。",
                    rawError = raw,
                    suggestedAction = SmartRetryAction.RETRY_NORMAL
                )
            "SHIZUKU" in upper && ("未连接" in raw || "NOT" in upper) ->
                InstallFailureDiagnosis(
                    title = "内置 Shizuku 未连接",
                    summary = "请先在「Shizuku」页面启动内置服务，或临时切换为无特权系统安装器重试。",
                    rawError = raw,
                    suggestedAction = SmartRetryAction.SWITCH_TO_NONE
                )
            else ->
                InstallFailureDiagnosis(
                    title = "安装失败",
                    summary = raw.take(160),
                    rawError = raw,
                    suggestedAction = SmartRetryAction.RETRY_NORMAL
                )
        }
    }

    private class LocalIntentReceiver {
        private val channel = Channel<Intent>(Channel.BUFFERED)
        private val sender = object : IIntentSender.Stub() {
            override fun send(
                code: Int,
                intent: Intent?,
                resolvedType: String?,
                whitelistToken: IBinder?,
                finishedReceiver: IIntentReceiver?,
                requiredPermission: String?,
                options: Bundle?
            ) {
                if (intent != null) channel.trySend(intent)
            }
        }

        fun getIntentSender(): IntentSender {
            val ctor = IntentSender::class.java.getDeclaredConstructor(IIntentSender::class.java)
            ctor.isAccessible = true
            return ctor.newInstance(sender)
        }

        suspend fun awaitResult(): Intent = withTimeout(RESULT_TIMEOUT_MS) { channel.receive() }
    }
}
