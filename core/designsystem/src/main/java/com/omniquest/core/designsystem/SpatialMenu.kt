package com.omniquest.core.designsystem

import android.graphics.BlendMode as AndroidBlendMode
import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient as AndroidLinearGradient
import android.graphics.Paint as AndroidPaint
import android.graphics.RectF
import android.graphics.Shader as AndroidShader
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.core.designsystem.LocalSpatialTokens
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics

private val DestructiveRed = Color(0xFFFF5A52)

/**
 * visionOS 空间浮层雾面玻璃参数（实时跟随主面板颜色与 Quest 环境取色）：
 * - 基于 `LocalSpatialTokens.current.panelBaseColor`（已融合 `QuestNavState.ambientColor`）动态生成，
 *   开启环境取色后菜单、弹窗与主窗口同步变色；
 * - 轻微提亮半档以拉开浮层与底层窗口的层次，同时保持足够雾面浓度压住底层高饱和蓝文件夹。
 */
@Composable
fun rememberVisionPopoverHazeStyle(): HazeStyle {
    val tokens = LocalSpatialTokens.current
    val base = tokens.panelBaseColor
    val isDark = tokens.isDark
    val glassOpacity = tokens.glassOpacity
    return remember(base, isDark, glassOpacity) {
        val lifted = lerp(base, Color.White, if (isDark) 0.10f else 0.14f)
        val tintAlpha = if (isDark) {
            (glassOpacity * 0.78f).coerceIn(0.48f, 0.66f)
        } else {
            (glassOpacity * 0.86f).coerceIn(0.56f, 0.74f)
        }
        HazeStyle(
            backgroundColor = Color.Transparent,
            tint = HazeTint(lifted.copy(alpha = tintAlpha)),
            blurRadius = 56.dp,
            noiseFactor = 0.015f
        )
    }
}

/**
 * 物理混合模式玻璃厚度与高光修饰（彻底告别 SrcOver 死白雾）：
 * 1) 表面受光渐变改用 SoftLight（柔光），打破平面感且不把深色底洗白；
 * 2) 边缘主高光用 ColorDodge（颜色减淡），亮处随底层色彩自然透亮（压蓝文件夹泛冰蓝光），暗处自动隐去；
 * 3) 边缘极细切面叠一层 Overlay（叠加），拉出克制的玻璃厚度落差。
 */
fun Modifier.visionPopoverGlassFinish(
    cornerRadius: Dp,
    alpha: Float = 1f
): Modifier = this
    .drawWithContent {
        drawContent()
        val a = alpha.coerceIn(0f, 1f)
        if (a <= 0.01f || size.width <= 2f || size.height <= 2f) return@drawWithContent
        val r = cornerRadius.toPx().coerceAtMost(minOf(size.width, size.height) / 2f)
        val w = size.width
        val h = size.height
        val outline = Path().apply {
            addRoundRect(RoundRect(0f, 0f, w, h, r, r))
        }

        clipPath(outline, ClipOp.Intersect) {
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas

                // 1) 表面柔光受光面（SoftLight）：顶光微提亮、底部微压沉，绝不发灰白
                val surfacePaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    style = AndroidPaint.Style.FILL
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        blendMode = AndroidBlendMode.SOFT_LIGHT
                    }
                    shader = AndroidLinearGradient(
                        0f, 0f, 0f, h,
                        intArrayOf(
                            Color.White.copy(alpha = 0.22f * a).toArgb(),
                            Color.Transparent.toArgb(),
                            Color.Black.copy(alpha = 0.24f * a).toArgb()
                        ),
                        floatArrayOf(0f, 0.45f, 1f),
                        AndroidShader.TileMode.CLAMP
                    )
                }
                nc.drawRoundRect(RectF(0f, 0f, w, h), r, r, surfacePaint)

                // 2) 液态玻璃边缘主折光（ColorDodge 颜色减淡）：随底层内容和色彩自然透亮，无死白雾
                val dodgeBlur = 1.6.dp.toPx().coerceAtLeast(0.8f)
                val dodgePaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    style = AndroidPaint.Style.STROKE
                    strokeWidth = 2.4.dp.toPx()
                    maskFilter = BlurMaskFilter(dodgeBlur, BlurMaskFilter.Blur.NORMAL)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        blendMode = AndroidBlendMode.COLOR_DODGE
                    }
                    shader = AndroidLinearGradient(
                        0f, 0f, w, h,
                        intArrayOf(
                            Color.White.copy(alpha = 0.36f * a).toArgb(),
                            Color.White.copy(alpha = 0.03f * a).toArgb(),
                            Color.White.copy(alpha = 0.02f * a).toArgb(),
                            Color.White.copy(alpha = 0.20f * a).toArgb()
                        ),
                        floatArrayOf(0f, 0.32f, 0.72f, 1f),
                        AndroidShader.TileMode.CLAMP
                    )
                }
                nc.drawRoundRect(RectF(0f, 0f, w, h), r, r, dodgePaint)

                // 3) 玻璃切面立体层（Overlay 叠加）：拉出极细的边缘厚度感
                val overlayBlur = 0.6.dp.toPx().coerceAtLeast(0.5f)
                val overlayPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    style = AndroidPaint.Style.STROKE
                    strokeWidth = 1.2.dp.toPx()
                    maskFilter = BlurMaskFilter(overlayBlur, BlurMaskFilter.Blur.NORMAL)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        blendMode = AndroidBlendMode.OVERLAY
                    }
                    shader = AndroidLinearGradient(
                        0f, 0f, w, h,
                        intArrayOf(
                            Color.White.copy(alpha = 0.34f * a).toArgb(),
                            Color.White.copy(alpha = 0.04f * a).toArgb(),
                            Color.White.copy(alpha = 0.03f * a).toArgb(),
                            Color.White.copy(alpha = 0.18f * a).toArgb()
                        ),
                        floatArrayOf(0f, 0.34f, 0.72f, 1f),
                        AndroidShader.TileMode.CLAMP
                    )
                }
                nc.drawRoundRect(RectF(0f, 0f, w, h), r, r, overlayPaint)
            }
        }
    }

