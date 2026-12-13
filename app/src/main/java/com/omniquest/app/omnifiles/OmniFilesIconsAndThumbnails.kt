package com.omniquest.app.omnifiles

import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import com.omniquest.app.appvolume.AppIconCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

internal object OmniFileThumbnailCache {
    private val cache = object : LruCache<String, ImageBitmap>(80) {}

    fun peek(key: String): ImageBitmap? = cache.get(key)

    suspend fun load(entry: OmniFileEntry): ImageBitmap? {
        val key = "${entry.path}:${entry.lastModifiedMs}"
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            cache.get(key)?.let { return@withContext it }
            val bmp = runCatching {
                when {
                    entry.isImage -> decodeSampledImage(entry.path, 220, 220)
                    entry.isVideo -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ThumbnailUtils.createVideoThumbnail(File(entry.path), Size(220, 220), null)
                    } else null
                    else -> null
                }?.asImageBitmap()
            }.getOrNull()
            if (bmp != null) cache.put(key, bmp)
            bmp
        }
    }

    private fun decodeSampledImage(path: String, reqWidth: Int, reqHeight: Int): android.graphics.Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        while (opts.outWidth / (sample * 2) >= reqWidth && opts.outHeight / (sample * 2) >= reqHeight) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(path, decodeOpts)
    }
}

/**
 * 复刻 Apple visionOS Files 风格的文件/文件夹图标：
 * - 经典天蓝渐变立体文件夹（下载目录内置圆形向下箭头徽标）
 * - 图片/视频真实圆角缩略图
 * - ZIP 白色折角拉链页
 * - APK/XAPK 绿色安装徽章页
 * - 代码/文本白色折角页 + 底部扩展名标识（如 KTS / JSON / PDF）
 */
