package com.omniquest.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.nav.QuestNavState

internal data class SmartCareOutcomeRow(
    val category: String,
    val detail: String,
    val isWarning: Boolean = false
)

internal data class SmartCareOutcomeState(
    val rows: List<SmartCareOutcomeRow>,
    val fallbackMessage: String = ""
) {
    val hasIssues: Boolean
        get() = rows.any { it.isWarning } ||
            fallbackMessage.contains("未完成") ||
            fallbackMessage.contains("失败") ||
            fallbackMessage.contains("未确认")

    companion object {
        fun fromResults(results: List<String>, fallback: String = ""): SmartCareOutcomeState {
            val parsed = results.mapNotNull { entry ->
                val trimmed = entry.trim()
                if (trimmed.isEmpty()) return@mapNotNull null
                val parts = trimmed.split(" · ", limit = 2)
                val cat = if (parts.size == 2) parts[0].trim() else "智能优化"
                val detail = if (parts.size == 2) parts[1].trim() else trimmed
                val warning = detail.contains("未完成") ||
                    detail.contains("失败") && !detail.contains("失败 0") ||
                    detail.contains("未确认") ||
                    detail.contains("受限") ||
                    detail.contains("未授权")
                SmartCareOutcomeRow(cat, detail, warning)
            }
            return SmartCareOutcomeState(
                rows = if (parsed.isNotEmpty()) parsed else listOf(
                    SmartCareOutcomeRow(
                        category = "智能优化",
                        detail = fallback.ifBlank { "已完成所选优化操作" },
                        isWarning = fallback.contains("未完成") || fallback.contains("失败")
                    )
                ),
                fallbackMessage = fallback
            )
        }
    }
}

private val CareAccentCyan = Color(0xFF38BDF8)
private val CareAccentEmerald = Color(0xFF34D399)
private val CareAccentAmber = Color(0xFFFBBF24)
private val CareAccentViolet = Color(0xFFA78BFA)

/**
 * CleanMyMac 风格圆形玻璃勾选控件，替代生硬的默认 Material Checkbox。
 */
@Composable
internal fun CareCheckCircle(
    checked: Boolean,
    accent: Color = CareAccentCyan,
    onToggle: (Boolean) -> Unit
) {
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(if (checked) accent else Color.White.copy(alpha = 0.08f))
            .border(
                width = 1.2.dp,
                color = if (checked) accent else Color.White.copy(alpha = 0.30f),
                shape = CircleShape
            )
            .clickable { onToggle(!checked) },
        contentAlignment = Alignment.Center
    ) {
        if (checked) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = Color(0xFF071222),
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

/**
 * 统一的 CleanMyMac 风格方案卡片容器（半透明玻璃 + 左侧模块柔光 + 1dp 细描边）。
 */
@Composable
internal fun SmartCareSectionCard(
    title: String,
    subtitle: String? = null,
    badge: String? = null,
    icon: ImageVector,
    palette: OrganicMeshPalette,
    checked: Boolean? = null,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit = {}
) {
    val shape = RoundedCornerShape(18.dp)
    val accent = palette.keyLight
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color.White.copy(alpha = 0.075f))
            .drawBehind {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            accent.copy(alpha = 0.22f),
                            palette.accentGlow.copy(alpha = 0.06f),
                            Color.Transparent
                        ),
                        center = Offset(0f, 0f),
                        radius = size.maxDimension * 0.72f
                    )
                )
            }
            .border(1.dp, Color.White.copy(alpha = 0.13f), shape)
            .padding(horizontal = 18.dp, vertical = 15.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (checked != null && onCheckedChange != null) {
                        Modifier.clickable { onCheckedChange(!checked) }
                    } else Modifier
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            if (checked != null && onCheckedChange != null) {
                CareCheckCircle(checked = checked, accent = accent, onToggle = onCheckedChange)
            }
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(accent.copy(alpha = 0.38f), palette.accentGlow.copy(alpha = 0.20f))
                        )
                    )
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = Color.White.copy(alpha = 0.66f),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (!badge.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.18f))
                        .border(1.dp, accent.copy(alpha = 0.34f), CircleShape)
                        .padding(horizontal = 11.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = badge,
                        color = Color.White.copy(alpha = 0.94f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
        content()
    }
}