val VisionPopoverOpenSpring = spring<Float>(
    dampingRatio = 0.52f,
    stiffness = 205f,
    visibilityThreshold = 0.001f
)
val VisionPopoverCloseTween = tween<Float>(durationMillis = 180, easing = FastOutLinearInEasing)

fun visionPopoverScale(progress: Float): Float = 0.76f + 0.24f * progress

fun visionPopoverOpacity(progress: Float): Float = (progress * 1.65f).coerceIn(0f, 1f)

internal fun menuAnchorFraction(center: Float, windowWidth: Float): Float = when {
    center > windowWidth * 2 / 3 -> 1f
    center < windowWidth / 3 -> 0f
    else -> 0.5f
}

fun DrawScope.drawMenuBackdropCutoutAndShadow(
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cornerPx: Float,
    alpha: Float,
    blurPx: Float,
    shadowOffsetY: Float
) {
    if (alpha <= 0.01f || width <= 0f || height <= 0f) return
    drawRoundRect(
        color = Color.Black.copy(alpha = alpha),
        topLeft = Offset(left, top),
        size = Size(width, height),
        cornerRadius = CornerRadius(cornerPx, cornerPx),
        blendMode = BlendMode.DstOut
    )
    val ambientAlpha = (0.34f * alpha).coerceIn(0f, 1f)
    val contactAlpha = (0.24f * alpha).coerceIn(0f, 1f)
    if (ambientAlpha > 0.01f) {
        val outline = Path().apply {
            addRoundRect(RoundRect(left, top, left + width, top + height, cornerPx, cornerPx))
        }
        val ambientBlur = (blurPx * 1.6f).coerceAtLeast(1f)
        val ambientOffsetY = shadowOffsetY * 1.75f
        val ambientPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = Color.Black.copy(alpha = ambientAlpha).toArgb()
            maskFilter = BlurMaskFilter(ambientBlur, BlurMaskFilter.Blur.NORMAL)
        }
        val contactBlur = (blurPx * 0.38f).coerceAtLeast(1f)
        val contactOffsetY = shadowOffsetY * 0.38f
        val contactPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = Color.Black.copy(alpha = contactAlpha).toArgb()
            maskFilter = BlurMaskFilter(contactBlur, BlurMaskFilter.Blur.NORMAL)
        }
        clipPath(outline, ClipOp.Difference) {
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawRoundRect(
                    RectF(left, top + ambientOffsetY, left + width, top + height + ambientOffsetY),
                    cornerPx,
                    cornerPx,
                    ambientPaint
                )
                canvas.nativeCanvas.drawRoundRect(
                    RectF(left, top + contactOffsetY, left + width, top + height + contactOffsetY),
                    cornerPx,
                    cornerPx,
                    contactPaint
                )
            }
        }
    }
}

