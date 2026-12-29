package com.omniquest.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.omniquest.app.R
import com.omniquest.app.nav.QuestNavState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

val LocalScanMotion = compositionLocalOf<Modifier> { Modifier }

enum class SpatialScanPhase { IDLE, SCANNING, RESULTS }

enum class EmblemStyle { PRISM_ORBIT, HEX_CLEANER, LENS_RADAR, APP_GRID, GUARD_SHIELD, STARTUP_POWER, GAME_TUNING }

data class ScanFeatureHighlight(
    val icon: ImageVector,
    val title: String,
    val detail: String,
    val onClick: (() -> Unit)? = null
)

/**
 * 进程级扫描完成记忆：
 * - 冷启动默认停留在初始引导页；
 * - 扫描完成后切页回来直接展示结果页，点击「重新开始」可随时回到初始引导页。
 */
object SpatialScanSession {
    private val _completed = MutableStateFlow<Set<String>>(emptySet())
    val completed: StateFlow<Set<String>> = _completed.asStateFlow()

    fun markCompleted(moduleId: String) {
        _completed.update { it + moduleId }
    }

    fun reset(moduleId: String) {
        _completed.update { it - moduleId }
    }

    fun isCompleted(moduleId: String): Boolean = moduleId in _completed.value
}

@Composable
fun rememberModuleScanCompleted(moduleId: String): Boolean {
    val set by SpatialScanSession.completed.collectAsState()
    return moduleId in set
}

/**
 * 统一三段式空间体验容器：
 * - 当提供 `introRightPanel`（智能总览主页）：采用左主控 + 右功能卡群双栏排版（图 2）
 * - 当未提供 `introRightPanel`（空间清理 / 空间透镜 / 应用管理）：采用极简居中单列排版（图 1）
 * - SCANNING：宽屏细流光扫描态
 * - RESULTS：扫描后的高密度 Bento 结果页
 */
@Composable
fun SpatialScanStageContainer(
    phase: SpatialScanPhase,
    title: String,
    subtitle: String,
    accentPrimary: Color,
    accentSecondary: Color,
    emblemStyle: EmblemStyle,
    features: List<ScanFeatureHighlight>,
    scanButtonLabel: String = "开始扫描",
    statusHint: String = "未进行扫描",
    scanningTitle: String,
    scanningDetail: String,
    onStartScan: () -> Unit,
    onCancelScan: () -> Unit = {},
    onSkipToResults: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    scanningContent: (@Composable () -> Unit)? = null,
    introRightPanel: (@Composable () -> Unit)? = null,
    resultsContent: @Composable () -> Unit
) {
    val scanMotion = LocalScanMotion.current
    AnimatedContent(
        targetState = phase,
        modifier = Modifier.fillMaxSize().then(scanMotion),
        transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(160)) },
        label = "spatial_scan_stage"
    ) { state ->
        when (state) {
            SpatialScanPhase.IDLE -> {
                if (introRightPanel != null) {
                    SplitDashboardIntroView(
                        title = title,
                        subtitle = subtitle,
                        emblemStyle = emblemStyle,
                        statusHint = statusHint,
                        features = features,
                        scanButtonLabel = scanButtonLabel,
                        onStartScan = onStartScan,
                        onSkipToResults = onSkipToResults,
                        rightPanel = introRightPanel
                    )
                } else {
                    EditorialSplitIntroView(
                        title = title,
                        subtitle = subtitle,
                        emblemStyle = emblemStyle,
                        scanButtonLabel = scanButtonLabel,
                        onStartScan = onStartScan,
                        secondaryActionLabel = secondaryActionLabel ?: if (onSkipToResults != null) "直接查看" else null,
                        onSecondaryAction = onSecondaryAction ?: onSkipToResults
                    )
                }
            }
            SpatialScanPhase.SCANNING -> {
                if (scanningContent != null) {
                    scanningContent()
                } else {
                    WidescreenScanningView(
                        title = scanningTitle,
                        detail = scanningDetail,
                        accentPrimary = accentPrimary,
                        accentSecondary = accentSecondary,
                        emblemStyle = emblemStyle,
                        features = features,
                        onCancel = onCancelScan
                    )
                }
            }
            SpatialScanPhase.RESULTS -> {
                resultsContent()
            }
        }
    }
}