@Composable
internal fun OmniFileIcon(
    entry: OmniFileEntry,
    size: Dp = 74.dp,
    flashAlpha: Float = 0f,
    modifier: Modifier = Modifier
) {
    val isDownloads = entry.isDirectory && (
        entry.name.equals("Download", ignoreCase = true) ||
            entry.name.equals("Downloads", ignoreCase = true)
        )

    when {
        entry.isDirectory -> VisionFolderIcon(
            size = size,
            isDownloads = isDownloads,
            appPackageName = entry.appPackageName,
            flashAlpha = flashAlpha,
            modifier = modifier
        )

        entry.isImage || entry.isVideo -> {
            val cacheKey = "${entry.path}:${entry.lastModifiedMs}"
            val thumb by produceState(
                initialValue = remember(cacheKey) { OmniFileThumbnailCache.peek(cacheKey) },
                key1 = cacheKey
            ) {
                if (value == null) value = OmniFileThumbnailCache.load(entry)
            }
            if (thumb != null) {
                Box(
                    modifier = modifier
                        .size(size)
                        .clip(RoundedCornerShape((size.value * 0.14f).dp))
                        .background(Color.White.copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = thumb!!,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (entry.isVideo) {
                        Box(
                            modifier = Modifier
                                .size(size * 0.36f)
                                .clip(RoundedCornerShape(50))
                                .background(Color.Black.copy(alpha = 0.52f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(size * 0.22f)
                            )
                        }
                    }
                }
            } else {
                VisionDocumentIcon(
                    size = size,
                    badgeText = entry.extension.uppercase().ifBlank { "FILE" },
                    isZip = false,
                    isApk = false,
                    isAudio = false,
                    modifier = modifier
                )
            }
        }

        else -> {
            val isAudio = entry.extension in setOf("mp3", "wav", "flac", "ogg", "m4a", "aac")
            VisionDocumentIcon(
                size = size,
                badgeText = entry.extension.uppercase().take(4).ifBlank { "FILE" },
                isZip = entry.isArchive,
                isApk = entry.isApkPackage,
                isAudio = isAudio,
                modifier = modifier
            )
        }
    }
}

@Composable
internal fun VisionFolderIcon(
    size: Dp,
    isDownloads: Boolean = false,
    appPackageName: String? = null,
    flashAlpha: Float = 0f,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.size(width = size * 1.12f, height = size * 0.92f),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val tabW = w * 0.40f
            val tabH = h * 0.17f
            val r = w * 0.09f

            // 后背标签页
            val backPath = Path().apply {
                moveTo(0f, r)
                quadraticTo(0f, 0f, r, 0f)
                lineTo(tabW - r * 0.6f, 0f)
                quadraticTo(tabW, 0f, tabW + tabH * 0.55f, tabH * 0.65f)
                lineTo(tabW + tabH * 0.9f, tabH)
                lineTo(w - r, tabH)
                quadraticTo(w, tabH, w, tabH + r)
                lineTo(w, h - r)
                quadraticTo(w, h, w - r, h)
                lineTo(r, h)
                quadraticTo(0f, h, 0f, h - r)
                close()
            }
            drawPath(
                path = backPath,
                brush = Brush.verticalGradient(
                    listOf(Color(0xFF54C0FA), Color(0xFF289DF2))
                )
            )

            // 前景折叠面板
            val frontTop = h * 0.19f
            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(Color(0xFF72D2FF), Color(0xFF42B4FA), Color(0xFF2395EB))
                ),
                topLeft = Offset(0f, frontTop),
                size = androidx.compose.ui.geometry.Size(w, h - frontTop),
                cornerRadius = CornerRadius(r, r)
            )

            // 顶部折痕微光
            drawLine(
                color = Color.White.copy(alpha = 0.35f),
                start = Offset(r * 0.7f, frontTop + 1.5f),
                end = Offset(w - r * 0.7f, frontTop + 1.5f),
                strokeWidth = 2f
            )

            // 仅在文件夹图标本体叠加闪烁高光（不闪烁外框）
            if (flashAlpha > 0.005f) {
                val clamped = flashAlpha.coerceIn(0f, 0.85f)
                drawPath(
                    path = backPath,
                    color = Color.White.copy(alpha = clamped * 0.72f)
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = clamped),
                    topLeft = Offset(0f, frontTop),
                    size = androidx.compose.ui.geometry.Size(w, h - frontTop),
                    cornerRadius = CornerRadius(r, r)
                )
            }
        }

        if (isDownloads) {
            Box(
                modifier = Modifier
                    .padding(top = size * 0.12f)
                    .size(size * 0.42f)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF1477C8).copy(alpha = 0.28f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.ArrowDownward,
                    contentDescription = null,
                    tint = Color(0xFF0E68B5),
                    modifier = Modifier.size(size * 0.24f)
                )
            }
        } else if (!appPackageName.isNullOrBlank()) {
            val context = LocalContext.current
            val appIcon by produceState(
                initialValue = remember(appPackageName) { AppIconCache.peek(appPackageName) },
                key1 = appPackageName
            ) {
                if (value == null && !AppIconCache.isKnownMissing(appPackageName)) {
                    value = AppIconCache.load(context, appPackageName)
                }
            }
            appIcon?.let { bmp ->
                val badgeSize = size * 0.44f
                val badgeRadius = (badgeSize.value * 0.24f).dp
                Image(
                    bitmap = bmp,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .padding(top = size * 0.14f)
                        .size(badgeSize)
                        .clip(RoundedCornerShape(badgeRadius))
                        .alpha(0.90f)
                )
            }
        }
    }
}