/**
 * 锚定于触发按钮下方的同窗口弹性模糊菜单浮层：
 * - 自动按窗口剩余宽高限高并支持内部滚动 + 居中短胶囊滚动条
 * - 从展开第 1 帧到关闭最后一帧全程实时模糊
 */
@Composable
fun OmniAnchoredVisionMenu(
    expanded: Boolean,
    anchorBounds: Rect?,
    hazeState: HazeState,
    onDismissRequest: () -> Unit,
    width: Dp = 248.dp,
    horizontalAlignFraction: Float? = null,
    animateContentSize: Boolean = true,
    onClosed: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    var mounted by remember { mutableStateOf(expanded) }
    val progress = remember { Animatable(0f) }
    var menuSize by remember { mutableStateOf(IntSize.Zero) }
    val ready = anchorBounds != null && menuSize.height > 0

    LaunchedEffect(expanded, ready) {
        if (expanded) {
            mounted = true
            if (ready) progress.animateTo(1f, VisionPopoverOpenSpring)
        } else if (mounted) {
            progress.animateTo(0f, VisionPopoverCloseTween)
            mounted = false
            menuSize = IntSize.Zero
            onClosed()
        }
    }

    if ((!expanded && !mounted) || anchorBounds == null) return

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val rootW = constraints.maxWidth.toFloat()
        val rootH = constraints.maxHeight.toFloat()
        val marginPx = with(density) { 16.dp.toPx() }
        val widthPx = with(density) { width.toPx() }.coerceAtMost((rootW - 2 * marginPx).coerceAtLeast(1f))
        val gapPx = with(density) { 8.dp.toPx() }
        val cornerPx = with(density) { 26.dp.toPx() }
        val blurPx = with(density) { 26.dp.toPx() }
        val shadowOffsetY = with(density) { 8.dp.toPx() }

        val alignFraction = horizontalAlignFraction ?: menuAnchorFraction(anchorBounds.center.x, rootW)
        val anchorX = if (horizontalAlignFraction == null) {
            anchorBounds.left + anchorBounds.width * alignFraction
        } else anchorBounds.center.x
        val desiredX = anchorX - widthPx * alignFraction
        val clampedX = desiredX.coerceIn(marginPx, (rootW - widthPx - marginPx).coerceAtLeast(marginPx))
        val belowTop = (anchorBounds.bottom + gapPx).coerceIn(marginPx, (rootH - marginPx).coerceAtLeast(marginPx))
        val aboveBottom = (anchorBounds.top - gapPx).coerceIn(marginPx, (rootH - marginPx).coerceAtLeast(marginPx))
        val below = rootH - marginPx - belowTop
        val above = aboveBottom - marginPx
        val preferredHeight = with(density) { 180.dp.toPx() }
        val opensAbove = below < preferredHeight && above > below
        val availableMaxHeightDp = with(density) { (if (opensAbove) above else below).coerceAtLeast(1f).toDp() }
        val pivotX = ((anchorX - clampedX) / widthPx).coerceIn(0f, 1f)
        val menuProgress = progress.value
        val curScale = visionPopoverScale(menuProgress)
        val curAlpha = visionPopoverOpacity(menuProgress)
        val curSlidePx = with(density) { 12.dp.toPx() } * (menuProgress - 1f)
        val fullW = if (menuSize.width > 0) menuSize.width.toFloat() else widthPx
        val fullH = if (menuSize.height > 0) menuSize.height.toFloat() else 0f
        val curW = fullW * curScale
        val curH = fullH * curScale
        val curLeft = clampedX + fullW * pivotX * (1f - curScale)
        val layoutTop = if (opensAbove) aboveBottom - fullH - curSlidePx else belowTop + curSlidePx
        val curTop = if (opensAbove) layoutTop + fullH - curH else layoutTop

        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    if (curW > 1f && curH > 1f && curAlpha > 0.01f) {
                        drawMenuBackdropCutoutAndShadow(
                            left = curLeft,
                            top = curTop,
                            width = curW,
                            height = curH,
                            cornerPx = cornerPx * curScale,
                            alpha = curAlpha,
                            blurPx = blurPx,
                            shadowOffsetY = shadowOffsetY
                        )
                    }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismissRequest
                )
        ) {
            // 实时定位并实时改变布局尺寸的 Haze 背景层：动画每一帧都采样当前经过位置的真实底层像素！
            val popoverHazeStyle = rememberVisionPopoverHazeStyle()
            if (curW > 1f && curH > 1f) {
                val liveCorner = (26f * curScale).dp
                val liveShape = RoundedCornerShape(liveCorner)
                Box(
                    modifier = Modifier
                        .absoluteOffset { IntOffset(curLeft.roundToInt(), curTop.roundToInt()) }
                        .size(
                            width = with(density) { curW.toDp() },
                            height = with(density) { curH.toDp() }
                        )
                        .clip(liveShape)
                        .hazeEffect(
                            state = hazeState,
                            style = popoverHazeStyle
                        ) {
                            alpha = curAlpha
                        }
                        .visionPopoverGlassFinish(cornerRadius = liveCorner, alpha = curAlpha)
                )
            }

            // 菜单内容层（透明底，仅随弹簧缩放与淡入，复用上方实时 Haze 背景）
            OmniVisionMenuSurface(
                hazeState = hazeState,
                hazeAlpha = curAlpha,
                drawOwnBackdrop = false,
                drawOwnHaze = false,
                maxHeight = availableMaxHeightDp,
                animateContentSize = animateContentSize,
                modifier = Modifier
                    .absoluteOffset { IntOffset(clampedX.roundToInt(), layoutTop.roundToInt()) }
                    .width(with(density) { widthPx.toDp() })
                    .onSizeChanged { menuSize = it }
                    .graphicsLayer {
                        scaleX = curScale
                        scaleY = curScale
                        alpha = curAlpha
                        transformOrigin = TransformOrigin(pivotX, if (opensAbove) 1f else 0f)
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    ),
                content = content
            )
        }
    }
}

