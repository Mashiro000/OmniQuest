package com.omniquest.app.ui.cleaner

import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PermMedia
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.cleaner.StorageOverviewReport
import com.omniquest.app.cleaner.inspectRecording
import com.omniquest.app.ui.CleanActionBtn
import com.omniquest.app.ui.MasterDetailNavItem
import com.omniquest.app.ui.SpatialMasterDetailShell
import com.omniquest.app.ui.formatCleanerBytes
import com.omniquest.core.designsystem.SpatialSliderRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * 1. 幽灵空间拆解与存储分析（CleanMyMac X 无边框极简分栏风格）
 */
@Composable
internal fun StorageAnalysisView(
    report: StorageOverviewReport,
    cleanableBytes: Long,
    analyzing: Boolean,
    onRefresh: () -> Unit,
    onOpenUnifiedClean: () -> Unit,
    onBack: () -> Unit,
    embedded: Boolean = false
) {
    var navId by remember { mutableStateOf("overview") }
    val total = report.totalBytes
    val capacityKnown = report.capacityAvailable && total > 0L
    val totalLabel = if (capacityKnown) formatCleanerBytes(total) else "未知"
    val usedLabel = if (capacityKnown) formatCleanerBytes(report.usedBytes) else "未知"
    val freeLabel = if (capacityKnown) formatCleanerBytes(report.freeBytes) else "未知"

    val unavailableSummary = remember(report) {
        buildList {
            addAll(report.warnings)
            if (report.unreadableDirectories > 0) add("${report.unreadableDirectories} 个目录无法读取")
            if (report.unreadableFiles > 0) add("${report.unreadableFiles} 个文件无法读取")
            if (report.skippedSymlinks > 0) add("${report.skippedSymlinks} 个符号链接未跟随")
        }.distinct().joinToString("；")
    }

    val appRanks = remember(report) {
        report.appProfiles.map { Triple(it.appName, it.packageName, it.totalBytes) }
            .ifEmpty { report.gameSpaces.map { Triple(it.name, it.packageName, it.totalBytes) } }
    }
    val dirRanks = report.dirRanks
    val fileRanks = remember(report) {
        report.largeFiles.map { Triple(it.name, it.path, it.sizeBytes) }
    }

    @Composable
    fun OverviewSection() {
        val ghostBytes = report.slices.firstOrNull { it.id == "system" }?.bytes
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            ToolPaneHeader(
                title = "幽灵空间拆解 · " + (ghostBytes?.let { formatCleanerBytes(it) } ?: if (capacityKnown) "0 B" else "未知"),
                subtitle = report.accountNote + if (unavailableSummary.isNotEmpty()) "（$unavailableSummary）" else ""
            )

            // 简洁无重边框 4 项容量摘要条
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.06f))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                InlineStatColumn("总容量", totalLabel, Color.White)
                InlineStatColumn("已使用", usedLabel, CleanerAccentCyan)
                InlineStatColumn("剩余可用", freeLabel, CleanerAccentGreen)
                InlineStatColumn("推荐可清理", formatCleanerBytes(cleanableBytes), CleanerAccentAmber)
            }

            if (capacityKnown || report.slices.isNotEmpty()) {
                CleanerSegmentedStorageBar(slices = report.slices, totalBytes = total.coerceAtLeast(1L), height = 10.dp)
            }

            // 无边框分项清单
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                report.slices.forEach { s ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(Modifier.size(9.dp).clip(CircleShape).background(s.color))
                        Text(s.label, color = Color.White.copy(alpha = 0.90f), fontSize = 13.5.sp, modifier = Modifier.weight(1f))
                        Text(formatCleanerBytes(s.bytes), color = Color.White.copy(alpha = 0.84f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }

    @Composable
    fun RankSection(title: String, subtitle: String, icon: ImageVector, tint: Color, itemsList: List<Triple<String, String, Long>>) {
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ToolPaneHeader(title, subtitle)
            if (itemsList.isEmpty()) {
                ToolEmptyState("暂无可展示的占用排行数据")
            } else {
                val maxBytes = itemsList.maxOfOrNull { it.third }?.coerceAtLeast(1L) ?: 1L
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(itemsList) { (itemTitle, sub, sz) ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(itemTitle, color = Color.White.copy(alpha = 0.95f), fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(sub, color = Color.White.copy(alpha = 0.48f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(formatCleanerBytes(sz), color = Color.White.copy(alpha = 0.86f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            }
                            Box(Modifier.fillMaxWidth().padding(start = 32.dp).height(3.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.08f))) {
                                Box(Modifier.fillMaxWidth((sz.toFloat() / maxBytes.toFloat()).coerceIn(0.04f, 1f)).fillMaxHeight().clip(CircleShape).background(tint.copy(alpha = 0.78f)))
                            }
                        }
                    }
                }
            }
        }
    }

    if (embedded) {
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SubtleSegmentBar(
                    options = listOf("overview" to "概览", "apps" to "应用 (${appRanks.size})", "dirs" to "目录 (${dirRanks.size})", "files" to "大文件 (${fileRanks.size})"),
                    selected = navId,
                    onSelect = { navId = it }
                )
                SubtleTopChip(if (analyzing) "分析中…" else "刷新") { if (!analyzing) onRefresh() }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (navId) {
                    "apps" -> RankSection("应用占用排行", "按已统计体积降序排列", Icons.Rounded.Apps, CleanerAccentCyan, appRanks)
                    "dirs" -> RankSection("目录占用排行", "共享存储顶层目录分布", Icons.Rounded.Folder, CleanerAccentAmber, dirRanks)
                    "files" -> RankSection("大文件占用排行", "单文件体积排行（只读分析）", Icons.AutoMirrored.Rounded.InsertDriveFile, Color(0xFFA78BFA), fileRanks)
                    else -> OverviewSection()
                }
            }
        }
        return
    }

    val navItems = remember(appRanks.size, dirRanks.size, fileRanks.size, freeLabel) {
        listOf(
            MasterDetailNavItem("overview", "空间概览", Icons.Rounded.Radar, freeLabel),
            MasterDetailNavItem("apps", "应用占用", Icons.Rounded.Apps, "${appRanks.size}"),
            MasterDetailNavItem("dirs", "目录占用", Icons.Rounded.Folder, "${dirRanks.size}"),
            MasterDetailNavItem("files", "文件占用", Icons.AutoMirrored.Rounded.InsertDriveFile, "${fileRanks.size}")
        )
    }

    SpatialMasterDetailShell(
        sectionTitle = "幽灵空间拆解",
        backLabel = "返回清理工具",
        onBack = onBack,
        topBarTrailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                SubtleTopChip(if (analyzing) "分析中…" else "重新分析") { if (!analyzing) onRefresh() }
                if (cleanableBytes > 0L) {
                    CleanActionBtn("前往垃圾清理", primary = true, onClick = onOpenUnifiedClean)
                }
            }
        },
        navItems = navItems,
        selectedId = navId,
        onSelectNav = { navId = it }
    ) {
        when (navId) {
            "apps" -> RankSection("应用占用排行", "统计已安装应用及游戏可见占用空间", Icons.Rounded.Apps, CleanerAccentCyan, appRanks)
            "dirs" -> RankSection("目录占用排行", "统计共享存储各顶层目录体积分布", Icons.Rounded.Folder, CleanerAccentAmber, dirRanks)
            "files" -> RankSection("文件占用排行", "按体积降序展示大型文件，个人目录受保护", Icons.AutoMirrored.Rounded.InsertDriveFile, Color(0xFFA78BFA), fileRanks)
            else -> OverviewSection()
        }
    }
}

