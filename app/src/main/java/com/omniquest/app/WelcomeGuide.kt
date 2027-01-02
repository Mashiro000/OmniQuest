package com.omniquest.app

import com.omniquest.app.ui.LocalMeshMotion
import com.omniquest.app.ui.rememberMeshMotion
import com.omniquest.app.ui.OrganicMeshLightField
import com.omniquest.app.ui.OrganicMeshPalette
import com.omniquest.app.ui.OrganicMeshPalettes
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.view.MotionEvent
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.omniquest.app.ime.readImeSystemStatus
import com.omniquest.app.ime.OmniQuestInputMethodService
import com.omniquest.app.ime.openAndroidKeyboardSettings
import com.omniquest.app.ime.showSystemInputMethodPicker
import com.omniquest.app.ime.launchKeyboardPreviewWindow
import com.omniquest.app.phonecast.DiscoveredPhoneDevice
import com.omniquest.app.ui.KeyMapperMainWindow
import com.omniquest.app.ui.OverlayWindowDetector
import com.omniquest.app.ui.openToolWindow
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class WelcomePage(val tag: String, val palette: OrganicMeshPalette) {
    Welcome("OMNIQUEST   /   2.0", OrganicMeshPalettes.SmartOverview),
    Activate("ADB   +   SHIZUKU", OrganicMeshPalettes.SystemAndSettings),
    Guard("OMNIGUARD", OrganicMeshPalettes.BackgroundGuard),
    Link("OMNILINK", OrganicMeshPalettes.SpaceLens),
    Keyboard("OMNIQUEST   /   IME", OrganicMeshPalettes.SmartOverview),
    Installer("INSTALLERX", OrganicMeshPalettes.Startup),
    Keys("OMNIKEY", OrganicMeshPalettes.GameTuning),
    Finish("OMNIQUEST   /   2.0", OrganicMeshPalettes.SmartOverview)
}

internal class GuideProgress(context: Context) {
    private val prefs = context.getSharedPreferences("welcome_v2", Context.MODE_PRIVATE)
    var current by mutableStateOf(restoreGuide(prefs.getString("step", null)))
        private set

    var introPending by mutableStateOf(prefs.getBoolean("intro_pending", false))
        private set

    fun show(page: WelcomePage?) {
        val replay = prefs.getString("step", null) == "complete"
        current = page
        if (page == null) {
            introPending = true
            if (!replay) {
                prefs.edit()
                    .putString("step", "complete")
                    .putBoolean("intro_pending", true)
                    .apply()
            }
            return
        }
        if (replay) return
        prefs.edit().putString("step", page.name).apply()
    }

    fun markIntroFinished() {
        introPending = false
        prefs.edit()
            .putBoolean("intro_pending", false)
            .putBoolean("intro_played", true)
            .apply()
    }
}

internal fun restoreGuide(value: String?): WelcomePage? = when (value) {
    "complete" -> null
    else -> WelcomePage.entries.find { it.name == value } ?: WelcomePage.Welcome
}

// This view only renders bundled artwork. It cannot invoke Android APIs or access user input.
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun Artwork(page: WelcomePage, mode: Int, modifier: Modifier) {
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (failed) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text(listOf("Q", "ADB", "✓", "◎", "你好", "↓", "A", "✓")[page.ordinal],
                color = Color.White.copy(.8f), fontSize = 96.sp, fontWeight = FontWeight.Bold)
        }
        return
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                settings.apply {
                    javaScriptEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    blockNetworkLoads = true
                    builtInZoomControls = false
                }
                isFocusable = false
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest) = true
                    override fun onPageFinished(view: WebView, url: String) {
                        view.evaluateJavascript("typeof present==='function' && !!renderer") {
                            if (it == "true") ready = true else failed = true
                        }
                    }
                    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                        failed = true
                        return true
                    }
                }
                loadUrl("file:///android_asset/onboarding/stage.html")
            }
        },
        onRelease = { it.destroy() },
        update = {
            if (lifecycle.isAtLeast(Lifecycle.State.RESUMED)) it.onResume() else it.onPause()
            if (ready) it.evaluateJavascript("present(${page.ordinal},$mode)", null)
        }
    )
}

