package dev.izumi.appopsnext.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.izumi.appopsnext.R
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape

@Composable
fun CompactSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
) {
    CompactTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        modifier = modifier,
        leadingSearchIcon = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    )
}

@Composable
fun CompactTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    leadingSearchIcon: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    @Suppress("UNUSED_PARAMETER") isError: Boolean = false,
) {
    val clearLabel = stringResource(R.string.action_clear_search)
    QuestTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        placeholder = label,
        shape = if (leadingSearchIcon) QuestTextFieldShape.Pill else QuestTextFieldShape.Rounded,
        keyboardOptions = keyboardOptions,
        horizontalPadding = if (leadingSearchIcon) 12.dp else 16.dp,
        trailingPadding = if (leadingSearchIcon) 8.dp else 16.dp,
        modifier = modifier.fillMaxWidth(),
        leading = if (leadingSearchIcon) {
            {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = Color(0xA6FFFFFF),
                    modifier = Modifier.size(18.dp),
                )
            }
        } else {
            null
        },
        trailing = if (leadingSearchIcon && value.isNotEmpty()) {
            {
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable { onValueChange("") }
                        .semantics { contentDescription = clearLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        tint = Color(0xF5FFFFFF),
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        } else {
            null
        },
    )
}