@Composable
fun RestartScanPill(
    label: String = "重新开始",
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.11f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Refresh,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.84f),
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.88f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

/** 图 2 排版（智能主页专属）：左侧主控区 + 右侧实时功能卡片群。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SplitDashboardIntroView(
    title: String,
    subtitle: String,
    emblemStyle: EmblemStyle,
    statusHint: String,
    features: List<ScanFeatureHighlight>,
    scanButtonLabel: String,
    onStartScan: () -> Unit,
    onSkipToResults: (() -> Unit)?,
    rightPanel: @Composable () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 12.dp, bottom = 26.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(32.dp)
    ) {
        // 左侧主控区
        Column(
            modifier = Modifier
                .weight(0.43f)
                .padding(start = 6.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            ScanGlassIcon(emblemStyle, 164.dp)

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 27.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 36.sp
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        color = Color.White.copy(alpha = 0.68f),
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }
            }

            // 轻量状态小胶囊
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.11f))
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            ) {
                Text(
                    text = statusHint,
                    color = Color(0xFFFDE68A),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            // 克制无图标主按钮 + 直接查看
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.22f))
                        .clickable(onClick = onStartScan)
                        .padding(horizontal = 36.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = scanButtonLabel,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                if (onSkipToResults != null) {
                    Text(
                        text = "直接查看",
                        color = Color.White.copy(alpha = 0.58f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onSkipToResults)
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }

            // 底部横向功能小胶囊
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                features.forEach { f ->
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.10f))
                            .then(if (f.onClick != null) Modifier.clickable(onClick = f.onClick) else Modifier)
                            .padding(horizontal = 13.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = f.title,
                            color = Color.White.copy(alpha = 0.84f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        // 右侧实时功能卡片群
        Box(
            modifier = Modifier
                .weight(0.57f)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center
        ) {
            rightPanel()
        }
    }
}

/** 极简去胶囊化左右平衡入口页（大标题 + 1 行副标题 + 唯一白色主按钮 + 无底色次级文字链 | 右侧悬浮 3D 玻璃图标）。 */
@Composable
private fun EditorialSplitIntroView(
    title: String,
    subtitle: String,
    emblemStyle: EmblemStyle,
    scanButtonLabel: String,
    onStartScan: () -> Unit,
    secondaryActionLabel: String?,
    onSecondaryAction: (() -> Unit)?
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(28.dp)
    ) {
        Column(
            modifier = Modifier.weight(0.56f),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 36.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 46.sp,
                    letterSpacing = (-0.5).sp
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        color = Color.White.copy(alpha = 0.68f),
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.94f))
                        .clickable(onClick = onStartScan)
                        .padding(horizontal = 34.dp, vertical = 13.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = scanButtonLabel,
                        color = Color(0xFF10131C),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (!secondaryActionLabel.isNullOrBlank() && onSecondaryAction != null) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onSecondaryAction)
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = secondaryActionLabel,
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Normal
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.64f),
                            modifier = Modifier.size(16.dp)
                        )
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
            ScanGlassIcon(emblemStyle, 268.dp)
        }
    }
}

@Composable
internal fun ScanGlassIcon(style: EmblemStyle, size: androidx.compose.ui.unit.Dp) {
    when (style) {
        EmblemStyle.PRISM_ORBIT -> PageGlassIcon(R.id.ic_glass_smart_overview, OrganicMeshPalettes.SmartOverview, size)
        EmblemStyle.HEX_CLEANER -> PageGlassIcon(R.id.ic_glass_cleaner, OrganicMeshPalettes.Cleaner, size)
        EmblemStyle.LENS_RADAR -> PageGlassIcon(R.id.ic_glass_space_lens, OrganicMeshPalettes.SpaceLens, size)
        EmblemStyle.APP_GRID -> PageGlassIcon(R.id.ic_glass_app_manager, OrganicMeshPalettes.Startup, size)
        EmblemStyle.GUARD_SHIELD -> PageGlassIcon(R.id.ic_glass_background_guard, OrganicMeshPalettes.BackgroundGuard, size)
        EmblemStyle.STARTUP_POWER -> PageGlassIcon(R.id.ic_glass_startup, OrganicMeshPalettes.Startup, size)
        EmblemStyle.GAME_TUNING -> PageGlassIcon(R.id.ic_glass_game_tuning, OrganicMeshPalettes.GameTuning, size)
    }
}

