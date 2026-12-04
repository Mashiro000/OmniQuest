package dev.izumi.appopsnext.presentation.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.questui.QuestToggle

/** VisionOS glass toggle from quest-ui used across all AppOpsNext settings and guard rows. */
@Composable
fun CompactSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    QuestToggle(
        checked = checked,
        onCheckedChange = { if (enabled) onCheckedChange?.invoke(it) },
        modifier = modifier,
        enabled = enabled && onCheckedChange != null,
    )
}
