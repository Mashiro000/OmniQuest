package com.omniquest.app.installerx

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.omniquest.app.OmniQuestApplication
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.ui.openToolWindow
import com.omniquest.core.model.AdbConnectionState
import dev.questui.QuestActivityIndicator
import dev.questui.QuestProgressBar
import dev.questui.QuestPrompt
import dev.questui.QuestPromptAction
import dev.questui.QuestPromptRole
import dev.questui.QuestSegmentedControl
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape
import dev.questui.QuestTheme
import dev.questui.QuestToggle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.UUID

// Exact VisionOS palette shared with ShizukuScreen
private val IxTextPrimary = Color(0xF5FFFFFF)
private val IxTextSecondary = Color(0xA6FFFFFF)
private val IxTextTertiary = Color(0x73FFFFFF)
private val IxDivider = Color(0x12FFFFFF)
private val IxSidebarTint = Color(0x38000000)
private val IxTableSurface = Color(0x1F000000)
private val IxSidebarIconBlue = Color(0xFF0091FF)
private val IxGreen = Color(0xFF30D158)
private val IxAmber = Color(0xFFFFB340)
private val IxRed = Color(0xFFFF5A52)
private val IxBlue = Color(0xFF5AC8FA)
private val IxPurple = Color(0xFFBF5AF2)

internal val InstallerXFileExtensions = setOf("apk", "apks", "apkm", "xapk", "zip", "dm")

private enum class InstallerXSection(val label: String, val icon: ImageVector) {
    Overview("主页概览", Icons.Rounded.Home),
    Profiles("配置方案", Icons.Rounded.Tune),
    History("操作记录", Icons.Rounded.History),
    Settings("偏好设置", Icons.Rounded.Settings),
    Security("安全与黑名单", Icons.Rounded.Shield)
}

