package com.omniquest.app

import com.omniquest.core.designsystem.SpatialSidebarItem
import com.omniquest.core.designsystem.SpatialCategorySidebar
import androidx.compose.foundation.layout.BoxWithConstraints
import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.omniquest.app.keymapper.KeyMapperRecoveryWindow
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.CompositionLocalProvider
import com.omniquest.app.ui.LocalScanMotion
import com.omniquest.app.ui.WindowGlassHaloLayer
import com.omniquest.app.ui.WindowGlassHalos
import com.omniquest.app.ui.LocalGlassHalos
import com.omniquest.app.ui.LocalHaloPageOffset
import com.omniquest.app.ui.GlassPointer
import com.omniquest.app.ui.LocalGlassPointer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.omniquest.app.nav.QuestNavShell
import com.omniquest.app.nav.QuestNavState
import com.omniquest.app.nav.DeviceIconNavigation
import com.omniquest.app.nav.localizedLabel
import com.omniquest.app.nav.TopLevelCategory
import com.omniquest.app.service.ScreenCastService
import com.omniquest.app.ui.CategoryContent
import com.omniquest.app.ui.openToolWindow
import androidx.activity.compose.BackHandler
import com.omniquest.core.designsystem.LocalSpatialHazeState
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.OmniQuestSpatialTheme
import com.omniquest.core.designsystem.SpatialDims
import com.omniquest.core.designsystem.SpatialOrnamentContainer
import com.omniquest.core.designsystem.SpatialPillShape
import com.omniquest.core.designsystem.spatialGlassSource
import com.omniquest.core.designsystem.spatialPanelRecorder
import dev.chrisbanes.haze.HazeState

class MainActivity : ComponentActivity() {
    private val vm: OmniQuestViewModel by viewModels()

