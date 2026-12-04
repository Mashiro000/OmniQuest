package com.omniquest.app.installerx

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.omniquest.app.shizuku.ShizukuController
import com.omniquest.core.adb.QuestCommandGateway
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

internal class InstallerXSession(val analysis: AnalysisResult, var config: InstallerXConfig, val notification: Boolean) {
    val progress = MutableStateFlow<InstallProgressState?>(null)
    val result = MutableStateFlow<Result<Unit>?>(null)
    val pending = MutableStateFlow<Intent?>(null)
    val completed = mutableSetOf<String>()
    var failedPackage: String? = null
    var job: Job? = null
}

internal class InstallerXController(
    private val context: Context,
    val shizuku: ShizukuController,
    val gateway: QuestCommandGateway
) {
    val store = InstallerXStore(context)
    val analyser = InstallerXAnalyser(context, store)
    val executor = InstallerXExecutor(context, shizuku, gateway, store)
    val sessions = MutableStateFlow<Map<String, InstallerXSession>>(emptyMap())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val backgroundJobs = MutableStateFlow(0)
    private val notifications = context.getSystemService(NotificationManager::class.java)

    init {
        syncComponentState(store.preferences.value.enabled)
    }

    fun isEnabled(): Boolean = store.preferences.value.enabled

    suspend fun setEnabled(enabled: Boolean): String {
        store.updatePreferences { it.copy(enabled = enabled) }
        syncComponentState(enabled)
        if (!enabled) {
            runCatching {
                if (executor.queryDefaultInstallerStatus().isOmniQuestDefault) {
                    executor.setDefaultInstaller(false)
                }
            }
            return "已关闭 InstallerX 安装器"
        }
        return "已启用 InstallerX 安装器（使用内置 Shizuku）"
    }

    private fun syncComponentState(enabled: Boolean) {
        val state = if (enabled) {
            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        val pm = context.packageManager
        listOf(
            InstallerXActivity::class.java,
            PlatformInstallerXActivity::class.java,
            UninstallerXActivity::class.java
        ).forEach { cls ->
            runCatching {
                pm.setComponentEnabledSetting(
                    android.content.ComponentName(context, cls),
                    state,
                    android.content.pm.PackageManager.DONT_KILL_APP
                )
            }
        }
    }

    fun launchInstallerWithUris(uris: List<Uri>) {
        if (!isEnabled() || uris.isEmpty()) return
        context.startActivity(window(installWindowClass()).apply {
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            clipData = ClipData.newRawUri("安装包", uris.first()).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
    }

    fun launchInstallerWithPaths(paths: List<String>) {
        if (!isEnabled() || paths.isEmpty()) return
        context.startActivity(window(installWindowClass()).apply {
            putStringArrayListExtra("paths", ArrayList(paths))
        })
    }

    fun launchUninstaller(packageName: String) {
        if (!isEnabled()) return
        context.startActivity(window(UninstallerXActivity::class.java).apply {
            data = Uri.fromParts("package", packageName, null)
        })
    }

    private fun installWindowClass(): Class<out InstallerXActivity> =
        when (store.preferences.value.windowStyle) {
            InstallerXWindowStyle.VISION_OS -> VisionOsInstallerXActivity::class.java
            InstallerXWindowStyle.QUEST_GLASS,
            InstallerXWindowStyle.ORIGINAL_M3,
            InstallerXWindowStyle.ORIGINAL_MIUIX -> InternalInstallerXActivity::class.java
        }

    private fun window(type: Class<*>): Intent = Intent(context, type)
        .setData(Uri.parse("omniquest://installerx/${UUID.randomUUID()}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)

    fun canNotify(): Boolean = store.preferences.value.enableNotifications &&
        notifications.areNotificationsEnabled() &&
        notifications.getNotificationChannel("installerx")?.importance != NotificationManager.IMPORTANCE_NONE

    fun register(analysis: AnalysisResult, config: InstallerXConfig, notify: Boolean): InstallerXSession =
        InstallerXSession(analysis, config, notify).also { session ->
            sessions.update { it + (analysis.sessionId to session) }
            if (notify) publish(session, "等待确认")
        }

    fun openSession(session: InstallerXSession) {
        context.startActivity(sessionIntent(session))
    }

    private fun sessionIntent(session: InstallerXSession) =
        window(installWindowClass())
            .setData(Uri.parse("omniquest://installerx/session/${session.analysis.sessionId}"))
            .putExtra("session", session.analysis.sessionId)

    private fun publish(session: InstallerXSession, message: String, progress: InstallProgressState? = null) {
        if (!canNotify()) return
        notifications.createNotificationChannel(NotificationChannel("installerx", "应用安装", NotificationManager.IMPORTANCE_LOW))
        val intent = PendingIntent.getActivity(context, 0, sessionIntent(session), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(context, "installerx")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(session.analysis.sourceDisplayName)
            .setContentText(message)
            .setContentIntent(intent)
            .setOnlyAlertOnce(true)
            .setAutoCancel(progress == null)
        if (progress != null) notification.setProgress(100, (progress.fraction * 100).toInt().coerceIn(0, 100), false)
        runCatching { notifications.notify(session.analysis.sessionId, 1, notification.build()) }
    }

    fun canReplace(config: InstallerXConfig): Boolean =
        store.resolveEffectiveAuthorizer(config) != InstallerXAuthorizer.NONE &&
            (!config.enableCustomizeUser || config.targetUserId == android.os.Process.myUid() / 100000)

    fun start(
        session: InstallerXSession,
        packages: List<AnalyzedPackage>,
        config: InstallerXConfig,
        retry: SmartRetryAction? = null,
        retryPackage: String? = null
    ) {
        if (session.job?.isActive == true) return
        val selected = packages.filter { it.selectedForBatch && it.packageName !in session.completed }
        if (selected.isEmpty() || selected.any { blocked(it, config) || it.splits.none { split -> split.selected && split.kind == SplitKind.BASE } }) return
        if (retry == SmartRetryAction.UNINSTALL_AND_REINSTALL && !canReplace(config)) return
        session.config = config
        session.result.value = null
        session.progress.value = InstallProgressState()
        if (session.notification) {
            backgroundJobs.update { it + 1 }
            runCatching { ContextCompat.startForegroundService(context, Intent(context, InstallerXBackgroundService::class.java)) }
        }
        session.job = scope.launch {
            var lastNotification: Pair<InstallPhase, Int>? = null
            val outcome = runCatching {
                for (pkg in selected) {
                    session.failedPackage = pkg.packageName
                    if (pkg.signatureStatus == SignatureMatchStatus.MISMATCH && config.signatureMismatchPolicy == SignaturePolicy.WARN) {
                        require(retry == SmartRetryAction.UNINSTALL_AND_REINSTALL && (retryPackage == null || retryPackage == pkg.packageName)) {
                            "INSTALL_FAILED_UPDATE_INCOMPATIBLE：${pkg.packageName}"
                        }
                    }
                    if (retry == SmartRetryAction.UNINSTALL_AND_REINSTALL &&
                        (retryPackage == pkg.packageName || (retryPackage == null && pkg.signatureStatus == SignatureMatchStatus.MISMATCH)) &&
                        pkg.installedSnapshot != null) {
                        executor.uninstallPackage(pkg.packageName, pkg.label, pkg.installedSnapshot.versionName,
                            false, false, store.resolveEffectiveAuthorizer(config)).getOrThrow()
                    }
                    executor.installPackage(pkg, config, session.analysis.callerPackageName, { state ->
                        session.progress.value = state
                        val marker = state.phase to (state.fraction * 20).toInt()
                        if (session.notification && marker != lastNotification) {
                            lastNotification = marker
                            publish(session, state.phase.label, state)
                        }
                    }, { intent ->
                        session.pending.value = intent
                        if (session.notification) publish(session, "需要系统确认")
                    }).getOrThrow()
                    session.completed += pkg.packageName
                }
            }
            if (outcome.isSuccess) withContext(Dispatchers.IO) { cleanup(session) }
            session.pending.value = null
            session.result.value = outcome
            session.progress.value = null
            if (session.notification) {
                backgroundJobs.update { it - 1 }
                publish(session, if (outcome.isSuccess) "安装完成" else "安装失败 · 点击查看")
            }
        }
    }

    fun discard(session: InstallerXSession) {
        if (session.job?.isActive == true) return
        sessions.update { it - session.analysis.sessionId }
        notifications.cancel(session.analysis.sessionId, 1)
        scope.launch(Dispatchers.IO) { cleanup(session) }
    }

    private fun cleanup(session: InstallerXSession) {
        analyser.cleanupWorkDir(session.analysis.tempWorkDir)
        val downloads = java.io.File(context.cacheDir, "installerx_download").canonicalFile
        session.analysis.packages.flatMap { it.sourcePaths }.forEach { path ->
            val parent = java.io.File(path).canonicalFile.parentFile
            if (parent?.parentFile == downloads) parent.deleteRecursively()
        }
    }

    fun blocked(pkg: AnalyzedPackage, config: InstallerXConfig): Boolean = pkg.isBlacklisted ||
        pkg.packageName in store.preferences.value.packageBlacklist ||
        (pkg.sharedUserId != null && pkg.sharedUserId in store.preferences.value.sharedUidBlacklist) ||
        (pkg.signatureStatus == SignatureMatchStatus.MISMATCH && config.signatureMismatchPolicy == SignaturePolicy.BLOCK) ||
        (pkg.signatureStatus == SignatureMatchStatus.UNKNOWN_APK_SIG && config.unknownSignaturePolicy == SignaturePolicy.BLOCK)

    fun openApp(packageName: String) {
        val pm = context.packageManager
        val intent = pm.getLaunchIntentForPackage(packageName) ?: pm.getLeanbackLaunchIntentForPackage(packageName)
        intent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { context.startActivity(it) }
    }
}
