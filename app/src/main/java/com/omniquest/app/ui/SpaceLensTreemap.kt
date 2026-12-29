package com.omniquest.app.ui

import com.omniquest.app.cleaner.StorageChild
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * 归一化后的圆形节点（圆心 cx, cy 与半径 r 均以容器宽/高像素或 dp 计），
 * 供 Space Lens 圆形气泡排布使用。
 */
internal data class CircleBubble(
    val node: StorageChild,
    val cx: Float,
    val cy: Float,
    val r: Float
)

/**
 * 紧凑无重叠圆形排布（Spiral Circle Packing）：
 * - 显示当前目录下的全部文件/文件夹（不再合并为「其余」）；
 * - 使用感知幂次缩放保证大小层级清晰（Download > Android > Oculus > ...），同时小目录也可点击；
 * - 统一缩放至刚好填满容器 `[0..width] x [0..height]` 并保持统一间距 `gap`。
 */
internal fun computeCirclePacking(
    nodes: List<StorageChild>,
    width: Float,
    height: Float,
    gap: Float = 6f
): List<CircleBubble> {
    if (nodes.isEmpty() || width <= 10f || height <= 10f) return emptyList()

    val sorted = nodes.sortedByDescending { it.sizeBytes }
    val rawTotal = sorted.sumOf { it.sizeBytes }

    val exponent = when {
        sorted.size <= 6 -> 0.28
        sorted.size <= 16 -> 0.22
        else -> 0.18
    }

    val radii = if (rawTotal <= 0L) {
        List(sorted.size) { 30f }
    } else {
        val transformed = sorted.map { node ->
            val v = node.sizeBytes.toDouble()
            if (v > 0.0) v.pow(exponent) else 0.0
        }
        val maxT = transformed.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
        val minRatio = when {
            sorted.size <= 10 -> 0.30
            sorted.size <= 22 -> 0.24
            else -> 0.20
        }
        transformed.map { t ->
            val normalized = max(t / maxT, minRatio)
            (normalized * 100.0).toFloat()
        }
    }

    // 初始阿基米德螺旋排布 + 碰撞推离，得到紧凑无重叠圆簇
    data class MutableCircle(var x: Float, var y: Float, val r: Float)

    val placed = mutableListOf<MutableCircle>()
    val pad = max(gap, 2f)

    for (i in sorted.indices) {
        val r = radii[i]
        if (i == 0) {
            placed += MutableCircle(0f, 0f, r)
            continue
        }
        var bestX = 0f
        var bestY = 0f
        var bestDist = Float.MAX_VALUE
        var found = false

        val angleStep = 0.28f
        val startR = placed[0].r + r + pad
        var t = 0f
        while (t < 80f) {
            val spiralR = startR * 0.25f + t * 5.8f
            val x = spiralR * cos(t)
            val y = spiralR * sin(t)
            var collides = false
            for (p in placed) {
                val minDist = p.r + r + pad
                if (hypot((x - p.x).toDouble(), (y - p.y).toDouble()) < minDist) {
                    collides = true
                    break
                }
            }
            if (!collides) {
                val d = hypot(x.toDouble(), y.toDouble()).toFloat()
                if (d < bestDist) {
                    bestDist = d
                    bestX = x
                    bestY = y
                    found = true
                }
                if (t > 12f) break
            }
            t += angleStep
        }
        if (!found) {
            bestX = (placed.maxOf { it.x + it.r }) + r + pad
            bestY = 0f
        }
        placed += MutableCircle(bestX, bestY, r)
    }

    // 轻微向心松弛，让圆簇更紧凑圆润
    repeat(10) {
        for (i in 1 until placed.size) {
            val c = placed[i]
            val targetX = c.x * 0.94f
            val targetY = c.y * 0.94f
            var ok = true
            for (j in placed.indices) {
                if (i == j) continue
                val o = placed[j]
                val minDist = o.r + c.r + pad
                if (hypot((targetX - o.x).toDouble(), (targetY - o.y).toDouble()) < minDist) {
                    ok = false
                    break
                }
            }
            if (ok) {
                c.x = targetX
                c.y = targetY
            }
        }
    }

    // 计算包围盒并等比缩放到容器内居中
    val minX = placed.minOf { it.x - it.r }
    val maxX = placed.maxOf { it.x + it.r }
    val minY = placed.minOf { it.y - it.r }
    val maxY = placed.maxOf { it.y + it.r }
    val bw = (maxX - minX).coerceAtLeast(1f)
    val bh = (maxY - minY).coerceAtLeast(1f)
    val scale = min((width - gap * 2f) / bw, (height - gap * 2f) / bh)
    val offsetX = (width - bw * scale) / 2f - minX * scale
    val offsetY = (height - bh * scale) / 2f - minY * scale

    return sorted.mapIndexed { idx, node ->
        val c = placed[idx]
        CircleBubble(
            node = node,
            cx = c.x * scale + offsetX,
            cy = c.y * scale + offsetY,
            r = (c.r * scale).coerceAtLeast(10f)
        )
    }
}
