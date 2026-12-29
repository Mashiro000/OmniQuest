package com.omniquest.app.homescreen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 计算拖动图标靠近周围其他图标时的径向磁力避让偏移（visionOS 图标联动偏移）：
 * - 距离小于 [influenceRadiusPx] 时，周围图标沿背离指针的方向平滑外推，给拖动图标让出空间；
 * - 目标被锁定为「合并文件夹」对象时返回 [Offset.Zero]，不避让而是原地展开合并预览圈。
 */
internal fun computeNeighborRepulsion(
    tileCenter: Offset?,
    dragCenter: Offset?,
    influenceRadiusPx: Float,
    maxPushPx: Float,
): Offset {
    if (tileCenter == null || dragCenter == null || influenceRadiusPx <= 1f) return Offset.Zero
    val dx = tileCenter.x - dragCenter.x
    val dy = tileCenter.y - dragCenter.y
    val dist = kotlin.math.hypot(dx, dy)
    if (dist <= 1f || dist >= influenceRadiusPx) return Offset.Zero
    val norm = 1f - (dist / influenceRadiusPx)
    val strength = norm * norm * (3f - 2f * norm) // smoothstep
    val push = maxPushPx * strength
    return Offset(dx / dist * push, dy / dist * push)
}

/**
 * 编辑模式下的 visionOS 轻柔空间漂浮相位（替代 iOS 剧烈抖动，避免 VR 眩晕）。
 */
@Composable
internal fun rememberEditModeFloatPhase(enabled: Boolean): Float {
    if (!enabled) return 0f
    val transition = rememberInfiniteTransition(label = "HomeEditFloat")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "EditFloatPhase",
    )
    return phase
}

/**
 * 根据相位与槽位索引返回编辑模式下的轻微浮动位移与微倾角：
 * 保持各图标异步微动，自然且克制。
 */
internal fun editModeIdleTransform(phase: Float, slotIndex: Int): Triple<Float, Float, Float> {
    val offset = slotIndex * 0.85f
    // Use integer harmonics of phase (1x) so every 2π cycle wraps seamlessly with zero snap/reset.
    val tx = sin(phase + offset) * 1.6f
    val ty = cos(phase + offset * 1.15f) * 2.1f
    val rot = sin(phase + offset * 0.9f) * 1.15f
    return Triple(tx, ty, rot)
}

/**
 * visionOS 圆形磨砂玻璃文件夹图标：
 * - 无硬描边，使用柔和径向玻璃底色 + 顶部微弱高光；
 * - 1~2 个应用时横向居中并排两个微缩圆形图标（与参考视频 `参考` / `文件夹` 一致）；
 * - 3~4 个应用时 2x2 排布；5~9 个应用时 3x3 排布。
 */
