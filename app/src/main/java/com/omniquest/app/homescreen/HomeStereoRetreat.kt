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

internal val supportsHomeStereoRetreat: Boolean
    get() = Build.VERSION.SDK_INT >= 31 && setStereoComposition != null

internal class HomeStereoTileRender {
    var icon: Bitmap? = null
    var foreground: Bitmap? = null
    var label: String = ""
    var centerX: Float = 0f
    var centerY: Float = 0f
    var iconSize: Float = 0f
    var cornerPercent: Int = 50
    var labelSizePx: Float = 14f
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
    collectFrame: (width: Int, height: Int, out: HomeStereoBatchState) -> Unit,
    onReady: (Boolean) -> Unit,
) {
    if (Build.VERSION.SDK_INT < 31) return
    AndroidView(
        modifier = modifier,
        factory = { context -> StereoBatchSurfaceView(context, collectFrame, onReady) },
        update = { it.collector = collectFrame },
    )
}

@RequiresApi(31)
private class StereoBatchSurfaceView(
    context: Context,
    @Volatile var collector: (width: Int, height: Int, out: HomeStereoBatchState) -> Unit,
    private val onReady: (Boolean) -> Unit,
) : SurfaceView(context), SurfaceHolder.Callback, Choreographer.FrameCallback {
    private val batch = HomeStereoBatchState()
    private val nodePool = ArrayList<RenderNode>(28)
    private val recordedTiles = ArrayList<RecordedTile?>(28)
    private val lastBlurBucket = IntArray(32) { -1 }
    private val blurEffectCache = HashMap<Int, RenderEffect>(24)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val maskPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private val reusableBounds = RectF()
    private val reusablePath = Path()
    private val pathBounds = RectF()
    private var pathRadius = -1f
    private var featherMask: FeatherMask? = null
    private var stereo = false
    private var surfaceAlive = false
    private var ready = false
    private var scheduled = false

    init {
        setZOrderOnTop(true)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        holder.addCallback(this)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isFocusable = false
        isClickable = false
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceAlive = true
        stereo = runCatching {
            val method = setStereoComposition ?: return
            method.invoke(null, this, 1)
            true
        }.onFailure { Log.w("QuestIconStereo", "Stereo composition unavailable", it) }.getOrDefault(false)
        scheduleNextFrame()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (stereo && width > 0 && height > 0) {
            renderOnce()
            scheduleNextFrame()
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceAlive = false
        stereo = false
        cancelFrame()
        if (ready) {
            ready = false
            onReady(false)
        }
    }

    override fun onDetachedFromWindow() {
        cancelFrame()
        super.onDetachedFromWindow()
    }

    private fun scheduleNextFrame() {
        if (!scheduled && surfaceAlive && stereo) {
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
        if (!surfaceAlive || !stereo) return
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

    private fun ensureNode(index: Int): RenderNode {
        while (nodePool.size <= index) {
            nodePool.add(RenderNode("StereoTile${nodePool.size}"))
            recordedTiles.add(null)
        }
        return nodePool[index]
    }

    private class RecordedTile(tile: HomeStereoTileRender) {
        private val icon = tile.icon
        private val foreground = tile.foreground
        private val label = tile.label
        private val iconSize = tile.iconSize
        private val corner = tile.cornerPercent
        private val labelSize = tile.labelSizePx
        private val labelWidth = tile.labelWidthPx
        private val labelGap = tile.labelGapPx

        fun matches(tile: HomeStereoTileRender): Boolean =
            icon === tile.icon && foreground === tile.foreground && label == tile.label &&
                iconSize == tile.iconSize && corner == tile.cornerPercent && labelSize == tile.labelSizePx &&
                labelWidth == tile.labelWidthPx && labelGap == tile.labelGapPx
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

                // Keep static icon and label content in a display list across frames.
                for (i in 0 until tileCount) {
                    val t = batch.tiles[i]
                    if (t.opacity <= 0.008f || t.icon == null) continue
                    val pad = 48f
                    val nodeW = (maxOf(t.iconSize, t.labelWidthPx) + pad * 2f).roundToInt().coerceAtLeast(1)
                    val labelBlockH = t.labelGapPx + t.labelSizePx * 1.45f
                    val nodeH = (t.iconSize + labelBlockH + pad * 2f).roundToInt().coerceAtLeast(1)
                    val node = ensureNode(i)
                    node.setPosition(0, 0, nodeW, nodeH)
                    node.alpha = t.opacity.coerceIn(0f, 1f)
                    val localBlur = t.blurPx / t.scale
                    val blurBucket = localBlur.roundToInt().coerceIn(0, 36)
                    if (i >= lastBlurBucket.size || lastBlurBucket[i] != blurBucket) {
                        node.setRenderEffect(blurEffectFor(localBlur))
                        if (i < lastBlurBucket.size) lastBlurBucket[i] = blurBucket
                    }
                    if (recordedTiles[i]?.matches(t) == true) continue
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
                        labelPaint.textSize = t.labelSizePx
                        val advance = labelPaint.measureText(t.label)
                        val baselineOffset = -labelPaint.fontMetrics.ascent
                        val labelTop = reusableBounds.bottom + t.labelGapPx
                        val labelLeft = cx - t.labelWidthPx / 2f
                        rec.clipRect(labelLeft, labelTop, labelLeft + t.labelWidthPx, nodeH.toFloat())
                        rec.drawText(
                            t.label,
                            cx - minOf(advance, t.labelWidthPx) / 2f,
                            labelTop + baselineOffset,
                            labelPaint,
                        )
                    }
                    node.endRecording()
                    recordedTiles[i] = RecordedTile(t)
                }

                // Render left eye (eye=0, eyeSign=-0.5f) and right eye (eye=1, eyeSign=+0.5f) in one pass.
                val feather = batch.featherWidthPx
                for (eye in 0..1) {
                    val eyeSign = if (eye == 0) -0.5f else 0.5f
                    val eyeSave = canvas.save()
                    canvas.clipRect(eye * halfW, 0f, (eye + 1) * halfW, canvas.height.toFloat())
                    canvas.translate(eye * halfW, 0f)
                    canvas.scale(halfW / viewW, canvas.height.toFloat() / viewH)

                    for (i in 0 until tileCount) {
                        val t = batch.tiles[i]
                        if (t.opacity <= 0.008f || t.icon == null) continue
                        val node = nodePool[i]
                        val pad = 48f
                        val drawLeft = t.centerX + t.disparityPx * eyeSign - node.width / 2f
                        val drawTop = t.centerY - (pad + t.iconSize / 2f)
                        val ts = canvas.save()
                        canvas.translate(drawLeft, drawTop)
                        canvas.scale(t.scale, t.scale, node.width / 2f, pad + t.iconSize / 2f)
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
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
            true
        }.onFailure { Log.w("QuestIconStereo", "Unable to post stereo batch frame", it) }.getOrDefault(false)

        if (ready != posted) {
            ready = posted
            onReady(posted)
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
