package com.omniquest.app.installerx

import com.omniquest.core.designsystem.SpatialDropdownMenu
import com.omniquest.core.designsystem.OmniVisionMenuRow
import com.omniquest.core.designsystem.SpatialMenuHost
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.ui.text.style.TextAlign
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import com.omniquest.app.OmniQuestApplication
import com.omniquest.app.shizuku.ShizukuPromptLabel
import com.omniquest.app.shizuku.ShizukuStandalonePromptRoot
import dev.questui.QuestActivityIndicator
import dev.questui.QuestPromptAction
import dev.questui.QuestPromptRole
import dev.questui.QuestProgressBar
import dev.questui.QuestToggle
import dev.questui.VisionGlassButton
import dev.questui.configureQuestGlass
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

open class InstallerXActivity : ComponentActivity() {
    private val controller get() = (application as OmniQuestApplication).container.installerX

    private var activeSessionId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        activeSessionId = savedInstanceState?.getString("active-session")
        if (javaClass == InstallerXActivity::class.java &&
            controller.store.preferences.value.windowStyle == InstallerXWindowStyle.VISION_OS &&
            forwardToVisionOs()) {
            finish()
            return
        }
        val selectedStyle = if (this is VisionOsInstallerXActivity) {
            InstallerXWindowStyle.VISION_OS
        } else {
            controller.store.preferences.value.windowStyle
        }
        val isVisionOs = selectedStyle == InstallerXWindowStyle.VISION_OS
        val isOriginalStyle = selectedStyle == InstallerXWindowStyle.ORIGINAL_M3 ||
            selectedStyle == InstallerXWindowStyle.ORIGINAL_MIUIX
        configureQuestGlass(blurRadiusPx = if (isVisionOs || this is PlatformInstallerXActivity) 80 else 0)
        setContent {
            SpatialMenuHost {
                when {
                    this@InstallerXActivity is PlatformInstallerXActivity -> {
                        ShizukuStandalonePromptRoot { PlatformSession() }
                    }
                    isOriginalStyle -> {
                        OriginalStyleDialogHost(selectedStyle) {
                            InstallRequest(windowStyle = selectedStyle)
                        }
                    }
                    isVisionOs -> {
                        VisionOsStyleDialogHost {
                            InstallRequest(windowStyle = selectedStyle)
                        }
                    }
                    else -> {
                        QuestSystemStyleDialogHost {
                            InstallRequest(windowStyle = selectedStyle)
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing && this is InternalInstallerXActivity) {
            val id = intent.getStringExtra("session")
            val session = id?.let { controller.sessions.value[it] }
            if (session != null && !session.notification && session.result.value == null) {
                controller.discard(session)
            }
        }
        super.onDestroy()
    }

    private fun forwardToVisionOs(): Boolean = runCatching {
        val uris = readUris(internal = false)
        if (uris.isEmpty()) return false
        startActivity(Intent(this, VisionOsInstallerXActivity::class.java).apply {
            action = Intent.ACTION_SEND_MULTIPLE
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            putExtra("forwarded", true)
            putExtra("forwarded-caller", resolveCaller())
            val contentUris = uris.filter { it.scheme == "content" }
            if (contentUris.isNotEmpty()) {
                clipData = ClipData.newRawUri("安装包", contentUris.first()).apply {
                    contentUris.drop(1).forEach { addItem(ClipData.Item(it)) }
                }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
        })
    }.isSuccess

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("active-session", activeSessionId)
    }

    @Composable
    private fun PlatformSession() {
        val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val info = remember(id) { runCatching { packageManager.packageInstaller.getSessionInfo(id) }.getOrNull() }
        val scope = rememberCoroutineScope()
        var error by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        IxText("确认系统安装会话")
        IxText(info?.appPackageName ?: "无法读取会话 $id")
        error?.let { IxError(it) }
        fun decide(granted: Boolean) {
            busy = true
            scope.launch {
                controller.executor.approvePlatformSession(id, granted)
                    .onSuccess { setResult(if (granted) RESULT_OK else RESULT_CANCELED); finish() }
                    .onFailure { error = it.message }
                busy = false
            }
        }
        Row {
            if (info == null) IxButton("关闭", { finish() })
            else {
                IxButton("拒绝", { decide(false) }, !busy)
                IxButton("批准", { decide(true) }, !busy)
            }
        }
    }

    @Composable
    private fun InstallRequest(windowStyle: InstallerXWindowStyle) {
        val visionOs = windowStyle == InstallerXWindowStyle.VISION_OS
        val isOriginal = windowStyle == InstallerXWindowStyle.ORIGINAL_M3 ||
            windowStyle == InstallerXWindowStyle.ORIGINAL_MIUIX
        val internal = this is InternalInstallerXActivity
        val caller = when {
            visionOs && intent.getBooleanExtra("forwarded", false) -> intent.getStringExtra("forwarded-caller")
            internal -> packageName
            else -> resolveCaller()
        }
        val initialConfig = remember { controller.store.resolveConfigForCaller(caller) }
        val mode = remember { controller.store.resolveEffectiveInstallMode(initialConfig) }
        var session by remember { mutableStateOf<InstallerXSession?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        var background by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            val sessionId = activeSessionId ?: if (internal) intent.getStringExtra("session") else null
            if (sessionId != null) {
                session = controller.sessions.value[sessionId]
                activeSessionId = session?.analysis?.sessionId
                if (session == null) error = "会话已结束"
                return@LaunchedEffect
            }
            if (mode == InstallerXInstallMode.IGNORE) {
                finish()
                return@LaunchedEffect
            }
            val paths = if (internal) intent.getStringArrayListExtra("paths") else null
            val input = runCatching { readUris(internal) }
            val analysis = when {
                !paths.isNullOrEmpty() -> controller.analyser.analyzePaths(paths, caller, initialConfig)
                input.isFailure -> Result.failure(input.exceptionOrNull()!!)
                else -> controller.analyser.analyzeUris(input.getOrThrow(), caller, initialConfig)
            }
            analysis.onSuccess { result ->
                Log.i("InstallerX", "已分析 ${result.format.label} · ${result.packages.joinToString { "${it.packageName} v${it.versionName} (${it.splits.size} splits)" }}")
                val notificationMode = mode == InstallerXInstallMode.NOTIFICATION ||
                    mode == InstallerXInstallMode.AUTO_NOTIFICATION
                background = notificationMode && controller.canNotify()
                val created = controller.register(result, initialConfig, background)
                session = created
                activeSessionId = created.analysis.sessionId
                val auto = mode == InstallerXInstallMode.AUTO_DIALOG || (background && mode == InstallerXInstallMode.AUTO_NOTIFICATION)
                val needsReview = result.packages.any {
                    controller.blocked(it, initialConfig) ||
                        (it.signatureStatus == SignatureMatchStatus.MISMATCH && initialConfig.signatureMismatchPolicy == SignaturePolicy.WARN) ||
                        (it.signatureStatus == SignatureMatchStatus.UNKNOWN_APK_SIG && initialConfig.unknownSignaturePolicy == SignaturePolicy.WARN)
                }
                if (auto && !needsReview) controller.start(created, result.packages, initialConfig)
                if (background) finish()
            }.onFailure {
                Log.w("InstallerX", "安装包分析失败 · ${it.javaClass.simpleName}")
                error = it.message ?: it.toString()
            }
        }
        val active = session
        when {
            error != null -> {
                when {
                    isOriginal -> OriginalStyleError(windowStyle, error.orEmpty(), onClose = { finish() })
                    visionOs -> VisionOsStyleError(error.orEmpty(), onClose = { finish() })
                    else -> QuestSystemStyleError(error.orEmpty(), onClose = { finish() })
                }
            }
            active == null || background -> {
                when {
                    isOriginal -> OriginalStyleLoading(windowStyle, "正在分析安装包…")
                    visionOs -> VisionOsStyleLoading("正在分析安装包…")
                    else -> QuestSystemStyleLoading("正在分析安装包…")
                }
            }
            isOriginal -> OriginalStyleInstallSession(
                style = windowStyle,
                controller = controller,
                session = active,
                initialConfig = active.config,
                onClose = {
                    controller.discard(active)
                    finish()
                },
                onStartActivity = { confirm -> runCatching { startActivity(confirm) } }
            )
            visionOs -> VisionOsStyleInstallSession(
                controller = controller,
                session = active,
                initialConfig = active.config,
                onClose = {
                    controller.discard(active)
                    finish()
                },
                onStartActivity = { confirm -> runCatching { startActivity(confirm) } }
            )
            else -> QuestSystemStyleInstallSession(
                controller = controller,
                session = active,
                initialConfig = active.config,
                onClose = {
                    controller.discard(active)
                    finish()
                },
                onStartActivity = { confirm -> runCatching { startActivity(confirm) } }
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveCaller(): String? {
        callingPackage?.let { return it }
        if (Build.VERSION.SDK_INT >= 34) {
            return packageManager.getPackagesForUid(launchedFromUid)?.singleOrNull()
        }
        return null
    }

    private fun readUris(internal: Boolean): List<Uri> {
        val streams = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE, null ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            Intent.ACTION_VIEW, Intent.ACTION_INSTALL_PACKAGE -> listOfNotNull(intent.data)
            else -> error("不支持的安装请求")
        }
        val clip = intent.clipData?.let { data -> (0 until data.itemCount).mapNotNull { data.getItemAt(it).uri } }.orEmpty()
        return (streams.ifEmpty { clip }).distinct().map { uri ->
            when (uri.scheme) {
                "content" -> {
                    if (!internal) require(checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        "发起方未授予文件读取权限"
                    }
                    uri
                }
                "file" -> {
                    val file = File(requireNotNull(uri.path)).canonicalFile
                    require(internal || file.path.startsWith("/storage/emulated/${android.os.Process.myUid() / 100000}/")) {
                        "外部文件路径必须位于共享存储"
                    }
                    Uri.fromFile(file)
                }
                else -> error("不支持的文件 URI")
            }
        }
    }

    @Composable
    private fun CompactInstallSession(session: InstallerXSession) {
        val config = session.config
        val packages = session.analysis.packages
        val first = packages.first()
        val busy by session.progress.collectAsState()
        val result by session.result.collectAsState()
        val pending by session.pending.collectAsState()
        val remaining = packages.filter { it.selectedForBatch && it.packageName !in session.completed }
        val isUpdate = remaining.isNotEmpty() && remaining.all { it.installedSnapshot != null }
        val blocked = remaining.any {
            controller.blocked(it, config) ||
                (it.signatureStatus == SignatureMatchStatus.MISMATCH && config.signatureMismatchPolicy == SignaturePolicy.WARN) ||
                it.splits.none { split -> split.selected && split.kind == SplitKind.BASE }
        }
        fun close() {
            controller.discard(session)
            finish()
        }
        LaunchedEffect(result) {
            result?.onSuccess { close() }?.onFailure {
                Toast.makeText(this@InstallerXActivity, controller.executor.diagnoseFailure(it).title, Toast.LENGTH_LONG).show()
            }
        }
        LaunchedEffect(pending) {
            pending?.let { confirm ->
                if (runCatching { startActivity(confirm) }.isSuccess) session.pending.value = null
            }
        }
        val icon = first.iconBitmap
        if (icon == null) {
            Icon(Icons.Rounded.Android, null, Modifier.size(54.dp), tint = ShizukuPromptLabel)
        } else {
            Image(icon.asImageBitmap(), null, Modifier.size(54.dp))
        }
        Spacer(Modifier.height(12.dp))
        Text(
            if (packages.size == 1) first.label else "${first.label} 等 ${packages.size} 个应用",
            style = MaterialTheme.typography.titleMedium,
            color = ShizukuPromptLabel,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(18.dp))
        InstallActions(true, if (isUpdate) "更新" else "安装", "取消",
            busy == null && remaining.isNotEmpty() && !blocked,
            primary = { controller.start(session, packages, config) },
            secondary = ::close)
    }

    @Composable
    private fun InstallSession(session: InstallerXSession, initialConfig: InstallerXConfig) {
        val store = controller.store
        val prefs by store.preferences.collectAsState()
        val configs by store.configs.collectAsState()
        val progress by session.progress.collectAsState()
        val result by session.result.collectAsState()
        val pending by session.pending.collectAsState()
        var config by remember(session) { mutableStateOf(initialConfig) }
        var packages by remember(session) { mutableStateOf(session.analysis.packages) }
        var destructiveRetry by remember { mutableStateOf(false) }
        var countdown by remember { mutableIntStateOf(0) }
        fun close() {
            controller.discard(session)
            finish()
        }
        LaunchedEffect(result) {
            if (result?.isSuccess == true && prefs.autoCloseAfterSuccessSeconds > 0) {
                countdown = prefs.autoCloseAfterSuccessSeconds
                while (countdown > 0) {
                    delay(1000)
                    countdown--
                }
                close()
            }
        }
        IxText("应用安装")
        IxText(session.analysis.sourceDisplayName)
        session.analysis.warnings.forEach { IxText(it) }
        when {
            progress != null -> {
                IxProgress(progress!!)
                pending?.let { action ->
                    IxButton("继续系统确认", {
                        if (runCatching { startActivity(action) }.isSuccess) session.pending.value = null
                    })
                }
            }
            result?.isSuccess == true -> {
                IxText("安装完成")
                packages.filter { it.packageName in session.completed }.forEach { pkg ->
                    IxText("${pkg.label} · ${pkg.versionName} (${pkg.versionCode})")
                    if (prefs.showOpenButtonAfterInstall) IxButton("打开应用", { controller.openApp(pkg.packageName) })
                }
                IxButton(if (countdown > 0) "完成 (${countdown}s)" else "完成", ::close)
            }
            else -> {
                val selected = packages.filter { it.selectedForBatch && it.packageName !in session.completed }
                val ready = selected.isNotEmpty() && selected.all { pkg ->
                    !controller.blocked(pkg, config) && pkg.splits.any { it.kind == SplitKind.BASE && it.selected }
                }
                val canReplace = controller.canReplace(config)
                val mismatch = selected.any {
                    it.signatureStatus == SignatureMatchStatus.MISMATCH && config.signatureMismatchPolicy == SignaturePolicy.WARN
                }
                val failure = result?.exceptionOrNull()?.let(controller.executor::diagnoseFailure)
                if (failure != null) {
                    IxText(failure.title)
                    IxText(failure.summary)
                    IxDetails("原始错误日志") { IxError(failure.rawError) }
                    if ("MISSING_INSTALL_PERMISSION" in failure.rawError) {
                        IxButton("允许安装未知应用", {
                            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.fromParts("package", packageName, null)))
                        })
                    }
                    failure.suggestedAction?.let { action ->
                        val allowed = ready && (action != SmartRetryAction.UNINSTALL_AND_REINSTALL ||
                            (canReplace && config.signatureMismatchPolicy != SignaturePolicy.BLOCK))
                        IxButton(action.label, {
                            if (action == SmartRetryAction.UNINSTALL_AND_REINSTALL) {
                                destructiveRetry = true
                            } else {
                                config = when (action) {
                                    SmartRetryAction.ENABLE_DOWNGRADE -> config.copy(allowDowngrade = true)
                                    SmartRetryAction.ENABLE_BYPASS_LOW_SDK -> config.copy(bypassLowTargetSdk = true)
                                    SmartRetryAction.ENABLE_TEST_ONLY -> config.copy(allowTestOnly = true)
                                    SmartRetryAction.SWITCH_TO_NONE -> config.copy(authorizer = InstallerXAuthorizer.NONE)
                                    else -> config
                                }
                                controller.start(session, packages, config, action)
                            }
                        }, allowed)
                    }
                }
                packages.forEachIndexed { index, pkg ->
                    PackageDetails(pkg, prefs, config, packages.size > 1) { changed ->
                        packages = packages.toMutableList().apply { set(index, changed) }
                    }
                }
                IxDetails("本次安装选项") {
                    IxChoice("配置方案", configs, config, { it.name }) { chosen ->
                        config = chosen
                        packages = packages.map { pkg ->
                            pkg.copy(splits = pkg.splits.map { it.copy(selected = chosen.splitChooseAll || it.isOptimal || it.kind == SplitKind.BASE) })
                        }
                    }
                    IxOverrides(config) { config = it }
                }
                if (destructiveRetry) {
                    IxText("卸载旧版本会删除应用数据。")
                    InstallActions(false, "确认卸载旧版并安装", "返回", ready, destructive = true, primary = {
                        destructiveRetry = false
                        controller.start(session, packages, config, SmartRetryAction.UNINSTALL_AND_REINSTALL,
                            if (failure?.suggestedAction == SmartRetryAction.UNINSTALL_AND_REINSTALL) session.failedPackage else null)
                    }, secondary = { destructiveRetry = false })
                } else {
                    if (mismatch && !canReplace) {
                        IxText("此配置需要先手动卸载目标用户的旧版本。")
                    }
                    InstallActions(false, if (mismatch) "卸载旧版并安装" else "安装", "取消",
                        ready && (!mismatch || canReplace), primary = {
                            if (mismatch) destructiveRetry = true else controller.start(session, packages, config)
                        }, secondary = ::close)
                }
            }
        }
    }
}

open class InternalInstallerXActivity : InstallerXActivity()
class VisionOsInstallerXActivity : InternalInstallerXActivity()
class PlatformInstallerXActivity : InstallerXActivity()

@Composable
private fun InstallActions(
    visionOs: Boolean,
    primaryLabel: String,
    secondaryLabel: String,
    enabled: Boolean,
    destructive: Boolean = false,
    primary: () -> Unit,
    secondary: () -> Unit
) {
    if (visionOs) {
        HorizontalDivider()
        QuestPromptAction(
            primaryLabel,
            if (destructive) QuestPromptRole.DESTRUCTIVE else QuestPromptRole.PRIMARY,
            primary,
            enabled = enabled
        )
        QuestPromptAction(secondaryLabel, QuestPromptRole.SECONDARY, secondary)
    } else {
        IxButton(primaryLabel, primary, enabled)
        IxButton(secondaryLabel, secondary)
    }
}

@Composable
private fun PackageDetails(
    pkg: AnalyzedPackage,
    prefs: InstallerXPreferences,
    config: InstallerXConfig,
    batch: Boolean,
    update: (AnalyzedPackage) -> Unit
) {
    HorizontalDivider()
    pkg.iconBitmap?.let { Image(it.asImageBitmap(), null, Modifier.size(56.dp)) }
    Text(pkg.label, color = ShizukuPromptLabel, style = MaterialTheme.typography.titleLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IxBadge(pkg.format.label)
        val color = when (pkg.signatureStatus) {
            SignatureMatchStatus.MATCH -> Color(0xFFA5E5B7)
            SignatureMatchStatus.MISMATCH -> Color(0xFFFFADA9)
            SignatureMatchStatus.UNKNOWN_APK_SIG -> Color(0xFFFFDAA7)
            else -> ShizukuPromptLabel
        }
        IxBadge(pkg.signatureStatus.label, color)
    }
    IxText(pkg.packageName)
    if (prefs.showVersionAndSdkDiff) {
        IxText(pkg.versionDiffLabel)
        IxText("minSdk ${pkg.minSdk} · targetSdk ${pkg.targetSdk}")
    }
    if (pkg.signatureStatus == SignatureMatchStatus.MISMATCH && config.signatureMismatchPolicy == SignaturePolicy.BLOCK) {
        IxText("签名策略已阻止安装")
    }
    if (pkg.signatureStatus == SignatureMatchStatus.UNKNOWN_APK_SIG && config.unknownSignaturePolicy == SignaturePolicy.BLOCK) {
        IxText("签名无法读取，签名策略已阻止安装")
    }
    pkg.blacklistReason?.let { IxText("已拦截 · $it") }
    if (batch) IxToggle("选择应用", pkg.selectedForBatch) { update(pkg.copy(selectedForBatch = it)) }
    if (prefs.showPermissionsDiff) IxDetails("权限差异 · ${pkg.newPermissions.size} 项新增") {
        val removed = pkg.installedSnapshot?.requestedPermissions.orEmpty() - pkg.requestedPermissions.toSet()
        if (pkg.requestedPermissions.isEmpty() && removed.isEmpty()) IxText("未声明权限")
        pkg.requestedPermissions.forEach { IxText(if (it in pkg.newPermissions) "新增 · $it" else it) }
        removed.sorted().forEach { IxText("移除 · $it") }
    }
    if (pkg.splits.size > 1) IxDetails("分包 · ${pkg.splits.count { it.selected }}/${pkg.splits.size}") {
        if (pkg.selectedForBatch) {
            Row {
                IxButton("全选", { update(pkg.copy(splits = pkg.splits.map { it.copy(selected = true) })) })
                IxButton("清空", { update(pkg.copy(splits = pkg.splits.map { it.copy(selected = it.kind == SplitKind.BASE) })) })
                IxButton("恢复推荐", { update(pkg.copy(splits = pkg.splits.map { it.copy(selected = it.kind == SplitKind.BASE || it.isOptimal) })) })
            }
            pkg.splits.forEach { split ->
                IxToggle("${split.kind.label} · ${split.displayName}", split.selected, split.kind != SplitKind.BASE) { checked ->
                    update(pkg.copy(splits = pkg.splits.map { if (it.id == split.id) it.copy(selected = checked) else it }))
                }
            }
        }
    }
}

@Composable
private fun IxBadge(label: String, color: Color = ShizukuPromptLabel) {
    Surface(shape = CircleShape, color = color.copy(alpha = 0.12f), contentColor = color) {
        Text(label, Modifier.padding(horizontal = 10.dp, vertical = 5.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable internal fun IxText(text: String) = Text(text, color = ShizukuPromptLabel)

@Composable internal fun IxButton(label: String, onClick: () -> Unit, enabled: Boolean = true) {
    VisionGlassButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp), enabled = enabled) {
        Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = androidx.compose.ui.Alignment.Center) {
            Text(label, color = ShizukuPromptLabel.copy(alpha = if (enabled) 1f else 0.4f))
        }
    }
}

@Composable internal fun IxToggle(label: String, value: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = ShizukuPromptLabel)
        QuestToggle(value, change, enabled = enabled)
    }
}

@Composable internal fun IxDetails(label: String, content: @Composable () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    IxButton((if (expanded) "▾ " else "▸ ") + label, { expanded = !expanded })
    if (expanded) content()
}

@Composable internal fun <T> IxChoice(label: String, values: List<T>, value: T, name: (T) -> String, change: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IxButton("$label · ${name(value)}", { expanded = true })
        SpatialDropdownMenu(expanded, { expanded = false }) {
            values.forEach { item ->
                OmniVisionMenuRow(
                    label = name(item),
                    checkmarkSlot = true,
                    checked = item == value,
                    onClick = {
                        expanded = false
                        change(item)
                    }
                )
            }
        }
    }
}

@Composable internal fun IxError(text: String) {
    val context = LocalContext.current
    IxText(text)
    IxButton("复制错误", {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("InstallerX", text))
    })
}

