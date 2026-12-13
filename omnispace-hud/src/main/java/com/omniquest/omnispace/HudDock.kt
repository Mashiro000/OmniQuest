package com.omniquest.omnispace

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.exp

internal enum class DockItem(val defaultLabel: String) {
    HOME("主屏幕"),
    APP_LEFT("左应用槽"),
    APP_RIGHT("右应用槽"),
    RECENTER("居中复位"),
    EXIT("退出 MR"),
}

/** Per-icon 3D magnification & displacement target computed by [DockMagnificationModel]. */
data class DockIconVisualTarget(
    val weight: Float,
    val scale: Float,
    val offsetX: Float,
    val offsetY: Float,
    val offsetZ: Float,
    val pitchDegrees: Float,
)

/**
 * Pure JVM math model for near-field macOS-style Dock wave magnification & true 3D Z-axis float.
 * Drives target icon enlargement + forward Z-lift (~15 mm) and smooth neighbor micro-magnification.
 */
object DockMagnificationModel {
    /** Normalized X positions [0..1] of the 5 Dock items (with divider gap between index 2 and 3). */
    val slotNormalizedU = floatArrayOf(0.125f, 0.295f, 0.465f, 0.695f, 0.875f)
    /** Normalized X position of the thin vertical glass divider. */
    const val DIVIDER_U = 0.580f
    const val SIGMA_U = 0.145f
    const val MAX_SCALE_BOOST = 0.30f
    const val MAX_Z_LIFT_METERS = -0.015f // 15 mm forward toward viewer (-Z)
    const val MAX_Y_LIFT_METERS = 0.009f  // 9 mm upward lift
    const val MAX_PITCH_DEGREES = 2.4f
    const val MAX_SPREAD_METERS = 0.008f

    /** Maps a normalized pointer U coordinate [0..1] to the nearest Dock item index, or -1 if outside. */
    fun hoveredIndexForU(pointerU: Float?): Int {
        if (pointerU == null || pointerU !in 0.03f..0.97f) return -1
        if (abs(pointerU - DIVIDER_U) < 0.025f) return -1
        var bestIdx = -1
        var bestDist = Float.MAX_VALUE
        for (i in slotNormalizedU.indices) {
            val d = abs(pointerU - slotNormalizedU[i])
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        return if (bestDist <= 0.11f) bestIdx else -1
    }

    /** Computes Gaussian wave magnification weight in [0..1] for each Dock icon given pointer [pointerU]. */
    fun computeWeights(pointerU: Float?): FloatArray {
        val out = FloatArray(slotNormalizedU.size)
        if (pointerU == null || pointerU !in 0.03f..0.97f) return out
        val twoSigmaSq = 2f * SIGMA_U * SIGMA_U
        for (i in slotNormalizedU.indices) {
            val d = slotNormalizedU[i] - pointerU
            val w = exp(-(d * d) / twoSigmaSq)
            out[i] = if (w < 0.025f) 0f else w.coerceIn(0f, 1f)
        }
        return out
    }

    /** Computes full 3D target transform for icon [index] given its smoothed [springWeight] and [pointerU]. */
    fun computeVisualTarget(
        index: Int,
        springWeight: Float,
        pointerU: Float?,
    ): DockIconVisualTarget {
        val w = springWeight.coerceIn(0f, 1f)
        val spread = if (pointerU != null && index in slotNormalizedU.indices) {
            val delta = slotNormalizedU[index] - pointerU
            val sign = when {
                delta > 0.01f -> 1f
                delta < -0.01f -> -1f
                else -> 0f
            }
            sign * MAX_SPREAD_METERS * w * (1f - 0.55f * w)
        } else 0f
        return DockIconVisualTarget(
            weight = w,
            scale = 1f + MAX_SCALE_BOOST * w,
            offsetX = spread,
            offsetY = MAX_Y_LIFT_METERS * w,
            offsetZ = MAX_Z_LIFT_METERS * w,
            pitchDegrees = MAX_PITCH_DEGREES * w,
        )
    }

    /** Converts normalized U [0..1] to physical X in meters for a dock of width [dockWidthMeters]. */
    fun slotX(index: Int, dockWidthMeters: Float): Float =
        (slotNormalizedU[index] - 0.5f) * dockWidthMeters
}

/**
 * Refined macOS floating frosted-glass Dock capsule base:
 * low-saturation translucent dark glass, zero harsh white border, thin vertical divider,
 * and minimalist white active dots.
 */
@Composable
internal fun HudDockBase(
    homeActive: Boolean,
    leftAppActive: Boolean,
    rightAppActive: Boolean,
) {
    val capsuleShape = RoundedCornerShape(24.dp)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 3.dp, vertical = 3.dp)
            .clip(capsuleShape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xB41A2029),
                        Color(0xA6131820),
                    ),
                ),
            )
            .border(
                width = 0.5.dp,
                brush = Brush.verticalGradient(
                    listOf(
                        Color(0x1EFFFFFF),
                        Color(0x08FFFFFF),
                    ),
                ),
                shape = capsuleShape,
            ),
    ) {
        // Thin vertical glass divider between app slots (left) and recenter/exit (right)
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.weight(0.578f))
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight(0.48f)
                    .background(Color(0x22FFFFFF)),
            )
            Spacer(Modifier.weight(0.422f))
        }

        // Minimalist crisp white active-state indicator dots aligned beneath each slot
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = 4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            val activeFlags = listOf(homeActive, leftAppActive, rightAppActive, false, false)
            Box(Modifier.weight(0.21f), contentAlignment = Alignment.Center) { ActiveIndicatorDot(activeFlags[0]) }
            Box(Modifier.weight(0.17f), contentAlignment = Alignment.Center) { ActiveIndicatorDot(activeFlags[1]) }
            Box(Modifier.weight(0.17f), contentAlignment = Alignment.Center) { ActiveIndicatorDot(activeFlags[2]) }
            Spacer(Modifier.weight(0.06f))
            Box(Modifier.weight(0.19f), contentAlignment = Alignment.Center) { ActiveIndicatorDot(activeFlags[3]) }
            Box(Modifier.weight(0.20f), contentAlignment = Alignment.Center) { ActiveIndicatorDot(activeFlags[4]) }
        }
    }
}