@Composable
internal fun InstallerXScreen(vm: OmniQuestViewModel) {
    val controller = vm.container.installerX
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val prefs by controller.store.preferences.collectAsState()
    val configs by controller.store.configs.collectAsState()
    val history by controller.store.history.collectAsState()
    val queue by controller.sessions.collectAsState()
    val shizuku by controller.shizuku.status.collectAsState()
    val adb by controller.gateway.connectionState.collectAsState()

    var section by rememberSaveable { mutableStateOf(InstallerXSection.Overview) }
    val pageState = rememberSaveableStateHolder()
    var message by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }

    var defaultStatus by remember(shizuku, refreshKey) {
        mutableStateOf(controller.executor.queryDefaultInstallerStatus())
    }
    var canInstallUnknown by remember(refreshKey) {
        mutableStateOf(context.packageManager.canRequestPackageInstalls())
    }
    var notificationEnabled by remember(refreshKey) {
        mutableStateOf(controller.canNotify())
    }

    LifecycleResumeEffect(controller) {
        controller.shizuku.refresh()
        refreshKey++
        onPauseOrDispose {}
    }

    var editingProfile by remember { mutableStateOf<InstallerXConfig?>(null) }
    var pendingDeleteProfileId by remember { mutableStateOf<String?>(null) }
    var confirmClearHistory by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) controller.launchInstallerWithUris(uris)
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationEnabled = controller.canNotify()
    }

    var localPath by rememberSaveable { mutableStateOf("") }
    var urlInput by rememberSaveable { mutableStateOf("") }
    var downloading by remember { mutableStateOf(false) }

    var historyQuery by rememberSaveable { mutableStateOf("") }
    var historyStatusFilter by rememberSaveable { mutableIntStateOf(0) } // 0 全部 1 成功 2 失败
    var historyOpFilter by rememberSaveable { mutableIntStateOf(0) } // 0 全部 1 安装/更新 2 卸载

    val filteredHistory = remember(history, historyQuery, historyStatusFilter, historyOpFilter) {
        val q = historyQuery.trim()
        history.filter { item ->
            val matchStatus = when (historyStatusFilter) {
                1 -> item.success
                2 -> !item.success
                else -> true
            }
            val matchOp = when (historyOpFilter) {
                1 -> item.operation != HistoryOperationType.UNINSTALL
                2 -> item.operation == HistoryOperationType.UNINSTALL
                else -> true
            }
            val matchQuery = q.isEmpty() ||
                item.appLabel.contains(q, true) ||
                item.packageName.contains(q, true) ||
                item.toVersion.orEmpty().contains(q, true) ||
                item.fromVersion.orEmpty().contains(q, true)
            matchStatus && matchOp && matchQuery
        }
    }

    QuestTheme {
        IxSplitPane(
            section = section,
            onSelectSection = {
                editingProfile = null
                section = it
            },
            badgeText = if (!prefs.enabled) "已关闭" else if (defaultStatus.isOmniQuestDefault) "默认安装器" else "已启用",
            badgeColor = if (!prefs.enabled) IxTextSecondary else IxGreen,
            profilesCount = configs.size,
            historyCount = history.size,
            blacklistCount = prefs.packageBlacklist.size + prefs.sharedUidBlacklist.size,
            message = message,
            onDismissMessage = { message = null },
            isRefreshing = busy || downloading,
            headerAction = when {
                section == InstallerXSection.Profiles && editingProfile == null -> {
                    {
                        IxCircleGlassButton("新建配置", onClick = {
                            editingProfile = InstallerXConfig(
                                name = "自定义配置 ${configs.size + 1}",
                                description = "按需自定义安装选项与作用域"
                            )
                        }) {
                            Icon(Icons.Rounded.Add, null, tint = IxTextPrimary, modifier = Modifier.size(20.dp))
                        }
                    }
                }
                section == InstallerXSection.Profiles && editingProfile != null -> {
                    {
                        IxCircleGlassButton("返回配置列表", onClick = { editingProfile = null }) {
                            Icon(Icons.Rounded.Close, null, tint = IxTextPrimary, modifier = Modifier.size(20.dp))
                        }
                    }
                }
                else -> {
                    {
                        IxCircleGlassButton("刷新", enabled = !busy && !downloading, onClick = {
                            controller.shizuku.refresh()
                            refreshKey++
                        }) {
                            if (busy || downloading) {
                                QuestActivityIndicator(size = 18.dp, animated = true)
                            } else {
                                Icon(Icons.Rounded.Refresh, null, tint = IxTextPrimary, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }
        ) {
            pageState.SaveableStateProvider(section.name) {
                when (section) {
                    InstallerXSection.Overview -> {
                        LazyColumn(
                            Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp),
                            verticalArrangement = Arrangement.spacedBy(28.dp)
                        ) {
                            item(key = "master_toggle") {
                                IxGroup("安装器开关") {
                                    IxToggleRow(
                                        title = "启用 InstallerX 安装器",
                                        subtitle = if (prefs.enabled) {
                                            "已开启 · 使用软件内置 Shizuku 处理 APK / APKS / APKM / XAPK 安装请求"
                                        } else {
                                            "默认关闭 · 开启后才会注册系统安装入口并接管安装包安装"
                                        },
                                        checked = prefs.enabled,
                                        showDivider = false
                                    ) { next ->
                                        busy = true
                                        message = null
                                        scope.launch {
                                            try {
                                                message = controller.setEnabled(next)
                                                defaultStatus = controller.executor.queryDefaultInstallerStatus()
                                            } catch (e: CancellationException) {
                                                throw e
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    }
                                }
                            }

                            item(key = "hero") {
                                IxHeroStatusCard(
                                    enabled = prefs.enabled,
                                    defaultStatus = defaultStatus,
                                    shizukuConnected = shizuku.connected,
                                    shizukuUid = shizuku.uid,
                                    shizukuApi = shizuku.api,
                                    busy = busy,
                                    onToggleLock = {
                                        busy = true
                                        message = null
                                        scope.launch {
                                            try {
                                                val res = controller.executor.setDefaultInstaller(!defaultStatus.isOmniQuestDefault)
                                                message = res.getOrElse { it.message ?: it.toString() }
                                                defaultStatus = controller.executor.queryDefaultInstallerStatus()
                                            } catch (e: CancellationException) {
                                                throw e
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    }
                                )
                            }

                            item(key = "quick_install") {
                                IxGroup("快速安装") {
                                    IxRow(
                                        icon = Icons.Rounded.FolderOpen,
                                        iconTint = IxBlue,
                                        title = "从系统文件选择器安装",
                                        subtitle = if (prefs.enabled) {
                                            "支持 APK、APKS、APKM、XAPK、ZIP 压缩包、DM 及多文件批量选择"
                                        } else {
                                            "请先打开上方「启用 InstallerX 安装器」开关"
                                        },
                                        showDivider = true,
                                        trailing = {
                                            IxGlassButton(
                                                label = "选择安装包",
                                                style = IxButtonStyle.Primary,
                                                icon = Icons.Rounded.InstallMobile,
                                                enabled = prefs.enabled,
                                                onClick = { picker.launch(arrayOf("*/*")) }
                                            )
                                        }
                                    )
                                    Column(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 20.dp, vertical = 14.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            QuestTextField(
                                                value = localPath,
                                                onValueChange = { localPath = it },
                                                label = "本地安装包路径，如 /sdcard/Download/app.apk",
                                                modifier = Modifier.weight(1f)
                                            )
                                            IxGlassButton(
                                                label = "打开路径",
                                                style = IxButtonStyle.Secondary,
                                                enabled = prefs.enabled && localPath.isNotBlank(),
                                                onClick = { controller.launchInstallerWithPaths(listOf(localPath.trim())) }
                                            )
                                        }
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            QuestTextField(
                                                value = urlInput,
                                                onValueChange = { urlInput = it },
                                                label = "输入直链 URL (https://...) 下载并安装",
                                                modifier = Modifier.weight(1f),
                                                leading = {
                                                    Icon(Icons.Rounded.Link, null, tint = IxTextSecondary, modifier = Modifier.size(18.dp))
                                                }
                                            )
                                            IxGlassButton(
                                                label = if (downloading) "下载中" else "下载安装",
                                                style = IxButtonStyle.Primary,
                                                icon = Icons.Rounded.Download,
                                                enabled = prefs.enabled && !downloading && (urlInput.startsWith("https://") || urlInput.startsWith("http://")),
                                                onClick = {
                                                    val source = urlInput.trim()
                                                    downloading = true
                                                    message = null
                                                    scope.launch {
                                                        try {
                                                            val file = withContext(Dispatchers.IO) {
                                                                val request = Request.Builder().url(source).build()
                                                                val directory = File(
                                                                    vm.getApplication<OmniQuestApplication>().cacheDir,
                                                                    "installerx_download/${UUID.randomUUID()}"
                                                                ).apply { mkdirs() }
                                                                try {
                                                                    vm.container.httpClient.newCall(request).execute().use { response ->
                                                                        check(response.isSuccessful) { "下载失败 · HTTP ${response.code}" }
                                                                        val name = request.url.pathSegments.lastOrNull().orEmpty()
                                                                            .substringAfterLast('/').substringAfterLast('\\')
                                                                        val ext = name.substringAfterLast('.', "").lowercase()
                                                                        val target = File(directory, if (ext in InstallerXFileExtensions) name else "download.apk")
                                                                        val body = checkNotNull(response.body) { "服务器未返回文件" }
                                                                        body.byteStream().use { input -> target.outputStream().use { input.copyTo(it) } }
                                                                        target
                                                                    }
                                                                } catch (failure: Exception) {
                                                                    directory.deleteRecursively()
                                                                    throw failure
                                                                }
                                                            }
                                                            urlInput = ""
                                                            controller.launchInstallerWithPaths(listOf(file.absolutePath))
                                                        } catch (cancelled: CancellationException) {
                                                            throw cancelled
                                                        } catch (failure: Exception) {
                                                            message = failure.message ?: failure.toString()
                                                        } finally {
                                                            downloading = false
                                                        }
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            item(key = "auth_env") {
                                IxGroup("运行环境") {
                                    IxRow(
                                        icon = Icons.Rounded.AdminPanelSettings,
                                        iconTint = if (shizuku.connected) IxGreen else IxAmber,
                                        title = "内置 Shizuku 服务",
                                        subtitle = if (shizuku.connected) {
                                            "已连接 · UID ${shizuku.uid ?: "-"} · API v${shizuku.api ?: "-"}，支持静默安装、全部标志位与默认安装器锁定"
                                        } else {
                                            "未启动 · 请先前往 Shizuku 启动内置服务"
                                        },
                                        showDivider = Build.VERSION.SDK_INT >= 33,
                                        trailing = {
                                            if (shizuku.connected) {
                                                IxStatusBadge("已就绪", IxGreen)
                                            } else {
                                                IxGlassButton("打开 Shizuku", IxButtonStyle.Secondary, onClick = {
                                                    openToolWindow(context, "shizuku")
                                                })
                                            }
                                        }
                                    )
                                    if (Build.VERSION.SDK_INT >= 33) {
                                        IxRow(
                                            icon = Icons.Rounded.NotificationsActive,
                                            iconTint = if (notificationEnabled) IxGreen else IxAmber,
                                            title = "后台安装通知权限",
                                            subtitle = if (notificationEnabled) "通知栏进度与静默后台安装已就绪" else "授予通知权限以在后台安装时显示进度",
                                            showDivider = false,
                                            trailing = {
                                                if (notificationEnabled) {
                                                    IxStatusBadge("已允许", IxGreen)
                                                } else {
                                                    IxGlassButton("授予权限", IxButtonStyle.Secondary, onClick = {
                                                        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                                    })
                                                }
                                            }
                                        )
                                    }
                                }
                            }

                            item(key = "active_queue") {
                                IxGroup("活跃安装会话 (${queue.size})") {
                                    if (queue.isEmpty()) {
                                        IxRow(
                                            icon = Icons.Rounded.Bolt,
                                            iconTint = IxTextSecondary,
                                            title = "当前没有活跃的安装会话",
                                            subtitle = "可在上方选择安装包，或在系统/文件管理器中点击 APK、APKS、XAPK 直接唤起安装窗",
                                            showDivider = false
                                        )
                                    } else {
                                        val entries = queue.values.toList()
                                        entries.forEachIndexed { idx, session ->
                                            key(session.analysis.sessionId) {
                                                val progress by session.progress.collectAsState()
                                                val result by session.result.collectAsState()
                                                Column(Modifier.fillMaxWidth()) {
                                                    IxRow(
                                                        icon = Icons.Rounded.InstallMobile,
                                                        iconTint = IxBlue,
                                                        title = session.analysis.sourceDisplayName,
                                                        subtitle = progress?.let { "${it.phase.label} · ${it.detail}" }
                                                            ?: when (result?.isSuccess) {
                                                                true -> "安装已完成"
                                                                false -> "安装失败 · 点击查看诊断与重试"
                                                                null -> "等待用户确认"
                                                            },
                                                        showDivider = false,
                                                        onClick = { controller.openSession(session) },
                                                        trailing = {
                                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                                IxGlassButton("打开", IxButtonStyle.Secondary, onClick = {
                                                                    controller.openSession(session)
                                                                })
                                                                if (progress == null) {
                                                                    IxGlassButton("移除", IxButtonStyle.Destructive, onClick = {
                                                                        controller.discard(session)
                                                                    })
                                                                }
                                                            }
                                                        }
                                                    )
                                                    progress?.let { p ->
                                                        Box(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp)) {
                                                            QuestProgressBar(p.fraction.coerceIn(0f, 1f), Modifier.fillMaxWidth())
                                                        }
                                                    }
                                                    if (idx < entries.lastIndex) {
                                                        HorizontalDivider(
                                                            Modifier.padding(start = 20.dp),
                                                            thickness = 1.dp,
                                                            color = IxDivider
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    InstallerXSection.Profiles -> {
                        val draft = editingProfile
                        if (draft == null) {
                            LazyColumn(
                                Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp),
                                verticalArrangement = Arrangement.spacedBy(20.dp)
                            ) {
                                item(key = "profiles_tip") {
                                    IxGroup("配置方案说明") {
                                        IxRow(
                                            icon = Icons.Rounded.Tune,
                                            iconTint = IxBlue,
                                            title = "按来源自动匹配安装策略",
                                            subtitle = "每个配置方案均可独立设定授权方式、安装模式、安装者伪装、全部标志位、DexOpt 及生效的发起方包名。",
                                            trailing = {
                                                IxGlassButton("新建方案", IxButtonStyle.Primary, icon = Icons.Rounded.Add, onClick = {
                                                    editingProfile = InstallerXConfig(
                                                        name = "自定义配置 ${configs.size + 1}",
                                                        description = "按需自定义安装选项与作用域"
                                                    )
                                                })
                                            }
                                        )
                                    }
                                }
                                items(configs, key = { it.id }) { profile ->
                                    val isDefault = profile.id == prefs.defaultConfigId
                                    IxProfileCard(
                                        profile = profile,
                                        isDefault = isDefault,
                                        onEdit = { editingProfile = profile },
                                        onDuplicate = {
                                            editingProfile = profile.copy(
                                                id = UUID.randomUUID().toString(),
                                                name = "${profile.name} 副本",
                                                isDefault = false
                                            )
                                        },
                                        onSetDefault = {
                                            controller.store.setDefaultConfig(profile.id)
                                            message = "已将「${profile.name}」设为默认配置"
                                        },
                                        onDelete = { pendingDeleteProfileId = profile.id }
                                    )
                                }
                            }
                        } else {
                            BackHandler { editingProfile = null }
                            IxProfileEditorPane(
                                initial = draft,
                                onCancel = { editingProfile = null },
                                onSave = { updated ->
                                    controller.store.upsertConfig(updated.copy(name = updated.name.trim()))
                                    editingProfile = null
                                    message = "配置方案「${updated.name.trim()}」已保存"
                                }
                            )
                        }
                    }

                    InstallerXSection.History -> {
                        LazyColumn(
                            Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp),
                            verticalArrangement = Arrangement.spacedBy(20.dp)
                        ) {
                            item(key = "history_filters") {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        QuestTextField(
                                            value = historyQuery,
                                            onValueChange = { historyQuery = it },
                                            label = "搜索应用名、包名或版本号",
                                            modifier = Modifier.weight(1f),
                                            shape = QuestTextFieldShape.Pill,
                                            leading = {
                                                Icon(Icons.Rounded.Search, null, tint = IxTextSecondary, modifier = Modifier.size(18.dp))
                                            }
                                        )
                                        IxGlassButton(
                                            label = "清空记录",
                                            style = IxButtonStyle.Destructive,
                                            icon = Icons.Rounded.Delete,
                                            enabled = history.isNotEmpty(),
                                            onClick = { confirmClearHistory = true }
                                        )
                                    }
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        QuestSegmentedControl(
                                            labels = listOf("全部", "成功", "失败"),
                                            selected = historyStatusFilter,
                                            onSelect = { historyStatusFilter = it },
                                            modifier = Modifier.weight(1f)
                                        )
                                        QuestSegmentedControl(
                                            labels = listOf("全部操作", "安装 / 更新", "卸载"),
                                            selected = historyOpFilter,
                                            onSelect = { historyOpFilter = it },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }

                            if (filteredHistory.isEmpty()) {
                                item(key = "history_empty") {
                                    IxGroup("记录列表") {
                                        IxRow(
                                            icon = Icons.Rounded.History,
                                            iconTint = IxTextSecondary,
                                            title = if (history.isEmpty()) "暂无安装或卸载记录" else "没有符合筛选条件的记录",
                                            subtitle = "每次通过 InstallerX 执行的安装、升级、降级或卸载都会持久化记录在此"
                                        )
                                    }
                                }
                            } else {
                                items(filteredHistory, key = { it.id }) { item ->
                                    IxHistoryCard(
                                        item = item,
                                        onOpen = { controller.openApp(item.packageName) },
                                        onUninstall = { controller.launchUninstaller(item.packageName) }
                                    )
                                }
                            }
                        }
                    }

                    InstallerXSection.Settings -> {
                        LazyColumn(
                            Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp),
                            verticalArrangement = Arrangement.spacedBy(28.dp)
                        ) {
                            item(key = "global_defaults") {
                                IxGroup("全局默认策略") {
                                    IxChoiceRow(
                                        title = "默认安装模式",
                                        subtitle = "决定从外部点击 APK 或通过文件管理器拉起时的交互方式",
                                        options = InstallerXInstallMode.entries.filter { it != InstallerXInstallMode.GLOBAL },
                                        selected = prefs.defaultInstallMode,
                                        labelOf = { it.label },
                                        showDivider = true,
                                        onSelect = { v -> controller.store.updatePreferences { it.copy(defaultInstallMode = v) } }
                                    )
                                    IxChoiceRow(
                                        title = "安装弹窗样式",
                                        subtitle = "Quest 系统风格使用系统组件独立弹窗，visionOS 风格使用 visionOS 玻璃组件库，另支持原版 Material 3 与 Miuix",
                                        options = InstallerXWindowStyle.entries,
                                        selected = prefs.windowStyle,
                                        labelOf = { it.label },
                                        showDivider = false,
                                        onSelect = { v -> controller.store.updatePreferences { it.copy(windowStyle = v) } }
                                    )
                                }
                            }

                            item(key = "dialog_behavior") {
                                IxGroup("弹窗与交互行为") {
                                    IxToggleRow(
                                        title = "启用后台安装通知",
                                        subtitle = "在通知栏展示后台安装进度与结果",
                                        checked = prefs.enableNotifications,
                                        showDivider = true
                                    ) { v -> controller.store.updatePreferences { it.copy(enableNotifications = v) } }
                                    IxToggleRow(
                                        title = "显示权限变化对比",
                                        subtitle = "在确认弹窗中高亮展示待安装版本新增的权限",
                                        checked = prefs.showPermissionsDiff,
                                        showDivider = true
                                    ) { v -> controller.store.updatePreferences { it.copy(showPermissionsDiff = v) } }
                                    IxToggleRow(
                                        title = "显示版本与 SDK 对比",
                                        subtitle = "展示升级/降级差异及 minSdk / targetSdk 信息",
                                        checked = prefs.showVersionAndSdkDiff,
                                        showDivider = true
                                    ) { v -> controller.store.updatePreferences { it.copy(showVersionAndSdkDiff = v) } }
                                    IxToggleRow(
                                        title = "安装成功后显示「打开应用」按钮",
                                        subtitle = "安装完成界面提供快捷启动入口",
                                        checked = prefs.showOpenButtonAfterInstall,
                                        showDivider = true
                                    ) { v -> controller.store.updatePreferences { it.copy(showOpenButtonAfterInstall = v) } }
                                    IxChoiceRow(
                                        title = "安装成功后自动关闭延迟",
                                        subtitle = "0 秒表示保持结果窗开启直到手动关闭",
                                        options = listOf(0, 3, 5, 10),
                                        selected = prefs.autoCloseAfterSuccessSeconds,
                                        labelOf = { if (it == 0) "不自动关闭" else "${it} 秒" },
                                        showDivider = false,
                                        onSelect = { v -> controller.store.updatePreferences { it.copy(autoCloseAfterSuccessSeconds = v) } }
                                    )
                                }
                            }

                            item(key = "uninstall_defaults") {
                                IxGroup("卸载默认选项") {
                                    IxToggleRow(
                                        title = "卸载时默认保留应用数据 (-k)",
                                        subtitle = "保留应用目录与缓存数据，便于后续重装恢复",
                                        checked = prefs.uninstallKeepData,
                                        showDivider = true
                                    ) { v -> controller.store.updatePreferences { it.copy(uninstallKeepData = v) } }
                                    IxToggleRow(
                                        title = "默认为所有用户卸载",
                                        subtitle = "多用户模式下同时从设备所有用户移除",
                                        checked = prefs.uninstallAllUsers,
                                        showDivider = false
                                    ) { v -> controller.store.updatePreferences { it.copy(uninstallAllUsers = v) } }
                                }
                            }
                        }
                    }

                    InstallerXSection.Security -> {
                        LazyColumn(
                            Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp),
                            verticalArrangement = Arrangement.spacedBy(28.dp)
                        ) {
                            item(key = "sig_security") {
                                IxGroup("签名校验") {
                                    IxToggleRow(
                                        title = "校验安装包 SHA-256 签名并与已安装版本对比",
                                        subtitle = "检测签名冲突并提供一键卸载旧版重装建议",
                                        checked = prefs.verifySignature,
                                        showDivider = false
                                    ) { v -> controller.store.updatePreferences { it.copy(verifySignature = v) } }
                                }
                            }
                            item(key = "pkg_blacklist") {
                                IxGroup("包名黑名单 (${prefs.packageBlacklist.size})") {
                                    IxStringListEditor(
                                        placeholder = "输入要拦截的包名，如 com.example.adware",
                                        items = prefs.packageBlacklist,
                                        emptyHint = "暂未添加包名黑名单",
                                        onUpdate = { list -> controller.store.updatePreferences { it.copy(packageBlacklist = list) } }
                                    )
                                }
                            }
                            item(key = "uid_blacklist") {
                                IxGroup("SharedUID 黑名单 (${prefs.sharedUidBlacklist.size})") {
                                    IxStringListEditor(
                                        placeholder = "输入要拦截的 android:sharedUserId",
                                        items = prefs.sharedUidBlacklist,
                                        emptyHint = "暂未添加 SharedUID 黑名单",
                                        onUpdate = { list -> controller.store.updatePreferences { it.copy(sharedUidBlacklist = list) } }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDeleteProfileId?.let { id ->
        IxConfirmDialog(
            title = "删除配置方案？",
            message = "删除后无法恢复，绑定该方案的发起方将回退到默认配置。",
            onDismiss = { pendingDeleteProfileId = null },
            onConfirm = {
                controller.store.deleteConfig(id)
                pendingDeleteProfileId = null
                message = "配置方案已删除"
            }
        )
    }

    if (confirmClearHistory) {
        IxConfirmDialog(
            title = "清空全部操作记录？",
            message = "将清除所有安装、升级、降级与卸载历史记录，此操作不可撤销。",
            onDismiss = { confirmClearHistory = false },
            onConfirm = {
                controller.store.clearHistory()
                confirmClearHistory = false
                message = "操作记录已清空"
            }
        )
    }
}

// =============================================================================
// VisionOS Split-Pane Shell (identical geometry & tokens to ShizukuScreen)
// =============================================================================

@Composable
private fun IxSplitPane(
    section: InstallerXSection,
    onSelectSection: (InstallerXSection) -> Unit,
    badgeText: String,
    badgeColor: Color,
    profilesCount: Int,
    historyCount: Int,
    blacklistCount: Int,
    message: String?,
    onDismissMessage: () -> Unit,
    isRefreshing: Boolean,
    headerAction: (@Composable () -> Unit)?,
    content: @Composable () -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < 720.dp
        val tableInset = if (maxWidth >= 960.dp) 36.dp else if (compact) 16.dp else 24.dp
        var showCompactDetail by rememberSaveable { mutableStateOf(false) }

        BackHandler(enabled = compact && showCompactDetail) {
            showCompactDetail = false
        }

        Row(Modifier.fillMaxSize()) {
            if (!compact || !showCompactDetail) {
                val sidebarModifier = if (compact) Modifier.fillMaxWidth() else Modifier.width(268.dp)
                Column(
                    sidebarModifier
                        .fillMaxHeight()
                        .background(IxSidebarTint)
                        .verticalScroll(rememberScrollState())
                        .selectableGroup()
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(84.dp)
                            .padding(horizontal = 24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "InstallerX",
                            color = IxTextPrimary,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold
                        )
                        IxStatusBadge(text = badgeText, color = badgeColor)
                    }

                    InstallerXSection.entries.take(3).forEach { entry ->
                        val count = when (entry) {
                            InstallerXSection.Profiles -> profilesCount.takeIf { it > 0 }?.toString()
                            InstallerXSection.History -> historyCount.takeIf { it > 0 }?.toString()
                            else -> null
                        }
                        IxSidebarItem(
                            label = entry.label,
                            icon = entry.icon,
                            selected = section == entry,
                            count = count,
                            onClick = {
                                onSelectSection(entry)
                                showCompactDetail = true
                            }
                        )
                    }

                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(60.dp)
                            .padding(horizontal = 24.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "设置与安全",
                            color = IxTextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    InstallerXSection.entries.drop(3).forEach { entry ->
                        val count = if (entry == InstallerXSection.Security && blacklistCount > 0) {
                            blacklistCount.toString()
                        } else null
                        IxSidebarItem(
                            label = entry.label,
                            icon = entry.icon,
                            selected = section == entry,
                            count = count,
                            onClick = {
                                onSelectSection(entry)
                                showCompactDetail = true
                            }
                        )
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }

            if (!compact || showCompactDetail) {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(92.dp)
                            .padding(horizontal = 24.dp)
                    ) {
                        if (compact) {
                            Row(
                                Modifier.align(Alignment.CenterStart),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IxCircleGlassButton("返回", onClick = { showCompactDetail = false }) {
                                    Icon(
                                        Icons.Rounded.ArrowBackIosNew,
                                        contentDescription = null,
                                        tint = IxTextPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            section.label,
                            Modifier.align(Alignment.Center),
                            color = IxTextPrimary,
                            fontSize = 28.sp,
                            lineHeight = 34.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (headerAction != null) {
                            Row(
                                Modifier.align(Alignment.CenterEnd),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                headerAction()
                            }
                        }
                    }

                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = tableInset)
                    ) {
                        AnimatedVisibility(
                            visible = message != null,
                            enter = fadeIn(),
                            exit = fadeOut()
                        ) {
                            message?.let { text ->
                                IxMessageBanner(
                                    text = text,
                                    onDismiss = onDismissMessage,
                                    modifier = Modifier.padding(bottom = 16.dp)
                                )
                            }
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            content()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IxHeroStatusCard(
    enabled: Boolean,
    defaultStatus: DefaultInstallerStatus,
    shizukuConnected: Boolean,
    shizukuUid: Int?,
    shizukuApi: Int?,
    busy: Boolean,
    onToggleLock: () -> Unit
) {
    val accent = when {
        busy -> IxAmber
        !enabled -> IxTextSecondary
        defaultStatus.isOmniQuestDefault -> IxGreen
        shizukuConnected -> IxBlue
        else -> IxTextSecondary
    }
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(IxTableSurface)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                if (busy) {
                    QuestActivityIndicator(size = 24.dp, animated = true)
                } else {
                    Icon(
                        imageVector = if (enabled && defaultStatus.isOmniQuestDefault) Icons.Rounded.VerifiedUser else Icons.Rounded.InstallMobile,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        when {
                            !enabled -> "InstallerX 未启用"
                            defaultStatus.isOmniQuestDefault -> "已锁定为默认安装器"
                            else -> "InstallerX 已就绪"
                        },
                        color = IxTextPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    IxStatusBadge(
                        text = if (shizukuConnected) "内置 Shizuku 已连" else "内置 Shizuku 未启动",
                        color = if (shizukuConnected) IxGreen else IxAmber
                    )
                }
                val handlerDesc = listOfNotNull(defaultStatus.currentHandlerLabel, defaultStatus.currentHandlerPackage)
                    .distinct().joinToString(" · ").ifBlank { "系统未指定默认处理程序" }
                Text(
                    buildString {
                        append("当前默认处理者：$handlerDesc")
                        if (shizukuConnected) {
                            append(" · UID ${shizukuUid ?: "-"}")
                            shizukuApi?.let { append(" (API v$it)") }
                        }
                    },
                    color = IxTextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }
            IxGlassButton(
                label = if (defaultStatus.isOmniQuestDefault) "取消锁定" else "锁定默认",
                style = if (defaultStatus.isOmniQuestDefault) IxButtonStyle.Secondary else IxButtonStyle.Primary,
                icon = if (defaultStatus.isOmniQuestDefault) Icons.Rounded.LockOpen else Icons.Rounded.Lock,
                enabled = enabled && defaultStatus.canLockWithCurrentPrivilege && !busy,
                onClick = onToggleLock
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IxProfileCard(
    profile: InstallerXConfig,
    isDefault: Boolean,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onSetDefault: () -> Unit,
    onDelete: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(IxTableSurface)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background((if (isDefault) IxGreen else IxBlue).copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (isDefault) Icons.Rounded.Star else Icons.Rounded.Tune,
                    null,
                    tint = if (isDefault) IxGreen else IxBlue,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(profile.name, color = IxTextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    if (isDefault) IxStatusBadge("默认方案", IxGreen)
                    if (profile.callerPackages.isNotEmpty()) {
                        IxStatusBadge("${profile.callerPackages.size} 个绑定来源", IxPurple)
                    }
                }
                if (profile.description.isNotBlank()) {
                    Text(profile.description, color = IxTextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
                }
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IxTagChip("模式：${profile.installMode.label}")
            if (profile.allowDowngrade) IxTagChip("允许降级 -d")
            if (profile.allowTestOnly) IxTagChip("测试包 -t")
            if (profile.grantAllPermissions) IxTagChip("自动授全权 -g")
            if (profile.bypassLowTargetSdk) IxTagChip("绕过低 SDK")
            if (profile.enableManualDexopt) IxTagChip("DexOpt: ${profile.dexoptMode.compilerFilter}")
            if (profile.autoDelete) IxTagChip("装后删包")
        }

        HorizontalDivider(thickness = 1.dp, color = IxDivider)

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IxGlassButton("编辑配置", IxButtonStyle.Primary, icon = Icons.Rounded.Edit, onClick = onEdit)
            IxGlassButton("复制", IxButtonStyle.Secondary, icon = Icons.Rounded.ContentCopy, onClick = onDuplicate)
            if (!isDefault) {
                IxGlassButton("设为默认", IxButtonStyle.Secondary, icon = Icons.Rounded.Star, onClick = onSetDefault)
            }
            if (profile.id != "default") {
                IxGlassButton("删除", IxButtonStyle.Destructive, icon = Icons.Rounded.Delete, onClick = onDelete)
            }
        }
    }
}

@Composable
private fun IxProfileEditorPane(
    initial: InstallerXConfig,
    onCancel: () -> Unit,
    onSave: (InstallerXConfig) -> Unit
) {
    var cfg by remember(initial.id) { mutableStateOf(initial) }
    var targetUserText by remember(initial.id) { mutableStateOf(initial.targetUserId.toString()) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        item(key = "edit_basic") {
            IxGroup("基本信息") {
                Column(
                    Modifier.fillMaxWidth().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    QuestTextField(cfg.name, { cfg = cfg.copy(name = it) }, "配置方案名称", modifier = Modifier.fillMaxWidth())
                    QuestTextField(cfg.description, { cfg = cfg.copy(description = it) }, "方案说明（可选）", modifier = Modifier.fillMaxWidth())
                }
            }
        }

        item(key = "edit_mode") {
            IxGroup("安装模式与安装者") {
                IxChoiceRow(
                    title = "安装模式",
                    subtitle = cfg.installMode.summary,
                    options = InstallerXInstallMode.entries,
                    selected = cfg.installMode,
                    labelOf = { it.label },
                    showDivider = true,
                    onSelect = { cfg = cfg.copy(installMode = it) }
                )
                IxChoiceRow(
                    title = "声明安装者身份",
                    subtitle = "部分系统应用更新或商店校验需要指定安装者包名",
                    options = InstallerXInstallerMode.entries,
                    selected = cfg.installerMode,
                    labelOf = { it.label },
                    showDivider = cfg.installerMode == InstallerXInstallerMode.CUSTOM,
                    onSelect = { cfg = cfg.copy(installerMode = it) }
                )
                if (cfg.installerMode == InstallerXInstallerMode.CUSTOM) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                        QuestTextField(
                            cfg.customInstaller,
                            { cfg = cfg.copy(customInstaller = it) },
                            "自定义安装者包名（如 com.android.shell）",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        item(key = "edit_flags") {
            IxGroup("Android 安装标志位") {
                IxToggleRow("覆盖替换已安装应用 (-r)", "允许更新覆盖同包名应用", cfg.replaceExisting, true) { cfg = cfg.copy(replaceExisting = it) }
                IxToggleRow("允许版本降级 (-d)", "允许安装版本号更低的 APK（需特权通道）", cfg.allowDowngrade, true) { cfg = cfg.copy(allowDowngrade = it) }
                IxToggleRow("允许测试包 (-t)", "允许安装带 android:testOnly=\"true\" 的包", cfg.allowTestOnly, true) { cfg = cfg.copy(allowTestOnly = it) }
                IxToggleRow("绕过低 Target SDK 限制", "Android 14+ 绕过过旧 targetSdk 拦截", cfg.bypassLowTargetSdk, true) { cfg = cfg.copy(bypassLowTargetSdk = it) }
                IxToggleRow("自动授予所有运行时权限 (-g)", "安装后自动授予全部请求的危险权限", cfg.grantAllPermissions, true) { cfg = cfg.copy(grantAllPermissions = it) }
                IxToggleRow("为所有用户安装", "在设备全部用户空间中安装此应用", cfg.forAllUsers, true) { cfg = cfg.copy(forAllUsers = it) }
                IxToggleRow("安装时保留运行中的应用", "添加 INSTALL_DONT_KILL_APP 标志", cfg.dontKillApp, true) { cfg = cfg.copy(dontKillApp = it) }
                IxToggleRow("请求更新所有权", "Android 14+ 声明本安装器为更新所有者", cfg.requestUpdateOwnership, true) { cfg = cfg.copy(requestUpdateOwnership = it) }
                IxToggleRow("强制允许查询", "添加 INSTALL_FORCE_QUERYABLE 标志", cfg.forceQueryable, true) { cfg = cfg.copy(forceQueryable = it) }
                IxToggleRow("允许免用户交互更新", "Android 12+ 使用 USER_ACTION_NOT_REQUIRED", cfg.allowInstallWithoutUserAction, true) { cfg = cfg.copy(allowInstallWithoutUserAction = it) }
                IxToggleRow("指定目标用户 ID", "将应用安装到自定义多用户 ID", cfg.enableCustomizeUser, cfg.enableCustomizeUser) { cfg = cfg.copy(enableCustomizeUser = it) }
                if (cfg.enableCustomizeUser) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                        QuestTextField(
                            value = targetUserText,
                            onValueChange = { s ->
                                if (s.all(Char::isDigit)) {
                                    targetUserText = s
                                    cfg = cfg.copy(targetUserId = s.toIntOrNull() ?: 0)
                                }
                            },
                            label = "用户 ID（主用户通常为 0）",
                            modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                    }
                }
            }
        }

        item(key = "edit_source_post") {
            IxGroup("来源元数据与安装后动作") {
                IxChoiceRow(
                    title = "软件包来源 (PackageSource)",
                    options = InstallerXPackageSource.entries,
                    selected = cfg.packageSource,
                    labelOf = { it.label },
                    showDivider = true,
                    onSelect = { cfg = cfg.copy(packageSource = it) }
                )
                IxChoiceRow(
                    title = "安装原因 (InstallReason)",
                    options = InstallerXInstallReason.entries,
                    selected = cfg.installReason,
                    labelOf = { it.label },
                    showDivider = true,
                    onSelect = { cfg = cfg.copy(installReason = it) }
                )
                IxToggleRow("安装后执行手动 DexOpt", "安装完成后调用 cmd package compile 优化启动性能", cfg.enableManualDexopt, true) {
                    cfg = cfg.copy(enableManualDexopt = it)
                }
                if (cfg.enableManualDexopt) {
                    IxChoiceRow(
                        title = "DexOpt 编译模式",
                        options = InstallerXDexoptMode.entries.filter { it != InstallerXDexoptMode.NONE },
                        selected = if (cfg.dexoptMode == InstallerXDexoptMode.NONE) InstallerXDexoptMode.SPEED_PROFILE else cfg.dexoptMode,
                        labelOf = { it.label },
                        showDivider = true,
                        onSelect = { cfg = cfg.copy(dexoptMode = it) }
                    )
                    IxToggleRow("强制重新编译 (-f)", "忽略已有编译产物强制重新编译", cfg.forceDexopt, true) {
                        cfg = cfg.copy(forceDexopt = it)
                    }
                }
                IxToggleRow("安装成功后自动删除源 APK", "仅在可直接访问源文件路径时生效", cfg.autoDelete, true) { cfg = cfg.copy(autoDelete = it) }
                IxToggleRow("安装成功后自动删除压缩包", "对 APKS / APKM / XAPK / ZIP 生效", cfg.autoDeleteZip, true) { cfg = cfg.copy(autoDeleteZip = it) }
                IxToggleRow("默认全选所有分包", "关闭时将按 Quest 架构、DPI 与语言自动选择最优分包", cfg.splitChooseAll, false) { cfg = cfg.copy(splitChooseAll = it) }
            }
        }

        item(key = "edit_security") {
            IxGroup("签名门禁策略") {
                IxChoiceRow(
                    title = "签名不匹配时",
                    options = SignaturePolicy.entries,
                    selected = cfg.signatureMismatchPolicy,
                    labelOf = { it.label },
                    showDivider = true,
                    onSelect = { cfg = cfg.copy(signatureMismatchPolicy = it) }
                )
                IxChoiceRow(
                    title = "无法读取签名时",
                    options = SignaturePolicy.entries,
                    selected = cfg.unknownSignaturePolicy,
                    labelOf = { it.label },
                    showDivider = false,
                    onSelect = { cfg = cfg.copy(unknownSignaturePolicy = it) }
                )
            }
        }

        item(key = "edit_scope") {
            IxGroup("发起方作用域绑定 (${cfg.callerPackages.size})") {
                IxStringListEditor(
                    placeholder = "输入发起方应用包名（如浏览器、下载器包名）",
                    items = cfg.callerPackages,
                    emptyHint = "未绑定特定发起方包名；可通过「设为默认」对全部请求生效",
                    onUpdate = { cfg = cfg.copy(callerPackages = it) }
                )
            }
        }

        item(key = "edit_actions") {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)
            ) {
                IxGlassButton("取消", IxButtonStyle.Secondary, onClick = onCancel)
                IxGlassButton(
                    label = "保存配置方案",
                    style = IxButtonStyle.Primary,
                    enabled = cfg.name.isNotBlank(),
                    onClick = { onSave(cfg) }
                )
            }
        }
    }
}

@Composable
private fun IxHistoryCard(
    item: InstallerXHistoryItem,
    onOpen: () -> Unit,
    onUninstall: () -> Unit
) {
    var expanded by remember(item.id) { mutableStateOf(false) }
    val timeText = remember(item.timestampMs) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(item.timestampMs))
    }
    val versionLine = listOfNotNull(item.fromVersion, item.toVersion).joinToString(" → ")

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(IxTableSurface)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background((if (item.success) IxGreen else IxRed).copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (item.success) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                    null,
                    tint = if (item.success) IxGreen else IxRed,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(item.appLabel, color = IxTextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    IxStatusBadge(item.operation.label, if (item.operation == HistoryOperationType.UNINSTALL) IxAmber else IxBlue)
                    IxStatusBadge(if (item.success) "成功" else "失败", if (item.success) IxGreen else IxRed)
                }
                Text(
                    "${item.packageName}${if (versionLine.isNotBlank()) " · $versionLine" else ""}",
                    color = IxTextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${item.formatLabel} · $timeText",
                    color = IxTextTertiary,
                    fontSize = 12.sp
                )
            }
        }

        item.errorSummary?.let { summary ->
            Text(summary, color = Color(0xFFFF8A80), fontSize = 13.sp, lineHeight = 18.sp)
        }

        if (expanded && !item.rawError.isNullOrBlank()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.35f))
                    .padding(12.dp)
            ) {
                Text(
                    item.rawError,
                    color = IxTextSecondary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (item.operation != HistoryOperationType.UNINSTALL) {
                IxGlassButton("打开应用", IxButtonStyle.Secondary, icon = Icons.Rounded.OpenInNew, onClick = onOpen)
                IxGlassButton("卸载", IxButtonStyle.Destructive, icon = Icons.Rounded.Delete, onClick = onUninstall)
            }
            if (!item.rawError.isNullOrBlank()) {
                IxGlassButton(if (expanded) "收起日志" else "错误日志", IxButtonStyle.Secondary, onClick = { expanded = !expanded })
            }
        }
    }
}

// =============================================================================
// Shared VisionOS Primitives (matching ShizukuScreen 1:1)
// =============================================================================

@Composable
private fun IxSidebarItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    count: String?,
    onClick: () -> Unit
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val bg by animateColorAsState(
        when {
            selected -> Color.White.copy(alpha = 0.12f)
            hovered || focused -> Color.White.copy(alpha = 0.07f)
            else -> Color.Transparent
        },
        label = "IxSidebarItemBg"
    )
    Row(
        Modifier
            .fillMaxWidth()
            .height(60.dp)
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(CircleShape)
            .background(bg)
            .selectable(
                selected = selected,
                interactionSource = interactions,
                indication = null,
                role = Role.Tab,
                onClick = onClick
            )
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, null, tint = IxSidebarIconBlue, modifier = Modifier.size(22.dp))
        Text(
            label,
            Modifier.weight(1f),
            color = IxTextPrimary,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        count?.let { Text(it, color = IxTextSecondary, fontSize = 15.sp) }
    }
}

@Composable
private fun IxGroup(title: String, content: @Composable () -> Unit) {
    Column {
        Box(
            Modifier.height(36.dp).padding(start = 20.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(title, color = IxTextPrimary, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        }
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(IxTableSurface)
        ) {
            content()
        }
    }
}

@Composable
private fun IxRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = IxTextPrimary,
    showDivider: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val pressed by interactions.collectIsPressedAsState()
    val bg by animateColorAsState(
        when {
            onClick == null -> Color.Transparent
            pressed -> Color.White.copy(alpha = 0.14f)
            hovered || focused -> Color.White.copy(alpha = 0.09f)
            else -> Color.Transparent
        },
        label = "IxRowBg"
    )
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .background(bg)
                .then(
                    if (onClick != null) {
                        Modifier.clickable(
                            interactionSource = interactions,
                            indication = null,
                            role = Role.Button,
                            onClick = onClick
                        )
                    } else Modifier
                )
                .padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (icon != null) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(iconTint.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, null, tint = iconTint, modifier = Modifier.size(20.dp))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, color = IxTextPrimary, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                if (subtitle != null) {
                    Text(subtitle, color = IxTextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
                }
            }
            if (trailing != null) trailing()
        }
        if (showDivider) {
            HorizontalDivider(Modifier.padding(start = 20.dp), thickness = 1.dp, color = IxDivider)
        }
    }
}

@Composable
private fun IxToggleRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    showDivider: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    IxRow(
        title = title,
        subtitle = subtitle,
        showDivider = showDivider,
        onClick = { onCheckedChange(!checked) },
        trailing = { QuestToggle(checked = checked, onCheckedChange = onCheckedChange) }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> IxChoiceRow(
    title: String,
    subtitle: String? = null,
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    showDivider: Boolean,
    onSelect: (T) -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, color = IxTextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                if (subtitle != null) {
                    Text(subtitle, color = IxTextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                options.forEach { opt ->
                    val active = opt == selected
                    val interactions = remember { MutableInteractionSource() }
                    val hovered by interactions.collectIsHoveredAsState()
                    val bg by animateColorAsState(
                        when {
                            active -> IxSidebarIconBlue.copy(alpha = 0.85f)
                            hovered -> Color.White.copy(alpha = 0.18f)
                            else -> Color.White.copy(alpha = 0.10f)
                        },
                        label = "IxChoiceChipBg"
                    )
                    Box(
                        Modifier
                            .heightIn(min = 38.dp)
                            .clip(CircleShape)
                            .background(bg)
                            .clickable(
                                interactionSource = interactions,
                                indication = null,
                                role = Role.RadioButton,
                                onClick = { onSelect(opt) }
                            )
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            labelOf(opt),
                            color = IxTextPrimary,
                            fontSize = 13.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                        )
                    }
                }
            }
        }
        if (showDivider) {
            HorizontalDivider(Modifier.padding(start = 20.dp), thickness = 1.dp, color = IxDivider)
        }
    }
}

@Composable
private fun IxStringListEditor(
    placeholder: String,
    items: List<String>,
    emptyHint: String,
    onUpdate: (List<String>) -> Unit
) {
    var input by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            QuestTextField(input, { input = it }, placeholder, modifier = Modifier.weight(1f))
            IxGlassButton(
                label = "添加",
                style = IxButtonStyle.Primary,
                icon = Icons.Rounded.Add,
                enabled = input.isNotBlank(),
                onClick = {
                    val trimmed = input.trim()
                    if (trimmed.isNotEmpty()) {
                        onUpdate((items + trimmed).distinct())
                        input = ""
                    }
                }
            )
        }
        if (items.isEmpty()) {
            HorizontalDivider(Modifier.padding(start = 20.dp), thickness = 1.dp, color = IxDivider)
            IxRow(title = emptyHint, icon = Icons.Rounded.Block, iconTint = IxTextSecondary)
        } else {
            items.forEachIndexed { idx, entry ->
                HorizontalDivider(Modifier.padding(start = 20.dp), thickness = 1.dp, color = IxDivider)
                IxRow(
                    title = entry,
                    icon = Icons.Rounded.Android,
                    iconTint = IxTextSecondary,
                    showDivider = false,
                    trailing = {
                        IxGlassButton("移除", IxButtonStyle.Destructive, onClick = { onUpdate(items - entry) })
                    }
                )
            }
        }
    }
}

@Composable
private fun IxMessageBanner(text: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.11f))
            .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(Icons.Rounded.Info, null, tint = IxBlue, modifier = Modifier.size(18.dp))
        Text(text, color = IxTextPrimary, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f))
        Box(
            Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Close, "关闭提示", tint = IxTextSecondary, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun IxStatusBadge(text: String, color: Color) {
    Row(
        Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.18f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Text(
            text,
            color = if (color == IxTextSecondary) IxTextSecondary else color,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun IxTagChip(text: String) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.10f))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(text, color = IxTextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

private enum class IxButtonStyle { Primary, Secondary, Destructive }

@Composable
private fun IxGlassButton(
    label: String,
    style: IxButtonStyle,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val pressed by interactions.collectIsPressedAsState()

    val baseBg = when (style) {
        IxButtonStyle.Primary -> Color.White.copy(alpha = 0.22f)
        IxButtonStyle.Secondary -> Color.White.copy(alpha = 0.12f)
        IxButtonStyle.Destructive -> IxRed.copy(alpha = 0.22f)
    }
    val hoverBg = when (style) {
        IxButtonStyle.Primary -> Color.White.copy(alpha = 0.30f)
        IxButtonStyle.Secondary -> Color.White.copy(alpha = 0.20f)
        IxButtonStyle.Destructive -> IxRed.copy(alpha = 0.32f)
    }
    val pressBg = when (style) {
        IxButtonStyle.Primary -> Color.White.copy(alpha = 0.38f)
        IxButtonStyle.Secondary -> Color.White.copy(alpha = 0.28f)
        IxButtonStyle.Destructive -> IxRed.copy(alpha = 0.42f)
    }
    val bg by animateColorAsState(
        when {
            !enabled -> baseBg
            pressed -> pressBg
            hovered || focused -> hoverBg
            else -> baseBg
        },
        label = "IxGlassButtonBg"
    )
    val textColor = when (style) {
        IxButtonStyle.Destructive -> Color(0xFFFF7A73)
        else -> IxTextPrimary
    }

    Row(
        modifier
            .alpha(if (enabled) 1f else 0.38f)
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(
                enabled = enabled,
                interactionSource = interactions,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (icon != null) {
            Icon(icon, null, tint = textColor, modifier = Modifier.size(16.dp))
        }
        Text(
            label,
            color = textColor,
            fontSize = 15.sp,
            fontWeight = if (style == IxButtonStyle.Secondary) FontWeight.Medium else FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun IxCircleGlassButton(
    contentDescription: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val pressed by interactions.collectIsPressedAsState()
    val bg by animateColorAsState(
        when {
            !enabled -> Color.White.copy(alpha = 0.10f)
            pressed -> Color.White.copy(alpha = 0.28f)
            hovered || focused -> Color.White.copy(alpha = 0.20f)
            else -> Color.White.copy(alpha = 0.13f)
        },
        label = "IxCircleBtnBg"
    )
    Box(
        Modifier
            .alpha(if (enabled) 1f else 0.45f)
            .size(44.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(
                enabled = enabled,
                interactionSource = interactions,
                indication = null,
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
private fun IxConfirmDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    com.omniquest.app.phonecast.OmniLinkPromptDialog(
        title = title,
        message = message,
        onDismissRequest = onDismiss,
        actions = listOf(
            com.omniquest.app.phonecast.OmniLinkAction(label = "确认", destructive = true, onClick = onConfirm),
            com.omniquest.app.phonecast.OmniLinkAction(label = "取消", onClick = onDismiss)
        )
    )
}
