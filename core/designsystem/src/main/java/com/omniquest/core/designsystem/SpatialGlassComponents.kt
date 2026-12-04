package com.omniquest.core.designsystem

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import dev.questui.QuestProgressBar
import dev.questui.QuestSegmentedControl
import dev.questui.QuestSlider
import dev.questui.QuestSliderSize
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape
import dev.questui.QuestToggle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Apple visionOS-inspired specular rim border brush: brighter at top-left, subtle at bottom-right.
 */
@Composable
fun spatialRimBrush(alphaScale: Float = 1f): Brush {
    val tokens = LocalSpatialTokens.current
    return Brush.linearGradient(
        colors = listOf(
            tokens.rimTopLight.copy(alpha = tokens.rimTopLight.alpha * alphaScale),
            tokens.rimBottomLight.copy(alpha = tokens.rimBottomLight.alpha * alphaScale),
            tokens.rimTopLight.copy(alpha = tokens.rimTopLight.alpha * 0.35f * alphaScale)
        )
    )
}

@Composable
fun SpatialGlassSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    elevated: Boolean = false,
    onClick: (() -> Unit)? = null,
    padding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val tokens = LocalSpatialTokens.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        targetValue = if (isHovered && onClick != null && tokens.animationsEnabled) 1.012f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "spatialHoverScale"
    )
    val shape = SmoothRoundedCornerShape(cornerRadius)
    val baseColor = when {
        isHovered && onClick != null -> tokens.hoverFill
        elevated -> tokens.cardElevated
        else -> tokens.cardSurface
    }

    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(baseColor)
            .then(
                // 规则 2/3：常规表面默认无高光描边；仅当用户在 VR 设置中开启
                // questGlassSpecularHighlight 时才绘制亮度描边，用于在亮背景上维持层级。
                if (tokens.glassSpecularHighlight) {
                    Modifier.border(
                        width = 1.dp,
                        brush = spatialRimBrush(if (isHovered) 1.25f else 0.9f),
                        shape = shape
                    )
                } else {
                    Modifier
                }
            )
            .then(
                if (onClick != null) {
                    Modifier
                        .hoverable(interactionSource)
                        .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(padding),
        content = content
    )
}

@Composable
fun SpatialOrnamentContainer(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 999.dp,
    frosted: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val tokens = LocalSpatialTokens.current
    // 规则 3：常规胶囊/导航项使用连续平滑圆角，而非几何 CircleShape。
    val shape = if (cornerRadius >= 999.dp) {
        SpatialPillShape
    } else {
        SmoothRoundedCornerShape(cornerRadius)
    }
    Box(
        modifier = modifier
            .clip(shape)
            // 规则 2：浮动条这类压在内容之上的面板用双层 Haze——底层是不透明环境玻璃底
            // （animatedPanelBaseColor）防止透出未模糊背景，上层模糊被 spatialGlassSource
            // 标记的下层实时画面。不压在内容上时退回纯底色即可。
            .spatialGlassEffect(
                panelBaseColor = tokens.panelBaseColor,
                enabled = frosted && tokens.blurStrength > 0f
            )
            .then(
                if (tokens.glassSpecularHighlight) {
                    Modifier.border(1.dp, spatialRimBrush(1.1f), shape)
                } else {
                    Modifier
                }
            ),
        content = content
    )
}

@Composable
fun SpatialActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accent: Color? = null,
    enabled: Boolean = true,
    compact: Boolean = false
) {
    val tokens = LocalSpatialTokens.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val bg by animateColorAsState(
        when {
            !enabled -> Color.White.copy(alpha = 0.08f)
            accent != null -> accent.copy(
                alpha = when {
                    isPressed -> 0.44f
                    isHovered || isFocused -> 0.34f
                    else -> 0.24f
                }
            )
            isPressed -> Color.White.copy(alpha = 0.28f)
            isHovered || isFocused -> Color.White.copy(alpha = 0.20f)
            else -> Color.White.copy(alpha = 0.13f)
        },
        label = "spatialActionBtnBg"
    )
    val fg = when {
        !enabled -> tokens.textTertiary
        accent != null -> accent
        else -> tokens.textPrimary
    }

    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.42f)
            .heightIn(min = if (compact) 38.dp else 44.dp)
            .clip(CircleShape)
            .background(bg)
            .hoverable(interactionSource, enabled)
            .clickable(enabled = enabled, interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(horizontal = if (compact) 14.dp else 18.dp, vertical = if (compact) 8.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, tint = fg, modifier = Modifier.size(if (compact) 15.dp else 17.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            fontSize = if (compact) 14.sp else 15.sp,
            fontWeight = FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun SpatialSegmentedPill(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    QuestSegmentedControl(
        labels = options,
        selected = selectedIndex,
        onSelect = onSelect,
        modifier = modifier,
        enabled = enabled
    )
}

@Composable
fun SpatialToggleRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSpatialTokens.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = SpatialDims.SettingRowMinHeight)
            .padding(
                start = SpatialDims.SettingRowPaddingStart,
                end = SpatialDims.SettingRowPaddingEnd,
                top = SpatialDims.SettingRowVerticalPadding,
                bottom = SpatialDims.SettingRowVerticalPadding
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = tokens.textPrimary)
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
            }
        }
        QuestToggle(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled
        )
    }
}

