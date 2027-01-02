package com.omniquest.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.cleaner.CleanerScanPhase
import com.omniquest.app.cleaner.CleanerScanProgress
import com.omniquest.app.nav.QuestNavState

internal enum class OptimizationModule(
    val label: String,
    val icon: EmblemStyle,
    val route: String,
    val palette: OrganicMeshPalette
) {
    FILES("垃圾清理", EmblemStyle.HEX_CLEANER, "cleaner", OrganicMeshPalettes.Cleaner),
    APPS("应用缓存", EmblemStyle.APP_GRID, "apps", OrganicMeshPalettes.SmartOverview),
    GUARD("后台管理", EmblemStyle.GUARD_SHIELD, "omniguard_hub", OrganicMeshPalettes.BackgroundGuard),
    STARTUP("开机自启", EmblemStyle.STARTUP_POWER, "startup", OrganicMeshPalettes.Startup),
    GAME("VR 性能调校", EmblemStyle.GAME_TUNING, "qgo_hub", OrganicMeshPalettes.GameTuning),
    SPACE("空间透镜", EmblemStyle.LENS_RADAR, "spacelens", OrganicMeshPalettes.SpaceLens)
}

internal data class OptimizationLiveScanState(
    val activeModule: OptimizationModule? = null,
    val completedResults: Map<OptimizationModule, String> = emptyMap(),
    val stageDetail: String = ""
)

internal data class ModuleResult(
    val module: OptimizationModule,
    val value: String,
    val note: String,
    val actionableCount: Int = 0
)

internal class OptimizationSummary(
    val cards: Map<OptimizationModule, ModuleResult>,
    val detail: String,
    val partial: Boolean,
    val busy: Boolean,
    val optimizing: Boolean,
    val cleaningModule: OptimizationModule? = null,
    val cleanedModules: Set<OptimizationModule> = emptySet(),
    val cleaningStatus: String? = null,
    val hasSelectedActions: Boolean = true,
    val selectedSummaryLabel: String = "立即清理",
    val rescan: () -> Unit,
    val optimize: () -> Unit,
    val open: (OptimizationModule) -> Unit,
    val permissions: () -> Unit,
    val showDetails: (ModuleResult) -> Unit,
    val clean: (OptimizationModule) -> Unit
)

