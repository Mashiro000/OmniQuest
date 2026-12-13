package com.omniquest.app.homescreen

import android.content.ComponentName
import android.graphics.BlendMode as AndroidBlendMode
import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient as AndroidLinearGradient
import android.graphics.Paint as AndroidPaint
import android.graphics.RectF
import android.graphics.Shader as AndroidShader
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 物理混合模式圆形玻璃球壳修饰（无硬描边线）：
 * - 半透明中性磨砂玻璃径向基底
 * - BlendMode.COLOR_DODGE + OVERLAY 羽化边缘折光
 */
internal fun Modifier.visionCircularGlassShell(
    alpha: Float = 1f,
    elevatedShadow: Boolean = false,
): Modifier = this
    .drawBehind {
        val a = alpha.coerceIn(0f, 1f)
        if (a <= 0.01f || size.minDimension <= 2f) return@drawBehind
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.minDimension / 2f

        if (elevatedShadow) {
            val outline = Path().apply {
                addOval(Rect(cx - r, cy - r, cx + r, cy + r))
            }
            val shadowPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                color = Color.Black.copy(alpha = 0.28f * a).toArgb()
                maskFilter = BlurMaskFilter(16.dp.toPx().coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
            clipPath(outline, ClipOp.Difference) {
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.drawCircle(cx, cy + 5.dp.toPx(), r, shadowPaint)
                }
            }
        }
    }
    .background(
        Brush.radialGradient(
            colors = listOf(
                Color(0xFFE6EBF5).copy(alpha = 0.44f * alpha),
                Color(0xFFA7AFBF).copy(alpha = 0.38f * alpha),
                Color(0xFF7B8392).copy(alpha = 0.44f * alpha),
            ),
            center = Offset.Unspecified,
        ),
        shape = CircleShape,
    )
    .drawWithContent {
        drawContent()
        val a = alpha.coerceIn(0f, 1f)
        if (a <= 0.01f || size.minDimension <= 2f) return@drawWithContent
        val w = size.width
        val h = size.height
        val r = minOf(w, h) / 2f
        val outline = Path().apply {
            addRoundRect(RoundRect(0f, 0f, w, h, r, r))
        }
        clipPath(outline, ClipOp.Intersect) {
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                val dodgePaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    style = AndroidPaint.Style.STROKE
                    strokeWidth = 2.2.dp.toPx()
                    maskFilter = BlurMaskFilter(1.5.dp.toPx().coerceAtLeast(0.8f), BlurMaskFilter.Blur.NORMAL)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        blendMode = AndroidBlendMode.COLOR_DODGE
                    }
                    shader = AndroidLinearGradient(
                        0f, 0f, w, h,
                        intArrayOf(
                            Color.White.copy(alpha = 0.42f * a).toArgb(),
                            Color.White.copy(alpha = 0.05f * a).toArgb(),
                            Color.White.copy(alpha = 0.04f * a).toArgb(),
                            Color.White.copy(alpha = 0.24f * a).toArgb(),
                        ),
                        floatArrayOf(0f, 0.34f, 0.70f, 1f),
                        AndroidShader.TileMode.CLAMP,
                    )
                }
                nc.drawRoundRect(RectF(0f, 0f, w, h), r, r, dodgePaint)

                val overlayPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    style = AndroidPaint.Style.STROKE
                    strokeWidth = 1.2.dp.toPx()
                    maskFilter = BlurMaskFilter(0.6.dp.toPx().coerceAtLeast(0.5f), BlurMaskFilter.Blur.NORMAL)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        blendMode = AndroidBlendMode.OVERLAY
                    }
                    shader = AndroidLinearGradient(
                        0f, 0f, w, h,
                        intArrayOf(
                            Color.White.copy(alpha = 0.36f * a).toArgb(),
                            Color.White.copy(alpha = 0.04f * a).toArgb(),
                            Color.White.copy(alpha = 0.20f * a).toArgb(),
                        ),
                        floatArrayOf(0f, 0.48f, 1f),
                        AndroidShader.TileMode.CLAMP,
                    )
                }
                nc.drawRoundRect(RectF(0f, 0f, w, h), r, r, overlayPaint)
            }
        }
    }

/**
 * 顶部「完成」编辑模式玻璃胶囊按钮（中性磨砂玻璃 + 柔焦混合模式高光，无硬描边）。
 */
