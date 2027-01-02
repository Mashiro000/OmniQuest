package com.omniquest.app.homescreen

import com.omniquest.core.model.SpatialAppContract as Spatial

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.icu.text.BreakIterator
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerScope
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LaptopMac
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.omniquest.app.R
import com.omniquest.app.homescreen.HomeMenuOption.*
import dev.questui.QuestOrnamentToolbar
import dev.questui.QuestSlider
import dev.chrisbanes.haze.hazeSource
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Collator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private data class HomeIconReturn(
    val item: HomeGridItem,
    val centerInWindow: Offset,
    val folderDrop: HomeFolderDrop? = null,
)

private class HomeFolderDrop(
    val target: HomeGridItem,
    val incoming: LaunchableApp,
    val centerOffset: Offset,
    val scale: Float,
) {
    val progress = Animatable(0f)
    var saved = false
}

private const val HOME_MIDDLE_ROW_EXTRA_TRAVEL = .85f
private const val OMNI_TOOL_CATEGORY = "com.omniquest.intent.category.TOOL"
private const val QUEST_VR_CATEGORY = "com.oculus.intent.category.VR"
internal const val HOME_ICON_TEXTURE_SIZE = 256
private val shellPackages = setOf("com.oculus.vrshell", "com.oculus.systemux", "com.android.systemui")

// Some Horizon utilities are updated through the store and lack the Android system flag.
private val horizonUtilities = setOf(
    "com.oculus.accountscenter", "com.oculus.helpcenter", "com.oculus.vrprivacycheckup",
    "com.meta.handseducationmodule",
)

internal const val PHONE_MIRROR_TILE = "OMNILINK_PHONE_MIRROR"
internal const val MAC_DESKTOP_TILE = "OMNILINK_MAC_DESKTOP"
internal const val MAC_APP_TILE = "OMNILINK_MAC_APP"

internal data class LaunchableApp(
    val label: String,
    val icon: ImageBitmap,
    val iconLayers: AppIconLayers?,
    val component: ComponentName,
    val immersive: Boolean,
    val isSystem: Boolean,
    val fallbackInitialIcon: ImageBitmap? = null,
    val shortLabel: String = label.firstHomeLabelCharacters(),
    val onLaunch: ((Context) -> Unit)? = null,
    val iconCornerPercent: Int? = null,
    val isExternalTool: Boolean = false,
) {
    fun launch(context: Context) {
        if (onLaunch != null) {
            onLaunch.invoke(context)
            return
        }
        if (component.className == PHONE_MIRROR_TILE) {
            com.omniquest.app.OmniContainer.get(context).phoneCast.openFullMirrorWindow(context)
            return
        }
        if (component.className == "OMNILINK_PHONE_APP") {
            com.omniquest.app.OmniContainer.get(context).phoneCast.openPhoneAppWindow(
                com.omniquest.app.phonecast.PhoneAppInfo(component.packageName, label),
                context
            )
            return
        }
        if (component.packageName == ANDROID_SETTINGS_PACKAGE) {
            if (openAndroidSettingsDetails(context)) return
            throw ActivityNotFoundException("Android Settings app info is unavailable")
        }
        val category = when {
            isExternalTool -> OMNI_TOOL_CATEGORY
            immersive -> QUEST_VR_CATEGORY
            else -> Intent.CATEGORY_LAUNCHER
        }
        context.startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(category)
                .setComponent(component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
        )
    }
}

internal data class AppIconLayers(val background: ImageBitmap, val foreground: ImageBitmap)

private fun AppIconLayers.flatten(): ImageBitmap {
    val dimension = HOME_ICON_TEXTURE_SIZE
    val bitmap = Bitmap.createBitmap(dimension, dimension, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    for (layer in listOf(background, foreground)) {
        val scale = dimension.toFloat() / maxOf(layer.width, layer.height)
        val insetX = (dimension - layer.width * scale) / 2f
        val insetY = (dimension - layer.height * scale) / 2f
        val bounds = RectF(insetX, insetY, dimension - insetX, dimension - insetY)
        canvas.drawBitmap(layer.asAndroidBitmap(), null, bounds, paint)
    }
    return bitmap.asImageBitmap()
}

private fun decodePhoneIcon(path: String): ImageBitmap? =
    if (path.isBlank()) null else runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()


private fun Drawable.rasterIconLayer(inset: Int = -HOME_ICON_TEXTURE_SIZE / 4): ImageBitmap {
    val bitmap = Bitmap.createBitmap(HOME_ICON_TEXTURE_SIZE, HOME_ICON_TEXTURE_SIZE, Bitmap.Config.ARGB_8888)
    val original = copyBounds()
    try {
        // Adaptive icon layers extend outside the visible mask by default.
        setBounds(inset, inset, HOME_ICON_TEXTURE_SIZE - inset, HOME_ICON_TEXTURE_SIZE - inset)
        if (this is BitmapDrawable) setFilterBitmap(true)
        draw(Canvas(bitmap))
    } finally {
        bounds = original
    }
    return bitmap.asImageBitmap()
}

private fun Bitmap.visibleBounds(): Rect? {
    val pixels = IntArray(width * height)
    getPixels(pixels, 0, width, 0, 0, width, height)
    var left = width
    var top = height
    var right = 0
    var bottom = 0
    for (y in 0 until height) {
        for (x in 0 until width) {
            if (pixels[y * width + x] ushr 24 < 32) continue
            left = minOf(left, x)
            top = minOf(top, y)
            right = maxOf(right, x + 1)
            bottom = maxOf(bottom, y + 1)
        }
    }
    return if (left < right && top < bottom) Rect(left, top, right, bottom) else null
}

private fun Bitmap.fullLegacyIcon(): ImageBitmap {
    val dimension = HOME_ICON_TEXTURE_SIZE
    val source = this
    val bounds = source.visibleBounds() ?: return source.asImageBitmap()
    val width = bounds.width()
    val height = bounds.height()
    // Only trim excessive transparent padding when the visible artwork is crisp enough;
    // over-zooming small icons makes them blurry.
    if (minOf(width, height) < dimension * .42f || maxOf(width, height) >= dimension * .88f) {
        return source.asImageBitmap()
    }
    val scale = dimension.toFloat() / maxOf(width, height)
    val halfWidth = width * scale / 2f
    val halfHeight = height * scale / 2f
    val center = dimension / 2f
    val output = Bitmap.createBitmap(dimension, dimension, Bitmap.Config.ARGB_8888)
    Canvas(output).drawBitmap(
        source, bounds,
        RectF(center - halfWidth, center - halfHeight, center + halfWidth, center + halfHeight),
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
    )
    return output.asImageBitmap()
}

internal data class HomeIconArtwork(
    val image: ImageBitmap,
    val layers: AppIconLayers? = null,
    val fallbackInitial: ImageBitmap? = null,
)

private fun Drawable.squareArtwork(): Bitmap {
    val dimension = HOME_ICON_TEXTURE_SIZE
    val bitmap = Bitmap.createBitmap(dimension, dimension, Bitmap.Config.ARGB_8888)
    val previous = copyBounds()
    val sourceWidth = intrinsicWidth.coerceAtLeast(1)
    val sourceHeight = intrinsicHeight.coerceAtLeast(1)
    val scale = dimension.toFloat() / minOf(sourceWidth, sourceHeight)
    val width = (sourceWidth * scale).toInt()
    val height = (sourceHeight * scale).toInt()
    val left = (dimension - width) / 2
    val top = (dimension - height) / 2
    try {
        if (this is BitmapDrawable) setFilterBitmap(true)
        setBounds(left, top, left + width, top + height)
        draw(Canvas(bitmap))
    } finally {
        bounds = previous
    }
    return bitmap
}

private fun Bitmap.hasVisibleArtwork(): Boolean {
    var visible = 0
    var darkest = 255
    var brightest = 0
    var transparent = false
    for (y in 4 until height step 8) {
        for (x in 4 until width step 8) {
            val pixel = getPixel(x, y)
            if (pixel ushr 24 < 32) {
                transparent = true
                continue
            }
            val brightness = maxOf(pixel shr 16 and 255, pixel shr 8 and 255, pixel and 255)
            darkest = minOf(darkest, brightness)
            brightest = maxOf(brightest, brightness)
            visible++
        }
    }
    return visible >= 8 && (brightest - darkest >= 8 || (transparent && brightest > 0))
}

// Grayscale fingerprint of the stock Unity Android launcher icon (16 x 16).
private val unityPlaceholder = android.util.Base64.decode(
    "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAQEAAAAAAAAAAAAAAAADLlVVLgMAAAAAAAAAAAEaeNmVldl3GgEAAAAAAAAUsPSYHR2Y86sSAAAAAAAAHcvlxV5dwNe5GgAAAAAAAB3HeZHc1IZutBoAAAAAAAAdwUgLnpQKQq8aAAAAAAAAEV9EEZSLED9VEAAAAAAAAANYx6K4rJO0UAIAAAAAAAAAB0Cm3M2XOwcAAAAAAAAAAAAAEVZRDwAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA==",
    android.util.Base64.DEFAULT,
)

private fun Bitmap.isUnityPlaceholder(): Boolean {
    val sample = Bitmap.createScaledBitmap(this, 16, 16, true)
    var error = 0
    var matchingBrightPixels = 0
    for (index in unityPlaceholder.indices) {
        val pixel = sample.getPixel(index % 16, index / 16)
        val luma = ((pixel shr 16 and 255) * 30 + (pixel shr 8 and 255) * 59 + (pixel and 255) * 11) / 100
        val expected = unityPlaceholder[index].toInt() and 255
        error += kotlin.math.abs(luma - expected)
        if (expected > 100 && luma > 90) matchingBrightPixels++
    }
    return error <= unityPlaceholder.size * 9 && matchingBrightPixels >= 34
}

private fun loadHomeArtwork(
    resolve: android.content.pm.ResolveInfo,
    manager: android.content.pm.PackageManager,
    label: String,
    immersive: Boolean,
    systemApp: Boolean,
    otherLaunchers: List<android.content.pm.ResolveInfo>,
    fallbackCover: () -> HomeIconArtwork?,
): HomeIconArtwork {
    val info = resolve.activityInfo
    val resources = runCatching { manager.getResourcesForApplication(info.applicationInfo) }.getOrNull()
    fun resource(id: Int): Drawable? {
        if (id == 0 || resources == null) return null
        // Query default resolution first so mipmap-anydpi-v26 AdaptiveIconDrawable / VectorDrawable
        // is NEVER bypassed by a flat mipmap-xxxhdpi PNG!
        val primary = runCatching { resources.getDrawable(id, null) }.getOrNull()
        if (primary is AdaptiveIconDrawable) return primary
        val highDpi = runCatching { resources.getDrawableForDensity(id, DisplayMetrics.DENSITY_XXXHIGH, null) }.getOrNull()
        if (highDpi is AdaptiveIconDrawable) return highDpi
        if (primary == null) return highDpi
        if (highDpi == null) return primary
        val primaryArea = primary.intrinsicWidth.toLong() * primary.intrinsicHeight.toLong()
        val highArea = highDpi.intrinsicWidth.toLong() * highDpi.intrinsicHeight.toLong()
        return if (highArea > primaryArea) highDpi else primary
    }

    fun namedResource(name: String, type: String): Drawable? =
        resource(resources?.getIdentifier(name, type, info.packageName) ?: 0)

    fun layeredArtwork(back: ImageBitmap, front: ImageBitmap): HomeIconArtwork {
        val layers = AppIconLayers(back, front)
        return HomeIconArtwork(layers.flatten(), layers)
    }

    fun systemIconLayers(background: Drawable, foreground: Drawable, foregroundRatio: Float): HomeIconArtwork? {
        val size = HOME_ICON_TEXTURE_SIZE
        val sourceInset = (size * (1f - foregroundRatio) / 2f).toInt()
        val foregroundTexture = foreground.rasterIconLayer(inset = sourceInset)
        val bitmap = foregroundTexture.asAndroidBitmap()
        val bounds = bitmap.visibleBounds() ?: return null
        val extent = maxOf(bounds.width(), bounds.height())
        // An opaque cover is already a complete icon and cannot be lifted as a glyph.
        if (extent >= size * .9f &&
            listOf(size / 8, size * 7 / 8).all { x ->
                listOf(size / 8, size * 7 / 8).all { y -> bitmap.getPixel(x, y) ushr 24 >= 224 }
            }
        ) return null
        val maxGlyphExtent = size * .54f
        val front = if (extent > maxGlyphExtent) {
            val adjustedRatio = foregroundRatio * maxGlyphExtent / extent
            foreground.rasterIconLayer(inset = (size * (1f - adjustedRatio) / 2f).toInt())
        } else foregroundTexture
        return layeredArtwork(background.rasterIconLayer(inset = 0), front)
    }

    if (info.packageName == "com.oculus.store") {
        // The adaptive foreground already contains orange artwork. Use the APK's
        // standalone bag vector so only the bag can leave the background.
        val background = namedResource("store_gradient", "drawable")
        val foreground = namedResource("store_icon", "drawable")
        if (background != null && foreground != null) {
            return layeredArtwork(background.rasterIconLayer(inset = 0), foreground.rasterIconLayer(inset = 0))
        }
    }

    if (info.packageName == "com.oculus.helpcenter") {
        // The APK's splash icon uses a 48 dp background and a 24 dp glyph.
        val background = namedResource("help_center_gradient", "drawable")
        val foreground = namedResource("help_center_icon", "drawable")
        if (background != null && foreground != null) {
            return layeredArtwork(
                background.rasterIconLayer(inset = 0),
                foreground.rasterIconLayer(inset = HOME_ICON_TEXTURE_SIZE / 4),
            )
        }
    }

    val defaultIconState = manager.defaultActivityIcon.constantState
    val candidates = sequence<Drawable?> {
        // ResolveInfo.loadIcon may silently return Android's default app icon.
        if (info.packageName == "com.oculus.store") yield(namedResource("ic_launcher", "mipmap"))
        yield(resource(resolve.iconResource))
        yield(resource(info.icon))
        yield(resource(info.applicationInfo.icon))
        yield(
            runCatching { manager.getApplicationIcon(info.applicationInfo) }.getOrNull()
                ?.takeUnless { it.constantState == defaultIconState },
        )
        yield(
            runCatching { resolve.loadIcon(manager) }.getOrNull()
                ?.takeUnless { it.constantState == defaultIconState },
        )
        yield(namedResource("ic_launcher", "mipmap"))
        yield(namedResource("ic_launcher_round", "mipmap"))
        for (other in otherLaunchers) {
            yield(resource(other.iconResource))
            yield(resource(other.activityInfo.icon))
            yield(resource(other.activityInfo.banner))
            yield(resource(other.activityInfo.logo))
        }
        if (immersive) {
            yield(namedResource("app_icon", "mipmap"))
            yield(namedResource("icon", "drawable"))
            yield(namedResource("app_banner", "drawable"))
            yield(namedResource("launcher_banner", "drawable"))
        }
        yield(resource(info.banner))
        yield(resource(info.applicationInfo.banner))
        yield(resource(info.logo))
        yield(resource(info.applicationInfo.logo))
    }
    var firstFlatIcon: HomeIconArtwork? = null
    for (drawable in candidates.filterNotNull()) {
        if (drawable.constantState == defaultIconState) continue
        if (firstFlatIcon != null && drawable !is AdaptiveIconDrawable &&
            !(systemApp && drawable is LayerDrawable)) continue
        val bitmap = drawable.squareArtwork()
        if (!bitmap.hasVisibleArtwork() ||
            bitmap.isUnityPlaceholder() || bitmap.matchesStockEngineArtwork()) continue
        if (systemApp && drawable is LayerDrawable && drawable.numberOfLayers == 2) {
            val foregroundWidth = drawable.getLayerWidth(1)
            val backgroundWidth = drawable.getLayerWidth(0)
            val ratio = if (foregroundWidth > 0 && backgroundWidth > 0) {
                (foregroundWidth.toFloat() / backgroundWidth).coerceIn(.1f, 1f)
            } else 1f
            systemIconLayers(drawable.getDrawable(0), drawable.getDrawable(1), ratio)?.let { return it }
        }
        if (drawable is AdaptiveIconDrawable) {
            val background = drawable.background
            val foreground = drawable.foreground
            if (background != null && foreground != null) {
                val fgZero = foreground.rasterIconLayer(inset = 0).asAndroidBitmap()
                if (fgZero.isUnityPlaceholder() || fgZero.matchesStockEngineArtwork()) continue
                if (info.packageName == "com.oculus.store") return HomeIconArtwork(bitmap.asImageBitmap())
                if (systemApp) {
                    systemIconLayers(background, foreground, foregroundRatio = 1f)?.let { return it }
                }
                val front = foreground.rasterIconLayer()
                val frontBmp = front.asAndroidBitmap()
                if (frontBmp.isUnityPlaceholder() || frontBmp.matchesStockEngineArtwork()) continue
                return HomeIconArtwork(bitmap.asImageBitmap(), AppIconLayers(background.rasterIconLayer(), front))
            }
        }
        if (firstFlatIcon == null) {
            firstFlatIcon = HomeIconArtwork(if (systemApp) bitmap.asImageBitmap() else bitmap.fullLegacyIcon())
        }
    }
    firstFlatIcon?.let { return it }
    fallbackCover()?.let { return it }

    // Never allow a transparent icon: build both a guaranteed opaque Android default
    // and a clean initial-letter fallback so the Settings toggle switches instantly.
    val initialFallback = createInitialIcon(label)
    val androidDefault = manager.defaultActivityIcon
    val defaultBitmap = androidDefault.squareArtwork()
    val safeDefault = if (defaultBitmap.hasVisibleArtwork()) {
        if (androidDefault is AdaptiveIconDrawable) {
            val bg = androidDefault.background
            val fg = androidDefault.foreground
            if (bg != null && fg != null) {
                HomeIconArtwork(defaultBitmap.asImageBitmap(), AppIconLayers(bg.rasterIconLayer(), fg.rasterIconLayer()), initialFallback)
            } else HomeIconArtwork(defaultBitmap.asImageBitmap(), null, initialFallback)
        } else HomeIconArtwork(defaultBitmap.asImageBitmap(), null, initialFallback)
    } else {
        HomeIconArtwork(createAndroidBadgeFallback(), null, initialFallback)
    }
    return safeDefault
}

private fun createInitialIcon(label: String): ImageBitmap {
    val size = HOME_ICON_TEXTURE_SIZE
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val hue = (label.hashCode().toUInt() % 360u).toFloat()
    val topColor = android.graphics.Color.HSVToColor(floatArrayOf(hue, .46f, .62f))
    val bottomColor = android.graphics.Color.HSVToColor(floatArrayOf((hue + 18f) % 360f, .54f, .38f))
    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = android.graphics.LinearGradient(0f, 0f, 0f, size.toFloat(), topColor, bottomColor, android.graphics.Shader.TileMode.CLAMP)
    }
    canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bgPaint)
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = size * .46f
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    val initial = label.trim().take(1).uppercase().ifEmpty { "?" }
    canvas.drawText(initial, size / 2f, size / 2f - (textPaint.ascent() + textPaint.descent()) / 2f, textPaint)
    return bitmap.asImageBitmap()
}

