package com.omniquest.app.ui

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.icu.text.BreakIterator
import android.os.Build
import android.os.VibrationEffect
import android.provider.Settings
import android.util.Log
import android.util.LruCache
import android.content.res.Configuration
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.SurfaceControl
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.geometry.Size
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.omniquest.app.homescreen.HomeAppCatalog
import com.omniquest.app.homescreen.LayeredIcon
import com.omniquest.app.homescreen.rememberIconLift
import com.omniquest.app.MainActivity
import com.omniquest.app.homescreen.AppIconLayers
import com.omniquest.app.homescreen.LaunchableApp
import com.omniquest.app.homescreen.buildPhoneFallbackIcon
import com.omniquest.app.R
import com.omniquest.app.nav.QuestNavState
import com.omniquest.app.nav.SubNav
import com.omniquest.app.nav.TopLevelCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

// VisionOS HomeExample constants tuned for OmniQuest panel (no overlap, smooth continuous page fade)
private const val HOME_MIDDLE_ROW_EXTRA_TRAVEL = 0.22f
private const val HOME_ICON_TEXTURE_SIZE = 256
private const val ICON_SIZE_PERCENT = 87
private const val LABEL_SIZE_SP = 14
private const val ICON_CORNER_PERCENT = 50
private const val EDGE_BLUR_PERCENT = 55
private const val RING_STAGGER_MS = 75

private data class ToolAdaptiveLayers(
    val background: ImageBitmap,
    val foreground: ImageBitmap
)

private data class ToolPalette(
    val top: Color,
    val mid: Color,
    val bottom: Color
)

private data class ToolHomeEntry(
    val id: String,
    val label: String,
    val shortLabel: String = label.firstHomeLabelCharacters(),
    val drawableLayers: Pair<Int, Int>? = null, // (backgroundRes, foregroundRes) from original repo
    val adaptivePalette: ToolPalette? = null,
    val foregroundVector: ImageVector? = null,
    val opensMainSection: Boolean = false,
    val externalIcon: ImageBitmap? = null,
    val onOpen: (Context) -> Unit
)

private val toolPalettes: Map<String, ToolPalette> = mapOf(
    "homescreen" to ToolPalette(Color(0xFF5AC8FA), Color(0xFF0A84FF), Color(0xFF1D3B8B)),
    "qgo" to ToolPalette(Color(0xFFFF9F0A), Color(0xFFFF5E3A), Color(0xFF9C1F0E)),
    "phonecast" to ToolPalette(Color(0xFF38BDF8), Color(0xFF2563EB), Color(0xFF1E3A8A)),
    "keymapper" to ToolPalette(Color(0xFFAF52DE), Color(0xFF7B2CBF), Color(0xFF3C096C)),
    "accessibility" to ToolPalette(Color(0xFF34D399), Color(0xFF059669), Color(0xFF064E3B)),
    "omniguard" to ToolPalette(Color(0xFF38BDF8), Color(0xFF0284C7), Color(0xFF0C4A6E)),
    "appvolume" to ToolPalette(Color(0xFF00C7BE), Color(0xFF0A84FF), Color(0xFF004080)),
    "omnifiles" to ToolPalette(Color(0xFF72D2FF), Color(0xFF289DF2), Color(0xFF0E68B5))
)

private fun Drawable.rasterAdaptiveLayer(inset: Int): ImageBitmap {
    val bitmap = Bitmap.createBitmap(HOME_ICON_TEXTURE_SIZE, HOME_ICON_TEXTURE_SIZE, Bitmap.Config.ARGB_8888)
    val original = copyBounds()
    try {
        setBounds(inset, inset, HOME_ICON_TEXTURE_SIZE - inset, HOME_ICON_TEXTURE_SIZE - inset)
        if (this is BitmapDrawable) setFilterBitmap(true)
        draw(Canvas(bitmap))
    } finally {
        bounds = original
    }
    return bitmap.asImageBitmap()
}

private fun loadDrawableLayers(context: Context, bgRes: Int, fgRes: Int): ToolAdaptiveLayers? {
    val bg = ContextCompat.getDrawable(context, bgRes) ?: return null
    val fg = ContextCompat.getDrawable(context, fgRes) ?: return null
    val adaptiveInset = -HOME_ICON_TEXTURE_SIZE / 4
    return ToolAdaptiveLayers(
        background = bg.rasterAdaptiveLayer(inset = 0),
        foreground = fg.rasterAdaptiveLayer(inset = adaptiveInset)
    )
}

