package dev.izumi.appopsnext.presentation.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpOffset
import com.omniquest.core.designsystem.OmniVisionMenuDivider
import com.omniquest.core.designsystem.OmniVisionMenuRow
import com.omniquest.core.designsystem.SpatialDropdownMenu

@Composable
fun AppDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    offset: DpOffset = DpOffset.Zero,
    content: @Composable ColumnScope.() -> Unit,
) {
    SpatialDropdownMenu(expanded, onDismissRequest, offset = offset, content = content)
}

@Composable
fun AppDropdownMenuItem(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    supportingText: String? = null,
    @DrawableRes iconRes: Int? = null,
    enabled: Boolean = true,
) {
    OmniVisionMenuRow(
        label = text,
        onClick = onClick,
        modifier = modifier,
        subtitle = supportingText,
        leadingPainter = if (iconRes != null) painterResource(iconRes) else null,
        checkmarkSlot = selected != null,
        checked = selected == true,
        enabled = enabled,
    )
}

@Composable
fun AppDropdownMenuDivider() = OmniVisionMenuDivider()
