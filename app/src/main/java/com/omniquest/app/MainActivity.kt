package com.omniquest.app

import com.omniquest.core.designsystem.SpatialSidebarItem
import com.omniquest.core.designsystem.SpatialCategorySidebar
import androidx.compose.foundation.layout.BoxWithConstraints
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.omniquest.app.nav.QuestNavShell
import com.omniquest.app.nav.QuestNavState
import com.omniquest.app.nav.SubNav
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
        applyIntent(intent)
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.omniquest.app.homescreen.HomeAppCatalog.start(this)
        applyIntent(intent)
        val spatialWindow = QuestNavState.isXrHeadset()
        if (spatialWindow) configureTranslucentWindow()

        setContent {
            val s by vm.settings.collectAsState()
            val (ambientColor, ambientStatus) = rememberAmbientGlass(
                enabled = spatialWindow && s.matchAmbientColor,
                lowOverhead = s.lowOverheadMode,
                animationsEnabled = s.animationsEnabled
            )
            val toolsHomeNow = QuestNavState.category == TopLevelCategory.Tools && QuestNavState.subSection == "home"
            if (spatialWindow) {
                SystemWindowBlur(window, s.lowOverheadMode || toolsHomeNow)
            }
            // 外部导航窗口在另一个 Activity 里，拿不到这里的 ViewModel；
            // 把材质参数同步到进程内状态桥，让两个窗口的玻璃材质保持一致（规则 3）。
            LaunchedEffect(
                s.themeMode,
                s.glassOpacity,
                s.blurStrength,
                s.lowOverheadMode,
                s.animationsEnabled,
                s.glassSpecularHighlight,
                ambientColor
            ) {
                QuestNavState.syncTheme(
                    themeMode = s.themeMode,
                    glassOpacity = s.glassOpacity,
                    blurStrength = s.blurStrength,
                    lowOverheadMode = s.lowOverheadMode,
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
                CompositionLocalProvider(LocalAmbientGlassStatus provides ambientStatus) {
                    Shell(
                        vm = vm,
                        onRequestCast = {
                            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                            castLauncher.launch(mpm.createScreenCaptureIntent())
                        },
                        onStopCast = {
                            stopService(Intent(this, ScreenCastService::class.java))
                        }
                    )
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

    // 主窗口自己的 HazeState：内容列是源，浮层是消费方。
    val hazeState = remember { HazeState() }

    // 主窗口内容同时要被录成位图快照，供外部导航窗口做双层 Haze 的模糊输入。
    // 只在窗口真正处于前台时录，退到后台立刻停，避免无谓的每帧 toImageBitmap()。
    val lifecycleOwner = LocalLifecycleOwner.current
    val resumed by lifecycleOwner.lifecycle.currentStateAsState()
    val panelRecording = resumed.isAtLeast(Lifecycle.State.RESUMED)
    val navExpanded = QuestNavState.navExpanded

    val toolsHomeRoot = category == TopLevelCategory.Tools && subSection == "home"

    QuestNavShell(
        selected = category,
        onSelect = QuestNavState::select
    ) {
        CompositionLocalProvider(LocalSpatialHazeState provides hazeState) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(if (toolsHomeRoot) Color.Transparent else tokens.windowSurface)
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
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
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val toolsHome = category == TopLevelCategory.Tools && subSection == "home"
                    val ownsLayout = category == TopLevelCategory.Settings || toolsHome
                    val hasSubNav = category != TopLevelCategory.Tools && category.subNav.size > 1 &&
                        !(category == TopLevelCategory.Apps && subSection == "drawer")
                    val showSidebar = hasSubNav && maxWidth >= 820.dp
                    BackHandler(category == TopLevelCategory.Tools && !toolsHome) { QuestNavState.selectSub("home") }
                    Row(Modifier.fillMaxSize()) {
                        if (showSidebar) {
                            SpatialCategorySidebar(
                                title = category.label,
                                items = category.subNav.map { SpatialSidebarItem(it.id, it.label, it.icon, group = it.group) },
                                selectedId = subSection,
                                onSelect = QuestNavState::selectSub
                            )
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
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
                                if (category == TopLevelCategory.Tools) {
                                    dev.questui.QuestNavigationBar(category.subNav.first { it.id == subSection }.label,
                                        navigation = {
                                            dev.questui.VisionGlassButton(onClick = { QuestNavState.selectSub("home") }) {
                                                Text("返回工具", Modifier.padding(12.dp))
                                            }
                                        })
                                } else PageHeader(category, subSection, vm, t, showSidebar)
                            }
                            if (hasSubNav && !showSidebar) DrawerNavigation(category.subNav, subSection)
                            if (category == TopLevelCategory.Apps && subSection == "drawer") {
                                DrawerNavigation(category.subNav.drop(1))
                            }
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                pageState.SaveableStateProvider("${category.id}/$subSection") {
                                    CategoryContent(
                                        category = category,
                                        subSection = subSection,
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

                toast?.let {
                    Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp)) {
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

                // 规则 1 + interface-patterns：常用跨页操作放主窗口底部居中的悬浮工具栏（Ornament），
                // 与窗口底边重叠 20dp。它消费主窗口自己的 HazeState，是主窗口内双层磨砂的消费方：
                // 内容从它下面穿过，模糊才有真实输入；这也是它必须贴在内容之上而不是挤占内容高度的原因。
                BottomFloatingToolbar(
                    actions = listOf(
                        ToolbarAction(
                            id = "quick",
                            label = "快捷操作",
                            icon = Icons.Rounded.Bolt,
                            onClick = {
                                QuestNavState.navigate(TopLevelCategory.Overview, "quick")
                            }
                        ),
                        ToolbarAction(
                            id = "apps",
                            label = "应用",
                            icon = Icons.Rounded.Apps,
                            onClick = {
                                QuestNavState.navigate(TopLevelCategory.Apps, "drawer")
                            }
                        ),
                        ToolbarAction(
                            id = "monitor",
                            label = "性能监控",
                            icon = Icons.Rounded.Speed,
                            onClick = {
                                QuestNavState.navigate(TopLevelCategory.Performance, "monitor")
                            }
                        ),
                        ToolbarAction(
                            id = "cast",
                            label = "投屏",
                            icon = Icons.Rounded.Cast,
                            onClick = {
                                QuestNavState.navigate(TopLevelCategory.Tools, "cast")
                            }
                        ),
                        ToolbarAction(
                            id = "settings",
                            label = "设置",
                            icon = Icons.Rounded.Settings,
                            onClick = {
                                QuestNavState.navigate(TopLevelCategory.Settings, "settings")
                            }
                        )
                    ),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = SpatialDims.ToolbarBottomOverlap)
                )
            }
        }
    }
}

@Composable
private fun DrawerNavigation(items: List<SubNav>, current: String? = null) {
    androidx.compose.foundation.lazy.LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 12.dp)
    ) {
        items(items, key = { it.id }) { item ->
            com.omniquest.core.designsystem.SpatialActionButton(
                text = item.label,
                enabled = item.id != current,
                onClick = { QuestNavState.selectSub(item.id) }
            )
        }
    }
}

/** 底部悬浮工具栏的单个动作。 */
private data class ToolbarAction(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit
)

/**
 * 主窗口底部居中的悬浮工具栏（Ornament）。
 *
 * 规则 1：常用跨页操作放这里；规则 3：热区至少 48dp、相邻控件至少 4dp 间距。
 * 材质是主窗口内的双层 Haze：内容列是 `hazeSource`，本容器是 `hazeEffect` 消费方。
 */
@Composable
private fun BottomFloatingToolbar(
    actions: List<ToolbarAction>,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSpatialTokens.current
    SpatialOrnamentContainer(modifier = modifier, cornerRadius = SpatialDims.PanelCornerRadius, frosted = true) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            actions.forEach { action ->
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                Box(
                    modifier = Modifier
                        .size(SpatialDims.MinTouchTarget)
                        .clip(SpatialPillShape)
                        .background(if (hovered) tokens.hoverFill else Color.Transparent)
                        .hoverable(interaction)
                        .clickable(interactionSource = interaction, indication = null) { action.onClick() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = action.icon,
                        contentDescription = action.label,
                        tint = if (hovered) tokens.textPrimary else tokens.textSecondary,
                        modifier = Modifier.size(22.dp)
                    )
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
    val subLabel = category.subNav.firstOrNull { it.id == subSection }?.label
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
