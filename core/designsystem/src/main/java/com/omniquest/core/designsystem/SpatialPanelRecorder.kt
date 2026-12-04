package com.omniquest.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * 把本节点内容录制为 [SpatialPanelSnapshot]，供外部悬浮导航窗口做双层 Haze 的模糊源。
 *
 * 这是 Animeko `QuestCameraGlass.kt` 里 `mainPanelGraphicsLayer` + `mainPanelSnapshot`
 * 那套机制的等价实现：主窗口内容用 `rememberGraphicsLayer()` 录一遍，
 * 再定时 `toImageBitmap()` 取帧存进进程内单例，导航窗口那边贴图 + 模糊。
 *
 * 取帧节奏按 Animeko 的选择：导航栏展开时 90ms/帧（需要跟手），收起时 600ms/帧（省电）。
 * 只在 [enabled] 为真时录制；页面不可见时立刻清空快照，避免留下陈旧画面。
 *
 * @param enabled 是否录制（主窗口处于前台且有未收起的导航窗口时才有意义）。
 * @param highFrequency 导航栏是否展开；展开时提高取帧频率。
 */
@Composable
fun Modifier.spatialPanelRecorder(
    enabled: Boolean = true,
    highFrequency: Boolean = false
): Modifier {
    val graphicsLayer = rememberGraphicsLayer()
    var lastSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(enabled, highFrequency) {
        SpatialPanelSnapshot.recording = enabled
        if (!enabled) {
            SpatialPanelSnapshot.clear()
            return@LaunchedEffect
        }
        while (isActive) {
            withFrameMillis { }
            if (lastSize.width > 0 && lastSize.height > 0) {
                val bmp = runCatching { graphicsLayer.toImageBitmap() }.getOrNull()
                if (bmp != null) SpatialPanelSnapshot.update(bmp, lastSize)
            }
            delay(if (highFrequency) 90L else 600L)
        }
    }

    return this
        .onSizeChanged { lastSize = it }
        .drawWithContent {
            graphicsLayer.record { this@drawWithContent.drawContent() }
            drawLayer(graphicsLayer)
        }
}
