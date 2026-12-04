package com.omniquest.core.designsystem

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * Apple iOS / visionOS 风格的连续平滑圆角系数（对应 Figma 60% Corner Smoothing）。
 *
 * Quest 移植规则第 3 节要求所有空间界面统一使用连续平滑圆角，
 * 而非 Compose 默认的几何圆弧 `RoundedCornerShape`。
 */
const val APPLE_CORNER_SMOOTHING: Float = 0.6f

/**
 * Apple 连续平滑圆角（G2 曲率连续超椭圆过渡），用于替代普通几何圆弧 `RoundedCornerShape`。
 *
 * 每个圆角由两段与直线边和圆弧同时保持 G2 曲率连续的三次贝塞尔过渡曲线 + 中间圆弧组成；
 * 当半径趋近矩形短边一半（如全圆角胶囊）时自动平滑退化为精确半圆。
 */
@Immutable
class SmoothRoundedCornerShape(
    topStart: CornerSize,
    topEnd: CornerSize,
    bottomEnd: CornerSize,
    bottomStart: CornerSize,
    val cornerSmoothing: Float = APPLE_CORNER_SMOOTHING,
) : CornerBasedShape(
    topStart = topStart,
    topEnd = topEnd,
    bottomEnd = bottomEnd,
    bottomStart = bottomStart,
) {
    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline {
        if (topStart + topEnd + bottomEnd + bottomStart == 0f) {
            return Outline.Rectangle(Rect(0f, 0f, size.width, size.height))
        }
        val tl = if (layoutDirection == LayoutDirection.Ltr) topStart else topEnd
        val tr = if (layoutDirection == LayoutDirection.Ltr) topEnd else topStart
        val br = if (layoutDirection == LayoutDirection.Ltr) bottomEnd else bottomStart
        val bl = if (layoutDirection == LayoutDirection.Ltr) bottomStart else bottomEnd

        val path = buildSmoothRoundedRectPath(
            width = size.width,
            height = size.height,
            topLeft = tl,
            topRight = tr,
            bottomRight = br,
            bottomLeft = bl,
            smoothing = cornerSmoothing.coerceIn(0f, 1f),
        )
        return Outline.Generic(path)
    }

    override fun copy(
        topStart: CornerSize,
        topEnd: CornerSize,
        bottomEnd: CornerSize,
        bottomStart: CornerSize,
    ): SmoothRoundedCornerShape = SmoothRoundedCornerShape(
        topStart = topStart,
        topEnd = topEnd,
        bottomEnd = bottomEnd,
        bottomStart = bottomStart,
        cornerSmoothing = cornerSmoothing,
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SmoothRoundedCornerShape) return false
        return topStart == other.topStart &&
            topEnd == other.topEnd &&
            bottomEnd == other.bottomEnd &&
            bottomStart == other.bottomStart &&
            cornerSmoothing == other.cornerSmoothing
    }

    override fun hashCode(): Int {
        var result = topStart.hashCode()
        result = 31 * result + topEnd.hashCode()
        result = 31 * result + bottomEnd.hashCode()
        result = 31 * result + bottomStart.hashCode()
        result = 31 * result + cornerSmoothing.hashCode()
        return result
    }
}

fun SmoothRoundedCornerShape(
    size: Dp,
    cornerSmoothing: Float = APPLE_CORNER_SMOOTHING,
): SmoothRoundedCornerShape = SmoothRoundedCornerShape(
    topStart = CornerSize(size),
    topEnd = CornerSize(size),
    bottomEnd = CornerSize(size),
    bottomStart = CornerSize(size),
    cornerSmoothing = cornerSmoothing,
)

fun SmoothRoundedCornerShape(
    percent: Int,
    cornerSmoothing: Float = APPLE_CORNER_SMOOTHING,
): SmoothRoundedCornerShape = SmoothRoundedCornerShape(
    topStart = CornerSize(percent),
    topEnd = CornerSize(percent),
    bottomEnd = CornerSize(percent),
    bottomStart = CornerSize(percent),
    cornerSmoothing = cornerSmoothing,
)

/**
 * 全圆角胶囊。用于导航项、按钮与状态标签，保证连续曲率而非几何半圆折点。
 */
val SpatialPillShape: SmoothRoundedCornerShape = SmoothRoundedCornerShape(percent = 50)

/**
 * 全局 Material3 形状表，把所有组件的圆角统一为连续平滑圆角。
 */
val SpatialShapes: Shapes = Shapes(
    extraSmall = SmoothRoundedCornerShape(6.dp),
    small = SmoothRoundedCornerShape(10.dp),
    medium = SmoothRoundedCornerShape(14.dp),
    large = SmoothRoundedCornerShape(20.dp),
    extraLarge = SmoothRoundedCornerShape(28.dp),
)

private const val EXTENSION_FACTOR = 0.528665f

private data class CornerParams(
    val radius: Float,
    val p: Float,
    val c1: Float,
    val c2: Float,
    val arcStartOffset: Float,
    val arcStartInset: Float,
    val betaDeg: Float,
)