@Composable
fun SpatialSliderRow(
    title: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    steps: Int = 0,
    modifier: Modifier = Modifier,
    onValueChangeFinished: (() -> Unit)? = null
) {
    val tokens = LocalSpatialTokens.current
    val clamped = value.coerceIn(valueRange.start, valueRange.endInclusive)
    var dragging by remember { mutableStateOf(false) }
    var localValue by remember { mutableFloatStateOf(clamped) }
    LaunchedEffect(clamped, dragging) {
        if (!dragging) localValue = clamped
    }
    Column(
        modifier = modifier.fillMaxWidth().padding(
            start = SpatialDims.SettingRowPaddingStart,
            end = SpatialDims.SettingRowPaddingEnd,
            top = SpatialDims.SettingRowVerticalPadding,
            bottom = 12.dp
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = tokens.textPrimary)
            Text(
                valueLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        QuestSlider(
            value = localValue,
            onValueChange = { next ->
                dragging = true
                localValue = next
                onValueChange(next)
            },
            valueRange = valueRange,
            steps = steps,
            onValueChangeFinished = {
                dragging = false
                onValueChangeFinished?.invoke()
            },
            size = QuestSliderSize.Regular,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = title }
        )
    }
}

@Composable
fun SpatialTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    pill: Boolean = false,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    QuestTextField(
        value = value,
        onValueChange = onValueChange,
        label = placeholder,
        placeholder = placeholder,
        shape = if (pill) QuestTextFieldShape.Pill else QuestTextFieldShape.Rounded,
        enabled = enabled,
        leading = leading,
        trailing = trailing,
        modifier = modifier
    )
}

@Composable
fun SpatialProgressBar(
    progress: Float,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSpatialTokens.current
    QuestProgressBar(
        progress = progress,
        modifier = modifier.fillMaxWidth(),
        lightBackground = !tokens.isDark
    )
}

@Composable
fun SpatialMetricTile(
    title: String,
    value: String,
    subtitle: String = "",
    accent: Color? = null,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSpatialTokens.current
    SpatialGlassSurface(modifier = modifier, cornerRadius = 20.dp, padding = PaddingValues(14.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = tokens.textSecondary, maxLines = 1)
        Spacer(Modifier.height(6.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
            color = accent ?: tokens.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (subtitle.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = tokens.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun SpatialSparklineChart(
    values: List<Float>,
    lineColor: Color,
    modifier: Modifier = Modifier.fillMaxWidth().height(90.dp),
    minValue: Float? = null,
    maxValue: Float? = null
) {
    val tokens = LocalSpatialTokens.current
    Canvas(modifier = modifier) {
        if (values.size < 2) return@Canvas
        val min = minValue ?: values.minOrNull() ?: 0f
        val max = (maxValue ?: values.maxOrNull() ?: 100f).coerceAtLeast(min + 1f)
        val stepX = size.width / (values.size - 1).coerceAtLeast(1)
        val path = Path()
        values.forEachIndexed { idx, v ->
            val x = idx * stepX
            val normalized = ((v - min) / (max - min)).coerceIn(0f, 1f)
            val y = size.height - normalized * (size.height - 8f) - 4f
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        // Subtle horizontal guide lines
        drawLine(tokens.divider, Offset(0f, size.height * 0.5f), Offset(size.width, size.height * 0.5f), strokeWidth = 1f)
        drawPath(
            path = path,
            color = lineColor,
            style = Stroke(width = 3f, cap = StrokeCap.Round)
        )
    }
}

@Composable
fun SpatialSectionHeader(
    title: String,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSpatialTokens.current
    Row(
        modifier = modifier.fillMaxWidth().padding(bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = tokens.textPrimary)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
            }
        }
        if (trailing != null) {
            trailing()
        }
    }
}

@Composable
fun StatusChip(
    label: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(SpatialPillShape)
            .background(color.copy(alpha = 0.20f))
            .border(1.dp, color.copy(alpha = 0.45f), SpatialPillShape)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = color)
    }
}