@Composable
private fun VisionDocumentIcon(
    size: Dp,
    badgeText: String,
    isZip: Boolean,
    isApk: Boolean,
    isAudio: Boolean,
    modifier: Modifier = Modifier
) {
    val docWidth = size * 0.80f
    val docHeight = size
    Box(
        modifier = modifier.size(width = docWidth, height = docHeight),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val fold = w * 0.28f
            val r = w * 0.10f

            val page = Path().apply {
                moveTo(r, 0f)
                lineTo(w - fold, 0f)
                lineTo(w, fold)
                lineTo(w, h - r)
                quadraticTo(w, h, w - r, h)
                lineTo(r, h)
                quadraticTo(0f, h, 0f, h - r)
                lineTo(0f, r)
                quadraticTo(0f, 0f, r, 0f)
                close()
            }
            drawPath(
                path = page,
                brush = Brush.verticalGradient(
                    listOf(Color(0xFFF6F7F9), Color(0xFFE3E6EC))
                )
            )

            // 右上角折角
            val dogEar = Path().apply {
                moveTo(w - fold, 0f)
                lineTo(w, fold)
                lineTo(w - fold + r * 0.4f, fold)
                quadraticTo(w - fold, fold, w - fold, fold - r * 0.4f)
                close()
            }
            drawPath(dogEar, color = Color(0xFFCBD2DC))

            // ZIP 中央拉链齿纹理（复刻图 2/5）
            if (isZip) {
                val cx = w * 0.50f
                val toothW = w * 0.09f
                val toothH = h * 0.045f
                var y = h * 0.08f
                var idx = 0
                while (y < h * 0.56f) {
                    val left = if (idx % 2 == 0) cx - toothW else cx
                    drawRoundRect(
                        color = Color(0xFF9EA5B0),
                        topLeft = Offset(left, y),
                        size = androidx.compose.ui.geometry.Size(toothW, toothH),
                        cornerRadius = CornerRadius(2f, 2f)
                    )
                    y += toothH * 1.45f
                    idx++
                }
                // 拉链头
                drawRoundRect(
                    color = Color(0xFF8C94A0),
                    topLeft = Offset(cx - w * 0.08f, h * 0.54f),
                    size = androidx.compose.ui.geometry.Size(w * 0.16f, h * 0.14f),
                    cornerRadius = CornerRadius(4f, 4f)
                )
            }
        }

        if (isApk) {
            Icon(
                imageVector = Icons.Rounded.Android,
                contentDescription = null,
                tint = Color(0xFF2E9E5B),
                modifier = Modifier
                    .padding(bottom = size * 0.14f)
                    .size(size * 0.34f)
            )
        } else if (isAudio) {
            Icon(
                imageVector = Icons.Rounded.AudioFile,
                contentDescription = null,
                tint = Color(0xFF0A84FF),
                modifier = Modifier
                    .padding(bottom = size * 0.14f)
                    .size(size * 0.34f)
            )
        }

        Text(
            text = badgeText,
            color = when {
                isApk -> Color(0xFF248A4D)
                isZip -> Color(0xFF7B8390)
                else -> Color(0xFF8E95A2)
            },
            fontSize = (size.value * 0.15f).coerceIn(8f, 13f).sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = size * 0.10f)
        )
    }
}

internal fun formatOmniFileSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${(bytes / 1024.0).let { "%.0f".format(it) }} KB"
    bytes < 1024L * 1024L * 1024L -> "${"%.1f".format(bytes / (1024.0 * 1024.0))} MB"
    else -> "${"%.2f".format(bytes / (1024.0 * 1024.0 * 1024.0))} GB"
}

internal fun formatOmniDate(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    val cal = Calendar.getInstance()
    val todayYear = cal.get(Calendar.YEAR)
    val todayDay = cal.get(Calendar.DAY_OF_YEAR)
    cal.timeInMillis = epochMs
    val isToday = cal.get(Calendar.YEAR) == todayYear && cal.get(Calendar.DAY_OF_YEAR) == todayDay
    val fmt = if (isToday) SimpleDateFormat("今天 HH:mm", Locale.getDefault())
    else SimpleDateFormat("yyyy/M/d HH:mm", Locale.getDefault())
    return fmt.format(Date(epochMs))
}
