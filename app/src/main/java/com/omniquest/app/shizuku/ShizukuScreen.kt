package com.omniquest.app.shizuku

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeveloperMode
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.omniquest.app.OmniContainer
import com.omniquest.core.model.AdbConnectionState
import dev.questui.QuestActivityIndicator
import dev.questui.QuestSegmentedControl
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape
import dev.questui.QuestTheme
import dev.questui.QuestToggle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val VisionTextPrimary = Color(0xF5FFFFFF)
private val VisionTextSecondary = Color(0xA6FFFFFF)
private val VisionTextTertiary = Color(0x73FFFFFF)
private val VisionDivider = Color(0x12FFFFFF)
private val VisionSidebarTint = Color(0x38000000)
private val VisionTableSurface = Color(0x1F000000)
private val VisionSidebarIconBlue = Color(0xFF0091FF)
private val VisionGreen = Color(0xFF30D158)
private val VisionAmber = Color(0xFFFFB340)
private val VisionRed = Color(0xFFFF5A52)
private val VisionBlue = Color(0xFF5AC8FA)
private val VisionPromptSurface = Color(0xEB262626)

@Composable
internal fun ShizukuScreen(container: OmniContainer) {
    val controller = container.shizuku
    val status by controller.status.collectAsState()
    val hasRootLauncher = remember(controller) { controller.hasRootLauncher() }
    val restoreOnBoot by controller.restoreOnBoot.collectAsState()
    val startOnLocalAdb by controller.startOnLocalAdb.collectAsState()
    val localAdbStartError by controller.localAdbStartError.collectAsState()
    val localAdbAutoStarting by controller.localAdbAutoStarting.collectAsState()
    val adbState by container.adbClient.connectionState.collectAsState()
    val adbSettings by container.settingsRepository.settingsFlow.collectAsState(
        initial = com.omniquest.core.model.AppSettingsState()
    )
    val scope = rememberCoroutineScope()
    var starting by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var section by rememberSaveable { mutableStateOf(ShizukuSection.Overview) }
    val pageState = rememberSaveableStateHolder()
    var apps by remember { mutableStateOf(emptyList<ShizukuApp>()) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var appQuery by rememberSaveable { mutableStateOf("") }
    var appFilter by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(status.connected, refreshKey) {
        try {
            apps = controller.grantedApps()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            apps = emptyList()
            message = e.message ?: "无法读取应用授权"
        }
    }

    var pairingPort by rememberSaveable { mutableStateOf("") }
    var connectPort by rememberSaveable { mutableStateOf("") }
    val wirelessSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        Build.SUPPORTED_ABIS.contains("arm64-v8a")

    val runOperation: (suspend () -> String) -> Unit = { operation ->
        starting = true
        message = null
        scope.launch {
            try {
                message = operation()
            } catch (e: CancellationException) {
                throw e
            } catch (e: LinkageError) {
                Log.e("ShizukuScreen", "LinkageError during Shizuku operation", e)
                message = "无线调试组件无法加载（${e.message ?: e.javaClass.simpleName}）"
            } catch (e: Exception) {
                Log.e("ShizukuScreen", "Shizuku operation failed", e)
                message = e.message ?: "操作未成功（${e.javaClass.simpleName}）"
            } finally {
                starting = false
            }
        }
    }

    val context = LocalContext.current
    val rishExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) runOperation {
            controller.exportRish(uri)
            "Rish 脚本已导出"
        }
    }

    LifecycleResumeEffect(controller) {
        refreshKey++
        scope.launch { controller.probeStorage() }
        onPauseOrDispose {}
    }

    DisposableEffect(controller) {
        ShizukuPromptBridge.onOpenDebuggingSettings = {
            message = controller.openDebuggingSettings().exceptionOrNull()?.message
        }
        ShizukuPromptBridge.onPairingSucceeded = { port ->
            pairingPort = port.toString()
            connectPort = ""
            runOperation {
                message = "无线调试已配对，正在启动内置 Shizuku 服务…"
                try {
                    controller.startAfterPairing(port) { connectPort = it.toString() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    throw IllegalStateException("无线调试已配对，启动未完成。 ${e.message.orEmpty()}", e)
                }
            }
        }
        ShizukuPromptBridge.onConfirmDecision = { app, decision ->
            runOperation {
                controller.changeAuthorization(app, decision)
                apps = controller.grantedApps()
                "授权决定已更新"
            }
        }
        onDispose {
            ShizukuPromptBridge.onOpenDebuggingSettings = null
            ShizukuPromptBridge.onPairingSucceeded = null
            ShizukuPromptBridge.onConfirmDecision = null
        }
    }

    val authorizedCount = remember(apps) { apps.count { it.flags and 2 != 0 } }
    val filteredApps = remember(apps, appQuery, appFilter) {
        apps.filter { app ->
            val matchesFilter = when (appFilter) {
                1 -> app.flags and 2 != 0
                2 -> app.flags and 4 != 0
                else -> true
            }
            val q = appQuery.trim()
            val matchesQuery = q.isEmpty() ||
                app.label.contains(q, ignoreCase = true) ||
                app.packageName.contains(q, ignoreCase = true)
            matchesFilter && matchesQuery
        }
    }

    QuestTheme {
        ShizukuSplitPane(
            section = section,
            onSelectSection = { section = it },
            connected = status.connected,
            authorizedCount = authorizedCount,
            message = message,
            onDismissMessage = { message = null },
            isRefreshing = starting,
            onRefresh = {
                controller.refresh()
                refreshKey++
            }
        ) {
            pageState.SaveableStateProvider(section.name) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(28.dp)
                ) {
                    if (section == ShizukuSection.Overview) {
                        item(key = "overview_hero") {
                            ShizukuStatusCard(
                                status = status,
                                starting = starting || localAdbAutoStarting,
                                authorizedCount = authorizedCount,
                                onStop = {
                                    message = controller.stopService().exceptionOrNull()?.message
                                }
                            )
                        }

                        if (status.external) item(key = "external_manager") {
                            ShizukuGroup("外部 Shizuku") {
                                ShizukuRow(
                                    icon = Icons.Rounded.AdminPanelSettings,
                                    iconTint = VisionBlue,
                                    title = "已检测到外部 Shizuku（可申请访问或改用内置服务）",
                                    subtitle = message ?: "如需独立授权与管理，可在下方直接启动内置 Shizuku 服务",
                                    showDivider = false,
                                    trailing = {
                                        if (!status.connected) ShizukuGlassButton(
                                            label = "申请访问",
                                            style = ShizukuButtonStyle.Primary,
                                            icon = Icons.Rounded.AdminPanelSettings,
                                            enabled = !starting,
                                            onClick = { message = controller.requestExternalAccess().exceptionOrNull()?.message }
                                        )
                                    }
                                )
                            }
                        }

                        item(key = "overview_launch") {
                            val localAdbReady = adbState == AdbConnectionState.CONNECTED &&
                                container.adbClient.isLocalConnection
                            val adbConnecting = adbState == AdbConnectionState.CONNECTING
                            val savedHost = adbSettings.adbHost.trim().ifBlank { "127.0.0.1" }
                            val canConnectLocalAdb = savedHost.equals("localhost", ignoreCase = true) ||
                                savedHost in setOf("127.0.0.1", "::1", "[::1]")
                            ShizukuGroup("启动服务") {
                                ShizukuRow(
                                    icon = Icons.Rounded.Usb,
                                    iconTint = VisionBlue,
                                    title = "通过头显本机 ADB 启动",
                                    subtitle = when {
                                        status.connected -> "内置服务已连接，无需重复启动"
                                        adbState == AdbConnectionState.UNAUTHORIZED -> "ADB 尚未授权，请在头显上确认调试授权"
                                        adbConnecting -> "正在连接头显本机 ADB…"
                                        !localAdbReady && canConnectLocalAdb -> "本机 ADB 未连接，可连接后直接启动服务"
                                        !localAdbReady -> "请在 ADB 管理中配置头显本机地址"
                                        else -> "通过已授权的本机 ADB 启动 OmniQuest 内置服务"
                                    },
                                    showDivider = true,
                                    trailing = {
                                        ShizukuGlassButton(
                                            label = when {
                                                adbConnecting -> "连接中"
                                                starting || localAdbAutoStarting -> "启动中"
                                                !status.connected && !localAdbReady && canConnectLocalAdb -> "连接并启动"
                                                else -> "启动服务"
                                            },
                                            style = ShizukuButtonStyle.Primary,
                                            enabled = !status.connected && !starting && !localAdbAutoStarting &&
                                                !adbConnecting && (localAdbReady || canConnectLocalAdb),
                                            onClick = {
                                                runOperation {
                                                    if (!container.adbClient.isLocalConnection) {
                                                        message = "正在连接头显本机 ADB…"
                                                        container.adbClient.connect(savedHost, adbSettings.adbPort, 5_000)
                                                            .getOrThrow()
                                                    }
                                                    controller.startManagerService()
                                                }
                                            }
                                        )
                                    }
                                )
                                ShizukuRow(
                                    icon = Icons.Rounded.PowerSettingsNew,
                                    iconTint = VisionGreen,
                                    title = "自动恢复已授权的本机 ADB 与 Shizuku",
                                    subtitle = when {
                                        status.connected -> "内置 Shizuku 服务已连接"
                                        localAdbAutoStarting -> "正在通过本机 ADB 启动 Shizuku…"
                                        else -> localAdbStartError ?: "仅重连上次成功的本机端口，失效后需手动授权"
                                    },
                                    showDivider = true,
                                    trailing = {
                                        QuestToggle(startOnLocalAdb, controller::setStartOnLocalAdb)
                                    }
                                )
                                ShizukuRow(
                                    icon = Icons.Rounded.Wifi,
                                    iconTint = VisionGreen,
                                    title = "通过无线调试启动",
                                    subtitle = if (wirelessSupported) {
                                        "无需电脑，在头显内通过无线调试配对并启动"
                                    } else {
                                        "当前设备不支持本机无线调试配对"
                                    },
                                    showDivider = hasRootLauncher,
                                    onClick = if (wirelessSupported) {
                                        { section = ShizukuSection.Wireless }
                                    } else null,
                                    trailing = {
                                        if (wirelessSupported) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Text("前往配置", color = VisionTextSecondary, fontSize = 14.sp)
                                                Icon(
                                                    Icons.Rounded.ChevronRight,
                                                    contentDescription = null,
                                                    tint = VisionTextTertiary,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                    }
                                )
                                if (hasRootLauncher) {
                                    ShizukuRow(
                                        icon = Icons.Rounded.Security,
                                        iconTint = VisionAmber,
                                        title = "通过已有 Root 启动",
                                        subtitle = "使用设备已有的 su 授权。此模式下客户端获得 Root 级权限。",
                                        showDivider = false,
                                        trailing = {
                                            ShizukuGlassButton(
                                                label = "Root 启动",
                                                style = ShizukuButtonStyle.Secondary,
                                                enabled = !status.connected && !starting,
                                                onClick = { runOperation { controller.startRoot() } }
                                            )
                                        }
                                    )
                                }
                            }
                        }

                        item(key = "overview_info") {
                            ShizukuGroup("运行详情") {
                                ShizukuRow(
                                    title = "服务托管",
                                    subtitle = if (status.uid == 0) {
                                        "由 OmniQuest 内置管理 · Root 权限模式"
                                    } else {
                                        "由 OmniQuest 内置管理 · ADB Shell 权限模式"
                                    },
                                    showDivider = true,
                                    trailing = {
                                        ShizukuStatusBadge(
                                            text = if (status.connected) {
                                                if (status.uid == 0) "Root" else "ADB"
                                            } else "离线",
                                            color = if (status.connected) VisionGreen else VisionTextSecondary
                                        )
                                    }
                                )
                                ShizukuRow(
                                    title = "已授权客户端",
                                    subtitle = if (status.connected) {
                                        "共识别 ${apps.size} 个 Shizuku 应用，其中 $authorizedCount 个已授权"
                                    } else {
                                        "启动服务后可查看并管理已授权应用"
                                    },
                                    onClick = { section = ShizukuSection.Apps },
                                    trailing = {
                                        Icon(
                                            Icons.Rounded.ChevronRight,
                                            contentDescription = null,
                                            tint = VisionTextTertiary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                )
                            }
                        }
                    }

                    if (section == ShizukuSection.Apps) {
                        if (status.connected && apps.isNotEmpty()) {
                            item(key = "apps_controls") {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    QuestTextField(
                                        value = appQuery,
                                        onValueChange = { appQuery = it },
                                        label = "搜索应用",
                                        placeholder = "搜索应用名称或包名",
                                        shape = QuestTextFieldShape.Pill,
                                        modifier = Modifier.weight(1f),
                                        horizontalPadding = 12.dp,
                                        trailingPadding = 10.dp,
                                        leading = {
                                            Icon(
                                                Icons.Rounded.Search,
                                                contentDescription = null,
                                                tint = VisionTextSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        trailing = if (appQuery.isNotEmpty()) {
                                            {
                                                Box(
                                                    Modifier
                                                        .size(28.dp)
                                                        .clip(CircleShape)
                                                        .background(Color.White.copy(alpha = 0.12f))
                                                        .clickable { appQuery = "" },
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.Close,
                                                        contentDescription = "清除",
                                                        tint = VisionTextPrimary,
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                }
                                            }
                                        } else null
                                    )
                                    QuestSegmentedControl(
                                        labels = listOf("全部", "已授权", "已拒绝"),
                                        selected = appFilter,
                                        onSelect = { appFilter = it }
                                    )
                                }
                            }
                        }

                        item(key = "apps_list") {
                            ShizukuGroup(
                                title = if (status.connected) "应用授权（${filteredApps.size}）" else "应用授权"
                            ) {
                                when {
                                    !status.connected -> {
                                        ShizukuRow(
                                            icon = Icons.Rounded.AdminPanelSettings,
                                            iconTint = VisionTextSecondary,
                                            title = "Shizuku 尚未运行",
                                            subtitle = "启动 Shizuku 服务后即可在此管理各应用的授权状态",
                                            trailing = {
                                                ShizukuGlassButton(
                                                    label = "去启动",
                                                    style = ShizukuButtonStyle.Primary,
                                                    onClick = { section = ShizukuSection.Overview }
                                                )
                                            }
                                        )
                                    }
                                    apps.isEmpty() -> {
                                        ShizukuRow(
                                            icon = Icons.Rounded.Apps,
                                            iconTint = VisionTextSecondary,
                                            title = "尚无已识别的 Shizuku 客户端",
                                            subtitle = "安装声明了 Shizuku API 权限的应用后会自动显示在此处"
                                        )
                                    }
                                    filteredApps.isEmpty() -> {
                                        ShizukuRow(
                                            icon = Icons.Rounded.Search,
                                            iconTint = VisionTextSecondary,
                                            title = "没有匹配的应用",
                                            subtitle = "可尝试清除搜索关键词或切换筛选条件"
                                        )
                                    }
                                    else -> {
                                        filteredApps.forEachIndexed { index, app ->
                                            val badge = when {
                                                app.flags and 2 != 0 -> "已授权" to VisionGreen
                                                app.flags and 4 != 0 -> "已拒绝" to VisionRed
                                                else -> "待申请" to VisionAmber
                                            }
                                            ShizukuAppRow(
                                                app = app,
                                                statusText = badge.first,
                                                statusColor = badge.second,
                                                showDivider = index < filteredApps.lastIndex,
                                                onClick = {
                                                    ShizukuPromptBridge.launchAppActionWindow(
                                                        context = context,
                                                        app = app,
                                                        isRoot = status.uid == 0
                                                    )
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (section == ShizukuSection.Wireless && wirelessSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        item(key = "wireless_pair_entry") {
                            ShizukuGroup("无线调试配对") {
                                ShizukuRow(
                                    icon = Icons.Rounded.DeveloperMode,
                                    iconTint = VisionBlue,
                                    title = "开启系统无线调试",
                                    subtitle = "在系统开发者选项中打开「无线调试」，并进入「使用配对码配对设备」查看端口与六位配对码。",
                                    showDivider = true,
                                    trailing = {
                                        ShizukuGlassButton(
                                            label = "开发者设置",
                                            style = ShizukuButtonStyle.Secondary,
                                            onClick = {
                                                message = controller.openDebuggingSettings().exceptionOrNull()?.message
                                            }
                                        )
                                    }
                                )
                                ShizukuRow(
                                    icon = Icons.Rounded.Wifi,
                                    iconTint = VisionGreen,
                                    title = "弹窗扫描并配对",
                                    subtitle = "弹出独立配对窗口自动扫描本机配对端口，扫描到后直接输入六位配对码即可完成配对。",
                                    showDivider = false,
                                    onClick = if (!starting) {
                                        { ShizukuPromptBridge.launchPairingWindow(context, "") }
                                    } else null,
                                    trailing = {
                                        ShizukuGlassButton(
                                            label = "开始配对",
                                            style = ShizukuButtonStyle.Primary,
                                            enabled = !starting,
                                            onClick = { ShizukuPromptBridge.launchPairingWindow(context, "") }
                                        )
                                    }
                                )
                            }
                        }

                        item(key = "wireless_connect") {
                            ShizukuGroup("连接并启动服务") {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 18.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Text(
                                        "配对端口与无线调试首页显示的连接端口不同，请填入首页端口或点击自动查找。",
                                        color = VisionTextSecondary,
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp
                                    )
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        QuestTextField(
                                            value = connectPort,
                                            onValueChange = { connectPort = it.filter { c -> c in '0'..'9' }.take(5) },
                                            label = "无线调试连接端口",
                                            placeholder = "无线调试首页端口",
                                            modifier = Modifier.weight(1f),
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                                        )
                                        ShizukuGlassButton(
                                            label = "自动查找",
                                            style = ShizukuButtonStyle.Secondary,
                                            enabled = !starting,
                                            onClick = {
                                                runOperation {
                                                    connectPort = controller.discoverPort(pairing = false).toString()
                                                    "已找到本机连接端口"
                                                }
                                            }
                                        )
                                    }
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End
                                    ) {
                                        ShizukuGlassButton(
                                            label = if (starting) "正在启动…" else "通过无线调试启动",
                                            style = ShizukuButtonStyle.Primary,
                                            enabled = !status.connected && !starting &&
                                                connectPort.toIntOrNull() in 1..65535,
                                            onClick = { runOperation { controller.startWireless(connectPort.toInt()) } }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (section == ShizukuSection.Wireless && !wirelessSupported) {
                        item(key = "wireless_unsupported") {
                            ShizukuGroup("无线调试") {
                                ShizukuRow(
                                    icon = Icons.Rounded.Wifi,
                                    iconTint = VisionTextSecondary,
                                    title = "当前设备不支持无线配对",
                                    subtitle = "需要 Android 11+ 且 arm64-v8a 架构，请返回服务概览通过本机 ADB 启动。"
                                )
                            }
                        }
                    }

                    if (section == ShizukuSection.Terminal) {
                        item(key = "terminal_rish") {
                            ShizukuGroup("Rish 终端") {
                                ShizukuRow(
                                    icon = Icons.Rounded.Terminal,
                                    iconTint = VisionBlue,
                                    title = "导出 Rish 启动脚本",
                                    subtitle = "在终端应用中通过 sh 运行，直接复用 Shizuku 权限。首次使用需授权，升级 OmniQuest 后请重新导出。",
                                    trailing = {
                                        ShizukuGlassButton(
                                            label = "导出脚本",
                                            style = ShizukuButtonStyle.Primary,
                                            enabled = !starting,
                                            onClick = { rishExporter.launch("omniquest-rish.sh") }
                                        )
                                    }
                                )
                            }
                        }
                    }

                    if (section == ShizukuSection.Settings) {
                        item(key = "settings_recovery") {
                            ShizukuGroup("重启恢复") {
                                if (controller.restoreWithRoot && hasRootLauncher) {
                                    ShizukuRow(
                                        icon = Icons.Rounded.RestartAlt,
                                        iconTint = VisionGreen,
                                        title = "开机尝试恢复服务",
                                        subtitle = "仅使用已授权的 Root 启动。",
                                        trailing = {
                                            QuestToggle(restoreOnBoot, controller::setRestoreOnBoot)
                                        }
                                    )
                                } else {
                                    ShizukuRow(
                                        icon = Icons.Rounded.Info,
                                        iconTint = VisionTextSecondary,
                                        title = "无可用自动恢复方式",
                                        subtitle = "重启后请手动激活或使用安装小帮手。"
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

private enum class ShizukuSection(val label: String, val icon: ImageVector) {
    Overview("服务概览", Icons.Rounded.VerifiedUser),
    Apps("应用授权", Icons.Rounded.Apps),
    Wireless("无线调试", Icons.Rounded.Wifi),
    Terminal("Rish 终端", Icons.Rounded.Terminal),
    Settings("Shizuku 设置", Icons.Rounded.Settings)
}

@Composable
private fun ShizukuSplitPane(
    section: ShizukuSection,
    onSelectSection: (ShizukuSection) -> Unit,
    connected: Boolean,
    authorizedCount: Int,
    message: String?,
    onDismissMessage: () -> Unit,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    content: @Composable () -> Unit
) {
    var showCompactDetail by rememberSaveable { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < 820.dp
        val sidebarWidth = (maxWidth / 4).coerceIn(220.dp, 300.dp)
        val tableInset = if (compact) 16.dp else ((maxWidth - sidebarWidth) * 0.094f).coerceIn(24.dp, 84.dp)
        BackHandler(compact && showCompactDetail) { showCompactDetail = false }
        Row(Modifier.fillMaxSize()) {
            if (!compact || !showCompactDetail) {
                val sidebarModifier = if (compact) Modifier.fillMaxWidth() else Modifier.width(sidebarWidth)
                Column(
                    sidebarModifier
                        .fillMaxHeight()
                        .background(VisionSidebarTint)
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
                            "Shizuku",
                            color = VisionTextPrimary,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold
                        )
                        ShizukuStatusBadge(
                            text = if (connected) "运行中" else "未启动",
                            color = if (connected) VisionGreen else VisionTextSecondary
                        )
                    }
                    ShizukuSection.entries.take(3).forEach { entry ->
                        val count = if (entry == ShizukuSection.Apps && connected && authorizedCount > 0) {
                            authorizedCount.toString()
                        } else null
                        ShizukuSidebarLabel(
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
                            "工具与设置",
                            color = VisionTextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    ShizukuSection.entries.drop(3).forEach { entry ->
                        ShizukuSidebarLabel(
                            label = entry.label,
                            icon = entry.icon,
                            selected = section == entry,
                            count = null,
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
                                ShizukuCircleGlassButton(
                                    contentDescription = "返回",
                                    onClick = { showCompactDetail = false }
                                ) {
                                    Icon(
                                        Icons.Rounded.ArrowBackIosNew,
                                        contentDescription = null,
                                        tint = VisionTextPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            section.label,
                            Modifier.align(Alignment.Center),
                            color = VisionTextPrimary,
                            fontSize = 28.sp,
                            lineHeight = 34.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (section == ShizukuSection.Overview || section == ShizukuSection.Apps) {
                            Row(
                                Modifier.align(Alignment.CenterEnd),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ShizukuCircleGlassButton(
                                    contentDescription = "刷新",
                                    enabled = !isRefreshing,
                                    onClick = onRefresh
                                ) {
                                    if (isRefreshing) {
                                        QuestActivityIndicator(size = 18.dp, animated = true)
                                    } else {
                                        Icon(
                                            Icons.Rounded.Refresh,
                                            contentDescription = null,
                                            tint = VisionTextPrimary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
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
                                ShizukuMessageBanner(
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
private fun ShizukuSidebarLabel(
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
        label = "ShizukuSidebarItemBg"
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
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = VisionSidebarIconBlue,
            modifier = Modifier.size(22.dp)
        )
        Text(
            label,
            Modifier.weight(1f),
            color = VisionTextPrimary,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        count?.let {
            Text(it, color = VisionTextSecondary, fontSize = 15.sp)
        }
    }
}

@Composable
private fun ShizukuStatusCard(
    status: ShizukuStatus,
    starting: Boolean,
    authorizedCount: Int,
    onStop: () -> Unit
) {
    val accent = when {
        starting -> VisionAmber
        status.connected -> VisionGreen
        else -> VisionTextSecondary
    }
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(VisionTableSurface)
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
                if (starting) {
                    QuestActivityIndicator(size = 24.dp, animated = true)
                } else {
                    Icon(
                        imageVector = if (status.connected) Icons.Rounded.VerifiedUser else Icons.Rounded.AdminPanelSettings,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        when {
                            starting -> "正在连接 Shizuku…"
                            status.external -> if (status.connected) "外部 Shizuku 已授权" else "外部 Shizuku 待授权"
                            status.connected -> "Shizuku 正在运行"
                            else -> "Shizuku 未启动"
                        },
                        color = VisionTextPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (status.connected) {
                        ShizukuStatusBadge(
                            text = if (status.uid == 0) "Root" else "ADB Shell",
                            color = VisionGreen
                        )
                    }
                }
                Text(
                    when {
                        status.external -> "外部授权与内置服务独立，也可在下方启动内置服务"
                        !status.connected -> "选择下方的本机 ADB、无线调试或 Root 方式启动内置服务"
                        status.api != null -> buildString {
                            append("API v${status.api}")
                            status.uid?.let { append(" · UID $it") }
                            append(" · 已授权 $authorizedCount 个应用")
                        }
                        else -> "内置服务已连接 · 已授权 $authorizedCount 个应用"
                    },
                    color = VisionTextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }
            if (status.connected && !status.external) {
                ShizukuGlassButton(
                    label = "停止服务",
                    style = ShizukuButtonStyle.Destructive,
                    icon = Icons.Rounded.PowerSettingsNew,
                    enabled = !starting,
                    onClick = onStop
                )
            }
        }
    }
}

@Composable
private fun ShizukuMessageBanner(
    text: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.11f))
            .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            Icons.Rounded.Info,
            contentDescription = null,
            tint = VisionBlue,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text,
            color = VisionTextPrimary,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            modifier = Modifier.weight(1f)
        )
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.Close,
                contentDescription = "关闭提示",
                tint = VisionTextSecondary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun ShizukuStatusBadge(text: String, color: Color) {
    Row(
        Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.18f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text,
            color = if (color == VisionTextSecondary) VisionTextSecondary else color,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

private enum class ShizukuButtonStyle { Primary, Secondary, Destructive }

@Composable
private fun ShizukuGlassButton(
    label: String,
    style: ShizukuButtonStyle,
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
        ShizukuButtonStyle.Primary -> Color.White.copy(alpha = 0.22f)
        ShizukuButtonStyle.Secondary -> Color.White.copy(alpha = 0.12f)
        ShizukuButtonStyle.Destructive -> VisionRed.copy(alpha = 0.22f)
    }
    val hoverBg = when (style) {
        ShizukuButtonStyle.Primary -> Color.White.copy(alpha = 0.30f)
        ShizukuButtonStyle.Secondary -> Color.White.copy(alpha = 0.20f)
        ShizukuButtonStyle.Destructive -> VisionRed.copy(alpha = 0.32f)
    }
    val pressBg = when (style) {
        ShizukuButtonStyle.Primary -> Color.White.copy(alpha = 0.38f)
        ShizukuButtonStyle.Secondary -> Color.White.copy(alpha = 0.28f)
        ShizukuButtonStyle.Destructive -> VisionRed.copy(alpha = 0.42f)
    }
    val bg by animateColorAsState(
        when {
            !enabled -> baseBg
            pressed -> pressBg
            hovered || focused -> hoverBg
            else -> baseBg
        },
        label = "ShizukuGlassButtonBg"
    )
    val textColor = when (style) {
        ShizukuButtonStyle.Destructive -> Color(0xFFFF7A73)
        else -> VisionTextPrimary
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
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = textColor,
                modifier = Modifier.size(16.dp)
            )
        }
        Text(
            label,
            color = textColor,
            fontSize = 15.sp,
            fontWeight = if (style == ShizukuButtonStyle.Secondary) FontWeight.Medium else FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun ShizukuCircleGlassButton(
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
        label = "ShizukuCircleButtonBg"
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
private fun ShizukuGroup(title: String, content: @Composable () -> Unit) {
    Column {
        Box(
            Modifier
                .height(36.dp)
                .padding(start = 20.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                title,
                color = VisionTextPrimary,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(VisionTableSurface)
        ) {
            content()
        }
    }
}

@Composable
private fun ShizukuRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = VisionTextPrimary,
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
        label = "ShizukuRowBg"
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
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    title,
                    color = VisionTextPrimary,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Medium
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        color = VisionTextSecondary,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                }
            }
            trailing?.invoke()
        }
        if (showDivider) {
            HorizontalDivider(
                Modifier.padding(horizontal = 16.dp),
                thickness = 1.dp,
                color = VisionDivider
            )
        }
    }
}

@Composable
private fun ShizukuAppRow(
    app: ShizukuApp,
    statusText: String,
    statusColor: Color,
    showDivider: Boolean,
    onClick: () -> Unit
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val pressed by interactions.collectIsPressedAsState()
    val bg by animateColorAsState(
        when {
            pressed -> Color.White.copy(alpha = 0.14f)
            hovered || focused -> Color.White.copy(alpha = 0.09f)
            else -> Color.Transparent
        },
        label = "ShizukuAppRowBg"
    )
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 68.dp)
                .background(bg)
                .clickable(
                    interactionSource = interactions,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick
                )
                .padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            ShizukuAppIconBadge(packageName = app.packageName, label = app.label, size = 40.dp)
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    app.label,
                    color = VisionTextPrimary,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    app.packageName,
                    color = VisionTextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            ShizukuStatusBadge(text = statusText, color = statusColor)
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = VisionTextTertiary,
                modifier = Modifier.size(20.dp)
            )
        }
        if (showDivider) {
            HorizontalDivider(
                Modifier.padding(horizontal = 16.dp),
                thickness = 1.dp,
                color = VisionDivider
            )
        }
    }
}

@Composable
private fun ShizukuAppIconBadge(
    packageName: String,
    label: String,
    size: androidx.compose.ui.unit.Dp
) {
    val context = LocalContext.current
    val bitmap: ImageBitmap? = remember(packageName) {
        runCatching {
            context.packageManager.getApplicationIcon(packageName)
                .toBitmap(width = 96, height = 96)
                .asImageBitmap()
        }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(10.dp))
        )
    } else {
        Box(
            Modifier
                .size(size)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                label.firstOrNull()?.uppercase() ?: "?",
                color = VisionTextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
