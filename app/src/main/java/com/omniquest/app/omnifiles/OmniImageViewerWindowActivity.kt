package com.omniquest.app.omnifiles

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Rect
import android.media.ExifInterface
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.core.designsystem.OmniQuestSpatialTheme
import dev.questui.configureQuestGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * 独立图片查看窗口（复刻 visionOS Quick Look 图片窗口）：
 * - 按图片真实宽高比计算启动窗口尺寸，图片什么比例就以什么比例打开
 * - 全画面无黑边展示，支持双指/手柄缩放平移，点击图片显隐顶部悬浮胶囊控制栏
 */
class OmniImageViewerWindowActivity : ComponentActivity() {
    private val vm: OmniQuestViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        val path = intent.getStringExtra(EXTRA_IMAGE_PATH)
        if (path.isNullOrBlank()) {
            finish()
            return
        }
        renderImage(path)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val path = intent.getStringExtra(EXTRA_IMAGE_PATH)
        if (!path.isNullOrBlank()) {
            renderImage(path)
        }
    }

    private fun renderImage(imagePath: String) {
        val file = File(imagePath)
        val entry = OmniFileEntry(
            path = file.absolutePath,
            name = file.name.ifBlank { imagePath },
            isDirectory = false,
            sizeBytes = file.length(),
            lastModifiedMs = file.lastModified(),
            extension = file.extension.lowercase(),
            kindLabel = "图像"
        )

        setContent {
            val settings by vm.settings.collectAsState()
            val ambientColor = com.omniquest.app.rememberSyncedAmbientColor(settings)
            OmniQuestSpatialTheme(
                themeMode = settings.themeMode,
                glassOpacity = settings.glassOpacity,
                blurStrength = settings.blurStrength,
                lowOverheadMode = settings.lowOverheadMode,
                animationsEnabled = settings.animationsEnabled,
                glassSpecularHighlight = false,
                sidebarOpacity = settings.sidebarOpacity,
                ambientColor = ambientColor
            ) {
                OmniImageViewerContent(
                    entry = entry,
                    onClose = { finishAndRemoveTask() },
                    onOpenInfo = { OmniFileInfoWindowActivity.open(this, entry) }
                )
            }
        }
    }

    companion object {
        private const val EXTRA_IMAGE_PATH = "extra_image_path"

        fun open(context: Context, entry: OmniFileEntry) {
            val (imgW, imgH) = probeImageSize(entry.path)
            val density = context.resources.displayMetrics.density
            val maxW = 860f * density
            val maxH = 680f * density
            val minSide = 320f * density

            val ratio = if (imgW > 0 && imgH > 0) imgW.toFloat() / imgH.toFloat() else 16f / 10f
            var targetW: Float
            var targetH: Float
            if (ratio >= maxW / maxH) {
                targetW = maxW
                targetH = (targetW / ratio).coerceAtLeast(minSide)
            } else {
                targetH = maxH
                targetW = (targetH * ratio).coerceAtLeast(minSide)
            }

            val intent = Intent(context, OmniImageViewerWindowActivity::class.java).apply {
                putExtra(EXTRA_IMAGE_PATH, entry.path)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
            }

            val options = ActivityOptions.makeBasic()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                options.setLaunchBounds(Rect(0, 0, targetW.roundToInt(), targetH.roundToInt()))
            }
            runCatching {
                context.startActivity(intent, options.toBundle())
            }.onFailure {
                context.startActivity(intent)
            }
        }

        private fun probeImageSize(path: String): Pair<Int, Int> {
            return runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, opts)
                var w = opts.outWidth
                var h = opts.outHeight
                if (w > 0 && h > 0) {
                    val exif = runCatching { ExifInterface(path) }.getOrNull()
                    val orientation = exif?.getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    ) ?: ExifInterface.ORIENTATION_NORMAL
                    if (orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
                        orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
                        orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
                        orientation == ExifInterface.ORIENTATION_TRANSVERSE
                    ) {
                        val tmp = w
                        w = h
                        h = tmp
                    }
                }
                w to h
            }.getOrDefault(0 to 0)
        }
    }
}

@Composable
private fun OmniImageViewerContent(
    entry: OmniFileEntry,
    onClose: () -> Unit,
    onOpenInfo: () -> Unit
) {
    val imageBitmap by produceState<ImageBitmap?>(null, entry.path) {
        value = withContext(Dispatchers.IO) { decodeHighResImage(entry.path) }
    }
    var showHud by remember { mutableStateOf(true) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.25f))
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val nextScale = (scale * zoom).coerceIn(1f, 4f)
                    scale = nextScale
                    offset = if (nextScale > 1.02f) offset + pan else Offset.Zero
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { showHud = !showHud }
            ),
        contentAlignment = Alignment.Center
    ) {
        if (imageBitmap != null) {
            Image(
                bitmap = imageBitmap!!,
                contentDescription = entry.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    }
            )
        } else {
            Text("正在加载图片…", color = Color.White.copy(alpha = 0.72f), fontSize = 14.sp)
        }

        // 顶部悬浮轻量控制胶囊（复刻截图顶部胶囊风格，点击图片可隐藏/显示）
        AnimatedVisibility(
            visible = showHud,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .systemBarsPadding()
                .padding(top = 14.dp, start = 16.dp, end = 16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.36f))
                        .clickable(role = Role.Button, onClick = onClose),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Color.White, modifier = Modifier.size(18.dp))
                }

                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.36f))
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = entry.name,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.36f))
                        .clickable(role = Role.Button, onClick = onOpenInfo),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Info, contentDescription = "简介", tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

private fun decodeHighResImage(path: String): ImageBitmap? {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeFile(path, opts) ?: return null
        val exif = runCatching { ExifInterface(path) }.getOrNull()
        val orientation = exif?.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        ) ?: ExifInterface.ORIENTATION_NORMAL
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        }
        val finalBmp = if (!matrix.isIdentity) {
            android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
        } else bmp
        finalBmp.asImageBitmap()
    }.getOrNull()
}
