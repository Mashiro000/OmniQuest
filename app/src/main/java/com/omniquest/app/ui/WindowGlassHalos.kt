package com.omniquest.app.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import kotlin.math.abs

// The viewport stays inside PageMotion's clip. Only its light belongs to the whole window.
internal class WindowGlassHalos {
    val anchors = mutableStateMapOf<Any, HaloAnchor>()
}

internal data class HaloAnchor(
    val coordinates: LayoutCoordinates,
    val center: Offset,
    val radius: Float,
    val color: Color,
    val strength: Float,
    val pageOffset: State<Float>?
)

internal val LocalGlassHalos = staticCompositionLocalOf<WindowGlassHalos?> { null }
internal val LocalHaloPageOffset = compositionLocalOf<State<Float>?> { null }

@Composable
internal fun rememberGlassHalo(color: Color, hero: Boolean, fallback: Boolean): Modifier {
    val host = LocalGlassHalos.current ?: return Modifier
    val light = LocalMeshMotion.current ?: return Modifier
    if (fallback) return Modifier
    val key = remember { Any() }
    val pageOffset = LocalHaloPageOffset.current
    val strength = light.opacity.coerceIn(0f, 1f) *
        (.29f + .38f * light.brightness.coerceIn(0f, 1f)) * if (hero) 1f else .72f
    DisposableEffect(host, key) {
        onDispose { host.anchors.remove(key) }
    }
    return Modifier.onGloballyPositioned { coords ->
        val size = coords.size
        val center = Offset(size.width * .5f, size.height * .58f)
        host.anchors[key] = HaloAnchor(coords, coords.localToRoot(center),
            minOf(size.width, size.height) * 1.65f, color, strength, pageOffset)
    }
}

@Composable
internal fun WindowGlassHaloLayer(host: WindowGlassHalos) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    Spacer(Modifier.fillMaxSize()
        .onGloballyPositioned { origin = it.localToRoot(Offset.Zero) }
        .drawWithCache {
            val lights = host.anchors.values.mapNotNull { anchor ->
                val radius = anchor.radius
                val coords = anchor.coordinates
                if (radius <= 0f || !coords.isAttached) return@mapNotNull null
                val offset = anchor.pageOffset?.value ?: 0f
                val strength = anchor.strength * (1f - abs(offset)).coerceIn(0f, 1f)
                // A graphicsLayer translation can move the icon without a layout pass.
                val center = if (anchor.pageOffset == null) anchor.center else
                    coords.localToRoot(Offset(coords.size.width * .5f, coords.size.height * .58f))
                val local = center - origin
                val brush = Brush.radialGradient(
                    0f to anchor.color.copy(alpha = strength),
                    .36f to anchor.color.copy(alpha = strength * .72f),
                    .72f to anchor.color.copy(alpha = strength * .16f),
                    1f to anchor.color.copy(alpha = 0f),
                    center = local, radius = radius
                )
                Triple(brush, radius, local)
            }
            onDrawBehind { lights.forEach { (brush, radius, center) -> drawCircle(brush, radius, center) } }
        })
}