@Composable
private fun Action(label: String, secondary: Boolean = false, enabled: Boolean = true,
                   modifier: Modifier = Modifier, click: () -> Unit) {
    Button(onClick = click, enabled = enabled, modifier = modifier.heightIn(min = 48.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (secondary) Color.White.copy(.14f) else Color.White,
            contentColor = if (secondary) Color.White else Color(0xFF17172D),
            disabledContainerColor = Color.White.copy(.16f),
            disabledContentColor = Color.White.copy(.72f),
        )) { Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false) }
}

@Composable
private fun Caption(title: String, details: String) {
    Text(title, fontWeight = FontWeight.Bold, fontSize = 41.sp, lineHeight = 49.sp, color = Color.White)
    Text(details, color = Color.White.copy(.89f), fontSize = 18.sp, lineHeight = 29.sp)
}

@Composable
private fun Note(text: String) {
    Text(text, color = Color.White.copy(.87f), fontSize = 15.sp, lineHeight = 22.sp)
}

@Composable
internal fun WelcomeGuide(vm: OmniQuestViewModel, page: WelcomePage, probeFinished: Boolean,
                          navigate: (WelcomePage?) -> Unit) {
    val ctx = LocalContext.current
    var mode by rememberSaveable(page) { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val phone by vm.container.phoneCast.runtime.collectAsState()
    val linkConfig by vm.container.phoneCast.config.collectAsState()
    val scanning = page == WelcomePage.Link && !phone.connected && !phone.connecting &&
        linkConfig.pendingPairedHost == null && mode == 0 &&
        phone.discoveredDevices.none { it.isPairingService }
    fun previous() {
        if (busy) return
        if (mode != 0) mode = 0
        else if (page.ordinal > 0) navigate(WelcomePage.entries[page.ordinal - 1])
    }
    BackHandler(enabled = page.ordinal > 0) { previous() }
    val settings by vm.settings.collectAsState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val motion = if (android.os.Build.VERSION.SDK_INT >= 33) {
            rememberMeshMotion(
                settings.animationsEnabled && !settings.lowOverheadMode, settings.ambientMeshBrightness
            )
        } else null
        CompositionLocalProvider(LocalMeshMotion provides motion) {
            OrganicMeshLightField(
                palette = page.palette,
                brightness = settings.ambientMeshBrightness,
                animationsEnabled = settings.animationsEnabled,
                lowOverheadMode = settings.lowOverheadMode
            )
        }
        val side = maxWidth * .078f
        val pictureSize = minOf(maxWidth * .48f, maxHeight * .90f)
        Artwork(page, if (page == WelcomePage.Link) (if (scanning) 0 else 1) else mode,
            Modifier.align(Alignment.CenterEnd).padding(end = maxWidth * .026f).size(pictureSize))
        Text("OmniQuest   2.0", Modifier.padding(start = maxWidth * .045f, top = maxHeight * .06f),
            color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        AnimatedContent(
            targetState = page,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = side)
                .width(maxWidth * .42f).height(maxHeight * .69f),
            transitionSpec = { (fadeIn(tween(340, 110)) + slideInVertically { it / 18 }) togetherWith fadeOut(tween(145)) },
            label = "guideText"
        ) { shown ->
            if (shown != page) return@AnimatedContent
            val next = { navigate(WelcomePage.entries.getOrNull(shown.ordinal + 1)) }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)) {
                Text("—   ${shown.tag}", fontSize = 14.sp, letterSpacing = 2.sp,
                    fontWeight = FontWeight.SemiBold, color = Color.White.copy(.88f))
                when (shown) {
                    WelcomePage.Welcome -> {
                        Caption("你好，Quest。", "在头显里连接手机、输入中文，\n把常用操作放到触手可及的地方。")
                        Action("开始体验　→", click = next)
                    }
                    WelcomePage.Activate -> ActivationStep(vm, probeFinished, mode, { mode = it }, { busy = it }, next)
                    WelcomePage.Guard -> GuardStep(vm, mode == 1, { mode = 1 }, next)
                    WelcomePage.Link -> PhoneStep(vm, { mode = it }, mode, { busy = it }, next)
                    WelcomePage.Keyboard -> KeyboardStep(vm, { busy = it }, next)
                    WelcomePage.Installer -> InstallerStep(vm, next)
                    WelcomePage.Keys -> {
                        val config by vm.keyMapperConfig.collectAsState()
                        val mapped = config.rules.any { r -> r.enabled && r.actions.any { it.textOrUrl == "open_control_center" } }
                        Caption("一按，呼出控制中心", if (mapped) "已有打开控制中心的快捷键。你可以在按键映射里调整触发方式。"
                            else "录制一个按键，选择「打开控制中心」，确认后保存。需要时可在向导中开启无障碍服务。")
                        Choices(if (mapped) "管理按键" else "设置快捷键", {
                            ctx.startActivity(Intent(ctx, KeyMapperMainWindow::class.java)
                                .putExtra(KeyMapperMainWindow.SETUP_CONTROL_CENTER, !mapped)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT))
                        }, next)
                    }
                    WelcomePage.Finish -> {
                        Caption("准备好了。", "在「设置 → 关于」可以再次查看引导。")
                        Action("进入 OmniQuest　→", click = next)
                    }
                }
            }
        }
        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = maxHeight * .09f),
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            WelcomePage.entries.forEach {
                Box(Modifier.size(if (page == it) 30.dp else 8.dp, 8.dp)
                    .background(Color.White.copy(if (it == page) 1f else .35f), CircleShape))
            }
        }
        if (page != WelcomePage.Welcome) TextButton(
            onClick = ::previous, enabled = !busy,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = side, bottom = maxHeight * .06f)
        ) { Text("‹　上一步", color = Color.White, fontSize = 16.sp) }
    }
}

