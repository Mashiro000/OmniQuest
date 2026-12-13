package com.omniquest.omnispace

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

@Composable
internal fun HudTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        darkColorScheme(primary = Color(0xFF97DBFF), onPrimary = Color(0xFF0B263A)),
        content = content,
    )
}