@Composable
private fun ActiveIndicatorDot(active: Boolean) {
    if (!active) return
    Box(
        modifier = Modifier
            .size(3.5.dp)
            .clip(CircleShape)
            .background(Color(0xE0FFFFFF)),
    )
}

/** Invisible hit-target strip sitting strictly in front of Dock icons for click & grab handling. */
@Composable
internal fun HudDockTargets(
    leftAppLabel: String,
    rightAppLabel: String,
    onHome: () -> Unit,
    onLeftApp: () -> Unit,
    onRightApp: () -> Unit,
    onRecenter: () -> Unit,
    onExit: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        DockHitTarget(Modifier.weight(0.19f), DockItem.HOME.defaultLabel, onHome)
        DockHitTarget(Modifier.weight(0.17f), leftAppLabel, onLeftApp)
        DockHitTarget(Modifier.weight(0.17f), rightAppLabel, onRightApp)
        Spacer(Modifier.weight(0.06f))
        DockHitTarget(Modifier.weight(0.20f), DockItem.RECENTER.defaultLabel, onRecenter)
        DockHitTarget(Modifier.weight(0.21f), DockItem.EXIT.defaultLabel, onExit)
    }
}

@Composable
private fun DockHitTarget(modifier: Modifier, description: String, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .semantics { contentDescription = description }
            .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onClick),
    )
}

