package com.omniquest.app.homescreen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.util.Log
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt

private val setStereoComposition by lazy {
    sequenceOf("horizonos.view.SurfaceViewExt", "metavr.view.SurfaceViewExt")
        .mapNotNull { name ->
            runCatching {
                Class.forName(name).getMethod("setStereoComposition", SurfaceView::class.java, Integer.TYPE)
            }.getOrNull()
        }
        .firstOrNull()
}

internal val homeLabelTypeface: Typeface by lazy {
    Typeface.create(Typeface.DEFAULT, 500, false)
}

/**
 * Compose 静止态与立体 SurfaceView 共享的唯一标签绘制公式，保证交接时 0px 错位。
 */
internal fun drawHomeAlignedLabel(
    canvas: Canvas,
    paint: Paint,
    text: String,
    centerX: Float,
    topY: Float,
    maxWidthPx: Float,
    lineHeightPx: Float,
    textSizePx: Float,
) {
    if (text.isEmpty() || maxWidthPx <= 0f) return
    paint.textSize = textSizePx
    val lineH = maxOf(lineHeightPx, textSizePx * 1.25f)
    val fm = paint.fontMetrics
    val textHeight = fm.descent - fm.ascent
    val verticalPad = ((lineH - textHeight) / 2f).coerceAtLeast(0f)
    val baselineY = topY + verticalPad - fm.ascent
    val advance = paint.measureText(text)
    val labelLeft = centerX - maxWidthPx / 2f
    val save = canvas.save()
    canvas.clipRect(labelLeft, topY - 4f, labelLeft + maxWidthPx, topY + lineH + 4f)
    canvas.drawText(
        text,
        centerX - minOf(advance, maxWidthPx) / 2f,
        baselineY,
        paint,
    )
    canvas.restoreToCount(save)
}

internal val supportsHomeStereoRetreat: Boolean
    get() = Build.VERSION.SDK_INT >= 31 && setStereoComposition != null

internal class HomeStereoTileRender {
    var cacheKey: Any? = null
    var icon: Bitmap? = null
    var foreground: Bitmap? = null
    var label: String = ""
    var centerX: Float = 0f
    var centerY: Float = 0f
    var iconSize: Float = 0f
    var cornerPercent: Int = 50
    var labelSizePx: Float = 14f
    var labelLineHeightPx: Float = 18f
    var labelBaselinePx: Float = 0f
    var labelBaselineFromIconBottomPx: Float = 0f
    var labelWidthPx: Float = 100f
    var labelGapPx: Float = 8f
    var disparityPx: Float = 0f
    var blurPx: Float = 0f
    var opacity: Float = 1f
    var scale: Float = 1f
}

internal class HomeStereoBatchState {
    var featherWidthPx: Float = 0f
    var verticalEdges: Boolean = false
    val tiles = ArrayList<HomeStereoTileRender>(28)
    var count: Int = 0

    fun reset(featherWidthPx: Float, verticalEdges: Boolean) {
        this.featherWidthPx = featherWidthPx
        this.verticalEdges = verticalEdges
        this.count = 0
    }

    fun nextTile(): HomeStereoTileRender {
        if (count >= tiles.size) {
            tiles.add(HomeStereoTileRender())
        }
        return tiles[count++]
    }
}

@Composable
internal fun HomeStereoBatchOverlay(
    modifier: Modifier,
    active: Boolean,
    animating: Boolean,
    renderKey: Any?,
    collectFrame: (width: Int, height: Int, out: HomeStereoBatchState) -> Unit,
    onReady: (Boolean) -> Unit,
) {
    if (Build.VERSION.SDK_INT < 31) return
    AndroidView(
        modifier = modifier,
        factory = { context ->
            StereoBatchSurfaceView(context, collectFrame, onReady).apply {
                updateState(active, animating, renderKey)
            }
        },
        update = {
            it.collector = collectFrame
            it.updateState(active, animating, renderKey)
        },
    )
}

