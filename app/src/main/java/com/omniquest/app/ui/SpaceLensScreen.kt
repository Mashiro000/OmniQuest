package com.omniquest.app.ui

import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BubbleChart
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SortByAlpha
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.cleaner.StorageChild as SpaceLensNode
import com.omniquest.app.cleaner.readTree
import com.omniquest.app.nav.QuestNavState
import com.omniquest.app.nav.TopLevelCategory
import dev.questui.QuestScrollIndicator
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SpaceLensScreen(vm: OmniQuestViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rootDir = remember { Environment.getExternalStorageDirectory().absolutePath }

    var currentPath by remember { mutableStateOf(rootDir) }
    var history by remember { mutableStateOf(listOf(rootDir)) }
    var historyIndex by remember { mutableIntStateOf(0) }
    var inventory by remember { mutableStateOf<List<SpaceLensNode>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var activePath by remember { mutableStateOf<String?>(null) }
    var warning by remember { mutableStateOf<String?>(null) }
    var showHidden by remember { mutableStateOf(false) }
    var byName by remember { mutableStateOf(false) }
    var zoomDirection by remember { mutableIntStateOf(1) } // +1 进入/前进，-1 返回/后退

    val nodes = remember(inventory, showHidden, byName) {
        val visible = inventory.filter { showHidden || !it.name.startsWith('.') }
        if (byName) visible.sortedBy { it.name.lowercase() } else visible.sortedByDescending { it.sizeBytes }
    }
    val scrollState = rememberScrollState()
    var scanJob by remember { mutableStateOf<Job?>(null) }
    val scanDone = rememberModuleScanCompleted("spacelens")
    val connection by vm.container.shizuku.status.collectAsState()
    val cleaner by vm.container.cleaner.state.collectAsState()
    val telemetry by vm.telemetry.collectAsState()

    val dirCache = remember { mutableMapOf<String, Pair<List<SpaceLensNode>, String?>>() }
    var fullTree by remember { mutableStateOf<Map<String, List<SpaceLensNode>>>(emptyMap()) }
    var scanProgressDirs by remember { mutableIntStateOf(0) }
    var scanProgressFiles by remember { mutableIntStateOf(0) }
    var scanProgressBytes by remember { mutableStateOf(0L) }
    var scanProgressPath by remember { mutableStateOf("") }
    var lastObservedVolumeRev by remember { mutableStateOf(cleaner.volumeRevision) }
    var generation by remember { mutableStateOf(0L) }
    var failed by remember { mutableStateOf(false) }

    fun stopScan() {
        generation++
        val activeJob = scanJob
        scanJob = null
        activeJob?.cancel()
        loading = false
        failed = fullTree.isEmpty()
        warning = if (fullTree.isEmpty()) "扫描已取消" else warning
    }

    fun openCachedDir(dirPath: String, recordHistory: Boolean = true, directionOverride: Int? = null) {
        val segments = dirPath.split('/')
        if (dirPath != rootDir && (!dirPath.startsWith("$rootDir/") || ".." in segments)) return
        val oldDepth = currentPath.removePrefix(rootDir).split('/').count { it.isNotEmpty() }
        val newDepth = dirPath.removePrefix(rootDir).split('/').count { it.isNotEmpty() }
        zoomDirection = directionOverride ?: when {
            newDepth > oldDepth -> 1
            newDepth < oldDepth -> -1
            else -> 1
        }
        if (recordHistory && dirPath != currentPath) {
            history = history.take(historyIndex + 1) + dirPath
            historyIndex = history.lastIndex
        }
        currentPath = dirPath
        val children = fullTree[dirPath] ?: dirCache[dirPath]?.first.orEmpty()
        inventory = children
        selectedPaths = emptySet()
        activePath = null
        loading = false
        failed = false
    }

    fun startFullScan() {
        val request = ++generation
        scanJob?.cancel()
        loading = true
        failed = false
        warning = null
        inventory = emptyList()
        selectedPaths = emptySet()
        activePath = null
        scanProgressDirs = 0
        scanProgressFiles = 0
        scanProgressBytes = 0L
        scanProgressPath = ""
        history = listOf(rootDir)
        historyIndex = 0
        currentPath = rootDir

        val job = scope.launch {
            try {
                val res = com.omniquest.app.cleaner.scanFullStorageTree(
                    rootDir = File(rootDir),
                    shell = vm.container.shizuku,
                ) { prog ->
                    withContext(Dispatchers.Main.immediate) {
                        if (generation == request) {
                            scanProgressDirs = prog.dirsScanned
                            scanProgressFiles = prog.filesScanned
                            scanProgressBytes = prog.bytesScanned
                            scanProgressPath = prog.currentPath
                        }
                    }
                }
                if (generation != request) return@launch
                fullTree = res.childrenByDir
                dirCache.clear()
                res.childrenByDir.forEach { (k, v) -> dirCache[k] = v to res.warning }
                warning = res.warning
                failed = res.unreadable
                inventory = res.childrenByDir[rootDir].orEmpty()
                if (!failed) {
                    SpatialScanSession.markCompleted("spacelens")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (generation == request) {
                    failed = true
                    warning = "读取失败，请检查权限后重试"
                }
            } finally {
                if (generation == request) {
                    if (scanJob == coroutineContext[Job]) scanJob = null
                    loading = false
                }
            }
        }
        scanJob = job
    }

    fun loadDirectory(
        dirPath: String,
        keepCurrent: Boolean = false,
        recordHistory: Boolean = true,
        directionOverride: Int? = null
    ) {
        if (!keepCurrent && fullTree.isNotEmpty()) {
            openCachedDir(dirPath, recordHistory, directionOverride)
        } else {
            startFullScan()
        }
    }

    val canGoBack = historyIndex > 0 || currentPath != rootDir
    val canGoForward = historyIndex < history.lastIndex

    fun goBack() {
        when {
            historyIndex > 0 -> {
                historyIndex--
                loadDirectory(history[historyIndex], recordHistory = false, directionOverride = -1)
            }
            currentPath != rootDir -> {
                val parent = File(currentPath).parent ?: rootDir
                loadDirectory(if (parent.startsWith(rootDir)) parent else rootDir, directionOverride = -1)
            }
        }
    }

    fun goForward() {
        if (historyIndex < history.lastIndex) {
            historyIndex++
            loadDirectory(history[historyIndex], recordHistory = false, directionOverride = 1)
        }
    }

    val hasLensContent = inventory.isNotEmpty() || failed || warning != null
    LaunchedEffect(cleaner.volumeRevision) {
        if (cleaner.volumeRevision != lastObservedVolumeRev) {
            lastObservedVolumeRev = cleaner.volumeRevision
            dirCache.clear()
            if (scanDone || hasLensContent) {
                loadDirectory(currentPath, keepCurrent = true, recordHistory = false)
            }
        }
    }
    LaunchedEffect(currentPath, showHidden, byName) { scrollState.scrollTo(0) }

    BackHandler(enabled = loading || canGoBack) {
        if (loading) stopScan()
        else goBack()
    }

    val lensPhase = when {
        loading && inventory.isEmpty() -> SpatialScanPhase.SCANNING
        loading || inventory.isNotEmpty() || failed || warning != null -> SpatialScanPhase.RESULTS
        else -> SpatialScanPhase.IDLE
    }

    val totalBytes = remember(nodes) { nodes.sumOf { it.sizeBytes } }
    val relPath = currentPath.removePrefix(rootDir).trimStart('/')
    val chosenNodes = remember(nodes, selectedPaths) { nodes.filter { it.path in selectedPaths } }

    fun openNode(node: SpaceLensNode) {
        if (node.isDirectory) loadDirectory(node.path)
        else if (!node.partial) {
            selectedPaths = if (node.path in selectedPaths) selectedPaths - node.path else selectedPaths + node.path
        }
    }

    fun triggerRemove() {
        if (loading || chosenNodes.isEmpty() || cleaner.scanning || cleaner.executing) return
        val request = generation
        val manager = vm.container.cleaner
        manager.startUnifiedScan {
            if (request != generation || scope.coroutineContext[Job]?.isActive != true) return@startUnifiedScan
            val matching = manager.state.value.scanResult.items.filter { item ->
                item.safety.canClean && chosenNodes.any { n ->
                    item.path == n.path || (n.isDirectory && item.path.startsWith(n.path + "/"))
                }
            }
            manager.applySmartPlanSelection(matching.map { it.id }.toSet())
            if (matching.isEmpty()) vm.showNotice("所选范围没有可清理的候选")
            else QuestNavState.navigate(TopLevelCategory.Overview, "cleaner")
        }
    }

    val pathLabel = if (relPath.isEmpty()) "内部存储" else "内部存储 › " + relPath.replace("/", " › ")
    val animated = QuestNavState.animationsEnabled && !QuestNavState.lowOverheadMode

    val usedBytesEstimate = remember(rootDir) {
        runCatching {
            val sf = android.os.StatFs(rootDir)
            (sf.totalBytes - sf.availableBytes).coerceAtLeast(1L)
        }.getOrDefault(0L)
    }
    val realProgressFraction = if (usedBytesEstimate > 0L && scanProgressBytes > 0L) {
        (scanProgressBytes.toFloat() / usedBytesEstimate.toFloat()).coerceIn(0f, 0.99f)
    } else 0f

    SpatialScanStageContainer(
        phase = lensPhase,
        title = "可视化透视目录占用\n精准定位空间杀手",
        subtitle = "一次性扫描全部目录建立索引，点击任意文件夹秒开不重复扫描",
        accentPrimary = Color(0xFF22D3EE),
        accentSecondary = Color(0xFF60A5FA),
        emblemStyle = EmblemStyle.LENS_RADAR,
        features = listOf(
            ScanFeatureHighlight(Icons.Rounded.BubbleChart, "比例气泡", "仅展示最大 8 项"),
            ScanFeatureHighlight(Icons.Rounded.Folder, "全量索引", "扫描一次全局秒开"),
            ScanFeatureHighlight(Icons.Rounded.DeleteSweep, "收集移除", "顶栏一键复核清理"),
            ScanFeatureHighlight(Icons.Rounded.FolderOpen, "OmniFiles", "一键跳转文件管理")
        ),
        scanButtonLabel = "开始扫描",
        statusHint = if (connection.connected) "Shizuku 已就绪 · 可完整扫描 Android" else "未进行透视扫描",
        scanningTitle = if (realProgressFraction > 0f) {
            "正在全量扫描存储 · ${(realProgressFraction * 100f).toInt()}%"
        } else {
            "正在全量扫描存储…"
        },
        scanningDetail = buildString {
            append("已扫描 $scanProgressDirs 个目录 · $scanProgressFiles 个文件 · ")
            append(formatSpaceLensBytes(scanProgressBytes))
            if (usedBytesEstimate > 0L) {
                append(" / ")
                append(formatSpaceLensBytes(usedBytesEstimate))
            }
            if (scanProgressPath.isNotBlank()) {
                append("\n")
                append(scanProgressPath)
            }
        },
        onStartScan = { startFullScan() },
        onCancelScan = { stopScan() },
        scanningContent = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 40.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(realProgressFraction.coerceAtLeast(0.02f))
                            .clip(CircleShape)
                            .background(Color(0xFF22D3EE)),
                    )
                }
                Text(
                    text = "已索引 $scanProgressDirs 目录 · $scanProgressFiles 文件 · " +
                        "${formatSpaceLensBytes(scanProgressBytes)}" +
                        if (usedBytesEstimate > 0L) " / ${formatSpaceLensBytes(usedBytesEstimate)}" else "",
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 12.sp,
                )
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 6.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // —— 顶栏：极简 Title + 返回/重新开始 + 紧凑操作按钮（含移除，无冗余大段文字） ——
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.align(Alignment.CenterStart),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    RestartScanPill(label = "重新开始") {
                        stopScan()
                        warning = null
                        failed = false
                        currentPath = rootDir
                        history = listOf(rootDir)
                        historyIndex = 0
                        fullTree = emptyMap()
                        dirCache.clear()
                        inventory = emptyList()
                        activePath = null
                        SpatialScanSession.reset("spacelens")
                    }
                }

                Text(
                    text = "空间透镜",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.Center)
                )

                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val removeEnabled = !loading && chosenNodes.isNotEmpty() && !cleaner.scanning && !cleaner.executing
                    GlassPillButton(
                        text = when {
                            cleaner.scanning -> "扫描中…"
                            chosenNodes.isNotEmpty() -> "移除 (${chosenNodes.size})"
                            else -> "移除"
                        },
                        icon = Icons.Rounded.DeleteOutline,
                        primary = removeEnabled,
                        compact = true,
                        enabled = removeEnabled,
                        onClick = { triggerRemove() }
                    )
                    CompactIconPill(
                        icon = Icons.Rounded.Refresh,
                        contentDescription = "刷新",
                        onClick = {
                            if (loading) stopScan()
                            else loadDirectory(currentPath, keepCurrent = true, recordHistory = false)
                        }
                    )
                    CompactIconPill(
                        icon = if (showHidden) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                        contentDescription = if (showHidden) "隐藏点文件" else "显示隐藏项",
                        active = showHidden,
                        onClick = {
                            showHidden = !showHidden
                            selectedPaths = emptySet()
                        }
                    )
                    CompactIconPill(
                        icon = Icons.Rounded.SortByAlpha,
                        contentDescription = if (byName) "切换为按大小排序" else "切换为按名称排序",
                        active = byName,
                        onClick = { byName = !byName }
                    )
                }
            }

            // —— 路径导航条（< > + 路径） + 图形化空间条（替代大段文字） ——
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    NavHistoryButton(
                        icon = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = "后退",
                        enabled = canGoBack,
                        onClick = ::goBack
                    )
                    NavHistoryButton(
                        icon = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "前进",
                        enabled = canGoForward,
                        onClick = ::goForward
                    )
                }

                Icon(
                    imageVector = Icons.Rounded.Storage,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.78f),
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = pathLabel,
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                // 图形化空间占用条（替代顶部一大段文字）
                SpaceCapacityBar(
                    scannedBytes = totalBytes,
                    storageTotalBytes = telemetry.storageTotalBytes,
                    partial = warning != null || nodes.any { it.partial },
                    loading = loading
                )
            }

            // —— 主体：左底色无边框 Treemap + 右无底无边框分栏列表 + quest-ui 滚动条 ——
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                // 左侧：无外框、无底色，纯圆形气泡集群（当前页面主题色 + 80% 透明度）
                Box(
                    modifier = Modifier
                        .weight(0.47f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedContent(
                        targetState = currentPath,
                        transitionSpec = {
                            if (!animated) {
                                fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                            } else if (zoomDirection >= 0) {
                                (scaleIn(
                                    initialScale = 0.84f,
                                    animationSpec = tween(320, easing = FastOutSlowInEasing),
                                    transformOrigin = TransformOrigin.Center
                                ) + fadeIn(tween(260))) togetherWith (scaleOut(
                                    targetScale = 1.16f,
                                    animationSpec = tween(260, easing = FastOutSlowInEasing),
                                    transformOrigin = TransformOrigin.Center
                                ) + fadeOut(tween(200)))
                            } else {
                                (scaleIn(
                                    initialScale = 1.15f,
                                    animationSpec = tween(320, easing = FastOutSlowInEasing),
                                    transformOrigin = TransformOrigin.Center
                                ) + fadeIn(tween(260))) togetherWith (scaleOut(
                                    targetScale = 0.85f,
                                    animationSpec = tween(260, easing = FastOutSlowInEasing),
                                    transformOrigin = TransformOrigin.Center
                                ) + fadeOut(tween(200)))
                            }
                        },
                        label = "space_lens_bubble_zoom"
                    ) { pathKey ->
                        if (pathKey != currentPath || nodes.isEmpty()) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    text = when {
                                        failed -> "暂时无法显示目录"
                                        loading -> "正在测算目录占用…"
                                        inventory.isNotEmpty() -> "仅有隐藏项"
                                        warning != null -> "当前权限下没有可见项目"
                                        else -> "当前目录为空"
                                    },
                                    color = Color.White.copy(alpha = 0.72f),
                                    fontSize = 14.sp
                                )
                            }
                        } else {
                            BoxWithConstraints(Modifier.fillMaxSize()) {
                                val w = maxWidth.value
                                val h = maxHeight.value
                                val topBubbleNodes = remember(nodes) {
                                    nodes.sortedByDescending { it.sizeBytes }.take(8)
                                }
                                val bubbles = remember(topBubbleNodes, w, h) {
                                    computeCirclePacking(topBubbleNodes, width = w, height = h, gap = 8f)
                                }
                                Box(Modifier.fillMaxSize()) {
                                    bubbles.forEach { bubble ->
                                        val node = bubble.node
                                        val diameterDp = bubble.r * 2f
                                        val isSelected = node.path in selectedPaths
                                        val isHighlighted = node.path == activePath
                                        SpaceLensCircleBubble(
                                            node = node,
                                            diameterDp = diameterDp,
                                            selected = isSelected,
                                            highlighted = isHighlighted,
                                            animated = animated,
                                            modifier = Modifier
                                                .offset(
                                                    x = (bubble.cx - bubble.r).dp,
                                                    y = (bubble.cy - bubble.r).dp
                                                )
                                                .size(diameterDp.dp),
                                            onHover = { hovering ->
                                                activePath = if (hovering) node.path else if (activePath == node.path) null else activePath
                                            },
                                            onClick = { openNode(node) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 右侧：无底、无边框的分栏列表 + quest-ui QuestScrollIndicator
                Row(
                    modifier = Modifier
                        .weight(0.53f)
                        .fillMaxHeight(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (nodes.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (loading) "正在读取目录清单…" else "当前无可显示项目",
                                color = Color.White.copy(alpha = 0.60f),
                                fontSize = 13.5.sp
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .verticalScroll(scrollState)
                                .padding(vertical = 2.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            nodes.forEach { node ->
                                key(node.path) {
                                    val checked = node.path in selectedPaths
                                    val highlighted = node.path == activePath
                                    SpaceLensListRow(
                                        node = node,
                                        checked = checked,
                                        highlighted = highlighted,
                                        onHover = { hovering ->
                                            activePath = if (hovering) node.path else if (activePath == node.path) null else activePath
                                        },
                                        onToggleCheck = {
                                            selectedPaths = if (checked) selectedPaths - node.path else selectedPaths + node.path
                                        },
                                        onOpen = { openNode(node) }
                                    )
                                }
                            }
                        }
                    }

                    QuestScrollIndicator(
                        state = scrollState,
                        label = "空间透镜列表滚动条",
                        modifier = Modifier
                            .fillMaxHeight()
                            .padding(vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun NavHistoryButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = if (enabled) 0.13f else 0.05f))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White.copy(alpha = if (enabled) 0.92f else 0.30f),
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun CompactIconPill(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(
                if (active) Color(0xFF38BDF8).copy(alpha = 0.28f)
                else Color.White.copy(alpha = 0.12f)
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (active) Color(0xFFE0F7FF) else Color.White.copy(alpha = 0.88f),
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun SpaceCapacityBar(
    scannedBytes: Long,
    storageTotalBytes: Long,
    partial: Boolean,
    loading: Boolean
) {
    val total = storageTotalBytes.takeIf { it > 0L } ?: (scannedBytes * 1.25f).toLong().coerceAtLeast(1L)
    val fraction = (scannedBytes.toFloat() / total.toFloat()).coerceIn(0.03f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = if (scannedBytes > 0L) fraction else 0f,
        animationSpec = tween(420, easing = FastOutSlowInEasing),
        label = "space_capacity_fraction"
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (partial && !loading) {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = "部分目录受限",
                tint = Color(0xFFFFCC80),
                modifier = Modifier.size(15.dp)
            )
        }
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = buildString {
                    if (loading && scannedBytes == 0L) append("统计中…")
                    else {
                        if (partial) append("≥ ")
                        append(formatCleanerBytes(scannedBytes))
                        if (storageTotalBytes > 0L) append(" / ${formatCleanerBytes(storageTotalBytes)}")
                    }
                },
                color = Color.White.copy(alpha = 0.86f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
            Canvas(
                modifier = Modifier
                    .width(156.dp)
                    .height(6.dp)
            ) {
                val r = size.height / 2f
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.16f),
                    cornerRadius = CornerRadius(r, r)
                )
                if (animatedFraction > 0f) {
                    val fillW = (size.width * animatedFraction).coerceAtLeast(size.height)
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            listOf(Color(0xFF38BDF8), Color(0xFF34D399))
                        ),
                        size = Size(fillW, size.height),
                        cornerRadius = CornerRadius(r, r)
                    )
                }
            }
        }
    }
}

@Composable
private fun SpaceLensCircleBubble(
    node: SpaceLensNode,
    diameterDp: Float,
    selected: Boolean,
    highlighted: Boolean,
    animated: Boolean,
    modifier: Modifier,
    onHover: (Boolean) -> Unit,
    onClick: () -> Unit
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    LaunchedEffect(hovered) { onHover(hovered) }

    val scale by animateFloatAsState(
        targetValue = if (hovered || highlighted) 1.04f else 1f,
        animationSpec = if (animated) spring(stiffness = Spring.StiffnessMediumLow) else tween(0),
        label = "circle_bubble_scale"
    )

    // 当前页面主题色 + 80% 透明度，去除杂色与常态边框
    val pageBase = OrganicMeshPalettes.SpaceLens.midBase
    val fillAlpha = when {
        selected -> 0.90f
        highlighted || hovered -> 0.88f
        else -> 0.80f
    }

    val showIcon = diameterDp >= 86f
    val showSubtitle = diameterDp >= 56f
    val showLabel = diameterDp >= 34f

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(pageBase.copy(alpha = fillAlpha))
            .then(
                if (selected) Modifier.border(1.5.dp, Color.White.copy(alpha = 0.80f), CircleShape)
                else Modifier
            )
            .hoverable(interactions)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        if (showLabel) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (diameterDp >= 120f) 4.dp else 1.dp)
            ) {
                if (showIcon) {
                    val iconSize = (diameterDp * 0.28f).coerceIn(22f, 44f).dp
                    Icon(
                        imageVector = if (node.isDirectory) Icons.Rounded.Folder else Icons.AutoMirrored.Rounded.InsertDriveFile,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.90f),
                        modifier = Modifier.size(iconSize)
                    )
                }
                Text(
                    text = node.name,
                    color = Color.White,
                    fontSize = when {
                        diameterDp >= 130f -> 13.sp
                        diameterDp >= 80f -> 11.sp
                        else -> 9.sp
                    },
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                    overflow = TextOverflow.Ellipsis
                )
                if (showSubtitle) {
                    Text(
                        text = node.sizeLabel(),
                        color = Color.White.copy(alpha = 0.82f),
                        fontSize = if (diameterDp >= 130f) 11.5.sp else 9.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun SpaceLensListRow(
    node: SpaceLensNode,
    checked: Boolean,
    highlighted: Boolean,
    onHover: (Boolean) -> Unit,
    onToggleCheck: () -> Unit,
    onOpen: () -> Unit
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    LaunchedEffect(hovered) { onHover(hovered) }

    val rowShape = RoundedCornerShape(12.dp)
    // 右侧选项默认无底、无边框；仅选中或悬停时显示柔和底色
    val bgColor = when {
        checked -> Color.White.copy(alpha = 0.16f)
        highlighted || hovered -> Color.White.copy(alpha = 0.09f)
        else -> Color.Transparent
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(bgColor)
            .hoverable(interactions)
            .clickable(onClick = onOpen)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 左侧圆形勾选
        val canCheck = !node.partial || node.isDirectory
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(if (checked) Color(0xFF38BDF8) else Color.Transparent)
                .border(
                    width = 1.2.dp,
                    color = if (checked) Color(0xFF38BDF8) else Color.White.copy(alpha = if (canCheck) 0.34f else 0.15f),
                    shape = CircleShape
                )
                .clickable(enabled = canCheck, onClick = onToggleCheck),
            contentAlignment = Alignment.Center
        ) {
            if (checked) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "已选中",
                    tint = Color(0xFF061624),
                    modifier = Modifier.size(13.dp)
                )
            }
        }

        // 蓝色玻璃风格目录/文件图标
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(
                    Brush.verticalGradient(
                        if (node.isDirectory) listOf(Color(0xFF56B7FF).copy(alpha = 0.42f), Color(0xFF2B7CE0).copy(alpha = 0.24f))
                        else listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.08f))
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (node.isDirectory) Icons.Rounded.Folder else Icons.AutoMirrored.Rounded.InsertDriveFile,
                contentDescription = null,
                tint = if (node.isDirectory) Color(0xFF9AD9FF) else Color.White.copy(alpha = 0.88f),
                modifier = Modifier.size(20.dp)
            )
        }

        // 名称 + 副信息
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = node.name,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = if (checked || highlighted || hovered) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = when {
                    node.pending -> "正在统计大小…"
                    node.partial && node.isDirectory -> "部分受限"
                    node.partial -> "受限文件"
                    node.isDirectory -> "文件夹"
                    else -> "文件"
                },
                color = Color.White.copy(alpha = 0.54f),
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // 右侧大小 + 目录箭头
        Text(
            text = node.sizeLabel(),
            color = Color.White.copy(alpha = 0.90f),
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium
        )
        if (node.isDirectory) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = "进入目录",
                tint = Color.White.copy(alpha = 0.52f),
                modifier = Modifier.size(18.dp)
            )
        } else {
            Spacer(Modifier.width(18.dp))
        }
    }
}

private fun SpaceLensNode.sizeLabel(): String = when {
    pending && sizeBytes == 0L -> "统计中"
    pending -> "${formatCleanerBytes(sizeBytes)}…"
    partial && sizeBytes == 0L -> "未知"
    partial -> "≥ ${formatCleanerBytes(sizeBytes)}"
    else -> formatCleanerBytes(sizeBytes)
}

private fun formatSpaceLensBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format("%.2f GB", bytes / gb)
        bytes >= mb -> String.format("%.1f MB", bytes / mb)
        bytes >= kb -> String.format("%.0f KB", bytes / kb)
        else -> "$bytes B"
    }
}