@Composable
internal fun HomeEditDonePill(
    label: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = CircleShape
    Box(
        modifier = modifier
            .height(44.dp)
            .widthIn(min = 96.dp)
            .drawBehind {
                val r = size.height / 2f
                val outline = Path().apply {
                    addRoundRect(RoundRect(0f, 0f, size.width, size.height, r, r))
                }
                val shadowPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    color = Color.Black.copy(alpha = 0.28f).toArgb()
                    maskFilter = BlurMaskFilter(18.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
                }
                clipPath(outline, ClipOp.Difference) {
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawRoundRect(
                            RectF(0f, 6.dp.toPx(), size.width, size.height + 6.dp.toPx()),
                            r, r, shadowPaint,
                        )
                    }
                }
            }
            .clip(shape)
            .background(tint.copy(alpha = 0.72f))
            .background(Color.White.copy(alpha = 0.14f))
            .drawWithContent {
                drawContent()
                val w = size.width
                val h = size.height
                val r = h / 2f
                val outline = Path().apply {
                    addRoundRect(RoundRect(0f, 0f, w, h, r, r))
                }
                clipPath(outline, ClipOp.Intersect) {
                    drawIntoCanvas { canvas ->
                        val nc = canvas.nativeCanvas
                        val dodgePaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                            style = AndroidPaint.Style.STROKE
                            strokeWidth = 2.dp.toPx()
                            maskFilter = BlurMaskFilter(1.2.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                blendMode = AndroidBlendMode.COLOR_DODGE
                            }
                            shader = AndroidLinearGradient(
                                0f, 0f, w, h,
                                intArrayOf(
                                    Color.White.copy(alpha = 0.38f).toArgb(),
                                    Color.White.copy(alpha = 0.05f).toArgb(),
                                    Color.White.copy(alpha = 0.22f).toArgb(),
                                ),
                                floatArrayOf(0f, 0.5f, 1f),
                                AndroidShader.TileMode.CLAMP,
                            )
                        }
                        nc.drawRoundRect(RectF(0f, 0f, w, h), r, r, dodgePaint)
                    }
                }
            }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/**
 * 编辑模式下第三方应用左上角半透明「−」卸载徽章。
 */
@Composable
internal fun HomeDeleteBadge(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(Color(0xFFC8CDD6).copy(alpha = 0.82f))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Remove,
            contentDescription = "卸载",
            tint = Color(0xFF1F232A),
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * 收起态文件夹图标（visionOS 磨砂玻璃圆球 + 内部迷你圆形 App 图标）。
 * - 2 个应用时水平居中并排；3~4 个应用时 2x2 居中排布。
 */
@Composable
internal fun HomeFolderIcon(
    folder: HomeGridItem.Folder,
    size: Dp,
    useInitialFallback: Boolean,
    mergeHoverScale: Float = 1f,
    modifier: Modifier = Modifier,
    incomingApp: LaunchableApp? = null,
    dropProgress: () -> Float = { 0f },
    forming: Boolean = false,
) {
    val previewApps = remember(folder.apps) { folder.apps.take(4) }
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = mergeHoverScale
                scaleY = mergeHoverScale
            },
    ) {
        Box(
            Modifier.matchParentSize()
                .graphicsLayer { alpha = if (forming) dropProgress() else 1f }
                .clip(CircleShape)
                .visionCircularGlassShell(alpha = 1f, elevatedShadow = mergeHoverScale > 1.02f),
        )
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val sidePx = with(density) { maxWidth.toPx() }
            val (centers, radiusPx) = remember(previewApps.size, sidePx) {
                HomeLayoutStore.miniIconLayout(previewApps.size, sidePx)
            }
            val finalCount = if (incomingApp == null) previewApps.size else minOf(4, previewApps.size + 1)
            val (finalCenters, finalRadius) = remember(finalCount, sidePx) {
                HomeLayoutStore.miniIconLayout(finalCount, sidePx)
            }
            val progress = if (incomingApp == null) 0f else dropProgress()
            val startRadius = if (forming) sidePx * 0.42f else radiusPx
            val radius = startRadius + (finalRadius - startRadius) * progress
            val miniDiameterDp = with(density) { (radius * 2f).toDp() }
            previewApps.forEachIndexed { idx, app ->
                val (startX, startY) = centers[idx]
                val (endX, endY) = finalCenters[idx]
                val mx = startX + (endX - startX) * progress
                val my = startY + (endY - startY) * progress
                val showInitial = useInitialFallback && app.fallbackInitialIcon != null
                val bg = if (showInitial) app.fallbackInitialIcon!! else (app.iconLayers?.background ?: app.icon)
                val fg = if (showInitial) null else app.iconLayers?.foreground
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                (mx - radius).roundToInt(),
                                (my - radius).roundToInt(),
                            )
                        }
                        .size(miniDiameterDp)
                        .clip(CircleShape),
                ) {
                    Image(
                        bitmap = bg,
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
        }
    }
}