/**
 * 2. 应用专项清理（CleanMyMac X Uninstaller/System Junk 无边框清单风格）
 */
@Composable
internal fun AppSpecificCleanerView(
    profiles: List<AppCleanProfileUi>,
    onCleanAppItems: (List<CleanerUiItem>) -> Unit,
    onRescan: () -> Unit,
    onOpenAi: (String) -> Unit,
    onNotice: (String) -> Unit,
    onBack: () -> Unit
) {
    var sortIndex by remember { mutableIntStateOf(0) } // 0=垃圾, 1=总占用, 2=缓存
    val sortLabels = listOf("排序方式：垃圾", "排序方式：总占用", "排序方式：缓存")
    val sortedProfiles = remember(profiles, sortIndex) {
        when (sortIndex) {
            0 -> profiles.sortedByDescending { it.junkBytes }
            1 -> profiles.sortedByDescending { it.totalBytes }
            else -> profiles.sortedByDescending { it.cacheBytes }
        }
    }
    var selectedPkg by remember(sortedProfiles) { mutableStateOf(sortedProfiles.firstOrNull()?.packageName ?: "empty") }
    var checkedIds by remember(profiles) {
        mutableStateOf(profiles.flatMap { it.items }.filter { it.safety.defaultSelected }.map { it.id }.toSet())
    }
    val current = sortedProfiles.firstOrNull { it.packageName == selectedPkg } ?: sortedProfiles.firstOrNull()

    val navItems = remember(sortedProfiles, sortIndex) {
        if (sortedProfiles.isEmpty()) {
            listOf(MasterDetailNavItem("empty", "暂无应用缓存", Icons.Rounded.Apps, "0"))
        } else {
            sortedProfiles.map { app ->
                val badge = when (sortIndex) {
                    1 -> formatCleanerBytes(app.totalBytes)
                    2 -> formatCleanerBytes(app.cacheBytes)
                    else -> formatCleanerBytes(app.junkBytes)
                }
                MasterDetailNavItem(app.packageName, app.appName, Icons.Rounded.Apps, badge)
            }
        }
    }

    ConfirmSpecialClean(profiles) { confirm ->
        SpatialMasterDetailShell(
            sectionTitle = "应用专项清理",
            backLabel = "返回清理工具",
            onBack = onBack,
            topBarTrailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SubtleTopChip(sortLabels[sortIndex], showChevron = true) { sortIndex = (sortIndex + 1) % 3 }
                    SubtleTopChip("重新扫描", onClick = onRescan)
                }
            },
            navItems = navItems,
            selectedId = current?.packageName ?: "empty",
            onSelectNav = { selectedPkg = it }
        ) {
            if (current == null) {
                ToolEmptyState("当前扫描未发现应用专项缓存数据")
            } else {
                val cleanableIds = remember(current.items) { current.items.filter { it.safety.canClean }.map { it.id } }
                val allChecked = cleanableIds.isNotEmpty() && cleanableIds.all { it in checkedIds }
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(current.appName, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${current.packageName} · 总占用 ${formatCleanerBytes(current.totalBytes)} · 缓存 ${formatCleanerBytes(current.cacheBytes)}" +
                                    if (current.residueNote.isNotBlank()) " · ${current.residueNote}" else "",
                                color = Color.White.copy(alpha = 0.56f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SubtleTopChip("✦ AI 判断") { onOpenAi(current.packageName) }
                            if (cleanableIds.isNotEmpty()) {
                                SubtleTopChip(if (allChecked) "取消全选" else "全选本应用") {
                                    checkedIds = if (allChecked) checkedIds - cleanableIds.toSet() else checkedIds + cleanableIds
                                }
                            }
                        }
                    }

                    if (current.items.isEmpty()) {
                        ToolEmptyState("该应用暂无可清理的缓存条目")
                    } else {
                        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            items(current.items, key = { it.id }) { item ->
                                val checked = item.id in checkedIds
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (checked) Color.White.copy(alpha = 0.08f) else Color.Transparent)
                                        .clickable(enabled = item.safety.canClean) {
                                            checkedIds = if (checked) checkedIds - item.id else checkedIds + item.id
                                        }
                                        .padding(horizontal = 10.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    CleanerTriCheckbox(
                                        state = if (checked) TriCheckState.CHECKED else TriCheckState.UNCHECKED,
                                        enabled = item.safety.canClean,
                                        tintChecked = Color.White,
                                        onClick = {
                                            if (item.safety.canClean) {
                                                checkedIds = if (checked) checkedIds - item.id else checkedIds + item.id
                                            }
                                        }
                                    )
                                    Icon(Icons.Rounded.Folder, contentDescription = null, tint = item.safety.color.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(item.name, color = Color.White.copy(alpha = 0.95f), fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${item.subTypeTag} · ${item.impact}", color = Color.White.copy(alpha = 0.48f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text(formatCleanerBytes(item.sizeBytes), color = Color.White.copy(alpha = 0.86f), fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }

                    val chosenItems = current.items.filter { it.id in checkedIds && it.safety.canClean }
                    val chosenBytes = chosenItems.sumOf { it.sizeBytes }
                    ToolFooterBar(
                        summary = if (chosenItems.isEmpty()) "未选择清理项（清理仅移除缓存，不影响应用数据）"
                        else "已选择 ${chosenItems.size} 项 · ${formatCleanerBytes(chosenBytes)}",
                        primaryLabel = "清理已选",
                        primaryEnabled = chosenItems.isNotEmpty(),
                        onPrimary = {
                            confirm("清理 ${current.appName} 的 ${chosenItems.size} 项缓存，共 ${formatCleanerBytes(chosenBytes)}") {
                                onCleanAppItems(chosenItems)
                            }
                        }
                    )
                }
            }
        }
    }
}

/**
 * 3. 大文件管理（CleanMyMac X Large & Old Files 无边框极简风格）
 */
@Composable
internal fun LargeFilesView(
    largeFiles: List<LargeFileUi>,
    onNotice: (String) -> Unit,
    onBack: () -> Unit,
    embedded: Boolean = false
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val thresholds = listOf(50, 100, 500, 1024)
    var thresholdIdx by remember { mutableIntStateOf(1) } // 默认 >100 MB
    val thresholdMb = thresholds[thresholdIdx]
    var selectedType by remember { mutableStateOf("全部") }
    var sortByTime by remember { mutableStateOf(false) }
    var previewFile by remember { mutableStateOf<LargeFileUi?>(null) }

    val types = listOf("全部", "视频", "安装包", "游戏资源", "压缩包", "其他")
    val aboveThreshold = remember(largeFiles, thresholdMb) {
        largeFiles.filter { it.sizeBytes >= thresholdMb * 1024L * 1024L }
    }
    val filtered = remember(aboveThreshold, selectedType, sortByTime) {
        aboveThreshold
            .filter { selectedType == "全部" || it.category == selectedType }
            .let { list -> if (sortByTime) list.sortedByDescending { it.modifiedText } else list.sortedByDescending { it.sizeBytes } }
    }
    val totalFilteredBytes = remember(filtered) { filtered.sumOf { it.sizeBytes } }
    val thresholdText = if (thresholdMb >= 1024) "> 1 GB" else "> $thresholdMb MB"

    @Composable
    fun RightPane() {
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ToolPaneHeader(
                    title = if (selectedType == "全部") "全部大文件" else selectedType,
                    subtitle = "仅分析定位模式：个人媒体与游戏 OBB 受保护，点击任意行查看详情或定位到文件管理器。"
                )
                if (embedded) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SubtleTopChip("阈值 $thresholdText", showChevron = true) { thresholdIdx = (thresholdIdx + 1) % thresholds.size }
                        SubtleTopChip(if (sortByTime) "按时间" else "按大小", showChevron = true) { sortByTime = !sortByTime }
                    }
                }
            }

            if (embedded) {
                SubtleSegmentBar(types.map { it to it }, selectedType) { selectedType = it }
            }

            if (filtered.isEmpty()) {
                ToolEmptyState("未发现大于 $thresholdText 的文件")
            } else {
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(filtered, key = { it.id }) { file ->
                        val icon = when (file.category) {
                            "视频" -> Icons.Rounded.Videocam
                            "安装包" -> Icons.Rounded.Apps
                            "游戏资源" -> Icons.Rounded.SportsEsports
                            "压缩包" -> Icons.Rounded.Folder
                            else -> Icons.AutoMirrored.Rounded.InsertDriveFile
                        }
                        val tint = when (file.category) {
                            "视频" -> Color(0xFFFB7185)
                            "安装包" -> CleanerAccentAmber
                            "游戏资源" -> Color(0xFFA78BFA)
                            "压缩包" -> CleanerAccentCyan
                            else -> Color(0xFF94A3B8)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { previewFile = file }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    file.name,
                                    color = Color.White.copy(alpha = 0.95f),
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val meta = buildList {
                                    add(file.category)
                                    if (file.protectedNote != null) add("只读保护")
                                    add(file.modifiedText.substringBefore(' '))
                                    add(file.path.removePrefix("/storage/emulated/0/"))
                                }.joinToString(" · ")
                                Text(
                                    meta,
                                    color = Color.White.copy(alpha = 0.48f),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                formatCleanerBytes(file.sizeBytes),
                                color = Color.White.copy(alpha = 0.88f),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            GhostRowAction("定位") { locateFile(context, file.path) }
                        }
                    }
                }
            }

            if (!embedded) {
                ToolFooterBar(
                    summary = "共 ${filtered.size} 个文件 · 合计 ${formatCleanerBytes(totalFilteredBytes)} · 阈值 $thresholdText",
                    primaryLabel = null,
                    primaryEnabled = false,
                    onPrimary = {}
                )
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (embedded) {
            RightPane()
        } else {
            val navItems = remember(aboveThreshold) {
                types.map { type ->
                    val list = if (type == "全部") aboveThreshold else aboveThreshold.filter { it.category == type }
                    val icon = when (type) {
                        "视频" -> Icons.Rounded.Videocam
                        "安装包" -> Icons.Rounded.Apps
                        "游戏资源" -> Icons.Rounded.SportsEsports
                        "压缩包" -> Icons.Rounded.Folder
                        else -> Icons.AutoMirrored.Rounded.InsertDriveFile
                    }
                    MasterDetailNavItem(type, if (type == "全部") "全部大文件" else type, icon, "${list.size}")
                }
            }
            SpatialMasterDetailShell(
                sectionTitle = "大文件管理",
                backLabel = "返回清理工具",
                onBack = onBack,
                topBarTrailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        SubtleTopChip("阈值：$thresholdText", showChevron = true) {
                            thresholdIdx = (thresholdIdx + 1) % thresholds.size
                        }
                        SubtleTopChip(if (sortByTime) "排序方式：时间" else "排序方式：大小", showChevron = true) {
                            sortByTime = !sortByTime
                        }
                    }
                },
                navItems = navItems,
                selectedId = selectedType,
                onSelectNav = { selectedType = it }
            ) {
                RightPane()
            }
        }

        previewFile?.let { f ->
            CleanerModalOverlay(
                title = f.name,
                subtitle = "大文件信息与安全状态",
                onDismiss = { previewFile = null },
                footer = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CleanActionBtn("在文件管理器中定位") {
                            locateFile(context, f.path)
                            previewFile = null
                        }
                        CleanActionBtn("关闭", primary = true) { previewFile = null }
                    }
                }
            ) {
                CleanerKeyValueRow("完整路径", f.path)
                CleanerKeyValueRow("文件大小", formatCleanerBytes(f.sizeBytes))
                CleanerKeyValueRow("分类与来源", "${f.category} · ${f.appName}")
                CleanerKeyValueRow("修改时间", f.modifiedText)
                CleanerKeyValueRow(
                    "保护策略",
                    f.protectedNote ?: "橙灯仅分析项目，需在文件管理器人工确认后处理",
                    valueColor = if (f.protectedNote != null) CleanerAccentRed else CleanerAccentOrange
                )
            }
        }
    }
}