@Composable internal fun IxProgress(progress: InstallProgressState) {
    IxText(progress.phase.label)
    QuestProgressBar(progress.fraction.coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth())
    if (progress.currentFile.isNotBlank()) IxText(progress.currentFile)
    if (progress.totalBytes > 0) IxText("${progress.writtenBytes} / ${progress.totalBytes} B")
    if (progress.detail.isNotBlank()) IxText(progress.detail)
}

@Composable internal fun IxOverrides(config: InstallerXConfig, update: (InstallerXConfig) -> Unit) {
    IxToggle("允许降级 (-d)", config.allowDowngrade) { update(config.copy(allowDowngrade = it)) }
    IxToggle("允许测试包 (-t)", config.allowTestOnly) { update(config.copy(allowTestOnly = it)) }
    IxToggle("绕过低 Target SDK", config.bypassLowTargetSdk) { update(config.copy(bypassLowTargetSdk = it)) }
    IxToggle("自动授予权限", config.grantAllPermissions) { update(config.copy(grantAllPermissions = it)) }
    IxToggle("安装后删除源包", config.autoDelete) { update(config.copy(autoDelete = it)) }
    IxToggle("安装后执行 DexOpt", config.enableManualDexopt) { update(config.copy(enableManualDexopt = it)) }
    IxChoice("DexOpt 模式", InstallerXDexoptMode.entries, config.dexoptMode, { it.label }) { update(config.copy(dexoptMode = it)) }
}