@RequiresApi(31)
private class StereoBatchSurfaceView(
    context: Context,
    @Volatile var collector: (width: Int, height: Int, out: HomeStereoBatchState) -> Unit,
    private val onReady: (Boolean) -> Unit,
) : SurfaceView(context), SurfaceHolder.Callback, Choreographer.FrameCallback {
    private val batch = HomeStereoBatchState()
    private val tileCache = object : LinkedHashMap<Any, CachedTileNode>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Any, CachedTileNode>?): Boolean = size > 64
    }
    private val frameNodes = ArrayList<RenderNode?>(32)
    private val blurEffectCache = HashMap<Int, RenderEffect>(24)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = homeLabelTypeface
    }
    private val maskPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private val reusableBounds = RectF()
    private val reusablePath = Path()
    private val pathBounds = RectF()
    private var pathRadius = -1f
    private var featherMask: FeatherMask? = null
    private var stereo = false
    private var surfaceAlive = false
    private var active = false
    private var animating = false
    private var lastRenderKey: Any? = null
    private var ready = false
    private var scheduled = false
    private var pendingClear = false
    private val deferredClearCallback = Choreographer.FrameCallback {
        pendingClear = false
        if (!active && surfaceAlive) {
            clearSurface()
        }
    }

    init {
        // 保持位于透明 Activity 窗口下方：Compose 透明区域透出双目立体层，前景文件夹浮层与 Z 轴浮起图标稳居其上
        setZOrderOnTop(false)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        holder.addCallback(this)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isFocusable = false
        isClickable = false
    }

    // HomeScreenWindow 本身为透明窗口，跳过 SurfaceView 默认的 CLEAR 挖洞绘制，避免把 Compose 主屏幕和文件夹浮层擦除消失
    @Suppress("MissingSuperCall")
    override fun draw(canvas: Canvas) = Unit

    @Suppress("MissingSuperCall")
    override fun dispatchDraw(canvas: Canvas) = Unit

    fun updateState(isActive: Boolean, isAnimating: Boolean, renderKey: Any?) {
        val wasActive = active
        val wasAnimating = animating
        val keyChanged = lastRenderKey != renderKey
        active = isActive
        animating = isAnimating
        lastRenderKey = renderKey

        if (!active) {
            cancelFrame()
            if (ready) {
                ready = false
                onReady(false)
            }
            if (wasActive) {
                // 延后 1 帧清空 SurfaceView，等 Compose 恢复 alpha=1f 上屏后再清，消除翻页收尾闪烁
                scheduleDeferredClear()
            }
            return
        }

        cancelPendingClear()
        if (!surfaceAlive || !stereo) return

        if (animating) {
            // 动画期间由 Choreographer 单一驱动帧绘制，仅在刚进入动画态时补首帧，避免与 doFrame 同帧双绘
            if (!wasActive || !wasAnimating) {
                renderOnce()
            }
            scheduleNextFrame()
        } else {
            cancelFrame()
            if (!wasActive || wasAnimating || keyChanged || !ready) {
                renderOnce()
            }
        }
    }

    private fun scheduleDeferredClear() {
        if (surfaceAlive && !pendingClear) {
            pendingClear = true
            Choreographer.getInstance().postFrameCallback(deferredClearCallback)
        }
    }

    private fun cancelPendingClear() {
        if (pendingClear) {
            pendingClear = false
            Choreographer.getInstance().removeFrameCallback(deferredClearCallback)
        }
    }

    private fun clearSurface() {
        if (!surfaceAlive) return
        runCatching {
            val canvas = holder.lockHardwareCanvas() ?: return
            try {
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceAlive = true
        stereo = runCatching {
            val method = setStereoComposition ?: return
            method.invoke(null, this, 1)
            true
        }.onFailure { Log.w("QuestIconStereo", "Stereo composition unavailable", it) }.getOrDefault(false)
        if (active && stereo) {
            renderOnce()
            if (animating) scheduleNextFrame()
        } else {
            clearSurface()
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        if (active && stereo) {
            renderOnce()
            if (animating) scheduleNextFrame()
        } else {
            clearSurface()
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceAlive = false
        stereo = false
        cancelFrame()
        cancelPendingClear()
        tileCache.clear()
        if (ready) {
            ready = false
            onReady(false)
        }
    }

    override fun onDetachedFromWindow() {
        cancelFrame()
        cancelPendingClear()
        tileCache.clear()
        super.onDetachedFromWindow()
    }

    private fun scheduleNextFrame() {
        if (!scheduled && active && animating && surfaceAlive && stereo) {
            scheduled = true
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun cancelFrame() {
        if (scheduled) {
            scheduled = false
            Choreographer.getInstance().removeFrameCallback(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        scheduled = false
        if (!active || !animating || !surfaceAlive || !stereo) return
        renderOnce()
        scheduleNextFrame()
    }

    private fun blurEffectFor(blurPx: Float): RenderEffect? {
        val bucket = blurPx.roundToInt().coerceIn(0, 36)
        if (bucket <= 0) return null
        return blurEffectCache.getOrPut(bucket) {
            RenderEffect.createBlurEffect(bucket.toFloat(), bucket.toFloat(), Shader.TileMode.DECAL)
        }
    }

    private class CachedTileNode(val node: RenderNode) {
        var icon: Bitmap? = null
        var foreground: Bitmap? = null
        var label: String = ""
        var iconSize: Float = 0f
        var corner: Int = 0
        var labelSize: Float = 0f
        var labelLineHeight: Float = 0f
        var labelBaseline: Float = 0f
        var labelBaselineFromIconBottom: Float = 0f
        var labelWidth: Float = 0f
        var labelGap: Float = 0f
        var lastBlurBucket: Int = -1

        fun matches(tile: HomeStereoTileRender): Boolean =
            icon === tile.icon && foreground === tile.foreground && label == tile.label &&
                iconSize == tile.iconSize && corner == tile.cornerPercent && labelSize == tile.labelSizePx &&
                labelLineHeight == tile.labelLineHeightPx &&
                labelBaseline == tile.labelBaselinePx &&
                labelBaselineFromIconBottom == tile.labelBaselineFromIconBottomPx &&
                labelWidth == tile.labelWidthPx && labelGap == tile.labelGapPx

        fun recordMetadata(tile: HomeStereoTileRender) {
            icon = tile.icon
            foreground = tile.foreground
            label = tile.label
            iconSize = tile.iconSize
            corner = tile.cornerPercent
            labelSize = tile.labelSizePx
            labelLineHeight = tile.labelLineHeightPx
            labelBaseline = tile.labelBaselinePx
            labelBaselineFromIconBottom = tile.labelBaselineFromIconBottomPx
            labelWidth = tile.labelWidthPx
            labelGap = tile.labelGapPx
        }
    }

    private fun getOrRecordNode(t: HomeStereoTileRender): RenderNode {
        val key = t.cacheKey ?: t.icon!!
        val entry = tileCache.getOrPut(key) { CachedTileNode(RenderNode("StereoTile")) }
        val node = entry.node
        val pad = 48f
        val nodeW = (maxOf(t.iconSize, t.labelWidthPx) + pad * 2f).roundToInt().coerceAtLeast(1)
        val lineH = maxOf(t.labelLineHeightPx, t.labelSizePx * 1.25f)
        val labelBlockH = t.labelGapPx + lineH
        val nodeH = (t.iconSize + labelBlockH + pad * 2f).roundToInt().coerceAtLeast(1)
        node.setPosition(0, 0, nodeW, nodeH)
        node.alpha = t.opacity.coerceIn(0f, 1f)

        val localBlur = t.blurPx / t.scale.coerceAtLeast(0.4f)
        val blurBucket = localBlur.roundToInt().coerceIn(0, 36)
        if (entry.lastBlurBucket != blurBucket) {
            node.setRenderEffect(blurEffectFor(localBlur))
            entry.lastBlurBucket = blurBucket
        }

        if (!entry.matches(t) || !node.hasDisplayList()) {
            val rec = node.beginRecording(nodeW, nodeH)
            val cx = nodeW / 2f
            val iconCenterY = pad + t.iconSize / 2f
            reusableBounds.set(
                cx - t.iconSize / 2f,
                iconCenterY - t.iconSize / 2f,
                cx + t.iconSize / 2f,
                iconCenterY + t.iconSize / 2f,
            )
            val radius = t.iconSize * t.cornerPercent / 100f
            if (pathBounds != reusableBounds || pathRadius != radius) {
                pathBounds.set(reusableBounds)
                pathRadius = radius
                reusablePath.rewind()
                reusablePath.addRoundRect(reusableBounds, radius, radius, Path.Direction.CW)
            }

            val iconClip = rec.save()
            rec.clipPath(reusablePath)
            rec.drawBitmap(t.icon!!, null, reusableBounds, bitmapPaint)
            t.foreground?.let { rec.drawBitmap(it, null, reusableBounds, bitmapPaint) }
            rec.restoreToCount(iconClip)

            if (t.label.isNotEmpty()) {
                val labelTop = reusableBounds.bottom + t.labelGapPx
                drawHomeAlignedLabel(
                    canvas = rec,
                    paint = labelPaint,
                    text = t.label,
                    centerX = cx,
                    topY = labelTop,
                    maxWidthPx = t.labelWidthPx,
                    lineHeightPx = t.labelLineHeightPx,
                    textSizePx = t.labelSizePx,
                )
            }
            node.endRecording()
            entry.recordMetadata(t)
        }
        return node
    }

    private fun renderOnce() {
        val viewW = width
        val viewH = height
        if (!stereo || viewW <= 0 || viewH <= 0) return
        collector(viewW, viewH, batch)
        val posted = runCatching {
            val canvas = holder.lockHardwareCanvas() ?: return@runCatching false
            try {
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                val halfW = canvas.width / 2f
                val tileCount = batch.count

                while (frameNodes.size < tileCount) frameNodes.add(null)
                var drawnCount = 0
                for (i in 0 until tileCount) {
                    val t = batch.tiles[i]
                    val node = if (t.opacity <= 0.008f || t.icon == null) null else getOrRecordNode(t)
                    frameNodes[i] = node
                    if (node != null) drawnCount++
                }

                // Render left eye (eye=0, eyeSign=-0.5f) and right eye (eye=1, eyeSign=+0.5f) in one pass.
                val feather = batch.featherWidthPx
                val pad = 48f
                for (eye in 0..1) {
                    val eyeSign = if (eye == 0) -0.5f else 0.5f
                    val eyeSave = canvas.save()
                    canvas.clipRect(eye * halfW, 0f, (eye + 1) * halfW, canvas.height.toFloat())
                    canvas.translate(eye * halfW, 0f)
                    canvas.scale(halfW / viewW, canvas.height.toFloat() / viewH)

                    for (i in 0 until tileCount) {
                        val node = frameNodes[i] ?: continue
                        val t = batch.tiles[i]
                        val lineH = maxOf(t.labelLineHeightPx, t.labelSizePx * 1.25f)
                        val contentCenterY = pad + (t.iconSize + t.labelGapPx + lineH) / 2f
                        val drawLeft = t.centerX + t.disparityPx * eyeSign - node.width / 2f
                        val drawTop = t.centerY - (pad + t.iconSize / 2f)
                        val ts = canvas.save()
                        canvas.translate(drawLeft, drawTop)
                        canvas.scale(t.scale, t.scale, node.width / 2f, contentCenterY)
                        canvas.drawRenderNode(node)
                        canvas.restoreToCount(ts)
                    }

                    // Each eye is clipped to its own half of the cleared surface.
                    // Blending directly into that half avoids two full-eye offscreen layers.
                    if (feather > 0.5f) {
                        drawFeatherEdges(canvas, viewW.toFloat(), viewH.toFloat(), feather, batch.verticalEdges)
                    }
                    canvas.restoreToCount(eyeSave)
                }
                true
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
        }.onFailure { Log.w("QuestIconStereo", "Unable to post stereo batch frame", it) }.getOrDefault(false)

        if (posted && active) {
            if (!ready) {
                ready = true
                onReady(true)
            }
        } else if (!active && ready) {
            ready = false
            onReady(false)
        }
    }

    private class FeatherMask(val extent: Float, val width: Float, val vertical: Boolean) {
        val start = if (vertical) {
            LinearGradient(0f, 0f, 0f, width, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
        } else {
            LinearGradient(0f, 0f, width, 0f, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
        }
        val end = if (vertical) {
            LinearGradient(0f, extent - width, 0f, extent, Color.BLACK, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        } else {
            LinearGradient(extent - width, 0f, extent, 0f, Color.BLACK, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
    }

    private fun drawFeatherEdges(canvas: Canvas, w: Float, h: Float, feather: Float, vertical: Boolean) {
        val extent = if (vertical) h else w
        val clamped = feather.coerceAtMost(extent * 0.14f)
        if (clamped <= 0.5f) return
        val mask = featherMask?.takeIf { it.extent == extent && it.width == clamped && it.vertical == vertical }
            ?: FeatherMask(extent, clamped, vertical).also { featherMask = it }
        maskPaint.shader = mask.start
        if (vertical) canvas.drawRect(0f, 0f, w, clamped, maskPaint)
        else canvas.drawRect(0f, 0f, clamped, h, maskPaint)

        maskPaint.shader = mask.end
        if (vertical) canvas.drawRect(0f, h - clamped, w, h, maskPaint)
        else canvas.drawRect(w - clamped, 0f, w, h, maskPaint)
    }
}