/**
 * visionOS 风格空间悬浮文件夹展开浮层（无方框容器）：
 * - 背景主屏幕原地模糊退远（由外层控制），此处纯空间悬浮居中显示顶部标题 + 标准尺寸圆形 App 网格
 * - 打开时每个图标从原收起态文件夹坐标飞出并放大至 100%，关闭时对称飞回原文件夹圆球位置
 * - 支持点击顶部标题重命名、点击外部空白关闭、点击应用直接启动、长按拖出文件夹外自动移出（剩 1 个自动解包）
 */
internal fun DrawScope.drawHomeDropGuide(
    center: Offset,
    iconPx: Float,
    cellPx: Float,
    occupied: Boolean,
    alpha: Float = 1f,
) {
    val radius = minOf(iconPx / 2f + 5.dp.toPx(), cellPx / 2f - 2.dp.toPx()).coerceAtLeast(1f)
    drawCircle(
        color = Color.White.copy(alpha = alpha * if (occupied) 0.26f else 0.52f),
        radius = radius,
        center = center,
        style = Stroke(width = 1.5.dp.toPx()),
    )
}

@Composable
internal fun HomeFolderOverlay(
    folder: HomeGridItem.Folder?,
    anchorBounds: Rect?,
    rootOffset: Offset,
    mainGridTopPx: Float?,
    showDropGuides: Boolean,
    cell: Dp,
    rowHeight: Dp,
    iconSize: Dp,
    labelGap: Dp,
    labelFontSize: TextUnit,
    labelLineHeight: TextUnit,
    cornerPercent: Int,
    useInitialFallback: Boolean,
    editMode: Boolean,
    dragEnabled: Boolean,
    exitMargin: Dp,
    rebound: Float,
    isEmbedded: Boolean,
    hoveredIconState: State<ComponentName?>,
    onIconBoundsChanged: (ComponentName, Rect) -> Unit,
    onDisposeIcon: (ComponentName) -> Unit,
    onDismiss: () -> Unit,
    onLaunchApp: (LaunchableApp) -> Unit,
    onRenameFolder: (folderId: String, newName: String) -> Unit,
    onReorderInsideFolder: (folderId: String, from: ComponentName, to: ComponentName) -> Unit,
    onMoveToFolderPageEnd: (folderId: String, component: ComponentName, targetPage: Int, allowSamePage: Boolean) -> Unit,
    onDragOutOfFolder: (String, LaunchableApp, Offset, Offset) -> Unit,
    onUninstallApp: (LaunchableApp) -> Unit,
) {
    var lastFolder by remember { mutableStateOf(folder) }
    var lastAnchor by remember { mutableStateOf(anchorBounds) }
    if (folder != null) {
        lastFolder = folder
        if (anchorBounds != null) lastAnchor = anchorBounds
    }

    var mounted by remember { mutableStateOf(folder != null) }
    val progress = remember { Animatable(0f) }

    LaunchedEffect(folder != null) {
        if (folder != null) {
            if (!mounted) {
                progress.snapTo(0f)
                mounted = true
            }
            progress.animateTo(
                1f,
                animationSpec = spring(dampingRatio = 0.80f, stiffness = 360f),
            )
        } else if (mounted) {
            progress.animateTo(
                0f,
                animationSpec = tween(220, easing = FastOutSlowInEasing),
            )
            mounted = false
        }
    }

    val current = lastFolder
    if (!mounted || current == null) return

    val view = LocalView.current
    var editingTitle by remember(current.folderId) { mutableStateOf(false) }
    var titleDraft by remember(current.folderId, current.name) { mutableStateOf(current.name) }
    var draggedApp by remember(current.folderId) { mutableStateOf<LaunchableApp?>(null) }
    var dragPosInOverlay by remember(current.folderId) { mutableStateOf(Offset.Zero) }
    var grabOffset by remember(current.folderId) { mutableStateOf(Offset.Zero) }
    var returningApp by remember(current.folderId) { mutableStateOf<Pair<LaunchableApp, Offset>?>(null) }
    var exitComponent by remember(current.folderId) { mutableStateOf<ComponentName?>(null) }
    var reorderCandidate by remember(current.folderId) { mutableStateOf<ComponentName?>(null) }
    val onDragMoveRef = remember { mutableStateOf<(LaunchableApp, Offset) -> Unit>({ _, _ -> }) }
    val onDragEndRef = remember { mutableStateOf<() -> Unit>({}) }
    val folderPages = remember(current.apps) { current.apps.chunked(7).ifEmpty { listOf(emptyList()) } }
    val folderPager = rememberPagerState(pageCount = { folderPages.size })
    val folderScope = rememberCoroutineScope()
    LaunchedEffect(current.folderId) {
        if (folderPager.currentPage != 0) folderPager.scrollToPage(0)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(20f)
            .pointerInput(current.folderId) {
                // 根容器统一接管文件夹内拖动移动与松手，确保重排或跨页翻页时不会提前中断手势
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val dragging = draggedApp
                        if (dragging != null) {
                            val pressedChange = event.changes.firstOrNull { it.pressed }
                            if (pressedChange != null) {
                                onDragMoveRef.value(dragging, pressedChange.position)
                                event.changes.forEach { it.consume() }
                            } else if (
                                event.type == PointerEventType.Release ||
                                event.changes.any { it.changedToUpIgnoreConsumed() }
                            ) {
                                event.changes.forEach { it.consume() }
                                onDragEndRef.value()
                            }
                        }
                    }
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    if (editingTitle) {
                        editingTitle = false
                        onRenameFolder(current.folderId, titleDraft)
                    } else {
                        onDismiss()
                    }
                },
            ),
    ) {
        val density = LocalDensity.current
        val rootW = constraints.maxWidth.toFloat()
        val rootH = constraints.maxHeight.toFloat()
        val p = progress.value.coerceIn(0f, 1.08f)
        val clampedAlpha = progress.value.coerceIn(0f, 1f)
        val isExpanded = folder != null && progress.value >= 0.96f

        val anchorLocalCenter = lastAnchor?.let {
            Offset(it.center.x - rootOffset.x, it.center.y - rootOffset.y)
        } ?: Offset(rootW / 2f, rootH / 2f)

        // 2–3–2 槽位使用外层桌面的行高与列距，标题与页码独立摆放。
        val maxSlots = ((folderPages.maxOfOrNull { it.size } ?: 0) + 1).coerceAtMost(7)
        val visibleRows = when {
            maxSlots <= 2 -> 1
            maxSlots <= 5 -> 2
            else -> 3
        }
        val cellW = cell
        val cellH = rowHeight
        val cellWPx = with(density) { cellW.toPx() }
        val cellHPx = with(density) { cellH.toPx() }
        val iconPx = with(density) { iconSize.toPx() }
        val gridH = cellH * visibleRows
        val gridHPx = cellHPx * visibleRows
        val gridWPx = cellWPx * if (visibleRows == 1) 2 else 3
        val tileIconCenterShiftY = with(density) {
            (labelGap.toPx() + maxOf(labelLineHeight.toPx(), labelFontSize.toPx() * 1.25f)) / 2f
        }

        val gridTopPx = mainGridTopPx ?: (rootH - 3f * cellHPx) / 2f
        val firstIconTopPx = gridTopPx + (cellHPx - iconPx) / 2f - tileIconCenterShiftY
        val titleHeightPx = with(density) { (firstIconTopPx - 4.dp.toPx()).coerceIn(24.dp.toPx(), 52.dp.toPx()) }
        val blockTopPx = with(density) { (firstIconTopPx - titleHeightPx - 4.dp.toPx()).coerceAtLeast(0f) }
        val titleHeight = with(density) { titleHeightPx.toDp() }
        val titleFontSize = if (titleHeight < 38.dp) 18.sp else 26.sp
        val dotsHeightPx = with(density) { 32.dp.toPx() }
        val dotsTopPx = (gridTopPx + gridHPx).coerceAtMost(rootH - dotsHeightPx).coerceAtLeast(0f)
        val controlsBottomPx = if (folderPages.size > 1) dotsTopPx + dotsHeightPx else gridTopPx + gridHPx
        val gridLeftPx = (rootW - gridWPx) / 2f
        val marginPx = with(density) { exitMargin.toPx() }
        val dragBounds = Rect(
            left = (gridLeftPx - marginPx).coerceAtLeast(0f),
            top = (blockTopPx - marginPx).coerceAtLeast(0f),
            right = (gridLeftPx + gridWPx + marginPx).coerceAtMost(rootW),
            bottom = (controlsBottomPx + marginPx).coerceAtMost(rootH),
        )

        fun slotCenterInPage(index: Int): Offset {
            val row = when {
                index < 2 -> 0
                index < 5 -> 1
                else -> 2
            }
            val column = when (row) {
                0 -> index
                1 -> index - 2
                else -> index - 5
            }
            val columns = if (row == 1) 3 else 2
            return Offset(
                x = rootW / 2f + (column + 0.5f - columns / 2f) * cellWPx,
                y = (row + 0.5f) * cellHPx,
            )
        }

        fun iconCenterInOverlay(index: Int): Offset =
            slotCenterInPage(index) + Offset(0f, gridTopPx - tileIconCenterShiftY)

        fun reorderTarget(dragging: LaunchableApp, center: Offset): ComponentName? {
            if (folderPager.isScrollInProgress) return null
            val pageApps = folderPages.getOrNull(folderPager.currentPage).orEmpty()
            val threshold = minOf(cellWPx, cellHPx) * 0.46f
            val nearest = pageApps.indices.minByOrNull { index ->
                (center - iconCenterInOverlay(index)).getDistanceSquared()
            } ?: return null
            val target = pageApps[nearest]
            val distance = (center - iconCenterInOverlay(nearest)).getDistance()
            return target.component.takeIf { it != dragging.component && distance < threshold }
        }

        val handleFolderDragMove: (LaunchableApp, Offset) -> Unit = { dragging, pointer ->
            dragPosInOverlay = pointer
            if (!dragBounds.contains(pointer)) {
                exitComponent = dragging.component
                draggedApp = null
                reorderCandidate = null
                onDragOutOfFolder(current.folderId, dragging, pointer, grabOffset)
            } else {
                reorderCandidate = reorderTarget(dragging, pointer + grabOffset)
            }
        }

        LaunchedEffect(reorderCandidate, draggedApp?.component, folderPager.currentPage) {
            val target = reorderCandidate ?: return@LaunchedEffect
            val dragging = draggedApp ?: return@LaunchedEffect
            delay(160)
            if (reorderTarget(dragging, dragPosInOverlay + grabOffset) == target) {
                onReorderInsideFolder(current.folderId, dragging.component, target)
            }
            reorderCandidate = null
        }

        val handleFolderDragEnd: () -> Unit = {
            val dragging = draggedApp
            draggedApp = null
            reorderCandidate = null
            if (dragging != null) {
                val page = folderPager.currentPage
                val source = current.apps.indexOfFirst { it.component == dragging.component }
                val center = dragPosInOverlay + grabOffset
                val target = reorderTarget(dragging, center)
                val nextSlot = folderPages.getOrNull(page).orEmpty().size
                val nearVacancy = nextSlot < 7 &&
                    (center - iconCenterInOverlay(nextSlot)).getDistance() <= minOf(iconPx * 0.65f, cellWPx / 2f)
                val destination = when {
                    target != null -> {
                        onReorderInsideFolder(current.folderId, dragging.component, target)
                        current.apps.indexOfFirst { it.component == target }
                    }
                    source >= 0 && (source / 7 != page || nearVacancy) -> {
                        onMoveToFolderPageEnd(current.folderId, dragging.component, page, nearVacancy)
                        minOf((page + 1) * 7, current.apps.size) - 1
                    }
                    else -> source
                }
                if (destination >= 0) {
                    returningApp = dragging to iconCenterInOverlay(destination % 7)
                }
            }
        }

        SideEffect {
            onDragMoveRef.value = handleFolderDragMove
            onDragEndRef.value = handleFolderDragEnd
        }

        // 多页文件夹内拖动图标至左右边缘时自动翻页
        val edgeZonePx = with(density) { 28.dp.toPx() }.coerceAtMost(dragBounds.width / 5f)
        val folderEdgeTurnDir = when {
            draggedApp == null || folderPages.size <= 1 ||
                dragPosInOverlay.y !in gridTopPx..(gridTopPx + gridHPx) -> 0
            dragPosInOverlay.x <= dragBounds.left + edgeZonePx && folderPager.currentPage > 0 -> -1
            dragPosInOverlay.x >= dragBounds.right - edgeZonePx && folderPager.currentPage < folderPages.lastIndex -> 1
            else -> 0
        }
        LaunchedEffect(folderEdgeTurnDir, draggedApp?.component, folderPages.size) {
            if (folderEdgeTurnDir == 0 || draggedApp == null) return@LaunchedEffect
            delay(440L)
            while (draggedApp != null) {
                val targetPage = (folderPager.currentPage + folderEdgeTurnDir).coerceIn(0, folderPages.lastIndex)
                if (targetPage == folderPager.currentPage) break
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                folderPager.animateScrollToPage(targetPage)
                delay(620L)
            }
        }

        // 1) 顶部正中央白色文件夹标题（支持点击原地重命名）
        Box(
            modifier = Modifier
                .offset { IntOffset(0, blockTopPx.roundToInt()) }
                .fillMaxWidth()
                .height(titleHeight)
                .graphicsLayer {
                    alpha = ((clampedAlpha - 0.18f) / 0.82f).coerceIn(0f, 1f)
                    val s = 0.88f + 0.12f * p
                    scaleX = s
                    scaleY = s
                },
            contentAlignment = Alignment.Center,
        ) {
            if (editingTitle) {
                BasicTextField(
                    value = titleDraft,
                    onValueChange = { titleDraft = it.take(20) },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = Color.White,
                        fontSize = titleFontSize,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    ),
                    cursorBrush = SolidColor(Color.White),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            editingTitle = false
                            onRenameFolder(current.folderId, titleDraft)
                        },
                    ),
                    modifier = Modifier
                        .widthIn(min = 120.dp, max = 360.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.16f))
                        .padding(horizontal = 18.dp, vertical = if (titleHeight < 38.dp) 0.dp else 8.dp),
                )
            } else {
                Text(
                    text = current.name,
                    color = Color.White,
                    fontSize = titleFontSize,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { editingTitle = true }
                        .padding(horizontal = 16.dp, vertical = if (titleHeight < 38.dp) 0.dp else 6.dp),
                )
            }
        }

        // 2) 空间悬浮 App 网格（2-3-2 每页 7 个，单层扁平容器 + key(component) 实现重排平滑 2D 弹簧位移）
        val (miniCenters, miniRadius) = remember(current.apps.size, iconPx) {
            HomeLayoutStore.miniIconLayout(current.apps.size.coerceAtMost(4), iconPx)
        }
        val miniScale = (miniRadius * 2f / iconPx).coerceIn(0.28f, 0.48f)

        HorizontalPager(
            state = folderPager,
            userScrollEnabled = isExpanded && draggedApp == null && returningApp == null && folderPages.size > 1,
            modifier = Modifier
                .offset { IntOffset(0, gridTopPx.roundToInt()) }
                .fillMaxWidth()
                .height(gridH),
        ) { pageIdx ->
            val pageApps = folderPages.getOrNull(pageIdx).orEmpty()
            Box(Modifier.fillMaxSize().drawBehind {
                if (showDropGuides && (editMode || draggedApp != null) && pageIdx == folderPager.currentPage) {
                    for (slot in 0..pageApps.size.coerceAtMost(6)) {
                        val center = slotCenterInPage(slot) - Offset(0f, tileIconCenterShiftY)
                        drawHomeDropGuide(center, iconPx, cellWPx, occupied = slot < pageApps.size, alpha = clampedAlpha)
                    }
                }
            }) {
                pageApps.forEachIndexed { localIdx, app ->
                    val targetCenter = slotCenterInPage(localIdx)
                    val startLocal = if (pageIdx == 0 && localIdx < miniCenters.size) {
                        Offset(
                            anchorLocalCenter.x + (miniCenters[localIdx].first - iconPx / 2f),
                            anchorLocalCenter.y - gridTopPx + (miniCenters[localIdx].second - iconPx / 2f) + tileIconCenterShiftY * miniScale,
                        )
                    } else {
                        Offset(anchorLocalCenter.x, anchorLocalCenter.y - gridTopPx + tileIconCenterShiftY * miniScale)
                    }
                    val repulseTarget = remember(
                        draggedApp?.component,
                        dragPosInOverlay,
                        targetCenter,
                        gridTopPx,
                        cellWPx,
                    ) {
                        val dragging = draggedApp
                        if (dragging == null || dragging.component == app.component) {
                            Offset.Zero
                        } else {
                            val pointerInPage = Offset(dragPosInOverlay.x, dragPosInOverlay.y - gridTopPx)
                            val delta = targetCenter - pointerInPage
                            val dist = delta.getDistance()
                            val radius = cellWPx * 2.3f
                            if (dist > 1f && dist < radius) {
                                val norm = (1f - dist / radius).coerceIn(0f, 1f)
                                val strength = norm * (1.35f - 0.35f * norm)
                                val maxPush = with(density) { 20.dp.toPx() }
                                (delta / dist) * (maxPush * strength)
                            } else Offset.Zero
                        }
                    }

                    key(app.component) {
                        FolderAppTile(
                            folderId = current.folderId,
                            app = app,
                            pageIdx = pageIdx,
                            localIdx = localIdx,
                            targetCenter = targetCenter,
                            startLocal = startLocal,
                            progress = p,
                            clampedAlpha = clampedAlpha,
                            miniScale = miniScale,
                            isExpanded = isExpanded,
                            isEmbedded = isEmbedded,
                            hoveredIconState = hoveredIconState,
                            isFolderScrolling = { folderPager.isScrollInProgress },
                            isCurrentPage = { pageIdx == folderPager.currentPage },
                            cellW = cellW,
                            cellH = cellH,
                            cellWPx = cellWPx,
                            cellHPx = cellHPx,
                            rootOffset = rootOffset,
                            iconSize = iconSize,
                            labelGap = labelGap,
                            labelFontSize = labelFontSize,
                            labelLineHeight = labelLineHeight,
                            cornerPercent = cornerPercent,
                            useInitialFallback = useInitialFallback,
                            editMode = editMode,
                            dragEnabled = isExpanded && dragEnabled,
                            isDraggingThis = draggedApp?.component == app.component ||
                                returningApp?.first?.component == app.component || exitComponent == app.component,
                            repulseTarget = repulseTarget,
                            onIconBoundsChanged = onIconBoundsChanged,
                            onDisposeIcon = onDisposeIcon,
                            onDragStart = { pointer, iconCenter ->
                                returningApp = null
                                draggedApp = app
                                dragPosInOverlay = pointer
                                grabOffset = iconCenter - pointer
                            },
                            onLaunchApp = { onLaunchApp(app) },
                            onUninstallApp = { onUninstallApp(app) },
                        )
                    }
                }
            }
        }

        // 多页文件夹底部页码指示点
        if (folderPages.size > 1) {
            Box(
                modifier = Modifier
                    .offset { IntOffset(0, dotsTopPx.roundToInt()) }
                    .fillMaxWidth()
                    .height(32.dp)
                    .graphicsLayer {
                        alpha = ((clampedAlpha - 0.25f) / 0.75f).coerceIn(0f, 1f)
                    },
                contentAlignment = Alignment.Center,
            ) {
                dev.questui.QuestPageControl(
                    pageCount = folderPages.size,
                    currentPage = folderPager.currentPage,
                    onPageSelect = { index ->
                        if (isExpanded && draggedApp == null && returningApp == null) {
                            folderScope.launch { folderPager.animateScrollToPage(index) }
                        }
                    },
                )
            }
        }

        val overlayApp = draggedApp ?: returningApp?.first
        if (overlayApp != null) {
            val landing = returningApp
            key(overlayApp.component) {
                HomeDraggedIcon(
                    item = HomeGridItem.App(overlayApp),
                    iconSize = iconSize,
                    cornerPercent = cornerPercent,
                    useInitialFallback = useInitialFallback,
                    mergeReady = false,
                    rebound = rebound,
                    centerInRoot = { dragPosInOverlay + grabOffset },
                    landingCenterInRoot = landing?.second,
                    onLanded = { if (returningApp === landing) returningApp = null },
                )
            }
        }
    }
}