private data class DrawableIconKey(val background: Int, val foreground: Int, val configuration: Configuration)
private data class VectorIconKey(val palette: ToolPalette, val vector: ImageVector, val density: Float, val fontScale: Float)

private val drawableIconCache = LruCache<DrawableIconKey, ToolAdaptiveLayers>(8)
private val vectorIconCache = LruCache<VectorIconKey, ToolAdaptiveLayers>(32)

@Composable
private fun rememberDrawableAdaptiveLayers(resources: Pair<Int, Int>): ToolAdaptiveLayers? {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val (background, foreground) = resources
    val cacheKey = remember(resources, configuration) {
        DrawableIconKey(background, foreground, Configuration(configuration))
    }
    return key(cacheKey, context) {
        val layers by produceState(drawableIconCache.get(cacheKey)) {
            if (value == null) {
                value = withContext(Dispatchers.IO) {
                    loadDrawableLayers(context, background, foreground)?.also {
                        drawableIconCache.put(cacheKey, it)
                    }
                }
            }
        }
        layers
    }
}

@Composable
private fun rememberVectorAdaptiveLayers(
    palette: ToolPalette,
    vector: ImageVector
): ToolAdaptiveLayers {
    val density = LocalDensity.current
    val cacheKey = remember(palette, vector, density) {
        VectorIconKey(palette, vector, density.density, density.fontScale)
    }
    val painter = rememberVectorPainter(vector)
    return remember(cacheKey) {
        vectorIconCache.get(cacheKey)?.let { return@remember it }
        val sizePx = HOME_ICON_TEXTURE_SIZE
        val sizeF = sizePx.toFloat()

        // Layer 1: Adaptive Background gradient disc
        val bgBitmap = ImageBitmap(sizePx, sizePx)
        CanvasDrawScope().draw(
            density = density,
            layoutDirection = LayoutDirection.Ltr,
            canvas = androidx.compose.ui.graphics.Canvas(bgBitmap),
            size = Size(sizeF, sizeF)
        ) {
            drawRect(
                brush = Brush.verticalGradient(
                    0.0f to palette.top,
                    0.52f to palette.mid,
                    1.0f to palette.bottom
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    0.0f to Color.White.copy(alpha = 0.22f),
                    0.68f to Color.Transparent,
                    center = Offset(sizeF * 0.5f, sizeF * 0.28f),
                    radius = sizeF * 0.72f
                )
            )
        }

        // Layer 2: Adaptive Foreground crisp white glyph
        val fgBitmap = ImageBitmap(sizePx, sizePx)
        val glyphPx = sizeF * 0.48f
        val offset = (sizeF - glyphPx) / 2f
        CanvasDrawScope().draw(
            density = density,
            layoutDirection = LayoutDirection.Ltr,
            canvas = androidx.compose.ui.graphics.Canvas(fgBitmap),
            size = Size(sizeF, sizeF)
        ) {
            translate(left = offset, top = offset) {
                with(painter) {
                    draw(
                        size = Size(glyphPx, glyphPx),
                        colorFilter = ColorFilter.tint(Color.White)
                    )
                }
            }
        }

        ToolAdaptiveLayers(background = bgBitmap, foreground = fgBitmap).also { vectorIconCache.put(cacheKey, it) }
    }
}

@Composable
internal fun rememberHomeShortcutIcon(toolId: String, vector: ImageVector): AppIconLayers {
    val layers = rememberVectorAdaptiveLayers(
        palette = toolPalettes.getValue(toolId),
        vector = vector
    )
    return remember(layers) {
        AppIconLayers(layers.background, layers.foreground)
    }
}