@Composable
internal fun OptimizationScanPanel(
    progress: CleanerScanProgress,
    liveScan: OptimizationLiveScanState,
    stop: () -> Unit,
    summary: OptimizationSummary? = null
) {
    BackHandler { if (summary?.busy != true) stop() }
    val phase = progress.phase
    val activeModule = if (summary == null) liveScan.activeModule else null
    val detail = when {
        summary?.optimizing == true && !summary.cleaningStatus.isNullOrBlank() -> summary.cleaningStatus
        summary != null -> summary.detail
        else -> when (activeModule) {
            OptimizationModule.FILES -> when {
                phase == CleanerScanPhase.PREPARING -> progress.stageText
                progress.foundBytes > 0L ->
                    "${progress.stageText.trimEnd('…')} · 已检查 ${progress.filesVisited} 项 · 已发现 ${formatCleanerBytes(progress.foundBytes)}"
                else -> "${progress.stageText.trimEnd('…')} · 已检查 ${progress.filesVisited} 项"
            }
            null -> liveScan.stageDetail.ifBlank { "正在准备逐项扫描…" }
            else -> liveScan.stageDetail.ifBlank { "正在检查${activeModule.label}…" }
        }
    }

    // 计算六个模块的全局单调总进度（0% → 100%），不再中途消失或从 100% 归零重转
    val rawTotalProgress = if (summary != null) {
        1.0f
    } else {
        val baseFromCompleted = when {
            OptimizationModule.SPACE in liveScan.completedResults -> 1.0f
            OptimizationModule.GAME in liveScan.completedResults -> 0.93f
            OptimizationModule.STARTUP in liveScan.completedResults -> 0.84f
            OptimizationModule.GUARD in liveScan.completedResults -> 0.75f
            OptimizationModule.APPS in liveScan.completedResults -> 0.64f
            OptimizationModule.FILES in liveScan.completedResults -> 0.56f
            else -> 0.02f
        }
        val activeContribution = when (activeModule) {
            OptimizationModule.FILES -> 0.02f + 0.54f * progress.overallProgress.coerceIn(0f, 1f)
            OptimizationModule.APPS -> 0.60f
            OptimizationModule.GUARD -> 0.70f
            OptimizationModule.STARTUP -> 0.80f
            OptimizationModule.GAME -> 0.89f
            OptimizationModule.SPACE -> 0.96f
            null -> baseFromCompleted
        }
        maxOf(baseFromCompleted, activeContribution).coerceIn(0.02f, 1.0f)
    }
    var highestTotalProgress by remember(summary == null) { mutableFloatStateOf(if (summary != null) 1f else 0.02f) }
    if (rawTotalProgress > highestTotalProgress) {
        highestTotalProgress = rawTotalProgress
    }
    val animated = QuestNavState.animationsEnabled && !QuestNavState.lowOverheadMode
    val smoothTotalProgress by animateFloatAsState(
        targetValue = highestTotalProgress.coerceIn(0.02f, 1.0f),
        animationSpec = tween(durationMillis = if (animated) 280 else 0, easing = FastOutSlowInEasing),
        label = "overview_total_progress"
    )

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = minOf(maxWidth.value / 990f, maxHeight.value / 720f).coerceIn(.68f, 1.36f)
        val gap = (15 * scale).dp
        Column(Modifier.fillMaxSize().padding(horizontal = maxWidth * .05f)) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(.25f), contentAlignment = Alignment.CenterStart) {
                Column(
                    Modifier
                        .fillMaxWidth(if (summary == null) .76f else if (summary.partial) .46f else .56f)
                        .padding(start = gap)
                ) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy((12 * scale).dp)
                    ) {
                        Text(
                            text = when {
                                summary == null -> "正在扫描设备…"
                                summary.optimizing -> "正在清理优化…"
                                summary.cleanedModules.isNotEmpty() -> "清理完成"
                                else -> "扫描完成"
                            },
                            color = Color.White,
                            fontSize = (28 * scale).sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (summary == null) {
                            Text(
                                text = "${(smoothTotalProgress * 100).toInt()}%",
                                color = Color(0xFF38BDF8),
                                fontSize = (22 * scale).sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    Spacer(Modifier.height((6 * scale).dp))
                    Text(
                        text = detail,
                        color = Color.White.copy(.80f),
                        fontSize = (13.5 * scale).sp,
                        lineHeight = (19 * scale).sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (summary == null) {
                        Spacer(Modifier.height((10 * scale).dp))
                        // 全局唯一总进度条（覆盖全部 6 个模块）
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.92f)
                                .height((7 * scale).dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(smoothTotalProgress.coerceIn(0.03f, 1f))
                                    .clip(CircleShape)
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(Color(0xFF38BDF8), Color(0xFF818CF8), Color(0xFF34D399))
                                        )
                                    )
                            )
                        }
                    }
                }
                if (summary != null) {
                    Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (summary.partial) CleanActionBtn("权限", enabled = !summary.busy, onClick = summary.permissions)
                        CleanActionBtn("返回", enabled = !summary.busy, onClick = stop)
                        CleanActionBtn("重新扫描", enabled = !summary.busy, onClick = summary.rescan)
                        CleanActionBtn(
                            text = if (summary.optimizing) "正在清理…" else summary.selectedSummaryLabel,
                            primary = summary.hasSelectedActions,
                            enabled = !summary.busy && summary.hasSelectedActions,
                            onClick = summary.optimize
                        )
                    }
                } else Text("停止扫描", color = Color.White, fontSize = (15 * scale).sp, modifier = Modifier
                    .align(Alignment.CenterEnd).clip(CircleShape).background(Color.White.copy(.13f))
                    .clickable(onClick = stop)
                    .padding(horizontal = (21 * scale).dp, vertical = (11 * scale).dp))
            }
            // 对称 2×3 六选项卡片布局：点击任意卡片或「查看详情」单独查看该项明细
            Column(Modifier.fillMaxWidth().fillMaxHeight(.78f), verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    OrbitTile(
                        module = OptimizationModule.FILES,
                        summary = summary,
                        scale = scale,
                        scanning = activeModule == OptimizationModule.FILES,
                        completed = summary != null || OptimizationModule.FILES in liveScan.completedResults,
                        cleaning = summary?.cleaningModule == OptimizationModule.FILES,
                        cleaned = summary != null && OptimizationModule.FILES in summary.cleanedModules,
                        scanText = liveScan.completedResults[OptimizationModule.FILES],
                        live = if (progress.foundBytes > 0) "已发现 ${formatCleanerBytes(progress.foundBytes)}"
                            else if (progress.filesVisited > 0) "已检查 ${progress.filesVisited} 项"
                            else "正在检查缓存与残留"
                    )
                    OrbitTile(
                        module = OptimizationModule.APPS,
                        summary = summary,
                        scale = scale,
                        scanning = activeModule == OptimizationModule.APPS,
                        completed = summary != null || OptimizationModule.APPS in liveScan.completedResults,
                        cleaning = summary?.cleaningModule == OptimizationModule.APPS,
                        cleaned = summary != null && OptimizationModule.APPS in summary.cleanedModules,
                        scanText = liveScan.completedResults[OptimizationModule.APPS],
                        live = "正在核对应用缓存"
                    )
                    OrbitTile(
                        module = OptimizationModule.GUARD,
                        summary = summary,
                        scale = scale,
                        scanning = activeModule == OptimizationModule.GUARD,
                        completed = summary != null || OptimizationModule.GUARD in liveScan.completedResults,
                        cleaning = summary?.cleaningModule == OptimizationModule.GUARD,
                        cleaned = summary != null && OptimizationModule.GUARD in summary.cleanedModules,
                        scanText = liveScan.completedResults[OptimizationModule.GUARD],
                        live = "正在检查后台内存"
                    )
                }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    OrbitTile(
                        module = OptimizationModule.STARTUP,
                        summary = summary,
                        scale = scale,
                        scanning = activeModule == OptimizationModule.STARTUP,
                        completed = summary != null || OptimizationModule.STARTUP in liveScan.completedResults,
                        cleaning = summary?.cleaningModule == OptimizationModule.STARTUP,
                        cleaned = summary != null && OptimizationModule.STARTUP in summary.cleanedModules,
                        scanText = liveScan.completedResults[OptimizationModule.STARTUP],
                        live = "正在审计开机自启"
                    )
                    OrbitTile(
                        module = OptimizationModule.GAME,
                        summary = summary,
                        scale = scale,
                        scanning = activeModule == OptimizationModule.GAME,
                        completed = summary != null || OptimizationModule.GAME in liveScan.completedResults,
                        cleaning = summary?.cleaningModule == OptimizationModule.GAME,
                        cleaned = summary != null && OptimizationModule.GAME in summary.cleanedModules,
                        scanText = liveScan.completedResults[OptimizationModule.GAME],
                        live = "正在检查设备与调校"
                    )
                    OrbitTile(
                        module = OptimizationModule.SPACE,
                        summary = summary,
                        scale = scale,
                        scanning = activeModule == OptimizationModule.SPACE,
                        completed = summary != null || OptimizationModule.SPACE in liveScan.completedResults,
                        cleaning = summary?.cleaningModule == OptimizationModule.SPACE,
                        cleaned = summary != null && OptimizationModule.SPACE in summary.cleanedModules,
                        scanText = liveScan.completedResults[OptimizationModule.SPACE],
                        live = if (progress.dirsVisited > 0) "正在汇总 ${progress.dirsVisited} 个目录" else "正在汇总空间占用"
                    )
                }
            }
        }
    }
}