/** Minimalist floating status & toggle pill for real-time EnvironmentDepth floor scan. */
@Composable
internal fun FloorScanStatusPill(
    state: FloorScanUiState,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val dotColor = when (state.status) {
        FloorScanStatus.ACTIVE -> Color(0xFF4BE4FF)
        FloorScanStatus.NEEDS_PERMISSION -> Color(0xFFFFB74D)
        FloorScanStatus.PAUSED -> Color(0x88FFFFFF)
        FloorScanStatus.UNSUPPORTED -> Color(0xFFEF5350)
    }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .clip(shape)
                .background(Color(0xB8141B24))
                .border(0.5.dp, Color(0x28FFFFFF), shape)
                .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onClick)
                .padding(horizontal = 11.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = state.badgeLabel(),
                color = Color(0xECFFFFFF),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Lightweight frosted-glass Tooltip pill floating directly above the hovered Dock icon. */
@Composable
internal fun HudDockTooltip(label: String) {
    if (label.isBlank()) return
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(shape)
                .background(Color(0xC6181F28))
                .padding(horizontal = 12.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = Color(0xF5FFFFFF),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Generates clean macOS Squircle vector bitmaps for the 3D PBR Dock icons
 * (zero Emoji, restrained satin tonal palette, zero harsh white border).
 */
internal object DockIconRenderer {
    fun renderDockIcon(item: DockItem, active: Boolean, sizePx: Int = 256): Bitmap {
        val raw = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(raw)
        val (topColor, bottomColor) = when (item) {
            DockItem.HOME -> AndroidColor.rgb(72, 146, 228) to AndroidColor.rgb(36, 90, 170)
            DockItem.APP_LEFT, DockItem.APP_RIGHT -> if (active) {
                AndroidColor.rgb(64, 130, 194) to AndroidColor.rgb(38, 80, 130)
            } else {
                AndroidColor.rgb(60, 68, 82) to AndroidColor.rgb(40, 47, 58)
            }
            DockItem.RECENTER -> AndroidColor.rgb(80, 92, 108) to AndroidColor.rgb(50, 60, 72)
            DockItem.EXIT -> AndroidColor.rgb(88, 70, 78) to AndroidColor.rgb(58, 44, 50)
        }
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 0f, sizePx.toFloat(), topColor, bottomColor, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), bg)

        val w = sizePx.toFloat()
        val glyphAlpha = if ((item == DockItem.APP_LEFT || item == DockItem.APP_RIGHT) && !active) 150 else 245
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.argb(glyphAlpha, 255, 255, 255)
            style = Paint.Style.FILL
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.argb(glyphAlpha, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = w * 0.068f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        when (item) {
            DockItem.HOME -> {
                val cell = w * 0.19f
                val gap = w * 0.08f
                val start = (w - (cell * 2 + gap)) / 2f
                val r = w * 0.048f
                for (row in 0..1) for (col in 0..1) {
                    val left = start + col * (cell + gap)
                    val top = start + row * (cell + gap)
                    canvas.drawRoundRect(RectF(left, top, left + cell, top + cell), r, r, fillPaint)
                }
            }
            DockItem.APP_LEFT, DockItem.APP_RIGHT -> {
                val rect = RectF(w * 0.25f, w * 0.27f, w * 0.75f, w * 0.73f)
                canvas.drawRoundRect(rect, w * 0.08f, w * 0.08f, strokePaint)
                canvas.drawLine(w * 0.34f, w * 0.40f, w * 0.66f, w * 0.40f, strokePaint.apply { strokeWidth = w * 0.045f })
            }
            DockItem.RECENTER -> {
                val cx = w * 0.5f
                val cy = w * 0.5f
                canvas.drawCircle(cx, cy, w * 0.19f, strokePaint)
                canvas.drawCircle(cx, cy, w * 0.055f, fillPaint)
                canvas.drawLine(cx, w * 0.20f, cx, w * 0.30f, strokePaint)
                canvas.drawLine(cx, w * 0.70f, cx, w * 0.80f, strokePaint)
                canvas.drawLine(w * 0.20f, cy, w * 0.30f, cy, strokePaint)
                canvas.drawLine(w * 0.70f, cy, w * 0.80f, cy, strokePaint)
            }
            DockItem.EXIT -> {
                canvas.drawLine(w * 0.42f, w * 0.26f, w * 0.27f, w * 0.26f, strokePaint)
                canvas.drawLine(w * 0.27f, w * 0.26f, w * 0.27f, w * 0.74f, strokePaint)
                canvas.drawLine(w * 0.27f, w * 0.74f, w * 0.42f, w * 0.74f, strokePaint)
                canvas.drawLine(w * 0.45f, w * 0.50f, w * 0.76f, w * 0.50f, strokePaint)
                canvas.drawLine(w * 0.62f, w * 0.36f, w * 0.76f, w * 0.50f, strokePaint)
                canvas.drawLine(w * 0.76f, w * 0.50f, w * 0.62f, w * 0.64f, strokePaint)
            }
        }
        val squircle = SpatialIconLighting.renderDockSquircleBitmap(raw, sizePx)
        raw.recycle()
        return squircle
    }
}
