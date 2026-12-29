package com.omniquest.app.ui.cleaner

import com.omniquest.app.cleaner.CleanerScanPhase
import com.omniquest.app.cleaner.Verdict
import com.omniquest.app.cleaner.zeroResultExplanation

import com.omniquest.app.ui.OrganicMeshPalettes
import com.omniquest.app.ui.PageGlassIcon
import com.omniquest.app.R
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import com.omniquest.app.nav.QuestNavState
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoDelete
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderDelete
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.ui.CleanActionBtn
import com.omniquest.app.ui.EmblemStyle
import com.omniquest.app.ui.GlassPillButton
import com.omniquest.app.ui.GlowingModuleIcon
import com.omniquest.app.ui.MasterDetailNavItem
import com.omniquest.app.ui.RestartScanPill
import com.omniquest.app.ui.ScanCapsuleButton
import com.omniquest.app.ui.ScanFeatureHighlight
import com.omniquest.app.ui.SpatialMasterDetailShell
import com.omniquest.app.ui.SpatialScanPhase
import com.omniquest.app.ui.SpatialScanStageContainer
import com.omniquest.app.ui.SpatialSubPageTopBar
import com.omniquest.app.ui.formatCleanerBytes
import com.omniquest.core.designsystem.XrSwitch
import kotlinx.coroutines.delay

/**
 * 1. 垃圾清理首页（极简沉浸式 CleanMyMac 入口，仅保留扫描主操作与三项范围说明）。
 */
@Composable
internal fun CleanerHomeView(
    status: String,
    onTools: () -> Unit,
    onStartScan: () -> Unit,
) {
    SpatialScanStageContainer(
        phase = SpatialScanPhase.IDLE,
        title = "建议定期清理存储缓存\n释放更多头显可用空间",
        subtitle = "检查缓存、过期日志、临时文件与安装包，清理前可逐项复核",
        accentPrimary = Color(0xFF4ADE80),
        accentSecondary = Color(0xFF22D3EE),
        emblemStyle = EmblemStyle.HEX_CLEANER,
        features = emptyList(),
        scanButtonLabel = "开始扫描",
        statusHint = status,
        scanningTitle = "正在扫描存储空间...",
        scanningDetail = "",
        onStartScan = onStartScan,
        secondaryActionLabel = "更多工具",
        onSecondaryAction = onTools
    ) {}
}

/**
 * 2. 扫描过程页（左环形进度 + 4 分类实时进度行 + 当前路径 + 停止扫描，右 3D 玻璃扫把脉冲光环）。
 */
@Composable
internal fun CleanerScanningView(
    stageText: String,
    currentTarget: String,
    scannedFiles: Int,
    foundBytes: Long,
    onCancel: () -> Unit,
    phase: CleanerScanPhase = CleanerScanPhase.PREPARING,
    phaseDone: Int = 0,
    phaseTotal: Int = -1,
    dirsVisited: Int = 0,
    recommendBytes: Long = 0L,
    reviewBytes: Long = 0L,
    protectedCount: Int = 0,
    unreadableCount: Int = 0,
    overallProgress: Float = -1f
) {
    // 优先使用扫描引擎产出的单调真实总进度（0% → 100%），彻底移除 UI 定时器假递增
    val rawPhaseProgress = if (overallProgress >= 0f) {
        overallProgress.coerceIn(0.02f, 1.0f)
    } else when (phase) {
        CleanerScanPhase.PREPARING -> 0.06f
        CleanerScanPhase.PACKAGE_LIST -> {
            val sub = if (phaseTotal > 0) (phaseDone.toFloat() / phaseTotal.toFloat()).coerceIn(0f, 1f) else 0.5f
            0.10f + 0.12f * sub
        }
        CleanerScanPhase.SHARED_STORAGE -> {
            val sub = if (phaseTotal > 0) {
                (phaseDone.toFloat() / phaseTotal.toFloat()).coerceIn(0f, 1f)
            } else {
                (1f - 1f / (1f + scannedFiles / 400f)).coerceIn(0f, 0.92f)
            }
            0.22f + 0.42f * sub
        }
        CleanerScanPhase.APP_CACHE -> {
            val sub = if (phaseTotal > 0) {
                (phaseDone.toFloat() / phaseTotal.toFloat()).coerceIn(0f, 1f)
            } else {
                (1f - 1f / (1f + scannedFiles / 800f)).coerceIn(0f, 0.92f)
            }
            0.64f + 0.22f * sub
        }
        CleanerScanPhase.SYSTEM_JUNK -> 0.90f
        CleanerScanPhase.FINISHING -> 0.97f
    }
    var highestProgress by remember { mutableStateOf(0.02f) }
    if (rawPhaseProgress > highestProgress) {
        highestProgress = rawPhaseProgress
    }
    val progressFraction = highestProgress.coerceIn(0.02f, 1.0f)

    val categories = listOf(
        Triple(Icons.Rounded.Memory, "读取已安装应用清单", CleanerScanPhase.PACKAGE_LIST),
        Triple(Icons.Rounded.Storage, "共享存储 · 临时文件与日志", CleanerScanPhase.SHARED_STORAGE),
        Triple(Icons.Rounded.CleaningServices, "应用缓存 · 卸载残留", CleanerScanPhase.APP_CACHE),
        Triple(Icons.Rounded.Schedule, "结果汇总", CleanerScanPhase.FINISHING)
    )
    val summaryText = buildList {
        val totalFound = (recommendBytes + reviewBytes).takeIf { it > 0L } ?: foundBytes
        if (totalFound > 0L) add("已发现 ${formatCleanerBytes(totalFound)}")
        if (scannedFiles > 0) add("已检查 $scannedFiles 项")
    }.joinToString(" · ").ifBlank { "正在扫描可清理项目" }

    SpatialScanStageContainer(
        phase = SpatialScanPhase.SCANNING,
        title = "垃圾清理",
        subtitle = "",
        accentPrimary = Color(0xFF4ADE80),
        accentSecondary = Color(0xFF10B981),
        emblemStyle = EmblemStyle.HEX_CLEANER,
        features = emptyList(),
        scanningTitle = stageText.ifBlank { "正在扫描存储空间..." },
        scanningDetail = "",
        onStartScan = {},
        onCancelScan = onCancel,
        scanningContent = {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 20.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(48.dp)
            ) {
                Column(
                    modifier = Modifier.weight(0.53f).verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    Text(
                        text = stageText.ifBlank { "正在准备扫描…" },
                        color = Color.White,
                        fontSize = 33.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.4).sp
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(20.dp)
                    ) {
                        CleanerScanProgressRing(
                            progressFraction = progressFraction
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "${(progressFraction * 100).toInt()}%",
                                color = Color.White,
                                fontSize = 42.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = (-0.8).sp
                            )
                            Text(
                                text = summaryText,
                                color = Color.White.copy(alpha = 0.70f),
                                fontSize = 16.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // 4 行极简分类进度列表
                    Column(modifier = Modifier.fillMaxWidth()) {
                        categories.forEachIndexed { idx, (icon, label, requiredPhase) ->
                            val isDone = phase.ordinal > requiredPhase.ordinal
                            val isActive = phase == requiredPhase
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = if (isActive || isDone) 0.86f else 0.68f),
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = label,
                                    color = Color.White.copy(alpha = if (isActive || isDone) 0.92f else 0.75f),
                                    fontSize = 15.sp,
                                    fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal,
                                    modifier = Modifier.weight(1f)
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = when {
                                            isDone -> "已完成"
                                            isActive -> "正在扫描..."
                                            else -> "等待中"
                                        },
                                        color = when {
                                            isDone -> Color(0xFF86EFAC)
                                            isActive -> Color.White.copy(alpha = 0.84f)
                                            else -> Color.White.copy(alpha = 0.61f)
                                        },
                                        fontSize = 15.sp
                                    )
                                    if (isDone) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = Color(0xFF86EFAC),
                                            modifier = Modifier.size(14.dp)
                                        )
                                    } else if (isActive) {
                                        Canvas(Modifier.size(15.dp)) {
                                            drawCircle(Color.White.copy(.17f))
                                            drawCircle(Color(0xFFDCFFE2), radius = size.minDimension * .22f)
                                        }
                                    }
                                }
                            }
                            if (idx < categories.lastIndex) {
                                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.15f)))
                            }
                        }
                    }

                    if (currentTarget.isNotBlank()) {
                        Text(
                            text = "正在扫描：$currentTarget",
                            color = Color.White.copy(alpha = 0.66f),
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.17f))
                            .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(.55f), Color.White.copy(.12f), Color.White.copy(.36f))), CircleShape)
                            .clickable(onClick = onCancel)
                            .padding(horizontal = 36.dp, vertical = 14.dp)
                    ) {
                        Text("停止扫描", color = Color.White.copy(alpha = 0.90f), fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    }
                }

                BoxWithConstraints(Modifier.weight(.47f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    val diameter = minOf(maxWidth, maxHeight, 384.dp)
                    Box(Modifier.size(diameter), contentAlignment = Alignment.Center) {
                        CleanerScanWaves()
                        com.omniquest.app.ui.ScanOrbit(EmblemStyle.HEX_CLEANER, diameter * .74f)
                    }
                }
            }
        }
    ) {}
}

