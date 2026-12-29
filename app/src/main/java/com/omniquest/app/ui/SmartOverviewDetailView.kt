package com.omniquest.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.omniquest.app.cleaner.CleanerUnifiedScanResult
import com.omniquest.app.omniguard.GuardAppEntry
import com.omniquest.app.omniguard.MemorySnapshot
import com.omniquest.app.qgo.QgoConfig
import com.omniquest.app.qgo.QgoPresetCatalog
import com.omniquest.app.overview.GuardRecommendations
import com.omniquest.app.overview.SmartCarePlan
import com.omniquest.app.ui.cleaner.CleanerTriCheckbox
import com.omniquest.app.ui.cleaner.CleanerUiItem
import com.omniquest.app.ui.cleaner.TriCheckState
import com.omniquest.app.ui.cleaner.UnifiedJunkCategory

@Composable
internal fun SmartOverviewDetailView(
    module: OptimizationModule,
    scanResult: CleanerUnifiedScanResult,
    selectedIds: Set<String>,
    guardApps: List<GuardAppEntry>,
    guardMem: MemorySnapshot,
    qgoConfig: QgoConfig,
    refreshHz: String,
    temperature: String,
    freeStorageText: String,
    report: com.omniquest.app.overview.OverviewScanReport?,
    onPlan: (OptimizationModule) -> Unit,
    onCaches: () -> Unit,
    onStartup: (StartupAppItem) -> Unit,
    onTune: (Set<String>) -> Unit,
    recommendations: GuardRecommendations,
    guardReady: Boolean,
    onAuthorize: () -> Unit,
    onGuardPlan: (SmartCarePlan) -> Unit,
    selectedStartupPackages: Set<String> = emptySet(),
    onUpdateStartupPackages: (Set<String>) -> Unit = {},
    selectedGuardPackages: Set<String> = emptySet(),
    onUpdateGuardPackages: (Set<String>) -> Unit = {},
    selectedEnrollPackages: Set<String> = emptySet(),
    onUpdateEnrollPackages: (Set<String>) -> Unit = {},
    onNotice: (String) -> Unit,
    storageView: @Composable (() -> Unit) -> Unit,
    onToggleItem: (String) -> Unit,
    onToggleItems: (List<String>, Boolean) -> Unit,
    onOpenModule: (OptimizationModule) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    var sortBySize by remember(module) { mutableStateOf(true) }

    val selectedCleanerItems = remember(scanResult.items, selectedIds) {
        scanResult.items.filter { it.id in selectedIds && it.safety.canClean }
    }
    val selectedCleanerBytes = remember(selectedCleanerItems) {
        selectedCleanerItems.sumOf { it.sizeBytes }
    }

    when (module) {
        OptimizationModule.FILES -> {
            val categories = remember(scanResult.items) {
                val present = scanResult.items.map { it.category }.distinct()
                UnifiedJunkCategory.entries.filter { it in present }
            }
            var selectedCatId by remember(categories) {
                mutableStateOf(categories.firstOrNull()?.id ?: "empty")
            }
            val activeCat = categories.firstOrNull { it.id == selectedCatId } ?: categories.firstOrNull()
            val navItems = remember(categories, scanResult.items) {
                if (categories.isEmpty()) {
                    listOf(MasterDetailNavItem("empty", "清理清单", Icons.Rounded.CleaningServices, "0"))
                } else {
                    categories.map { cat ->
                        val catItems = scanResult.items.filter { it.category == cat }
                        val total = catItems.sumOf { it.sizeBytes }
                        MasterDetailNavItem(
                            id = cat.id,
                            title = cat.title,
                            icon = cat.icon,
                            countText = if (cat.noByteClaim) "${catItems.size} 项" else formatCleanerBytes(total)
                        )
                    }
                }
            }
            val rightItems = remember(scanResult.items, activeCat, sortBySize) {
                val list = if (activeCat == null) emptyList() else scanResult.items.filter { it.category == activeCat }
                if (sortBySize) list.sortedByDescending { it.sizeBytes } else list.sortedBy { it.name }
            }

            SpatialMasterDetailShell(
                sectionTitle = "${module.label} · 详细清单",
                backLabel = "返回智能优化",
                onBack = onBack,
                topBarTrailing = {
                    DetailSortChip(
                        label = if (sortBySize) "排序方式：大小" else "排序方式：名称",
                        onClick = { sortBySize = !sortBySize }
                    )
                },
                navItems = navItems,
                selectedId = activeCat?.id ?: "empty",
                onSelectNav = { selectedCatId = it }
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val cleanableIds = remember(rightItems) { rightItems.filter { it.safety.canClean }.map { it.id } }
                    val allChecked = cleanableIds.isNotEmpty() && cleanableIds.all { it in selectedIds }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = activeCat?.title ?: "暂无可清理项",
                                color = Color.White,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = activeCat?.subtitle ?: "当前扫描未发现符合安全清理规则的冗余文件。",
                                color = Color.White.copy(alpha = 0.62f),
                                fontSize = 12.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (cleanableIds.isNotEmpty()) {
                            Spacer(Modifier.width(12.dp))
                            CleanActionBtn(if (allChecked) "取消本类" else "全选本类") {
                                onToggleItems(cleanableIds, !allChecked)
                            }
                        }
                    }

                    if (rightItems.isEmpty()) {
                        DetailEmptyBox("该分类下暂无可展示的项目")
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            items(rightItems, key = { it.id }) { item ->
                                CleanerDetailCheckRow(
                                    item = item,
                                    checked = item.id in selectedIds,
                                    onToggle = { if (item.safety.canClean) onToggleItem(item.id) }
                                )
                            }
                        }
                    }

                    DetailFooterBar(
                        summary = if (selectedCleanerItems.isEmpty()) "尚未选择清理项"
                        else "已选择 ${selectedCleanerItems.size} 项 · ${formatCleanerBytes(selectedCleanerBytes)}",
                        moduleLabel = module.label,
                        onOpenModule = { onOpenModule(module) },
                        action = {
                            CleanActionBtn("立即删除选中", primary = selectedCleanerItems.isNotEmpty(), enabled = selectedCleanerItems.isNotEmpty()) { onPlan(module) }
                        },
                        onDone = { onBack() }
                    )
                }
            }
        }

        OptimizationModule.GUARD -> {
            val managed = guardApps.filter { it.isManaged && !it.isSystemApp }
            val locked = guardApps.filter { it.isProtected || it.isSystemApp || it.isStaticVpn || it.isUserProtected }
            val pending = recommendations.unmanaged
            val sleepers = recommendations.managed.map { it.packageName }.toSet()
            var tab by remember { mutableStateOf("suggested") }
            val enroll = selectedEnrollPackages
            val sleep = selectedGuardPackages
            val nav = listOf(
                MasterDetailNavItem("suggested", "可休眠后台", Icons.Rounded.Memory, "${pending.size + sleepers.size}"),
                MasterDetailNavItem("managed", "已纳管应用", Icons.Rounded.Shield, "${managed.size}"),
                MasterDetailNavItem("protected", "受保护应用", Icons.Rounded.Lock, "${locked.size}")
            )
            val plan = when (tab) {
                "suggested" -> SmartCarePlan(enrollPackages = enroll, guardPackages = sleep)
                "managed" -> SmartCarePlan(guardPackages = sleep)
                else -> SmartCarePlan()
            }
            val count = plan.enrollPackages.size + plan.guardPackages.size
            val rss = recommendations.running.filter { it.packageName in plan.enrollPackages || it.packageName in plan.guardPackages }
                .sumOf { it.rssKb ?: 0L } / 1024
            SpatialMasterDetailShell(
                sectionTitle = "${module.label} · 详细清单",
                backLabel = "返回智能优化",
                onBack = onBack,
                topBarTrailing = {
                    if (!guardReady) CleanActionBtn("检查权限", onClick = onAuthorize)
                    DetailSortChip(if (sortBySize) "按内存" else "按名称") { sortBySize = !sortBySize }
                },
                navItems = nav,
                selectedId = tab,
                onSelectNav = { tab = it }
            ) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DetailHeader(nav.first { it.id == tab }.title, when {
                        !guardReady -> "保护信息未核实，暂时只读。请检查特权通道并重新体检。"
                        tab == "managed" -> "只休眠已勾选、正在运行且不受保护的后台应用。"
                        tab == "protected" -> "系统核心、前台、输入法、无障碍、VPN、音频与投屏等保护项不可操作。"
                        else -> "${recommendations.highMemory.size} 个未纳管后台超过 30 MB · 勾选变化会自动同步至主页面"
                    })
                    fun sorted(entries: List<GuardAppEntry>) = if (sortBySize) entries.sortedByDescending { it.rssKb ?: 0 } else entries.sortedBy { it.label }
                    androidx.compose.runtime.key(tab) {
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            when (tab) {
                                "suggested" -> {
                                    if (pending.isEmpty() && sleepers.isEmpty()) item {
                                        Text(if (guardReady) "当前无需要释放的后台应用" else "部分数据受限", color = Color.White)
                                    }
                                    if (sleepers.isNotEmpty()) item { Text("已纳管 · 运行中", color = Color(0xFF93C5FD)) }
                                    items(sorted(recommendations.managed), key = { "managed:" + it.packageName }) { app ->
                                        CareOption("${app.label} · RSS ${(app.rssKb ?: 0) / 1024} MB", app.packageName in sleep) {
                                            onUpdateGuardPackages(if (it) sleep + app.packageName else sleep - app.packageName)
                                        }
                                    }
                                    if (pending.isNotEmpty()) item { Text("未纳管 · 纳管并休眠", color = Color(0xFF93C5FD)) }
                                    items(sorted(pending), key = { "enroll:" + it.packageName }) { app ->
                                        val mb = (app.rssKb ?: 0) / 1024
                                        val state = when {
                                            !app.isRunning -> "仅纳管"
                                            (app.rssKb ?: 0) > 30L * 1024 -> "高内存后台 · RSS $mb MB"
                                            else -> "RSS $mb MB"
                                        }
                                        CareOption("${app.label} · $state", app.packageName in enroll, accent = app.isRunning && (app.rssKb ?: 0) > 30L * 1024) {
                                            onUpdateEnrollPackages(if (it) enroll + app.packageName else enroll - app.packageName)
                                        }
                                    }
                                }
                                else -> {
                                    val entries = if (tab == "managed") managed else locked
                                    if (entries.isEmpty()) item { Text("当前分组下没有应用", color = Color.White) }
                                    items(sorted(entries), key = { it.packageName }) { app ->
                                        if (tab == "managed" && app.packageName in sleepers) {
                                            CareOption("${app.label} · RSS ${(app.rssKb ?: 0) / 1024} MB", app.packageName in sleep) {
                                                onUpdateGuardPackages(if (it) sleep + app.packageName else sleep - app.packageName)
                                            }
                                        } else {
                                            DetailInfoRow(Icons.Rounded.Lock, Color(0xFF93C5FD), app.label, app.packageName,
                                                when {
                                                    app.isProtected -> app.protectionReason.label
                                                    app.isSystemApp -> "系统应用"
                                                    app.isStaticVpn -> "VPN"
                                                    else -> app.runtimeState.label
                                                })
                                        }
                                    }
                                }
                            }
                        }
                    }
                    DetailFooterBar(
                        summary = if (tab == "protected") "只读 · 可用内存 ${guardMem.availableMb} MB" else "已选 $count 项 · 预计释放 $rss MB",
                        moduleLabel = module.label, onOpenModule = { onOpenModule(module) },
                        action = {
                            if (tab != "protected") CleanActionBtn("立即释放所选", primary = guardReady && count > 0, enabled = guardReady && count > 0) { onGuardPlan(plan) }
                        }, onDone = onBack
                    )
                }
            }
        }

        OptimizationModule.STARTUP -> {
            val startup = report?.startup
            val startupReady = startup?.available == true && guardReady
            val recommendedBoot = startup?.recommended.orEmpty()
            val thirdParty = startup?.items.orEmpty().filter { it.advice != com.omniquest.app.overview.StartupAdvice.CORE }
            val coreItems = startup?.items.orEmpty().filter { it.advice == com.omniquest.app.overview.StartupAdvice.CORE }
            var tab by remember { mutableStateOf("recommended") }
            val nav = listOf(
                MasterDetailNavItem("recommended", "建议关闭自启", Icons.Rounded.Tune, "${recommendedBoot.size}"),
                MasterDetailNavItem("all_third", "全部第三方自启", Icons.Rounded.Apps, "${thirdParty.size}"),
                MasterDetailNavItem("core", "系统核心保护", Icons.Rounded.Lock, "${coreItems.size}")
            )

            SpatialMasterDetailShell(
                sectionTitle = "${module.label} · 详细清单",
                backLabel = "返回智能优化",
                onBack = onBack,
                topBarTrailing = {
                    if (!startupReady) CleanActionBtn("检查权限", onClick = onAuthorize)
                },
                navItems = nav,
                selectedId = tab,
                onSelectNav = { tab = it }
            ) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DetailHeader(
                        title = nav.first { it.id == tab }.title,
                        subtitle = when {
                            !startupReady -> "未连接增强权限或系统暂不支持开机广播拦截，当前仅供查看。"
                            tab == "recommended" -> "已为您默认勾选非必要开机自启应用，返回点击「立即清理」或下方按钮即可批量关闭。"
                            tab == "all_third" -> "所有声明了开机启动广播的第三方应用，可单独开启或关闭。"
                            else -> "系统核心服务与输入法、无障碍等受保护自启项不可禁用。"
                        }
                    )
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        when (tab) {
                            "recommended" -> {
                                if (recommendedBoot.isEmpty()) {
                                    item {
                                        Text(
                                            text = if (startupReady) "未发现需要关闭的非必要开机自启应用" else "自启审计受限，请连接增强权限后重新扫描",
                                            color = Color.White.copy(alpha = 0.72f),
                                            fontSize = 13.sp
                                        )
                                    }
                                } else {
                                    items(recommendedBoot, key = { it.packageName }) { app ->
                                        CareOption(
                                            label = "${app.label}（${app.packageName}）· ${app.protectReason}",
                                            checked = app.packageName in selectedStartupPackages
                                        ) { checked ->
                                            if (startupReady) {
                                                onUpdateStartupPackages(
                                                    if (checked) selectedStartupPackages + app.packageName
                                                    else selectedStartupPackages - app.packageName
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            "all_third" -> {
                                if (thirdParty.isEmpty()) {
                                    item { Text("未检测到第三方自启动应用", color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp) }
                                } else {
                                    items(thirdParty, key = { it.packageName }) { app ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(Color.White.copy(alpha = 0.05f))
                                                .padding(horizontal = 12.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(app.label, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                                Text("${app.packageName} · ${app.advice.label} · ${app.protectReason}", color = Color.White.copy(alpha = 0.56f), fontSize = 11.5.sp)
                                            }
                                            CleanActionBtn(
                                                text = when {
                                                    app.receiverMode -> "前往自启页"
                                                    app.isProtected -> "已保护"
                                                    !startupReady -> "只读"
                                                    app.bootAllowed -> "禁止自启"
                                                    else -> "已禁止（点击恢复）"
                                                },
                                                enabled = (startupReady && !app.isProtected) || app.receiverMode
                                            ) {
                                                if (app.receiverMode) onOpenModule(module) else onStartup(app)
                                            }
                                        }
                                    }
                                }
                            }
                            else -> {
                                if (coreItems.isEmpty()) {
                                    item { Text("暂无核心自启记录", color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp) }
                                } else {
                                    items(coreItems, key = { it.packageName }) { app ->
                                        DetailInfoRow(Icons.Rounded.Lock, Color(0xFF93C5FD), app.label, app.packageName, app.protectReason)
                                    }
                                }
                            }
                        }
                    }
                    DetailFooterBar(
                        summary = if (startupReady) "已勾选 ${selectedStartupPackages.size} 项建议关闭的自启应用" else "只读模式",
                        moduleLabel = module.label,
                        onOpenModule = { onOpenModule(module) },
                        action = {
                            CleanActionBtn(
                                text = "立即关闭已选",
                                primary = startupReady && selectedStartupPackages.isNotEmpty(),
                                enabled = startupReady && selectedStartupPackages.isNotEmpty()
                            ) {
                                onGuardPlan(SmartCarePlan(startupPackages = selectedStartupPackages))
                            }
                        },
                        onDone = onBack
                    )
                }
            }
        }

        OptimizationModule.GAME -> {
            val dead = report?.vr?.deadProfiles.orEmpty()
            val untuned = report?.vr?.untunedGames.orEmpty()
            val recommended = report?.vr?.recommendedGames.orEmpty()
            val labels = report?.vr?.labels.orEmpty()
            val profiles = remember(qgoConfig.gameProfiles) { qgoConfig.gameProfiles.values.toList() }
            val shaders = remember(scanResult.items) {
                scanResult.items.filter { it.matchedRuleId in setOf("shader_cache", "vulkan_pipeline", "shader_files") && it.safety.canClean }
            }
            var tabId by remember { mutableStateOf(if (dead.isNotEmpty() || untuned.isNotEmpty()) "audit" else if (profiles.isNotEmpty()) "profiles" else if (shaders.isNotEmpty()) "shaders" else "status") }
            val navItems = remember(profiles.size, shaders.size, dead, untuned) {
                listOf(
                    MasterDetailNavItem("audit", "调校建议", Icons.Rounded.Tune, "${dead.size + untuned.size}"),
                    MasterDetailNavItem("profiles", "已调校游戏", Icons.Rounded.SportsEsports, "${profiles.size}"),
                    MasterDetailNavItem("shaders", "着色器缓存", Icons.Rounded.CleaningServices, "${shaders.size}"),
                    MasterDetailNavItem("status", "设备运行状态", Icons.Rounded.Tune, refreshHz)
                )
            }

            SpatialMasterDetailShell(
                sectionTitle = "${module.label} · 详细清单",
                backLabel = "返回智能优化",
                onBack = onBack,
                navItems = navItems,
                selectedId = tabId,
                onSelectNav = { tabId = it }
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (tabId) {
                        "audit" -> {
                            DetailHeader("调校建议", "发现 ${recommended.size} 款已装 VR 游戏有推荐调校方案未套用。保存后下次启动时生效。")
                            if (recommended.isNotEmpty()) CleanActionBtn("批量保存推荐方案", primary = true) { onTune(recommended) }
                            if (dead.isEmpty() && untuned.isEmpty()) {
                                DetailEmptyBox(if (report?.vr == null) "配置状态不可用" else "状态良好")
                            } else LazyColumn(Modifier.weight(1f)) {
                                items(dead.toList()) { Text("失效 · $it", color = Color.White) }
                                items(untuned.toList()) { pkg ->
                                    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(labels[pkg] ?: pkg, Modifier.weight(1f), color = Color.White)
                                        val tier = QgoPresetCatalog.recommendedTier(pkg, labels[pkg])
                                        if (tier != null) CleanActionBtn("保存${tier.label}") { onTune(setOf(pkg)) }
                                        else CleanActionBtn("手动调校") { onOpenModule(module) }
                                    }
                                }
                            }
                        }
                        "profiles" -> {
                            DetailHeader("已调校游戏", "当前已保存独立分辨率、刷新率与性能档位的游戏配置。")
                            if (profiles.isEmpty()) {
                                DetailEmptyBox("尚未为任何游戏配置独立调校方案")
                            } else {
                                LazyColumn(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    items(profiles, key = { it.packageName }) { p ->
                                        DetailInfoRow(
                                            icon = Icons.Rounded.SportsEsports,
                                            iconTint = Color(0xFFA78BFA),
                                            title = p.packageName,
                                            subtitle = p.compactSummary(),
                                            trailing = "${p.resolutionPercent}%"
                                        )
                                    }
                                }
                            }
                        }

                        "shaders" -> {
                            DetailHeader("着色器缓存", "删除后首次进入游戏可能重新编译着色器，勾选后可在清理页确认。")
                            if (shaders.isEmpty()) {
                                DetailEmptyBox("本轮未发现可清理的着色器缓存")
                            } else {
                                LazyColumn(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    items(shaders, key = { it.id }) { item ->
                                        CleanerDetailCheckRow(
                                            item = item,
                                            checked = item.id in selectedIds,
                                            onToggle = { onToggleItem(item.id) }
                                        )
                                    }
                                }
                            }
                        }

                        else -> {
                            DetailHeader("设备运行状态", "当前头显实时刷新率、芯片温度与存储可用空间摘要。")
                            LazyColumn(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                item {
                                    DetailInfoRow(Icons.Rounded.Tune, Color(0xFF38BDF8), "当前刷新率", "头显显示输出实时刷新频率", refreshHz)
                                }
                                item {
                                    DetailInfoRow(Icons.Rounded.Memory, Color(0xFFF472B6), "SoC 芯片温度", "实时读取的处理器热传感器温度", temperature)
                                }
                                item {
                                    DetailInfoRow(Icons.Rounded.Folder, Color(0xFF34D399), "剩余存储空间", "设备共享存储可用容量", freeStorageText)
                                }
                            }
                        }
                    }

                    DetailFooterBar(
                        summary = "$refreshHz · $temperature · 已配置 ${profiles.size} 款游戏",
                        moduleLabel = module.label,
                        onOpenModule = { onOpenModule(module) },
                        action = {
                            CleanActionBtn("赛前备战") { onPlan(OptimizationModule.GUARD) }
                            CleanActionBtn("移除失效配置", enabled = dead.isNotEmpty()) { onPlan(module) }
                        },
                        onDone = { onBack() }
                    )
                }
            }
        }

        OptimizationModule.APPS -> {
            val appGroups = remember(scanResult.items, sortBySize) {
                scanResult.items.groupBy { it.packageName }.map { (pkg, list) ->
                    Triple(pkg, list.first().appName, list)
                }.let { groups ->
                    if (sortBySize) groups.sortedByDescending { it.third.sumOf { i -> i.sizeBytes } }
                    else groups.sortedBy { it.second }
                }
            }
            var selectedPkg by remember(appGroups) {
                mutableStateOf(appGroups.firstOrNull()?.first ?: "empty")
            }
            val activeGroup = appGroups.firstOrNull { it.first == selectedPkg } ?: appGroups.firstOrNull()
            val health = report?.apps
            val navItems = remember(appGroups, health) {
                listOf(MasterDetailNavItem("health", "应用诊断", Icons.Rounded.Radar, health?.installerCount?.toString() ?: "—")) +

                if (appGroups.isEmpty()) {
                    listOf(MasterDetailNavItem("empty", "应用缓存", Icons.Rounded.Apps, "0"))
                } else {
                    appGroups.map { (pkg, name, list) ->
                        MasterDetailNavItem(
                            id = pkg,
                            title = name,
                            icon = Icons.Rounded.Apps,
                            countText = formatCleanerBytes(list.sumOf { it.sizeBytes })
                        )
                    }
                }
            }

            SpatialMasterDetailShell(
                sectionTitle = "${module.label} · 详细清单",
                backLabel = "返回智能优化",
                onBack = onBack,
                topBarTrailing = {
                    DetailSortChip(
                        label = if (sortBySize) "排序方式：大小" else "排序方式：名称",
                        onClick = { sortBySize = !sortBySize }
                    )
                },
                navItems = navItems,
                selectedId = selectedPkg,
                onSelectNav = { selectedPkg = it }
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (selectedPkg == "health") {
                        DetailHeader("应用诊断", health?.let { "安装包 ${it.installerCount} 项 · 残留 ${formatCleanerBytes(it.residueBytes)}" } ?: "数据受限")
                        when {
                            health?.usageAvailable != true -> DetailEmptyBox("需授予使用情况访问权限")
                            health.unusedPackages.isEmpty() -> DetailEmptyBox("未发现久未使用的大型游戏")
                            else -> LazyColumn(Modifier.weight(1f)) {
                                items(health.unusedPackages.toList()) { Text("久未使用 · $it", color = Color.White) }
                            }
                        }
                    } else {
                    DetailHeader(
                        title = activeGroup?.second ?: "暂无应用缓存",
                        subtitle = activeGroup?.first ?: "共检查 ${scanResult.coverage.cacheFiles} 个缓存文件，暂无归属待清理项。"
                    )
                    val items = activeGroup?.third.orEmpty()
                    if (items.isEmpty()) {
                        DetailEmptyBox("当前应用下没有可展示的缓存记录")
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            items(items, key = { it.id }) { item ->
                                CleanerDetailCheckRow(
                                    item = item,
                                    checked = item.id in selectedIds,
                                    onToggle = { if (item.safety.canClean) onToggleItem(item.id) }
                                )
                            }
                        }
                    }

                    }
                    DetailFooterBar(
                        summary = if (selectedCleanerItems.isEmpty()) "共发现 ${scanResult.coverage.cacheFiles} 个缓存文件"
                        else "已选择 ${selectedCleanerItems.size} 项 · ${formatCleanerBytes(selectedCleanerBytes)}",
                        moduleLabel = module.label,
                        onOpenModule = { onOpenModule(module) },
                        action = {
                            CleanActionBtn("内部缓存", onClick = onCaches)
                            CleanActionBtn("清理选中", enabled = selectedCleanerItems.isNotEmpty()) { onPlan(OptimizationModule.FILES) }
                        },
                        onDone = { onBack() }
                    )
                }
            }
        }

        OptimizationModule.SPACE -> {
            var tabId by remember { mutableStateOf("categories") }
            val categoryStats = remember(scanResult.items, sortBySize) {
                scanResult.items.groupBy { it.category }.entries.map { (cat, list) ->
                    Triple(cat.title, "${list.size} 项 · ${cat.subtitle}", list.sumOf { it.sizeBytes })
                }.let { list ->
                    if (sortBySize) list.sortedByDescending { it.third } else list.sortedBy { it.first }
                }
            }
            val appStats = remember(scanResult.items, sortBySize) {
                scanResult.items.groupBy { it.packageName }.entries.map { (pkg, list) ->
                    Triple(list.first().appName, "$pkg · ${list.size} 项", list.sumOf { it.sizeBytes })
                }.let { list ->
                    if (sortBySize) list.sortedByDescending { it.third } else list.sortedBy { it.first }
                }
            }
            val navItems = remember(categoryStats.size, appStats.size, scanResult.inaccessibleAreas.size) {
                buildList {
                    add(MasterDetailNavItem("storage", "空间拆解", Icons.Rounded.Radar, ""))
                    add(MasterDetailNavItem("media", "录屏与截图", Icons.Rounded.Folder, ""))
                    add(MasterDetailNavItem("large", "大文件", Icons.Rounded.Folder, ""))
                    add(MasterDetailNavItem("categories", "按分类占用", Icons.Rounded.Radar, "${categoryStats.size}"))
                    add(MasterDetailNavItem("apps", "按应用占用", Icons.Rounded.Apps, "${appStats.size}"))
                    if (scanResult.inaccessibleAreas.isNotEmpty()) {
                        add(MasterDetailNavItem("restricted", "受限范围", Icons.Rounded.WarningAmber, "${scanResult.inaccessibleAreas.size}"))
                    }
                }
            }

            SpatialMasterDetailShell(
                sectionTitle = "${module.label} · 详细清单",
                backLabel = "返回智能优化",
                onBack = onBack,
                topBarTrailing = {
                    DetailSortChip(
                        label = if (sortBySize) "排序方式：大小" else "排序方式：名称",
                        onClick = { sortBySize = !sortBySize }
                    )
                },
                navItems = navItems,
                selectedId = tabId,
                onSelectNav = { tabId = it }
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (tabId) {
                        "storage" -> storageView { tabId = "categories" }
                        "media" -> com.omniquest.app.ui.cleaner.MediaAnalysisView(
                            remember(scanResult) { scanResult.readOnlyIndex?.questMedia.orEmpty() }, onNotice,
                            onBack = { tabId = "categories" }, embedded = true
                        )
                        "large" -> com.omniquest.app.ui.cleaner.LargeFilesView(
                            remember(scanResult) { scanResult.readOnlyIndex?.largeFiles.orEmpty() }, onNotice,
                            onBack = { tabId = "categories" }, embedded = true
                        )
                        "apps" -> {
                            DetailHeader("按应用占用", "已扫描候选文件的应用空间分布，可进入空间透镜按目录深入查看。")
                            if (appStats.isEmpty()) {
                                DetailEmptyBox("暂无应用占用明细")
                            } else {
                                LazyColumn(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    items(appStats, key = { it.first + it.second }) { (name, sub, bytes) ->
                                        DetailInfoRow(Icons.Rounded.Folder, Color(0xFF38BDF8), name, sub, formatCleanerBytes(bytes))
                                    }
                                }
                            }
                        }

                        "restricted" -> {
                            DetailHeader("受限范围", "以下目录因系统权限或 Shizuku 状态未能完整读取。")
                            LazyColumn(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(scanResult.inaccessibleAreas) { area ->
                                    DetailInfoRow(Icons.Rounded.WarningAmber, Color(0xFFFBBF24), area, "未验证目录", "受限")
                                }
                            }
                        }

                        else -> {
                            DetailHeader("按分类占用", "已盘点 ${scanResult.coverage.directories} 个目录、${scanResult.scannedFilesCount} 个文件。")
                            if (categoryStats.isEmpty()) {
                                DetailEmptyBox("暂无分类占用明细")
                            } else {
                                LazyColumn(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    items(categoryStats, key = { it.first }) { (name, sub, bytes) ->
                                        DetailInfoRow(Icons.Rounded.Folder, Color(0xFF38BDF8), name, sub, formatCleanerBytes(bytes))
                                    }
                                }
                            }
                        }
                    }

                    DetailFooterBar(
                        summary = "已检查 ${scanResult.coverage.directories} 个目录 · 可用 $freeStorageText",
                        moduleLabel = module.label,
                        onOpenModule = { onOpenModule(module) },
                        onDone = onBack
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailHeader(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text(
            text = subtitle,
            color = Color.White.copy(alpha = 0.62f),
            fontSize = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DetailSortChip(label: String, onClick: () -> Unit) {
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
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.72f),
            modifier = Modifier.size(15.dp)
        )
    }
}

@Composable
private fun CleanerDetailCheckRow(
    item: CleanerUiItem,
    checked: Boolean,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (checked) Color.White.copy(alpha = 0.08f) else Color.Transparent)
            .clickable(enabled = item.safety.canClean, onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CleanerTriCheckbox(
            state = if (checked) TriCheckState.CHECKED else TriCheckState.UNCHECKED,
            enabled = item.safety.canClean,
            tintChecked = Color.White,
            onClick = onToggle
        )
        Icon(
            imageVector = Icons.Rounded.Folder,
            contentDescription = null,
            tint = Color(0xFF38BDF8),
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = item.name,
                color = Color.White.copy(alpha = 0.95f),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = item.path.ifBlank { "${item.appName} · ${item.subTypeTag}" },
                color = Color.White.copy(alpha = 0.50f),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = if (item.isSystemTrimAction) "系统回收" else formatCleanerBytes(item.sizeBytes),
            color = Color.White.copy(alpha = 0.84f),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun DetailInfoRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    trailing: String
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
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = Color.White.copy(alpha = 0.95f),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = Color.White.copy(alpha = 0.52f),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = trailing,
            color = Color.White.copy(alpha = 0.86f),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.DetailEmptyBox(text: String) {
    Box(
        modifier = Modifier.weight(1f).fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White.copy(alpha = 0.56f), fontSize = 13.sp)
    }
}

@Composable
private fun DetailFooterBar(
    summary: String,
    moduleLabel: String,
    onOpenModule: () -> Unit,
    action: @Composable () -> Unit = {},
    onDone: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = summary,
            color = Color.White.copy(alpha = 0.78f),
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            action()
            CleanActionBtn("进入$moduleLabel", onClick = onOpenModule)
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.94f))
                    .clickable(onClick = onDone)
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "完成并返回",
                    color = Color(0xFF10204A),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