@Composable
private fun RowScope.OrbitTile(
    module: OptimizationModule,
    summary: OptimizationSummary?,
    scale: Float,
    scanning: Boolean,
    completed: Boolean,
    cleaning: Boolean = false,
    cleaned: Boolean = false,
    scanText: String?,
    live: String? = null
) {
    val card = summary?.cards?.getValue(module)
    val active = (summary == null && scanning) || cleaning
    val result = card?.value ?: scanText
    val shape = RoundedCornerShape((14 * scale).dp)
    val pad = (16 * scale).dp
    val verified = completed && result != null && result !in setOf("部分数据受限", "状态不可用")
    val animated = QuestNavState.animationsEnabled && !QuestNavState.lowOverheadMode
    // 仅在清理完成后平滑填充当前模块主题色（扫描完成不上色）
    val completionFillState = animateFloatAsState(
        targetValue = if (cleaned) 1f else 0f,
        animationSpec = tween(durationMillis = if (animated) 520 else 0, easing = FastOutSlowInEasing),
        label = "tile_module_fill_${module.name}"
    )
    val palette = module.palette
    val topColor = lerp(palette.keyLight, palette.accentGlow, 0.28f)
    val midColor = lerp(palette.midBase, palette.accentGlow, 0.45f)

    BoxWithConstraints(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .clip(shape)
            .background(Color.White.copy(if (active) .12f else .075f))
            .drawBehind {
                val fill = completionFillState.value
                if (fill > 0.005f) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.00f to topColor.copy(alpha = 0.62f * fill),
                                0.36f to midColor.copy(alpha = 0.34f * fill),
                                0.72f to palette.midBase.copy(alpha = 0.10f * fill),
                                1.00f to Color.Transparent
                            ),
                            startY = 0f,
                            endY = size.height
                        )
                    )
                    // 顶部柔和主题光带，增强当前模块完成的层次感
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                palette.keyLight.copy(alpha = 0.28f * fill),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.72f, 0f),
                            radius = size.maxDimension * 0.78f
                        )
                    )
                }
            }
            .then(
                if (summary == null) Modifier
                else Modifier.clickable(enabled = !summary.busy) {
                    if (card != null) summary.showDetails(card) else summary.open(module)
                }
            )
    ) {
        val diameter = minOf(maxHeight * .68f, maxWidth * .45f)
        Box(Modifier.align(Alignment.TopEnd).offset(diameter * .12f, -diameter * .14f)) {
            ScanOrbit(module.icon, diameter, playing = active)
        }
        Row(Modifier.padding(start = pad, top = pad), verticalAlignment = Alignment.CenterVertically) {
            if (cleaned) {
                Icon(Icons.Rounded.Check, null, Modifier.size((18 * scale).dp)
                    .background(Color.White.copy(.15f), CircleShape).padding(3.dp), tint = Color.White)
                Spacer(Modifier.width(6.dp))
            }
            Text(module.label, color = Color.White.copy(.90f), fontWeight = FontWeight.SemiBold, fontSize = (13 * scale).sp)
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(pad)) {
            if (active || result != null) {
                Text(
                    text = if (cleaning) "正在清理…" else result ?: "正在扫描…",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = (19 * scale).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height((8 * scale).dp))
            }
            if (module == OptimizationModule.GUARD && card != null && !cleaning) {
                Text(card.note, color = Color.White.copy(.78f), fontSize = (12 * scale).sp, maxLines = 1)
                Spacer(Modifier.height((4 * scale).dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy((6 * scale).dp)) {
                Text(when {
                cleaning -> summary?.cleaningStatus ?: "正在处理${module.label}…"
                cleaned -> "已清理完成"
                module == OptimizationModule.GUARD && card != null -> ""
                verified -> card?.note ?: "已完成"
                result != null -> "未验证"
                active -> live.orEmpty()
                else -> "等待扫描"
                }, modifier = Modifier.weight(1f), color = Color.White.copy(.72f),
                    fontSize = (12.5 * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (summary != null && card != null) {
                    TileAction("查看详情", scale, !summary.busy) { summary.showDetails(card) }
                    if (card.actionableCount > 0 || module in setOf(OptimizationModule.APPS, OptimizationModule.SPACE)) {
                        TileAction(when (module) {
                            OptimizationModule.FILES -> "清理"
                            OptimizationModule.APPS -> "缓存"
                            OptimizationModule.GUARD -> "释放"
                            OptimizationModule.STARTUP -> "关闭"
                            OptimizationModule.GAME -> "维护"
                            OptimizationModule.SPACE -> "整理"
                        }, scale, !summary.busy) { summary.clean(module) }
                    }
                }
            }
        }
    }
}


@Composable
private fun TileAction(label: String, scale: Float, enabled: Boolean, click: () -> Unit) {
    Text(label, fontSize = (11 * scale).sp, color = Color.White.copy(.94f), maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color.White.copy(.15f))
            .clickable(enabled = enabled, onClick = click)
            .padding(horizontal = (8 * scale).dp, vertical = (5 * scale).dp))
}
