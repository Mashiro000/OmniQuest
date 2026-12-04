package com.omniquest.core.designsystem

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.questui.QuestToggle

/**
 * 面向 XR 头显的空间开关，直接复用 `quest-ui` 组件库的 `QuestToggle`。
 */
@Composable
fun XrSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    @Suppress("UNUSED_PARAMETER") interactionSource: MutableInteractionSource? = null,
) {
    QuestToggle(
        checked = checked,
        onCheckedChange = onCheckedChange ?: {},
        modifier = modifier,
        enabled = enabled && onCheckedChange != null
    )
}