private fun createAndroidBadgeFallback(): ImageBitmap {
    val size = HOME_ICON_TEXTURE_SIZE
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = android.graphics.LinearGradient(
            0f, 0f, 0f, size.toFloat(),
            android.graphics.Color.rgb(61, 220, 132),
            android.graphics.Color.rgb(34, 158, 92),
            android.graphics.Shader.TileMode.CLAMP,
        )
    }
    canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bgPaint)
    val white = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.FILL
    }
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = size * .045f
        strokeCap = Paint.Cap.ROUND
    }
    // Simple Android robot head silhouette
    val headRect = RectF(size * .25f, size * .36f, size * .75f, size * .86f)
    canvas.drawArc(headRect, 180f, 180f, true, white)
    canvas.drawLine(size * .36f, size * .40f, size * .29f, size * .27f, stroke)
    canvas.drawLine(size * .64f, size * .40f, size * .71f, size * .27f, stroke)
    val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(34, 158, 92) }
    canvas.drawCircle(size * .40f, size * .52f, size * .034f, eyePaint)
    canvas.drawCircle(size * .60f, size * .52f, size * .034f, eyePaint)
    return bitmap.asImageBitmap()
}

private fun loadBundledStoreArtwork(context: Context, packageName: String): HomeIconArtwork? {
    fun decode(name: String): ImageBitmap? = runCatching {
        context.assets.open("store_artwork/$packageName/$name.png").use {
            BitmapFactory.decodeStream(it)?.asImageBitmap()
        }
    }.getOrNull()

    val icon = decode("icon") ?: return null
    val foreground = decode("foreground")
    val background = decode("background")
    val layers = if (foreground != null && background != null) AppIconLayers(background, foreground) else null
    android.util.Log.d("QuestStoreArtwork", "Loaded bundled ${if (layers == null) "cover" else "spatial layers"} for $packageName")
    return HomeIconArtwork(icon, layers)
}

private fun loadPublicStoreCover(context: Context, packageName: String): HomeIconArtwork? = runCatching {
    context.assets.open("store_artwork/catalog/$packageName.webp").use { stream ->
        BitmapFactory.decodeStream(stream)?.let { HomeIconArtwork(it.asImageBitmap()) }
    }
}.getOrNull()

private enum class HomeFilter(val icon: Int) {
    ALL(R.drawable.home_tab_all),
    IMMERSIVE(R.drawable.home_tab_immersive),
    ANDROID(R.drawable.home_tab_android),
    QUEST(R.drawable.home_tab_system),
    PHONE(R.drawable.home_tab_phone),
    MAC(R.drawable.home_tab_mac),
    TOOLS(0),
}

private data class PendingAppEntry(
    val result: android.content.pm.ResolveInfo,
    val packageName: String,
    val activityName: String,
    val label: String,
    val immersive: Boolean,
    val systemApp: Boolean,
    val externalTool: Boolean,
    val alternateLaunchers: List<android.content.pm.ResolveInfo>,
)