/**
 * 菜单面板容器：无色 Haze 模糊 + 超高时自动支持纵向滑动并显示右侧居中短胶囊滚动条。
 */
@Composable
fun OmniVisionMenuSurface(
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 26.dp,
    hazeAlpha: Float = 1f,
    drawOwnBackdrop: Boolean = true,
    drawOwnHaze: Boolean = true,
    maxHeight: Dp = 500.dp,
    animateContentSize: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val scrollState = rememberScrollState()
    val popoverHazeStyle = rememberVisionPopoverHazeStyle()

    Box(
        modifier = modifier
            .heightIn(max = maxHeight)
            .then(
                if (drawOwnBackdrop) {
                    Modifier.drawBehind {
                        drawMenuBackdropCutoutAndShadow(
                            left = 0f,
                            top = 0f,
                            width = size.width,
                            height = size.height,
                            cornerPx = cornerRadius.toPx(),
                            alpha = hazeAlpha,
                            blurPx = 26.dp.toPx(),
                            shadowOffsetY = 8.dp.toPx()
                        )
                    }
                } else Modifier
            )
            .clip(shape)
            .then(
                when {
                    !drawOwnHaze -> Modifier
                    hazeState == null -> Modifier
                        .background(rememberVisionFloatingCardBaseColor().copy(alpha = 0.97f))
                        .visionPopoverGlassFinish(cornerRadius, hazeAlpha)
                    else -> Modifier.hazeEffect(state = hazeState, style = popoverHazeStyle) {
                        alpha = hazeAlpha
                    }.visionPopoverGlassFinish(cornerRadius, hazeAlpha)
                }
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (animateContentSize) {
                        Modifier.animateContentSize(animationSpec = spring(dampingRatio = 0.86f, stiffness = 460f))
                    } else Modifier
                )
                .verticalScroll(scrollState)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            content = content
        )

        // 超出面板高度时自动显示右侧居中短胶囊滚动条
        OmniMenuScrollIndicator(
            scrollState = scrollState,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 3.dp)
        )
    }
}