@Composable
private fun rememberToolCatalog(includeLauncher: Boolean): List<List<ToolHomeEntry>> {
    val keyMapperLabel = androidx.compose.ui.res.stringResource(com.omniquest.app.R.string.omnikey_name)
    val sections = remember { TopLevelCategory.Tools.subNav.associateBy(SubNav::id) }

    val primaryEntries = remember(sections, includeLauncher, keyMapperLabel) {
        listOf(
            // 第一排（4）：系统与权限核心
            ToolHomeEntry(
                id = "shizuku",
                label = "Shizuku",
                drawableLayers = R.drawable.ic_tool_shizuku_background to R.drawable.ic_tool_shizuku_foreground,
                onOpen = { openToolWindow(it, "shizuku") }
            ),
            ToolHomeEntry(
                id = "installerx",
                label = "InstallerX",
                drawableLayers = R.drawable.ic_tool_installerx_background to R.drawable.ic_tool_installerx,
                onOpen = { openToolWindow(it, "installerx") }
            ),
            ToolHomeEntry(
                id = "appops",
                label = "AppOpsNext",
                drawableLayers = R.drawable.ic_tool_appops_background to R.drawable.ic_tool_appops_foreground,
                onOpen = { openToolWindow(it, "appops") }
            ),
            ToolHomeEntry(
                id = "accessibility",
                label = "无障碍管理",
                adaptivePalette = toolPalettes["accessibility"] ?: ToolPalette(Color(0xFF34D399), Color(0xFF059669), Color(0xFF064E3B)),
                foregroundVector = sections["accessibility"]?.icon ?: Icons.Rounded.AccessibilityNew,
                onOpen = { openToolWindow(it, "accessibility") }
            ),
            // 第二排（5）：性能与日常工具
            ToolHomeEntry(
                id = "qgo",
                label = "OmniBoost",
                adaptivePalette = toolPalettes["qgo"] ?: ToolPalette(Color(0xFFFF9F0A), Color(0xFFFF5E3A), Color(0xFF9C1F0E)),
                foregroundVector = sections["qgo"]?.icon,
                onOpen = { openToolWindow(it, "qgo") }
            ),
            ToolHomeEntry(
                id = "phonecast",
                label = "OmniLink",
                adaptivePalette = toolPalettes["phonecast"] ?: ToolPalette(Color(0xFF38BDF8), Color(0xFF2563EB), Color(0xFF1E3A8A)),
                foregroundVector = sections["phonecast"]?.icon,
                onOpen = { openToolWindow(it, "phonecast") }
            ),
            ToolHomeEntry(
                id = "omnifiles",
                label = "文件管理",
                adaptivePalette = toolPalettes["omnifiles"] ?: ToolPalette(Color(0xFF72D2FF), Color(0xFF289DF2), Color(0xFF0E68B5)),
                foregroundVector = Icons.Rounded.Folder,
                onOpen = { openToolWindow(it, "omnifiles") }
            ),
            ToolHomeEntry(
                id = "appvolume",
                label = "应用音量",
                adaptivePalette = toolPalettes["appvolume"] ?: ToolPalette(Color(0xFF00C7BE), Color(0xFF0A84FF), Color(0xFF004080)),
                foregroundVector = sections["appvolume"]?.icon,
                onOpen = { openToolWindow(it, "appvolume") }
            ),
            ToolHomeEntry(
                id = "keymapper",
                label = keyMapperLabel,
                adaptivePalette = toolPalettes["keymapper"] ?: ToolPalette(Color(0xFFAF52DE), Color(0xFF7B2CBF), Color(0xFF3C096C)),
                foregroundVector = sections["keymapper"]?.icon,
                onOpen = { openToolWindow(it, "keymapper") }
            ),
            // 第三排（3+）：守护、空间扩展与外部工具
            ToolHomeEntry(
                id = "omniguard",
                label = "智域守护",
                adaptivePalette = toolPalettes["omniguard"] ?: ToolPalette(Color(0xFF38BDF8), Color(0xFF0284C7), Color(0xFF0C4A6E)),
                foregroundVector = sections["omniguard"]?.icon ?: Icons.Rounded.Shield,
                onOpen = { openToolWindow(it, "omniguard") }
            ),
            ToolHomeEntry(
                id = "homescreen",
                label = "Omni启动器",
                adaptivePalette = toolPalettes["homescreen"] ?: ToolPalette(Color(0xFF5AC8FA), Color(0xFF0A84FF), Color(0xFF1D3B8B)),
                foregroundVector = sections["homescreen"]?.icon,
                onOpen = { openToolWindow(it, "homescreen") }
            ),
            ToolHomeEntry(
                id = "omnispace",
                label = "OmniSpace HUD",
                adaptivePalette = ToolPalette(Color(0xFF7DD3FC), Color(0xFF2563EB), Color(0xFF172554)),
                foregroundVector = Icons.Rounded.AutoAwesome,
                onOpen = ::openOmniSpaceHud,
            )
        ).filterNot { !includeLauncher && it.id == "homescreen" }
    }

    return remember(primaryEntries) {
        primaryEntries.chunked(13)
    }
}

private fun openOmniSpaceHud(context: Context) {
    val intent = Intent(Intent.ACTION_MAIN)
        .setClassName("com.mashiro.omniquest.omnispace", "com.omniquest.omnispace.OmniSpaceHudActivity")
        .addCategory("com.oculus.intent.category.VR")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        .putExtra("com.omniquest.omnispace.RETURN_PACKAGE", context.packageName)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.omnispace_install_required, Toast.LENGTH_LONG).show()
    }
}

