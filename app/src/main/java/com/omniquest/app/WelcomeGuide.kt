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
import com.omniquest.app.omniguard.GuardPreset
import com.omniquest.app.phonecast.DiscoveredPhoneDevice
import com.omniquest.app.ui.KeyMapperMainWindow
import com.omniquest.app.ui.OverlayWindowDetector
import com.omniquest.app.ui.openToolWindow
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
            contentColor = if (secondary) Color.White else Color(0xFF17172D)
        )) { Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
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

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ActivationStep(vm: OmniQuestViewModel, probeFinished: Boolean, mode: Int,
                           select: (Int) -> Unit, onBusy: (Boolean) -> Unit, next: () -> Unit) {
    val ctx = LocalContext.current
    val service = vm.container.shizuku
    val status by service.status.collectAsState()
    val restoring by service.localAdbAutoStarting.collectAsState()
    val scope = rememberCoroutineScope()
    var error by remember(mode) { mutableStateOf<String?>(null) }
    var overlayDialogMessage by remember { mutableStateOf<String?>(null) }
    var noResponseDialogMessage by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var obscured by remember { mutableStateOf(false) }
    val life by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    LaunchedEffect(mode, life, status.connected) {
        if (life.isAtLeast(Lifecycle.State.RESUMED) && !status.connected) {
            while (!service.status.value.connected) {
                service.refresh()
                delay(1500)
            }
        }
    }
    val touch = Modifier.pointerInteropFilter { e ->
        if (e.actionMasked == MotionEvent.ACTION_DOWN) obscured = false
        if (OverlayWindowDetector.isMotionEventObscured(e)) obscured = true
        false
    }
    fun authorize() {
        if (working) return
        val blocked = obscured
        error = null
        overlayDialogMessage = null
        noResponseDialogMessage = null
        working = true
        onBusy(true)
        scope.launch {
            try {
                val check = OverlayWindowDetector.detect(ctx, vm, blocked)
                if (check.detected) {
                    val msg = check.reason ?: "检测到当前存在悬浮窗遮挡，系统授权弹窗可能无法点击。"
                    error = msg
                    overlayDialogMessage = "$msg\n\n请先关闭悬浮窗后再重试，或改用电脑端「Omni 小帮手」连接激活，也可以先跳过此步骤。"
                } else if (service.status.value.external) {
                    service.requestExternalAccess().getOrThrow()
                    // Wait briefly for external Shizuku permission dialog / grant; if swallowed (e.g. by overlay), guide user.
                    repeat(8) {
                        delay(300)
                        service.refresh()
                        if (service.status.value.connected) return@repeat
                    }
                    if (!service.status.value.connected) {
                        val msg = "已发起访问申请，但未收到外部 Shizuku 弹窗响应。若有悬浮窗（如翻译/性能浮窗）可能会遮挡系统授权框，建议关闭悬浮窗、改用电脑连接「Omni 小帮手」激活，或先跳过此步骤。"
                        error = msg
                        noResponseDialogMessage = msg
                    }
                } else {
                    val port = vm.settings.value.adbPort.takeIf { it in 1..65535 } ?: 5555
                    service.activateLocal(port)
                    if (service.status.value.connected && !service.status.value.external) {
                        service.setStartOnLocalAdb(true)
                    } else if (!service.status.value.connected) {
                        val msg = "未完成头显内激活。若系统授权框未弹出或无法点击，可能是悬浮窗遮挡或未开启本机调试，建议改用电脑「Omni 小帮手」连接激活，或先跳过。"
                        error = msg
                        noResponseDialogMessage = msg
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val detail = e.message?.takeIf { it.isNotBlank() }
                error = detail ?: "未能激活。请检查本机无线调试，或改用电脑「Omni 小帮手」激活。"
                noResponseDialogMessage = "${error}\n\n如果有悬浮窗遮挡授权框，建议改用电脑连接「Omni 小帮手」一键激活，或先跳过此步骤。"
            } finally {
                working = false
                onBusy(false)
            }
        }
    }
    when {
        !probeFinished || restoring -> {
            Caption("正在检查激活状态", "正在恢复此前已授权的连接。")
            Action("跳过", secondary = true, click = next)
        }
        status.connected -> {
            Caption("系统功能已就绪", if (status.external) "已连接外部 Shizuku。" else "已连接内置 Shizuku。")
            Action("继续　→", enabled = !working, click = next)
        }
        mode == 0 -> {
            Caption("激活系统功能", "在头显上激活 ADB 与 Shizuku，或通过 USB 连接电脑，使用 Omni 小帮手。也可以先跳过，稍后再激活。")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action("在头显中激活") { select(1) }
                Action("Omni 小帮手", secondary = true) { select(2) }
                Action("跳过", secondary = true, click = next)
            }
        }
        mode == 2 -> {
            Caption("使用 Omni 小帮手", "在 Windows 或 Mac 上打开 Omni 小帮手，用 USB 连接 Quest，点击「立即激活 ADB」。")
            Note("正在等待激活…")
            Action("跳过", secondary = true, enabled = !working, click = next)
        }
        else -> {
            Caption("在头显中激活", if (status.external) "检测到外部 Shizuku，请在授权窗口中允许 OmniQuest 访问。若有悬浮窗遮挡导致无反应，请改用电脑小帮手或先跳过。"
                else "请先关闭遮挡授权框的悬浮窗。在系统弹窗中确认 USB 调试授权，将启动内置 Shizuku，之后自动恢复连接。")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action(if (working) "正在检查与激活…" else if (status.external) "申请访问" else "请求授权",
                    enabled = !working, modifier = touch, click = ::authorize)
                Action("改用电脑小帮手", secondary = true, enabled = !working) { select(2) }
                Action("跳过", secondary = true, enabled = !working, click = next)
            }
            error?.let { Note(it) }
        }
    }

    val dialogMsg = overlayDialogMessage ?: noResponseDialogMessage
    if (dialogMsg != null) {
        AlertDialog(
            onDismissRequest = {
                overlayDialogMessage = null
                noResponseDialogMessage = null
            },
            title = {
                Text(if (overlayDialogMessage != null) "检测到悬浮窗遮挡" else "未能收到授权响应")
            },
            text = { Text(dialogMsg) },
            confirmButton = {
                TextButton(onClick = {
                    overlayDialogMessage = null
                    noResponseDialogMessage = null
                    select(2)
                }) { Text("用电脑连接激活") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        overlayDialogMessage = null
                        noResponseDialogMessage = null
                        next()
                    }) { Text("跳过此步骤") }
                    TextButton(onClick = {
                        overlayDialogMessage = null
                        noResponseDialogMessage = null
                    }) { Text("知道了") }
                }
            }
        )
    }
}

