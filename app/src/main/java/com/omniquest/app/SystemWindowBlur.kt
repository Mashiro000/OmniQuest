package com.omniquest.app

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.core.view.WindowCompat

internal fun ComponentActivity.configureTranslucentWindow() {
    WindowCompat.setDecorFitsSystemWindows(window, false)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setTranslucent(true)
    window.setFormat(PixelFormat.TRANSLUCENT)
    window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        // PhoneWindow needs its decor initialized before applying background blur on Horizon OS.
        window.decorView
        window.setBackgroundBlurRadius(80)
    }
}

/** Requests compositor blur of the scene behind this Android window. */
@Composable
internal fun SystemWindowBlur(window: Window, lowOverheadMode: Boolean) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val radiusPx = if (lowOverheadMode) 0 else 80

    // Use DisposableEffect (not LifecycleStartEffect) so the main window keeps its passthrough glass blur
    // while visible alongside other spatial windows on Horizon OS instead of clearing to 0 on onStop().
    DisposableEffect(window, radiusPx) {
        window.decorView
        window.setBackgroundBlurRadius(radiusPx)
        onDispose {
            if (radiusPx != 0) {
                window.setBackgroundBlurRadius(0)
            }
        }
    }
}