@Suppress("DEPRECATION")
private fun collectPendingApps(context: Context, toolsOnly: Boolean): List<PendingAppEntry> {
    val manager = context.packageManager
    val seen = hashSetOf<String>()
    val pending = ArrayList<PendingAppEntry>(64)
    val categories = if (toolsOnly) listOf(OMNI_TOOL_CATEGORY) else listOf(OMNI_TOOL_CATEGORY, QUEST_VR_CATEGORY, Intent.CATEGORY_LAUNCHER)
    val launchers = categories
        .associateWith { category ->
            manager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
        }
    val launchersByPackage = launchers.values.flatten().filter { it.activityInfo?.exported == true }
        .groupBy { it.activityInfo.packageName }
    launchers.forEach { (category, results) ->
        val immersive = category == QUEST_VR_CATEGORY
        val externalTool = category == OMNI_TOOL_CATEGORY
        for (result in results) {
            val info = result.activityInfo ?: continue
            if (externalTool && (!info.exported || info.packageName == context.packageName ||
                    info.permission?.let { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED } == true)
            ) continue
            val isAndroidSettings = info.packageName == ANDROID_SETTINGS_PACKAGE
            // Its launcher Activity is private on Horizon OS. The app-info intent is public.
            if ((!info.exported && !isAndroidSettings) || !info.enabled || !info.applicationInfo.enabled ||
                info.packageName in shellPackages || !seen.add(info.packageName)) continue
            val rawAppLabel = runCatching { manager.getApplicationLabel(info.applicationInfo).toString().trim() }
                .getOrNull().orEmpty()
            val rawActivityLabel = runCatching { result.loadLabel(manager).toString().trim() }
                .getOrNull().orEmpty()
            val launcherActivityLabel = launchersByPackage[info.packageName].orEmpty()
                .firstOrNull { it !== result }
                ?.let { runCatching { it.loadLabel(manager).toString().trim() }.getOrNull() }
                .orEmpty()
            fun String.isHumanLabel(): Boolean =
                isNotBlank() && this != info.packageName && !contains('.') && !endsWith("Activity")
            val applicationLabel = when {
                rawAppLabel.isHumanLabel() -> rawAppLabel
                launcherActivityLabel.isHumanLabel() -> launcherActivityLabel
                rawActivityLabel.isHumanLabel() -> rawActivityLabel
                rawAppLabel.isNotBlank() -> rawAppLabel
                rawActivityLabel.isNotBlank() -> rawActivityLabel
                else -> info.packageName
            }
            val label = if (isAndroidSettings && !applicationLabel.startsWith("Android", ignoreCase = true)) {
                "Android · $applicationLabel"
            } else applicationLabel
            val systemApp = info.packageName in horizonUtilities ||
                (info.applicationInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
            val alternateLaunchers = launchersByPackage[info.packageName].orEmpty().filter { it !== result }
            pending += PendingAppEntry(
                result = result,
                packageName = info.packageName,
                activityName = info.name,
                label = label,
                immersive = immersive,
                systemApp = systemApp,
                externalTool = externalTool,
                alternateLaunchers = alternateLaunchers,
            )
        }
    }
    return pending
}

private fun resolvePendingApp(
    context: Context,
    manager: PackageManager,
    entry: PendingAppEntry,
    versionMap: Map<String, String>,
): LaunchableApp {
    val pkg = entry.packageName
    val fingerprint = "${versionMap[pkg] ?: "0"}_${if (entry.immersive) 1 else 0}_${if (entry.systemApp) 1 else 0}_${entry.label.take(2)}"
    val cached = HomeIconDiskCache.get(context, pkg, fingerprint)
    val resolvedArtwork = if (cached != null) {
        cached
    } else {
        val artwork = loadBundledStoreArtwork(context, pkg)
            ?: if (entry.immersive && !entry.systemApp) loadPublicStoreCover(context, pkg) else null
        (artwork ?: loadHomeArtwork(
            entry.result, manager, entry.label, entry.immersive, entry.systemApp, entry.alternateLaunchers
        ) {
            loadPublicStoreCover(context, pkg)
        }).also { HomeIconDiskCache.put(context, pkg, fingerprint, it) }
    }
    return LaunchableApp(
        entry.label,
        resolvedArtwork.image,
        resolvedArtwork.layers,
        ComponentName(pkg, entry.activityName),
        entry.immersive,
        entry.systemApp,
        resolvedArtwork.fallbackInitial,
        isExternalTool = entry.externalTool,
    )
}

@Suppress("DEPRECATION")
private fun buildPackageVersionMap(manager: PackageManager): Map<String, String> = runCatching {
    manager.getInstalledPackages(0).associate { pi ->
        val ver = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode else pi.versionCode.toLong()
        pi.packageName to "${pi.lastUpdateTime}_$ver"
    }
}.getOrDefault(emptyMap())

internal suspend fun loadInstalledAppsFast(context: Context, toolsOnly: Boolean = false): List<LaunchableApp> =
    withContext(Dispatchers.IO) {
        val manager = context.packageManager
        val pending = collectPendingApps(context, toolsOnly)
        if (pending.isEmpty()) return@withContext emptyList()
        val versionMap = buildPackageVersionMap(manager)
        val pool = Dispatchers.IO.limitedParallelism(6)
        val resolved = coroutineScope {
            pending.map { entry ->
                async(pool) { resolvePendingApp(context, manager, entry, versionMap) }
            }.awaitAll()
        }
        val collator = Collator.getInstance()
        resolved.sortedWith { a, b -> collator.compare(a.label, b.label) }
    }

@Suppress("DEPRECATION")
internal fun installedApps(context: Context, toolsOnly: Boolean = false): List<LaunchableApp> {
    val manager = context.packageManager
    val pending = collectPendingApps(context, toolsOnly)
    if (pending.isEmpty()) return emptyList()
    val versionMap = buildPackageVersionMap(manager)
    val collator = Collator.getInstance()
    return pending.map { resolvePendingApp(context, manager, it, versionMap) }
        .sortedWith { a, b -> collator.compare(a.label, b.label) }
}

@Composable
internal fun HomeScreenContent(
    l: HomeLanguage,
    appearance: HomeAppearance,
    requestedTab: String? = null,
    requestedTabNonce: Int = 0
) {
    val context = LocalContext.current
    val view = LocalView.current
    val window = LocalActivity.current as? HomeScreenWindow
    val iconBounds = remember { mutableMapOf<ComponentName, ComposeRect>() }
    val hoveredIconState = remember { mutableStateOf<ComponentName?>(null) }
    val folderIconBounds = remember { mutableMapOf<ComponentName, ComposeRect>() }
    val folderHoveredIconState = remember { mutableStateOf<ComponentName?>(null) }
    var hapticFeedbackEnabled by remember {
        mutableStateOf(
            Settings.System.getInt(
                context.contentResolver,
                Settings.System.HAPTIC_FEEDBACK_ENABLED,
                1,
            ) != 0
        )
    }
    SideEffect { HomeAppCatalog.start(context) }
    val installed by HomeAppCatalog.apps.collectAsState()
    val settings = rememberHomeMenuSettings()
    val showSystemApps = settings.enabled(SYSTEM_APPS)
    val showQuickDebug = settings.enabled(QUICK_TUNING)
    val railOpacity = settings[RAIL_OPACITY]
    val blurPercent = settings[BLUR]
    val stereoEnabled = window !is EmbeddedHomeScreenWindow && settings.enabled(STEREO)
    val disparityPercent = settings[DISPARITY]
    val switchOverlapMs = settings[SWITCH_OVERLAP_MS]
    val ringStaggerMs = settings[RING_STAGGER_MS]
    val useInitialFallback = settings.enabled(INITIAL_FALLBACK_ICON)
    val cornerPercent = settings[ICON_ROUNDING]
    val pageOverlap = settings[PAGE_OVERLAP]
    val iconSizePercent = settings[ICON_SIZE]
    val labelSizeSp = settings[LABEL_SIZE]
    val retreatDelayPercent = settings[RETREAT_DELAY]
    val fadeTravelPercent = settings[FADE_TRAVEL]
    val verticalPaging = settings.enabled(VERTICAL_PAGING)
    var quickDebug by rememberSaveable { mutableStateOf(false) }
    var sizeTuning by rememberSaveable { mutableStateOf(true) }
    var spatialDebugToolbar by remember { mutableStateOf(false) }
    val iconShape = remember(cornerPercent) { RoundedCornerShape(percent = cornerPercent) }

    var filter by rememberSaveable { mutableStateOf(HomeFilter.ALL) }
    var displayedFilter by rememberSaveable { mutableStateOf(HomeFilter.ALL) }
    val phoneCast = remember(context) { com.omniquest.app.OmniContainer.get(context).phoneCast }
    val phoneRuntime by phoneCast.runtime.collectAsState()
    val phoneConfig by phoneCast.config.collectAsState()
    val desktopState by com.omniquest.app.phonecast.MacCompanionClient.state.collectAsState()
    LaunchedEffect(Unit) {
        com.omniquest.app.phonecast.MacCompanionClient.ensureInit(context)
    }
    LaunchedEffect(displayedFilter, desktopState.connected) {
        if (displayedFilter == HomeFilter.MAC && desktopState.connected && desktopState.installedApps.isEmpty()) {
            com.omniquest.app.phonecast.MacCompanionClient.requestInstalledApps()
        }
    }
    val showPhoneTab = phoneRuntime.connected || phoneConfig.savedDevices.isNotEmpty()
    val showMacTab = desktopState.connected || desktopState.savedHosts.isNotEmpty()
    val visibleFilters = remember(showPhoneTab, showMacTab) {
        HomeFilter.entries.filter { tab ->
            (tab != HomeFilter.PHONE || showPhoneTab) && (tab != HomeFilter.MAC || showMacTab)
        }
    }
    LaunchedEffect(showPhoneTab, showMacTab) {
        if (!showPhoneTab) {
            if (filter == HomeFilter.PHONE) filter = HomeFilter.ALL
            if (displayedFilter == HomeFilter.PHONE) displayedFilter = HomeFilter.ALL
        }
        if (!showMacTab) {
            if (filter == HomeFilter.MAC) filter = HomeFilter.ALL
            if (displayedFilter == HomeFilter.MAC) displayedFilter = HomeFilter.ALL
        }
    }
    LaunchedEffect(requestedTab, requestedTabNonce, showPhoneTab) {
        val requestedFilter = when (requestedTab) {
            com.omniquest.app.phonecast.PhoneCastController.HOME_TAB_PHONE -> if (showPhoneTab) HomeFilter.PHONE else null
            HomeScreenWindow.TOOLS_TAB -> HomeFilter.TOOLS
            else -> null
        }
        if (requestedFilter != null) {
            filter = requestedFilter
            displayedFilter = requestedFilter
        }
    }
    val labels = visibleFilters.map { tab ->
        when (tab) {
            HomeFilter.ALL -> l("All apps", "全部应用")
            HomeFilter.IMMERSIVE -> l("VR apps", "VR 应用")
            HomeFilter.ANDROID -> l("2D apps", "2D 应用")
            HomeFilter.QUEST -> l("Quest apps", "Quest 应用")
            HomeFilter.PHONE -> l("Phone apps", "手机应用")
            HomeFilter.MAC -> l("Mac apps", "Mac 应用")
            HomeFilter.TOOLS -> l("Tools", "工具")
        }
    } + l("Settings", "设置")
    val remoteApps = phoneRuntime.remoteApps
    val phoneLaunchableApps by produceState(emptyList<LaunchableApp>(), remoteApps) {
        value = withContext(Dispatchers.IO) {
            remoteApps.map { app ->
                val ordinary = decodePhoneIcon(app.iconPath)
                val layers = if (ordinary != null) {
                    val bg = decodePhoneIcon(app.iconBgPath)
                    val fg = decodePhoneIcon(app.iconFgPath)
                    if (bg != null && fg != null) AppIconLayers(bg, fg) else null
                } else null
                LaunchableApp(
                    label = app.label,
                    icon = ordinary ?: buildPhoneFallbackIcon(app.label, app.packageName),
                    iconLayers = layers,
                    component = ComponentName(app.packageName, "OMNILINK_PHONE_APP"),
                    immersive = false,
                    isSystem = false
                )
            }
        }
    }
    // Pre-compute all category page lists once when apps load so switching categories does 0 filtering/chunking.
    val mirrorLabel = l("Phone mirror", "手机镜像")
    val mirrorIcon = com.omniquest.app.ui.rememberHomeShortcutIcon("phonecast", Icons.Rounded.Cast)
    val mirrorTile = remember(context, mirrorLabel, mirrorIcon) {
        LaunchableApp(
            label = mirrorLabel,
            icon = mirrorIcon.background,
            iconLayers = mirrorIcon,
            component = ComponentName(context.packageName, PHONE_MIRROR_TILE),
            immersive = false,
            isSystem = false
        )
    }
    val macRemoteApps = desktopState.installedApps
    val macLaunchableApps by produceState(emptyList<LaunchableApp>(), macRemoteApps) {
        value = withContext(Dispatchers.IO) {
            macRemoteApps.map { app ->
                val decoded = decodeMacAppIconBase64(app.iconBase64)
                LaunchableApp(
                    label = app.name,
                    icon = decoded ?: buildPhoneFallbackIcon(app.name, app.bundleId),
                    iconLayers = null,
                    component = ComponentName(app.bundleId, MAC_APP_TILE),
                    immersive = false,
                    isSystem = false,
                    onLaunch = {
                        com.omniquest.app.phonecast.MacCompanionClient.launchRemoteApp(app.bundleId, app.path)
                    }
                )
            }
        }
    }
    val macDesktopLabel = l("Mac desktop", "Mac 桌面")
    val macDesktopIcon = com.omniquest.app.ui.rememberHomeShortcutIcon("mac_desktop", Icons.Rounded.LaptopMac)
    val macDesktopTile = remember(context, macDesktopLabel, macDesktopIcon) {
        LaunchableApp(
            label = macDesktopLabel,
            icon = macDesktopIcon.background,
            iconLayers = macDesktopIcon,
            component = ComponentName(context.packageName, MAC_DESKTOP_TILE),
            immersive = false,
            isSystem = false,
            onLaunch = {
                com.omniquest.app.phonecast.MacCompanionClient.startDesktopCast(slot = 0, autoLaunchWindow = true)
            }
        )
    }
    val toolsPages = com.omniquest.app.ui.rememberHomeToolPages()
    val layoutRevision by HomeLayoutStore.revision.collectAsState()
    val itemsByFilter = remember(installed, showSystemApps, phoneLaunchableApps, mirrorTile, macLaunchableApps, macDesktopTile, toolsPages, layoutRevision) {
        val all = installed.orEmpty().filterNot { it.isExternalTool }
        HomeFilter.entries.associateWith { category ->
            val raw = when (category) {
                HomeFilter.PHONE -> listOf(mirrorTile) + phoneLaunchableApps
                HomeFilter.MAC -> listOf(macDesktopTile) + macLaunchableApps
                HomeFilter.TOOLS -> toolsPages.flatten() + installed.orEmpty().filter { it.isExternalTool }
                HomeFilter.ALL -> all.filter { showSystemApps || !it.isSystem }
                HomeFilter.QUEST -> all.filter { it.isSystem }
                HomeFilter.IMMERSIVE -> all.filter { (showSystemApps || !it.isSystem) && it.immersive }
                HomeFilter.ANDROID -> all.filter { (showSystemApps || !it.isSystem) && !it.immersive }
            }
            HomeLayoutStore.applyLayout(context, category.name, raw)
        }
    }
    val iconOrder = HomeIconOrder.entries[settings[ICON_ORDER]]
    var usageRefresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        usageRefresh++
        phoneCast.ensureAutoConnect()
        onPauseOrDispose {}
    }
    val useQuestUsage = iconOrder == HomeIconOrder.USAGE &&
        displayedFilter != HomeFilter.PHONE && displayedFilter != HomeFilter.MAC && displayedFilter != HomeFilter.TOOLS
    val usageDuration by produceState(emptyMap<String, Long>(), useQuestUsage, usageRefresh) {
        if (useQuestUsage) {
            value = com.omniquest.app.OmniContainer.get(context).appService
                .queryUsageDurationByPackage(HomeUsageWindowDays)
        }
    }
    val layoutLocked = settings.enabled(LOCK_LAYOUT)
    val showDropGuides = settings.enabled(SHOW_DROP_GUIDES) && !layoutLocked
    val canReorderDesktop = iconOrder == HomeIconOrder.MANUAL || displayedFilter == HomeFilter.TOOLS
    val currentItems = itemsByFilter[displayedFilter].orEmpty()
    val pages = remember(currentItems, iconOrder, canReorderDesktop, useQuestUsage, usageDuration) {
        val byName = compareBy<HomeGridItem, String>(Collator.getInstance()) { it.label }
        val ordered = if (canReorderDesktop) currentItems else when (iconOrder) {
            HomeIconOrder.MANUAL -> currentItems
            HomeIconOrder.NAME_ASCENDING -> currentItems.sortedWith(byName)
            HomeIconOrder.NAME_DESCENDING -> currentItems.sortedWith(byName.reversed())
            HomeIconOrder.FOLDERS_FIRST ->
                currentItems.sortedWith(compareBy<HomeGridItem> { it !is HomeGridItem.Folder }.then(byName))
            HomeIconOrder.USAGE -> if (useQuestUsage && usageDuration.isNotEmpty()) {
                val itemUsage = currentItems.associateWith { item ->
                    when (item) {
                        is HomeGridItem.App -> usageDuration[item.app.component.packageName] ?: 0L
                        is HomeGridItem.Folder -> item.apps.distinctBy { it.component.packageName }
                            .sumOf { usageDuration[it.component.packageName] ?: 0L }
                    }
                }
                currentItems.sortedByDescending { itemUsage.getValue(it) }
            } else currentItems
        }
        ordered.chunked(13)
    }
    val pager = rememberPagerState { pages.size.coerceAtLeast(1) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current
    var entranceCycle by remember { mutableIntStateOf(0) }

    // 编辑模式、拖动合并与文件夹展开状态
    var editMode by rememberSaveable { mutableStateOf(false) }
    var openFolderId by remember { mutableStateOf<String?>(null) }
    var openFolderAnchorBounds by remember { mutableStateOf<ComposeRect?>(null) }
    var folderGridTopInWindow by remember { mutableStateOf<Float?>(null) }
    var draggedItem by remember { mutableStateOf<HomeGridItem?>(null) }
    val dragPointerWindowState = remember { mutableStateOf(Offset.Zero) }
    var mergeCandidateId by remember { mutableStateOf<String?>(null) }
    var mergeReadyId by remember { mutableStateOf<String?>(null) }
    var swapCandidateId by remember { mutableStateOf<String?>(null) }
    var returningIcon by remember { mutableStateOf<HomeIconReturn?>(null) }
    var dragGrabOffset by remember { mutableStateOf(Offset.Zero) }
    var lastReorderAtMs by remember { mutableLongStateOf(0L) }
    var rootOffsetInWindow by remember { mutableStateOf(Offset.Zero) }
    var pagerBoxOriginInWindow by remember { mutableStateOf(Offset.Zero) }
    val settledSlotCenterX = remember { FloatArray(13) { Float.NaN } }
    val settledSlotCenterY = remember { FloatArray(13) { Float.NaN } }
    var settledLabelBaselineFromIconBottom by remember { mutableFloatStateOf(0f) }
    val itemWindowBounds = remember { mutableStateMapOf<String, ComposeRect>() }
    val onDragMoveRef = remember { mutableStateOf<(HomeGridItem, Offset) -> Unit>({ _, _ -> }) }
    val onDragEndRef = remember { mutableStateOf<() -> Unit>({}) }

    val openFolder = remember(openFolderId, currentItems) {
        openFolderId?.let { fid ->
            currentItems.firstOrNull { it is HomeGridItem.Folder && it.folderId == fid } as? HomeGridItem.Folder
        }
    }
    LaunchedEffect(openFolderId, openFolder) {
        if (openFolderId != null && openFolder == null) {
            openFolderId = null
        }
    }
    LaunchedEffect(filter, iconOrder, layoutLocked) {
        openFolderId = null
        if (layoutLocked) editMode = false
        draggedItem = null
        mergeCandidateId = null
        mergeReadyId = null
        swapCandidateId = null
        returningIcon = null
    }
    LaunchedEffect(currentItems, returningIcon) {
        val landing = returningIcon
        if (landing?.folderDrop?.saved == true && currentItems.none { it.id == landing.item.id }) {
            returningIcon = null
        }
    }
    LaunchedEffect(mergeCandidateId, draggedItem?.id) {
        val candidate = mergeCandidateId
        if (candidate != null && draggedItem is HomeGridItem.App && candidate != draggedItem?.id) {
            delay(110L)
            mergeReadyId = candidate
        } else {
            mergeReadyId = null
        }
    }
    // 换位停顿防误触：拖着 App 路过目标外沿去合并时不会立刻把目标换走，停在缝隙/外沿约 360ms 才触发重排
    LaunchedEffect(swapCandidateId, draggedItem?.id, mergeCandidateId, mergeReadyId) {
        val target = swapCandidateId
        val dragging = draggedItem
        if (target == null || dragging == null || target == dragging.id ||
            mergeCandidateId != null || mergeReadyId != null
        ) return@LaunchedEffect
        val dwellMs = if (dragging is HomeGridItem.App) 360L else 180L
        delay(dwellMs)
        val now = android.os.SystemClock.uptimeMillis()
        if (draggedItem?.id == dragging.id &&
            swapCandidateId == target &&
            mergeCandidateId == null &&
            mergeReadyId == null &&
            now - lastReorderAtMs > 280L
        ) {
            lastReorderAtMs = now
            HomeLayoutStore.reorder(
                context = context,
                filterKey = displayedFilter.name,
                items = currentItems,
                fromId = dragging.id,
                toId = target,
            )
            swapCandidateId = null
        }
    }

    // 仅在编辑模式运行无限动画，且以 State<Float> 透传至 graphicsLayer 读取，避免每帧触发整树重组
    val editPhaseState: State<Float> = if (editMode) {
        val editFloatTransition = rememberInfiniteTransition(label = "EditFloat")
        editFloatTransition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "EditFloatPhase",
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }

    val folderBackdropProgress by animateFloatAsState(
        targetValue = if (openFolder != null) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.84f, stiffness = 360f),
        label = "FolderBackdrop",
    )
    val railVisibleAlpha by animateFloatAsState(
        targetValue = if (editMode || openFolder != null) 0f else 1f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "RailAlpha",
    )

    var actionMenuApp by remember { mutableStateOf<LaunchableApp?>(null) }
    val homeHazeState = remember { dev.chrisbanes.haze.HazeState() }
    val uninstallApp: (LaunchableApp) -> Unit = { app ->
        actionMenuApp = app
    }
    val performUninstallApp: (LaunchableApp) -> Unit = { app ->
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.component.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure {
            scope.launch { snackbar.showSnackbar(l("Unable to uninstall app", "无法卸载该应用")) }
        }
    }
    val forceStopApp: (LaunchableApp) -> Unit = { app ->
        scope.launch {
            val container = com.omniquest.app.OmniContainer.get(context)
            val pkg = app.component.packageName
            val ok = withContext(Dispatchers.IO) {
                val res = if (container.shizuku.status.value.connected) {
                    container.shizuku.runShell("am force-stop $pkg")
                } else {
                    container.commandGateway.runShell("am force-stop $pkg", "HOME_STOP", timeoutMs = 4000, localOnly = true)
                }
                res.isSuccess
            }
            snackbar.showSnackbar(
                if (ok) "已关闭「${app.label}」" else "关闭失败，请确认 Shizuku 或 ADB 已连接"
            )
        }
    }

    val launchApp: (LaunchableApp) -> Unit = launchApp@{ app ->
        try {
            val pkg = app.component.packageName
            if (HomeAppPrefs.isVirtualStereoEnabled(context, pkg) &&
                VirtualAppSessionManager.canHostInVirtualDisplay(context, app)
            ) {
                if (VirtualAppSessionManager.hasShellPrivilege(context)) {
                    VirtualAppWindowActivity.launch(context, app)
                } else {
                    scope.launch {
                        snackbar.showSnackbar("请先连接 Shizuku 或本地 ADB 后再使用虚拟屏视差窗口")
                    }
                }
                return@launchApp
            }
            val spatialWindow = window as? EmbeddedHomeScreenWindow
            if (app.onLaunch != null || spatialWindow == null || app.isExternalTool || app.component.packageName == context.packageName &&
                app.component.className == com.omniquest.app.MainActivity::class.java.name
            ) {
                launchAppWithPreset(context, app)
            } else {
                val kind = when (app.component.className) {
                    PHONE_MIRROR_TILE -> Spatial.MIRROR
                    "OMNILINK_PHONE_APP" -> Spatial.PHONE
                    else -> Spatial.QUEST
                }
                spatialWindow.openSpatialApp(
                    kind, app.component.packageName, app.component.className, app.label,
                )
            }
        } catch (_: ActivityNotFoundException) {
            HomeAppCatalog.refresh()
            scope.launch { snackbar.showSnackbar(l("App could not open", "无法打开应用")) }
        } catch (_: SecurityException) {
            scope.launch { snackbar.showSnackbar(l("App could not open", "无法打开应用")) }
        }
    }
    DisposableEffect(lifecycleOwner) {
        var stopped = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> stopped = true
                Lifecycle.Event.ON_START -> {
                    hapticFeedbackEnabled = Settings.System.getInt(
                        context.contentResolver,
                        Settings.System.HAPTIC_FEEDBACK_ENABLED,
                        1,
                    ) != 0
                    if (stopped) {
                        stopped = false
                        entranceCycle++
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(showSystemApps, requestedTabNonce) { pager.scrollToPage(0) }
    LaunchedEffect(filter, pages.size) {
        if (pager.currentPage >= pages.size) pager.scrollToPage(0)
    }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .onGloballyPositioned { coords ->
                rootOffsetInWindow = coords.positionInWindow()
            }
            .pointerInput(Unit) {
                // 根容器统一接管拖动期间的指针更新与松手，确保跨页翻页或跨页重排销毁旧页 Tile 时不会提前放下
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val dragging = draggedItem
                        if (dragging != null) {
                            val pressedChange = event.changes.firstOrNull { it.pressed }
                            if (pressedChange != null) {
                                onDragMoveRef.value(dragging, rootOffsetInWindow + pressedChange.position)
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
    ) {
        val reserved = CollapsedRailWidth
        val gridViewport = maxWidth.coerceAtMost(1280.dp)
        val width = (gridViewport - reserved * 2 - 36.dp).coerceIn(150.dp, 1200.dp)
        val baseCell = width / 5
        val baseRowHeight = (maxHeight * .285f).coerceIn(82.dp, 208.dp)
        val toolbarSpace = when {
            !showQuickDebug -> 0.dp
            spatialDebugToolbar -> HomeToolbarHeight / 2
            else -> HomeToolbarHeight
        }
        val pageControlHeight = 32.dp
        val pagerHeight = (maxHeight - toolbarSpace - pageControlHeight)
            .coerceAtLeast(1.dp)
        val cell = baseCell * (settings[COLUMN_SPACING] / 100f)
        val rowHeight = (baseRowHeight * (settings[ROW_SPACING] / 100f)).coerceAtMost(pagerHeight / 3)
        val maxIconSize = (baseCell * .68f).coerceIn(24.dp, 136.dp).coerceAtMost(baseRowHeight - 42.dp)
        val iconSize = (maxIconSize * (iconSizePercent / 100f)).coerceAtMost(
            minOf(cell - 4.dp, rowHeight - (labelSizeSp + 12).dp).coerceAtLeast(1.dp),
        )
        val labelGap = 8.dp
        val labelWidth = cell - 8.dp
        val labelFontSize = labelSizeSp.sp
        val labelLineHeight = (labelSizeSp + 4).sp
        val density = LocalDensity.current
        val cellPx = with(density) { cell.toPx() }
        val iconPx = with(density) { iconSize.toPx() }
        val labelGapPx = with(density) { labelGap.toPx() }
        val labelSizePx = with(density) { labelFontSize.toPx() }
        val labelWidthPx = with(density) { labelWidth.toPx() }
        val labelLineHeightPx = with(density) { labelLineHeight.toPx() }
        val rowHeightPx = with(density) { rowHeight.toPx() }
        val labelHeight = with(density) { labelLineHeight.toDp() }
        // Consume the gap between rows so consecutive pages meet without overlapping their tiles.
        val verticalOverlap = (rowHeight - iconSize - labelGap - labelHeight).coerceAtLeast(0.dp)
        val featherWidthPx = iconPx * .396f
        val maxDisparityPx = with(density) { 8.dp.toPx() }
        val maxBlurPx = with(density) { (.22f * blurPercent).dp.toPx() }
        val entranceMaxBlurPx = with(density) { 18.dp.toPx() }
        val blurCache = remember { HashMap<Int, BlurEffect>(16) }
        fun cachedBlur(px: Float): BlurEffect? {
            if (px < 1.5f) return null
            val bucket = ((px / 2f).toInt().coerceAtLeast(1) * 2).coerceAtMost(32)
            return blurCache.getOrPut(bucket) { BlurEffect(bucket.toFloat(), bucket.toFloat(), TileMode.Decal) }
        }

        val entranceSlots = remember { List(13) { Animatable(0f) } }
        val exitSlots = remember { List(13) { Animatable(0f) } }
        var exitingItems by remember { mutableStateOf<List<HomeGridItem>>(emptyList()) }
        var entranceActive by remember { mutableStateOf(false) }
        var overlayReady by remember { mutableStateOf(false) }
        val hasApps = installed != null && pages.isNotEmpty()
        fun slotDistance(slot: Int): Float {
            val r = when {
                slot < 4 -> 0
                slot < 9 -> 1
                else -> 2
            }
            val c = when (r) {
                0 -> slot
                1 -> slot - 4
                else -> slot - 9
            }
            val s = if (r == 1) 5 else 4
            val dx = (c + .5f) - (s / 2f)
            val dy = (r - 1).toFloat()
            return hypot(dx, dy * 1.12f)
        }
        LaunchedEffect(entranceCycle, filter, installed != null) {
            if (installed == null) {
                entranceActive = false
                exitingItems = emptyList()
                entranceSlots.forEach { it.snapTo(1f) }
                exitSlots.forEach { it.snapTo(0f) }
                displayedFilter = filter
                return@LaunchedEffect
            }
            entranceActive = true
            val isCategorySwitch = filter != displayedFilter
            if (isCategorySwitch) {
                val outgoing = pages.getOrNull(pager.currentPage).orEmpty()
                // 先将新页槽位归零再挂载旧页退场，避免单帧内新旧两页同时绘制导致底部多出图标
                entranceSlots.forEach { it.snapTo(0f) }
                exitSlots.forEach { it.snapTo(1f) }
                exitingItems = outgoing
                displayedFilter = filter
                if (pager.currentPage != 0) pager.scrollToPage(0)
            } else {
                exitingItems = emptyList()
                exitSlots.forEach { it.snapTo(0f) }
                entranceSlots.forEach { it.snapTo(0f) }
            }

            if (stereoEnabled && supportsHomeStereoRetreat) {
                withTimeoutOrNull(180L) {
                    snapshotFlow { overlayReady }.first { it }
                }
            } else {
                withFrameNanos { }
                withFrameNanos { }
            }

            val exitJobs = if (isCategorySwitch && exitingItems.isNotEmpty()) {
                List(13) { slot ->
                    val dist = slotDistance(slot)
                    launch {
                        delay((dist * (ringStaggerMs * .22f)).toLong())
                        exitSlots[slot].animateTo(
                            0f,
                            animationSpec = tween(durationMillis = 140, easing = FastOutLinearInEasing),
                        )
                    }
                }
            } else emptyList()

            if (isCategorySwitch && exitJobs.isNotEmpty()) {
                // 等待旧页完整退场并清空后再让新页入场，彻底避免切换 TabBar 时新旧两层叠画
                exitJobs.forEach { it.join() }
                exitingItems = emptyList()
            }

            val baseEnterDelay = if (isCategorySwitch) 0L else 20L
            val enterJobs = List(13) { slot ->
                val dist = slotDistance(slot)
                launch {
                    delay(baseEnterDelay + (dist * ringStaggerMs.toFloat()).toLong())
                    entranceSlots[slot].animateTo(
                        1f,
                        animationSpec = spring(dampingRatio = .78f, stiffness = 260f),
                    )
                }
            }
            enterJobs.forEach { it.join() }
            entranceActive = false
        }

        // 静止态由 Compose + HomeIconDepthSurface（setPoseZPixels 真实物理 Z 轴浮起）渲染；
        // 滑动翻页、分类切换，以及开启视差时打开文件夹的背景退远下沉，均由立体层接管双目景深视差。
        val isFolderBackdropActive = openFolder != null || folderBackdropProgress > 0.005f
        val showPhoneConnection = displayedFilter == HomeFilter.PHONE && !phoneRuntime.connected
        val showMacConnection = displayedFilter == HomeFilter.MAC && !desktopState.connected
        val hasVisibleGrid = hasApps && !showPhoneConnection && !showMacConnection
        val stereoFolderBackdrop = stereoEnabled && supportsHomeStereoRetreat && hasVisibleGrid &&
            !editMode && draggedItem == null && isFolderBackdropActive
        val overlayActive = stereoEnabled && supportsHomeStereoRetreat && hasVisibleGrid &&
            !editMode && draggedItem == null &&
            (pager.isScrollInProgress || entranceActive || isFolderBackdropActive)
        val overlayAnimating = overlayActive && (
            pager.isScrollInProgress ||
                entranceActive ||
                (folderBackdropProgress > 0.001f && folderBackdropProgress < 0.999f)
            )
        LaunchedEffect(overlayActive) {
            if (!overlayActive) overlayReady = false
        }
        LaunchedEffect(pager.isScrollInProgress, entranceActive, openFolder != null) {
            if (pager.isScrollInProgress || entranceActive || openFolder != null) {
                hoveredIconState.value = null
            }
            if (openFolder == null) {
                folderHoveredIconState.value = null
                folderIconBounds.clear()
            }
        }
        DisposableEffect(window, view, pager) {
            fun triggerHoverHaptic(event: MotionEvent) {
                if (!hapticFeedbackEnabled) return
                @Suppress("DEPRECATION")
                val vibrator = event.device?.let {
                    if (Build.VERSION.SDK_INT >= 31) it.vibratorManager.defaultVibrator else it.vibrator
                }
                if (vibrator?.hasVibrator() == true) {
                    val sent = runCatching {
                        vibrator.vibrate(VibrationEffect.createOneShot(24, 120))
                    }.isSuccess
                    if (!sent) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                } else {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            }
            window?.onIconHoverEvent = { event ->
                val point = Offset(event.x, event.y)
                if (openFolderId != null) {
                    if (hoveredIconState.value != null) hoveredIconState.value = null
                    val hit = if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) null else {
                        folderIconBounds.entries.lastOrNull { (_, bounds) ->
                            val radius = minOf(bounds.width, bounds.height) / 2f
                            bounds.contains(point) && (point - bounds.center).getDistanceSquared() <= radius * radius
                        }?.key
                    }
                    if (hit != folderHoveredIconState.value) {
                        folderHoveredIconState.value = hit
                        if (hit != null) triggerHoverHaptic(event)
                    }
                } else if (pager.isScrollInProgress || entranceActive) {
                    if (hoveredIconState.value != null) hoveredIconState.value = null
                } else {
                    val hit = if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) null else {
                        iconBounds.entries.lastOrNull { (_, bounds) ->
                            val radius = minOf(bounds.width, bounds.height) / 2f
                            bounds.contains(point) && (point - bounds.center).getDistanceSquared() <= radius * radius
                        }?.key
                    }
                    if (hit != hoveredIconState.value) {
                        hoveredIconState.value = hit
                        if (hit != null) triggerHoverHaptic(event)
                    }
                }
            }
            onDispose { window?.onIconHoverEvent = null }
        }

        fun rowOffsetPx(rowIndex: Int, pageOffset: Float): Float =
            if (!verticalPaging && rowIndex == 1) pageOffset * cellPx * HOME_MIDDLE_ROW_EXTRA_TRAVEL else 0f

        fun computeTileVisuals(
            page: Int,
            rowIndex: Int,
            columnIndex: Int,
            slots: Int,
            viewport: Float,
            moving: Boolean,
            out: TileVisuals,
        ) {
            val slotIndex = when (rowIndex) {
                0 -> columnIndex
                1 -> 4 + columnIndex
                else -> 9 + columnIndex
            }
            val gridDx = (columnIndex + .5f) - (slots / 2f)
            val gridDy = (rowIndex - 1).toFloat()
            val radialDistance = hypot(gridDx, gridDy * 1.12f)
            val pageOffset = page - pager.currentPage - pager.currentPageOffsetFraction
            val pageShift = pageOffset * (viewport + pager.layoutInfo.pageSpacing)
            val center = if (verticalPaging) {
                (rowIndex + .5f) * rowHeightPx - (labelGapPx + labelLineHeightPx) / 2f + pageShift
            } else {
                viewport / 2f + gridDx * cellPx + pageShift + rowOffsetPx(rowIndex, pageOffset)
            }
            val farEdge = viewport - center
            val middleEnd = viewport * if (verticalPaging) .05f else .10f
            val outerEnd = if (verticalPaging) middleEnd else viewport * .20f
            val delayPx = minOf(viewport * retreatDelayPercent / 100f, middleEnd)
            val verticalRest = (rowHeightPx - labelGapPx - labelLineHeightPx) / 2f
            val middleRest = if (verticalPaging) verticalRest else (viewport - 4f * cellPx) / 2f
            val outerRest = if (verticalPaging) verticalRest else (viewport - 3f * cellPx) / 2f
            val originalTravel = minOf(
                viewport * .10f, middleRest - middleEnd, outerRest - outerEnd,
            ).coerceAtLeast(1f)
            val middleStart = middleEnd - delayPx + originalTravel
            val incoming = page != pager.settledPage
            val requestedTravel = viewport * fadeTravelPercent / 100f
            val entryEnd = middleEnd - delayPx
            val travel = if (incoming) {
                minOf(requestedTravel, (middleRest - entryEnd).coerceAtLeast(0f))
            } else requestedTravel
            val start = when {
                incoming -> entryEnd + travel
                rowIndex == 1 -> middleStart
                else -> outerEnd - delayPx + originalTravel
            }
            val edge = if (moving) {
                val distance = minOf(center, farEdge)
                if (travel == 0f) {
                    if (distance < start) 1f else 0f
                } else {
                    val fadeProgress = (start - distance) / travel
                    val boundaryProgress = 1f - distance /
                        minOf(featherWidthPx, start.coerceAtLeast(1f))
                    maxOf(fadeProgress, boundaryProgress).coerceIn(0f, 1f)
                }
            } else 0f
            val fade = edge * edge * (3f - 2f * edge)

            // 克制的空间进场呼吸感：小幅径向汇聚与景深缩放，避免打开瞬间图标间距被拉得过宽
            val e = if (page == pager.currentPage && slotIndex in entranceSlots.indices) entranceSlots[slotIndex].value else 1f
            val inv = 1f - e
            val invPos = inv.coerceAtLeast(0f)
            val pagingDisparity = if (stereoEnabled) maxDisparityPx * disparityPercent / 100f * edge else 0f
            val baseOpacity = if (!moving && page != pager.currentPage) 0f else 1f - fade
            val animAlpha = (e * 1.45f).coerceIn(0f, 1f)
            val animScale = (1f + (.14f + .02f * radialDistance) * inv).coerceIn(.88f, 1.25f)
            val animBlur = entranceMaxBlurPx * 0.65f * invPos * invPos
            val animDisparity = if (stereoEnabled && kotlin.math.abs(inv) > .001f) {
                -(maxDisparityPx * (disparityPercent / 100f).coerceAtLeast(.5f) * 1.6f) * inv
            } else 0f
            val animTx = gridDx * cellPx * .10f * inv
            val animTy = gridDy * rowHeightPx * .08f * inv
            out.opacity = baseOpacity * animAlpha
            out.scale = (1f - .40f * fade) * animScale
            out.blurPx = maxBlurPx * fade + animBlur
            out.disparity = pagingDisparity + animDisparity
            out.tx = rowOffsetPx(rowIndex, pageOffset) + animTx
            out.ty = animTy
        }

        // 拖动期间根据指针位置计算合并目标与换位候选：
        // - 拖 App 盖到目标图标本体（< iconPx * 0.68f）时，立即锁定合并候选并清空换位候选，目标绝不躲避；
        // - 只有停留在图标本体外沿缝隙区（>= iconPx * 0.68f）并短暂停顿（260ms）才触发换位重排。
        val handleDragMove: (HomeGridItem, Offset) -> Unit = { dragging, pointerWin ->
            dragPointerWindowState.value = pointerWin
            if (pager.isScrollInProgress) {
                mergeCandidateId = null
                swapCandidateId = null
            } else {
                val currentPageItems = pages.getOrNull(pager.currentPage).orEmpty()
                var bestMergeId: String? = null
                var bestMergeDist = Float.MAX_VALUE
                var bestSwapId: String? = null
                var bestSwapDist = Float.MAX_VALUE
                val mergeThreshold = iconPx * 0.72f
                val swapOuterThreshold = cellPx * 0.56f

                for (candidate in currentPageItems) {
                    if (candidate.id == dragging.id) continue
                    val bounds = itemWindowBounds[candidate.id] ?: continue
                    val dist = (pointerWin - bounds.center).getDistance()
                    if (dragging is HomeGridItem.App && dist < mergeThreshold && dist < bestMergeDist) {
                        bestMergeDist = dist
                        bestMergeId = candidate.id
                    }
                    val allowSwapHere = if (dragging is HomeGridItem.App) {
                        dist >= mergeThreshold && dist < swapOuterThreshold
                    } else {
                        dist < swapOuterThreshold
                    }
                    if (allowSwapHere && dist < bestSwapDist) {
                        bestSwapDist = dist
                        bestSwapId = candidate.id
                    }
                }

                if (bestMergeId != null) {
                    mergeCandidateId = bestMergeId
                    swapCandidateId = null
                } else {
                    mergeCandidateId = null
                    swapCandidateId = if (canReorderDesktop && mergeReadyId == null) bestSwapId else null
                }
            }
        }

        val labelStackHeightPx = labelGapPx + maxOf(labelLineHeightPx, labelSizePx * 1.25f)
        fun desktopSlotOffset(slot: Int): Offset {
            val row = when {
                slot < 4 -> 0
                slot < 9 -> 1
                else -> 2
            }
            val column = when (row) {
                0 -> slot
                1 -> slot - 4
                else -> slot - 9
            }
            val columns = if (row == 1) 5 else 4
            return Offset(
                (column + 0.5f - columns / 2f) * cellPx,
                (row + 0.5f) * rowHeightPx - labelStackHeightPx / 2f,
            )
        }
        fun desktopSlotCenter(slot: Int): Offset =
            pagerBoxOriginInWindow + Offset(constraints.maxWidth / 2f, 0f) + desktopSlotOffset(slot)

        val handleDragEnd: () -> Unit = {
            val dragging = draggedItem
            val pageItems = pages.getOrNull(pager.currentPage).orEmpty()
            val mergeTargetId = mergeReadyId?.takeIf { it == mergeCandidateId }
            val mergeTarget = pageItems.firstOrNull { it.id == mergeTargetId }
            if (dragging != null) {
                val drop = if (dragging is HomeGridItem.App && mergeTarget != null && !pager.isScrollInProgress) {
                    val oldCount = (mergeTarget as? HomeGridItem.Folder)?.apps?.size ?: 1
                    val (centers, radius) = HomeLayoutStore.miniIconLayout(minOf(oldCount + 1, 4), iconPx)
                    val miniCenter = centers.getOrNull(oldCount)
                    HomeFolderDrop(
                        target = mergeTarget,
                        incoming = dragging.app,
                        centerOffset = miniCenter?.let {
                            Offset(it.first - iconPx / 2f, it.second - iconPx / 2f)
                        } ?: Offset.Zero,
                        scale = if (miniCenter != null) 2f * radius / iconPx else 0f,
                    )
                } else null
                val dropCenter = drop?.let { pending ->
                    val slot = pageItems.indexOfFirst { it.id == pending.target.id }
                    itemWindowBounds[pending.target.id]?.center ?: desktopSlotCenter(slot)
                }
                if (drop != null && dropCenter != null) {
                    returningIcon = HomeIconReturn(dragging, dropCenter, drop)
                } else {
                    val page = pager.currentPage
                    val slot = pageItems.indexOfFirst { it.id == dragging.id }
                    if (slot >= 0) {
                        val nextSlot = pageItems.size
                        val nearVacancy = nextSlot < 13 &&
                            (dragPointerWindowState.value + dragGrabOffset - desktopSlotCenter(nextSlot)).getDistance() <=
                            minOf(iconPx * 0.65f, cellPx / 2f)
                        val landingSlot = if (canReorderDesktop && nearVacancy && slot < pageItems.lastIndex) {
                            HomeLayoutStore.reorder(context, displayedFilter.name, currentItems, dragging.id, pageItems.last().id)
                            pageItems.lastIndex
                        } else slot
                        returningIcon = HomeIconReturn(dragging, desktopSlotCenter(landingSlot))
                    } else if (canReorderDesktop && currentItems.any { it.id == dragging.id }) {
                        val moved = HomeLayoutStore.moveToPageEnd(
                            context = context,
                            filterKey = displayedFilter.name,
                            items = currentItems,
                            itemId = dragging.id,
                            targetPage = page,
                        )
                        val index = moved.indexOfFirst { it.id == dragging.id }
                        if (index / 13 == page) {
                            returningIcon = HomeIconReturn(dragging, desktopSlotCenter(index % 13))
                        }
                    }
                }
            }
            draggedItem = null
            mergeCandidateId = null
            mergeReadyId = null
            swapCandidateId = null
        }

        SideEffect {
            onDragMoveRef.value = handleDragMove
            onDragEndRef.value = handleDragEnd
        }

        // 拖动图标至屏幕左右（或纵向分页上下）边缘时自动跨页翻页（使用 derivedStateOf，仅进出边缘区域时触发状态变更）
        val rootWPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val rootHPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val edgeZonePx = with(density) { 88.dp.toPx() }.coerceAtMost((if (verticalPaging) rootHPx else rootWPx) * 0.18f)
        val edgeTurnDir by remember(verticalPaging, rootWPx, rootHPx, edgeZonePx, pages.size, openFolder) {
            derivedStateOf {
                if (draggedItem == null || openFolder != null || pages.size <= 1) 0
                else {
                    val dragLocalPos = dragPointerWindowState.value - rootOffsetInWindow
                    when {
                        verticalPaging && dragLocalPos.y <= edgeZonePx && pager.currentPage > 0 -> -1
                        verticalPaging && dragLocalPos.y >= rootHPx - edgeZonePx && pager.currentPage < pages.lastIndex -> 1
                        !verticalPaging && dragLocalPos.x <= edgeZonePx && pager.currentPage > 0 -> -1
                        !verticalPaging && dragLocalPos.x >= rootWPx - edgeZonePx && pager.currentPage < pages.lastIndex -> 1
                        else -> 0
                    }
                }
            }
        }
        LaunchedEffect(edgeTurnDir, draggedItem?.id, pages.size) {
            if (edgeTurnDir == 0 || draggedItem == null) return@LaunchedEffect
            delay(460L)
            while (draggedItem != null) {
                val targetPage = (pager.currentPage + edgeTurnDir).coerceIn(0, pages.lastIndex)
                if (targetPage == pager.currentPage) break
                mergeCandidateId = null
                mergeReadyId = null
                if (hapticFeedbackEnabled) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
                pager.animateScrollToPage(targetPage)
                delay(640L)
            }
        }
        val prevEdgeAlpha by animateFloatAsState(
            targetValue = if (edgeTurnDir < 0) 1f else 0f,
            animationSpec = tween(180, easing = FastOutSlowInEasing),
            label = "PrevEdgeAlpha",
        )
        val nextEdgeAlpha by animateFloatAsState(
            targetValue = if (edgeTurnDir > 0) 1f else 0f,
            animationSpec = tween(180, easing = FastOutSlowInEasing),
            label = "NextEdgeAlpha",
        )

        val mainBackdropBlurPx = with(density) { (18.dp.toPx() * folderBackdropProgress) }
        val use2DBackdropRetreat = !(stereoFolderBackdrop && overlayReady)
        val editModeTopShift by androidx.compose.animation.core.animateDpAsState(
            targetValue = if (editMode) 28.dp else 0.dp,
            animationSpec = spring(dampingRatio = 1f, stiffness = 360f),
            label = "EditModeTopShift",
        )
        if (showPhoneConnection) {
            HomePhoneConnectionPane(Modifier.fillMaxSize(), window as? EmbeddedHomeScreenWindow)
        } else if (showMacConnection) {
            HomeMacConnectionPane(Modifier.fillMaxSize(), window as? EmbeddedHomeScreenWindow)
        } else Column(
            Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .padding(top = editModeTopShift.coerceAtLeast(0.dp), bottom = toolbarSpace.coerceAtLeast(0.dp))
                .graphicsLayer {
                    if (use2DBackdropRetreat) {
                        val s = 1f - 0.08f * folderBackdropProgress
                        scaleX = s
                        scaleY = s
                        alpha = 1f - 0.58f * folderBackdropProgress
                        renderEffect = if (mainBackdropBlurPx >= 1.5f) cachedBlur(mainBackdropBlurPx) else null
                    } else {
                        scaleX = 1f
                        scaleY = 1f
                        alpha = 1f
                        renderEffect = null
                    }
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val pagerModifier = Modifier.fillMaxWidth().height(rowHeight * 3).graphicsLayer {
                alpha = if (overlayActive && overlayReady) 0f else 1f
                compositingStrategy = if (pager.isScrollInProgress && !(overlayActive && overlayReady)) {
                    CompositingStrategy.Offscreen
                } else CompositingStrategy.Auto
            }.drawWithCache {
                val axisSize = (if (verticalPaging) size.height else size.width).coerceAtLeast(1f)
                val feather = (featherWidthPx / axisSize).coerceAtMost(.10f)
                val stops = arrayOf(
                    0f to Color.Transparent, feather to Color.Black,
                    1f - feather to Color.Black, 1f to Color.Transparent,
                )
                val mask = if (verticalPaging) Brush.verticalGradient(*stops, endY = axisSize)
                else Brush.horizontalGradient(*stops, endX = axisSize)
                onDrawWithContent {
                    drawContent()
                    if (pager.isScrollInProgress && !(overlayActive && overlayReady) && feather > 0f) {
                        drawRect(mask, blendMode = BlendMode.DstIn)
                    }
                }
            }
            val pageContent: @Composable PagerScope.(Int) -> Unit = { page ->
                val current = pages.getOrNull(page).orEmpty()
                if (current.isEmpty()) {
                    Box(Modifier.fillMaxWidth().height(rowHeight * 3), contentAlignment = Alignment.Center) {
                        Text(
                            if (installed == null) l("Loading apps…", "正在读取应用…")
                            else l("No launchable apps", "没有可启动的应用"),
                            color = Color.White,
                        )
                    }
                } else {
                    // 单层页容器 + key(item.id) 扁平布局：重排跨行/跨列时保留组件实例，实现平滑 2D 弹簧位移过渡
                    Box(Modifier.fillMaxWidth().height(rowHeight * 3).drawBehind {
                        if (editMode && showDropGuides && canReorderDesktop && page == pager.currentPage && openFolder == null) {
                            val lastGuide = current.size.coerceAtMost(12)
                            for (slot in 0..lastGuide) {
                                val center = Offset(size.width / 2f, 0f) + desktopSlotOffset(slot)
                                drawHomeDropGuide(center, iconPx, cellPx, occupied = slot < current.size)
                            }
                        }
                    }) {
                        current.forEachIndexed { idx, item ->
                            val rowIndex = when {
                                idx < 4 -> 0
                                idx < 9 -> 1
                                else -> 2
                            }
                            val columnIndex = when (rowIndex) {
                                0 -> idx
                                1 -> idx - 4
                                else -> idx - 9
                            }
                            val slots = if (rowIndex == 1) 5 else 4
                            val gridDx = (columnIndex + 0.5f) - (slots / 2f)
                            val slotTargetX = gridDx * cellPx
                            val slotTargetY = rowIndex * rowHeightPx
                            key(item.id) {
                                val tileSlotIndex = idx
                                val isRepulseEligible = draggedItem != null &&
                                    draggedItem?.id != item.id &&
                                    mergeCandidateId != item.id &&
                                    mergeReadyId != item.id &&
                                    page == pager.currentPage
                                HomeGridItemTile(
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .offset { IntOffset(slotTargetX.roundToInt(), slotTargetY.roundToInt()) },
                                    item = item,
                                    page = page,
                                    rowIndex = rowIndex,
                                    columnIndex = columnIndex,
                                    slots = slots,
                                    slotTargetX = slotTargetX,
                                    slotTargetY = slotTargetY,
                                    cell = cell,
                                    cellPx = cellPx,
                                    rowHeight = rowHeight,
                                    iconSize = iconSize,
                                    labelGap = labelGap,
                                    labelWidth = labelWidth,
                                    labelFontSize = labelFontSize,
                                    labelLineHeight = labelLineHeight,
                                    cornerPercent = cornerPercent,
                                    useInitialFallback = useInitialFallback,
                                    isEmbedded = window is EmbeddedHomeScreenWindow,
                                    editMode = editMode,
                                    interactionEnabled = !isFolderBackdropActive && returningIcon?.folderDrop == null,
                                    dragEnabled = !layoutLocked,
                                    editPhaseState = editPhaseState,
                                    isDraggedSource = draggedItem?.id == item.id || returningIcon?.item?.id == item.id,
                                    isMergeTarget = mergeReadyId == item.id,
                                    folderDrop = returningIcon?.folderDrop?.takeIf { it.target.id == item.id },
                                    isOpenFolderSource = openFolder?.id == item.id,
                                    isRepulseEligible = isRepulseEligible,
                                    dragPointerWindowState = dragPointerWindowState,
                                    hoveredIconState = hoveredIconState,
                                    isScrolling = { pager.isScrollInProgress },
                                    isCurrentPage = { page == pager.currentPage },
                                    isEntranceActive = { entranceActive },
                                    isOverlayHidden = { overlayActive && overlayReady },
                                    viewportProvider = { pager.layoutInfo.pageSize.toFloat().coerceAtLeast(1f) },
                                    computeVisuals = ::computeTileVisuals,
                                    cachedBlur = ::cachedBlur,
                                    onBoundsChanged = { comp, rect ->
                                        iconBounds[comp] = rect
                                        itemWindowBounds[item.id] = rect
                                    },
                                    onSettledIconAnchor = { iconRect ->
                                        if (tileSlotIndex in settledSlotCenterX.indices && !editMode) {
                                            settledSlotCenterX[tileSlotIndex] = iconRect.center.x - pagerBoxOriginInWindow.x
                                            settledSlotCenterY[tileSlotIndex] = iconRect.center.y - pagerBoxOriginInWindow.y
                                        }
                                    },
                                    onLabelBaselineMeasured = { baselineFromIconBottom ->
                                        if (baselineFromIconBottom > 0f) {
                                            settledLabelBaselineFromIconBottom = baselineFromIconBottom
                                        }
                                    },
                                    onDisposeTile = { comp ->
                                        iconBounds.remove(comp)
                                        itemWindowBounds.remove(item.id)
                                        if (hoveredIconState.value == comp) hoveredIconState.value = null
                                    },
                                    onEnterEditAndDragStart = { startWinPos, iconCenter ->
                                        if (openFolder != null || layoutLocked) return@HomeGridItemTile
                                        editMode = true
                                        hoveredIconState.value = null
                                        returningIcon = null
                                        draggedItem = item
                                        dragPointerWindowState.value = startWinPos
                                        dragGrabOffset = iconCenter - startWinPos
                                        mergeCandidateId = null
                                        mergeReadyId = null
                                        swapCandidateId = null
                                    },
                                    onDragMove = { winPos ->
                                        handleDragMove(item, winPos)
                                    },
                                    onDragEnd = handleDragEnd,
                                    onUninstallApp = uninstallApp,
                                    onOpenItem = {
                                        if (openFolder != null) return@HomeGridItemTile
                                        when (item) {
                                            is HomeGridItem.App -> {
                                                if (!editMode) launchApp(item.app)
                                            }

                                            is HomeGridItem.Folder -> {
                                                openFolderAnchorBounds = itemWindowBounds[item.id]
                                                folderGridTopInWindow = pagerBoxOriginInWindow.y
                                                openFolderId = item.folderId
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(rowHeight * 3)
                    .onGloballyPositioned { coords ->
                        pagerBoxOriginInWindow = coords.positionInWindow()
                    }
            ) {
                if (!overlayActive && exitingItems.isNotEmpty() && !pager.isScrollInProgress) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = reserved).clearAndSetSemantics {},
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        listOf(exitingItems.take(4), exitingItems.drop(4).take(5), exitingItems.drop(9))
                            .forEachIndexed { rowIndex, row ->
                                val slots = if (rowIndex == 1) 5 else 4
                                Row(Modifier.width(cell * slots).height(rowHeight)) {
                                    row.forEachIndexed { columnIndex, item ->
                                        val slotIndex = when (rowIndex) {
                                            0 -> columnIndex
                                            1 -> 4 + columnIndex
                                            else -> 9 + columnIndex
                                        }
                                        val gridDx = (columnIndex + .5f) - (slots / 2f)
                                        val gridDy = (rowIndex - 1).toFloat()
                                        Column(
                                            Modifier.size(cell, rowHeight).graphicsLayer {
                                                val e = exitSlots[slotIndex].value.coerceIn(0f, 1f)
                                                val inv = 1f - e
                                                alpha = e
                                                val scale = (1f - .30f * inv).coerceIn(.65f, 1f)
                                                scaleX = scale
                                                scaleY = scale
                                                translationX = -gridDx * cellPx * .24f * inv
                                                translationY = -gridDy * rowHeightPx * .22f * inv
                                                renderEffect = if (e > .01f) cachedBlur(entranceMaxBlurPx * .85f * inv) else null
                                            },
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center,
                                        ) {
                                            when (item) {
                                                is HomeGridItem.App -> {
                                                    val app = item.app
                                                    val tileCorner = app.iconCornerPercent ?: cornerPercent
                                                    val tileShape = remember(tileCorner) { RoundedCornerShape(percent = tileCorner) }
                                                    val showInitial = useInitialFallback && app.fallbackInitialIcon != null
                                                    val bitmap = if (showInitial) app.fallbackInitialIcon!! else app.icon
                                                    val layers = if (showInitial) null else app.iconLayers
                                                    LayeredIcon(layers?.background ?: bitmap, layers?.foreground, tileShape, Modifier.size(iconSize))
                                                }

                                                is HomeGridItem.Folder -> {
                                                    HomeFolderIcon(item, iconSize, useInitialFallback)
                                                }
                                            }
                                            Spacer(Modifier.height(labelGap))
                                            Box(
                                                Modifier.width(labelWidth).height(labelHeight),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                HomeAppLabel(item.label, item.shortLabel, labelFontSize, labelLineHeight, false)
                                            }
                                        }
                                    }
                                }
                            }
                    }
                }
                // 仅在存在 Haze 采样目标（应用操作浮层）时才挂载 hazeSource，避免翻页/拖动时每帧额外离屏捕获
                val effectivePagerModifier = if (actionMenuApp != null) {
                    pagerModifier.hazeSource(homeHazeState)
                } else pagerModifier
                key(verticalPaging) {
                    if (verticalPaging) {
                        VerticalPager(
                            state = pager,
                            userScrollEnabled = draggedItem == null && returningIcon == null && openFolder == null,
                            beyondViewportPageCount = 1,
                            modifier = effectivePagerModifier,
                            pageSpacing = -verticalOverlap, pageContent = pageContent,
                        )
                    } else {
                        HorizontalPager(
                            state = pager,
                            userScrollEnabled = draggedItem == null && returningIcon == null && openFolder == null,
                            beyondViewportPageCount = 1,
                            modifier = effectivePagerModifier,
                            pageSpacing = cell * (-pageOverlap / 100f), pageContent = pageContent,
                        )
                    }
                }
                if (stereoEnabled && supportsHomeStereoRetreat && hasApps) {
                    val stereoVisuals = remember { TileVisuals() }
                    val collectStereoFrame = remember(
                        pages, exitingItems, verticalPaging, cellPx, rowHeightPx, iconPx, cornerPercent,
                        labelSizePx, labelWidthPx, labelGapPx, labelLineHeightPx,
                        settledLabelBaselineFromIconBottom,
                        featherWidthPx, maxDisparityPx, maxBlurPx, entranceMaxBlurPx,
                        stereoEnabled, disparityPercent, retreatDelayPercent, fadeTravelPercent,
                        useInitialFallback, openFolder?.id, folderBackdropProgress,
                    ) {
                        collect@{ viewW: Int, viewH: Int, out: HomeStereoBatchState ->
                            val moving = pager.isScrollInProgress && !entranceActive
                            val viewport = (if (verticalPaging) viewH else viewW).toFloat().coerceAtLeast(1f)
                            out.reset(if (moving) featherWidthPx else 0f, verticalPaging)
                            val curPage = pager.currentPage.coerceIn(0, pages.lastIndex.coerceAtLeast(0))
                            val firstPage = if (moving) (curPage - 1).coerceAtLeast(0) else curPage
                            val lastPage = if (moving) (curPage + 1).coerceAtMost(pages.lastIndex) else curPage
                            val lineH = maxOf(labelLineHeightPx, labelSizePx * 1.25f)
                            val contentBlockH = iconPx + labelGapPx + lineH
                            val iconCenterOffsetInRow = (rowHeightPx - contentBlockH) / 2f + iconPx / 2f

                            if (exitingItems.isNotEmpty()) {
                                for (idx in exitingItems.indices) {
                                    if (idx >= exitSlots.size) break
                                    val e = exitSlots[idx].value.coerceIn(0f, 1f)
                                    if (e <= .008f) continue
                                    val inv = 1f - e
                                    val item = exitingItems[idx]
                                    val r = when {
                                        idx < 4 -> 0
                                        idx < 9 -> 1
                                        else -> 2
                                    }
                                    val c = when (r) {
                                        0 -> idx
                                        1 -> idx - 4
                                        else -> idx - 9
                                    }
                                    val slots = if (r == 1) 5 else 4
                                    val gridDx = (c + .5f) - (slots / 2f)
                                    val gridDy = (r - 1).toFloat()
                                    val tile = out.nextTile()
                                    tile.cacheKey = "exit" to item.id
                                    when (item) {
                                        is HomeGridItem.App -> {
                                            val app = item.app
                                            val showInitial = useInitialFallback && app.fallbackInitialIcon != null
                                            tile.icon = (if (showInitial) app.fallbackInitialIcon!! else (app.iconLayers?.background ?: app.icon)).asAndroidBitmap()
                                            tile.foreground = if (showInitial) null else app.iconLayers?.foreground?.asAndroidBitmap()
                                            tile.cornerPercent = app.iconCornerPercent ?: cornerPercent
                                        }

                                        is HomeGridItem.Folder -> {
                                            tile.icon = HomeLayoutStore.getOrRenderFolderBitmap(item, useInitialFallback)
                                            tile.foreground = null
                                            tile.cornerPercent = 50
                                        }
                                    }
                                    tile.label = item.shortLabel
                                    val baseX = viewW / 2f + gridDx * cellPx
                                    val baseY = r * rowHeightPx + iconCenterOffsetInRow
                                    tile.centerX = baseX - gridDx * cellPx * .10f * inv
                                    tile.centerY = baseY - gridDy * rowHeightPx * .08f * inv
                                    tile.iconSize = iconPx
                                    tile.labelSizePx = labelSizePx
                                    tile.labelLineHeightPx = labelLineHeightPx
                                    tile.labelBaselinePx = 0f
                                    tile.labelBaselineFromIconBottomPx = 0f
                                    tile.labelWidthPx = labelWidthPx
                                    tile.labelGapPx = labelGapPx
                                    tile.opacity = e
                                    tile.scale = (1f - .20f * inv).coerceIn(.75f, 1f)
                                    tile.blurPx = entranceMaxBlurPx * .65f * inv
                                    tile.disparityPx = if (stereoEnabled) {
                                        (maxDisparityPx * (disparityPercent / 100f).coerceAtLeast(.5f) * 1.4f) * inv
                                    } else 0f
                                }
                                // 旧分类正在退场期间绝不叠加渲染新分类页，彻底杜绝切 Tab 瞬间多出额外图标
                                return@collect
                            }

                            for (p in firstPage..lastPage) {
                                val list = pages.getOrNull(p) ?: continue
                                val pageOffset = p - pager.currentPage - pager.currentPageOffsetFraction
                                val pageShift = pageOffset * (viewport + pager.layoutInfo.pageSpacing)
                                for (idx in list.indices) {
                                    val item = list[idx]
                                    val r = when {
                                        idx < 4 -> 0
                                        idx < 9 -> 1
                                        else -> 2
                                    }
                                    val c = when (r) {
                                        0 -> idx
                                        1 -> idx - 4
                                        else -> idx - 9
                                    }
                                    val s = if (r == 1) 5 else 4
                                    val gridDx = (c + .5f) - (s / 2f)
                                    val fp = folderBackdropProgress.coerceIn(0f, 1f)
                                    if (fp > 0.001f && openFolder?.id == item.id) continue
                                    computeTileVisuals(p, r, c, s, viewport, moving, stereoVisuals)
                                    if (stereoVisuals.opacity <= .008f) continue
                                    val tile = out.nextTile()
                                    tile.cacheKey = item.id
                                    when (item) {
                                        is HomeGridItem.App -> {
                                            val app = item.app
                                            val showInitial = useInitialFallback && app.fallbackInitialIcon != null
                                            tile.icon = (if (showInitial) app.fallbackInitialIcon!! else (app.iconLayers?.background ?: app.icon)).asAndroidBitmap()
                                            tile.foreground = if (showInitial) null else app.iconLayers?.foreground?.asAndroidBitmap()
                                            tile.cornerPercent = app.iconCornerPercent ?: cornerPercent
                                        }

                                        is HomeGridItem.Folder -> {
                                            tile.icon = HomeLayoutStore.getOrRenderFolderBitmap(item, useInitialFallback)
                                            tile.foreground = null
                                            tile.cornerPercent = 50
                                        }
                                    }
                                    tile.label = item.shortLabel
                                    val baseX = viewW / 2f + gridDx * cellPx
                                    val baseY = r * rowHeightPx + iconCenterOffsetInRow
                                    val gridCenterY = rowHeightPx * 1.5f
                                    val retreatContract = 1f - 0.08f * fp
                                    val retreatedX = viewW / 2f + (baseX - viewW / 2f) * retreatContract
                                    val retreatedY = gridCenterY + (baseY - gridCenterY) * retreatContract
                                    val folderBlurPx = if (fp > 0.001f) with(density) { 16.dp.toPx() } * fp else 0f
                                    val folderDisparityPx = if (fp > 0.001f && stereoEnabled) {
                                        maxDisparityPx * (disparityPercent / 100f).coerceAtLeast(0.6f) * 2.2f * fp
                                    } else 0f
                                    tile.centerX = retreatedX + (if (verticalPaging) 0f else pageShift) + stereoVisuals.tx
                                    tile.centerY = retreatedY + (if (verticalPaging) pageShift else 0f) + stereoVisuals.ty
                                    tile.iconSize = iconPx
                                    tile.labelSizePx = labelSizePx
                                    tile.labelLineHeightPx = labelLineHeightPx
                                    tile.labelBaselinePx = 0f
                                    tile.labelBaselineFromIconBottomPx = 0f
                                    tile.labelWidthPx = labelWidthPx
                                    tile.labelGapPx = labelGapPx
                                    tile.opacity = stereoVisuals.opacity * (1f - 0.56f * fp)
                                    tile.scale = stereoVisuals.scale * (1f - 0.10f * fp)
                                    tile.blurPx = maxOf(stereoVisuals.blurPx, folderBlurPx)
                                    tile.disparityPx = stereoVisuals.disparity + folderDisparityPx
                                }
                            }
                        }
                    }
                    val stereoRenderKey = remember(
                        displayedFilter, pager.currentPage, pages, openFolder?.id, folderBackdropProgress,
                        iconSizePercent, labelSizeSp, cornerPercent, useInitialFallback,
                        stereoEnabled, disparityPercent, layoutRevision,
                    ) {
                        listOf(
                            displayedFilter, pager.currentPage, pages, openFolder?.id, folderBackdropProgress,
                            iconSizePercent, labelSizeSp, cornerPercent, useInitialFallback,
                            stereoEnabled, disparityPercent, layoutRevision,
                        )
                    }
                    HomeStereoBatchOverlay(
                        modifier = Modifier.matchParentSize(),
                        active = overlayActive,
                        animating = overlayAnimating,
                        renderKey = stereoRenderKey,
                        collectFrame = collectStereoFrame,
                        onReady = { overlayReady = it },
                    )
                }
            }
            Box(
                Modifier
                    .padding(horizontal = reserved)
                    .height(pageControlHeight)
                    .graphicsLayer { alpha = (1f - folderBackdropProgress * 1.4f).coerceIn(0f, 1f) },
                contentAlignment = Alignment.Center
            ) {
                if (pages.size > 1) {
                    dev.questui.QuestPageControl(
                        pageCount = pages.size,
                        currentPage = pager.currentPage,
                        onPageSelect = { index ->
                            if (!isFolderBackdropActive) scope.launch { pager.animateScrollToPage(index) }
                        }
                    )
                }
            }
        }
        // 编辑模式顶部正中央「完成」磨砂玻璃胶囊按钮（空间窗口外置上方挂载，与第一行图标拉开舒适间距）
        if (editMode && openFolder == null) {
            HomeAccessory(
                "home-edit-done",
                homeEditDonePlacement(),
                Modifier.align(Alignment.TopCenter).padding(top = 6.dp).zIndex(12f),
            ) {
                HomeEditDonePill(
                    label = l("Done", "完成"),
                    tint = appearance.floatingColor,
                    onClick = { editMode = false },
                )
            }
        }
        // 拖动至边缘准备自动跨页翻页时的柔光方向提示
        if (prevEdgeAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .align(if (verticalPaging) Alignment.TopCenter else Alignment.CenterStart)
                    .padding(if (verticalPaging) PaddingValues(top = 22.dp) else PaddingValues(start = 18.dp))
                    .size(44.dp)
                    .zIndex(14f)
                    .graphicsLayer {
                        alpha = prevEdgeAlpha
                        val s = 0.86f + 0.14f * prevEdgeAlpha
                        scaleX = s
                        scaleY = s
                    }
                    .clip(CircleShape)
                    .visionCircularGlassShell(alpha = prevEdgeAlpha, elevatedShadow = true),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (verticalPaging) Icons.Rounded.KeyboardArrowUp else Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = l("Previous page", "上一页"),
                    tint = Color.White,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        if (nextEdgeAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .align(if (verticalPaging) Alignment.BottomCenter else Alignment.CenterEnd)
                    .padding(if (verticalPaging) PaddingValues(bottom = 22.dp) else PaddingValues(end = 18.dp))
                    .size(44.dp)
                    .zIndex(14f)
                    .graphicsLayer {
                        alpha = nextEdgeAlpha
                        val s = 0.86f + 0.14f * nextEdgeAlpha
                        scaleX = s
                        scaleY = s
                    }
                    .clip(CircleShape)
                    .visionCircularGlassShell(alpha = nextEdgeAlpha, elevatedShadow = true),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (verticalPaging) Icons.Rounded.KeyboardArrowDown else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = l("Next page", "下一页"),
                    tint = Color.White,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        val dragOverlayItem = draggedItem ?: returningIcon?.item
        if (dragOverlayItem != null) {
            val landing = returningIcon
            key(dragOverlayItem.id) {
                HomeDraggedIcon(
                    item = dragOverlayItem,
                    iconSize = iconSize,
                    cornerPercent = cornerPercent,
                    useInitialFallback = useInitialFallback,
                    mergeReady = mergeReadyId != null,
                    rebound = settings[DRAG_REBOUND] / 100f,
                    centerInRoot = { dragPointerWindowState.value + dragGrabOffset - rootOffsetInWindow },
                    landingCenterInRoot = landing?.let {
                        val drop = it.folderDrop
                        val center = itemWindowBounds[drop?.target?.id ?: it.item.id]?.center
                            ?.takeUnless { pager.isScrollInProgress }
                        (center ?: it.centerInWindow) + (drop?.centerOffset ?: Offset.Zero) - rootOffsetInWindow
                    },
                    folderDropProgress = landing?.folderDrop?.progress,
                    folderDropScale = landing?.folderDrop?.scale ?: 1f,
                    onLanded = {
                        if (returningIcon === landing && landing != null) {
                            val drop = landing.folderDrop
                            if (drop != null) {
                                drop.saved = HomeLayoutStore.mergeIntoFolder(
                                    context = context,
                                    filterKey = displayedFilter.name,
                                    items = currentItems,
                                    draggedId = landing.item.id,
                                    targetId = drop.target.id,
                                    defaultFolderName = l("Folder", "文件夹"),
                                ) != null
                            }
                            if (drop?.saved != true) returningIcon = null
                        }
                    },
                )
            }
        }
        // 文件夹空间悬浮展开浮层
        val mainGridTopPx = folderGridTopInWindow?.minus(rootOffsetInWindow.y)
        HomeFolderOverlay(
            folder = openFolder,
            anchorBounds = openFolderAnchorBounds,
            rootOffset = rootOffsetInWindow,
            mainGridTopPx = mainGridTopPx,
            showDropGuides = showDropGuides,
            cell = cell,
            rowHeight = rowHeight,
            iconSize = iconSize,
            labelGap = labelGap,
            labelFontSize = labelFontSize,
            labelLineHeight = labelLineHeight,
            cornerPercent = cornerPercent,
            useInitialFallback = useInitialFallback,
            editMode = editMode,
            dragEnabled = !layoutLocked,
            exitMargin = settings[FOLDER_DRAG_MARGIN].dp,
            rebound = settings[DRAG_REBOUND] / 100f,
            isEmbedded = window is EmbeddedHomeScreenWindow,
            hoveredIconState = folderHoveredIconState,
            onIconBoundsChanged = { comp, rect -> folderIconBounds[comp] = rect },
            onDisposeIcon = { comp ->
                folderIconBounds.remove(comp)
                if (folderHoveredIconState.value == comp) folderHoveredIconState.value = null
            },
            onDismiss = { openFolderId = null },
            onLaunchApp = launchApp,
            onRenameFolder = { fid, newName ->
                HomeLayoutStore.renameFolder(context, displayedFilter.name, currentItems, fid, newName)
            },
            onReorderInsideFolder = { fid, fromComp, toComp ->
                HomeLayoutStore.reorderInsideFolder(context, displayedFilter.name, currentItems, fid, fromComp, toComp)
            },
            onMoveToFolderPageEnd = { fid, comp, targetPage, allowSamePage ->
                HomeLayoutStore.moveAppToFolderPageEnd(
                    context, displayedFilter.name, currentItems, fid, comp, targetPage,
                    allowSamePage = allowSamePage,
                )
            },
            onDragOutOfFolder = { fid, app, pointer, grabOffset ->
                HomeLayoutStore.removeAppFromFolder(context, displayedFilter.name, currentItems, fid, app.component)
                openFolderId = null
                editMode = true
                returningIcon = null
                draggedItem = HomeGridItem.App(app)
                dragPointerWindowState.value = rootOffsetInWindow + pointer
                dragGrabOffset = grabOffset
                mergeCandidateId = null
                mergeReadyId = null
                swapCandidateId = null
            },
            onUninstallApp = uninstallApp,
        )
        if (showQuickDebug) {
            HomeAccessory(
                "home-quick-tuning", homeToolbarPlacement(symbols = false), Modifier.align(Alignment.BottomCenter),
                onSpatialChanged = { spatialDebugToolbar = it },
            ) {
                QuestOrnamentToolbar(
                    Modifier.width(476.dp).shadow(12.dp, CircleShape),
                    appearance.floatingColor, horizontalPadding = 8.dp,
                ) {
                    if (quickDebug) {
                        TextButton(
                            onClick = { sizeTuning = !sizeTuning },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) { Text(if (sizeTuning) l("Animation", "动画") else l("Sizes", "尺寸"), color = Color.White) }
                        Box(Modifier.weight(1f)) {
                            HomeQuickTuning(l, settings, sizeTuning)
                        }
                        TextButton(
                            onClick = { quickDebug = false },
                            modifier = Modifier.width(48.dp).semantics {
                                contentDescription = l("Close quick tuning", "关闭快捷调试")
                            },
                            contentPadding = PaddingValues(0.dp),
                        ) { Text("×", color = Color.White, fontSize = 22.sp) }
                    } else {
                        TextButton(onClick = { quickDebug = true }) {
                            Text(l("Quick tuning", "快捷调试"), color = Color.White, fontSize = 16.sp)
                        }
                    }
                }
            }
        }
        if (railVisibleAlpha > 0.01f) {
            HomeAccessory(
                "home-tab-bar",
                homeRailPlacement(labels.size, 0.dp, outsideParent = false, shadowPadding = 0.dp),
                Modifier.align(Alignment.CenterStart).graphicsLayer { alpha = railVisibleAlpha }, shadowPadding = 0.dp,
            ) {
                AnimatedHomeRail(
                    appearance, labels, visibleFilters.indexOf(filter).coerceAtLeast(0),
                    shadowElevation = 0.dp,
                    backgroundOpacity = railOpacity.takeIf { it >= 0 }?.div(100f),
                    select = { index ->
                        if (editMode || openFolder != null) return@AnimatedHomeRail
                        if (index == visibleFilters.size) {
                            if (window is EmbeddedHomeScreenWindow) {
                                scope.launch { snackbar.showSnackbar(l("Settings are available in 2D OmniQuest", "请在 2D OmniQuest 中打开启动器设置")) }
                                return@AnimatedHomeRail
                            }
                            context.startActivity(
                                Intent(context, HomeMenuSettingsWindow::class.java)
                                    .setData(Uri.parse("omniquest://home/settings"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT),
                            )
                        } else {
                            filter = visibleFilters[index]
                        }
                    },
                ) { index ->
                    val tab = visibleFilters.getOrNull(index)
                    if (tab == HomeFilter.TOOLS) {
                        Image(
                            Icons.Rounded.Build,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                            colorFilter = ColorFilter.tint(Color.White)
                        )
                    } else {
                        Image(painterResource(tab?.icon ?: R.drawable.home_tab_settings), null, Modifier.size(24.dp))
                    }
                }
            }
        }
        actionMenuApp?.let { targetApp ->
            val pkg = targetApp.component.packageName
            val isSystemTarget = targetApp.isSystem
            var isFav by remember(pkg) { mutableStateOf(HomeAppPrefs.isFavorite(context, pkg)) }
            var isVirtualStereo by remember(pkg) { mutableStateOf(HomeAppPrefs.isVirtualStereoEnabled(context, pkg)) }
            val canUseVirtualStereo = remember(targetApp.component) {
                VirtualAppSessionManager.canHostInVirtualDisplay(context, targetApp)
            }
            var currentPreset by remember(pkg) { mutableStateOf(HomeAppPrefs.getWindowPreset(context, pkg)) }
            HomeAppActionMenuOverlay(
                app = targetApp,
                hazeState = homeHazeState,
                canUninstall = !isSystemTarget && pkg != context.packageName,
                isFavorite = isFav,
                canUseVirtualStereo = canUseVirtualStereo,
                isVirtualStereoEnabled = isVirtualStereo,
                currentPreset = currentPreset,
                onCloseApp = { forceStopApp(targetApp) },
                onOpenAppInfo = { openAppDetailsSettings(context, pkg) },
                onToggleFavorite = {
                    isFav = HomeAppPrefs.toggleFavorite(context, pkg)
                    scope.launch {
                        snackbar.showSnackbar(if (isFav) "已收藏「${targetApp.label}」" else "已取消收藏「${targetApp.label}」")
                    }
                },
                onToggleVirtualStereo = {
                    isVirtualStereo = HomeAppPrefs.toggleVirtualStereo(context, pkg)
                    scope.launch {
                        snackbar.showSnackbar(
                            if (isVirtualStereo) {
                                "已为「${targetApp.label}」开启虚拟屏视差窗口，之后点击将默认以此方式打开"
                            } else {
                                "已关闭「${targetApp.label}」虚拟屏视差窗口"
                            }
                        )
                    }
                },
                onSelectWindowPreset = { preset, launchNow ->
                    currentPreset = preset
                    HomeAppPrefs.setWindowPreset(context, pkg, preset)
                    scope.launch { snackbar.showSnackbar("已设置「${targetApp.label}」窗口大小：${preset.label}") }
                    if (launchNow) {
                        launchAppWithPreset(context, targetApp, preset)
                    }
                },
                onUninstall = { performUninstallApp(targetApp) },
                onDismiss = { actionMenuApp = null },
            )
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}

private class TileVisuals {
    var opacity: Float = 1f
    var scale: Float = 1f
    var blurPx: Float = 0f
    var disparity: Float = 0f
    var tx: Float = 0f
    var ty: Float = 0f
}

@Composable
private fun HomeGridItemTile(
    modifier: Modifier = Modifier,
    item: HomeGridItem,
    page: Int,
    rowIndex: Int,
    columnIndex: Int,
    slots: Int,
    slotTargetX: Float,
    slotTargetY: Float,
    cell: Dp,
    cellPx: Float,
    rowHeight: Dp,
    iconSize: Dp,
    labelGap: Dp,
    labelWidth: Dp,
    labelFontSize: TextUnit,
    labelLineHeight: TextUnit,
    cornerPercent: Int,
    useInitialFallback: Boolean,
    isEmbedded: Boolean,
    editMode: Boolean,
    interactionEnabled: Boolean,
    dragEnabled: Boolean,
    editPhaseState: State<Float>,
    isDraggedSource: Boolean,
    isMergeTarget: Boolean,
    folderDrop: HomeFolderDrop?,
    isOpenFolderSource: Boolean,
    isRepulseEligible: Boolean,
    dragPointerWindowState: State<Offset>,
    hoveredIconState: State<ComponentName?>,
    isScrolling: () -> Boolean,
    isCurrentPage: () -> Boolean,
    isEntranceActive: () -> Boolean,
    isOverlayHidden: () -> Boolean,
    viewportProvider: () -> Float,
    computeVisuals: (Int, Int, Int, Int, Float, Boolean, TileVisuals) -> Unit,
    cachedBlur: (Float) -> BlurEffect?,
    onBoundsChanged: (ComponentName, ComposeRect) -> Unit,
    onSettledIconAnchor: (ComposeRect) -> Unit,
    onLabelBaselineMeasured: (Float) -> Unit,
    onDisposeTile: (ComponentName) -> Unit,
    onEnterEditAndDragStart: (Offset, Offset) -> Unit,
    onDragMove: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onUninstallApp: (LaunchableApp) -> Unit,
    onOpenItem: () -> Unit,
) {
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    val appItem = item as? HomeGridItem.App
    val folderItem = item as? HomeGridItem.Folder
    val tileCorner = appItem?.app?.iconCornerPercent ?: if (folderItem != null) 50 else cornerPercent
    val tileShape = remember(tileCorner) { RoundedCornerShape(percent = tileCorner) }
    val hovered by remember(item.componentKey, hoveredIconState, editMode) {
        derivedStateOf { !editMode && hoveredIconState.value == item.componentKey }
    }
    val visuals = remember { TileVisuals() }
    val slotCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val iconCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val labelCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    var lastFirstBaselinePx by remember { mutableFloatStateOf(0f) }
    val iconPxLocal = with(density) { iconSize.toPx() }
    val labelGapPxLocal = with(density) { labelGap.toPx() }
    val labelHeightPxLocal = with(density) { maxOf(labelLineHeight.toPx(), labelFontSize.toPx() * 1.25f) }
    fun computeStableIconRect(slotCoords: LayoutCoordinates): ComposeRect {
        val slotRect = slotCoords.boundsInWindow()
        val contentH = iconPxLocal + labelGapPxLocal + labelHeightPxLocal
        val iconTop = slotRect.top + (slotRect.height - contentH) / 2f
        val iconLeft = slotRect.center.x - iconPxLocal / 2f
        return ComposeRect(iconLeft, iconTop, iconLeft + iconPxLocal, iconTop + iconPxLocal)
    }
    fun reportLabelBaseline() {
        val ic = iconCoordsRef[0]?.takeIf { it.isAttached } ?: return
        val lc = labelCoordsRef[0]?.takeIf { it.isAttached } ?: return
        val fb = lastFirstBaselinePx
        if (fb > 0f && !isScrolling() && !isEntranceActive() && isCurrentPage() && !editMode) {
            val iconBottom = ic.boundsInWindow().bottom
            val labelTop = lc.positionInWindow().y
            onLabelBaselineMeasured((labelTop - iconBottom) + fb)
        }
    }
    val settledOnPage by remember(page) {
        derivedStateOf { !isScrolling() && !isEntranceActive() && isCurrentPage() }
    }
    LaunchedEffect(settledOnPage, editMode) {
        if (settledOnPage) {
            slotCoordsRef[0]?.takeIf { it.isAttached }?.let { onBoundsChanged(item.componentKey, computeStableIconRect(it)) }
            if (!editMode) {
                iconCoordsRef[0]?.takeIf { it.isAttached }?.let { onSettledIconAnchor(it.boundsInWindow()) }
                reportLabelBaseline()
            }
        }
    }
    DisposableEffect(item.componentKey) {
        onDispose { onDisposeTile(item.componentKey) }
    }
    // 对齐 visionos-ui-for-quest 原版：悬停即触发真实物理 Z 轴浮起（HomeIconDepthSurface + setPoseZPixels）
    val lift = rememberIconLift(!isEmbedded && hovered, dampingRatio = .82f)
    val canLiftSpatially = remember(page, editMode) {
        { !editMode && !isScrolling() && isCurrentPage() && !isEntranceActive() }
    }

    // 槽位重排平滑 2D 弹簧位移（FLIP 差值，跨行/跨列均丝滑过渡）
    val glideX = remember { Animatable(slotTargetX) }
    val glideY = remember { Animatable(slotTargetY) }
    LaunchedEffect(slotTargetX, slotTargetY) {
        coroutineScope {
            launch {
                glideX.animateTo(
                    slotTargetX,
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
                )
            }
            launch {
                glideY.animateTo(
                    slotTargetY,
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
                )
            }
        }
    }

    // 拖动时邻居径向斥力弹簧偏移（与原 spring(0.72f, 340f) 同参数按帧积分，不取消动画且渲染层直读 0 重组）
    val repulseOffsetState = remember { mutableStateOf(Offset.Zero) }
    val repulseVelocityRef = remember { FloatArray(2) }
    val maxPushPx = with(density) { 24.dp.toPx() }
    LaunchedEffect(isRepulseEligible, cellPx) {
        val stiffness = 340f
        val damping = 2f * 0.72f * kotlin.math.sqrt(stiffness)
        val radius = cellPx * 2.45f
        var x = repulseOffsetState.value.x
        var y = repulseOffsetState.value.y
        var vx = repulseVelocityRef[0]
        var vy = repulseVelocityRef[1]
        if (!isRepulseEligible && kotlin.math.abs(x) < 0.1f && kotlin.math.abs(y) < 0.1f &&
            kotlin.math.abs(vx) < 0.5f && kotlin.math.abs(vy) < 0.5f
        ) {
            if (repulseOffsetState.value != Offset.Zero) repulseOffsetState.value = Offset.Zero
            return@LaunchedEffect
        }
        var lastFrameNs = 0L
        while (true) {
            val frameNs = withFrameNanos { it }
            val dt = if (lastFrameNs == 0L) 1f / 72f else ((frameNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.033f)
            lastFrameNs = frameNs

            val target = if (!isRepulseEligible) {
                Offset.Zero
            } else {
                val pointerWin = dragPointerWindowState.value
                val bounds = slotCoordsRef[0]?.takeIf { it.isAttached }?.let { computeStableIconRect(it) }
                if (bounds == null) {
                    Offset.Zero
                } else {
                    val delta = bounds.center - pointerWin
                    val dist = delta.getDistance()
                    if (dist > 1f && dist < radius) {
                        val norm = (1f - dist / radius).coerceIn(0f, 1f)
                        // 柔和但清晰可见的径向让位曲线：覆盖周围一圈及斜对角邻居
                        val strength = norm * (1.35f - 0.35f * norm)
                        (delta / dist) * (maxPushPx * strength)
                    } else Offset.Zero
                }
            }

            // 半隐式欧拉分步（2 子步）保证高刚度弹簧在 72/90Hz 下绝对稳定
            val subDt = dt * 0.5f
            repeat(2) {
                val ax = stiffness * (target.x - x) - damping * vx
                val ay = stiffness * (target.y - y) - damping * vy
                vx += ax * subDt
                vy += ay * subDt
                x += vx * subDt
                y += vy * subDt
            }
            repulseVelocityRef[0] = vx
            repulseVelocityRef[1] = vy

            if (!isRepulseEligible &&
                kotlin.math.abs(x) < 0.25f && kotlin.math.abs(y) < 0.25f &&
                kotlin.math.abs(vx) < 1f && kotlin.math.abs(vy) < 1f
            ) {
                repulseVelocityRef[0] = 0f
                repulseVelocityRef[1] = 0f
                repulseOffsetState.value = Offset.Zero
                break
            }
            repulseOffsetState.value = Offset(x, y)
        }
    }
    // 合并预备态：目标图标周围浮现 1.18x 磨砂玻璃底座
    val mergeProgress by animateFloatAsState(
        targetValue = if (isMergeTarget) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.74f, stiffness = 380f),
        label = "TileMergeProgress",
    )

    // 编辑模式下相位错开的轻柔空间悬浮微摆参数（实际读取下沉至 graphicsLayer，0 重组）
    val phaseOffset = remember(item.id) { (item.id.hashCode() and 0xFF) * 0.09f }
    val floatAmpPx = with(density) { 2.6.dp.toPx() }
    val shouldFloat = editMode && !isDraggedSource && !isMergeTarget && folderDrop == null

    val canUninstall = appItem != null &&
        !appItem.app.isSystem &&
        appItem.app.onLaunch == null &&
        appItem.app.component.className != PHONE_MIRROR_TILE &&
        appItem.app.component.className != "OMNILINK_PHONE_APP"

    Box(
        modifier
            .size(cell, rowHeight)
            .onGloballyPositioned { coords ->
                slotCoordsRef[0] = coords
                if (!isScrolling() && !isEntranceActive() && isCurrentPage()) {
                    onBoundsChanged(item.componentKey, computeStableIconRect(coords))
                }
            }
    ) {
    Column(
        Modifier.fillMaxSize().graphicsLayer {
            if (isOverlayHidden()) return@graphicsLayer
            val moving = isScrolling()
            val viewport = viewportProvider()
            computeVisuals(page, rowIndex, columnIndex, slots, viewport, moving, visuals)
            alpha = when {
                isDraggedSource || isOpenFolderSource -> 0f
                else -> visuals.opacity
            }
            scaleX = visuals.scale
            scaleY = visuals.scale
            val slotGlideX = glideX.value - slotTargetX
            val slotGlideY = glideY.value - slotTargetY
            val editFloatY: Float
            val editTiltDeg: Float
            if (shouldFloat) {
                val phase = editPhaseState.value
                editFloatY = sin(phase + phaseOffset) * floatAmpPx
                // Use integer harmonic (1x) of editPhase so wrap 2π -> 0 is 100% seamless with no jump/reset.
                editTiltDeg = cos(phase + phaseOffset * 1.7f) * 1.35f
            } else {
                editFloatY = 0f
                editTiltDeg = 0f
            }
            val repulse = repulseOffsetState.value
            translationX = visuals.tx + repulse.x + slotGlideX
            translationY = visuals.ty + repulse.y + slotGlideY + editFloatY
            rotationZ = editTiltDeg
            renderEffect = if (visuals.opacity > .01f && visuals.blurPx >= 1.5f) {
                cachedBlur(visuals.blurPx)
            } else null
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val dragModifier = if (editMode) {
            Modifier.pointerInput(item.id, editMode) {
                detectDragGestures(
                    onDragStart = { localOffset ->
                        val coords = iconCoordsRef[0]?.takeIf { it.isAttached } ?: return@detectDragGestures
                        val center = Offset(coords.size.width / 2f, coords.size.height / 2f)
                        onEnterEditAndDragStart(coords.localToWindow(localOffset), coords.localToWindow(center))
                    },
                    onDrag = { change, _ ->
                        change.consume()
                    },
                    onDragEnd = {
                        // 拖动过程中的移动与松手由根容器 PointerEventPass.Initial 统一接管，防止跨页翻页销毁旧页 Tile 时提前放下
                    },
                    onDragCancel = {
                        // 跨页翻页或跨页重排会导致旧页节点离开组合，保持拖动状态不放下
                    },
                )
            }
        } else {
            Modifier.pointerInput(item.id, editMode) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { localOffset ->
                        val coords = iconCoordsRef[0]?.takeIf { it.isAttached } ?: return@detectDragGesturesAfterLongPress
                        val center = Offset(coords.size.width / 2f, coords.size.height / 2f)
                        onEnterEditAndDragStart(coords.localToWindow(localOffset), coords.localToWindow(center))
                    },
                    onDrag = { change, _ ->
                        change.consume()
                    },
                    onDragEnd = {
                        // 拖动过程中的移动与松手由根容器 PointerEventPass.Initial 统一接管，防止跨页翻页销毁旧页 Tile 时提前放下
                    },
                    onDragCancel = {
                        // 跨页翻页或跨页重排会导致旧页节点离开组合，保持拖动状态不放下
                    },
                )
            }
        }

        Box(
            Modifier
                .size(iconSize)
                .onGloballyPositioned { coords ->
                    iconCoordsRef[0] = coords
                    if (!isScrolling() && !isEntranceActive() && isCurrentPage() && !editMode) {
                        onSettledIconAnchor(coords.boundsInWindow())
                        reportLabelBaseline()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            // 合并预备态：目标为普通应用时，背后放大浮现 1.18x 半透明磨砂玻璃圆形底座
            if (appItem != null && mergeProgress > 0.01f && folderDrop == null) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val s = 0.92f + 0.26f * mergeProgress
                            scaleX = s
                            scaleY = s
                            alpha = mergeProgress
                        }
                        .clip(CircleShape)
                        .visionCircularGlassShell(alpha = mergeProgress, elevatedShadow = true)
                )
            }

            if (folderDrop != null) {
                val preview = folderItem ?: HomeGridItem.Folder(item.id, item.label, listOf(checkNotNull(appItem).app))
                HomeFolderIcon(
                    folder = preview,
                    size = iconSize,
                    useInitialFallback = useInitialFallback,
                    incomingApp = folderDrop.incoming,
                    dropProgress = { folderDrop.progress.value },
                    forming = appItem != null,
                )
            } else when (item) {
                is HomeGridItem.App -> {
                    val innerScale = 1f - 0.16f * mergeProgress
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = innerScale
                                scaleY = innerScale
                            }
                    ) {
                        HomeAppIcon(
                            item.app, iconSize, tileShape, tileCorner, lift.progress, lift.lifted,
                            canLiftSpatially = canLiftSpatially,
                            useInitialFallback = useInitialFallback,
                        )
                    }
                }

                is HomeGridItem.Folder -> {
                    HomeFolderIcon(
                        folder = item,
                        size = iconSize,
                        useInitialFallback = useInitialFallback,
                        mergeHoverScale = 1f + 0.18f * mergeProgress,
                    )
                }
            }

            // 点击与长按拖动热区（文件夹展开期间彻底禁用，杜绝误点文件夹外的应用）
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(tileShape)
                    .then(if (interactionEnabled && dragEnabled) dragModifier else Modifier)
                    .clickable(
                        enabled = interactionEnabled,
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Button,
                        onClick = onOpenItem,
                    )
                    .semantics { contentDescription = item.label }
            )

            if (editMode && appItem?.app?.component?.className == "OMNILINK_PHONE_APP" && !isDraggedSource) {
                PhoneImportAction(appItem.app.component.packageName, Modifier.align(Alignment.BottomCenter))
            }
            // 编辑模式下应用左上角半透明「···」更多操作徽章（合并预备态时自动隐藏）
            val canShowMore = appItem != null &&
                appItem.app.component.className != "OMNILINK_PHONE_APP" &&
                appItem.app.component.className != PHONE_MIRROR_TILE &&
                !appItem.app.component.className.startsWith("OMNI_TOOL_")
            if (editMode && canShowMore && mergeProgress < 0.05f && !isDraggedSource) {
                HomeMoreBadge(
                    onClick = { onUninstallApp(appItem!!.app) },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = (-4).dp, y = (-4).dp),
                )
            }
        }
        Spacer(Modifier.height(labelGap))
        val labelBoxHeight = with(density) { maxOf(labelLineHeight.toPx(), labelFontSize.toPx() * 1.25f).toDp() }
        Box(
            Modifier
                .width(labelWidth)
                .height(labelBoxHeight),
            contentAlignment = Alignment.Center,
        ) {
            HomeAppLabel(
                item.label, item.shortLabel, labelFontSize, labelLineHeight,
                hovered && !isScrolling() && !isEntranceActive(),
            )
        }
    }
    }
}

@Composable
private fun HomeQuickTuning(l: HomeLanguage, settings: HomeMenuSettings, sizes: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (sizes) {
            HomeTuningSlider(Modifier.weight(1f), l("Icon size", "图标大小"), ICON_SIZE, settings)
            HomeTuningSlider(Modifier.weight(1f), l("Label size", "名称字号"), LABEL_SIZE, settings, " sp")
        } else {
            HomeTuningSlider(Modifier.weight(1f), l("Blur", "模糊"), BLUR, settings)
            HomeTuningSlider(Modifier.weight(1f), l("Icon rounding", "图标圆角"), ICON_ROUNDING, settings)
            if (!settings.enabled(VERTICAL_PAGING)) {
                HomeTuningSlider(Modifier.weight(1f), l("Page overlap", "页间重叠"), PAGE_OVERLAP, settings)
            }
        }
    }
}

@Composable
private fun HomeTuningSlider(
    modifier: Modifier, label: String, option: HomeMenuOption, settings: HomeMenuSettings, suffix: String = "%",
) {
    Column(modifier) {
        Text("$label · ${settings[option]}$suffix", style = MaterialTheme.typography.labelMedium, maxLines = 1)
        QuestSlider(
            settings[option].toFloat(), { settings[option] = it.toInt() },
            valueRange = option.range.first.toFloat()..option.range.last.toFloat(),
            onValueChangeFinished = { settings.save(option) },
            modifier = Modifier.height(44.dp).semantics { contentDescription = label },
        )
    }
}

private fun String.firstHomeLabelCharacters(): String {
    if (length <= 24) return this
    val boundaries = BreakIterator.getCharacterInstance()
    boundaries.setText(this)
    repeat(24) { if (boundaries.next() == BreakIterator.DONE) return this }
    return substring(0, boundaries.current())
}

@Composable
private fun HomeAppLabel(
    label: String,
    shortLabel: String,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    hovered: Boolean,
    onTextPositioned: ((LayoutCoordinates) -> Unit)? = null,
    onBaselineMeasured: ((Float) -> Unit)? = null,
) {
    val density = LocalDensity.current
    val textSizePx = with(density) { fontSize.toPx() }
    val lineHeightPx = with(density) { lineHeight.toPx() }
    val alignedPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            typeface = homeLabelTypeface
        }
    }
    var measuredWidthPx by remember { mutableFloatStateOf(0f) }
    val overflows = remember(shortLabel, textSizePx, measuredWidthPx) {
        if (measuredWidthPx <= 0f) false else {
            alignedPaint.textSize = textSizePx
            alignedPaint.measureText(shortLabel) > measuredWidthPx + 0.5f
        }
    }
    val truncated = shortLabel.length < label.length
    val scrolling = hovered && (overflows || truncated)

    if (!scrolling) {
        // 静止态与立体翻页层共享同一套 drawHomeAlignedLabel 原生绘制，消除双层交接时的标签错位
        androidx.compose.foundation.Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    measuredWidthPx = coords.size.width.toFloat()
                    onTextPositioned?.invoke(coords)
                }
        ) {
            drawIntoCanvas { canvas ->
                drawHomeAlignedLabel(
                    canvas = canvas.nativeCanvas,
                    paint = alignedPaint,
                    text = shortLabel,
                    centerX = size.width / 2f,
                    topY = 0f,
                    maxWidthPx = size.width,
                    lineHeightPx = lineHeightPx,
                    textSizePx = textSizePx,
                )
            }
        }
        return
    }

    val style = MaterialTheme.typography.bodyMedium.copy(
        fontSize = fontSize, lineHeight = lineHeight, fontWeight = FontWeight.Medium, letterSpacing = 0.sp,
    )
    val widthLimit = if (truncated) {
        val width = rememberTextMeasurer().measure(shortLabel, style = style, maxLines = 1, softWrap = false).size.width
        with(density) { width.toDp() }
    } else Dp.Unspecified
    Text(
        label,
        modifier = Modifier
            .widthIn(max = widthLimit)
            .fillMaxWidth()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val fade = (12.dp.toPx() / size.width.coerceAtLeast(1f)).coerceAtMost(.25f)
                val mask = Brush.horizontalGradient(
                    0f to Color.Transparent, fade to Color.Black,
                    1f - fade to Color.Black, 1f to Color.Transparent,
                    endX = size.width.coerceAtLeast(1f),
                )
                onDrawWithContent {
                    drawContent()
                    drawRect(mask, blendMode = BlendMode.DstIn)
                }
            }
            .basicMarquee(iterations = Int.MAX_VALUE),
        color = Color.White,
        textAlign = if (overflows) TextAlign.Start else TextAlign.Center,
        style = style,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Clip,
        onTextLayout = { layout ->
            onBaselineMeasured?.invoke(layout.firstBaseline)
        },
    )
}

@Composable
internal fun HomeDraggedIcon(
    item: HomeGridItem,
    iconSize: Dp,
    cornerPercent: Int,
    useInitialFallback: Boolean,
    mergeReady: Boolean,
    rebound: Float,
    centerInRoot: () -> Offset,
    landingCenterInRoot: Offset?,
    folderDropProgress: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>? = null,
    folderDropScale: Float = 1f,
    onLanded: () -> Unit,
) {
    val iconPx = with(LocalDensity.current) { iconSize.toPx() }
    val lift = remember { Animatable(0f) }
    val returnProgress = remember { Animatable(0f) }
    val landingProgress = folderDropProgress ?: returnProgress
    val latestOnLanded by rememberUpdatedState(onLanded)
    val isLanding = landingCenterInRoot != null
    LaunchedEffect(isLanding, mergeReady, folderDropProgress) {
        if (folderDropProgress != null) {
            coroutineScope {
                launch { lift.animateTo(0f, tween(240, easing = FastOutSlowInEasing)) }
                landingProgress.animateTo(1f, tween(280, easing = FastOutSlowInEasing))
            }
            latestOnLanded()
        } else if (isLanding) {
            val distance = (checkNotNull(landingCenterInRoot) - centerInRoot()).getDistance()
            val travel = (distance / iconPx.coerceAtLeast(1f)).coerceAtMost(5f)
            val damping = 1f - rebound * (0.62f - travel * 0.038f)
            coroutineScope {
                launch { lift.animateTo(0f, tween(220, easing = FastOutSlowInEasing)) }
                landingProgress.animateTo(
                    1f,
                    spring(
                        dampingRatio = damping,
                        stiffness = 490f - travel * 45f,
                        visibilityThreshold = (0.5f / distance.coerceAtLeast(1f)).coerceAtMost(0.03f),
                    ),
                )
            }
            latestOnLanded()
        } else {
            landingProgress.snapTo(0f)
            lift.animateTo(
                if (mergeReady) 0.55f else 1f,
                spring(dampingRatio = 0.82f, stiffness = 420f),
            )
        }
    }

    val app = (item as? HomeGridItem.App)?.app
    val corner = app?.iconCornerPercent ?: if (app == null) 50 else cornerPercent
    val shape = remember(corner) { RoundedCornerShape(percent = corner) }
    val bitmap = remember(item, useInitialFallback) {
        when (item) {
            is HomeGridItem.App ->
                item.app.fallbackInitialIcon?.takeIf { useInitialFallback }
                    ?: item.app.iconLayers?.flatten() ?: item.app.icon
            is HomeGridItem.Folder ->
                HomeLayoutStore.getOrRenderFolderBitmap(item, useInitialFallback).asImageBitmap()
        }
    }
    var depthReady by remember(bitmap) { mutableStateOf(false) }
    val drawSize = if (folderDropProgress == null) iconSize else {
        iconSize * (1f + (folderDropScale - 1f) * folderDropProgress.value).coerceAtLeast(0.01f)
    }
    Box(
        Modifier
            .offset {
                val start = centerInRoot()
                val center = landingCenterInRoot?.let {
                    start + (it - start) * landingProgress.value
                } ?: start
                val halfIconPx = drawSize.toPx() / 2f
                IntOffset((center.x - halfIconPx).roundToInt(), (center.y - halfIconPx).roundToInt())
            }
            .size(drawSize)
            .zIndex(32f),
    ) {
        if (!depthReady) {
            LayeredIcon(bitmap, null, shape, Modifier.fillMaxSize().graphicsLayer {
                val amount = lift.value
                translationY = -8.dp.toPx() * amount
                val scale = 1f + 0.08f * amount
                scaleX = scale
                scaleY = scale
                this.shape = shape
                shadowElevation = 12.dp.toPx() * amount
            })
        }
        HomeIconDepthSurface(bitmap, lift.asState(), false, corner, Modifier.matchParentSize()) {
            depthReady = it
        }
    }
}

@Composable
internal fun HomeAppIcon(
    app: LaunchableApp, size: Dp, iconShape: Shape, cornerPercent: Int, lift: State<Float>, lifted: Boolean, canLiftSpatially: () -> Boolean,
    useInitialFallback: Boolean = true,
) {
    var spatial by remember { mutableStateOf(false) }
    val keepSurface by remember(lift) { derivedStateOf { lift.value > .001f } }
    val raised = lifted || keepSurface
    val allowSpatialLift = raised && canLiftSpatially()
    LaunchedEffect(raised, allowSpatialLift) { if (!raised || !allowSpatialLift) spatial = false }
    val showInitial = useInitialFallback && app.fallbackInitialIcon != null
    val baseIcon = if (showInitial) app.fallbackInitialIcon!! else app.icon
    val layers = if (showInitial) null else app.iconLayers
    if (!raised) {
        LayeredIcon(layers?.background ?: baseIcon, layers?.foreground, iconShape, Modifier.size(size))
        return
    }

    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        if (layers != null) {
            Image(
                layers.background, null, Modifier.fillMaxSize().clip(iconShape),
                filterQuality = FilterQuality.High,
            )
        }
        if (layers == null) {
            Box(Modifier.fillMaxSize().drawBehind {
                val amount = lift.value.coerceIn(0f, 1f)
                val shadowCenter = center + Offset(2.dp.toPx(), 5.dp.toPx()) * amount
                val radius = this.size.minDimension * .55f
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to Color.Black.copy(alpha = .19f),
                        .62f to Color.Black.copy(alpha = .14f),
                        1f to Color.Transparent,
                        center = shadowCenter, radius = radius,
                    ),
                    radius = radius, center = shadowCenter, alpha = amount,
                )
            })
        } else {
            Image(
                layers.foreground, null,
                Modifier.fillMaxSize().graphicsLayer {
                    val amount = lift.value.coerceIn(0f, 1f)
                    alpha = amount * .18f
                    translationX = 3.dp.toPx() * amount
                    translationY = 5.dp.toPx() * amount
                }.blur(6.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded),
                colorFilter = ColorFilter.tint(Color.Black), filterQuality = FilterQuality.High,
            )
        }
        Image(
            layers?.foreground ?: baseIcon, null,
            Modifier.fillMaxSize().graphicsLayer {
                val amount = lift.value.coerceIn(0f, 1.08f)
                translationY = -8.dp.toPx() * amount
                alpha = if (spatial && allowSpatialLift) 0f else 1f
                shape = iconShape
                clip = true
            },
            filterQuality = FilterQuality.High,
        )
        if (raised && allowSpatialLift) {
            HomeIconDepthSurface(layers?.foreground ?: baseIcon, lift, layers != null, cornerPercent, Modifier.matchParentSize()) { spatial = it }
        }
    }
}