@Composable
private fun Choices(label: String, configure: () -> Unit, next: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Action(label, click = configure)
        Action("继续　→", secondary = true, click = next)
    }
}

@Composable
private fun ActivationStep(vm: OmniQuestViewModel, probeFinished: Boolean, mode: Int,
                           select: (Int) -> Unit, onBusy: (Boolean) -> Unit, next: () -> Unit) {
    val context = LocalContext.current
    val service = vm.container.shizuku
    val status by service.status.collectAsState()
    val adbState by vm.directAdbState.collectAsState()
    val settings by vm.settings.collectAsState()
    val restoring by service.localAdbAutoStarting.collectAsState()
    val life by LocalLifecycleOwner.current.lifecycle.currentStateAsState()

    val adbReady = adbState == com.omniquest.core.model.AdbConnectionState.CONNECTED
    val activated = status.connected || adbReady

    LaunchedEffect(mode, life, status.connected) {
        if (life.isAtLeast(Lifecycle.State.RESUMED) && !status.connected) {
            while (!service.status.value.connected) {
                service.refresh()
                delay(1200)
            }
        }
    }

    // Once ADB is authorized in-headset, automatically trigger embedded Shizuku activation.
    LaunchedEffect(adbReady, status.connected) {
        if (adbReady && !status.connected) {
            onBusy(true)
            try {
                val port = settings.adbPort.takeIf { it in 1..65535 } ?: 5555
                runCatching {
                    service.activateLocal(port)
                    if (service.status.value.connected && !service.status.value.external) {
                        service.setStartOnLocalAdb(true)
                    }
                }
            } finally {
                onBusy(false)
            }
        }
    }

    // 监听本机「使用配对码配对设备」广播服务；检测到后「立即连接」才变为可点状态
    var pairingEndpoint by remember { mutableStateOf<com.omniquest.app.shizuku.LocalAdbEndpoint?>(null) }
    var pairingStarting by remember { mutableStateOf(false) }
    var pairedOnce by remember { mutableStateOf(false) }
    var lastPairedPort by remember { mutableIntStateOf(0) }
    var pairingError by remember { mutableStateOf<String?>(null) }

    fun retryStartAfterPairing() {
        if (pairingStarting) return
        pairingStarting = true
        pairingError = null
        onBusy(true)
        vm.viewModelScope.launch {
            try {
                service.startAfterPairing(lastPairedPort)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                pairingError = "已配对，但启动未完成：${e.message.orEmpty()}"
            } finally {
                pairingStarting = false
                onBusy(false)
            }
        }
    }
    LaunchedEffect(activated, mode) {
        if (activated || mode != 1) {
            pairingEndpoint = null
            return@LaunchedEffect
        }
        com.omniquest.app.shizuku.observeLocalAdbEndpoint(context, pairing = true).collect { endpoint ->
            pairingEndpoint = endpoint?.takeIf { it.port in 1..65535 }
        }
    }

    DisposableEffect(service) {
        val previousOpen = com.omniquest.app.shizuku.ShizukuPromptBridge.onOpenDebuggingSettings
        val previousPaired = com.omniquest.app.shizuku.ShizukuPromptBridge.onPairingSucceeded
        val openSettings: () -> Unit = {
            pairingError = service.openDebuggingSettings().exceptionOrNull()?.message
        }
        val onPaired: (Int) -> Unit = { port ->
            pairedOnce = true
            lastPairedPort = port
            retryStartAfterPairing()
        }
        com.omniquest.app.shizuku.ShizukuPromptBridge.onOpenDebuggingSettings = openSettings
        com.omniquest.app.shizuku.ShizukuPromptBridge.onPairingSucceeded = onPaired
        onDispose {
            if (com.omniquest.app.shizuku.ShizukuPromptBridge.onOpenDebuggingSettings === openSettings) {
                com.omniquest.app.shizuku.ShizukuPromptBridge.onOpenDebuggingSettings = previousOpen
            }
            if (com.omniquest.app.shizuku.ShizukuPromptBridge.onPairingSucceeded === onPaired) {
                com.omniquest.app.shizuku.ShizukuPromptBridge.onPairingSucceeded = previousPaired
            }
        }
    }

    when {
        !probeFinished || restoring -> {
            Caption("正在检查激活状态", "正在恢复此前已授权的连接。")
            Action("跳过", secondary = true, click = next)
        }
        activated -> {
            Caption(
                "系统功能已就绪",
                when {
                    status.connected && !status.external -> "内置 Shizuku 与 Shell 权限已激活。"
                    status.connected && status.external -> "已连接外部 Shizuku。"
                    else -> "本机 ADB 已授权，正在自动激活内置 Shizuku。"
                }
            )
            Action("继续　→", click = next)
        }
        pairingStarting -> {
            Caption("正在激活", "无线调试已配对，正在启动内置 Shizuku…")
        }
        mode == 2 -> {
            Caption(
                "使用电脑 Omni 小帮手",
                "1. 点「打开设置」→ 应用信息页点「打开」→ 开启「开发者选项」与「USB 调试」。\n" +
                    "2. 用 USB 连接 Windows 或 Mac，打开 Omni 小帮手点击「立即激活 ADB」。"
            )
            Note("正在等待激活… 暂不激活也可跳过，基础功能照常使用。")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action("打开设置") { service.openDebuggingSettings() }
                Action("跳过", secondary = true, click = next)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action("头显内配对", secondary = true) { select(1) }
            }
        }
        mode == 1 -> {
            Caption(
                "头显内配对激活",
                "点「打开设置」→ 应用信息页点「打开」进入系统设置 → 「开发者选项 → 无线调试」，" +
                    "打开无线调试并点「使用配对码配对设备」，保持配对弹窗不要关闭。"
            )
            Note(
                when {
                    pairingEndpoint != null -> "已检测到配对服务，点「立即连接」输入六位配对码。"
                    pairedOnce -> "配对已完成，请确认「无线调试」保持开启后点「重试启动」。"
                    else -> "正在等待「使用配对码配对设备」弹窗…"
                }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action("打开设置", secondary = true) {
                    pairingError = service.openDebuggingSettings().exceptionOrNull()?.message
                }
                if (pairedOnce && pairingEndpoint == null) {
                    Action("重试启动") { retryStartAfterPairing() }
                } else {
                    Action("立即连接", enabled = pairingEndpoint != null) {
                        pairingError = null
                        com.omniquest.app.shizuku.ShizukuPromptBridge.launchPairingWindow(context, "")
                    }
                }
            }
            pairingError?.let { Note(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action("改用小帮手", secondary = true) { select(2) }
                Action("跳过", secondary = true, click = next)
            }
        }
        else -> {
            Caption(
                "激活系统功能",
                "激活后可解锁全部系统级功能。优先推荐用电脑小帮手激活；也可以直接在头显内通过无线调试配对码激活，或先跳过（基础功能照常使用，仅部分 ADB 功能暂不可用）。"
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action("电脑小帮手（推荐）") { select(2) }
                Action("头显内配对", secondary = true) { select(1) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action("打开设置", secondary = true) { service.openDebuggingSettings() }
                Action("跳过", secondary = true, click = next)
            }
        }
    }
}

@Composable
private fun GuardStep(vm: OmniQuestViewModel, choose: Boolean, configure: () -> Unit, next: () -> Unit) {
    val guard = vm.container.omniGuard
    val config by guard.config.collectAsState()
    val engineState by guard.state.collectAsState()
    val scope = rememberCoroutineScope()
    if (!choose) {
        Caption("让后台安静下来", when {
            engineState.isRunning -> "后台管理 · OmniGuard 引擎运行中，继续会保留你的现有黑域名单。"
            config.enabled -> "后台管理已开启，连接特权通道后将自动恢复黑域引擎。"
            else -> "名单制黑域后台管理：仅管你加入名单的应用，离开前台或被后台拉起时自动待机或强停。"
        })
        Choices("配置后台管理", configure, next)
    } else {
        val ready by vm.container.shizuku.status.collectAsState()
        Caption("开启后台管理 · OmniGuard", "开启后将在 Shell 独立进程中启动事件驱动引擎，后续可在「后台管理」中勾选黑域名单，随时支持一键还原。")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Action("立即开启引擎", enabled = ready.connected) {
                scope.launch {
                    guard.startEngine()
                    next()
                }
            }
            Action("稍后在页面中配置", secondary = true, click = next)
        }
    }
}