@Composable
internal fun HomeFolderIcon(
    apps: List<LaunchableApp>,
    size: Dp,
    iconShape: Shape,
    useInitialFallback: Boolean,
    modifier: Modifier = Modifier,
) {
    val miniApps = remember(apps) { apps.take(9) }
    Box(
        modifier = modifier
            .size(size)
            .clip(iconShape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF9EA2AA).copy(alpha = 0.44f),
                        Color(0xFF72767E).copy(alpha = 0.48f),
                    )
                )
            )
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.16f),
                            Color.Transparent,
                        ),
                        center = Offset(this.size.width * 0.30f, this.size.height * 0.22f),
                        radius = this.size.minDimension * 0.72f,
                    )
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        when {
            miniApps.size <= 2 -> {
                val miniSize = size * 0.30f
                val gap = size * 0.08f
                Row(
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    miniApps.forEach { app ->
                        MiniAppCircleIcon(app, miniSize, useInitialFallback)
                    }
                }
            }
            miniApps.size <= 4 -> {
                val miniSize = size * 0.27f
                val gap = size * 0.07f
                Column(
                    verticalArrangement = Arrangement.spacedBy(gap),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    miniApps.chunked(2).forEach { row ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(gap),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            row.forEach { app ->
                                MiniAppCircleIcon(app, miniSize, useInitialFallback)
                            }
                        }
                    }
                }
            }
            else -> {
                val miniSize = size * 0.20f
                val gap = size * 0.055f
                Column(
                    verticalArrangement = Arrangement.spacedBy(gap),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    miniApps.chunked(3).forEach { row ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(gap),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            row.forEach { app ->
                                MiniAppCircleIcon(app, miniSize, useInitialFallback)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniAppCircleIcon(
    app: LaunchableApp,
    size: Dp,
    useInitialFallback: Boolean,
) {
    val showInitial = useInitialFallback && app.fallbackInitialIcon != null
    val base = if (showInitial) app.fallbackInitialIcon!! else (app.iconLayers?.background ?: app.icon)
    val fg = if (showInitial) null else app.iconLayers?.foreground
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = base,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            filterQuality = FilterQuality.High,
        )
        if (fg != null) {
            Image(
                bitmap = fg,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                filterQuality = FilterQuality.High,
            )
        }
    }
}

/**
 * 编辑模式顶部居中「完成」磨砂玻璃胶囊按钮（完全对应参考视频顶部居中按钮）。
 */
@Composable
internal fun HomeEditModeTopBar(
    visible: Boolean,
    doneLabel: String,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(200)) + scaleIn(tween(220, easing = FastOutSlowInEasing), initialScale = 0.88f),
        exit = fadeOut(tween(160)) + scaleOut(tween(160), targetScale = 0.90f),
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .shadow(10.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.28f), spotColor = Color.Black.copy(alpha = 0.28f))
                .clip(CircleShape)
                .background(Color(0xFF7B7F88).copy(alpha = 0.54f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = onDone,
                )
                .padding(horizontal = 24.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = doneLabel,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

/**
 * 编辑模式下第三方可卸载应用左上角的半透明「−」圆形徽章。
 */
@Composable
internal fun HomeEditRemoveBadge(
    visible: Boolean,
    contentDesc: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(160)) + scaleIn(spring(dampingRatio = 0.72f, stiffness = 420f), initialScale = 0.5f),
        exit = fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.5f),
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .shadow(4.dp, CircleShape)
                .clip(CircleShape)
                .background(Color(0xFFB5B9C2).copy(alpha = 0.82f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics { contentDescription = contentDesc },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Remove,
                contentDescription = null,
                tint = Color(0xFF2B2E35),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * visionOS 风格无框空间文件夹展开层：
 * - 无弹窗外框，直接悬浮于虚化退场的主屏幕上方；
 * - 顶部居中显示纯白文件夹标题（点击可原地重命名）；
 * - 中央直接平铺标准尺寸圆形应用图标，并从原文件夹圆圈位置飞出放大（Shared-Element 过渡）；
 * - 点击外部空白处反向飞回并关闭；长按内部应用可将其移出文件夹回主屏。
 */
@Composable
internal fun HomeFolderOpenOverlay(
    folder: HomeGridItem.Folder?,
    sourceBounds: ComposeRect?,
    iconSize: Dp,
    cornerPercent: Int,
    labelGap: Dp,
    labelWidth: Dp,
    labelFontSize: TextUnit,
    labelLineHeight: TextUnit,
    useInitialFallback: Boolean,
    l: HomeLanguage,
    onProgressChanged: (Float) -> Unit,
    onLaunchApp: (LaunchableApp) -> Unit,
    onRemoveAppFromFolder: (folderId: String, app: LaunchableApp) -> Unit,
    onRenameFolder: (folderId: String, newName: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var activeFolder by remember { mutableStateOf(folder) }
    var activeBounds by remember { mutableStateOf(sourceBounds) }
    if (folder != null) {
        activeFolder = folder
        if (sourceBounds != null) activeBounds = sourceBounds
    }

    var mounted by remember { mutableStateOf(folder != null) }
    val openProgress = remember { Animatable(0f) }

    LaunchedEffect(folder?.id) {
        if (folder != null) {
            mounted = true
            openProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.84f, stiffness = 320f),
            )
        } else if (mounted) {
            openProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(250, easing = FastOutSlowInEasing),
            )
            mounted = false
            activeFolder = null
        }
    }

    val p = openProgress.value.coerceIn(0f, 1f)
    LaunchedEffect(p, mounted) {
        onProgressChanged(if (mounted) p else 0f)
    }

    val current = activeFolder
    if (!mounted || current == null) return

    var editingName by remember(current.id) { mutableStateOf(false) }
    var draftName by remember(current.id, current.name) { mutableStateOf(current.name) }
    val iconShape = remember(cornerPercent) { RoundedCornerShape(percent = cornerPercent) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    if (editingName) {
                        editingName = false
                        onRenameFolder(current.id, draftName)
                    } else {
                        onDismiss()
                    }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        val rootCenterX = constraints.maxWidth / 2f
        val rootCenterY = constraints.maxHeight / 2f
        val srcCenter = activeBounds?.center ?: Offset(rootCenterX, rootCenterY)
        val deltaX = (srcCenter.x - rootCenterX) * (1f - p)
        val deltaY = (srcCenter.y - rootCenterY) * (1f - p)
        val folderScale = 0.36f + 0.64f * p

        val columns = when {
            current.apps.size <= 3 -> current.apps.size.coerceAtLeast(1)
            current.apps.size <= 8 -> 4
            else -> 4
        }
        val rows = current.apps.chunked(columns)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            // 顶部无框纯白文件夹标题（点击可重命名）
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        alpha = ((p - 0.25f) / 0.75f).coerceIn(0f, 1f)
                        translationY = (1f - p) * 18f
                    }
                    .clip(CircleShape)
                    .background(if (editingName) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { editingName = true },
                    )
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (editingName) {
                    BasicTextField(
                        value = draftName,
                        onValueChange = { draftName = it.take(20) },
                        singleLine = true,
                        cursorBrush = SolidColor(Color.White),
                        textStyle = TextStyle(
                            color = Color.White,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                editingName = false
                                onRenameFolder(current.id, draftName)
                            }
                        ),
                        modifier = Modifier.widthIn(min = 100.dp, max = 280.dp),
                    )
                } else {
                    Text(
                        text = current.name,
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.height(28.dp))

            // 无框平铺应用图标网格（共享元素飞出放大 / 飞回收拢）
            Column(
                modifier = Modifier.graphicsLayer {
                    translationX = deltaX
                    translationY = deltaY
                    scaleX = folderScale
                    scaleY = folderScale
                    alpha = (p * 1.35f).coerceIn(0f, 1f)
                },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(26.dp),
            ) {
                rows.forEach { rowApps ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(32.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        rowApps.forEach { app ->
                            val showInitial = useInitialFallback && app.fallbackInitialIcon != null
                            val base = if (showInitial) app.fallbackInitialIcon!! else (app.iconLayers?.background ?: app.icon)
                            val fg = if (showInitial) null else app.iconLayers?.foreground
                            Column(
                                modifier = Modifier
                                    .width(labelWidth.coerceAtLeast(iconSize + 16.dp))
                                    .combinedClickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        role = Role.Button,
                                        onClick = { onLaunchApp(app) },
                                        onLongClickLabel = l("Remove from folder", "移出文件夹"),
                                        onLongClick = { onRemoveAppFromFolder(current.id, app) },
                                    ),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                LayeredIcon(
                                    background = base,
                                    foreground = fg,
                                    shape = iconShape,
                                    modifier = Modifier.size(iconSize),
                                )
                                Spacer(Modifier.height(labelGap))
                                Text(
                                    text = app.shortLabel,
                                    color = Color.White,
                                    fontSize = labelFontSize,
                                    lineHeight = labelLineHeight,
                                    fontWeight = FontWeight.Medium,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.graphicsLayer {
                                        alpha = ((p - 0.35f) / 0.65f).coerceIn(0f, 1f)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