@Composable
private fun WidescreenScanningView(
    title: String,
    detail: String,
    accentPrimary: Color,
    accentSecondary: Color,
    emblemStyle: EmblemStyle,
    features: List<ScanFeatureHighlight>,
    onCancel: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(28.dp)
    ) {
        Column(
            modifier = Modifier.weight(0.56f),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 30.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.4).sp
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                WidescreenSpinningRing(accentPrimary = accentPrimary, accentSecondary = accentSecondary)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("扫描进行中", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = detail,
                        color = Color.White.copy(alpha = 0.68f),
                        fontSize = 13.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (features.isNotEmpty()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    features.take(4).forEachIndexed { idx, f ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = f.icon,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.72f),
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = f.title,
                                color = Color.White.copy(alpha = 0.88f),
                                fontSize = 13.5.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = f.detail,
                                color = Color.White.copy(alpha = 0.50f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (idx < features.take(4).lastIndex) {
                            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.12f))
                    .clickable(onClick = onCancel)
                    .padding(horizontal = 24.dp, vertical = 10.dp)
            ) {
                Text("停止扫描", color = Color.White.copy(alpha = 0.88f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }

        Box(
            modifier = Modifier
                .weight(0.44f)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center
        ) {
            WidescreenPulseAura(accentPrimary = accentPrimary)
            ScanOrbit(emblemStyle, 256.dp)
        }
    }
}

@Composable
private fun WidescreenSpinningRing(
    accentPrimary: Color,
    accentSecondary: Color
) {
    val animated = QuestNavState.animationsEnabled && !QuestNavState.lowOverheadMode
    val infinite = if (animated) rememberInfiniteTransition(label = "scan_stage_ring") else null
    val spinState = infinite?.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1150, easing = LinearEasing), RepeatMode.Restart),
        label = "ring_spin"
    )
    val sweepState = infinite?.animateFloat(
        initialValue = 80f,
        targetValue = 210f,
        animationSpec = infiniteRepeatable(tween(950, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "ring_sweep"
    )
    val brush = remember(accentPrimary, accentSecondary) {
        Brush.sweepGradient(
            0.0f to accentPrimary.copy(alpha = 0.18f),
            0.45f to accentPrimary,
            0.80f to Color.White.copy(alpha = 0.94f),
            1.0f to accentSecondary
        )
    }
    Box(modifier = Modifier.size(64.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = androidx.compose.ui.graphics.drawscope.Stroke(
                width = 6.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
            drawArc(Color.White.copy(alpha = 0.14f), 0f, 360f, false, style = stroke)
            rotate(degrees = (spinState?.value ?: 0f) - 90f) {
                drawArc(
                    brush = brush,
                    startAngle = 0f,
                    sweepAngle = sweepState?.value ?: 180f,
                    useCenter = false,
                    style = stroke
                )
            }
        }
    }
}

@Composable
private fun WidescreenPulseAura(accentPrimary: Color) {
    val animated = QuestNavState.animationsEnabled && !QuestNavState.lowOverheadMode
    val pulseState = if (animated) {
        rememberInfiniteTransition(label = "scan_stage_aura").animateFloat(
            initialValue = 0.88f,
            targetValue = 1.08f,
            animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "aura_pulse"
        )
    } else null
    Canvas(modifier = Modifier.size(290.dp)) {
        val pulse = pulseState?.value ?: 1f
        val r1 = size.minDimension * 0.42f * pulse
        val r2 = size.minDimension * 0.31f * pulse
        drawCircle(
            color = accentPrimary.copy(alpha = 0.08f),
            radius = r1
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.10f),
            radius = r2,
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx())
        )
    }
}

@Composable
internal fun ScanCapsuleButton(
    label: String,
    accentPrimary: Color,
    accentSecondary: Color,
    primary: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(
                if (primary) Color.White.copy(alpha = 0.22f)
                else Color.White.copy(alpha = 0.10f)
            )
            .clickable(enabled = primary, onClick = onClick)
            .padding(horizontal = 32.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (primary) Color.White else Color.White.copy(alpha = 0.45f),
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
    }
}
