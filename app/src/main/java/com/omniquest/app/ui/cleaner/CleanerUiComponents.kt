package com.omniquest.app.ui.cleaner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.IndeterminateCheckBox
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val CleanerVelvetBrush = Brush.verticalGradient(
    listOf(Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0.06f))
)

internal val CleanerVelvetStrongBrush = Brush.verticalGradient(
    listOf(Color.White.copy(alpha = 0.19f), Color.White.copy(alpha = 0.09f))
)

internal val CleanerAccentGreen = Color(0xFF4ADE80)
internal val CleanerAccentCyan = Color(0xFF38BDF8)
internal val CleanerAccentAmber = Color(0xFFFBBF24)
internal val CleanerAccentOrange = Color(0xFFFB923C)
internal val CleanerAccentRed = Color(0xFFF87171)
internal val CleanerAccentPurple = Color(0xFFA78BFA)

/** 丝绒玻璃卡片（与 OmniQuest 主体无硬边框设计一致）。 */
@Composable
internal fun CleanerGlassCard(
    modifier: Modifier = Modifier,
    strong: Boolean = false,
    cornerRadius: Dp = 16.dp,
    padding: Dp = 16.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(if (strong) CleanerVelvetStrongBrush else CleanerVelvetBrush)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(padding),
        content = content
    )
}

/** 语义状态徽章（四级安全色、AI 判断色、只读保护色等）。 */
@Composable
internal fun CleanerBadge(
    text: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(7.dp))
            .background(color.copy(alpha = 0.18f))
            .border(1.dp, color.copy(alpha = 0.36f), RoundedCornerShape(7.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

/** 轻量筛选胶囊按钮（适配 Quest 头显远距阅读与射线点击）。 */
@Composable
internal fun CleanerFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .background(
                if (selected) Color.White.copy(alpha = 0.92f)
                else Color.White.copy(alpha = 0.13f)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp)
    ) {
        Text(
            text = label,
            color = if (selected) Color(0xFF0E1B33) else Color.White.copy(alpha = 0.90f),
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

/** 三态复选框（全选 / 部分选择 / 未选）。 */
enum class TriCheckState { UNCHECKED, PARTIAL, CHECKED }

@Composable
internal fun CleanerTriCheckbox(
    state: TriCheckState,
    enabled: Boolean = true,
    tintChecked: Color = CleanerAccentGreen,
    onClick: () -> Unit
) {
    val icon = when (state) {
        TriCheckState.CHECKED -> Icons.Rounded.CheckBox
        TriCheckState.PARTIAL -> Icons.Rounded.IndeterminateCheckBox
        TriCheckState.UNCHECKED -> Icons.Rounded.CheckBoxOutlineBlank
    }
    val tint = when {
        !enabled -> Color.White.copy(alpha = 0.25f)
        state != TriCheckState.UNCHECKED -> tintChecked
        else -> Color.White.copy(alpha = 0.48f)
    }
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = tint,
        modifier = Modifier
            .size(21.dp)
            .clip(RoundedCornerShape(5.dp))
            .clickable(enabled = enabled, onClick = onClick)
    )
}

/** 分段存储容量条（与智能总览光轨风格统一）。 */
@Composable
internal fun CleanerSegmentedStorageBar(
    slices: List<StorageSliceUi>,
    totalBytes: Long,
    height: Dp = 10.dp,
    modifier: Modifier = Modifier
) {
    val safeTotal = totalBytes.coerceAtLeast(1L).toFloat()
    val usedBytes = slices.sumOf { it.bytes }
    val freeBytes = (totalBytes - usedBytes).coerceAtLeast(0L)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.12f))
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        slices.forEach { s ->
            val w = (s.bytes / safeTotal).coerceAtLeast(0.015f)
            Box(
                modifier = Modifier
                    .weight(w)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(s.color)
            )
        }
        if (freeBytes > 0L) {
            Box(
                modifier = Modifier
                    .weight((freeBytes / safeTotal).coerceAtLeast(0.04f))
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
            )
        }
    }
}

/** 保护/提示横幅（用于橙灯仅分析、红灯存档保护、无法访问区域提示等）。 */
@Composable
internal fun CleanerNoticeBanner(
    icon: ImageVector,
    text: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.30f), RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.90f),
            fontSize = 12.sp,
            lineHeight = 17.sp
        )
    }
}

/** 轻量空间弹窗容器（覆盖在当前页面上，适配 Quest 宽屏）。 */
@Composable
internal fun CleanerModalOverlay(
    title: String,
    subtitle: String? = null,
    onDismiss: () -> Unit,
    footer: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF060B14).copy(alpha = 0.72f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.76f)
                .heightIn(max = (maxHeight - 32.dp).coerceAtLeast(160.dp))
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF151F2E).copy(alpha = 0.96f))
                .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(20.dp))
                .clickable(enabled = false) {}
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    if (!subtitle.isNullOrBlank()) {
                        Text(subtitle, color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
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

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color.White.copy(alpha = 0.10f))
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                footer()
            }
        }
    }
}

/** 键值信息行（用于详情弹窗与报告）。 */
@Composable
internal fun CleanerKeyValueRow(
    label: String,
    value: String,
    valueColor: Color = Color.White.copy(alpha = 0.92f)
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(label, color = Color.White.copy(alpha = 0.58f), fontSize = 12.sp, modifier = Modifier.width(104.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            color = valueColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
    }
}
