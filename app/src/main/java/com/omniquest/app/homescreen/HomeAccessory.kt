package com.omniquest.app.homescreen

import android.view.ContextThemeWrapper
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.R
import dev.questui.QuestSelectionItem
import dev.questui.QuestTabBar
import metavrx.layout.window.compose.SpatialWindow
import metavrx.layout.window.compose.layout.OffsetStep
import metavrx.layout.window.compose.layout.WindowAnchor
import metavrx.layout.window.compose.layout.WindowEdge
import metavrx.layout.window.compose.layout.WindowModifier
import metavrx.layout.window.compose.layout.anchor
import metavrx.layout.window.compose.layout.offset
import metavrx.layout.window.compose.layout.size
import metavrx.layout.window.compose.state.WindowFallback
import metavrx.layout.window.compose.state.WindowLifecycle
import metavrx.layout.window.compose.state.rememberWindowState

private val ShadowPadding = 16.dp
internal val CollapsedRailWidth = 68.dp
private val RailGap = 28.dp
internal val ExpandedRailWidth = 137.dp
internal val InlineRailSpace = CollapsedRailWidth + RailGap

internal val HomeToolbarHeight = 68.dp
private val ToolbarCenterY = (-2).dp
private val SymbolToolbarWidth = 308.dp
private val SymbolToolbarX = (-13).dp
private val RailText = Color(0xF5FFFFFF)

@Composable
internal fun HomeAccessory(
    key: String,
    placement: WindowModifier,
    modifier: Modifier,
    onSpatialChanged: ((Boolean) -> Unit)? = null,
    shadowPadding: Dp = ShadowPadding,
    content: @Composable () -> Unit,
) {
    val state = rememberWindowState()
    val lifecycle by state.lifecycle.collectAsState()
    val spatial = lifecycle == WindowLifecycle.Active
    val context = LocalContext.current
    val transparentContext = remember(context) { ContextThemeWrapper(context, R.style.QuestTransparentWindow) }
    SideEffect { onSpatialChanged?.invoke(spatial) }
    Box(modifier) {
        CompositionLocalProvider(LocalContext provides transparentContext) {
            SpatialWindow(
                key = key,
                modifier = placement,
                windowState = state,
                fallbackStrategy = WindowFallback.Inline,
            ) {
                val windowLifecycle by state.lifecycle.collectAsState()
                Box(Modifier.padding(if (windowLifecycle == WindowLifecycle.Active) shadowPadding else 0.dp)) {
                    content()
                }
            }
        }
    }
}

internal fun homeRailPlacement(
    items: Int, y: Dp, outsideParent: Boolean = true, shadowPadding: Dp = ShadowPadding,
): WindowModifier =
    WindowModifier.size(ExpandedRailWidth + shadowPadding * 2, (items * 56 + 12).dp + shadowPadding * 2)
        .anchor(WindowAnchor(parent = WindowEdge.Start, child = WindowEdge.Start))
        .offset(x = shadowPadding + (if (outsideParent) InlineRailSpace else 0.dp), y = y, z = OffsetStep.Near)

internal fun homeToolbarPlacement(symbols: Boolean): WindowModifier =
    WindowModifier.size(
        (if (symbols) SymbolToolbarWidth else 476.dp) + ShadowPadding * 2,
        HomeToolbarHeight + ShadowPadding * 2,
    )
        .anchor(WindowAnchor(parent = WindowEdge.Bottom, child = WindowEdge.Center))
        .offset(x = if (symbols) SymbolToolbarX else 0.dp, y = ToolbarCenterY, z = OffsetStep.Near)

internal fun homeEditDonePlacement(): WindowModifier =
    WindowModifier.size(164.dp + ShadowPadding * 2, 52.dp + ShadowPadding * 2)
        .anchor(WindowAnchor(parent = WindowEdge.Top, child = WindowEdge.Bottom))
        .offset(x = 0.dp, y = (-12).dp, z = OffsetStep.Near)

@Composable
internal fun AnimatedHomeRail(
    appearance: HomeAppearance,
    labels: List<String>,
    selected: Int,
    modifier: Modifier = Modifier,
    initiallyExpanded: Boolean = false,
    backgroundOpacity: Float? = null,
    shadowElevation: Dp = 12.dp,
    select: (Int) -> Unit,
    icon: @Composable (Int) -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val expanded = initiallyExpanded || hovered || focused
    val width by animateDpAsState(
        if (expanded) ExpandedRailWidth else 68.dp,
        spring(dampingRatio = .85f, stiffness = Spring.StiffnessMediumLow), label = "Rail width",
    )
    val labelAlpha by animateFloatAsState(
        if (expanded) 1f else 0f, spring(dampingRatio = .9f, stiffness = 480f), label = "Rail labels",
    )
    val alpha by animateFloatAsState(
        backgroundOpacity ?: if (expanded) 1f else appearance.floatingColor.alpha,
        tween(180, easing = FastOutSlowInEasing), label = "Rail background",
    )
    val shape = RoundedCornerShape(34.dp)
    QuestTabBar(
        expanded,
        modifier.shadow(shadowElevation, shape).hoverable(interactions)
            .onFocusChanged { focused = it.hasFocus }.focusGroup(),
        color = appearance.tint.copy(alpha = alpha),
        width = width,
    ) {
        labels.forEachIndexed { index, label ->
            val itemSource = remember { MutableInteractionSource() }
            QuestSelectionItem(
                selected == index,
                label,
                { select(index) },
                Modifier.fillMaxWidth().height(44.dp),
                interactionSource = itemSource,
            ) { active ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(44.dp).graphicsLayer {
                            this.alpha = if (selected == index || active) .96f else .62f
                        },
                        contentAlignment = Alignment.Center,
                    ) { icon(index) }
                    if (expanded || labelAlpha > .01f) {
                        Text(
                            label,
                            color = RailText,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 6.dp)
                                .graphicsLayer { this.alpha = labelAlpha },
                        )
                    }
                }
            }
        }
    }
}