    internal var onToolIconHoverEvent: ((android.view.MotionEvent) -> Unit)? = null

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (vm.container.keyMapper.handleActivityKeyEvent(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean {
        if (vm.container.keyMapper.handleActivityGenericMotionEvent(ev)) {
            return true
        }
        if (ev.actionMasked == android.view.MotionEvent.ACTION_HOVER_ENTER ||
            ev.actionMasked == android.view.MotionEvent.ACTION_HOVER_MOVE ||
            ev.actionMasked == android.view.MotionEvent.ACTION_HOVER_EXIT
        ) {
            onToolIconHoverEvent?.invoke(ev)
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    /**
     * 供 Quest 系统/自动化直接跳转到某个一级分类，例如：
     * `am start -n <pkg>/com.omniquest.app.MainActivity --es screen system`。
     */

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        applyWhenReady(intent)
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            if (guide.current == null) vm.updateChecker.check()
        }
    }

    private var pendingIntentJob: kotlinx.coroutines.Job? = null

    private fun applyWhenReady(intent: Intent?) {
        pendingIntentJob?.cancel()
        pendingIntentJob = lifecycleScope.launch {
            val target = intent?.getStringExtra(EXTRA_SCREEN)
            if (target in setOf("cleaner", "spacelens", "overview") && !vm.container.shizuku.status.value.connected) {
                QuestNavState.select(requireNotNull(target))
                return@launch
            }
            vm.container.shizuku.status.first { it.connected }
            applyIntent(intent)
        }
    }

    private fun applyIntent(intent: Intent?) {
        if (intent == null) return
        intent.getStringExtra(EXTRA_SCREEN)?.let { screen ->
            QuestNavState.select(screen)
            if (screen in setOf("shizuku", "installerx", "install", "appops", "qgo", "phonecast", "keymapper", "appvolume", "homescreen", "licenses")) openToolWindow(this, screen)
        }
        intent.getStringExtra("phonecast_connect")?.let { hp ->
            val parts = hp.split(":")
            val h = parts.getOrNull(0).orEmpty()
            val p = parts.getOrNull(1)?.toIntOrNull() ?: 5555
            if (h.isNotBlank()) vm.container.phoneCast.connectToPhone(h, p)
        }
        intent.getStringExtra("phonecast_open_app")?.let { pkg ->
            val app = vm.container.phoneCast.runtime.value.remoteApps.firstOrNull { it.packageName == pkg }
                ?: com.omniquest.app.phonecast.PhoneAppInfo(pkg, pkg.substringAfterLast('.'))
            vm.container.phoneCast.openPhoneAppWindow(app, this)
        }
        if (intent.getBooleanExtra("phonecast_open_mirror", false)) {
            vm.container.phoneCast.openFullMirrorWindow(this)
        }
        if (intent.getBooleanExtra("phonecast_open_files", false)) {
            vm.container.phoneCast.openPhoneFileManager(this)
        }
        if (intent.getBooleanExtra("phonecast_open_terminal", false)) {
            vm.container.phoneCast.openPhoneTerminal(this)
        }
        intent.getStringExtra(EXTRA_SETTINGS_CATEGORY)?.let { c ->
            vm.updateSettings { it.copy(settingsCategory = c) }
        }
        // 空间锚点微调：真机上窗口宽度与透视会让静态偏移量差几 dp，留一个免重装的调节入口。
        if (intent.hasExtra(EXTRA_NAV_DX)) {
            QuestNavState.navOffsetDx = intent.getIntExtra(EXTRA_NAV_DX, 0)
        }
        if (BuildConfig.DEBUG) {
            if (intent.hasExtra("debug_mesh_on")) {
                val on = intent.getBooleanExtra("debug_mesh_on", false)
                vm.updateSettings { it.copy(ambientMeshEnabled = on) }
            }
            intent.getStringExtra("debug_capture_name")?.takeIf { it.isNotBlank() && '/' !in it }?.let { name ->
                window.decorView.postDelayed({
                    val v = window.decorView
                    val w = v.width.coerceAtLeast(1)
                    val h = v.height.coerceAtLeast(1)
                    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
                    val out = java.io.File(getExternalFilesDir(null) ?: cacheDir, name)
                    android.view.PixelCopy.request(window, bmp, { code ->
                        if (code == android.view.PixelCopy.SUCCESS) {
                            runCatching {
                                java.io.FileOutputStream(out).use { fos ->
                                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fos)
                                }
                            }
                        }
                        bmp.recycle()
                    }, android.os.Handler(android.os.Looper.getMainLooper()))
                }, 1400L)
            }
        }
    }

    companion object {
        const val EXTRA_SCREEN = "screen"
        const val EXTRA_SETTINGS_CATEGORY = "settings_category"
        const val EXTRA_NAV_DX = "nav_dx"
    }

    private val castLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK && r.data != null) {
            val i = Intent(this, ScreenCastService::class.java)
                .putExtra(ScreenCastService.EXTRA_RESULT_CODE, r.resultCode)
                .putExtra(ScreenCastService.EXTRA_DATA, r.data)
                .putExtra(ScreenCastService.EXTRA_WIDTH, 960)
                .putExtra(ScreenCastService.EXTRA_HEIGHT, 540)
            startForegroundService(i)
        } else vm.showNotice("已取消投屏授权")
    }

    private val guide by lazy { GuideProgress(this) }

    internal fun replayWelcome() {
        guide.show(WelcomePage.Welcome)
    }

    private var landingReady by mutableStateOf(true)
    private var initialProbeFinished by mutableStateOf(false)

    override fun onResume() {
        super.onResume()
        val container = vm.container
        lifecycleScope.launch(Dispatchers.IO) { container.cleaner.onStorageResume() }
        lifecycleScope.launch {
            val savedPort = getSharedPreferences("omniquest_shizuku", android.content.Context.MODE_PRIVATE)
                .getInt("authorized_local_port", 0)
            if (savedPort in 1..65535 && !vm.container.adbClient.isConnected) {
                // allowPrompt = false：仅在此前已获授权时静默重连，绝不弹系统授权窗
                vm.container.adbClient.restoreLocal(savedPort)
            }
            vm.container.shizuku.probeStorage()
            initialProbeFinished = true
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            if (guide.current == null && !guide.introPending) vm.updateChecker.check()
            if (intent?.hasExtra(EXTRA_SCREEN) != true) {
                landingReady = false
                lifecycleScope.launch {
                    val settings = vm.container.settingsRepository.settingsFlow.first()
                    QuestNavState.applyStartupLandingIfNeeded(settings)
                    landingReady = true
                }
            }
        }
        lifecycleScope.launch(Dispatchers.IO) {
            KeyMapperRecoveryWindow.publishShortcut(applicationContext)
        }
        applyWhenReady(intent)
        val spatialWindow = QuestNavState.isXrHeadset()
        if (spatialWindow) configureTranslucentWindow()

        setContent {
            val s by vm.settings.collectAsState()
            if (!landingReady) {
                var showProgress by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    kotlinx.coroutines.delay(500)
                    showProgress = true
                }
                if (showProgress) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        androidx.compose.material3.CircularProgressIndicator()
                    }
                }
                return@setContent
            }
            val guidePage = guide.current
            if (guidePage != null) {
                WelcomeGuide(vm, guidePage, initialProbeFinished) { next ->
                    if (next == null && intent?.hasExtra(EXTRA_SCREEN) != true) {
                        // 确保启动演示视频结束时底层主界面恰好是视频尾帧对应的「智能优化」页
                        QuestNavState.navigate(TopLevelCategory.Overview, "device")
                    }
                    guide.show(next)
                }
                return@setContent
            }
            val showIntro = guide.introPending
            var allowPostIntroPopups by remember { mutableStateOf(!showIntro) }
            LaunchedEffect(showIntro) {
                if (showIntro) {
                    allowPostIntroPopups = false
                    if (intent?.hasExtra(EXTRA_SCREEN) != true) {
                        QuestNavState.navigate(TopLevelCategory.Overview, "device")
                    }
                } else if (!allowPostIntroPopups) {
                    // 等无缝淡出彻底结束后再放行首次弹窗与更新检查，避免打断衔接观感
                    kotlinx.coroutines.delay(900L)
                    allowPostIntroPopups = true
                    vm.updateChecker.check()
                }
            }
            val (ambientColor, ambientStatus) = rememberAmbientGlass(
                enabled = spatialWindow && s.matchAmbientColor,
                lowOverhead = s.lowOverheadMode,
                animationsEnabled = s.animationsEnabled
            )
            if (spatialWindow) {
                SystemWindowBlur(window, s.lowOverheadMode, s.mainWindowFrosted)
            }
            // 外部导航窗口在另一个 Activity 里，拿不到这里的 ViewModel；
            // 把材质参数同步到进程内状态桥，让两个窗口的玻璃材质保持一致（规则 3）。
            LaunchedEffect(
                s.themeMode,
                s.glassOpacity,
                s.blurStrength,
                s.lowOverheadMode,
                s.liteGlassIcons,
                s.animationsEnabled,
                s.glassSpecularHighlight,
                ambientColor
            ) {
                QuestNavState.syncTheme(
                    themeMode = s.themeMode,
                    glassOpacity = s.glassOpacity,
                    blurStrength = s.blurStrength,
                    lowOverheadMode = s.lowOverheadMode,
                    liteGlassIcons = s.liteGlassIcons,
                    animationsEnabled = s.animationsEnabled,
                    glassSpecularHighlight = s.glassSpecularHighlight,
                    ambientColor = ambientColor
                )
            }
            OmniQuestSpatialTheme(
                themeMode = s.themeMode,
                glassOpacity = s.glassOpacity,
                blurStrength = s.blurStrength,
                lowOverheadMode = s.lowOverheadMode,
                animationsEnabled = s.animationsEnabled,
                glassSpecularHighlight = s.glassSpecularHighlight,
                sidebarOpacity = s.sidebarOpacity,
                ambientColor = ambientColor
            ) {
                com.omniquest.app.update.UpdateDialog(vm)
                CompositionLocalProvider(LocalAmbientGlassStatus provides ambientStatus) {
                    Box(Modifier.fillMaxSize()) {
                        Column(Modifier.fillMaxSize()) {
                            if (spatialWindow) com.omniquest.app.ui.PerformanceHudBar(vm)
                            Box(Modifier.weight(1f)) {
                                Shell(
                                    vm = vm,
                                    suppressFirstLaunchDialog = !allowPostIntroPopups,
                                    checkConnections = initialProbeFinished && intent?.hasExtra(EXTRA_SCREEN) != true,
                                    onRequestCast = {
                                        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                        castLauncher.launch(mpm.createScreenCaptureIntent())
                                    },
                                    onStopCast = {
                                        stopService(Intent(this@MainActivity, ScreenCastService::class.java))
                                    }
                                )
                            }
                        }
                        if (showIntro) {
                            IntroVideoOverlay(
                                onFinished = { guide.markIntroFinished() }
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 主窗口骨架。
 *
 * 依 m01174 需求书的两级导航：
 * - **一级导航在主窗口外部**：[QuestNavShell] 把导航胶囊挂到独立的系统窗口里，
 *   只有七个模块分类，不塞功能按钮。
 * - **二级导航在主窗口内部**：左侧 Sidebar 列出当前分类的小节，右侧是具体内容。
 *
 * 模糊用双层 Haze：主窗口内容列是模糊源（并被录成位图快照供外部导航窗口消费），
 * 底部悬浮工具栏消费主窗口自己的 HazeState。
 */
@Composable
private fun Shell(
    vm: OmniQuestViewModel,
    suppressFirstLaunchDialog: Boolean = false,
    checkConnections: Boolean,
    onRequestCast: () -> Unit,
    onStopCast: () -> Unit
) {
    val tokens = LocalSpatialTokens.current
    val category = QuestNavState.category
    val subSection = QuestNavState.subSection
    val pageState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()

    val toast by vm.toastBanner.collectAsState()
    val t by vm.telemetry.collectAsState()
    val settings by vm.settings.collectAsState()

    LaunchedEffect(category, subSection, settings.startupLandingPage) {
        if (settings.effectiveStartupLandingPage() == com.omniquest.core.model.StartupLandingPage.REMEMBER_LAST &&
            (settings.lastVisitedCategory != category.id || settings.lastVisitedSubSection != subSection)
        ) {
            vm.updateSettings {
                it.copy(
                    lastVisitedCategory = category.id,
                    lastVisitedSubSection = subSection
                )
            }
        }
    }

    // 主窗口自己的 HazeState：内容列是源，浮层是消费方。
    val hazeState = remember { HazeState() }

    // 主窗口内容同时要被录成位图快照，供外部导航窗口做双层 Haze 的模糊输入。
    // 只在窗口真正处于前台时录，退到后台立刻停，避免无谓的每帧 toImageBitmap()。
    val lifecycleOwner = LocalLifecycleOwner.current
    val resumed by lifecycleOwner.lifecycle.currentStateAsState()
    val panelRecording = resumed.isAtLeast(Lifecycle.State.RESUMED)
    val navExpanded = QuestNavState.navExpanded

    val deviceTab = category == TopLevelCategory.Overview
    val showMesh = deviceTab && settings.ambientMeshEnabled

    QuestNavShell(
        selected = category,
        onSelect = QuestNavState::select
    ) { navInset ->
        val meshMotion = if (showMesh && android.os.Build.VERSION.SDK_INT >= 33) {
            com.omniquest.app.ui.rememberMeshMotion(
                settings.animationsEnabled && !settings.lowOverheadMode, settings.ambientMeshBrightness
            )
        } else null
        val glassPointer = remember { GlassPointer() }
        val halos = remember { WindowGlassHalos() }
        CompositionLocalProvider(
            LocalGlassPointer provides glassPointer,
            LocalGlassHalos provides halos,
            LocalSpatialHazeState provides hazeState,
            com.omniquest.app.ui.LocalMeshMotion provides meshMotion
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    // The adjustable backing sits between Quest glass and the light field.
                    .background(
                        if (showMesh) Color(0xFF030817).copy(alpha = settings.glassOpacity.coerceIn(0f, 1f))
                        else tokens.windowSurface
                    )
                    .onGloballyPositioned { glassPointer.panel = it }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                glassPointer.observe(event)
                                if (event.type == PointerEventType.Enter ||
                                    event.type == PointerEventType.Move ||
                                    event.type == PointerEventType.Press
                                ) {
                                    QuestNavState.clearNavHover()
                                }
                            }
                        }
                    }
                    // 快照必须录**整个主窗口**（含内部 Sidebar），因为外部导航胶囊压住的
                    // 正是主窗口的最左边缘；只录右侧内容列会让贴图水平错位 268dp。
                    .spatialPanelRecorder(
                        enabled = panelRecording && navExpanded && !settings.lowOverheadMode,
                        highFrequency = navExpanded
                    )
            ) {
                if (showMesh) {
                    com.omniquest.app.ui.OrganicMeshLightField(
                        palette = com.omniquest.app.ui.OrganicMeshPalettes.forRoute(category, subSection),
                        brightness = settings.ambientMeshBrightness,
                        animationsEnabled = settings.animationsEnabled,
                        lowOverheadMode = settings.lowOverheadMode
                    )
                    if (meshMotion != null) WindowGlassHaloLayer(halos)
                }
                BoxWithConstraints(Modifier.fillMaxSize().padding(start = navInset)) {
                    val toolsHome = category == TopLevelCategory.Tools && subSection == "home"
                    val navTint = if (showMesh) Color.White else tokens.textPrimary
                    val topNavigation = deviceTab && settings.deviceNavigationOnTop
                    val showSidebar = deviceTab && !topNavigation && maxWidth >= 820.dp
                    BackHandler(category == TopLevelCategory.Tools && !toolsHome) { QuestNavState.selectSub("home") }
                    Row(Modifier.fillMaxSize()) {
                        if (deviceTab && !topNavigation && !showSidebar) {
                            DeviceIconNavigation(subSection, horizontal = false, tint = navTint, onSelect = QuestNavState::selectSub)
                        } else if (showSidebar) {
                            SpatialCategorySidebar(
                                title = if (category == TopLevelCategory.Overview) "" else category.label,
                                subtitle = null,
                                centerItems = deviceTab,
                                items = category.subNav.map {
                                    SpatialSidebarItem(
                                        it.id, it.localizedLabel(), it.icon, group = it.group,
                                        selectionAccent = if (deviceTab) {
                                            com.omniquest.app.ui.OrganicMeshPalettes.forRoute(category, it.id).keyLight
                                        } else null
                                    )
                                },
                                selectedId = subSection,
                                onSelect = QuestNavState::selectSub,
                                seamless = showMesh
                            )
                        }

                        val target = category to subSection
                        val smooth = deviceTab && settings.animationsEnabled && !settings.lowOverheadMode
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            if (topNavigation) {
                                DeviceIconNavigation(subSection, horizontal = true, tint = navTint, onSelect = QuestNavState::selectSub)
                            }
                            PageMotion(target, smooth) { (shownCategory, shownSub), motion ->
                                val overview = shownCategory == TopLevelCategory.Overview
                                val spatialSelfHeader = overview && shownSub != "monitor"
                                val ownsLayout = shownCategory == TopLevelCategory.Settings ||
                                    (shownCategory == TopLevelCategory.Tools && shownSub == "home")
                                // Scan screens place motion on their own stage so intro actions stay fixed.
                                val scanScreen = overview && when (shownSub) {
                                    "device", "cleaner", "spacelens", "omniguard_hub", "startup", "qgo_hub", "apps" -> true
                                    else -> false
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .then(if (scanScreen) Modifier else motion)
                                        // 外层 Box 已统一铺设 tokens.windowSurface；此处仅注册 hazeSource，不再叠加第二层底色
                                        .spatialGlassSource(Color.Transparent)
                                        // 规则 1：右侧内容两侧各留 36dp 外边距。
                                        .padding(
                                            start = if (ownsLayout) 0.dp else SpatialDims.ContentHorizontalMargin,
                                            end = if (ownsLayout) 0.dp else SpatialDims.ContentHorizontalMargin,
                                            top = if (ownsLayout) 0.dp else 20.dp
                                        )
                                ) {
                                    if (!ownsLayout) {
                                        if (spatialSelfHeader) {
                                            val inSubPage by com.omniquest.app.ui.SpatialSubPageHostState.inSubPage.collectAsState()
                                            val selfManagedTopBar = scanScreen || shownSub == "cleaner_tools"
                                            val showTopTitle = !inSubPage && !selfManagedTopBar
                                            if (showTopTitle) {
                                                val pageTitle = shownCategory.subNav.firstOrNull { it.id == shownSub }?.localizedLabel().orEmpty()
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(top = 2.dp, bottom = 10.dp)
                                                        .height(40.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = pageTitle,
                                                        color = Color.White.copy(alpha = 0.84f),
                                                        style = MaterialTheme.typography.titleSmall.copy(
                                                            fontSize = 15.sp,
                                                            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
                                                        )
                                                    )
                                                }
                                            }
                                        } else if (shownCategory == TopLevelCategory.Tools) {
                                            dev.questui.QuestNavigationBar(shownCategory.subNav.first { it.id == shownSub }.localizedLabel(),
                                                navigation = {
                                                    dev.questui.VisionGlassButton(onClick = { QuestNavState.selectSub("home") }) {
                                                        Text("返回工具", Modifier.padding(12.dp))
                                                    }
                                                })
                                        } else PageHeader(shownCategory, shownSub, vm, t, showSidebar)
                                    }
                                    Box(Modifier.weight(1f).fillMaxWidth()) {
                                        CompositionLocalProvider(LocalScanMotion provides if (scanScreen) motion else Modifier) {
                                            pageState.SaveableStateProvider("${shownCategory.id}/$shownSub") {
                                                CategoryContent(
                                                    category = shownCategory,
                                                    subSection = shownSub,
                                                    vm = vm,
                                                    onRequestCast = onRequestCast,
                                                    onStopCast = onStopCast,
                                                    settingsCategory = settings.settingsCategory
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                }

                val waveRequest by com.omniquest.app.ui.DistortionWaveHostState.current.collectAsState()
                waveRequest?.let { req ->
                    com.omniquest.app.ui.DistortionWaveOverlay(
                        palette = req.palette,
                        triggerKey = req.id,
                        cornerRadius = 20.dp,
                        originFraction = req.originFraction,
                        onFinished = { com.omniquest.app.ui.DistortionWaveHostState.clear(req.id) },
                        modifier = Modifier.fillMaxSize()
                    )
                }

                toast?.let {
                    Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)) {
                        SpatialOrnamentContainer(frosted = true) {
                            Text(
                                it,
                                color = tokens.textPrimary,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                            )
                        }
                    }
                }

                if (!suppressFirstLaunchDialog) {
                    com.omniquest.app.ui.FirstLaunchQqGroupDialogHost(vm) {
                        if (checkConnections) com.omniquest.app.ui.StartupConnectionCheck(vm)
                    }
                }
            }
        }
    }
}

@Composable
private fun PageHeader(
    category: TopLevelCategory,
    subSection: String,
    vm: OmniQuestViewModel,
    telemetry: com.omniquest.core.model.DeviceTelemetry,
    showSidebar: Boolean
) {
    val tokens = LocalSpatialTokens.current
    val subLabel = category.subNav.firstOrNull { it.id == subSection }?.localizedLabel()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(
                if (showSidebar) subLabel ?: category.label else category.label,
                style = MaterialTheme.typography.displaySmall,
                color = tokens.textPrimary
            )
            if (!showSidebar && subLabel != null) {
                Text(
                    subLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textTertiary
                )
            }
        }
        SpatialOrnamentContainer {
            Text(
                "${vm.staticInfo.questModel.displayName} · ${telemetry.batteryPercent}% · ADB ${telemetry.adbState.name}",
                color = tokens.textSecondary,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }
    }
}

private typealias PageRoute = Pair<TopLevelCategory, String>

// Swap only while invisible. A new selection cancels the previous destination.
@Composable
private fun PageMotion(
    target: PageRoute,
    enabled: Boolean,
    content: @Composable (PageRoute, Modifier) -> Unit
) {
    var shown by remember(target.first, enabled) { mutableStateOf(target) }
    val offset = remember(target.first, enabled) { Animatable(0f) }
    if (enabled) LaunchedEffect(target) {
        if (shown != target) {
            val items = target.first.subNav
            val reverse = shown.first == target.first &&
                items.indexOfFirst { it.id == target.second } < items.indexOfFirst { it.id == shown.second }
            val direction = if (reverse) -1f else 1f
            // Finish an interrupted entrance on its current side, without crossing the center.
            val exit = if (offset.value == 0f) -direction else kotlin.math.sign(offset.value)
            offset.animateTo(exit, tween((250 * (1f - kotlin.math.abs(offset.value))).toInt(), easing = FastOutLinearInEasing))
            shown = target
            offset.snapTo(direction)
            kotlinx.coroutines.delay(30)
        }
        if (offset.value != 0f) offset.animateTo(0f, tween(270, easing = LinearOutSlowInEasing))
    }
    val effects = remember {
        Array(21) { r ->
            if (r == 0 || android.os.Build.VERSION.SDK_INT < 31) null
            else androidx.compose.ui.graphics.BlurEffect(r.toFloat(), r.toFloat(), androidx.compose.ui.graphics.TileMode.Decal)
        }
    }
    val motion = if (!enabled) Modifier else Modifier.graphicsLayer {
        val y = offset.value
        val distance = kotlin.math.abs(y)
        translationY = size.height * 0.30f * y
        alpha = 1f - distance
        renderEffect = effects[(distance * 20f).toInt().coerceIn(0, 20)]
    }
    Box(Modifier.fillMaxSize().clipToBounds()) {
        CompositionLocalProvider(LocalHaloPageOffset provides if (enabled) offset.asState() else null) {
            content(if (enabled) shown else target, motion)
        }
    }
}
