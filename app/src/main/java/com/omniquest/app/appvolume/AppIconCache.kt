package com.omniquest.app.appvolume

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.ui.VisionTokens
import dev.questui.QuestSlider
import dev.questui.QuestSliderSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Collections
import kotlin.math.roundToInt

/**
 * 应用图标异步缓存：
 * - 固定 96×96 px 栅格化，LruCache 上限 64 条，避免重复跨进程访问 PackageManager。
 * - 记录加载失败的包名，防止滚动或刷新时反复触发异常查询。
 */
internal object AppIconCache {
    private const val ICON_SIZE_PX = 96
    private val cache = object : LruCache<String, ImageBitmap>(64) {}
    private val missingPackages: MutableSet<String> = Collections.synchronizedSet(HashSet())

    fun peek(packageName: String): ImageBitmap? = cache.get(packageName)

    fun isKnownMissing(packageName: String): Boolean = packageName in missingPackages

    suspend fun load(context: Context, packageName: String): ImageBitmap? {
        if (packageName.isBlank()) return null
        cache.get(packageName)?.let { return it }
        if (packageName in missingPackages) return null

        return withContext(Dispatchers.IO) {
            cache.get(packageName)?.let { return@withContext it }
            val loaded = runCatching {
                val drawable = context.packageManager.getApplicationIcon(packageName)
                drawable.toScaledImageBitmap(ICON_SIZE_PX)
            }.getOrNull()

            if (loaded != null) {
                cache.put(packageName, loaded)
            } else {
                missingPackages.add(packageName)
            }
            loaded
        }
    }

    fun clear() {
        cache.evictAll()
        missingPackages.clear()
    }

    private fun Drawable.toScaledImageBitmap(sizePx: Int): ImageBitmap {
        if (this is BitmapDrawable && bitmap != null && !bitmap.isRecycled) {
            if (bitmap.width <= sizePx && bitmap.height <= sizePx) {
                return bitmap.asImageBitmap()
            }
            return Bitmap.createScaledBitmap(bitmap, sizePx, sizePx, true).asImageBitmap()
        }
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val prev = copyBounds()
        try {
            setBounds(0, 0, sizePx, sizePx)
            draw(canvas)
        } finally {
            bounds = prev
        }
        return bmp.asImageBitmap()
    }
}

private val GrayscaleColorFilter = ColorFilter.colorMatrix(
    ColorMatrix().apply { setToSaturation(0f) }
)

@Composable
internal fun rememberAppIconBitmap(packageName: String): ImageBitmap? {
    val context = LocalContext.current
    return key(context, packageName) {
        val state by produceState(initialValue = AppIconCache.peek(packageName)) {
            if (value == null && !AppIconCache.isKnownMissing(packageName)) {
                value = AppIconCache.load(context, packageName)
            }
        }
        state
    }
}

/**
 * 带静音状态视觉反馈的可点击应用图标（visionOS 空间圆角 + 高光描边 + 静音置灰与红色角标）。
 */
@Composable
internal fun AppMuteIconButton(
    packageName: String,
    appLabel: String,
    muted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    fallbackIcon: androidx.compose.ui.graphics.vector.ImageVector = Icons.Rounded.GraphicEq,
    fallbackTint: Color = VisionTokens.Blue
) {
    val iconBitmap = rememberAppIconBitmap(packageName)
    val interactions = remember { MutableInteractionSource() }
    val corner = (size.value * 0.28f).dp

    Box(
        modifier = modifier
            .size(size)
            .semantics {
                contentDescription = if (muted) "取消静音 $appLabel" else "静音 $appLabel"
            }
            .clickable(
                interactionSource = interactions,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(corner))
                .background(if (muted) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            if (iconBitmap != null) {
                Image(
                    bitmap = iconBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    colorFilter = if (muted) GrayscaleColorFilter else null,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(if (muted) 0.45f else 1f)
                )
            } else {
                Icon(
                    imageVector = fallbackIcon,
                    contentDescription = null,
                    tint = if (muted) VisionTokens.TextSecondary else fallbackTint,
                    modifier = Modifier
                        .size(size * 0.52f)
                        .alpha(if (muted) 0.55f else 1f)
                )
            }
        }

        if (muted) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(VisionTokens.Red)
                    .border(1.5.dp, Color(0xFF1C1F26), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.VolumeOff,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(11.dp)
                )
            }
        }
    }
}

/**
 * 紧凑单行音量控件（用于独立音量浮层弹窗）：
 * 左侧应用图标（点击切换静音）+ 中间简洁名称与 QuestSlider + 右侧百分比数值。
 */
@Composable
internal fun CompactVolumeOverlayRow(
    packageName: String?,
    label: String,
    volumePercent: Int,
    muted: Boolean,
    isPlaying: Boolean,
    highlighted: Boolean,
    sliderStep: Int,
    onVolumeChange: (Int) -> Unit,
    onToggleMute: () -> Unit,
    modifier: Modifier = Modifier,
    fallbackIcon: androidx.compose.ui.graphics.vector.ImageVector = Icons.Rounded.GraphicEq,
    fallbackTint: Color = VisionTokens.Blue
) {
    var dragVol by remember(packageName, volumePercent, muted) {
        mutableIntStateOf(if (muted) 0 else volumePercent)
    }
    val rowShape = RoundedCornerShape(16.dp)
    val rowBg = when {
        highlighted -> Color.White.copy(alpha = 0.16f)
        else -> Color.White.copy(alpha = 0.05f)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(rowBg)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AppMuteIconButton(
            packageName = packageName.orEmpty(),
            appLabel = label,
            muted = muted,
            onClick = onToggleMute,
            size = 40.dp,
            fallbackIcon = fallbackIcon,
            fallbackTint = fallbackTint
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = label,
                    color = if (muted) VisionTokens.TextSecondary else VisionTokens.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (isPlaying && !muted) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(VisionTokens.Green)
                    )
                }
            }
            QuestSlider(
                value = dragVol.toFloat(),
                onValueChange = { raw ->
                    val step = sliderStep.coerceIn(1, 20)
                    val snapped = ((raw / step).roundToInt() * step).coerceIn(0, 100)
                    dragVol = snapped
                    onVolumeChange(snapped)
                },
                valueRange = 0f..100f,
                size = QuestSliderSize.Small,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Text(
            text = if (muted) "静音" else "${dragVol}%",
            color = if (muted) VisionTokens.Red else VisionTokens.TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.widthIn(min = 42.dp)
        )
    }
}