@Composable
private fun KeyboardStep(vm: OmniQuestViewModel, onBusy: (Boolean) -> Unit, next: () -> Unit) {
    val context = LocalContext.current
    val service = vm.container.shizuku
    val access by service.status.collectAsState()
    val scope = rememberCoroutineScope()
    val life by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var status by remember { mutableStateOf(readImeSystemStatus(context)) }
    var working by remember { mutableStateOf(false) }
    var waitForEnable by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun pick() {
        waitForEnable = false
        runCatching { showSystemInputMethodPicker(context) }
            .onFailure { error = "请在系统设置中选择 OmniQuest 键盘。" }
    }
    LaunchedEffect(life, working) {
        if (!life.isAtLeast(Lifecycle.State.RESUMED) || working) return@LaunchedEffect
        while (true) {
            status = withContext(Dispatchers.IO) { readImeSystemStatus(context) }
            if (status.selected) waitForEnable = false
            else if (waitForEnable && status.enabled) pick()
            delay(if (waitForEnable) 450L else 1200L)
        }
    }
    fun configure() {
        if (working) return
        working = true
        onBusy(true)
        error = null
        scope.launch {
            try {
                // 不通过 Shell 执行 `ime enable` / `ime set`：Horizon OS 上绕过系统设置启用输入法
                // 会导致系统给 InputMethod 分配 360×355 的正方形容器，裁切掉右半边键盘。
                status = withContext(Dispatchers.IO) { readImeSystemStatus(context) }
                when {
                    status.selected -> waitForEnable = false
                    status.enabled -> pick()
                    else -> {
                        waitForEnable = openAndroidKeyboardSettings(context)
                        if (!waitForEnable) error = "请在系统的屏幕键盘设置中启用 OmniQuest 键盘。"
                    }
                }
            } finally {
                working = false
                onBusy(false)
            }
        }
    }
    Caption("你好，中文。", when {
        status.selected -> "OmniQuest 已是当前输入法。长按空格可切换中英文。"
        waitForEnable -> "在系统窗口中启用 OmniQuest 键盘，然后在选择器中选中它。"
        status.enabled -> "在系统输入法选择器中选择 OmniQuest 键盘。"
        else -> "先在系统设置中启用 OmniQuest 键盘，再选择它作为当前输入法。"
    })
    if (working) Note("正在设置输入法…")
    else if (status.selected) Choices("测试键盘", { launchKeyboardPreviewWindow(context) }, next)
    else Choices(when {
        status.enabled -> "设为当前输入法"
        else -> "启用输入法"
    }, ::configure, next)
    error?.let { Note(it) }
}