private fun computeCornerParams(
    rawRadius: Float,
    maxEdgeHalf: Float,
    smoothing: Float,
): CornerParams {
    val r = rawRadius.coerceIn(0f, maxEdgeHalf)
    if (r <= 0.001f) {
        return CornerParams(0f, 0f, 0f, 0f, 0f, 0f, 0f)
    }
    val maxP = maxEdgeHalf
    val effectiveS = min(
        smoothing,
        ((maxP / r - 1f) / EXTENSION_FACTOR).coerceAtLeast(0f),
    )
    if (effectiveS <= 0.001f) {
        return CornerParams(r, r, r, r, r, 0f, 0f)
    }
    val p = r * (1f + EXTENSION_FACTOR * effectiveS)
    val betaDeg = 45f * effectiveS
    val beta = betaDeg * (PI / 180.0)
    val tanHalfBeta = tan(beta / 2.0).toFloat()
    val sinBeta = sin(beta).toFloat()
    val cosBeta = cos(beta).toFloat()

    // c2 落在直边与圆弧切线交点，c1 满足曲率连续条件 kappa(1) = 1/r
    val c2 = r * (1f - tanHalfBeta)
    val c1 = (c2 + 1.5f * r * tanHalfBeta * tanHalfBeta / sinBeta).coerceAtMost(p)
    val arcStartOffset = r * (1f - sinBeta)
    val arcStartInset = r * (1f - cosBeta)

    return CornerParams(
        radius = r,
        p = p,
        c1 = c1,
        c2 = c2,
        arcStartOffset = arcStartOffset,
        arcStartInset = arcStartInset,
        betaDeg = betaDeg,
    )
}

private fun buildSmoothRoundedRectPath(
    width: Float,
    height: Float,
    topLeft: Float,
    topRight: Float,
    bottomRight: Float,
    bottomLeft: Float,
    smoothing: Float,
): Path {
    val halfMin = min(width, height) / 2f
    val tl = computeCornerParams(topLeft, halfMin, smoothing)
    val tr = computeCornerParams(topRight, halfMin, smoothing)
    val br = computeCornerParams(bottomRight, halfMin, smoothing)
    val bl = computeCornerParams(bottomLeft, halfMin, smoothing)

    return Path().apply {
        // 顶边（从左上过渡终点到右上过渡起点）
        moveTo(tl.p, 0f)
        lineTo(width - tr.p, 0f)

        // 右上角
        if (tr.radius > 0f) {
            if (tr.betaDeg > 0f) {
                cubicTo(
                    width - tr.c1, 0f,
                    width - tr.c2, 0f,
                    width - tr.arcStartOffset, tr.arcStartInset,
                )
            }
            arcTo(
                rect = Rect(width - 2f * tr.radius, 0f, width, 2f * tr.radius),
                startAngleDegrees = -90f + tr.betaDeg,
                sweepAngleDegrees = 90f - 2f * tr.betaDeg,
                forceMoveTo = false,
            )
            if (tr.betaDeg > 0f) {
                cubicTo(
                    width, tr.c2,
                    width, tr.c1,
                    width, tr.p,
                )
            }
        }

        // 右边
        lineTo(width, height - br.p)

        // 右下角
        if (br.radius > 0f) {
            if (br.betaDeg > 0f) {
                cubicTo(
                    width, height - br.c1,
                    width, height - br.c2,
                    width - br.arcStartInset, height - br.arcStartOffset,
                )
            }
            arcTo(
                rect = Rect(width - 2f * br.radius, height - 2f * br.radius, width, height),
                startAngleDegrees = br.betaDeg,
                sweepAngleDegrees = 90f - 2f * br.betaDeg,
                forceMoveTo = false,
            )
            if (br.betaDeg > 0f) {
                cubicTo(
                    width - br.c2, height,
                    width - br.c1, height,
                    width - br.p, height,
                )
            }
        }

        // 底边
        lineTo(bl.p, height)

        // 左下角
        if (bl.radius > 0f) {
            if (bl.betaDeg > 0f) {
                cubicTo(
                    bl.c1, height,
                    bl.c2, height,
                    bl.arcStartOffset, height - bl.arcStartInset,
                )
            }
            arcTo(
                rect = Rect(0f, height - 2f * bl.radius, 2f * bl.radius, height),
                startAngleDegrees = 90f + bl.betaDeg,
                sweepAngleDegrees = 90f - 2f * bl.betaDeg,
                forceMoveTo = false,
            )
            if (bl.betaDeg > 0f) {
                cubicTo(
                    0f, height - bl.c2,
                    0f, height - bl.c1,
                    0f, height - bl.p,
                )
            }
        }

        // 左边
        lineTo(0f, tl.p)

        // 左上角
        if (tl.radius > 0f) {
            if (tl.betaDeg > 0f) {
                cubicTo(
                    0f, tl.c1,
                    0f, tl.c2,
                    tl.arcStartInset, tl.arcStartOffset,
                )
            }
            arcTo(
                rect = Rect(0f, 0f, 2f * tl.radius, 2f * tl.radius),
                startAngleDegrees = 180f + tl.betaDeg,
                sweepAngleDegrees = 90f - 2f * tl.betaDeg,
                forceMoveTo = false,
            )
            if (tl.betaDeg > 0f) {
                cubicTo(
                    tl.c2, 0f,
                    tl.c1, 0f,
                    tl.p, 0f,
                )
            }
        }

        close()
    }
}