@Composable
private fun OmniMenuScrollIndicator(
    scrollState: ScrollState,
    modifier: Modifier = Modifier
) {
    val available = scrollState.maxValue in 1 until Int.MAX_VALUE
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val dragged by interactions.collectIsDraggedAsState()
    var recentlyScrolled by remember { mutableStateOf(false) }

    LaunchedEffect(scrollState.isScrollInProgress) {
        if (scrollState.isScrollInProgress) {
            recentlyScrolled = true
        } else {
            delay(900L)
            recentlyScrolled = false
        }
    }

    val visibleAlpha by animateFloatAsState(
        targetValue = if (available && (scrollState.isScrollInProgress || recentlyScrolled || hovered || dragged)) 1f else 0f,
        animationSpec = tween(durationMillis = if (scrollState.isScrollInProgress || hovered || dragged) 120 else 300),
        label = "MenuScrollAlpha"
    )

    if (!available && visibleAlpha <= 0.01f) return

    val density = LocalDensity.current
    val trackHeightDp = 88.dp
    val trackHeightPx = with(density) { trackHeightDp.toPx() }
    val innerPadPx = with(density) { 3.dp.toPx() }
    val usable = (trackHeightPx - innerPadPx * 2f).coerceAtLeast(1f)
    val thumbPx = (usable * 0.48f).coerceAtLeast(with(density) { 26.dp.toPx() })
    val travel = (usable - thumbPx).coerceAtLeast(1f)
    val fraction = if (available) (scrollState.value.toFloat() / scrollState.maxValue.toFloat()).coerceIn(0f, 1f) else 0f

    Box(
        modifier = modifier
            .width(14.dp)
            .height(trackHeightDp)
            .alpha(visibleAlpha)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .hoverable(interactions, available)
                .draggable(
                    state = rememberDraggableState { delta ->
                        if (available) scrollState.dispatchRawDelta(delta / travel * scrollState.maxValue)
                    },
                    orientation = Orientation.Vertical,
                    enabled = available,
                    interactionSource = interactions
                )
        ) {
            if (!available) return@Canvas
            val outerW = (if (dragged) 11.dp else if (hovered) 9.dp else 8.dp).toPx()
            val innerW = (if (dragged) 6.dp else if (hovered) 5.dp else 4.dp).toPx()
            val thumbTop = innerPadPx + fraction * travel

            drawRoundRect(
                color = Color.White.copy(alpha = if (dragged || hovered) 0.28f else 0.20f),
                topLeft = Offset((size.width - outerW) / 2f, 0f),
                size = Size(outerW, size.height),
                cornerRadius = CornerRadius(outerW / 2f)
            )
            drawRoundRect(
                color = Color.White.copy(alpha = if (dragged) 0.94f else if (hovered) 0.82f else 0.68f),
                topLeft = Offset((size.width - innerW) / 2f, thumbTop),
                size = Size(innerW, thumbPx),
                cornerRadius = CornerRadius(innerW / 2f)
            )
        }
    }
}

@Composable
fun OmniVisionMenuDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        thickness = 1.dp,
        color = Color(0x1FFFFFFF)
    )
}

@Composable
fun OmniVisionMenuRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    reserveLeadingIconSpace: Boolean = false,
    checkmarkSlot: Boolean = false,
    checked: Boolean = false,
    showChevron: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
    leadingPainter: Painter? = null,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()
    val highlight by animateColorAsState(
        targetValue = when {
            !enabled -> Color.Transparent
            pressed -> Color(0x30FFFFFF)
            hovered || focused -> Color(0x1CFFFFFF)
            else -> Color.Transparent
        },
        label = "OmniMenuRowHighlight"
    )
    val baseInk = if (destructive) DestructiveRed else Color.White
    val ink = baseInk.copy(alpha = if (enabled) 0.96f else 0.34f)
    val rowShape = if (subtitle == null) CircleShape else RoundedCornerShape(16.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(if (subtitle == null) 44.dp else 56.dp)
            .clip(rowShape)
            .then(if (checkmarkSlot) Modifier.semantics { selected = checked } else Modifier)
            .background(highlight)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .padding(
                start = if (checkmarkSlot) 10.dp else 14.dp,
                end = 12.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (checkmarkSlot) {
            Box(
                modifier = Modifier.width(18.dp),
                contentAlignment = Alignment.Center
            ) {
                if (checked) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = ink,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
        }

        if (leadingIcon != null || leadingPainter != null || reserveLeadingIconSpace) {
            Box(
                modifier = Modifier.width(22.dp),
                contentAlignment = Alignment.Center
            ) {
                if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = ink.copy(alpha = ink.alpha * 0.92f),
                        modifier = Modifier.size(18.dp)
                    )
                } else if (leadingPainter != null) {
                    Icon(
                        painter = leadingPainter,
                        contentDescription = null,
                        tint = ink.copy(alpha = ink.alpha * 0.92f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = ink,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    color = ink.copy(alpha = ink.alpha * 0.62f),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (showChevron) {
            Spacer(Modifier.width(6.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = ink.copy(alpha = 0.55f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}


/** 供长按浮起卡片复用的面板联动底色（随环境取色实时变色） */
@Composable
fun rememberVisionFloatingCardBaseColor(): Color {
    val tokens = LocalSpatialTokens.current
    val base = tokens.panelBaseColor
    val isDark = tokens.isDark
    return remember(base, isDark) {
        lerp(base, Color.White, if (isDark) 0.14f else 0.20f)
    }
}