/**
 * 4. 重复文件清理（CleanMyMac X My Clutter Duplicates 无边框分组风格）
 */
@Composable
internal fun DuplicateFilesView(
    groups: List<DuplicateGroupUi>,
    onDeleteCopies: (List<DuplicateCopyUi>) -> Unit,
    onNotice: (String) -> Unit,
    onBack: () -> Unit
) {
    var selectedType by remember { mutableStateOf("全部") }
    val types = listOf("全部", "重复 APK", "重复视频", "重复压缩包", "重复图片", "重复文件")
    var selectedCopyIds by remember(groups) { mutableStateOf(emptySet<String>()) }

    val filtered = remember(groups, selectedType) {
        if (selectedType == "全部") groups else groups.filter { it.type == selectedType }
    }
    val selectedBytes = remember(groups, selectedCopyIds) {
        groups.sumOf { g -> g.copies.count { it.id in selectedCopyIds } * g.singleSizeBytes }
    }
    val navItems = remember(groups) {
        types.map { t ->
            val count = if (t == "全部") groups.size else groups.count { it.type == t }
            val icon = when (t) {
                "重复 APK" -> Icons.Rounded.Apps
                "重复视频" -> Icons.Rounded.Videocam
                "重复图片" -> Icons.Rounded.Image
                "重复压缩包" -> Icons.Rounded.Folder
                else -> Icons.Rounded.ContentCopy
            }
            MasterDetailNavItem(t, if (t == "全部") "全部重复组" else t, icon, "$count")
        }
    }

    ConfirmSpecialClean(groups) { confirm ->
        SpatialMasterDetailShell(
            sectionTitle = "重复文件清理",
            backLabel = "返回清理工具",
            onBack = onBack,
            topBarTrailing = {
                Text("SHA-256 精确校验", color = Color.White.copy(alpha = 0.56f), fontSize = 12.sp)
            },
            navItems = navItems,
            selectedId = selectedType,
            onSelectNav = { selectedType = it }
        ) {
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ToolPaneHeader(
                    if (selectedType == "全部") "全部重复文件组" else selectedType,
                    "每组强制至少保留一份原件；个人媒体目录与近期写入文件已自动跳过。"
                )

                if (filtered.isEmpty()) {
                    ToolEmptyState("当前分类下未发现内容完全一致的重复文件")
                } else {
                    LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(filtered, key = { it.id }) { group ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "${group.title} · ${group.copies.size} 份相同",
                                        color = Color.White.copy(alpha = 0.72f),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text("单份 ${formatCleanerBytes(group.singleSizeBytes)}", color = Color.White.copy(alpha = 0.52f), fontSize = 11.5.sp)
                                }
                                group.copies.forEach { copy ->
                                    val checked = copy.id in selectedCopyIds
                                    val selectedInGroup = group.copies.count { it.id in selectedCopyIds }
                                    val canSelectMore = checked || selectedInGroup < group.copies.size - 1
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (checked) Color.White.copy(alpha = 0.08f) else Color.Transparent)
                                            .clickable(enabled = canSelectMore) {
                                                selectedCopyIds = if (checked) selectedCopyIds - copy.id else selectedCopyIds + copy.id
                                            }
                                            .padding(horizontal = 10.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        CleanerTriCheckbox(
                                            state = if (checked) TriCheckState.CHECKED else TriCheckState.UNCHECKED,
                                            enabled = canSelectMore,
                                            tintChecked = Color.White,
                                            onClick = {
                                                if (canSelectMore) {
                                                    selectedCopyIds = if (checked) selectedCopyIds - copy.id else selectedCopyIds + copy.id
                                                }
                                            }
                                        )
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                copy.fileName + if (copy.isRecommendedKeep) "（建议保留）" else "",
                                                color = Color.White.copy(alpha = 0.94f),
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text("${copy.modifiedText} · ${copy.path.removePrefix("/storage/emulated/0/")}", color = Color.White.copy(alpha = 0.48f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                                Box(Modifier.fillMaxWidth().padding(top = 6.dp).height(1.dp).background(Color.White.copy(alpha = 0.06f)))
                            }
                        }
                    }
                }

                ToolFooterBar(
                    summary = if (selectedCopyIds.isEmpty()) "共 ${filtered.size} 组重复文件" else "已选 ${selectedCopyIds.size} 个副本 · ${formatCleanerBytes(selectedBytes)}",
                    primaryLabel = "清理选中副本",
                    primaryEnabled = selectedCopyIds.isNotEmpty(),
                    onPrimary = {
                        val chosen = groups.flatMap { it.copies }.filter { it.id in selectedCopyIds }
                        confirm("清理 ${chosen.size} 个重复副本，共 ${formatCleanerBytes(selectedBytes)}") { onDeleteCopies(chosen) }
                    }
                )
            }
        }
    }
}

