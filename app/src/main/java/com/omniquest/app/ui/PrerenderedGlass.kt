package com.omniquest.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun PrerenderedGlass(
    id: Int, modifier: Modifier, description: String?, yaw: Float,
    animated: Boolean, failed: () -> Unit
) {
    val assets = LocalContext.current.assets
    val index = glassIconIds.indexOf(id) + 1
    val frames = remember(index, animated) { mutableStateMapOf<Int, ImageBitmap>() }
    val target = yaw.roundToInt().coerceIn(-15, 15)
    val latest by rememberUpdatedState(target)
    // Keep only the visible icon's frames. Start at rest and prioritise the current pointer.
    LaunchedEffect(frames, index, animated) {
        val pending = (if (animated) -15..15 else 0..0).toMutableList()
        try {
            while (pending.isNotEmpty()) {
                val aim = if (frames.isEmpty()) 0 else latest
                val angle = pending.minBy { abs(it - aim) }
                val bitmap = withContext(Dispatchers.IO) {
                    ensureActive()
                    assets.open("prism/$index/${angle+15}.webp").use {
                        BitmapFactory.decodeStream(it)?.asImageBitmap()
                    }
                }
                if (bitmap == null) { failed(); break }
                frames[angle] = bitmap
                pending.remove(angle)
            }
        } catch (_: java.io.IOException) { failed() }
    }
    val bitmap = frames[target] ?: frames.keys.minByOrNull { abs(it - target) }?.let { frames[it] }
    if (bitmap != null) Image(bitmap, description, modifier)
    else androidx.compose.foundation.layout.Box(modifier)
}