/**
 * 确定性扫描进度圆环：从 0% 平滑加载至 100%，不原地转圈。
 */
@Composable
private fun CleanerScanProgressRing(
    progressFraction: Float
) {
    val animated = QuestNavState.animationsEnabled && !QuestNavState.lowOverheadMode
    val smoothProgressState = animateFloatAsState(
        targetValue = progressFraction.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = if (animated) 380 else 0, easing = FastOutSlowInEasing),
        label = "cleaner_ring_progress"
    )
    val ringBrush = remember {
        Brush.sweepGradient(
            0.0f to Color(0xFF4ADE80),
            0.45f to Color(0xFFBCE6C8),
            0.80f to Color(0xFFEDFFF0),
            1.0f to Color(0xFF4ADE80)
        )
    }

    Box(modifier = Modifier.size(88.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = Stroke(
                width = 10.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
            val glowStroke = Stroke(
                width = 17.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
            drawArc(Color.White.copy(alpha = 0.12f), 0f, 360f, false, style = stroke)

            val sweep = (smoothProgressState.value * 360f).coerceAtLeast(10f)
            drawArc(
                color = Color.White.copy(alpha = 0.08f),
                startAngle = -90f,
                sweepAngle = sweep,
                useCenter = false,
                style = glowStroke
            )
            rotate(degrees = -90f) {
                drawArc(
                    brush = ringBrush,
                    startAngle = 0f,
                    sweepAngle = sweep,
                    useCenter = false,
                    style = stroke
                )
            }
        }
    }
}

private class ScanSpark(random: kotlin.random.Random) {
    val birth = random.nextFloat()
    val angle = random.nextFloat() * 6.283185f
    val cycles = random.nextInt(2, 6)
    val start = .24f + random.nextFloat() * .31f
    val end = .74f + random.nextFloat() * .25f
    val size = .65f + random.nextFloat() * random.nextFloat() * 2.1f
    val light = .28f + random.nextFloat() * .62f
    val shimmer = random.nextInt(3, 9)
}

// Read the animation only in DrawScope, keeping the progress list out of the frame loop.
@Composable
private fun CleanerScanWaves() {
    // Stable per-particle variation without random jumps on recomposition.
    val sparks = remember {
        val random = kotlin.random.Random(7583)
        List(29) { ScanSpark(random) }
    }
    val orbit = if (QuestNavState.animationsEnabled && !QuestNavState.lowOverheadMode) {
        rememberInfiniteTransition(label = "cleaner waves").animateFloat(
            0f, 1f, infiniteRepeatable(tween(24000, easing = LinearEasing)), label = "orbit"
        )
    } else null
    Canvas(Modifier.fillMaxSize()) {
        val time = orbit?.value ?: 0f
        val radius = size.minDimension * .5f
        val pearl = Color(0xFFF2FFF0)
        // Staggered fronts fade at both ends. The rim and particles only travel outwards.
        repeat(4) { i ->
            val t = (time * 3f + i * .25f + .1f) % 1f
            val r = radius * (.25f + .75f * t)
            val fade = (t * 6f).coerceAtMost(1f) * (1f - t * t)
            drawCircle(Brush.radialGradient(
                0f to pearl.copy(.006f * fade), .74f to pearl.copy(.022f * fade),
                .97f to pearl.copy(.115f * fade), 1f to pearl.copy(0f),
                center = center, radius = r
            ), r)
            drawCircle(pearl.copy(.13f * fade), r, style = Stroke(1.25.dp.toPx()))
        }
        val phase = time * 6.283185f
        for (spark in sparks) {
            val t = (time * spark.cycles + spark.birth) % 1f
            val flicker = sin(phase * spark.shimmer + spark.angle)
            val angle = spark.angle
            val distance = spark.start + (spark.end - spark.start) * t
            val point = center + Offset(cos(angle), sin(angle)) * (radius * distance)
            val intensity = sin(t * 3.141593f).coerceAtLeast(0f) * spark.light * (.77f + .23f * flicker)
            val dot = (spark.size * (1f + .12f * flicker)).dp.toPx()
            drawCircle(Brush.radialGradient(listOf(pearl.copy(.44f * intensity), pearl.copy(0f)),
                center = point, radius = dot * 4f), dot * 4f, point)
            drawCircle(pearl.copy(intensity), dot, point)
        }
    }
}

/**
 * 3. 扫描结果概览与覆盖范围
 * 与 4. 垃圾清理管理器（左右分栏、搜索/排序/筛选、全分类共享选择状态）。
 */
@Composable
internal fun CleanerResultsView(
    resultsTitle: String = "垃圾清理",
    onDuplicates: (() -> Unit)? = null,
    scopeGaps: List<String> = emptyList(),
    onPreview: suspend (Set<String>, Boolean) -> CleanReportUi,
    onAppCaches: (() -> Unit)? = null,
    report: com.omniquest.app.cleaner.CleanerUnifiedScanResult? = null,
    onRetry: (() -> Unit)? = null,
    onConnect: (() -> Unit)? = null,
    onFileAccess: (() -> Unit)? = null,
    items: List<CleanerUiItem>,
    selectedIds: Set<String>,
    useRecycleBinDefault: Boolean,
    onToggleItem: (String) -> Unit,
    onToggleItems: (List<String>, Boolean) -> Unit,
    onSelectRecommended: () -> Unit,
    onClearSelection: () -> Unit,
    onAddIgnore: (CleanerUiItem) -> Unit,
    onRescan: () -> Unit,
    onConfirmExecute: (moveToTrash: Boolean) -> Unit
) {
    var managerOpen by remember { mutableStateOf(false) }
    var viewingSingleCategory by remember { mutableStateOf<UnifiedJunkCategory?>(null) }
    var activeManagerCategory by remember { mutableStateOf(UnifiedJunkCategory.APP_CACHE) }
    androidx.activity.compose.BackHandler(enabled = viewingSingleCategory != null) { viewingSingleCategory = null }
    androidx.activity.compose.BackHandler(enabled = managerOpen && viewingSingleCategory == null) { managerOpen = false }
    var inspectingItem by remember { mutableStateOf<CleanerUiItem?>(null) }
    val moveToTrash = useRecycleBinDefault

    val totalFoundBytes = remember(items) {
        items.filter { it.safety.canClean && !it.isSystemTrimAction }.sumOf { it.sizeBytes }
    }
    val selectedItems = remember(items, selectedIds) { items.filter { it.id in selectedIds && it.safety.canClean } }
    val selectedBytes = remember(selectedItems) { selectedItems.sumOf { it.sizeBytes } }

    val availableCategories = remember(items) {
        UnifiedJunkCategory.entries
            .filter { cat -> items.any { it.category == cat } }
            .sortedWith(
                compareByDescending<UnifiedJunkCategory> { cat ->
                    items.any { it.category == cat && it.safety.defaultSelected }
                }.thenByDescending { cat ->
                    items.filter { it.category == cat }.sumOf { it.sizeBytes }
                }
            )
    }

    val excluded = remember(items) { items.filterNot { it.safety.canClean } }
    var showCoverage by remember { mutableStateOf(false) }
    var initialFilter by remember { mutableIntStateOf(0) }
    val stats = report?.coverage
    val aggregate = report?.classificationAggregate
    val gaps = report?.inaccessibleAreas ?: scopeGaps
    val needsStorage = android.os.Build.VERSION.SDK_INT >= 30 && !android.os.Environment.isExternalStorageManager()
    val needsShell = report != null && !report.shizukuConnected

    fun openManager(group: List<CleanerUiItem>, filter: Int) {
        if (group.isNotEmpty()) {
            activeManagerCategory = group.first().category
            initialFilter = filter
            showCoverage = false
            viewingSingleCategory = null
            managerOpen = true
        } else if (items.isNotEmpty()) {
            activeManagerCategory = items.first().category
            initialFilter = 0
            showCoverage = false
            viewingSingleCategory = null
            managerOpen = true
        } else {
            showCoverage = true
        }
    }

    val activeInspect = inspectingItem
    val activeSingleCat = viewingSingleCategory
    androidx.activity.compose.BackHandler(enabled = activeInspect != null) { inspectingItem = null }
    androidx.activity.compose.BackHandler(enabled = showCoverage && activeInspect == null) { showCoverage = false }

    Box(modifier = Modifier.fillMaxSize()) {
        when {
            activeInspect != null -> {
                CleanerItemDetailView(
                    item = activeInspect,
                    checked = activeInspect.id in selectedIds,
                    onToggleSelect = { if (activeInspect.safety.canClean) onToggleItem(activeInspect.id) },
                    onAddIgnore = {
                        onAddIgnore(activeInspect)
                        inspectingItem = null
                    },
                    onBack = { inspectingItem = null }
                )
            }
            showCoverage -> {
                CleanerCoverageDetailView(
                    report = report,
                    stats = stats,
                    aggregate = aggregate,
                    gaps = gaps,
                    excludedCount = excluded.size,
                    itemsCount = items.size,
                    needsStorage = needsStorage,
                    needsShell = needsShell,
                    onFileAccess = onFileAccess,
                    onConnect = onConnect,
                    onOpenItems = if (items.isNotEmpty()) {
                        {
                            showCoverage = false
                            openManager(items, 0)
                        }
                    } else null,
                    onBack = { showCoverage = false }
                )
            }
            activeSingleCat != null -> {
                CleanerSingleCategoryDetailView(
                    category = activeSingleCat,
                    allItems = items,
                    selectedIds = selectedIds,
                    shizukuConnected = report?.shizukuConnected != false,
                    itemMetadata = report?.itemMetadata.orEmpty(),
                    onToggleItem = onToggleItem,
                    onToggleItems = onToggleItems,
                    onInspectItem = { inspectingItem = it },
                    onBack = { viewingSingleCategory = null },
                    onImmediateDelete = {
                        viewingSingleCategory = null
                        onConfirmExecute(moveToTrash)
                    }
                )
            }
            !managerOpen -> {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 12.dp)
            ) {
                SpatialSubPageTopBar(
                    title = resultsTitle,
                    onBack = onRescan,
                    trailing = {
                        if (onDuplicates != null) CleanActionBtn("核对重复副本", onClick = onDuplicates)
                        if (onFileAccess != null && needsStorage) {
                            CleanActionBtn("文件权限", onClick = onFileAccess)
                        }
                        if (onConnect != null && needsShell) {
                            CleanActionBtn("连接 Shizuku", onClick = onConnect)
                        }
                        if (items.isNotEmpty()) {
                            CleanActionBtn("高级筛选") { openManager(items, 0) }
                        }
                        if (onRetry != null) {
                            CleanActionBtn("重新扫描", onClick = onRetry)
                        }
                    }
                )

                // 清浊式直观结果总览：上方清晰大小汇总 + 中间直接列出各垃圾分类（勾选+点击单独看详情）+ 底部「立即删除」
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(0.64f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val scannedTotal = report?.scannedFilesCount ?: items.size
                            Text(
                                text = if (items.isNotEmpty()) {
                                    "扫描完成 · 已检查 $scannedTotal 个文件，发现 ${items.size} 项可清理（${formatCleanerBytes(totalFoundBytes)}）"
                                } else {
                                    "扫描完成 · 已检查 $scannedTotal 个文件"
                                },
                                color = CleanerAccentGreen,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Bottom
                            ) {
                                Text(
                                    text = when {
                                        selectedBytes > 0L -> "已选 ${formatCleanerBytes(selectedBytes)}"
                                        selectedItems.isNotEmpty() -> "已选 ${selectedItems.size} 项"
                                        totalFoundBytes > 0L -> "发现 ${formatCleanerBytes(totalFoundBytes)}"
                                        items.isNotEmpty() -> "发现 ${items.size} 项可选清理"
                                        else -> "存储空间很干净"
                                    },
                                    color = Color.White,
                                    fontSize = 38.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = (-0.8).sp
                                )

                                if (items.isNotEmpty()) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        CleanActionBtn("推荐勾选", onClick = onSelectRecommended)
                                        if (selectedItems.isNotEmpty()) {
                                            CleanActionBtn("清空勾选", onClick = onClearSelection)
                                        } else {
                                            val allCleanable = items.filter { it.safety.canClean && !it.isSystemTrimAction }.map { it.id }
                                            if (allCleanable.isNotEmpty()) {
                                                CleanActionBtn("全选可清项") { onToggleItems(allCleanable, true) }
                                            }
                                        }
                                    }
                                }
                            }

                            Text(
                                text = when {
                                    selectedItems.isNotEmpty() ->
                                        "默认已勾好安全清理项：不点开可直接点下方「立即删除」自动清理；点击任一项目可单独查看明细。"
                                    items.isNotEmpty() ->
                                        "当前发现的项目属于可选复核项，勾选左侧方框或点进项目查看详情后即可删除。"
                                    else ->
                                        aggregate?.zeroResultExplanation()?.ifBlank { null }
                                            ?: "未发现需要清理的缓存、过期日志或临时文件。"
                                },
                                color = Color.White.copy(alpha = 0.70f),
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (availableCategories.isNotEmpty()) {
                            LazyColumn(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                items(availableCategories, key = { it.id }) { cat ->
                                    val catItems = items.filter { it.category == cat }
                                    val regularCleanableIds = catItems.filter {
                                        it.safety.canClean && !it.isSystemTrimAction &&
                                            (report?.shizukuConnected != false || report.itemMetadata[it.id]?.requiresShizuku != true)
                                    }.map { it.id }
                                    val trimItem = catItems.firstOrNull { it.isSystemTrimAction && report?.shizukuConnected == true }
                                    val effectiveIds = if (regularCleanableIds.isNotEmpty()) regularCleanableIds
                                        else listOfNotNull(trimItem?.id)
                                    val selCount = effectiveIds.count { it in selectedIds }
                                    val checkState = when {
                                        effectiveIds.isEmpty() || selCount == 0 -> TriCheckState.UNCHECKED
                                        selCount == effectiveIds.size -> TriCheckState.CHECKED
                                        else -> TriCheckState.PARTIAL
                                    }
                                    val catBytes = catItems.filterNot { it.isSystemTrimAction }.sumOf { it.sizeBytes }
                                    val hasSafeDefault = catItems.any { it.safety.defaultSelected }

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { viewingSingleCategory = cat }
                                            .padding(horizontal = 8.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        CleanerTriCheckbox(
                                            state = checkState,
                                            enabled = effectiveIds.isNotEmpty(),
                                            tintChecked = if (hasSafeDefault) CleanerAccentGreen else CleanerAccentAmber,
                                            onClick = {
                                                if (regularCleanableIds.isEmpty() && trimItem != null) {
                                                    onToggleItem(trimItem.id)
                                                } else {
                                                    onToggleItems(regularCleanableIds, checkState != TriCheckState.CHECKED)
                                                }
                                            }
                                        )
                                        Icon(
                                            imageVector = cat.icon,
                                            contentDescription = null,
                                            tint = if (hasSafeDefault) CleanerAccentGreen else CleanerAccentAmber,
                                            modifier = Modifier.size(19.dp)
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(1.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = cat.title,
                                                    color = Color.White.copy(alpha = 0.96f),
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = if (hasSafeDefault) "推荐清理" else "按需勾选",
                                                    color = if (hasSafeDefault) CleanerAccentGreen else CleanerAccentAmber,
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                            Text(
                                                text = "共 ${catItems.size} 项（已选 $selCount 项）· 点击查看该项目全部明细",
                                                color = Color.White.copy(alpha = 0.54f),
                                                fontSize = 11.5.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            text = when {
                                                cat.noByteClaim -> "${catItems.size} 项"
                                                catBytes == 0L && trimItem != null -> "系统回收"
                                                else -> formatCleanerBytes(catBytes)
                                            },
                                            color = Color.White.copy(alpha = 0.92f),
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                            contentDescription = "查看详情",
                                            tint = Color.White.copy(alpha = 0.52f),
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.White.copy(alpha = 0.05f))
                                    .padding(16.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Text(
                                    text = "所有扫描目录均无冗余垃圾。您可点击下方「扫描范围与保护说明」查看已保护的存档、照片与近期缓存统计。",
                                    color = Color.White.copy(alpha = 0.68f),
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp
                                )
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CleanActionBtn(
                                text = "扫描范围与保护说明",
                                primary = false,
                                onClick = { showCoverage = true }
                            )
                            if (onAppCaches != null) CleanActionBtn("应用内部缓存", onClick = onAppCaches)
                        }
                    }

                    Box(
                        modifier = Modifier.weight(0.36f),
                        contentAlignment = Alignment.Center
                    ) {
                        PageGlassIcon(R.id.ic_glass_cleaner, OrganicMeshPalettes.Cleaner, 224.dp)
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val deleteLabel = when {
                        selectedItems.isEmpty() && items.isEmpty() -> "重新扫描"
                        selectedItems.isEmpty() -> "请勾选项目后立即删除"
                        selectedItems.all { it.isSystemTrimAction } -> "立即删除（回收系统缓存）"
                        selectedBytes > 0L -> "立即删除（${formatCleanerBytes(selectedBytes)}）"
                        else -> "立即删除（${selectedItems.size} 项）"
                    }
                    ScanCapsuleButton(
                        label = deleteLabel,
                        accentPrimary = Color(0xFF4ADE80),
                        accentSecondary = Color(0xFF10B981),
                        primary = selectedItems.isNotEmpty() || items.isEmpty(),
                        onClick = {
                            when {
                                selectedItems.isNotEmpty() -> onConfirmExecute(moveToTrash)
                                items.isEmpty() -> (onRetry ?: onRescan).invoke()
                                else -> {
                                    val firstCat = availableCategories.firstOrNull()
                                    if (firstCat != null) viewingSingleCategory = firstCat
                                }
                            }
                        }
                    )
                }
            }
            }
            else -> {
                // —— 垃圾清理管理器（左右分栏 + 顶栏搜索/排序/筛选 + 底部固定统一清理栏） ——
                JunkCleanupManagerView(
                    initialFilter = initialFilter,
                    items = items,
                    selectedIds = selectedIds,
                    activeCategory = activeManagerCategory,
                    onSelectCategory = { activeManagerCategory = it },
                    onToggleItem = onToggleItem,
                    onToggleItems = onToggleItems,
                    onSelectRecommended = onSelectRecommended,
                    onClearSelection = onClearSelection,
                    onInspectItem = { inspectingItem = it },
                    onBack = { managerOpen = false },
                    onTriggerClean = { onConfirmExecute(moveToTrash) }
                )
            }
        }
    }
}

/**
 * 垃圾清理管理器（左右分栏专业视图，所有分类共享统一选择状态）。
 */
@Composable
private fun JunkCleanupManagerView(
    initialFilter: Int,
    items: List<CleanerUiItem>,
    selectedIds: Set<String>,
    activeCategory: UnifiedJunkCategory,
    onSelectCategory: (UnifiedJunkCategory) -> Unit,
    onToggleItem: (String) -> Unit,
    onToggleItems: (List<String>, Boolean) -> Unit,
    onSelectRecommended: () -> Unit,
    onClearSelection: () -> Unit,
    onInspectItem: (CleanerUiItem) -> Unit,
    onBack: () -> Unit,
    onTriggerClean: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var sortIndex by remember { mutableIntStateOf(0) } // 0=大小, 1=名称, 2=修改时间, 3=应用
    var filterIndex by remember { mutableIntStateOf(initialFilter) } // 0=全部, 1=推荐清理, 2=需复核
    var expandedApps by remember { mutableStateOf(setOf<String>()) }

    val availableCategories = remember(items) {
        UnifiedJunkCategory.entries.filter { cat -> items.any { it.category == cat } }
    }
    val currentCat = if (activeCategory in availableCategories) activeCategory
    else availableCategories.firstOrNull() ?: UnifiedJunkCategory.APP_CACHE

    val rightRawItems = remember(items, currentCat, searchQuery, filterIndex, sortIndex) {
        val q = searchQuery.trim()
        items
            .filter { it.category == currentCat }
            .filter {
                when (filterIndex) {
                    1 -> it.safety == SafetyLevel.SAFE_GREEN
                    2 -> it.safety == SafetyLevel.REVIEW_YELLOW
                    else -> true
                }
            }
            .filter {
                q.isEmpty() || it.name.contains(q, true) || it.appName.contains(q, true) || it.path.contains(q, true)
            }
            .let { list ->
                when (sortIndex) {
                    1 -> list.sortedBy { it.name }
                    2 -> list.sortedBy { it.modifiedText }
                    3 -> list.sortedBy { it.appName }
                    else -> list.sortedByDescending { it.sizeBytes }
                }
            }
    }

    val appGroups = remember(rightRawItems) {
        rightRawItems.groupBy { it.packageName }.map { (pkg, list) ->
            CleanerAppGroup(list.first().appName, pkg, list)
        }
    }

    val totalSelectedItems = remember(items, selectedIds) { items.filter { it.id in selectedIds && it.safety.canClean } }
    val totalSelectedBytes = remember(totalSelectedItems) { totalSelectedItems.sumOf { it.sizeBytes } }

    Column(modifier = Modifier.fillMaxSize()) {
        // 顶栏：返回摘要 + 标题 + 紧凑搜索与筛选
        SpatialSubPageTopBar(
            title = "垃圾清理",
            backLabel = "返回摘要",
            onBack = onBack,
            trailing = {
                Row(
                    modifier = Modifier
                        .width(176.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color.White.copy(alpha = 0.09f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = Color.White.copy(alpha = 0.54f), modifier = Modifier.size(14.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            Text("搜索文件或应用…", color = Color.White.copy(alpha = 0.42f), fontSize = 12.sp)
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
                            cursorBrush = SolidColor(Color.White),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                val filterLabels = listOf("全部", "推荐", "需复核")
                CleanActionBtn(
                    text = "筛选：${filterLabels[filterIndex]}",
                    primary = filterIndex != 0,
                    onClick = { filterIndex = (filterIndex + 1) % filterLabels.size }
                )
            }
        )

        // 中部左右分栏（CleanMyMac X 风格无边框双栏）
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(40.dp)
        ) {
            // 左侧分类列：顶部轻量全选/排序控制 + 单行分类列表
            Column(
                modifier = Modifier
                    .weight(0.30f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "全选推荐",
                            color = Color.White.copy(alpha = 0.80f),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = onSelectRecommended)
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                        Text(
                            text = "清空",
                            color = Color.White.copy(alpha = if (totalSelectedItems.isNotEmpty()) 0.72f else 0.36f),
                            fontSize = 11.5.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(enabled = totalSelectedItems.isNotEmpty(), onClick = onClearSelection)
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }
                    val sortLabels = listOf("大小", "名称", "时间", "应用")
                    Text(
                        text = "按${sortLabels[sortIndex]}",
                        color = Color.White.copy(alpha = 0.60f),
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { sortIndex = (sortIndex + 1) % sortLabels.size }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    items(availableCategories, key = { it.id }) { cat ->
                        val catItems = items.filter { it.category == cat }
                        val cleanableIds = catItems.filter { it.safety.canClean }.map { it.id }
                        val selCount = cleanableIds.count { it in selectedIds }
                        val checkState = when {
                            cleanableIds.isEmpty() || selCount == 0 -> TriCheckState.UNCHECKED
                            selCount == cleanableIds.size -> TriCheckState.CHECKED
                            else -> TriCheckState.PARTIAL
                        }
                        val catTotalBytes = catItems.sumOf { it.sizeBytes }
                        val isSelectedNav = cat == currentCat

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isSelectedNav) Color.White.copy(alpha = 0.14f) else Color.Transparent)
                                .clickable { onSelectCategory(cat) }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            CleanerTriCheckbox(
                                state = checkState,
                                enabled = cleanableIds.isNotEmpty(),
                                tintChecked = cat.defaultSafety.color,
                                onClick = { onToggleItems(cleanableIds, checkState != TriCheckState.CHECKED) }
                            )
                            Icon(
                                imageVector = cat.icon,
                                contentDescription = null,
                                tint = if (isSelectedNav) Color.White else cat.defaultSafety.color.copy(alpha = 0.82f),
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = cat.title,
                                color = Color.White.copy(alpha = if (isSelectedNav) 0.98f else 0.78f),
                                fontSize = 13.sp,
                                fontWeight = if (isSelectedNav) FontWeight.Medium else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (cat.noByteClaim) "${catItems.sumOf { it.fileCount }} 项" else formatCleanerBytes(catTotalBytes),
                                color = Color.White.copy(alpha = if (isSelectedNav) 0.92f else 0.54f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            // 右侧具体应用/文件夹/文件扁平列表
            Column(
                modifier = Modifier
                    .weight(0.70f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(currentCat.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = currentCat.subtitle,
                            color = Color.White.copy(alpha = 0.62f),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val catIds = rightRawItems.filter { it.safety.canClean }.map { it.id }
                    val allCatChecked = catIds.isNotEmpty() && catIds.all { it in selectedIds }
                    CleanActionBtn(if (allCatChecked) "取消本类" else "全选本类") {
                        onToggleItems(catIds, !allCatChecked)
                    }
                }

                if (appGroups.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("当前筛选条件下没有匹配项目", color = Color.White.copy(alpha = 0.56f), fontSize = 13.sp)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(appGroups, key = { "${currentCat.id}:${it.packageName}" }) { group ->
                            val key = "${currentCat.id}:${group.packageName}"
                            val expanded = key in expandedApps || appGroups.size <= 2
                            val groupIds = group.items.filter { it.safety.canClean }.map { it.id }
                            val groupSelCount = groupIds.count { it in selectedIds }
                            val groupState = when {
                                groupIds.isEmpty() || groupSelCount == 0 -> TriCheckState.UNCHECKED
                                groupSelCount == groupIds.size -> TriCheckState.CHECKED
                                else -> TriCheckState.PARTIAL
                            }

                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(9.dp))
                                        .clickable {
                                            expandedApps = if (key in expandedApps) expandedApps - key else expandedApps + key
                                        }
                                        .padding(horizontal = 8.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CleanerTriCheckbox(
                                        state = groupState,
                                        tintChecked = currentCat.defaultSafety.color,
                                        onClick = { onToggleItems(groupIds, groupState != TriCheckState.CHECKED) }
                                    )
                                    Icon(
                                        imageVector = if (expanded) Icons.Rounded.ExpandMore else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = Color.White.copy(alpha = 0.54f),
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(
                                            text = group.appName,
                                            color = Color.White,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${group.totalFileCount} 个对象 · ${group.packageName}",
                                            color = Color.White.copy(alpha = 0.48f),
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = if (currentCat.noByteClaim) "${group.totalFileCount} 项" else formatCleanerBytes(group.totalBytes),
                                        color = Color.White.copy(alpha = 0.90f),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }

                                AnimatedVisibility(visible = expanded) {
                                    Column(
                                        modifier = Modifier.padding(start = 32.dp, bottom = 4.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        group.items.forEach { item ->
                                            val checked = item.id in selectedIds
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(if (checked) Color.White.copy(alpha = 0.07f) else Color.Transparent)
                                                    .clickable(enabled = item.safety.canClean) { onToggleItem(item.id) }
                                                    .padding(horizontal = 8.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                CleanerTriCheckbox(
                                                    state = if (checked) TriCheckState.CHECKED else TriCheckState.UNCHECKED,
                                                    enabled = item.safety.canClean,
                                                    tintChecked = item.safety.color,
                                                    onClick = { if (item.safety.canClean) onToggleItem(item.id) }
                                                )
                                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                                    Text(
                                                        text = item.name,
                                                        color = Color.White.copy(alpha = 0.94f),
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.Normal,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = buildString {
                                                            append(item.subTypeTag)
                                                            append(" · ")
                                                            append(item.impact)
                                                            item.aiDecision?.let { append(" · AI:${it.label}") }
                                                        },
                                                        color = Color.White.copy(alpha = 0.50f),
                                                        fontSize = 11.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                Text(
                                                    text = when {
                                                        item.isSystemTrimAction -> "系统回收"
                                                        currentCat.noByteClaim -> "${item.fileCount} 项"
                                                        else -> formatCleanerBytes(item.sizeBytes)
                                                    },
                                                    color = Color.White.copy(alpha = 0.80f),
                                                    fontSize = 12.sp
                                                )
                                                Icon(
                                                    imageVector = Icons.Rounded.Info,
                                                    contentDescription = "查看详情",
                                                    tint = Color.White.copy(alpha = 0.54f),
                                                    modifier = Modifier
                                                        .size(16.dp)
                                                        .clickable { onInspectItem(item) }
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
        }

        // 底部固定操作栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (totalSelectedItems.isEmpty()) "尚未选择任何清理项"
                else "已选 ${totalSelectedItems.size} 项 · 预计释放 ${formatCleanerBytes(totalSelectedBytes)}",
                color = Color.White.copy(alpha = 0.76f),
                fontSize = 13.sp
            )
            ScanCapsuleButton(
                label = if (totalSelectedItems.isEmpty()) "请先勾选项目" else "立即删除（${formatCleanerBytes(totalSelectedBytes)}）",
                accentPrimary = Color(0xFF4ADE80),
                accentSecondary = Color(0xFF10B981),
                primary = totalSelectedItems.isNotEmpty(),
                onClick = { if (totalSelectedItems.isNotEmpty()) onTriggerClean() }
            )
        }
    }
}

/**
 * 单一垃圾分类独立明细页：
 * 用户在结果页点击某一个分类项目时，只把该分类下的所有东西清晰列出来，可单独勾选或直接点「立即删除」。
 */
@Composable
private fun CleanerSingleCategoryDetailView(
    category: UnifiedJunkCategory,
    allItems: List<CleanerUiItem>,
    selectedIds: Set<String>,
    shizukuConnected: Boolean,
    itemMetadata: Map<String, com.omniquest.app.cleaner.ScannedItemMeta>,
    onToggleItem: (String) -> Unit,
    onToggleItems: (List<String>, Boolean) -> Unit,
    onInspectItem: (CleanerUiItem) -> Unit,
    onBack: () -> Unit,
    onImmediateDelete: () -> Unit
) {
    var sortBySize by remember(category) { mutableStateOf(true) }
    val catItems = remember(allItems, category, sortBySize) {
        val raw = allItems.filter { it.category == category }
        if (sortBySize) raw.sortedByDescending { it.sizeBytes }
        else raw.sortedWith(compareBy<CleanerUiItem> { it.appName }.thenBy { it.name })
    }
    val regularCleanableIds = remember(catItems, shizukuConnected, itemMetadata) {
        catItems.filter {
            it.safety.canClean && !it.isSystemTrimAction &&
                (shizukuConnected || itemMetadata[it.id]?.requiresShizuku != true)
        }.map { it.id }
    }
    val allCatSelected = regularCleanableIds.isNotEmpty() && regularCleanableIds.all { it in selectedIds }
    val catSelectedItems = remember(catItems, selectedIds) { catItems.filter { it.id in selectedIds && it.safety.canClean } }
    val catSelectedBytes = remember(catSelectedItems) { catSelectedItems.sumOf { it.sizeBytes } }

    val totalSelectedItems = remember(allItems, selectedIds) { allItems.filter { it.id in selectedIds && it.safety.canClean } }
    val totalSelectedBytes = remember(totalSelectedItems) { totalSelectedItems.sumOf { it.sizeBytes } }

    Column(modifier = Modifier.fillMaxSize().padding(bottom = 10.dp)) {
        SpatialSubPageTopBar(
            title = "${category.title}（${catItems.size} 项）",
            backLabel = "返回结果",
            onBack = onBack,
            trailing = {
                CleanActionBtn(if (sortBySize) "排序：按大小" else "排序：按应用") {
                    sortBySize = !sortBySize
                }
                if (regularCleanableIds.isNotEmpty()) {
                    CleanActionBtn(if (allCatSelected) "取消本类全选" else "全选本类") {
                        onToggleItems(regularCleanableIds, !allCatSelected)
                    }
                }
            }
        )

        Text(
            text = "${category.subtitle} · 本类已选 ${catSelectedItems.size}/${catItems.size} 项（${formatCleanerBytes(catSelectedBytes)}）",
            color = Color.White.copy(alpha = 0.68f),
            fontSize = 12.5.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White.copy(alpha = 0.05f))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(catItems, key = { it.id }) { item ->
                val checked = item.id in selectedIds
                val canToggle = item.safety.canClean &&
                    (shizukuConnected || itemMetadata[item.id]?.requiresShizuku != true)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (checked) Color.White.copy(alpha = 0.09f) else Color.White.copy(alpha = 0.025f))
                        .clickable(enabled = canToggle) { onToggleItem(item.id) }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CleanerTriCheckbox(
                        state = if (checked) TriCheckState.CHECKED else TriCheckState.UNCHECKED,
                        enabled = canToggle,
                        tintChecked = item.safety.color,
                        onClick = { if (canToggle) onToggleItem(item.id) }
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = item.name,
                                color = Color.White.copy(alpha = 0.96f),
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            CleanerBadge(item.appName, CleanerAccentCyan)
                            CleanerBadge(item.safety.label, item.safety.color)
                        }
                        Text(
                            text = "${item.subTypeTag} · ${item.path}",
                            color = Color.White.copy(alpha = 0.54f),
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = when {
                            item.isSystemTrimAction -> "系统回收"
                            category.noByteClaim -> "${item.fileCount} 项"
                            else -> formatCleanerBytes(item.sizeBytes)
                        },
                        color = Color.White.copy(alpha = 0.90f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = "查看文件详情",
                        tint = Color.White.copy(alpha = 0.58f),
                        modifier = Modifier
                            .size(18.dp)
                            .clickable { onInspectItem(item) }
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (totalSelectedItems.isEmpty()) "尚未勾选清理项目"
                else "全部已选 ${totalSelectedItems.size} 项 · 预计清理 ${formatCleanerBytes(totalSelectedBytes)}",
                color = Color.White.copy(alpha = 0.80f),
                fontSize = 13.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassPillButton("返回结果", onClick = onBack)
                ScanCapsuleButton(
                    label = if (totalSelectedItems.isEmpty()) "请先勾选项目"
                    else if (totalSelectedBytes > 0L) "立即删除（${formatCleanerBytes(totalSelectedBytes)}）"
                    else "立即删除（${totalSelectedItems.size} 项）",
                    accentPrimary = Color(0xFF4ADE80),
                    accentSecondary = Color(0xFF10B981),
                    primary = totalSelectedItems.isNotEmpty(),
                    onClick = { if (totalSelectedItems.isNotEmpty()) onImmediateDelete() }
                )
            }
        }
    }
}

@Composable
private fun ResultSummaryRow(
    dotColor: Color,
    title: String,
    detail: String,
    valueText: String,
    enabled: Boolean,
    showDivider: Boolean,
    onClick: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = enabled, onClick = onClick)
                .padding(vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (enabled) dotColor else Color.White.copy(alpha = 0.25f))
            )
            Text(
                text = title,
                color = Color.White.copy(alpha = if (enabled) 0.96f else 0.52f),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = detail,
                color = Color.White.copy(alpha = 0.56f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = valueText,
                color = Color.White.copy(alpha = if (enabled) 0.92f else 0.45f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            if (enabled) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.48f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun CleanerCoverageDetailView(
    report: com.omniquest.app.cleaner.CleanerUnifiedScanResult?,
    stats: com.omniquest.app.cleaner.ScanCoverage?,
    aggregate: com.omniquest.app.cleaner.ClassificationAggregate?,
    gaps: List<String>,
    excludedCount: Int,
    itemsCount: Int,
    needsStorage: Boolean,
    needsShell: Boolean,
    onFileAccess: (() -> Unit)?,
    onConnect: (() -> Unit)?,
    onOpenItems: (() -> Unit)?,
    onBack: () -> Unit
) {
    val reasonSummary = remember(aggregate) {
        aggregate?.reasonSummaries(Verdict.entries.filterNot { it.isActionable }.toSet()).orEmpty()
    }
    var tabId by remember { mutableStateOf("overview") }
    val navItems = remember(stats, reasonSummary.size, gaps.size) {
        listOf(
            MasterDetailNavItem(
                id = "overview",
                title = "盘点概览",
                icon = Icons.Rounded.Storage,
                countText = stats?.inventory?.files?.toString() ?: (report?.scannedFilesCount ?: 0).toString()
            ),
            MasterDetailNavItem(
                id = "retention",
                title = "保留与保护",
                icon = Icons.Rounded.Shield,
                countText = if (reasonSummary.isNotEmpty()) "${reasonSummary.size}" else "${stats?.protectedItems ?: 0}"
            ),
            MasterDetailNavItem(
                id = "restricted",
                title = "受限范围",
                icon = Icons.Rounded.WarningAmber,
                countText = "${gaps.size}"
            )
        )
    }

    SpatialMasterDetailShell(
        sectionTitle = "扫描范围与保留原因",
        backLabel = "返回摘要",
        onBack = onBack,
        topBarTrailing = {
            if (needsStorage && onFileAccess != null) {
                CleanActionBtn("文件权限", onClick = onFileAccess)
            }
            if (needsShell && onConnect != null) {
                CleanActionBtn("连接 Shizuku", onClick = onConnect)
            }
        },
        navItems = navItems,
        selectedId = tabId,
        onSelectNav = { tabId = it }
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val (headerTitle, headerSubtitle) = when (tabId) {
                "retention" -> "保留与安全保护" to "个人媒体、文档、存档、备份和活跃任务受保护；保留期内缓存不会自动删除。"
                "restricted" -> "受限与未验证范围" to "因系统目录权限或 Shizuku 状态未能完整统计的区域。"
                else -> "盘点与规则检查" to if (report?.shizukuConnected == true) "当前模式：Shizuku 增强扫描" else "当前模式：普通扫描"
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(headerTitle, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = headerSubtitle,
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                when (tabId) {
                    "retention" -> {
                        if (reasonSummary.isNotEmpty()) {
                            items(reasonSummary, key = { it.code.name }) { group ->
                                CoverageMetricRow(
                                    icon = Icons.Rounded.Shield,
                                    tint = Color(0xFF93C5FD),
                                    title = group.code.label,
                                    subtitle = "${group.count} 个文件按当前策略保留或排除",
                                    value = formatCleanerBytes(group.bytes)
                                )
                            }
                        }
                        if (stats != null) {
                            item {
                                CoverageMetricRow(
                                    icon = Icons.Rounded.Schedule,
                                    tint = CleanerAccentAmber,
                                    title = if (stats.retentionHours > 0) "缓存保留 ${stats.retentionHours} 小时" else "近期写入保护（10 分钟）",
                                    subtitle = "缓存 ${stats.recentFiles} 个 · 近 10 分钟共享文件 ${stats.recentSharedFiles} 个",
                                    value = formatCleanerBytes(stats.recentBytes + stats.recentSharedBytes)
                                )
                            }
                            item {
                                CoverageMetricRow(
                                    icon = Icons.Rounded.Shield,
                                    tint = Color(0xFF34D399),
                                    title = "安全规则保护与只读分析",
                                    subtitle = "忽略 ${stats.ignored} · 规则未匹配 ${stats.unmatched} · 重复来源 ${stats.duplicates}",
                                    value = "${stats.protectedItems} 项保护 / $excludedCount 只读"
                                )
                            }
                        }
                    }

                    "restricted" -> {
                        if (gaps.isEmpty()) {
                            item {
                                CoverageMetricRow(
                                    icon = Icons.Rounded.Check,
                                    tint = CleanerAccentGreen,
                                    title = "所有扫描目录均已正常读取",
                                    subtitle = "未发现权限受限或扫描中断的顶层位置",
                                    value = "完整"
                                )
                            }
                        } else {
                            items(gaps) { gap ->
                                CoverageMetricRow(
                                    icon = Icons.Rounded.WarningAmber,
                                    tint = CleanerAccentAmber,
                                    title = gap,
                                    subtitle = "部分目录受限或链接文件未计入",
                                    value = "未验证"
                                )
                            }
                        }
                    }

                    else -> {
                        stats?.inventory?.let { inv ->
                            item {
                                CoverageMetricRow(
                                    icon = Icons.Rounded.Storage,
                                    tint = Color(0xFF38BDF8),
                                    title = "共享存储盘点",
                                    subtitle = "含 Android 下 ${inv.androidFiles} 个、隐藏路径下 ${inv.hiddenFiles} 个（范围可重叠）",
                                    value = "${inv.directories} 目录 / ${inv.files} 文件"
                                )
                            }
                            item {
                                CoverageMetricRow(
                                    icon = Icons.Rounded.Folder,
                                    tint = Color(0xFFA78BFA),
                                    title = "非标准缓存目录线索",
                                    subtitle = "仅按路径识别，不自动删除",
                                    value = "${inv.cacheHints} 个 / ${formatCleanerBytes(inv.cacheHintBytes)}"
                                )
                            }
                        }
                        if (stats != null) {
                            item {
                                CoverageMetricRow(
                                    icon = Icons.Rounded.CleaningServices,
                                    tint = CleanerAccentGreen,
                                    title = "规则检查与应用缓存",
                                    subtitle = "已检查共享目录 ${stats.directories} 个 · 排除 ${stats.skippedDirectories} 个顶层目录",
                                    value = "${stats.cacheFiles} 个 / ${formatCleanerBytes(stats.cacheBytes)}"
                                )
                            }
                            item {
                                CoverageMetricRow(
                                    icon = Icons.Rounded.Folder,
                                    tint = Color(0xFF93C5FD),
                                    title = "共享存储常规文件",
                                    subtitle = "个人媒体、文档、存档与私有数据不计入普通清理",
                                    value = "${((report?.scannedFilesCount ?: 0) - stats.cacheFiles).coerceAtLeast(0)} 个 / ${formatCleanerBytes(stats.sharedBytes)}"
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (itemsCount > 0) "共发现 $itemsCount 项可查看项目" else "当前暂无可清理候选文件",
                    color = Color.White.copy(alpha = 0.76f),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onOpenItems != null) {
                        CleanActionBtn("查看项目 ($itemsCount)", onClick = onOpenItems)
                    }
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.94f))
                            .clickable(onClick = onBack)
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "返回摘要",
                            color = Color(0xFF10204A),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CoverageMetricRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    value: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = Color.White.copy(alpha = 0.95f),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = Color.White.copy(alpha = 0.54f),
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = value,
            color = Color.White.copy(alpha = 0.86f),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun CleanerItemDetailView(
    item: CleanerUiItem,
    checked: Boolean,
    onToggleSelect: () -> Unit,
    onAddIgnore: () -> Unit,
    onBack: () -> Unit
) {
    var tabId by remember(item.id) { mutableStateOf("basic") }
    val sizeSummary = when {
        item.isSystemTrimAction -> "系统按需回收"
        item.category.noByteClaim -> "${item.fileCount} 项（不虚报空间）"
        else -> "${formatCleanerBytes(item.sizeBytes)} · 共 ${item.fileCount} 个文件"
    }
    val navItems = remember(item.id, item.aiDecision) {
        listOf(
            MasterDetailNavItem(
                id = "basic",
                title = "文件信息",
                icon = Icons.Rounded.Folder,
                countText = if (item.isSystemTrimAction) "系统" else formatCleanerBytes(item.sizeBytes)
            ),
            MasterDetailNavItem(
                id = "analysis",
                title = "识别与影响",
                icon = Icons.Rounded.Info,
                countText = item.aiDecision?.label ?: item.safety.shortLabel
            )
        )
    }

    SpatialMasterDetailShell(
        sectionTitle = item.name,
        backLabel = "返回列表",
        onBack = onBack,
        topBarTrailing = {
            CleanerBadge(item.safety.shortLabel, item.safety.color)
            CleanerBadge(item.subTypeTag, CleanerAccentCyan)
            item.aiDecision?.let { ai ->
                val conf = ((item.aiConfidence ?: 0f) * 100).toInt()
                CleanerBadge("AI · ${ai.label} ($conf%)", ai.color)
            }
        },
        navItems = navItems,
        selectedId = tabId,
        onSelectNav = { tabId = it }
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = if (tabId == "analysis") "识别依据与清理影响" else item.appName,
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (tabId == "analysis") "查看该项目的匹配规则、删除影响及 AI 评估结论。"
                    else "${item.packageName} · ${item.category.title}",
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (tabId == "basic") {
                    item {
                        CoverageMetricRow(
                            icon = Icons.Rounded.Folder,
                            tint = Color(0xFF38BDF8),
                            title = "文件路径",
                            subtitle = item.path.ifBlank { "虚拟/系统级清理项" },
                            value = item.category.title
                        )
                    }
                    item {
                        CoverageMetricRow(
                            icon = Icons.Rounded.Storage,
                            tint = CleanerAccentGreen,
                            title = "文件大小",
                            subtitle = "当前统计的占用空间与包含对象数",
                            value = sizeSummary
                        )
                    }
                    item {
                        CoverageMetricRow(
                            icon = Icons.Rounded.Schedule,
                            tint = Color(0xFF93C5FD),
                            title = "修改时间",
                            subtitle = "最近一次检测到文件变更的时间",
                            value = item.modifiedText.ifBlank { "未知" }
                        )
                    }
                    item {
                        CoverageMetricRow(
                            icon = Icons.Rounded.Shield,
                            tint = item.safety.color,
                            title = "安全分级",
                            subtitle = if (item.safety.canClean) "允许在复核后勾选清理" else "当前策略下受保护，不执行清理",
                            value = item.safety.label
                        )
                    }
                } else {
                    item {
                        CoverageMetricRow(
                            icon = Icons.Rounded.Info,
                            tint = Color(0xFF38BDF8),
                            title = "识别依据",
                            subtitle = item.reason.ifBlank { "按内置清理规则匹配" },
                            value = item.subTypeTag
                        )
                    }
                    item {
                        CoverageMetricRow(
                            icon = Icons.Rounded.WarningAmber,
                            tint = CleanerAccentAmber,
                            title = "清理影响",
                            subtitle = item.impact.ifBlank { "删除后应用可在需要时重新生成" },
                            value = item.safety.shortLabel
                        )
                    }
                    item.aiReason?.let { reason ->
                        item {
                            val aiLabel = item.aiDecision?.let { ai ->
                                val conf = ((item.aiConfidence ?: 0f) * 100).toInt()
                                "${ai.label} ($conf%)"
                            } ?: "AI 评估"
                            CoverageMetricRow(
                                icon = Icons.Rounded.CleaningServices,
                                tint = CleanerAccentPurple,
                                title = "AI 判断原因",
                                subtitle = reason,
                                value = aiLabel
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when {
                        !item.safety.canClean -> "该项目当前受保护，不可勾选"
                        checked -> "已勾选待清理 · $sizeSummary"
                        else -> "未勾选 · $sizeSummary"
                    },
                    color = Color.White.copy(alpha = 0.76f),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (item.safety.canClean) {
                        CleanActionBtn(if (checked) "取消勾选" else "勾选清理", onClick = onToggleSelect)
                    }
                    CleanActionBtn("加入忽略名单", onClick = onAddIgnore)
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.94f))
                            .clickable(onClick = onBack)
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "返回列表",
                            color = Color(0xFF10204A),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

/**
 * 5. 统一清理执行动画过渡页（由真实执行协程状态驱动）。
 */
@Composable
internal fun CleanerExecutingView(
    selectedCount: Int,
    onCancel: () -> Unit
) {
    SpatialScanStageContainer(
        phase = SpatialScanPhase.SCANNING,
        title = "垃圾清理",
        subtitle = "",
        accentPrimary = Color(0xFF4ADE80),
        accentSecondary = Color(0xFF10B981),
        emblemStyle = EmblemStyle.HEX_CLEANER,
        features = emptyList(),
        scanningTitle = "正在安全清理中……",
        scanningDetail = "正在二次校验并统一清理已选的 $selectedCount 个项目",
        onStartScan = {},
        onCancelScan = onCancel
    ) {}
}

/**
 * 6. 清理完成页（简洁立体主视觉 + 实际释放空间 + 已处理文件数 + 分栏清理详情 + 完成按钮）。
 */
@Composable
internal fun CleanerReportView(
    report: CleanReportUi,
    onRescan: () -> Unit,
    onBackHome: () -> Unit
) {
    var showDetails by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = showDetails) { showDetails = false }

    if (showDetails) {
        CleanerReportDetailView(
            report = report,
            onRescan = {
                showDetails = false
                onRescan()
            },
            onBack = { showDetails = false }
        )
        return
    }

    LaunchedEffect(report) {
        com.omniquest.app.ui.DistortionWaveHostState.trigger(
            palette = OrganicMeshPalettes.Cleaner,
            originFraction = androidx.compose.ui.geometry.Offset(0.76f, 0.45f)
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(bottom = 18.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.Center)
                .padding(bottom = 52.dp, start = 28.dp, end = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(36.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(0.54f),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = when {
                            report.cancelled -> "已停止，未执行项已跳过"
                            report.failedCount > 0 && report.deletedCount == 0 -> "有项目处理失败"
                            report.movedToTrash -> "已移入回收站 · 清空回收站后释放空间"
                            report.skippedCount > 0 -> "清理完成 · 部分项目已跳过保护"
                            else -> "清理完成 · 已自动删除所选垃圾"
                        },
                        color = CleanerAccentGreen,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                    val displayCleanedBytes = if (!report.movedToTrash && report.logicalDeletedBytes > 0L) {
                        maxOf(report.freedBytes, report.logicalDeletedBytes)
                    } else {
                        report.freedBytes
                    }
                    Text(
                        text = formatCleanerBytes(displayCleanedBytes),
                        color = Color.White,
                        fontSize = 44.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Text(
                    text = "已处理 ${report.deletedCount} 个文件" +
                        (if (report.skippedCount > 0) " · 跳过 ${report.skippedCount} 项" else "") +
                        (if (report.failedCount > 0) " · 失败 ${report.failedCount} 项" else ""),
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 14.sp
                )

                if (!report.failedSummary.isNullOrBlank()) {
                    Text(report.failedSummary, color = CleanerAccentAmber, fontSize = 12.sp, lineHeight = 17.sp)
                }
            }

            Box(
                modifier = Modifier.weight(0.46f),
                contentAlignment = Alignment.Center
            ) {
                PageGlassIcon(R.id.ic_glass_cleaner, OrganicMeshPalettes.Cleaner, 252.dp)
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassPillButton("重新扫描", onClick = onRescan)
            GlassPillButton("查看清理详情", onClick = { showDetails = true })
            ScanCapsuleButton(
                label = "完成",
                accentPrimary = Color(0xFF4ADE80),
                accentSecondary = Color(0xFF10B981),
                primary = true,
                onClick = onBackHome
            )
        }
    }
}

@Composable
private fun CleanerReportDetailView(
    report: CleanReportUi,
    onRescan: () -> Unit,
    onBack: () -> Unit
) {
    var tabId by remember { mutableStateOf("space") }
    val volumeDeltaText = report.volumeDelta?.let {
        (if (it < 0) "−" else "+") + formatCleanerBytes(kotlin.math.abs(it))
    } ?: "无法测量"
    val navItems = remember(report) {
        listOf(
            MasterDetailNavItem(
                id = "space",
                title = "空间变化",
                icon = Icons.Rounded.Storage,
                countText = formatCleanerBytes(report.freedBytes)
            ),
            MasterDetailNavItem(
                id = "summary",
                title = "执行明细",
                icon = Icons.Rounded.CleaningServices,
                countText = "${report.deletedCount} 项"
            )
        )
    }

    SpatialMasterDetailShell(
        sectionTitle = "本次清理详情",
        backLabel = "返回结果",
        onBack = onBack,
        navItems = navItems,
        selectedId = tabId,
        onSelectNav = { tabId = it }
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val (headerTitle, headerSubtitle) = if (tabId == "summary") {
                "执行结果与分类明细" to "已完成统一安全清理并校验实际结果。"
            } else {
                "释放与卷空间变化" to if (report.movedToTrash) "普通文件已移入回收站，清空回收站后释放卷空间。" else "卷可用空间变化包含系统及其他进程同期波动。"
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(headerTitle, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = headerSubtitle,
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (tabId == "space") {
                    item {
                        CoverageMetricRow(
                            icon = Icons.Rounded.DeleteSweep,
                            tint = CleanerAccentGreen,
                            title = "已删除文件大小",
                            subtitle = "本次执行逻辑删除的文件总大小",
                            value = formatCleanerBytes(report.logicalDeletedBytes)
                        )
                    }
                    item {
                        CoverageMetricRow(
                            icon = Icons.Rounded.FolderDelete,
                            tint = Color(0xFF93C5FD),
                            title = "移入回收站",
                            subtitle = "可在回收站内还原或彻底清空",
                            value = formatCleanerBytes(report.trashBytes)
                        )
                    }
                    item {
                        CoverageMetricRow(
                            icon = Icons.Rounded.Storage,
                            tint = CleanerAccentGreen,
                            title = "卷可用空间变化（含其他进程）",
                            subtitle = "清理前后系统卷剩余容量差值",
                            value = volumeDeltaText
                        )
                    }
                    item {
                        CoverageMetricRow(
                            icon = Icons.Rounded.Folder,
                            tint = Color(0xFF38BDF8),
                            title = "当前剩余可用",
                            subtitle = "清理完成后的设备可用存储空间",
                            value = formatCleanerBytes(report.remainingFreeBytes)
                        )
                    }
                } else {
                    item {
                        CoverageMetricRow(
                            icon = Icons.Rounded.Check,
                            tint = CleanerAccentGreen,
                            title = "已处理文件数",
                            subtitle = "通过校验并完成处理的对象总数",
                            value = "${report.deletedCount} 个文件"
                        )
                    }
                    item {
                        CoverageMetricRow(
                            icon = Icons.Rounded.Info,
                            tint = Color(0xFF38BDF8),
                            title = "涉及应用数",
                            subtitle = "本次清理覆盖的关联应用数量",
                            value = "${report.processedApps} 个应用"
                        )
                    }
                    item {
                        CoverageMetricRow(
                            icon = Icons.Rounded.CleaningServices,
                            tint = Color(0xFFA78BFA),
                            title = "完成分类",
                            subtitle = report.completedCategories.joinToString("、").ifBlank { "无" },
                            value = "${report.completedCategories.size} 类"
                        )
                    }
                    item {
                        CoverageMetricRow(
                            icon = Icons.Rounded.WarningAmber,
                            tint = if (report.failedCount > 0 || report.skippedCount > 0) CleanerAccentAmber else Color(0xFF93C5FD),
                            title = "跳过 / 失败",
                            subtitle = report.failedSummary?.takeIf { it.isNotBlank() } ?: "执行过程中无异常跳过或失败项",
                            value = "${report.skippedCount} 跳过 · ${report.failedCount} 失败"
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "已处理 ${report.deletedCount} 个文件 · 当前剩余 ${formatCleanerBytes(report.remainingFreeBytes)}",
                    color = Color.White.copy(alpha = 0.76f),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CleanActionBtn("重新扫描", onClick = onRescan)
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.94f))
                            .clickable(onClick = onBack)
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "返回结果",
                            color = Color(0xFF10204A),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}
