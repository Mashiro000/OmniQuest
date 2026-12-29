package com.omniquest.app

import android.os.Build
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.core.view.WindowCompat
import dev.questui.configureQuestGlass

internal fun ComponentActivity.configureTranslucentWindow() {
    WindowCompat.setDecorFitsSystemWindows(window, false)
    configureQuestGlass()
}

// Match Quest UI's default request. Horizon OS chooses the actual frost appearance.
internal fun frostRadiusPx(enabled: Boolean, lowOverheadMode: Boolean): Int =
    if (enabled && !lowOverheadMode) 80 else 0

/** Horizon composites the room behind the window. Surface opacity is independent. */
@Composable
internal fun SystemWindowBlur(
    window: Window, lowOverheadMode: Boolean, enabled: Boolean = true
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val radiusPx = frostRadiusPx(enabled, lowOverheadMode)
    LaunchedEffect(window, radiusPx) {
        window.decorView
        window.setBackgroundBlurRadius(radiusPx)
    }
    // Keep the request alive across route switches, opacity changes and multi-window onStop.
    DisposableEffect(window) {
        onDispose { window.setBackgroundBlurRadius(0) }
    }
}