@Composable
private fun FolderAppTile(
    folderId: String,
    app: LaunchableApp,
    pageIdx: Int,
    localIdx: Int,
    targetCenter: Offset,
    startLocal: Offset,
    progress: Float,
    clampedAlpha: Float,
    miniScale: Float,
    isExpanded: Boolean,
    isEmbedded: Boolean,
    hoveredIconState: State<ComponentName?>,
    isFolderScrolling: () -> Boolean,
    isCurrentPage: () -> Boolean,
    cellW: Dp,
    cellH: Dp,
    cellWPx: Float,
    cellHPx: Float,
    rootOffset: Offset,
    iconSize: Dp,
    labelGap: Dp,
    labelFontSize: TextUnit,
    labelLineHeight: TextUnit,
    cornerPercent: Int,
    useInitialFallback: Boolean,
    editMode: Boolean,
    dragEnabled: Boolean,
    isDraggingThis: Boolean,
    repulseTarget: Offset,
    onIconBoundsChanged: (ComponentName, Rect) -> Unit,
    onDisposeIcon: (ComponentName) -> Unit,
    onDragStart: (Offset, Offset) -> Unit,
    onLaunchApp: () -> Unit,
    onUninstallApp: () -> Unit,
) {
    val labelHeight = with(LocalDensity.current) {
        maxOf(labelLineHeight.toPx(), labelFontSize.toPx() * 1.25f).toDp()
    }
    val tileCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val iconCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val hovered by remember(app.component, hoveredIconState, editMode) {
        derivedStateOf { !editMode && hoveredIconState.value == app.component }
    }
    val settledOnPage by remember(pageIdx, isExpanded, isDraggingThis) {
        derivedStateOf { isExpanded && !isDraggingThis && !isFolderScrolling() && isCurrentPage() }
    }
    LaunchedEffect(settledOnPage, targetCenter.x, targetCenter.y) {
        if (settledOnPage) {
            iconCoordsRef[0]?.takeIf { it.isAttached }?.let { onIconBoundsChanged(app.component, it.boundsInWindow()) }
        }
    }
    DisposableEffect(app.component) {
        onDispose { onDisposeIcon(app.component) }
    }
    val lift = rememberIconLift(!isEmbedded && hovered && settledOnPage, dampingRatio = .82f)
    val canLiftSpatially = remember(pageIdx, editMode, isExpanded, isDraggingThis) {
        { !editMode && isExpanded && !isDraggingThis && !isFolderScrolling() && isCurrentPage() }
    }
    // 槽位重排平滑 2D 弹簧位移（FLIP 差值，跨行/跨列均丝滑过渡）
    val glideX = remember { Animatable(targetCenter.x) }
    val glideY = remember { Animatable(targetCenter.y) }
    LaunchedEffect(targetCenter.x, targetCenter.y) {
        coroutineScope {
            launch {
                glideX.animateTo(
                    targetCenter.x,
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
                )
            }
            launch {
                glideY.animateTo(
                    targetCenter.y,
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
                )
            }
        }
    }

    val repulseX by animateFloatAsState(
        targetValue = repulseTarget.x,
        animationSpec = spring(dampingRatio = 0.74f, stiffness = 360f),
        label = "FolderTileRepulseX",
    )
    val repulseY by animateFloatAsState(
        targetValue = repulseTarget.y,
        animationSpec = spring(dampingRatio = 0.74f, stiffness = 360f),
        label = "FolderTileRepulseY",
    )

    val curCenterX = startLocal.x + (glideX.value - startLocal.x) * progress
    val curCenterY = startLocal.y + (glideY.value - startLocal.y) * progress
    val curScale = miniScale + (1f - miniScale) * progress
    val tileCorner = app.iconCornerPercent ?: cornerPercent
    val tileShape = remember(tileCorner) { RoundedCornerShape(percent = tileCorner) }
    val canUninstall = !app.isSystem && app.onLaunch == null &&
        app.component.className != "OMNILINK_PHONE_APP" &&
        app.component.className != "OMNILINK_PHONE_MIRROR"

    val startDrag: (Offset) -> Unit = start@ { point ->
        val tileCoords = tileCoordsRef[0]?.takeIf { it.isAttached } ?: return@start
        val iconCoords = iconCoordsRef[0]?.takeIf { it.isAttached } ?: return@start
        val center = Offset(iconCoords.size.width / 2f, iconCoords.size.height / 2f)
        onDragStart(tileCoords.localToWindow(point) - rootOffset, iconCoords.localToWindow(center) - rootOffset)
    }
    val latestStartDrag by rememberUpdatedState(startDrag)
    val dragModifier = when {
        !dragEnabled -> Modifier
        editMode -> Modifier.pointerInput(folderId, app.component, editMode) {
            detectDragGestures(
                onDragStart = { latestStartDrag(it) },
                onDrag = { change, _ -> change.consume() },
            )
        }
        else -> Modifier.pointerInput(folderId, app.component, editMode) {
            detectDragGesturesAfterLongPress(
                onDragStart = { latestStartDrag(it) },
                onDrag = { change, _ -> change.consume() },
            )
        }
    }

    Column(
        modifier = Modifier
            .offset {
                IntOffset(
                    (targetCenter.x - cellWPx / 2f).roundToInt(),
                    (targetCenter.y - cellHPx / 2f).roundToInt(),
                )
            }
            .size(cellW, cellH)
            .graphicsLayer {
                translationX = (curCenterX - targetCenter.x) + repulseX
                translationY = (curCenterY - targetCenter.y) + repulseY
                scaleX = curScale
                scaleY = curScale
                alpha = if (isDraggingThis) 0f else if (pageIdx == 0 && localIdx < 4) 1f else clampedAlpha
            }
            .onGloballyPositioned { tileCoordsRef[0] = it }
            .then(dragModifier)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    if (!editMode) {
                        onLaunchApp()
                    }
                },
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(iconSize)
                .onGloballyPositioned { coords ->
                    iconCoordsRef[0] = coords
                    if (isExpanded && !isDraggingThis && !isFolderScrolling() && isCurrentPage()) {
                        onIconBoundsChanged(app.component, coords.boundsInWindow())
                    }
                }
        ) {
            HomeAppIcon(
                app = app,
                size = iconSize,
                iconShape = tileShape,
                cornerPercent = tileCorner,
                lift = lift.progress,
                lifted = lift.lifted,
                canLiftSpatially = canLiftSpatially,
                useInitialFallback = useInitialFallback,
            )
            if (editMode && canUninstall) {
                HomeDeleteBadge(
                    onClick = onUninstallApp,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = (-4).dp, y = (-4).dp),
                )
            }
        }
        Spacer(Modifier.height(labelGap))
        Text(
            text = app.shortLabel,
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = labelFontSize,
                lineHeight = labelLineHeight,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.sp,
            ),
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .width((cellW - 8.dp).coerceAtLeast(48.dp))
                .height(labelHeight)
                .graphicsLayer {
                    alpha = ((clampedAlpha - 0.30f) / 0.70f).coerceIn(0f, 1f)
                },
        )
    }
}
