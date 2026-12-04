package com.omniquest.app.homescreen

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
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
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Cast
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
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
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.omniquest.app.R
import com.omniquest.app.homescreen.HomeMenuOption.*
import dev.questui.QuestOrnamentToolbar
import dev.questui.QuestSlider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Collator
import kotlin.math.hypot

private const val HOME_MIDDLE_ROW_EXTRA_TRAVEL = .85f
private const val QUEST_VR_CATEGORY = "com.oculus.intent.category.VR"
internal const val HOME_ICON_TEXTURE_SIZE = 256
private val shellPackages = setOf("com.oculus.vrshell", "com.oculus.systemux", "com.android.systemui")

// Some Horizon utilities are updated through the store and lack the Android system flag.
private val horizonUtilities = setOf(
    "com.oculus.accountscenter", "com.oculus.helpcenter", "com.oculus.vrprivacycheckup",
    "com.meta.handseducationmodule",
)

private const val PHONE_MIRROR_TILE = "OMNILINK_PHONE_MIRROR"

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
        val category = if (immersive) QUEST_VR_CATEGORY else Intent.CATEGORY_LAUNCHER
        context.startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(category)
                .setComponent(component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
        )
    }
}

internal data class AppIconLayers(val background: ImageBitmap, val foreground: ImageBitmap)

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