@Composable
private fun GuardStep(vm: OmniQuestViewModel, choose: Boolean, configure: () -> Unit, next: () -> Unit) {
    val guard = vm.container.omniGuard
    val config by guard.config.collectAsState()
    if (!choose) {
        Caption("让后台安静下来", when {
            !config.autoEnabled -> "为不常用的应用设置后台限制，减少它们对前台体验的影响。"
            config.dryRunOnly -> "当前处于安全预览模式，只记录守护计划。"
            else -> "后台守护已开启。继续会保留你的现有规则。"
        })
        Choices("配置后台守护", configure, next)
    } else {
        val ready by vm.container.shizuku.status.collectAsState()
        Caption("选择守护方式", "安全预览只记录计划。均衡模式会替换当前守护策略并自动执行。\n" + GuardPreset.BALANCED.description)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Action("安全预览") { guard.applyPreset(GuardPreset.PREVIEW); next() }
            Action("应用均衡模式", secondary = true, enabled = ready.connected) {
                guard.applyPreset(GuardPreset.BALANCED)
                next()
            }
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
                val id = android.content.ComponentName(context, OmniQuestInputMethodService::class.java)
                    .flattenToShortString()
                if (access.connected) {
                    if (!status.enabled) service.runShell("ime enable '$id'")
                    service.runShell("ime set '$id'")
                    delay(250)
                }
                status = readImeSystemStatus(context)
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
        access.connected -> "点击后将启用 OmniQuest 键盘，并将它设为当前输入法。"
        status.enabled -> "在系统输入法选择器中选择 OmniQuest 键盘。"
        else -> "先在系统中启用 OmniQuest 键盘，再选择它作为当前输入法。"
    })
    if (working) Note("正在设置输入法…")
    else if (status.selected) Choices("测试键盘", { launchKeyboardPreviewWindow(context) }, next)
    else Choices(when {
        access.connected && !status.enabled -> "启用并切换"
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
