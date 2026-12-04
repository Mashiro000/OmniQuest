package com.omniquest.core.designsystem

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize

/**
 * 主窗口最近一帧的位图快照，供**外部独立窗口**（悬浮导航栏）做双层 Haze 的模糊输入。
 *
 * 为什么要快照而不是直接共享 Composable 子树：外部导航栏跑在另一个 Activity 的窗口里，
 * 两个窗口的 Compose 树互不可见，Haze 的 `hazeSource` 无法跨窗口取到主窗口的绘制内容。
 * Animeko 的做法（`QuestCameraGlass.kt` 的 `mainPanelGraphicsLayer` + `mainPanelSnapshot`）
 * 就是手工把主窗口渲染成位图再在导航窗口里按像素对齐重绘，这里沿用同一机制。
 *
 * 只在主窗口写、导航窗口读，单写单读，用 `@Volatile` 保证可见性。
 */
object SpatialPanelSnapshot {
    /** 主窗口内容区最近一帧。`null` 表示主窗口尚未完成首次绘制或已暂停。 */
    @Volatile
    var bitmap: ImageBitmap? = null

    /** 生成 [bitmap] 时主窗口内容区的像素尺寸，用于换算贴图缩放。 */
    @Volatile
    var sizePx: IntSize = IntSize.Zero

    /** 主窗口是否处于可录制状态（后台时不录制，避免无谓开销）。 */
    @Volatile
    var recording: Boolean = false

    fun update(bitmap: ImageBitmap?, size: IntSize) {
        this.bitmap = bitmap
        this.sizePx = size
    }

    fun clear() {
        bitmap = null
        sizePx = IntSize.Zero
    }
}
