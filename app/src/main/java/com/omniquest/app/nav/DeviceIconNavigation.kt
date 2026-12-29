package com.omniquest.app.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first

/** The same device destinations form the optional top bar and the compact left rail. */
@Composable
internal fun DeviceIconNavigation(current: String, horizontal: Boolean, tint: Color, onSelect: (String) -> Unit) {
    val entries = TopLevelCategory.Overview.subNav
    val state = rememberLazyListState()
    val selectedIndex = entries.indexOfFirst { it.id == current }
    LaunchedEffect(selectedIndex, horizontal) {
        if (selectedIndex < 0) return@LaunchedEffect
        val layout = snapshotFlow { state.layoutInfo }.first { it.totalItemsCount > 0 }
        val item = layout.visibleItemsInfo.firstOrNull { it.index == selectedIndex }
        if (item == null || item.offset < layout.viewportStartOffset ||
            item.offset + item.size > layout.viewportEndOffset) {
            state.scrollToItem(selectedIndex)
        }
    }
    val content: LazyListScope.() -> Unit = {
        itemsIndexed(entries, key = { _, entry -> entry.id }) { index, entry ->
            val selected = current == entry.id
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            val separator = index > 0 && entries[index - 1].group != entry.group
            val fill = when {
                selected -> tint.copy(alpha = .21f)
                hovered -> tint.copy(alpha = .12f)
                else -> Color.Transparent
            }
            val button: @Composable () -> Unit = {
                Box(
                    Modifier.size(52.dp).clip(CircleShape).background(fill)
                        .then(if (selected) Modifier.border(1.dp, tint.copy(alpha = .2f), CircleShape) else Modifier)
                        .selectable(selected, interaction, indication = null, role = Role.Tab) { onSelect(entry.id) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(requireNotNull(entry.icon), entry.localizedLabel(), Modifier.size(25.dp),
                        tint = if (selected || hovered) tint else tint.copy(alpha = .82f))
                }
            }
            val line = Modifier.background(tint.copy(alpha = .24f))
            if (horizontal) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (separator) Spacer(Modifier.padding(horizontal = 10.dp).size(1.dp, 21.dp).then(line))
                    button()
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (separator) Spacer(Modifier.padding(vertical = 6.dp).size(21.dp, 1.dp).then(line))
                    button()
                }
            }
        }
    }
    if (horizontal) {
        LazyRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            state = state,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp),
            content = content
        )
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxHeight().selectableGroup(),
            state = state,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp),
            content = content
        )
    }
}