/**
 * 卡片内琥珀/提示玻璃横幅。
 */
@Composable
internal fun SmartCareNoticeStrip(
    text: String,
    accent: Color = CareAccentAmber,
    icon: ImageVector = Icons.Rounded.WarningAmber
) {
    val shape = RoundedCornerShape(11.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(accent.copy(alpha = 0.12f))
            .border(1.dp, accent.copy(alpha = 0.26f), shape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.88f),
            fontSize = 12.sp,
            lineHeight = 17.sp
        )
    }
}

/**
 * 可展开的子项分组（用于自启列表、纳管列表、受管后台列表）。
 */
@Composable
internal fun SmartCareExpandableGroup(
    title: String,
    subtitle: String? = null,
    badge: String,
    accent: Color,
    options: Map<String, String>,
    selected: Set<String>,
    onSelectionChange: (Set<String>) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val rowShape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(Color.White.copy(alpha = 0.055f))
            .border(1.dp, Color.White.copy(alpha = 0.08f), rowShape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CareCheckCircle(
                checked = selected.isNotEmpty(),
                accent = accent,
                onToggle = { onSelectionChange(if (it) options.keys.toSet() else emptySet()) }
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelectionChange(if (selected.isEmpty()) options.keys.toSet() else emptySet()) },
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = Color.White.copy(alpha = 0.60f),
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                text = badge,
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.10f))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = if (expanded) "收起" else "明细",
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium
                )
                Icon(
                    imageVector = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.80f),
                    modifier = Modifier.size(15.dp)
                )
            }
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
                Spacer(Modifier.height(2.dp))
                options.forEach { (pkg, label) ->
                    val checked = pkg in selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (checked) Color.White.copy(alpha = 0.06f) else Color.Transparent)
                            .clickable {
                                onSelectionChange(if (checked) selected - pkg else selected + pkg)
                            }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CareCheckCircle(checked = checked, accent = accent) { next ->
                            onSelectionChange(if (next) selected + pkg else selected - pkg)
                        }
                        Text(
                            text = label,
                            color = Color.White.copy(alpha = if (checked) 0.92f else 0.62f),
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * 阶段 1：CleanMyMac 风格全舞台「智能优化方案确认」视图。
 * 融入主窗口有机流体玻璃背景，替代原本突兀的纯色不透明弹窗。
 */
@Composable
internal fun SmartCarePlanStage(
    title: String,
    subtitle: String,
    summaryFooter: String,
    primaryLabel: String,
    primaryEnabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    headerTrailing: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    BackHandler(onBack = onDismiss)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 28.dp, end = 28.dp, top = 14.dp, bottom = 30.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 顶部返回与标题栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.11f))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = 13.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = "返回",
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "返回",
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.3).sp
                )
                Text(
                    text = subtitle,
                    color = Color.White.copy(alpha = 0.68f),
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            headerTrailing()
        }

        // 中间可滚动玻璃卡片区
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )

        // 底部操作栏（CleanMyMac 风格悬浮胶囊主按钮）
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.10f)))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = summaryFooter,
                color = Color.White.copy(alpha = 0.76f),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(12.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "取消",
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(
                            if (primaryEnabled) Color.White.copy(alpha = 0.94f)
                            else Color.White.copy(alpha = 0.14f)
                        )
                        .clickable(enabled = primaryEnabled, onClick = onConfirm)
                        .padding(horizontal = 24.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = if (primaryEnabled) Color(0xFF10182C) else Color.White.copy(alpha = 0.42f),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = primaryLabel,
                        color = if (primaryEnabled) Color(0xFF10182C) else Color.White.copy(alpha = 0.42f),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

/**
 * 阶段 2：CleanMyMac 风格全舞台「正在优化」动态进度页。
 */
@Composable
internal fun SmartCareExecutingStage(
    stageText: String,
    plannedSteps: List<String>
) {
    BackHandler(enabled = true) { /* 优化执行中不直接打断退出 */ }
    val animated = QuestNavState.animationsEnabled && !QuestNavState.lowOverheadMode
    val infinite = if (animated) rememberInfiniteTransition(label = "care_exec_anim") else null
    val spin by (infinite?.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart),
        label = "care_ring_spin"
    ) ?: remember { mutableStateOf(0f) })
    val sweep by (infinite?.animateFloat(
        initialValue = 90f,
        targetValue = 225f,
        animationSpec = infiniteRepeatable(tween(950, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "care_ring_sweep"
    ) ?: remember { mutableStateOf(180f) })
    val pulse by (infinite?.animateFloat(
        initialValue = 0.90f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(tween(1700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "care_aura_pulse"
    ) ?: remember { mutableStateOf(1f) })

    val activeIndex = remember(stageText, plannedSteps) {
        plannedSteps.indexOfFirst { step -> stageText.contains(step) }
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 32.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(32.dp)
    ) {
        Column(
            modifier = Modifier.weight(0.56f),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "正在执行智能优化",
                    color = Color.White,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.4).sp
                )
                Text(
                    text = "正在按安全策略逐项清理与调优，请稍候…",
                    color = Color.White.copy(alpha = 0.64f),
                    fontSize = 13.5.sp
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                val ringBrush = remember {
                    Brush.sweepGradient(
                        0.0f to CareAccentCyan.copy(alpha = 0.18f),
                        0.45f to CareAccentCyan,
                        0.78f to Color.White.copy(alpha = 0.95f),
                        1.0f to Color(0xFFF472B6)
                    )
                }
                Box(modifier = Modifier.size(62.dp), contentAlignment = Alignment.Center) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val stroke = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round)
                        drawArc(Color.White.copy(alpha = 0.14f), 0f, 360f, false, style = stroke)
                        rotate(degrees = spin - 90f) {
                            drawArc(ringBrush, 0f, sweep, false, style = stroke)
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stageText.ifBlank { "正在准备优化任务…" },
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (plannedSteps.isNotEmpty() && activeIndex >= 0) {
                            "第 ${activeIndex + 1} / ${plannedSteps.size} 项任务"
                        } else "正在校验目标状态",
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 12.5.sp
                    )
                }
            }

            if (plannedSteps.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = 0.065f))
                        .border(1.dp, Color.White.copy(alpha = 0.11f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    plannedSteps.forEachIndexed { idx, step ->
                        val isDone = activeIndex >= 0 && idx < activeIndex
                        val isCurrent = idx == activeIndex
                        val (stepIcon, stepColor) = resolveStepVisual(step)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            isDone -> CareAccentEmerald.copy(alpha = 0.22f)
                                            isCurrent -> stepColor.copy(alpha = 0.28f)
                                            else -> Color.White.copy(alpha = 0.08f)
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isDone) Icons.Rounded.Check else stepIcon,
                                    contentDescription = null,
                                    tint = when {
                                        isDone -> CareAccentEmerald
                                        isCurrent -> Color.White
                                        else -> Color.White.copy(alpha = 0.45f)
                                    },
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                            Text(
                                text = step,
                                color = Color.White.copy(alpha = if (isCurrent || isDone) 0.94f else 0.50f),
                                fontSize = 13.5.sp,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = when {
                                    isDone -> "已完成"
                                    isCurrent -> "处理中…"
                                    else -> "等待中"
                                },
                                color = when {
                                    isDone -> CareAccentEmerald
                                    isCurrent -> CareAccentCyan
                                    else -> Color.White.copy(alpha = 0.40f)
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        if (idx < plannedSteps.lastIndex) {
                            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.07f)))
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(0.44f)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(290.dp)) {
                drawCircle(
                    color = CareAccentCyan.copy(alpha = 0.09f),
                    radius = size.minDimension * 0.42f * pulse
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.11f),
                    radius = size.minDimension * 0.31f * pulse,
                    style = Stroke(width = 1.5.dp.toPx())
                )
            }
            ScanOrbit(EmblemStyle.PRISM_ORBIT, 248.dp, playing = true)
        }
    }
}