/**
 * 5. Quest 游戏空间分析（CleanMyMac X Applications 无边框分栏风格）
 */
@Composable
internal fun GameSpaceAnalysisView(
    games: List<GameSpaceUi>,
    onCleanGameCache: (packageName: String?) -> Unit,
    onNotice: (String) -> Unit,
    onBack: () -> Unit
) {
    val totalGameCache = remember(games) { games.sumOf { it.cleanableBytes } }
    var selectedNav by remember(games) { mutableStateOf("all") }

    val navItems = remember(games) {
        buildList {
            add(MasterDetailNavItem("all", "全部 VR 游戏", Icons.Rounded.SportsEsports, "${games.size}"))
            games.forEach { g ->
                add(MasterDetailNavItem(g.id, g.name, Icons.Rounded.SportsEsports, formatCleanerBytes(g.totalBytes)))
            }
        }
    }
    val visibleGames = remember(games, selectedNav) {
        if (selectedNav == "all") games else games.filter { it.id == selectedNav }
    }

    ConfirmSpecialClean(games) { confirm ->
        SpatialMasterDetailShell(
            sectionTitle = "游戏空间分析",
            backLabel = "返回清理工具",
            onBack = onBack,
            topBarTrailing = {
                if (totalGameCache > 0L) {
                    CleanActionBtn("清理全部安全缓存 (${formatCleanerBytes(totalGameCache)})", primary = true) {
                        confirm("清理所有游戏的推荐缓存，共 ${formatCleanerBytes(totalGameCache)}") { onCleanGameCache(null) }
                    }
                } else {
                    Text("安全缓存 0 B", color = Color.White.copy(alpha = 0.52f), fontSize = 12.sp)
                }
            },
            navItems = navItems,
            selectedId = selectedNav,
            onSelectNav = { selectedNav = it }
        ) {
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ToolPaneHeader(
                    title = if (selectedNav == "all") "全部 VR 游戏 (${games.size})" else visibleGames.firstOrNull()?.name ?: "游戏详情",
                    subtitle = "拆解安装体积、OBB、数据与可清缓存；游戏本体、OBB、存档与 Mod 始终受锁定保护。"
                )

                if (visibleGames.isEmpty()) {
                    ToolEmptyState("当前未扫描到 VR 游戏空间占用数据")
                } else {
                    LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(visibleGames, key = { it.id }) { game ->
                            val slices = listOf(
                                StorageSliceUi("apk", "安装", game.apkBytes, CleanerAccentCyan),
                                StorageSliceUi("obb", "OBB", game.obbBytes, CleanerAccentPurple),
                                StorageSliceUi("data", "数据", game.dataBytes, CleanerAccentAmber),
                                StorageSliceUi("cache", "缓存", game.cacheBytes, CleanerAccentGreen)
                            )
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(Icons.Rounded.SportsEsports, contentDescription = null, tint = Color(0xFFA78BFA), modifier = Modifier.size(22.dp))
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(game.name, color = Color.White.copy(alpha = 0.96f), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val sub = buildList {
                                            add(game.lastPlayed)
                                            if (game.hasModsOrSaves) add("存档/Mod 受保护")
                                            add("OBB ${formatCleanerBytes(game.obbBytes)}")
                                            if (game.cleanableBytes > 0) add("可清缓存 ${formatCleanerBytes(game.cleanableBytes)}")
                                        }.joinToString(" · ")
                                        Text(sub, color = Color.White.copy(alpha = 0.50f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text(formatCleanerBytes(game.totalBytes), color = Color.White.copy(alpha = 0.90f), fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                    if (game.cleanableBytes > 0L) {
                                        GhostRowAction("清缓存") {
                                            confirm("清理 ${game.name} 的推荐缓存，共 ${formatCleanerBytes(game.cleanableBytes)}") { onCleanGameCache(game.packageName) }
                                        }
                                    }
                                }
                                Box(Modifier.padding(start = 34.dp)) {
                                    CleanerSegmentedStorageBar(slices = slices, totalBytes = game.totalBytes, height = 4.dp)
                                }
                                Box(Modifier.fillMaxWidth().padding(top = 4.dp).height(1.dp).background(Color.White.copy(alpha = 0.05f)))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 6. Quest 录屏瘦身与截图分析（CleanMyMac X My Clutter Media 无边框极简风格）
 */
@Composable
internal fun MediaAnalysisView(
    mediaItems: List<QuestMediaUi>,
    onNotice: (String) -> Unit,
    onBack: () -> Unit,
    embedded: Boolean = false
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var navId by remember { mutableStateOf("all") }
    var timeFilter by remember { mutableStateOf("全部时间") }
    val timeOptions = listOf("全部时间", "近 7 天", "近 30 天", "近 90 天", "90 天以前")
    var inspected by remember(mediaItems) { mutableStateOf<List<QuestMediaUi>?>(null) }
    androidx.compose.runtime.LaunchedEffect(mediaItems) {
        inspected = withContext(Dispatchers.IO) {
            mediaItems.map { ensureActive(); it.inspectRecording() }
        }
    }
    val all = inspected ?: mediaItems
    val filtered = remember(all, navId, timeFilter) {
        all.filter {
            when (navId) {
                "videos", "top_videos" -> it.isVideo
                "shots" -> !it.isVideo
                "short" -> it.shortClip
                else -> true
            }
        }.filter {
            when (timeFilter) {
                "全部时间" -> true
                "近 90 天" -> it.timeBucket in setOf("近 7 天", "近 30 天", "近 90 天")
                "近 30 天" -> it.timeBucket in setOf("近 7 天", "近 30 天")
                else -> it.timeBucket == timeFilter
            }
        }.let { list ->
            if (navId == "top_videos") list.sortedByDescending { it.sizeBytes }
            else list.sortedByDescending { it.capturedAt }
        }
    }
    val videoBytes = remember(all) { all.filter { it.isVideo }.sumOf { it.sizeBytes } }
    val shotBytes = remember(all) { all.filter { !it.isVideo }.sumOf { it.sizeBytes } }
    val shortCount = remember(all) { all.count { it.shortClip } }

    @Composable
    fun RightPane() {
        val paneTitle = when (navId) {
            "videos" -> "Quest 录屏"
            "shots" -> "游戏截图"
            "short" -> "短片 < 5 秒（疑似误触）"
            "top_videos" -> "大录屏排行"
            else -> "全部媒体"
        }
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ToolPaneHeader(
                    title = paneTitle,
                    subtitle = "录屏 ${formatCleanerBytes(videoBytes)} · 截图 ${formatCleanerBytes(shotBytes)} · 仅只读分析，不自动删除个人媒体。"
                )
                SubtleTopChip(timeFilter, showChevron = true) {
                    val idx = timeOptions.indexOf(timeFilter)
                    timeFilter = timeOptions[(idx + 1) % timeOptions.size]
                }
            }

            if (embedded) {
                SubtleSegmentBar(
                    listOf("all" to "全部", "videos" to "录屏", "shots" to "截图", "short" to "短片 ($shortCount)", "top_videos" to "大录屏"),
                    navId
                ) { navId = it }
            }

            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (inspected == null) {
                    item { Text("正在读取录屏时长与分辨率…", color = Color.White.copy(alpha = 0.56f), fontSize = 12.sp, modifier = Modifier.padding(10.dp)) }
                } else if (filtered.isEmpty()) {
                    item { Text("当前筛选下未找到匹配的媒体文件", color = Color.White.copy(alpha = 0.56f), fontSize = 13.sp, modifier = Modifier.padding(10.dp)) }
                }
                items(filtered, key = { it.id }) { m ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                runCatching {
                                    val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", java.io.File(m.path))
                                    context.startActivity(
                                        android.content.Intent(android.content.Intent.ACTION_VIEW)
                                            .setDataAndType(uri, if (m.isVideo) "video/*" else "image/*")
                                            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    )
                                }.onFailure { onNotice("无法预览，请定位文件查看") }
                            }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier.width(52.dp).height(36.dp).clip(RoundedCornerShape(7.dp)).background(Color.White.copy(alpha = 0.08f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (m.isVideo) Icons.Rounded.PlayCircle else Icons.Rounded.Image,
                                contentDescription = null,
                                tint = if (m.isVideo) Color(0xFFFB7185) else CleanerAccentCyan,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(m.name, color = Color.White.copy(alpha = 0.95f), fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val meta = buildList {
                                m.durationText?.let { add(it) }
                                add(m.resolution)
                                add(m.capturedAt)
                                if (m.shortClip) add("疑似误触")
                                if (m.timeBucket in setOf("近 90 天", "90 天以前")) add("建议转存")
                            }.joinToString(" · ")
                            Text(meta, color = Color.White.copy(alpha = 0.48f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(formatCleanerBytes(m.sizeBytes), color = Color.White.copy(alpha = 0.88f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        GhostRowAction("定位") { locateFile(context, m.path) }
                    }
                }
            }
        }
    }

    if (embedded) {
        RightPane()
        return
    }

    val navItems = remember(all.size, shortCount) {
        listOf(
            MasterDetailNavItem("all", "全部媒体", Icons.Rounded.PermMedia, "${all.size}"),
            MasterDetailNavItem("videos", "Quest 录屏", Icons.Rounded.Videocam, "${all.count { it.isVideo }}"),
            MasterDetailNavItem("shots", "游戏截图", Icons.Rounded.Image, "${all.count { !it.isVideo }}"),
            MasterDetailNavItem("short", "短片 < 5 秒", Icons.Rounded.Timer, "$shortCount"),
            MasterDetailNavItem("top_videos", "大录屏排行", Icons.Rounded.Storage, "${all.count { it.isVideo }}")
        )
    }

    SpatialMasterDetailShell(
        sectionTitle = "Quest 录屏瘦身",
        backLabel = "返回清理工具",
        onBack = onBack,
        topBarTrailing = {
            SubtleTopChip("打开 OmniLink 转存") {
                com.omniquest.app.nav.QuestNavState.navigate(com.omniquest.app.nav.TopLevelCategory.Tools, "phonecast")
            }
        },
        navItems = navItems,
        selectedId = navId,
        onSelectNav = { navId = it }
    ) {
        RightPane()
    }
}

/**
 * 7. 智能腾空间（CleanMyMac X 极简分栏风格）
 */
@Composable
internal fun SmartSpaceReclaimView(
    currentFreeBytes: Long,
    items: List<CleanerUiItem>,
    onApplyPlanToResults: (Set<String>) -> Unit,
    onOpenLargeFiles: () -> Unit,
    onBack: () -> Unit
) {
    val currentFreeGb = (currentFreeBytes / (1024f * 1024f * 1024f)).coerceAtLeast(0f)
    val sliderMin = (currentFreeGb + 1f)
    val sliderMax = (currentFreeGb + 30f)
    var targetFreeGb by remember(currentFreeGb) { mutableFloatStateOf((currentFreeGb + 5f).coerceIn(sliderMin, sliderMax)) }
    val needReleaseGb = (targetFreeGb - currentFreeGb).coerceAtLeast(0.5f)
    val needReleaseBytes = (needReleaseGb * 1024L * 1024L * 1024L).toLong()

    val candidates = remember(items) {
        items.filter { it.safety.canClean && !it.isSystemTrimAction && !it.category.noByteClaim }
            .distinctBy { it.path }.sortedByDescending { it.sizeBytes }
    }
    val safeItems = remember(candidates) { candidates.filter { it.safety == SafetyLevel.SAFE_GREEN && it.sizeBytes > 0L } }
    val reviewItems = remember(candidates) { candidates.filter { it.safety == SafetyLevel.REVIEW_YELLOW && it.sizeBytes > 0L } }
    val safeTotalBytes = remember(safeItems) { safeItems.sumOf { it.sizeBytes } }
    val reviewTotalBytes = remember(reviewItems) { reviewItems.sumOf { it.sizeBytes } }

    var includeReviewTier by remember(items) { mutableStateOf(false) }
    var navId by remember { mutableStateOf("goal") }

    val plan = remember(safeItems, reviewItems, includeReviewTier, needReleaseBytes) {
        val pool = safeItems + if (includeReviewTier) reviewItems else emptyList()
        var remaining = needReleaseBytes
        pool.takeWhile {
            val needed = remaining > 0
            remaining -= it.sizeBytes
            needed
        }
    }
    val plannedBytes = plan.sumOf { it.sizeBytes }
    val reachRatio = (plannedBytes.toFloat() / needReleaseBytes.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
    val stillShortBytes = (needReleaseBytes - plannedBytes).coerceAtLeast(0L)

    val navItems = remember(safeItems.size, reviewItems.size, plan.size) {
        listOf(
            MasterDetailNavItem("goal", "空间目标设定", Icons.Rounded.Tune, "${plan.size} 项"),
            MasterDetailNavItem("safe", "建议清理（绿灯）", Icons.Rounded.CleaningServices, formatCleanerBytes(safeTotalBytes)),
            MasterDetailNavItem("review", "需要复核（黄灯）", Icons.Rounded.WarningAmber, formatCleanerBytes(reviewTotalBytes))
        )
    }

    SpatialMasterDetailShell(
        sectionTitle = "智能腾空间",
        backLabel = "返回清理工具",
        onBack = onBack,
        topBarTrailing = { Text("安全优先 · 不降级保护", color = Color.White.copy(alpha = 0.56f), fontSize = 12.sp) },
        navItems = navItems,
        selectedId = navId,
        onSelectNav = { navId = it }
    ) {
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (navId) {
                    "safe" -> {
                        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            ToolPaneHeader("建议清理（绿灯）", "优先纳入较大的低风险可再生缓存，达到目标后自动停止追加。")
                            if (safeItems.isEmpty()) ToolEmptyState("暂无绿灯建议清理项")
                            else LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                items(safeItems, key = { it.id }) { item ->
                                    val inPlan = plan.any { it.id == item.id }
                                    Row(
                                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                            .background(if (inPlan) Color.White.copy(alpha = 0.06f) else Color.Transparent)
                                            .padding(horizontal = 10.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Icon(Icons.Rounded.Folder, contentDescription = null, tint = CleanerAccentGreen, modifier = Modifier.size(20.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(item.name, color = Color.White.copy(alpha = 0.95f), fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${item.appName} · ${item.path.removePrefix("/storage/emulated/0/")}", color = Color.White.copy(alpha = 0.48f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        if (inPlan) Text("已纳入", color = CleanerAccentGreen, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                                        Text(formatCleanerBytes(item.sizeBytes), color = Color.White.copy(alpha = 0.88f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }
                        }
                    }

                    "review" -> {
                        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                ToolPaneHeader("需要复核（黄灯）", "当绿灯项不足以达成目标时可手动纳入，进入清理页后仍需逐项确认。")
                                SubtleTopChip(if (includeReviewTier) "已纳入方案" else "纳入此梯队") {
                                    includeReviewTier = !includeReviewTier
                                }
                            }
                            if (reviewItems.isEmpty()) ToolEmptyState("暂无黄灯复核项")
                            else LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                items(reviewItems, key = { it.id }) { item ->
                                    val inPlan = plan.any { it.id == item.id }
                                    Row(
                                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                            .background(if (inPlan) Color.White.copy(alpha = 0.06f) else Color.Transparent)
                                            .padding(horizontal = 10.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Icon(Icons.Rounded.Folder, contentDescription = null, tint = CleanerAccentAmber, modifier = Modifier.size(20.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(item.name, color = Color.White.copy(alpha = 0.95f), fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${item.appName} · ${item.reason}", color = Color.White.copy(alpha = 0.48f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        if (inPlan) Text("已纳入", color = CleanerAccentAmber, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                                        Text(formatCleanerBytes(item.sizeBytes), color = Color.White.copy(alpha = 0.88f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        Column(
                            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            ToolPaneHeader("空间目标设定", "设定您希望达到的可用空间，系统优先从低风险缓存规划释放方案。")

                            Row(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.06f)).padding(16.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                InlineStatColumn("当前可用", "%.1f GB".format(currentFreeGb), Color.White)
                                InlineStatColumn("目标可用", "%.1f GB".format(targetFreeGb), CleanerAccentGreen)
                                InlineStatColumn("需要释放", "%.1f GB".format(needReleaseGb), CleanerAccentAmber)
                            }

                            SpatialSliderRow(
                                title = "拖动设定目标可用空间",
                                valueLabel = "需释放 %.1f GB".format(needReleaseGb),
                                value = targetFreeGb,
                                valueRange = sliderMin..sliderMax,
                                onValueChange = { targetFreeGb = it }
                            )

                            SubtleSegmentBar(
                                options = listOf("3" to "+3 GB", "5" to "+5 GB", "10" to "+10 GB", "20" to "+20 GB"),
                                selected = "",
                                onSelect = { delta ->
                                    targetFreeGb = (currentFreeGb + delta.toFloat()).coerceIn(sliderMin, sliderMax)
                                }
                            )

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("已纳入 ${plan.size} 项 · ${formatCleanerBytes(plannedBytes)}", color = Color.White.copy(alpha = 0.88f), fontSize = 13.sp)
                                    Text(
                                        if (stillShortBytes == 0L) "预计可达目标" else "仍差 ${formatCleanerBytes(stillShortBytes)}",
                                        color = if (stillShortBytes == 0L) CleanerAccentGreen else CleanerAccentAmber,
                                        fontSize = 13.sp, fontWeight = FontWeight.Medium
                                    )
                                }
                                Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f))) {
                                    Box(Modifier.fillMaxWidth(reachRatio).fillMaxHeight().clip(CircleShape).background(if (stillShortBytes == 0L) CleanerAccentGreen else CleanerAccentAmber))
                                }
                            }

                            // 极简无边框梯队行
                            Row(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.05f)).padding(horizontal = 12.dp, vertical = 11.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("建议清理（绿灯）· 已选 ${plan.count { it.safety.defaultSelected }} / ${safeItems.size} 项", color = Color.White.copy(alpha = 0.90f), fontSize = 13.sp)
                                Text(formatCleanerBytes(safeTotalBytes), color = CleanerAccentGreen, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.05f))
                                    .clickable { includeReviewTier = !includeReviewTier }.padding(horizontal = 12.dp, vertical = 11.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    CleanerTriCheckbox(
                                        state = if (includeReviewTier) TriCheckState.CHECKED else TriCheckState.UNCHECKED,
                                        tintChecked = Color.White,
                                        onClick = { includeReviewTier = !includeReviewTier }
                                    )
                                    Text("需要复核（黄灯）· 已选 ${plan.count { !it.safety.defaultSelected }} / ${reviewItems.size} 项", color = Color.White.copy(alpha = 0.90f), fontSize = 13.sp)
                                }
                                Text(formatCleanerBytes(reviewTotalBytes), color = CleanerAccentAmber, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }

            ToolFooterBar(
                summary = if (stillShortBytes > 0L) "仍差 ${formatCleanerBytes(stillShortBytes)}，可结合大文件管理评估" else "已满足空间目标",
                secondaryLabel = if (stillShortBytes > 0L) "前往大文件管理" else null,
                onSecondary = onOpenLargeFiles,
                primaryLabel = "复核所选文件",
                primaryEnabled = plan.isNotEmpty(),
                onPrimary = { onApplyPlanToResults(plan.map { it.id }.toSet()) }
            )
        }
    }
}

@Composable
private fun InlineStatColumn(label: String, value: String, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = Color.White.copy(alpha = 0.56f), fontSize = 11.5.sp)
        Text(value, color = color, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SubtleTopChip(label: String, showChevron: Boolean = false, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(label, color = Color.White.copy(alpha = 0.86f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
        if (showChevron) {
            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun SubtleSegmentBar(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(
        modifier = Modifier.clip(RoundedCornerShape(9.dp)).background(Color.White.copy(alpha = 0.06f)).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        options.forEach { (id, label) ->
            val active = id == selected
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (active) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable { onSelect(id) }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(label, color = Color.White.copy(alpha = if (active) 0.96f else 0.64f), fontSize = 11.5.sp, fontWeight = if (active) FontWeight.Medium else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun GhostRowAction(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(Color.White.copy(alpha = 0.09f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(label, color = Color.White.copy(alpha = 0.86f), fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ToolFooterBar(
    summary: String,
    primaryLabel: String?,
    primaryEnabled: Boolean,
    onPrimary: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            summary,
            color = Color.White.copy(alpha = 0.68f),
            fontSize = 12.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (secondaryLabel != null && onSecondary != null) {
                SubtleTopChip(secondaryLabel, onClick = onSecondary)
            }
            if (primaryLabel != null) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (primaryEnabled) Color.White.copy(alpha = 0.94f) else Color.White.copy(alpha = 0.10f))
                        .clickable(enabled = primaryEnabled, onClick = onPrimary)
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        primaryLabel,
                        color = if (primaryEnabled) Color(0xFF10204A) else Color.White.copy(alpha = 0.42f),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolPaneHeader(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(subtitle, color = Color.White.copy(alpha = 0.56f), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ToolEmptyState(text: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = Color.White.copy(alpha = 0.54f), fontSize = 13.5.sp)
    }
}

private fun locateFile(context: android.content.Context, path: String) {
    val folder = java.io.File(path).parent ?: return
    val intent = android.content.Intent(context, com.omniquest.app.ui.OmniFilesMainWindow::class.java)
        .putExtra("cleaner.folder", folder)
        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
    context.startActivity(intent)
}

@Composable
private fun ConfirmSpecialClean(
    snapshot: Any,
    content: @Composable ((String, () -> Unit) -> Unit) -> Unit
) {
    var pending by remember(snapshot) { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    Box(Modifier.fillMaxSize()) {
        content { message, action -> pending = message to action }
        pending?.let { (message, action) ->
            CleanerModalOverlay(
                title = "确认清理",
                subtitle = message,
                onDismiss = { pending = null },
                footer = {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CleanActionBtn("取消") { pending = null }
                        CleanActionBtn("确认清理", primary = true) {
                            pending = null
                            action()
                        }
                    }
                }
            ) {
                Text("增强缓存会永久删除。普通文件按回收站设置处理，未启用回收站时无法恢复。", color = CleanerAccentAmber)
            }
        }
    }
}