private data class HomeIconArtwork(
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
        val bitmap = Bitmap.createBitmap(HOME_ICON_TEXTURE_SIZE, HOME_ICON_TEXTURE_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawBitmap(back.asAndroidBitmap(), 0f, 0f, null)
        canvas.drawBitmap(front.asAndroidBitmap(), 0f, 0f, null)
        return HomeIconArtwork(bitmap.asImageBitmap(), AppIconLayers(back, front))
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
    TOOLS(0),
}

@Suppress("DEPRECATION")
internal fun installedApps(context: Context): List<LaunchableApp> {
    val manager = context.packageManager
    val entries = linkedMapOf<String, LaunchableApp>()
    val launchers = listOf(QUEST_VR_CATEGORY, Intent.CATEGORY_LAUNCHER).map { category ->
        manager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
    }
    val launchersByPackage = launchers.flatten().filter { it.activityInfo?.exported == true }
        .groupBy { it.activityInfo.packageName }
    launchers.forEachIndexed { index, results ->
        val immersive = index == 0
        for (result in results) {
            val info = result.activityInfo ?: continue
            val isAndroidSettings = info.packageName == ANDROID_SETTINGS_PACKAGE
            // Its launcher Activity is private on Horizon OS. The app-info intent is public.
            if ((!info.exported && !isAndroidSettings) || !info.enabled || !info.applicationInfo.enabled ||
                info.packageName == context.packageName || info.packageName in shellPackages || info.packageName in entries) continue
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
            val artwork = loadBundledStoreArtwork(context, info.packageName)
                ?: if (immersive && !systemApp) loadPublicStoreCover(context, info.packageName) else null
            val alternateLaunchers = launchersByPackage[info.packageName].orEmpty().filter { it !== result }
            val resolvedArtwork = artwork ?: loadHomeArtwork(result, manager, label, immersive, systemApp, alternateLaunchers) {
                loadPublicStoreCover(context, info.packageName)
            }
            entries[info.packageName] = LaunchableApp(
                label,
                resolvedArtwork.image,
                resolvedArtwork.layers,
                ComponentName(info.packageName, info.name),
                immersive,
                systemApp,
                resolvedArtwork.fallbackInitial,
            )
        }
    }
    val collator = Collator.getInstance()
    return entries.values.sortedWith { a, b -> collator.compare(a.label, b.label) }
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
    var hoveredIcon by remember { mutableStateOf<ComponentName?>(null) }
    DisposableEffect(window, view) {
        window?.onIconHoverEvent = { event ->
            val hit = if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) null else {
                val point = Offset(event.x, event.y)
                iconBounds.entries.lastOrNull { (_, bounds) ->
                    val radius = minOf(bounds.width, bounds.height) / 2f
                    bounds.contains(point) && (point - bounds.center).getDistanceSquared() <= radius * radius
                }?.key
            }
            if (hit != hoveredIcon) {
                hoveredIcon = hit
                if (hit != null) {
                    @Suppress("DEPRECATION")
                    val vibrator = event.device?.let {
                        if (Build.VERSION.SDK_INT >= 31) it.vibratorManager.defaultVibrator else it.vibrator
                    }
                    val feedbackEnabled = Settings.System.getInt(
                        context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1,
                    ) != 0
                    if (feedbackEnabled && vibrator?.hasVibrator() == true) {
                        val sent = runCatching {
                            vibrator.vibrate(VibrationEffect.createOneShot(24, 120))
                        }.isSuccess
                        if (!sent) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    } else if (feedbackEnabled) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                }
            }
        }
        onDispose { window?.onIconHoverEvent = null }
    }
    SideEffect { HomeAppCatalog.start(context) }
    val installed by HomeAppCatalog.apps.collectAsState()
    val settings = rememberHomeMenuSettings()
    val showSystemApps = settings.enabled(SYSTEM_APPS)
    val showQuickDebug = settings.enabled(QUICK_TUNING)
    val railOpacity = settings[RAIL_OPACITY]
    val blurPercent = settings[BLUR]
    val stereoEnabled = settings.enabled(STEREO)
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
    LaunchedEffect(requestedTab, requestedTabNonce) {
        val requestedFilter = when (requestedTab) {
            com.omniquest.app.phonecast.PhoneCastController.HOME_TAB_PHONE -> HomeFilter.PHONE
            HomeScreenWindow.TOOLS_TAB -> HomeFilter.TOOLS
            else -> null
        }
        if (requestedFilter != null) {
            filter = requestedFilter
            displayedFilter = requestedFilter
        }
    }
    val labels = listOf(
        l("All apps", "全部应用"), l("VR apps", "VR 应用"),
        l("2D apps", "2D 应用"), l("Quest apps", "Quest 应用"),
        l("Phone apps", "手机应用"), l("Tools", "工具"), l("Settings", "设置"),
    )
    val phoneCast = remember(context) { com.omniquest.app.OmniContainer.get(context).phoneCast }
    val phoneRuntime by phoneCast.runtime.collectAsState()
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
    val toolsPages = com.omniquest.app.ui.rememberHomeToolPages()
    val pagesByFilter = remember(installed, showSystemApps, phoneLaunchableApps, mirrorTile, toolsPages) {
        val all = installed.orEmpty()
        HomeFilter.entries.associateWith { category ->
            when (category) {
                HomeFilter.PHONE -> (listOf(mirrorTile) + phoneLaunchableApps).chunked(13)
                HomeFilter.TOOLS -> toolsPages
                HomeFilter.ALL -> all.filter { showSystemApps || !it.isSystem }.chunked(13)
                HomeFilter.QUEST -> all.filter { it.isSystem }.chunked(13)
                HomeFilter.IMMERSIVE -> all.filter { (showSystemApps || !it.isSystem) && it.immersive }.chunked(13)
                HomeFilter.ANDROID -> all.filter { (showSystemApps || !it.isSystem) && !it.immersive }.chunked(13)
            }
        }
    }
    val pages = pagesByFilter[displayedFilter].orEmpty()
    val pager = rememberPagerState { pages.size.coerceAtLeast(1) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current
    var entranceCycle by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        var stopped = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> stopped = true
                Lifecycle.Event.ON_START -> if (stopped) {
                    stopped = false
                    entranceCycle++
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
    BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding()) {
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
        val pagerHeight = (maxHeight - toolbarSpace - if (pages.size > 1) 32.dp else 0.dp)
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
        val blurCache = remember { HashMap<Int, BlurEffect>(24) }
        fun cachedBlur(px: Float): BlurEffect? {
            val bucket = px.toInt().coerceIn(0, 32)
            if (bucket <= 0) return null
            return blurCache.getOrPut(bucket) { BlurEffect(bucket.toFloat(), bucket.toFloat(), TileMode.Decal) }
        }

        val entranceSlots = remember { List(13) { Animatable(0f) } }
        val exitSlots = remember { List(13) { Animatable(0f) } }
        var exitingApps by remember { mutableStateOf<List<LaunchableApp>>(emptyList()) }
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
                exitingApps = emptyList()
                entranceSlots.forEach { it.snapTo(1f) }
                exitSlots.forEach { it.snapTo(0f) }
                displayedFilter = filter
                return@LaunchedEffect
            }
            entranceActive = true
            val isCategorySwitch = filter != displayedFilter
            if (isCategorySwitch) {
                val outgoing = pages.getOrNull(pager.currentPage).orEmpty()
                exitingApps = outgoing
                exitSlots.forEach { it.snapTo(1f) }
                entranceSlots.forEach { it.snapTo(0f) }
                displayedFilter = filter
                if (pager.currentPage != 0) pager.scrollToPage(0)
            } else {
                exitingApps = emptyList()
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

            val exitJobs = if (isCategorySwitch && exitingApps.isNotEmpty()) {
                List(13) { slot ->
                    val dist = slotDistance(slot)
                    launch {
                        delay((dist * (ringStaggerMs * .35f)).toLong())
                        exitSlots[slot].animateTo(
                            0f,
                            animationSpec = tween(durationMillis = 200, easing = FastOutLinearInEasing),
                        )
                    }
                }
            } else emptyList()

            val baseEnterDelay = if (isCategorySwitch) switchOverlapMs.toLong() else 20L
            val enterJobs = List(13) { slot ->
                val dist = slotDistance(slot)
                launch {
                    delay(baseEnterDelay + (dist * ringStaggerMs.toFloat()).toLong())
                    entranceSlots[slot].animateTo(
                        1f,
                        animationSpec = spring(dampingRatio = .66f, stiffness = 210f),
                    )
                }
            }
            exitJobs.forEach { it.join() }
            exitingApps = emptyList()
            enterJobs.forEach { it.join() }
            entranceActive = false
        }

        val overlayActive = stereoEnabled && supportsHomeStereoRetreat && hasApps &&
            (pager.isScrollInProgress || entranceActive)
        LaunchedEffect(overlayActive) {
            if (!overlayActive) overlayReady = false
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
        ): FloatArray {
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

            // Entrance spring is unclamped so dampingRatio < 1 produces an authentic elastic overshoot & rebound.
            val e = if (page == pager.currentPage && slotIndex in entranceSlots.indices) entranceSlots[slotIndex].value else 1f
            val inv = 1f - e
            val invPos = inv.coerceAtLeast(0f)
            val pagingDisparity = if (stereoEnabled) maxDisparityPx * disparityPercent / 100f * edge else 0f
            val baseOpacity = if (!moving && page != pager.currentPage) 0f else 1f - fade
            val animAlpha = (e * 1.45f).coerceIn(0f, 1f)
            val animScale = (1f + (.42f + .06f * radialDistance) * inv).coerceIn(.75f, 1.85f)
            val animBlur = entranceMaxBlurPx * invPos * invPos
            val animDisparity = if (stereoEnabled && kotlin.math.abs(inv) > .001f) {
                -(maxDisparityPx * (disparityPercent / 100f).coerceAtLeast(.5f) * 2.5f) * inv
            } else 0f
            val animTx = gridDx * cellPx * .45f * inv
            val animTy = gridDy * rowHeightPx * .40f * inv
            val opacity = baseOpacity * animAlpha
            val scale = (1f - .40f * fade) * animScale
            val blurPx = maxBlurPx * fade + animBlur
            val tx = rowOffsetPx(rowIndex, pageOffset) + animTx
            val ty = animTy
            return floatArrayOf(opacity, scale, blurPx, pagingDisparity + animDisparity, tx, ty)
        }

        Column(
            Modifier.align(Alignment.Center).fillMaxWidth().heightIn(max = maxHeight).padding(bottom = toolbarSpace),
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
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = reserved),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        listOf(current.take(4), current.drop(4).take(5), current.drop(9)).forEachIndexed { rowIndex, row ->
                            val slots = if (rowIndex == 1) 5 else 4
                            Row(Modifier.width(cell * slots).height(rowHeight)) {
                                row.forEachIndexed { columnIndex, app ->
                                    key(app.component) {
                                        var held by remember { mutableStateOf(false) }
                                        val interaction = remember { MutableInteractionSource() }
                                        val shortLabel = app.shortLabel
                                        val tileCorner = app.iconCornerPercent ?: cornerPercent
                                        val tileShape = remember(tileCorner) { RoundedCornerShape(percent = tileCorner) }
                                        val hovered = hoveredIcon == app.component
                                        DisposableEffect(app.component) {
                                            onDispose {
                                                iconBounds.remove(app.component)
                                                if (hoveredIcon == app.component) hoveredIcon = null
                                            }
                                        }
                                        fun openApp() {
                                            held = false
                                            try {
                                                app.launch(context)
                                            } catch (_: ActivityNotFoundException) {
                                                HomeAppCatalog.refresh()
                                                scope.launch { snackbar.showSnackbar(l("App could not open", "无法打开应用")) }
                                            } catch (_: SecurityException) {
                                                scope.launch { snackbar.showSnackbar(l("App could not open", "无法打开应用")) }
                                            }
                                        }
                                        val lift = rememberIconLift(hovered || held, dampingRatio = .82f)
                                        val canLiftSpatially = remember(page, pager) {
                                            { !pager.isScrollInProgress && page == pager.currentPage && !entranceActive }
                                        }
                                        Column(
                                            Modifier.size(cell, rowHeight).graphicsLayer {
                                                if (overlayActive && overlayReady) return@graphicsLayer
                                                val viewport = pager.layoutInfo.pageSize.toFloat().coerceAtLeast(1f)
                                                val v = computeTileVisuals(page, rowIndex, columnIndex, slots, viewport, pager.isScrollInProgress)
                                                translationX = v[4]
                                                translationY = v[5]
                                            },
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center,
                                        ) {
                                            val target = Modifier.fillMaxSize().clip(tileShape)
                                                .combinedClickable(
                                                    interactionSource = interaction, indication = null, role = Role.Button,
                                                    onLongClickLabel = l("Lift icon", "浮起图标"),
                                                    onLongClick = { held = !held }, onClick = ::openApp,
                                                )
                                                .semantics { contentDescription = app.label }
                                            Box(Modifier.size(iconSize).onGloballyPositioned {
                                                iconBounds[app.component] = it.boundsInWindow()
                                            }) {
                                                Box(Modifier.matchParentSize().graphicsLayer {
                                                    if (overlayActive && overlayReady) return@graphicsLayer
                                                    val viewport = pager.layoutInfo.pageSize.toFloat().coerceAtLeast(1f)
                                                    val v = computeTileVisuals(page, rowIndex, columnIndex, slots, viewport, pager.isScrollInProgress)
                                                    alpha = v[0]
                                                    scaleX = v[1]
                                                    scaleY = v[1]
                                                    renderEffect = if (alpha > .01f) cachedBlur(v[2]) else null
                                                }) {
                                                    HomeAppIcon(
                                                        app, iconSize, tileShape, tileCorner, lift.progress, lift.lifted,
                                                        canLiftSpatially = canLiftSpatially,
                                                        useInitialFallback = useInitialFallback,
                                                    )
                                                }
                                                Box(target)
                                            }
                                            Spacer(Modifier.height(labelGap))
                                            Box(Modifier.width(labelWidth).graphicsLayer {
                                                if (overlayActive && overlayReady) return@graphicsLayer
                                                val viewport = pager.layoutInfo.pageSize.toFloat().coerceAtLeast(1f)
                                                val v = computeTileVisuals(page, rowIndex, columnIndex, slots, viewport, pager.isScrollInProgress)
                                                alpha = v[0]
                                                scaleX = v[1]
                                                scaleY = v[1]
                                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, 0f)
                                                translationY = -(iconPx / 2f + labelGapPx) * (1f - v[1])
                                                renderEffect = if (alpha > .01f) cachedBlur(v[2]) else null
                                            }) {
                                                HomeAppLabel(
                                                    app.label, shortLabel, labelFontSize, labelLineHeight,
                                                    hovered && !pager.isScrollInProgress && !entranceActive,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(rowHeight * 3)) {
                if (!overlayActive && exitingApps.isNotEmpty() && !pager.isScrollInProgress) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = reserved).clearAndSetSemantics {},
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        listOf(exitingApps.take(4), exitingApps.drop(4).take(5), exitingApps.drop(9))
                            .forEachIndexed { rowIndex, row ->
                                val slots = if (rowIndex == 1) 5 else 4
                                Row(Modifier.width(cell * slots).height(rowHeight)) {
                                    row.forEachIndexed { columnIndex, app ->
                                        val slotIndex = when (rowIndex) {
                                            0 -> columnIndex
                                            1 -> 4 + columnIndex
                                            else -> 9 + columnIndex
                                        }
                                        val gridDx = (columnIndex + .5f) - (slots / 2f)
                                        val gridDy = (rowIndex - 1).toFloat()
                                        val tileCorner = app.iconCornerPercent ?: cornerPercent
                                        val tileShape = remember(tileCorner) { RoundedCornerShape(percent = tileCorner) }
                                        val showInitial = useInitialFallback && app.fallbackInitialIcon != null
                                        val bitmap = if (showInitial) app.fallbackInitialIcon!! else app.icon
                                        val layers = if (showInitial) null else app.iconLayers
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
                                            LayeredIcon(layers?.background ?: bitmap, layers?.foreground, tileShape, Modifier.size(iconSize))
                                            Spacer(Modifier.height(labelGap))
                                            Box(Modifier.width(labelWidth)) {
                                                HomeAppLabel(app.label, app.shortLabel, labelFontSize, labelLineHeight, false)
                                            }
                                        }
                                    }
                                }
                            }
                    }
                }
                key(verticalPaging) {
                    if (verticalPaging) {
                        VerticalPager(
                            state = pager,
                            beyondViewportPageCount = 1,
                            modifier = pagerModifier,
                            pageSpacing = -verticalOverlap, pageContent = pageContent,
                        )
                    } else {
                        HorizontalPager(
                            state = pager,
                            beyondViewportPageCount = 1,
                            modifier = pagerModifier,
                            pageSpacing = cell * (-pageOverlap / 100f), pageContent = pageContent,
                        )
                    }
                }
                if (overlayActive) {
                    val collectStereoFrame = remember(
                        pages, exitingApps, verticalPaging, cellPx, rowHeightPx, iconPx, cornerPercent,
                        labelSizePx, labelWidthPx, labelGapPx, labelLineHeightPx,
                        featherWidthPx, maxDisparityPx, maxBlurPx, entranceMaxBlurPx,
                        stereoEnabled, disparityPercent, retreatDelayPercent, fadeTravelPercent,
                        useInitialFallback,
                    ) {
                        { viewW: Int, viewH: Int, out: HomeStereoBatchState ->
                            val moving = pager.isScrollInProgress
                            val viewport = (if (verticalPaging) viewH else viewW).toFloat().coerceAtLeast(1f)
                            out.reset(if (moving) featherWidthPx else 0f, verticalPaging)
                            val curPage = pager.currentPage
                            val firstPage = if (moving) (curPage - 1).coerceAtLeast(0) else curPage
                            val lastPage = if (moving) (curPage + 1).coerceAtMost(pages.lastIndex) else curPage
                            val contentBlockH = iconPx + labelGapPx + labelLineHeightPx
                            val iconCenterOffsetInRow = (rowHeightPx - contentBlockH) / 2f + iconPx / 2f

                            if (!moving && exitingApps.isNotEmpty()) {
                                for (idx in exitingApps.indices) {
                                    if (idx >= exitSlots.size) break
                                    val e = exitSlots[idx].value.coerceIn(0f, 1f)
                                    if (e <= .008f) continue
                                    val inv = 1f - e
                                    val app = exitingApps[idx]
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
                                    val showInitial = useInitialFallback && app.fallbackInitialIcon != null
                                    tile.icon = (if (showInitial) app.fallbackInitialIcon!! else (app.iconLayers?.background ?: app.icon)).asAndroidBitmap()
                                    tile.foreground = if (showInitial) null else app.iconLayers?.foreground?.asAndroidBitmap()
                                    tile.label = app.shortLabel
                                    tile.centerX = viewW / 2f + gridDx * cellPx - gridDx * cellPx * .24f * inv
                                    tile.centerY = r * rowHeightPx + iconCenterOffsetInRow - gridDy * rowHeightPx * .22f * inv
                                    tile.iconSize = iconPx
                                    tile.cornerPercent = app.iconCornerPercent ?: cornerPercent
                                    tile.labelSizePx = labelSizePx
                                    tile.labelWidthPx = labelWidthPx
                                    tile.labelGapPx = labelGapPx
                                    tile.opacity = e
                                    tile.scale = (1f - .30f * inv).coerceIn(.65f, 1f)
                                    tile.blurPx = entranceMaxBlurPx * .85f * inv
                                    tile.disparityPx = if (stereoEnabled) {
                                        (maxDisparityPx * (disparityPercent / 100f).coerceAtLeast(.5f) * 1.9f) * inv
                                    } else 0f
                                }
                            }

                            for (p in firstPage..lastPage) {
                                val list = pages.getOrNull(p) ?: continue
                                val pageOffset = p - pager.currentPage - pager.currentPageOffsetFraction
                                val pageShift = pageOffset * (viewport + pager.layoutInfo.pageSpacing)
                                for (idx in list.indices) {
                                    val app = list[idx]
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
                                    val v = computeTileVisuals(p, r, c, s, viewport, moving)
                                    if (v[0] <= .008f) continue
                                    val tile = out.nextTile()
                                    val showInitial = useInitialFallback && app.fallbackInitialIcon != null
                                    tile.icon = (if (showInitial) app.fallbackInitialIcon!! else (app.iconLayers?.background ?: app.icon)).asAndroidBitmap()
                                    tile.foreground = if (showInitial) null else app.iconLayers?.foreground?.asAndroidBitmap()
                                    tile.label = app.shortLabel
                                    tile.centerX = viewW / 2f + gridDx * cellPx + (if (verticalPaging) 0f else pageShift) + v[4]
                                    tile.centerY = r * rowHeightPx + iconCenterOffsetInRow + (if (verticalPaging) pageShift else 0f) + v[5]
                                    tile.iconSize = iconPx
                                    tile.cornerPercent = app.iconCornerPercent ?: cornerPercent
                                    tile.labelSizePx = labelSizePx
                                    tile.labelWidthPx = labelWidthPx
                                    tile.labelGapPx = labelGapPx
                                    tile.opacity = v[0]
                                    tile.scale = v[1]
                                    tile.blurPx = v[2]
                                    tile.disparityPx = v[3]
                                }
                            }
                        }
                    }
                    HomeStereoBatchOverlay(
                        modifier = Modifier.matchParentSize(),
                        collectFrame = collectStereoFrame,
                        onReady = { overlayReady = it },
                    )
                }
            }
            if (pages.size > 1) {
                Box(
                    Modifier.padding(horizontal = reserved).height(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    dev.questui.QuestPageControl(
                        pageCount = pages.size,
                        currentPage = pager.currentPage,
                        onPageSelect = { index -> scope.launch { pager.animateScrollToPage(index) } }
                    )
                }
            }
        }
        if (filter == HomeFilter.PHONE && !phoneRuntime.connected) {
            HomePhoneAppsPane(l, Modifier.fillMaxSize())
        }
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
        HomeAccessory(
            "home-tab-bar",
            homeRailPlacement(labels.size, 0.dp, outsideParent = false, shadowPadding = 0.dp),
            Modifier.align(Alignment.CenterStart), shadowPadding = 0.dp,
        ) {
            AnimatedHomeRail(
                appearance, labels, filter.ordinal,
                shadowElevation = 0.dp,
                backgroundOpacity = railOpacity.takeIf { it >= 0 }?.div(100f),
                select = { index ->
                    if (index == HomeFilter.entries.size) {
                        context.startActivity(
                            Intent(context, HomeMenuSettingsWindow::class.java)
                                .setData(Uri.parse("omniquest://home/settings"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT),
                        )
                    } else {
                        filter = HomeFilter.entries[index]
                    }
                },
            ) { index ->
                val tab = HomeFilter.entries.getOrNull(index)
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
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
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
    label: String, shortLabel: String, fontSize: TextUnit, lineHeight: TextUnit, hovered: Boolean,
) {
    var overflows by remember(label) { mutableStateOf(false) }
    val truncated = shortLabel.length < label.length
    val scrolling = hovered && (overflows || truncated)
    val style = MaterialTheme.typography.bodyMedium.copy(
        fontSize = fontSize, lineHeight = lineHeight, fontWeight = FontWeight.Medium, letterSpacing = 0.sp,
    )
    val density = LocalDensity.current
    val widthLimit = if (scrolling && truncated) {
        val width = rememberTextMeasurer().measure(shortLabel, style = style, maxLines = 1, softWrap = false).size.width
        with(density) { width.toDp() }
    } else Dp.Unspecified
    Text(
        if (scrolling) label else shortLabel,
        modifier = Modifier.widthIn(max = widthLimit).fillMaxWidth().then(
            if (scrolling) Modifier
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
                .basicMarquee(iterations = Int.MAX_VALUE)
            else Modifier,
        ),
        color = Color.White,
        textAlign = if (overflows) TextAlign.Start else TextAlign.Center,
        style = style,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Clip,
        onTextLayout = { if (!scrolling) overflows = it.didOverflowWidth },
    )
}

@Composable
private fun HomeAppIcon(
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