@Composable
internal fun rememberHomeToolPages(): List<List<LaunchableApp>> {
    val context = LocalContext.current
    val catalog = rememberToolCatalog(includeLauncher = false)
    val pages = remember(catalog) { catalog.flatten().chunked(13) }
    return pages.map { entries ->
        entries.map { entry ->
            key(entry.id) {
                val layers = entry.drawableLayers?.let { rememberDrawableAdaptiveLayers(it) }
                    ?: entry.foregroundVector?.let {
                        rememberVectorAdaptiveLayers(
                            entry.adaptivePalette ?: ToolPalette(Color(0xFF4A90E2), Color(0xFF2B6CB0), Color(0xFF1A365D)),
                            it
                        )
                    }
                val iconLayers = layers?.let {
                    AppIconLayers(it.background, it.foreground)
                }
                val icon = layers?.background ?: remember(entry.id, entry.label) {
                    buildPhoneFallbackIcon(entry.label, entry.id)
                }
                remember(entry, iconLayers, icon, context) {
                    LaunchableApp(
                        label = entry.label,
                        icon = icon,
                        iconLayers = iconLayers,
                        component = ComponentName(context.packageName, "OMNI_TOOL_${entry.id}"),
                        immersive = false,
                        isSystem = false,
                        iconCornerPercent = ICON_CORNER_PERCENT,
                        shortLabel = entry.shortLabel,
                        onLaunch = { launcher ->
                            entry.onOpen(launcher)
                            if (entry.opensMainSection) {
                                launcher.startActivity(Intent(launcher, MainActivity::class.java)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                            }
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ToolsHomeScreen() {
    val context = LocalContext.current
    val view = LocalView.current
    val activity = LocalActivity.current
    val mainActivity = activity as? MainActivity
    val homeActivity = activity as? com.omniquest.app.homescreen.HomeScreenWindow
    val iconBounds = remember { mutableMapOf<String, ComposeRect>() }
    var hoveredIcon by remember { mutableStateOf<String?>(null) }

    // Exact circular hover hit-testing + Quest controller haptic feedback from HomeExample.kt
    DisposableEffect(activity, view) {
        val onHover: (MotionEvent) -> Unit = { event ->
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
                        context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1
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
        mainActivity?.onToolIconHoverEvent = onHover
        homeActivity?.onIconHoverEvent = onHover
        onDispose {
            mainActivity?.onToolIconHoverEvent = null
            homeActivity?.onIconHoverEvent = null
        }
    }

    val builtInPages = rememberToolCatalog(includeLauncher = true)
    val installed by HomeAppCatalog.apps.collectAsState()
    val pages = remember(builtInPages, installed) {
        val externalTools = installed.orEmpty().filter { it.isExternalTool }.map { app ->
            ToolHomeEntry(
                id = app.component.flattenToString(),
                label = app.label,
                shortLabel = app.shortLabel,
                externalIcon = app.icon,
                onOpen = { launcher ->
                    try {
                        app.launch(launcher)
                    } catch (_: ActivityNotFoundException) {
                        HomeAppCatalog.refresh()
                        Toast.makeText(launcher, R.string.omni_external_tool_unavailable, Toast.LENGTH_SHORT).show()
                    } catch (_: SecurityException) {
                        HomeAppCatalog.refresh()
                        Toast.makeText(launcher, R.string.omni_external_tool_unavailable, Toast.LENGTH_SHORT).show()
                    }
                },
            )
        }
        (builtInPages.flatten() + externalTools).chunked(13)
    }
    val pager = rememberPagerState { pages.size.coerceAtLeast(1) }
    val scope = rememberCoroutineScope()
    val iconShape = remember { RoundedCornerShape(percent = ICON_CORNER_PERCENT) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val showStatusPill = mainActivity != null
        val topStatusInset = if (showStatusPill) 46.dp else 0.dp
        val contentHeight = (maxHeight - topStatusInset).coerceAtLeast(1.dp)
        val reserved = 32.dp
        val gridViewport = maxWidth.coerceAtMost(1280.dp)
        val width = (gridViewport - reserved * 2).coerceIn(150.dp, 1200.dp)
        val baseCell = width / 5
        val baseRowHeight = (contentHeight * 0.285f).coerceIn(82.dp, 208.dp)
        val pagerHeight = (contentHeight - if (pages.size > 1) 36.dp else 0.dp).coerceAtLeast(1.dp)
        val cell = baseCell
        val rowHeight = baseRowHeight.coerceAtMost(pagerHeight / 3)
        val maxIconSize = (baseCell * 0.68f).coerceIn(24.dp, 136.dp).coerceAtMost(baseRowHeight - 42.dp)
        val iconSize = (maxIconSize * (ICON_SIZE_PERCENT / 100f)).coerceAtMost(
            minOf(cell - 4.dp, rowHeight - (LABEL_SIZE_SP + 12).dp).coerceAtLeast(1.dp)
        )
        val labelGap = 8.dp
        val labelWidth = cell - 8.dp
        val labelFontSize = LABEL_SIZE_SP.sp
        val labelLineHeight = (LABEL_SIZE_SP + 4).sp
        val density = LocalDensity.current
        val cellPx = with(density) { cell.toPx() }
        val iconPx = with(density) { iconSize.toPx() }
        val labelGapPx = with(density) { labelGap.toPx() }
        val rowHeightPx = with(density) { rowHeight.toPx() }
        val featherWidthPx = iconPx * 0.396f
        val maxBlurPx = with(density) { (0.22f * EDGE_BLUR_PERCENT).dp.toPx() }
        val entranceMaxBlurPx = with(density) { 18.dp.toPx() }

        val blurCache = remember { HashMap<Int, BlurEffect>(24) }
        fun cachedBlur(px: Float): BlurEffect? {
            val bucket = px.toInt().coerceIn(0, 32)
            if (bucket <= 0) return null
            return blurCache.getOrPut(bucket) { BlurEffect(bucket.toFloat(), bucket.toFloat(), TileMode.Decal) }
        }

        // Exact center-out radial elastic entrance animation from HomeExample
        val entranceSlots = remember { List(13) { Animatable(0f) } }
        var entranceActive by remember { mutableStateOf(true) }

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
            val dx = (c + 0.5f) - (s / 2f)
            val dy = (r - 1).toFloat()
            return hypot(dx, dy * 1.12f)
        }

        LaunchedEffect(Unit) {
            entranceActive = true
            entranceSlots.forEach { it.snapTo(0f) }
            withFrameNanos { }
            withFrameNanos { }
            val jobs = List(13) { slot ->
                val dist = slotDistance(slot)
                launch {
                    delay(20L + (dist * RING_STAGGER_MS.toFloat()).toLong())
                    entranceSlots[slot].animateTo(
                        1f,
                        animationSpec = spring(dampingRatio = 0.66f, stiffness = 210f)
                    )
                }
            }
            jobs.forEach { it.join() }
            entranceActive = false
        }

        fun rowOffsetPx(rowIndex: Int, pageOffset: Float): Float =
            if (rowIndex == 1) pageOffset * cellPx * HOME_MIDDLE_ROW_EXTRA_TRAVEL else 0f

        fun computeTileVisuals(
            page: Int,
            rowIndex: Int,
            columnIndex: Int,
            slots: Int
        ): FloatArray {
            val slotIndex = when (rowIndex) {
                0 -> columnIndex
                1 -> 4 + columnIndex
                else -> 9 + columnIndex
            }
            val gridDx = (columnIndex + 0.5f) - (slots / 2f)
            val gridDy = (rowIndex - 1).toFloat()
            val radialDistance = hypot(gridDx, gridDy * 1.12f)
            val pageOffset = page - pager.currentPage - pager.currentPageOffsetFraction
            val absOffset = kotlin.math.abs(pageOffset)

            // Smooth continuous page transition: reaches 0 opacity before page settles (no sudden pop/disappear)
            val pageProgress = (absOffset / 0.82f).coerceIn(0f, 1f)
            val fade = pageProgress * pageProgress * (3f - 2f * pageProgress)

            val e = if (page == pager.currentPage && slotIndex in entranceSlots.indices) entranceSlots[slotIndex].value else 1f
            val inv = 1f - e
            val invPos = inv.coerceAtLeast(0f)
            val baseOpacity = 1f - fade
            val animAlpha = (e * 1.45f).coerceIn(0f, 1f)
            val animScale = (1f + (0.42f + 0.06f * radialDistance) * inv).coerceIn(0.75f, 1.85f)
            val animBlur = entranceMaxBlurPx * invPos * invPos
            val animTx = gridDx * cellPx * 0.45f * inv
            val animTy = gridDy * rowHeightPx * 0.40f * inv
            val opacity = baseOpacity * animAlpha
            val scale = (1f - 0.16f * fade) * animScale
            val blurPx = maxBlurPx * fade + animBlur
            val tx = rowOffsetPx(rowIndex, pageOffset) + animTx
            val ty = animTy
            return floatArrayOf(opacity, scale, blurPx, tx, ty)
        }

        if (showStatusPill) {
            ToolsHomeStatusPill(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp)
            )
        }

        Column(
            Modifier
                .align(Alignment.Center)
                .padding(top = topStatusInset)
                .fillMaxWidth()
                .heightIn(max = contentHeight),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val pagerModifier = Modifier
                .fillMaxWidth()
                .height(rowHeight * 3)
                .graphicsLayer {
                    compositingStrategy = if (pager.isScrollInProgress) {
                        CompositingStrategy.Offscreen
                    } else CompositingStrategy.Auto
                }
                .drawWithCache {
                    val axisSize = size.width.coerceAtLeast(1f)
                    val feather = (featherWidthPx / axisSize).coerceAtMost(0.10f)
                    val stops = arrayOf(
                        0f to Color.Transparent,
                        feather to Color.Black,
                        1f - feather to Color.Black,
                        1f to Color.Transparent
                    )
                    val mask = Brush.horizontalGradient(*stops, endX = axisSize)
                    onDrawWithContent {
                        drawContent()
                        if (pager.isScrollInProgress && feather > 0f) {
                            drawRect(mask, blendMode = BlendMode.DstIn)
                        }
                    }
                }

            HorizontalPager(
                state = pager,
                modifier = pagerModifier,
                pageSpacing = 28.dp
            ) { page ->
                val current = pages.getOrNull(page).orEmpty()
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = reserved),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    listOf(current.take(4), current.drop(4).take(5), current.drop(9)).forEachIndexed { rowIndex, row ->
                        val slots = if (rowIndex == 1) 5 else 4
                        Row(
                            Modifier
                                .width(cell * slots)
                                .height(rowHeight),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            row.forEachIndexed { columnIndex, entry ->
                                key(entry.id) {
                                    var held by remember { mutableStateOf(false) }
                                    val interaction = remember { MutableInteractionSource() }
                                    val hovered = hoveredIcon == entry.id

                                    DisposableEffect(entry.id) {
                                        onDispose {
                                            iconBounds.remove(entry.id)
                                            if (hoveredIcon == entry.id) hoveredIcon = null
                                        }
                                    }

                                    val lift = rememberIconLift(hovered || held, dampingRatio = 0.82f)

                                    val layers = entry.drawableLayers?.let { rememberDrawableAdaptiveLayers(it) }
                                        ?: entry.foregroundVector?.let { vector ->
                                            rememberVectorAdaptiveLayers(
                                                palette = entry.adaptivePalette ?: ToolPalette(Color(0xFF4A90E2), Color(0xFF2B6CB0), Color(0xFF1A365D)),
                                                vector = vector
                                            )
                                        }

                                    val visuals by remember(page, rowIndex, columnIndex, slots, cellPx, rowHeightPx, maxBlurPx, entranceMaxBlurPx) {
                                        derivedStateOf {
                                            computeTileVisuals(page, rowIndex, columnIndex, slots)
                                        }
                                    }

                                    Column(
                                        Modifier
                                            .size(cell, rowHeight)
                                            .graphicsLayer {
                                                val v = visuals
                                                translationX = v[3]
                                                translationY = v[4]
                                            },
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Box(
                                            Modifier
                                                .size(iconSize)
                                                .onGloballyPositioned { iconBounds[entry.id] = it.boundsInWindow() }
                                        ) {
                                            Box(
                                                Modifier
                                                    .matchParentSize()
                                                    .graphicsLayer {
                                                        val v = visuals
                                                        alpha = v[0]
                                                        scaleX = v[1]
                                                        scaleY = v[1]
                                                        renderEffect = if (alpha > 0.01f) cachedBlur(v[2]) else null
                                                    }
                                            ) {
                                                if (layers != null) ToolHomeIcon(
                                                    layers = layers,
                                                    size = iconSize,
                                                    iconShape = iconShape,
                                                    cornerPercent = ICON_CORNER_PERCENT,
                                                    lift = lift.progress,
                                                    lifted = lift.lifted,
                                                    allowSpatialLift = !pager.isScrollInProgress && page == pager.currentPage && !entranceActive
                                                ) else if (entry.externalIcon != null) {
                                                    Image(
                                                        entry.externalIcon,
                                                        contentDescription = null,
                                                        modifier = Modifier.fillMaxSize().clip(iconShape),
                                                        filterQuality = FilterQuality.High,
                                                    )
                                                }
                                            }
                                            Box(
                                                Modifier
                                                    .fillMaxSize()
                                                    .clip(iconShape)
                                                    .combinedClickable(
                                                        interactionSource = interaction,
                                                        indication = null,
                                                        role = Role.Button,
                                                        onLongClickLabel = "浮起图标",
                                                        onLongClick = { held = !held },
                                                        onClick = {
                                                            held = false
                                                            entry.onOpen(context)
                                                        }
                                                    )
                                                    .semantics { contentDescription = entry.label }
                                            )
                                        }
                                        Spacer(Modifier.height(labelGap))
                                        Box(
                                            Modifier
                                                .width(labelWidth)
                                                .graphicsLayer {
                                                    val v = visuals
                                                    alpha = v[0]
                                                    scaleX = v[1]
                                                    scaleY = v[1]
                                                    transformOrigin = TransformOrigin(0.5f, 0f)
                                                    translationY = -(iconPx / 2f + labelGapPx) * (1f - v[1])
                                                }
                                        ) {
                                            ToolHomeLabel(
                                                label = entry.label,
                                                shortLabel = entry.shortLabel,
                                                fontSize = labelFontSize,
                                                lineHeight = labelLineHeight,
                                                hovered = hovered && !pager.isScrollInProgress && !entranceActive
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (pages.size > 1) {
                Box(
                    Modifier.padding(horizontal = reserved).height(36.dp),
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
    }
}

/**
 * Exact 1:1 port of HomeExample.kt `HomeAppIcon` + `HomeIconDepthSurface`:
 * - Background stays clipped on panel.
 * - Foreground casts blurred drop shadow and lifts in true Horizon OS Z-depth via `SurfaceControlExt.setPoseZPixels`.
 */
@Composable
private fun ToolHomeIcon(
    layers: ToolAdaptiveLayers,
    size: Dp,
    iconShape: Shape,
    cornerPercent: Int,
    lift: State<Float>,
    lifted: Boolean,
    allowSpatialLift: Boolean
) {
    var spatial by remember { mutableStateOf(false) }
    val keepSurface by remember(lift) { derivedStateOf { lift.value > 0.001f } }
    val raised = lifted || keepSurface
    LaunchedEffect(raised, allowSpatialLift) { if (!raised || !allowSpatialLift) spatial = false }

    if (!raised) {
        LayeredIcon(layers.background, layers.foreground, iconShape, Modifier.size(size))
        return
    }

    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Image(
            layers.background,
            contentDescription = null,
            modifier = Modifier.fillMaxSize().clip(iconShape),
            filterQuality = FilterQuality.High
        )

        Image(
            layers.foreground,
            contentDescription = null,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val amount = lift.value.coerceIn(0f, 1f)
                    alpha = amount * 0.18f
                    translationX = 3.dp.toPx() * amount
                    translationY = 5.dp.toPx() * amount
                }
                .blur(6.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded),
            colorFilter = ColorFilter.tint(Color.Black),
            filterQuality = FilterQuality.High
        )

        Image(
            layers.foreground,
            contentDescription = null,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val amount = lift.value.coerceIn(0f, 1.08f)
                    translationY = -8.dp.toPx() * amount
                    alpha = if (spatial && allowSpatialLift) 0f else 1f
                    shape = iconShape
                    clip = true
                },
            filterQuality = FilterQuality.High
        )

        if (raised && allowSpatialLift) {
            ToolIconDepthSurface(
                icon = layers.foreground,
                lift = lift,
                layered = true,
                cornerPercent = cornerPercent,
                modifier = Modifier.matchParentSize(),
                onReady = { spatial = it }
            )
        }
    }
}

@Composable
private fun ToolIconDepthSurface(
    icon: ImageBitmap,
    lift: State<Float>,
    layered: Boolean,
    cornerPercent: Int,
    modifier: Modifier,
    onReady: (Boolean) -> Unit
) {
    key(cornerPercent) {
        AndroidView(
            modifier = modifier,
            factory = { context -> ToolIconDepthView(context, icon, layered, cornerPercent, onReady) },
            update = { it.setLift(lift.value) }
        )
    }
}

private class ToolIconDepthView(
    context: Context,
    icon: ImageBitmap,
    private val layered: Boolean,
    private val cornerPercent: Int,
    onReady: (Boolean) -> Unit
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
            Log.i("ToolIconDepth", "Depth transaction failed", it)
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
                "setPoseZPixels",
                SurfaceControl::class.java,
                SurfaceControl.Transaction::class.java,
                Int::class.javaPrimitiveType
            )
            depthControl = control
            depthMethod = operation
            setLift(lift)
            depthControl != null
        }.onFailure { Log.i("ToolIconDepth", "Depth unavailable", it) }.getOrDefault(false)

        if (!depthSet) {
            ready(false)
            return
        }
        val rendered = runCatching {
            val canvas = holder.lockCanvas() ?: return@runCatching false
            try {
                canvas.drawColor(android.graphics.Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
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
        ready(rendered)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        depthControl = null
        lastDepth = null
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
private fun ToolHomeLabel(
    label: String,
    shortLabel: String,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    hovered: Boolean
) {
    var overflows by remember(label) { mutableStateOf(false) }
    val truncated = shortLabel.length < label.length
    val scrolling = hovered && (overflows || truncated)
    val style = MaterialTheme.typography.bodyMedium.copy(
        fontSize = fontSize,
        lineHeight = lineHeight,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.sp
    )
    val density = LocalDensity.current
    val widthLimit = if (scrolling && truncated) {
        val width = rememberTextMeasurer().measure(shortLabel, style = style, maxLines = 1, softWrap = false).size.width
        with(density) { width.toDp() }
    } else Dp.Unspecified
    Text(
        if (scrolling) label else shortLabel,
        modifier = Modifier
            .widthIn(max = widthLimit)
            .fillMaxWidth()
            .then(
                if (scrolling) {
                    Modifier
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithCache {
                            val fade = (12.dp.toPx() / size.width.coerceAtLeast(1f)).coerceAtMost(0.25f)
                            val mask = Brush.horizontalGradient(
                                0f to Color.Transparent,
                                fade to Color.Black,
                                1f - fade to Color.Black,
                                1f to Color.Transparent,
                                endX = size.width.coerceAtLeast(1f)
                            )
                            onDrawWithContent {
                                drawContent()
                                drawRect(mask, blendMode = BlendMode.DstIn)
                            }
                        }
                        .basicMarquee(iterations = Int.MAX_VALUE)
                } else Modifier
            ),
        color = Color.White,
        textAlign = if (overflows) TextAlign.Start else TextAlign.Center,
        style = style,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Clip,
        onTextLayout = { if (!scrolling) overflows = it.didOverflowWidth }
    )
}

@Composable
private fun ToolsHomeStatusPill(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val container = remember(context) { com.omniquest.app.OmniContainer.get(context) }
    val shizukuStatus by container.shizuku.status.collectAsState()
    val adbState by container.commandGateway.connectionState.collectAsState()
    val telemetry by container.latestTelemetry.collectAsState()

    val isPrivileged = shizukuStatus.connected || adbState == com.omniquest.core.model.AdbConnectionState.CONNECTED
    val statusLabel = when {
        shizukuStatus.connected -> "Shizuku 已连接"
        adbState == com.omniquest.core.model.AdbConnectionState.CONNECTED -> "ADB 已连接"
        else -> "特权未连接"
    }
    val dotColor = if (isPrivileged) Color(0xFF34D399) else Color(0xFFFBBF24)
    val batteryText = if (telemetry.batteryPercent > 0) {
        val bolt = if (telemetry.isCharging) "⚡" else ""
        "$bolt${telemetry.batteryPercent}%"
    } else "--"
    val tempText = if (telemetry.batteryTempC > 0f) "%.1f°C".format(telemetry.batteryTempC) else "--"

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color.White.copy(alpha = 0.10f))
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(999.dp))
            .clickable {
                if (!isPrivileged) {
                    openToolWindow(context, "shizuku")
                } else {
                    QuestNavState.select(TopLevelCategory.Overview)
                }
            }
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = statusLabel,
                color = Color.White.copy(alpha = 0.92f),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium
            )
        }
        Text("·", color = Color.White.copy(alpha = 0.35f), style = MaterialTheme.typography.labelMedium)
        Text(
            text = "电量 $batteryText",
            color = Color.White.copy(alpha = 0.80f),
            style = MaterialTheme.typography.labelMedium
        )
        Text("·", color = Color.White.copy(alpha = 0.35f), style = MaterialTheme.typography.labelMedium)
        Text(
            text = tempText,
            color = Color.White.copy(alpha = 0.80f),
            style = MaterialTheme.typography.labelMedium
        )
    }
}