@Composable
private fun InstallerStep(vm: OmniQuestViewModel, next: () -> Unit) {
    val installer = vm.container.installerX
    val prefs by installer.store.preferences.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Caption("轻松安装应用", if (prefs.enabled) "InstallerX 已启用。可在安装前查看 APK 与分包信息。"
        else "启用 InstallerX 后，可以用它打开 APK 和分包文件。不会更改默认安装器。")
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (prefs.enabled) Action("安装设置") { openToolWindow(ctx, "installerx") }
        else Action("启用 InstallerX", enabled = !busy) {
            busy = true
            scope.launch {
                try { withContext(Dispatchers.IO) { installer.setEnabled(true) } }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { failed = true }
                finally { busy = false }
            }
        }
        Action("继续　→", secondary = true, enabled = !busy, click = next)
    }
    if (failed) Note("无法启用，请在 InstallerX 设置中检查。")
}

internal fun pairingCode(raw: String): String? =
    raw.takeIf { it.length == 6 && it.all { ch -> ch in '0'..'9' } }

@Composable
private fun PhoneStep(vm: OmniQuestViewModel, select: (Int) -> Unit, mode: Int,
                      onBusy: (Boolean) -> Unit, next: () -> Unit) {
    val phone = vm.container.phoneCast
    val state by phone.runtime.collectAsState()
    val devices = state.discoveredDevices.filter { it.isPairingService }
    var target by remember { mutableStateOf<DiscoveredPhoneDevice?>(null) }
    var code by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf(false) }
    val config by phone.config.collectAsState()
    var port by remember { mutableStateOf("") }
    var chooseOther by remember { mutableStateOf(false) }
    val paired = config.pendingPairedHost != null && mode == 0 && !chooseOther
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        if (!state.connected && !state.isScanningMdns) phone.startMdnsDiscovery()
        if (mode == 1 && target == null) select(0)
    }
    LaunchedEffect(mode) {
        if (mode == 0) { target = null; code = ""; error = null }
    }
    val chosen = target
    when {
        pending || state.connecting -> {
            Caption("正在连接手机", "请保持手机的无线调试开启。")
        }
        state.connected -> {
            Caption("已连接手机", "在 Quest 中打开手机应用，或用文件管理双向传输文件。")
            Action("继续　→", click = next)
        }
        mode == 2 && config.pendingPairedHost != null -> {
            Caption("输入连接端口", "查看手机「无线调试」首页的 IP 地址和端口，输入地址后面的端口号。请勿使用配对弹窗的端口。")
            OutlinedTextField(value = port, onValueChange = { raw ->
                if (raw.length <= 5 && raw.all { it in '0'..'9' }) port = raw
            }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 22.sp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color.White,
                    unfocusedBorderColor = Color.White.copy(.55f), cursorColor = Color.White))
            val number = port.toIntOrNull()
            Action("连接手机", enabled = number != null && number in 1..65535) {
                phone.retryPairedPhone(number)
                select(0)
            }
        }
        paired -> {
            Caption("已配对，尚未连接", state.lastError ?: "保持手机的无线调试开启，重试时无需再输配对码。")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action("重试连接") { phone.retryPairedPhone() }
                Action("填写端口", secondary = true) { select(2) }
            }
            Note("若手机已开启 ADB 5555，可在可信 Wi-Fi 下使用未加密连接。")
            Action("通过 5555 连接", secondary = true) { phone.retryPairedPhone(5555) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action("换一台手机", secondary = true) { chooseOther = true }
                Action("稍后连接", secondary = true, click = next)
            }
        }
        chosen != null && mode == 1 -> {
            Caption("输入配对码", "在手机上保持配对窗口打开，输入「${chosen.displayName}」显示的六位数字。")
            if (devices.none { it.host == chosen.host && it.port == chosen.port }) {
                Note("配对窗口已关闭，请在手机上重新打开。")
                Action("重新选择设备") { select(0) }
            } else {
                OutlinedTextField(value = code, onValueChange = { raw ->
                    if (pending || raw.length > 6 || raw.any { it !in '0'..'9' }) return@OutlinedTextField
                    code = raw
                    error = null
                    val pin = pairingCode(raw) ?: return@OutlinedTextField
                    pending = true
                    onBusy(true)
                    code = ""
                    scope.launch {
                        try {
                            val result = phone.pairPhoneWireless(chosen.host, chosen.port, pin, jumpHome = false)
                            if (result.isSuccess) { chooseOther = false; select(0) }
                            else error = "配对失败，请检查配对码和手机上的配对窗口。"
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = "连接失败，请重试。" }
                        finally { pending = false; onBusy(false) }
                    }
                }, placeholder = { Text("六位配对码", color = Color.White.copy(.72f)) },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 23.sp, color = Color.White, letterSpacing = 6.sp),
                    shape = CircleShape, colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.White, unfocusedBorderColor = Color.White.copy(.55f), cursorColor = Color.White))
            }
            error?.let { Note(it) }
        }
        else -> {
            Caption("把手机带进 Quest", "让手机和头显连接同一 Wi-Fi。打开 Android 手机的「开发者选项 → 无线调试」，点「使用配对码配对设备」。")
            if (devices.isEmpty()) Note("正在寻找可配对的手机…")
            for (device in devices) Action(device.displayName.ifBlank { "Android 手机" } + "　›") {
                target = device
                select(1)
            }
        }
    }
    if (!state.connected && !paired && !pending && mode != 2) {
        Action("暂不配对", secondary = true, click = next)
    }
}
