package com.omniquest.core.designsystem

import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.HazeState

private class MenuAnchor {
    var bounds by mutableStateOf<Rect?>(null)
    var expanded by mutableStateOf(false)
    var offset by mutableStateOf(Offset.Zero)
    var width by mutableStateOf(248.dp)
    var content by mutableStateOf<@Composable ColumnScope.() -> Unit>({})
    var dismiss: () -> Unit = {}
}

private class MenuHost(val view: View) {
    var origin by mutableStateOf(Offset.Zero)
    var anchor by mutableStateOf<MenuAnchor?>(null)
}

private val LocalMenuHost = compositionLocalOf<MenuHost?> { null }

@Composable
fun SpatialMenuHost(content: @Composable () -> Unit) {
    val view = LocalView.current
    val host = remember(view) { MenuHost(view) }
    val haze = remember { HazeState() }
    val anchor = host.anchor

    CompositionLocalProvider(LocalMenuHost provides host) {
        Box(
            Modifier.onGloballyPositioned { host.origin = it.boundsInRoot().topLeft },
            propagateMinConstraints = true
        ) {
            Box(
                if (anchor != null) Modifier.hazeSource(haze) else Modifier,
                propagateMinConstraints = true
            ) {
                content()
            }
            if (anchor != null) {
                BackHandler(enabled = anchor.expanded) { anchor.dismiss() }
                Box(Modifier.matchParentSize()) {
                    val bounds = anchor.bounds?.translate(-host.origin)
                    val menuBounds = if (bounds != null && anchor.offset != Offset.Zero) {
                        val point = bounds.bottomLeft + anchor.offset
                        Rect(point, point)
                    } else bounds
                    OmniAnchoredVisionMenu(
                        expanded = anchor.expanded,
                        anchorBounds = menuBounds,
                        hazeState = haze,
                        onDismissRequest = { anchor.dismiss() },
                        width = anchor.width,
                        onClosed = { if (host.anchor === anchor) host.anchor = null },
                        content = anchor.content
                    )
                }
            }
        }
    }
}

/** Place inside the same Box as the menu trigger. */
@Composable
fun SpatialDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    width: Dp = 248.dp,
    offset: DpOffset = DpOffset.Zero,
    content: @Composable ColumnScope.() -> Unit
) {
    val host = LocalMenuHost.current
    val density = LocalDensity.current
    val offsetPx = with(density) { Offset(offset.x.toPx(), offset.y.toPx()) }
    if (host == null || host.view !== LocalView.current) {
        SpatialDropdownPopup(expanded, onDismissRequest, width, offsetPx, content)
        return
    }

    val anchor = remember(host) { MenuAnchor() }
    Box(Modifier.onGloballyPositioned {
        anchor.bounds = it.parentLayoutCoordinates?.boundsInRoot()
    })
    SideEffect {
        anchor.expanded = expanded
        anchor.offset = offsetPx
        anchor.width = width
        anchor.content = content
        anchor.dismiss = onDismissRequest
        if (expanded) host.anchor = anchor
    }
    DisposableEffect(host, anchor) {
        onDispose { if (host.anchor === anchor) host.anchor = null }
    }
}

@Composable
private fun SpatialDropdownPopup(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    width: Dp,
    offset: Offset,
    content: @Composable ColumnScope.() -> Unit
) {
    val transition = updateTransition(expanded, label = "Spatial menu")
    val progress by transition.animateFloat(
        transitionSpec = { if (targetState) VisionPopoverOpenSpring else VisionPopoverCloseTween },
        label = "Menu progress"
    ) { if (it) 1f else 0f }
    if (!transition.currentState && !transition.targetState) return

    val shape = RoundedCornerShape(26.dp)
    // Separate Compose windows cannot sample the host window's Haze source.
    val margin = with(LocalDensity.current) { 8.dp.roundToPx() }
    val position = remember(margin, offset) {
        object : PopupPositionProvider {
            var pivot by mutableStateOf(TransformOrigin.Center)
                private set

            var opensAbove by mutableStateOf(false)
                private set

            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize
            ): IntOffset {
                val anchorCenter = if (offset == Offset.Zero) anchorBounds.center.x.toFloat()
                    else anchorBounds.left + offset.x
                val fraction = menuAnchorFraction(anchorCenter, windowSize.width.toFloat())
                val x = if (offset == Offset.Zero) anchorBounds.left + anchorBounds.width * fraction else anchorCenter
                val below = anchorBounds.bottom + margin + offset.y.toInt()
                val above = anchorBounds.top - margin - popupContentSize.height
                val maxY = (windowSize.height - popupContentSize.height).coerceAtLeast(0)
                opensAbove = below > maxY && above >= 0 && offset == Offset.Zero
                val popupWidth = popupContentSize.width.coerceAtLeast(1)
                val left = (x - popupWidth * fraction).roundToInt()
                    .coerceIn(0, (windowSize.width - popupWidth).coerceAtLeast(0))
                pivot = TransformOrigin(
                    ((x - left) / popupWidth).coerceIn(0f, 1f),
                    if (opensAbove) 1f else 0f
                )
                val y = if (opensAbove) above else below
                return IntOffset(left, y.coerceIn(0, maxY))
            }
        }
    }
    Popup(position, onDismissRequest = onDismissRequest, properties = PopupProperties(focusable = true)) {
        OmniVisionMenuSurface(
            drawOwnBackdrop = false,
            modifier = Modifier
                .width(width)
                .graphicsLayer {
                    val scale = visionPopoverScale(progress)
                    scaleX = scale
                    scaleY = scale
                    alpha = visionPopoverOpacity(progress)
                    transformOrigin = position.pivot
                    translationY = 12.dp.toPx() * (progress - 1f) * if (position.opensAbove) -1f else 1f
                }
                .shadow(16.dp, shape),
            content = content
        )
    }
}
