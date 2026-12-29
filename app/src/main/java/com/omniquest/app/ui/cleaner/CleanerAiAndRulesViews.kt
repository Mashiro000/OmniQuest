package com.omniquest.app.ui.cleaner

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.ui.CleanActionBtn
import com.omniquest.app.ui.GlassPillButton
import com.omniquest.app.ui.SpatialSubPageTopBar
import com.omniquest.core.designsystem.SpatialTextField
import com.omniquest.core.designsystem.XrSwitch

/**
 * AI 智能清理分析中心（对应提示词第 8、9、10 节）：
 * - 6 种运行模式（关闭/手动/自动/指定应用/指定分类/未知文件）
 * - 只读 AI 客户端声明（复用现有 AI 助手配置，禁止调用删除/Shell/ADB）
 * - 隐私说明、脱敏保护开关、请求报文预览弹窗
 * - 结构化 AI 决策列表（CLEAN / REVIEW / KEEP / UNKNOWN + 置信度 + 删除影响）
 */
@Composable
internal fun CleanerAiAnalysisView(
    selectedMode: CleanerAiMode,
    scopeItems: List<CleanerUiItem>,
    target: String,
    onTarget: (String) -> Unit,
    onSelectMode: (CleanerAiMode) -> Unit,
    entries: List<AiAnalysisEntry>,
    analyzing: Boolean = false,
    statusMessage: String? = null,
    embedded: Boolean = false,
    previewPayloadProvider: (allowRealPackageName: Boolean, maxItems: Int) -> String = { _, _ -> "{}" },
    onRunAnalysis: (allowRealPackageName: Boolean, useCache: Boolean, maxItems: Int) -> Unit = { _, _, _ -> },
    onToggleAdopt: (String) -> Unit,
    onNotice: (String) -> Unit,
    onBack: () -> Unit
) {
    var allowRealPackageName by remember { mutableStateOf(false) }
    var previewBeforeSend by remember { mutableStateOf(true) }
    var enableResultCache by remember { mutableStateOf(true) }
    var maxItemsIndex by remember { mutableIntStateOf(1) } // 20 / 35 / 50
    var filterDecision by remember { mutableStateOf<AiDecision?>(null) }
    var showPayloadPreview by remember { mutableStateOf(false) }

    val maxItemsCount = when (maxItemsIndex) {
        0 -> 20
        2 -> 50
        else -> 35
    }
    val filteredEntries = remember(entries, filterDecision) {
        if (filterDecision == null) entries else entries.filter { it.decision == filterDecision }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (!embedded) {
                SpatialSubPageTopBar(
                    title = "AI 智能清理分析",
                    backLabel = "返回",
                    onBack = onBack,
                    trailing = {
                        CleanActionBtn("预览脱敏请求", primary = false) { showPayloadPreview = true }
                        CleanActionBtn(
                            text = if (analyzing) "分析中…" else "立即分析疑难项",
                            primary = true,
                            enabled = !analyzing && selectedMode != CleanerAiMode.DISABLED
                        ) {
                            if (previewBeforeSend) showPayloadPreview = true
                            else onRunAnalysis(allowRealPackageName, enableResultCache, maxItemsCount)
                        }
                    }
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CleanActionBtn("预览脱敏请求", primary = false) { showPayloadPreview = true }
                        CleanActionBtn(
                            text = if (analyzing) "分析中…" else "立即分析疑难项",
                            primary = true,
                            enabled = !analyzing && selectedMode != CleanerAiMode.DISABLED
                        ) {
                            if (previewBeforeSend) showPayloadPreview = true
                            else onRunAnalysis(allowRealPackageName, enableResultCache, maxItemsCount)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 左栏：AI 模式、模型连接状态与隐私脱敏控制
                Column(
                    modifier = Modifier
                        .weight(0.42f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 只读客户端与配置状态
                    CleanerGlassCard(strong = true, padding = 14.dp) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = CleanerAccentPurple, modifier = Modifier.size(18.dp))
                                Text("独立只读 AI 分析客户端", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                            CleanerBadge("复用 AI 助手配置", CleanerAccentGreen)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "OpenAI 兼容接口 · 仅分析结构化元数据，无任何文件删除、Shizuku、ADB 或 Shell 执行权限。",
                            color = Color.White.copy(alpha = 0.66f),
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )
                    }

                    // 6 种运行模式
                    CleanerGlassCard(padding = 14.dp) {
                        Text("运行模式", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            CleanerAiMode.entries.forEach { mode ->
                                val active = mode == selectedMode
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (active) CleanerAccentPurple.copy(alpha = 0.22f)
                                            else Color.White.copy(alpha = 0.05f)
                                        )
                                        .border(
                                            1.dp,
                                            if (active) CleanerAccentPurple.copy(alpha = 0.55f) else Color.Transparent,
                                            RoundedCornerShape(10.dp)
                                        )
                                        .clickable { onSelectMode(mode) }
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(if (active) CleanerAccentPurple else Color.White.copy(alpha = 0.28f))
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(mode.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                        Text(mode.desc, color = Color.White.copy(alpha = 0.56f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }

                    if (selectedMode == CleanerAiMode.SPECIFIC_APP || selectedMode == CleanerAiMode.SPECIFIC_CATEGORY) {
                        val options = scopeItems.filterNot { it.isSystemTrimAction }.associate {
                            if (selectedMode == CleanerAiMode.SPECIFIC_APP) it.packageName to it.appName
                            else it.category.id to it.category.title
                        }
                        if (options.isEmpty()) Text("请先扫描垃圾文件",color=Color.White)
                        options.forEach { (key,name) ->
                            CleanerFilterChip(name, target == key, onClick = { onTarget(key) })
                        }
                    }
                    // 隐私保护与脱敏设置
                    CleanerGlassCard(padding = 14.dp) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.Lock, contentDescription = null, tint = CleanerAccentGreen, modifier = Modifier.size(16.dp))
                            Text("隐私与性能控制", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "默认绝不上传文件内容、照片、视频、聊天记录、原始私人路径、完整应用列表、设备标识及密钥。",
                            color = Color.White.copy(alpha = 0.62f),
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        AiToggleRow("允许上传真实应用包名", "关闭时使用随机匿名代号替代", allowRealPackageName) {
                            allowRealPackageName = it
                        }
                        AiToggleRow("发送前预览脱敏请求", "确认无隐私字段后再提交分析", previewBeforeSend) {
                            previewBeforeSend = it
                        }
                        AiToggleRow("启用分析结果本地缓存", "减少 Token 消耗并支持离线复用", enableResultCache) {
                            enableResultCache = it
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("单次扫描分析上限", color = Color.White.copy(alpha = 0.80f), fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("20 项", "35 项", "50 项").forEachIndexed { idx, label ->
                                    CleanerFilterChip(label, maxItemsIndex == idx, onClick = { maxItemsIndex = idx })
                                }
                            }
                        }
                    }
                }

                // 右栏：结构化 AI 逐项判断结果
                Column(
                    modifier = Modifier
                        .weight(0.58f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CleanerFilterChip("全部 (${entries.size})", filterDecision == null, onClick = { filterDecision = null })
                            AiDecision.entries.forEach { d ->
                                val cnt = entries.count { it.decision == d }
                                CleanerFilterChip("${d.label} ($cnt)", filterDecision == d, onClick = { filterDecision = d })
                            }
                        }
                    }

                    CleanerNoticeBanner(
                        icon = Icons.Rounded.Security,
                        text = "安全边界：AI 可将推荐清理降级为复核/保留；AI 建议清理的未知项目仍须通过本地安全规则并由您手动确认。",
                        accent = CleanerAccentCyan
                    )

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(filteredEntries, key = { it.candidateId }) { entry ->
                            CleanerGlassCard(cornerRadius = 14.dp, padding = 14.dp) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CleanerBadge(entry.decision.label, entry.decision.color)
                                        CleanerBadge(entry.riskLabel, Color.White.copy(alpha = 0.78f))
                                        Text(
                                            text = entry.candidateId,
                                            color = Color.White.copy(alpha = 0.45f),
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                    Text(
                                        text = "置信度 ${(entry.confidence * 100).toInt()}%",
                                        color = entry.decision.color,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                                Text(entry.anonymizedLabel, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    "${entry.categoryTitle} · 大小区间 ${entry.sizeRange}",
                                    color = Color.White.copy(alpha = 0.56f),
                                    fontSize = 11.sp
                                )
                                Spacer(Modifier.height(8.dp))
                                Text("判断理由：${entry.reason}", color = Color.White.copy(alpha = 0.88f), fontSize = 12.sp, lineHeight = 17.sp)
                                Text("删除影响：${entry.impact}", color = CleanerAccentAmber.copy(alpha = 0.90f), fontSize = 12.sp, lineHeight = 17.sp)
                                Spacer(Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // 置信度条
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 16.dp)
                                            .height(5.dp)
                                            .clip(CircleShape)
                                            .background(Color.White.copy(alpha = 0.12f))
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(entry.confidence.coerceIn(0.05f, 1f))
                                                .fillMaxHeight()
                                                .clip(CircleShape)
                                                .background(entry.decision.color)
                                        )
                                    }
                                    CleanActionBtn(
                                        text = if (entry.adopted) "已同步到结果页" else "采纳建议",
                                        primary = !entry.adopted
                                    ) { onToggleAdopt(entry.candidateId) }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 脱敏请求内容预览弹窗
        if (showPayloadPreview) {
            val previewJson = remember(allowRealPackageName, maxItemsCount, entries) {
                previewPayloadProvider(allowRealPackageName, maxItemsCount)
            }
            CleanerModalOverlay(
                title = "AI 脱敏请求预览",
                subtitle = "仅发送以下去标识化元数据，不含文件内容与个人路径",
                onDismiss = { showPayloadPreview = false },
                footer = {
                    CleanActionBtn("取消") { showPayloadPreview = false }
                    CleanActionBtn("确认发送", primary = true, enabled = !analyzing && selectedMode != CleanerAiMode.DISABLED) {
                        showPayloadPreview = false
                        onRunAnalysis(allowRealPackageName, enableResultCache, maxItemsCount)
                    }
                }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.35f))
                        .padding(14.dp)
                ) {
                    Text(
                        text = previewJson,
                        color = Color(0xFFA7F3D0),
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 18.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun AiToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = Color.White.copy(alpha = 0.56f), fontSize = 11.sp)
        }
        XrSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * 在线清理规则中心（对应提示词第 6、7 节）：
 * - 规则版本、启用规则数、更新时间、数字签名与 SHA-256 校验状态
 * - 检查更新、更新全部、恢复默认、回退上一版本、查看匹配统计
 * - 可配置规则仓库地址与自动检查更新
 * - 左侧规则包列表（单独更新/启停/删除）+ 右侧规则详情、更新日志与试运行匹配数
 */
@Composable
internal fun CleanerRulesCenterView(
    packs: List<RulePackUi>,
    manifestVersion: String = "v2026.12.16-builtin",
    initialRepoUrl: String = "https://raw.githubusercontent.com/omniquest/cleaner-rules/main/manifest.json",
    embedded: Boolean = false,
    onRepoUrlChange: (String) -> Unit = {},
    autoCheckUpdates: Boolean,
    onAutoCheck: (Boolean) -> Unit,
    onCheckUpdates: () -> Unit = {},
    onTogglePack: (String) -> Unit,
    onUpdatePack: (String) -> Unit,
    onUpdateAll: () -> Unit,
    onDeletePack: (String) -> Unit = {},
    onRestoreDefaults: () -> Unit = {},
    onRollback: () -> Unit = {},
    onToggleRule: (String, String) -> Unit,
    onNotice: (String) -> Unit,
    onBack: () -> Unit
) {
    var selectedPackId by remember(packs) { mutableStateOf(packs.firstOrNull()?.id.orEmpty()) }
    var repoUrl by remember(initialRepoUrl) { mutableStateOf(initialRepoUrl) }

    var dryRunMode by remember { mutableStateOf(false) }

    val selectedPack = packs.firstOrNull { it.id == selectedPackId } ?: packs.firstOrNull()
    val totalEnabledRules = remember(packs) { packs.filter { it.enabled }.sumOf { it.ruleCount } }
    val pendingUpdates = remember(packs) { packs.count { it.hasUpdate } }

    Column(modifier = Modifier.fillMaxSize()) {
        if (!embedded) {
            SpatialSubPageTopBar(
                title = "在线清理规则中心",
                backLabel = "返回",
                onBack = onBack,
                trailing = {
                    CleanActionBtn(if (dryRunMode) "关闭匹配统计" else "查看匹配统计") {
                        dryRunMode = !dryRunMode
                    }
                    CleanActionBtn("检查更新", onClick = onCheckUpdates)
                    CleanActionBtn("更新全部 ($pendingUpdates)", primary = pendingUpdates > 0, enabled = pendingUpdates > 0) {
                        onUpdateAll()
                    }
                }
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CleanActionBtn(if (dryRunMode) "关闭匹配统计" else "查看匹配统计") {
                        dryRunMode = !dryRunMode
                    }
                    CleanActionBtn("检查更新", onClick = onCheckUpdates)
                    CleanActionBtn("更新全部 ($pendingUpdates)", primary = pendingUpdates > 0, enabled = pendingUpdates > 0) {
                        onUpdateAll()
                    }
                }
            }
        }

        // 顶部状态与服务器源条
        CleanerGlassCard(strong = true, cornerRadius = 16.dp, padding = 14.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CleanerBadge("当前清单 $manifestVersion", CleanerAccentCyan)
                    CleanerBadge("已启用 $totalEnabledRules 条规则", CleanerAccentGreen)
                    CleanerBadge("在线包须通过签名验证", CleanerAccentGreen)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CleanActionBtn("回退上一版本", onClick = onRollback)
                    CleanActionBtn("恢复默认规则", onClick = onRestoreDefaults)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SpatialTextField(
                    value = repoUrl,
                    onValueChange = {
                        repoUrl = it
                        onRepoUrlChange(it)
                    },
                    placeholder = "可配置规则仓库 manifest.json 地址（仅支持 HTTPS）",
                    modifier = Modifier.weight(1f)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("自动检查更新", color = Color.White.copy(alpha = 0.80f), fontSize = 12.sp)
                    XrSwitch(checked = autoCheckUpdates, onCheckedChange = { onAutoCheck(it) })
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // 双栏主从：左侧规则包列表，右侧规则详情与试运行匹配结果
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            LazyColumn(
                modifier = Modifier
                    .weight(0.42f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(packs, key = { it.id }) { pack ->
                    val active = pack.id == selectedPack?.id
                    CleanerGlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                1.dp,
                                if (active) CleanerAccentCyan.copy(alpha = 0.55f) else Color.Transparent,
                                RoundedCornerShape(14.dp)
                            ),
                        strong = active,
                        cornerRadius = 14.dp,
                        padding = 12.dp,
                        onClick = { selectedPackId = pack.id }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(pack.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (pack.hasUpdate) {
                                        CleanerBadge("新版本 ${pack.latestVersion}", CleanerAccentAmber)
                                    }
                                }
                                Text(
                                    "${pack.source} · ${pack.version} · ${pack.ruleCount} 条规则",
                                    color = Color.White.copy(alpha = 0.58f),
                                    fontSize = 11.sp
                                )
                            }
                            XrSwitch(checked = pack.enabled, onCheckedChange = { onTogglePack(pack.id) })
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${pack.fileName} · SHA ${pack.sha256Short}",
                                color = Color.White.copy(alpha = 0.44f),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            if (pack.hasUpdate) {
                                CleanActionBtn("更新", primary = true) { onUpdatePack(pack.id) }
                            }
                        }
                    }
                }
            }

            // 右侧详情面板
            if (selectedPack != null) {
                CleanerGlassCard(
                    modifier = Modifier
                        .weight(0.58f)
                        .fillMaxHeight(),
                    cornerRadius = 16.dp,
                    padding = 16.dp
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(selectedPack.name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "更新日期 ${selectedPack.updatedAt} · 仅描述声明式匹配条件，不含可执行指令",
                                color = Color.White.copy(alpha = 0.58f),
                                fontSize = 11.sp
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (selectedPack.hasUpdate) {
                                CleanActionBtn("下载 ${selectedPack.latestVersion}", primary = true) {
                                    onUpdatePack(selectedPack.id)
                                }
                            }
                            CleanActionBtn("删除已下载包") {
                                onDeletePack(selectedPack.id)
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    CleanerNoticeBanner(
                        icon = Icons.Rounded.Policy,
                        text = "更新日志：${selectedPack.changelog}",
                        accent = CleanerAccentCyan
                    )

                    if (dryRunMode) {
                        Spacer(Modifier.height(8.dp))
                        CleanerNoticeBanner(
                            icon = Icons.Rounded.PlayArrow,
                            text = "下方为上次扫描的实际匹配数。规则变更后需重新扫描。",
                            accent = CleanerAccentAmber
                        )
                    }

                    Spacer(Modifier.height(10.dp))

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(selectedPack.rules, key = { it.id }) { rule ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(rule.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                        CleanerBadge(rule.risk.shortLabel, rule.risk.color)
                                        if (dryRunMode) {
                                            CleanerBadge("上次命中 ${rule.dryRunHits} 项", CleanerAccentAmber)
                                        }
                                    }
                                    Text(
                                        text = "ID: ${rule.id} · 匹配: ${rule.matchSummary}",
                                        color = Color.White.copy(alpha = 0.56f),
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "删除影响：${rule.impact}",
                                        color = Color.White.copy(alpha = 0.72f),
                                        fontSize = 11.sp
                                    )
                                }
                                XrSwitch(checked = rule.enabled, onCheckedChange = { onToggleRule(selectedPack.id, rule.id) })
                            }
                        }
                    }
                }
            }
        }
    }
}
