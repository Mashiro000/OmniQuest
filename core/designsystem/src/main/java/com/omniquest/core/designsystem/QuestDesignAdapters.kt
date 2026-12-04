package com.omniquest.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.questui.QuestActivityIndicator
import dev.questui.QuestProgressBar
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape

/**
 * Drop-in VisionOS TextField backed by `dev.questui.QuestTextField` (single-line)
 * and matching recessed glass surface (multi-line), replacing Material 3 OutlinedTextField.
 */
@Composable
fun OutlinedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    singleLine: Boolean = false,
    minLines: Int = 1,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val tokens = LocalSpatialTokens.current
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label != null) {
            CompositionLocalProvider(
                LocalContentColor provides tokens.textSecondary,
                LocalTextStyle provides TextStyle(fontSize = 13.sp, lineHeight = 18.sp, color = tokens.textSecondary)
            ) {
                Box(Modifier.padding(start = 4.dp)) { label() }
            }
        }
        if (minLines <= 1 || singleLine) {
            QuestTextField(
                value = value,
                onValueChange = onValueChange,
                label = "",
                placeholder = "",
                shape = QuestTextFieldShape.Rounded,
                enabled = enabled,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                visualTransformation = visualTransformation,
                leading = if (value.isEmpty() && placeholder != null) {
                    {
                        CompositionLocalProvider(
                            LocalContentColor provides Color.White.copy(alpha = 0.56f),
                            LocalTextStyle provides TextStyle(
                                fontSize = 16.sp,
                                lineHeight = 22.sp,
                                color = Color.White.copy(alpha = 0.56f)
                            )
                        ) {
                            placeholder()
                        }
                    }
                } else null,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            val ink = Color.White.copy(alpha = if (enabled) 0.96f else 0.32f)
            val source = remember { MutableInteractionSource() }
            val focused by source.collectIsFocusedAsState()
            val hoverPosition = remember(enabled) { mutableStateOf<Offset?>(null) }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                minLines = minLines,
                textStyle = TextStyle(color = ink, fontSize = 16.sp, lineHeight = 22.sp),
                cursorBrush = SolidColor(ink),
                interactionSource = source,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                visualTransformation = visualTransformation,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = (minLines * 28 + 20).dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (enabled) Color(0x1A000000) else Color(0x14000000))
                    .pointerInput(enabled) {
                        if (!enabled) return@pointerInput
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                when (event.type) {
                                    PointerEventType.Enter, PointerEventType.Move ->
                                        hoverPosition.value = event.changes.firstOrNull()?.position
                                    PointerEventType.Exit -> hoverPosition.value = null
                                    else -> Unit
                                }
                            }
                        }
                    }
                    .drawWithContent {
                        val highlightCenter = hoverPosition.value ?: center.takeIf { focused }
                        if (enabled && highlightCenter != null) {
                            drawRect(
                                Brush.radialGradient(
                                    listOf(Color(0x29FFFFFF), Color.Transparent),
                                    highlightCenter,
                                    size.width * 0.33f
                                )
                            )
                        }
                        drawContent()
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                decorationBox = { inner ->
                    Box {
                        if (value.isEmpty() && placeholder != null) {
                            CompositionLocalProvider(
                                LocalContentColor provides ink.copy(alpha = 0.56f),
                                LocalTextStyle provides TextStyle(
                                    fontSize = 16.sp,
                                    lineHeight = 22.sp,
                                    color = ink.copy(alpha = 0.56f)
                                )
                            ) {
                                placeholder()
                            }
                        }
                        inner()
                    }
                }
            )
        }
    }
}

/**
 * Drop-in VisionOS determinate progress bar backed by `dev.questui.QuestProgressBar`.
 */
@Composable
fun LinearProgressIndicator(
    progress: () -> Float,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSpatialTokens.current
    QuestProgressBar(
        progress = progress(),
        modifier = modifier,
        lightBackground = !tokens.isDark
    )
}

/**
 * Drop-in VisionOS indeterminate progress indicator backed by `dev.questui.QuestActivityIndicator`.
 */
@Composable
fun LinearProgressIndicator(
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        QuestActivityIndicator(size = 20.dp, animated = true)
        Text("处理中…", color = LocalSpatialTokens.current.textSecondary, fontSize = 13.sp)
    }
}
