package com.omniquest.app.ui

import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.widget.ImageView
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.omniquest.app.nav.QuestNavState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteBuffer

@Composable
internal fun ScanOrbit(style: EmblemStyle, size: Dp, playing: Boolean = true) {
    if (!QuestNavState.animationsEnabled || QuestNavState.lowOverheadMode) {
        ScanGlassIcon(style, size)
        return
    }
    val index = when (style) {
        EmblemStyle.PRISM_ORBIT -> 1
        EmblemStyle.HEX_CLEANER -> 2
        EmblemStyle.LENS_RADAR -> 4
        EmblemStyle.GUARD_SHIELD -> 5
        EmblemStyle.STARTUP_POWER -> 6
        EmblemStyle.GAME_TUNING -> 7
        EmblemStyle.APP_GRID -> 8
    }
    ScanOrbitAsset(index, size, playing) { ScanGlassIcon(style, size) }
}

@Composable
internal fun ScanOrbitAsset(index: Int, size: Dp, playing: Boolean = true, fallback: @Composable () -> Unit) {
    val assets = LocalContext.current.assets
    key(index) {
        var failed by remember { mutableStateOf(false) }
        val animation by produceState<AnimatedImageDrawable?>(null, index) {
            value = try {
                withContext(Dispatchers.IO) {
                    val data = assets.open("scan_orbit/$index.webp").use { it.readBytes() }
                    ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(data))) as? AnimatedImageDrawable
                }
            } catch (_: IOException) { null }
            failed = value == null
        }
        if (failed) {
            fallback()
        } else {
            var active by remember { mutableStateOf(false) }
            LifecycleResumeEffect(index) {
                active = true
                onPauseOrDispose {
                    active = false
                    animation?.stop()
                }
            }
            AndroidView(
                modifier = Modifier.size(size),
                factory = { ImageView(it) },
                onRelease = { view ->
                    (view.drawable as? AnimatedImageDrawable)?.stop()
                    view.setImageDrawable(null)
                },
                update = { view ->
                    val image = animation
                    if (view.drawable !== image) view.setImageDrawable(image)
                    if (active && playing) {
                        if (image?.isRunning == false) image.start()
                    } else image?.stop()
                }
            )
        }
    }
}