/**
 * 阶段 3：CleanMyMac X「Well Done!」风格全舞台优化完成战报页。
 */
@Composable
internal fun SmartCareOutcomeStage(
    outcome: SmartCareOutcomeState,
    scanning: Boolean,
    hasCurrentScan: Boolean,
    readiness: String,
    onRescan: () -> Unit,
    onDone: () -> Unit
) {
    BackHandler(onBack = onDone)
    val statusColor = if (outcome.hasIssues) CareAccentAmber else CareAccentEmerald

    LaunchedEffect(outcome) {
        DistortionWaveHostState.trigger(
            palette = OrganicMeshPalettes.SmartOverview,
            originFraction = Offset(0.78f, 0.47f)
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.Center)
                .padding(bottom = 58.dp),
            horizontalArrangement = Arrangement.spacedBy(32.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(0.58f),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // 完成状态胶囊
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(statusColor.copy(alpha = 0.16f))
                        .border(1.dp, statusColor.copy(alpha = 0.36f), CircleShape)
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (outcome.hasIssues) Icons.Rounded.WarningAmber else Icons.Rounded.Check,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = if (outcome.hasIssues) "优化已结束 · 部分项目需复核" else "智能优化已完成",
                        color = statusColor,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = if (outcome.hasIssues) "已处理可执行项目" else "设备状态已焕然一新",
                        color = Color.White,
                        fontSize = 32.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.5).sp
                    )
                    Text(
                        text = when {
                            scanning -> "正在后台重新采样设备状态…"
                            hasCurrentScan -> "当前设备状态 · $readiness"
                            else -> "已汇总本次各项执行结果"
                        },
                        color = Color.White.copy(alpha = 0.68f),
                        fontSize = 13.5.sp
                    )
                }

                // 结构化模块结果玻璃卡片
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 270.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.White.copy(alpha = 0.075f))
                        .border(1.dp, Color.White.copy(alpha = 0.13f), RoundedCornerShape(18.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    outcome.rows.forEachIndexed { idx, row ->
                        val (rowIcon, rowColor) = resolveStepVisual(row.category)
                        val iconTint = if (row.isWarning) CareAccentAmber else rowColor
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(iconTint.copy(alpha = 0.20f))
                                    .border(1.dp, iconTint.copy(alpha = 0.32f), RoundedCornerShape(9.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (row.isWarning) Icons.Rounded.WarningAmber else rowIcon,
                                    contentDescription = null,
                                    tint = if (row.isWarning) CareAccentAmber else Color.White,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = row.category,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = row.detail,
                                    color = Color.White.copy(alpha = if (row.isWarning) 0.90f else 0.74f),
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                        if (idx < outcome.rows.lastIndex) {
                            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
                        }
                    }
                }
            }

            // 右侧 3D 玻璃徽章 + 柔光
            Box(
                modifier = Modifier
                    .weight(0.42f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(280.dp)) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                statusColor.copy(alpha = 0.20f),
                                CareAccentCyan.copy(alpha = 0.08f),
                                Color.Transparent
                            )
                        )
                    )
                }
                ScanGlassIcon(EmblemStyle.PRISM_ORBIT, 244.dp)
            }
        }

        // 底部居中操作栏（与 CleanerReportView 保持一致）
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.13f))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                    .clickable(enabled = !scanning, onClick = onRescan)
                    .padding(horizontal = 20.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = if (scanning) 0.45f else 0.90f),
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = if (scanning) "正在刷新…" else "重新扫描",
                    color = Color.White.copy(alpha = if (scanning) 0.45f else 0.90f),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.94f))
                    .clickable(onClick = onDone)
                    .padding(horizontal = 36.dp, vertical = 11.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "完成",
                    color = Color(0xFF10182C),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

/**
 * 权限检查悬浮玻璃面板（替代原本的 CareOverlay("检查访问权限")）。
 */
@Composable
internal fun SmartCarePermissionsOverlay(
    issues: List<String>,
    needsAllFiles: Boolean,
    onUsageAccess: () -> Unit,
    onAllFiles: () -> Unit,
    onShizuku: () -> Unit,
    onRescan: () -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler(onBack = onDismiss)
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF040814).copy(alpha = 0.68f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.68f)
                .clip(shape)
                .background(Color(0xFF0E1730).copy(alpha = 0.94f))
                .drawBehind {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                OrganicMeshPalettes.SmartOverview.keyLight.copy(alpha = 0.22f),
                                OrganicMeshPalettes.SmartOverview.accentGlow.copy(alpha = 0.10f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.15f, 0f),
                            radius = size.maxDimension * 0.85f
                        )
                    )
                }
                .border(1.dp, Color.White.copy(alpha = 0.18f), shape)
                .clickable(enabled = false) {}
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "检查访问权限",
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "补齐受限权限后，智能优化可完整扫描存储、缓存与后台状态。",
                        color = Color.White.copy(alpha = 0.66f),
                        fontSize = 12.5.sp
                    )
                }
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Color.White, modifier = Modifier.size(16.dp))
                }
            }

            if (issues.isNotEmpty()) {
                SmartCareNoticeStrip(
                    text = "当前受限项：${issues.joinToString(" · ")}",
                    accent = CareAccentAmber,
                    icon = Icons.Rounded.Info
                )
            }

            PermissionActionRow(
                icon = Icons.Rounded.QueryStats,
                accent = CareAccentCyan,
                title = "使用情况访问",
                subtitle = "用于统计应用缓存大小与长期未使用应用",
                actionLabel = "前往授权",
                onClick = onUsageAccess
            )
            if (needsAllFiles) {
                PermissionActionRow(
                    icon = Icons.Rounded.FolderOpen,
                    accent = CareAccentEmerald,
                    title = "所有文件访问",
                    subtitle = "用于完整扫描共享存储残留与大文件",
                    actionLabel = "前往授权",
                    onClick = onAllFiles
                )
            }
            PermissionActionRow(
                icon = Icons.Rounded.Terminal,
                accent = CareAccentViolet,
                title = "Shizuku 增强授权",
                subtitle = "用于后台管理 · OmniGuard、自启管控与增强缓存清理",
                actionLabel = "检查授权",
                onClick = onShizuku
            )

            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.10f)))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CleanActionBtn("稍后再说", onClick = onDismiss)
                    CleanActionBtn("重新体检", primary = true, onClick = onRescan)
                }
            }
        }
    }
}

@Composable
private fun PermissionActionRow(
    icon: ImageVector,
    accent: Color,
    title: String,
    subtitle: String,
    actionLabel: String,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color.White.copy(alpha = 0.065f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(accent.copy(alpha = 0.20f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = Color.White.copy(alpha = 0.62f), fontSize = 12.sp)
        }
        CleanActionBtn(actionLabel, onClick = onClick)
    }
}

private fun resolveStepVisual(label: String): Pair<ImageVector, Color> = when {
    label.contains("文件") || label.contains("清理") -> Icons.Rounded.CleaningServices to OrganicMeshPalettes.Cleaner.keyLight
    label.contains("自启") -> Icons.Rounded.PowerSettingsNew to OrganicMeshPalettes.Startup.keyLight
    label.contains("纳管") || label.contains("后台") -> Icons.Rounded.Shield to OrganicMeshPalettes.BackgroundGuard.keyLight
    label.contains("缓存") -> Icons.Rounded.Apps to OrganicMeshPalettes.Startup.keyLight
    label.contains("调校") || label.contains("配置") || label.contains("游戏") -> Icons.Rounded.SportsEsports to OrganicMeshPalettes.GameTuning.keyLight
    else -> Icons.Rounded.AutoAwesome to CareAccentCyan
}
