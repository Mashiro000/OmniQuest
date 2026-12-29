package com.omniquest.app.ui

import android.os.Build
import androidx.annotation.IdRes
import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.flow.collect
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.List
import com.omniquest.app.R
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.omniquest.app.nav.QuestNavState
import kotlin.math.abs
import kotlinx.coroutines.launch

enum class LiquidGlassPreset { HERO, TILE }

internal val LocalGlassPointer = staticCompositionLocalOf<GlassPointer?> { null }

internal class GlassPointer {
    var panel: LayoutCoordinates? = null
    var position by mutableStateOf<Offset?>(null)
        private set

    fun observe(event: PointerEvent) {
        val change = event.changes.firstOrNull() ?: return
        when {
            event.type == PointerEventType.Exit || change.type == PointerType.Touch -> position = null
            event.type == PointerEventType.Enter || event.type == PointerEventType.Move ||
                event.type == PointerEventType.Press -> position = panel?.takeIf { it.isAttached }
                    ?.localToRoot(change.position)
        }
    }
}


private class GlassMotion {
    val aim = Animatable(Offset.Zero, Offset.VectorConverter)
    val hover = Animatable(0f)
    val press = Animatable(0f)
    var localControl by mutableStateOf(false)
}

@Composable
fun LiquidGlassIcon(
    @IdRes iconRes: Int,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 128.dp,
    preset: LiquidGlassPreset = LiquidGlassPreset.HERO,
    ambientKeyColor: Color = Color(0xFF66B2FF),
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val effects = enabled && Build.VERSION.SDK_INT >= 33 &&
        QuestNavState.animationsEnabled && !QuestNavState.lowOverheadMode
    val motion = remember(iconRes, enabled, effects) { GlassMotion() }
    val useLite = QuestNavState.liteGlassIcons
    var fallback by remember(iconRes, useLite) { mutableStateOf(false) }
    val pointer = LocalGlassPointer.current
    var gaze by remember(motion) { mutableStateOf(Offset.Zero) }
    var center by remember { mutableStateOf(Offset.Zero) }
    var radius by remember { mutableFloatStateOf(1f) }
    val tracking = effects && pointer != null && !fallback
    if (tracking) LaunchedEffect(motion, pointer) {
        fun target(): Offset {
            val pos = pointer?.position ?: return Offset.Zero
            if (motion.localControl) return Offset.Zero
            val reach = (radius * 4.0f).coerceAtLeast(1f)
            val dx = ((pos.x - center.x) / reach).coerceIn(-1f, 1f)
            // Always look left/right toward the pointer anywhere on the main panel.
            return Offset(dx, 0f)
        }
        // Sample the latest target on each frame. Rapid hover events must not restart
        // the animation before it gets its first frame. Sleep once the gaze settles.
        snapshotFlow { target() }.collect {
            if (it != Offset.Zero && (it - gaze).getDistance() < GlassTuning.DEAD_ZONE) return@collect
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val next = target()
                val diff = next - gaze
                if (diff.getDistance() < GlassTuning.EPSILON) {
                    gaze = next
                    break
                }
                gaze += diff * (1f - kotlin.math.exp((last - now) / 68_000_000f))
                last = now
            }
        }
    }
    val hero = preset == LiquidGlassPreset.HERO
    val tilt = GlassTuning.MAX_TILT
    val click = if (onClick == null) Modifier else Modifier.clickable(enabled = enabled, onClick = onClick)
    val sampleScale = if (fallback) 1f else GlassTuning.SAMPLE_SCALE
    val bounds = if (tracking) Modifier.onGloballyPositioned {
        val half = Offset(it.size.width * .5f, it.size.height * .5f)
        center = it.localToRoot(half)
        radius = half.x.coerceAtLeast(1f)
    } else Modifier
    val halo = rememberGlassHalo(ambientKeyColor, hero, fallback)
    val viewport = modifier.size(size).then(halo).then(bounds).then(click).pointerInput(motion) {
            if (!enabled) return@pointerInput
            kotlinx.coroutines.coroutineScope {
                var target = Offset.Zero
                var inside = false
                var down = false
                var origin = Offset.Zero
                var startAim = Offset.Zero
                val spec = spring<Float>(GlassTuning.DAMPING, GlassTuning.STIFFNESS, .001f)
                val follow = spring<Offset>(GlassTuning.DAMPING, GlassTuning.STIFFNESS, Offset(.001f, .001f))
                fun point(p: Offset, over: Boolean, pressed: Boolean) {
                    if (inside != over) {
                        inside = over
                        launch { motion.hover.animateTo(if (over) 1f else 0f, spec) }
                    }
                    if (down != pressed) {
                        down = pressed
                        launch { motion.press.animateTo(if (pressed) 1f else 0f, spec) }
                    }
                    if (!over || (p - target).getDistance() >= GlassTuning.DEAD_ZONE * 2) {
                        target = p
                        launch { motion.aim.animateTo(p, follow) }
                    }
                }
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        val c = e.changes.firstOrNull() ?: continue
                        val uv = Offset(c.position.x / this.size.width.coerceAtLeast(1),
                            c.position.y / this.size.height.coerceAtLeast(1))
                        val p = uv * 2f - Offset(1f, 1f)
                        if (e.type == PointerEventType.Exit || (!down && (abs(p.x) > 1 || abs(p.y) > 1))) {
                            motion.localControl = false
                            point(Offset.Zero, false, false)
                            continue
                        }
                        when (e.type) {
                            PointerEventType.Enter, PointerEventType.Move ->
                                when {
                                    down && c.pressed -> {
                                        val delta = c.position - origin
                                        if (delta.getDistance() > viewConfiguration.touchSlop) c.consume()
                                        val aim = startAim + delta / (minOf(this.size.width, this.size.height) * .45f).coerceAtLeast(1f)
                                        point(aim / maxOf(1f, aim.getDistance()), true, true)
                                    }
                                    !c.pressed && c.type != PointerType.Touch -> {
                                        // Hovering stays in continuous gaze mode; only pressing engages direct drag.
                                        if (motion.localControl) motion.localControl = false
                                        point(Offset.Zero, true, false)
                                    }
                                }
                            PointerEventType.Press -> {
                                origin = c.position
                                startAim = if (tracking && !motion.localControl) gaze else motion.aim.value
                                motion.localControl = true
                                point(startAim, true, true)
                            }
                            PointerEventType.Release -> {
                                motion.localControl = false
                                point(Offset.Zero, false, false)
                            }
                        }
                    }
                }
            }
        }.layout { measurable, constraints ->
            // Oversample only the GPU layer. Hit testing stays in the original viewport.
            val w = constraints.maxWidth
            val h = constraints.maxHeight
            val layer = measurable.measure(Constraints.fixed(
                (w * sampleScale).toInt(), (h * sampleScale).toInt()
            ))
            layout(w, h) { layer.place((w - layer.width) / 2, (h - layer.height) / 2) }
        }.graphicsLayer {
            val aim = motion.aim.value / maxOf(1f, motion.aim.value.getDistance())
            val hover = motion.hover.value.coerceIn(0f, 1f)
            rotationX = if (!fallback) 0f else -aim.y.coerceIn(-1f, 1f) * tilt
            rotationY = if (!fallback) 0f else aim.x.coerceIn(-1f, 1f) * tilt
            cameraDistance = 14f * density
            val lift = 1f + .04f * hover
            scaleX = (lift + (.95f - lift) * motion.press.value.coerceIn(0f, 1f)) / sampleScale
            scaleY = scaleX
            clip = false
            compositingStrategy = CompositingStrategy.Auto
        }
    if (!fallback && !useLite) {
        val direction = if (!effects) Offset.Zero else if (tracking && !motion.localControl) gaze else motion.aim.value
        PrerenderedGlass(iconRes, viewport, contentDescription, direction.x.coerceIn(-1f,1f)*tilt, effects) {
            fallback = true
        }
    } else if (!fallback) {
        key(iconRes) {
            androidx.compose.ui.viewinterop.AndroidView(
                modifier = viewport,
                factory = { ctx -> PageGlassView(ctx) { fallback = true } },
                update = { view ->
                    val direction = if (!effects) Offset.Zero else if (tracking && !motion.localControl) gaze else motion.aim.value
                    val degrees = tilt / maxOf(1f, abs(direction.x))
                    view.contentDescription = contentDescription
                    view.update(iconRes, direction.x * degrees, ambientKeyColor.toArgb())
                }
            )
        }
    } else {
        androidx.compose.material3.Icon(
            with(androidx.compose.material.icons.Icons.Default) {
                when (iconRes) {
                    R.id.ic_glass_cleaner -> Delete
                    R.id.ic_glass_cleaner_tools -> Build
                    R.id.ic_glass_space_lens -> Search
                    R.id.ic_glass_background_guard -> Lock
                    R.id.ic_glass_startup -> PlayArrow
                    R.id.ic_glass_game_tuning -> Star
                    R.id.ic_glass_app_manager -> androidx.compose.material.icons.Icons.AutoMirrored.Filled.List
                    else -> Home
                }
            }, contentDescription, viewport, tint = Color.White
        )
    }
}

@Composable
internal fun PageGlassIcon(
    @IdRes res: Int, palette: OrganicMeshPalette, size: Dp,
    preset: LiquidGlassPreset = LiquidGlassPreset.HERO
) = LiquidGlassIcon(res, null, size = size, preset = preset,
    ambientKeyColor = palette.keyLight)
