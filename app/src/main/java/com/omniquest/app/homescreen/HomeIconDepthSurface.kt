package com.omniquest.app.homescreen

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Rect
import android.util.Log
import android.view.SurfaceControl
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

internal class IconLift(val progress: State<Float>, val lifted: Boolean)

private val restingIconLift = IconLift(mutableStateOf(0f), false)

@Composable
internal fun rememberIconLift(active: Boolean, dampingRatio: Float): IconLift {
    var animation by remember { mutableStateOf<Animatable<Float, AnimationVector1D>?>(null) }
    var lifted by remember { mutableStateOf(false) }
    if (active || animation != null) {
        LaunchedEffect(active, dampingRatio) {
            val lift = animation ?: Animatable(0f).also { animation = it }
            if (!active) delay(180)
            lifted = active
            lift.animateTo(if (active) 1f else 0f, spring(dampingRatio = dampingRatio, stiffness = 420f))
            if (!active) animation = null
        }
    }
    return animation?.let { IconLift(it.asState(), lifted) } ?: restingIconLift
}

@Composable
internal fun LayeredIcon(background: ImageBitmap, foreground: ImageBitmap?, shape: Shape, modifier: Modifier) {
    Box(modifier.clip(shape).drawWithCache {
        val images = listOfNotNull(background, foreground).map { image ->
            val scale = ContentScale.Fit.computeScaleFactor(Size(image.width.toFloat(), image.height.toFloat()), size)
            val width = (image.width * scale.scaleX).roundToInt()
            val height = (image.height * scale.scaleY).roundToInt()
            val offset = IntOffset(((size.width - width) / 2f).roundToInt(), ((size.height - height) / 2f).roundToInt())
            Triple(image, offset, IntSize(width, height))
        }
        onDrawBehind {
            for ((image, offset, dimensions) in images) {
                drawImage(image, dstOffset = offset, dstSize = dimensions, filterQuality = FilterQuality.High)
            }
        }
    })
}

@Composable
internal fun HomeIconDepthSurface(
    icon: ImageBitmap, lift: State<Float>, layered: Boolean, cornerPercent: Int, modifier: Modifier, onReady: (Boolean) -> Unit,
) {
    key(cornerPercent) {
        AndroidView(
            modifier = modifier,
            factory = { context -> IconDepthView(context, icon, layered, cornerPercent, onReady) },
            update = { it.setLift(lift.value) },
        )
    }
}

private class IconDepthView(
    context: Context,
    icon: ImageBitmap,
    private val layered: Boolean,
    private val cornerPercent: Int,
    onReady: (Boolean) -> Unit,
) : SurfaceView(context), SurfaceHolder.Callback {
    private val image = icon.asAndroidBitmap()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val ready = onReady
    private var depthControl: SurfaceControl? = null
    private var depthMethod: java.lang.reflect.Method? = null
    private var lastDepth: Int? = null
    private var lift = 0f

    fun setLift(value: Float) {
        lift = value
        val control = depthControl ?: return
        val operation = depthMethod ?: return
        val depth = (lift.coerceIn(0f, 1.08f) * (if (layered) 14f else 24f) * resources.displayMetrics.density).roundToInt()
        if (lastDepth == depth) return
        runCatching {
            SurfaceControl.Transaction().use { transaction ->
                operation.invoke(null, control, transaction, depth)
                transaction.apply()
            }
            lastDepth = depth
        }.onFailure {
            Log.i("QuestIconDepth", "Depth transaction failed", it)
            depthControl = null
            ready(false)
        }
    }

    init {
        setZOrderOnTop(true)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        holder.setFixedSize(HOME_ICON_TEXTURE_SIZE, HOME_ICON_TEXTURE_SIZE)
        holder.addCallback(this)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isFocusable = false
        isClickable = false
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val depthSet = runCatching {
            val control = SurfaceView::class.java.getMethod("getSurfaceControl").invoke(this) as SurfaceControl
            val operation = Class.forName("horizonos.view.SurfaceControlExt").getMethod(
                "setPoseZPixels", SurfaceControl::class.java, SurfaceControl.Transaction::class.java,
                Int::class.javaPrimitiveType,
            )
            depthControl = control
            depthMethod = operation
            setLift(lift)
            depthControl != null
        }.onFailure { Log.i("QuestIconDepth", "Depth unavailable", it) }.getOrDefault(false)

        if (!depthSet) {
            ready(false)
            return
        }
        val rendered = runCatching {
            val canvas = holder.lockCanvas() ?: return@runCatching false
            try {
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                val outline = android.graphics.Path().apply {
                    val radius = minOf(width, height) * cornerPercent / 100f
                    addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, android.graphics.Path.Direction.CW)
                }
                canvas.clipPath(outline)
                canvas.drawBitmap(image, null, Rect(0, 0, width, height), paint)
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
            true
        }.getOrDefault(false)
        Log.i("QuestIconDepth", "Depth transaction submitted; frame posted=$rendered")
        ready(rendered)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        depthControl = null
        lastDepth = null
    }
}
