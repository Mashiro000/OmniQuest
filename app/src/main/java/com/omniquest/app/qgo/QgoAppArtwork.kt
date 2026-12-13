package com.omniquest.app.qgo

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.ui.VisionTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * OmniBoost 应用图标与 Meta Horizon Store 封面加载器（带内存缓存与异步解码）。
 * 优先使用随包内置的 Meta Store 官方封面（store_artwork/catalog/<pkg>.webp 与 store_artwork/<pkg>/icon.png），
 * 再回退到 Horizon OS / Android PackageManager 的 VR/Launcher 图标与 Banner。
 */
internal object QgoArtworkCache {
    private val iconCache = LruCache<String, ImageBitmap>(120)
    private val coverCache = LruCache<String, ImageBitmap>(80)

    suspend fun loadIcon(context: Context, packageName: String): ImageBitmap? {
        iconCache.get(packageName)?.let { return it }
        return withContext(Dispatchers.IO) {
            iconCache.get(packageName)?.let { return@withContext it }
            val app = context.applicationContext
            val loaded = decodeAssetImage(app, "store_artwork/$packageName/icon.png")
                ?: loadPackageManagerIcon(app, packageName)
                ?: decodeAssetImage(app, "store_artwork/catalog/$packageName.webp")
            if (loaded != null) iconCache.put(packageName, loaded)
            loaded
        }
    }

    suspend fun loadCover(context: Context, packageName: String): ImageBitmap? {
        coverCache.get(packageName)?.let { return it }
        return withContext(Dispatchers.IO) {
            coverCache.get(packageName)?.let { return@withContext it }
            val app = context.applicationContext
            val loaded = decodeAssetImage(app, "store_artwork/catalog/$packageName.webp")
                ?: decodeAssetImage(app, "store_artwork/$packageName/icon.png")
                ?: loadPackageManagerBanner(app, packageName)
            if (loaded != null) coverCache.put(packageName, loaded)
            loaded
        }
    }

    private fun decodeAssetImage(context: Context, path: String): ImageBitmap? = runCatching {
        context.assets.open(path).use { stream ->
            BitmapFactory.decodeStream(stream)?.asImageBitmap()
        }
    }.getOrNull()

    private fun loadPackageManagerIcon(context: Context, packageName: String): ImageBitmap? {
        val pm = context.packageManager
        val defaultState = pm.defaultActivityIcon.constantState
        val vrIntent = Intent(Intent.ACTION_MAIN).addCategory("com.oculus.intent.category.VR").setPackage(packageName)
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
        val resolve = pm.queryIntentActivities(vrIntent, 0).firstOrNull()
            ?: pm.queryIntentActivities(launcherIntent, 0).firstOrNull()

        val drawable: Drawable? = runCatching {
            val fromResolve = resolve?.loadIcon(pm)?.takeUnless { it.constantState == defaultState }
            fromResolve ?: pm.getApplicationIcon(packageName).takeUnless { it.constantState == defaultState }
        }.getOrNull()

        return drawable?.toSquareImageBitmap(128)
    }

    private fun loadPackageManagerBanner(context: Context, packageName: String): ImageBitmap? {
        val pm = context.packageManager
        val vrIntent = Intent(Intent.ACTION_MAIN).addCategory("com.oculus.intent.category.VR").setPackage(packageName)
        val resolve = pm.queryIntentActivities(vrIntent, 0).firstOrNull()
        val drawable: Drawable? = runCatching {
            val activityBanner = resolve?.activityInfo?.banner?.takeIf { it != 0 }?.let {
                pm.getDrawable(packageName, it, resolve.activityInfo.applicationInfo)
            }
            activityBanner ?: pm.getApplicationBanner(packageName)
        }.getOrNull()
        return drawable?.toAspectImageBitmap(384, 216)
    }

    private fun Drawable.toSquareImageBitmap(size: Int): ImageBitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val prev = copyBounds()
        try {
            if (this is BitmapDrawable) setFilterBitmap(true)
            setBounds(0, 0, size, size)
            draw(Canvas(bmp))
        } finally {
            bounds = prev
        }
        return bmp.asImageBitmap()
    }

    private fun Drawable.toAspectImageBitmap(width: Int, height: Int): ImageBitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val prev = copyBounds()
        try {
            if (this is BitmapDrawable) setFilterBitmap(true)
            setBounds(0, 0, width, height)
            draw(Canvas(bmp))
        } finally {
            bounds = prev
        }
        return bmp.asImageBitmap()
    }
}

@Composable
internal fun rememberQgoAppIcon(packageName: String): ImageBitmap? {
    val context = LocalContext.current
    val state by produceState<ImageBitmap?>(initialValue = null, packageName) {
        value = QgoArtworkCache.loadIcon(context, packageName)
    }
    return state
}

@Composable
internal fun rememberQgoAppCover(packageName: String): ImageBitmap? {
    val context = LocalContext.current
    val state by produceState<ImageBitmap?>(initialValue = null, packageName) {
        value = QgoArtworkCache.loadCover(context, packageName)
    }
    return state
}

@Composable
internal fun QgoAppIconBadge(
    packageName: String,
    label: String,
    size: Dp = 38.dp,
    cornerRadius: Dp = 10.dp,
    modifier: Modifier = Modifier
) {
    val icon = rememberQgoAppIcon(packageName)
    if (icon != null) {
        Image(
            bitmap = icon,
            contentDescription = label,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(cornerRadius))
        )
    } else {
        val hue = rememberHue(packageName.ifBlank { label })
        val top = Color.hsv(hue, 0.48f, 0.56f)
        val bottom = Color.hsv((hue + 24f) % 360f, 0.58f, 0.34f)
        Box(
            modifier
                .size(size)
                .clip(RoundedCornerShape(cornerRadius))
                .background(Brush.verticalGradient(listOf(top, bottom))),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label.trim().firstOrNull()?.uppercase() ?: "?",
                color = VisionTokens.TextPrimary,
                fontSize = (size.value * 0.42f).sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
internal fun QgoAppCardCover(
    packageName: String,
    label: String,
    modifier: Modifier = Modifier
) {
    val cover = rememberQgoAppCover(packageName)
    val icon = rememberQgoAppIcon(packageName)

    Box(modifier = modifier) {
        when {
            cover != null -> {
                Image(
                    bitmap = cover,
                    contentDescription = label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            icon != null -> {
                // 使用模糊放大图标作为氛围底色 + 居中清晰图标，保持宫格卡片视觉统一
                Image(
                    bitmap = icon,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alpha = 0.42f,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(22.dp)
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.25f)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = icon,
                        contentDescription = label,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(14.dp))
                    )
                }
            }
            else -> {
                val hue = rememberHue(packageName.ifBlank { label })
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    Color.hsv(hue, 0.45f, 0.36f),
                                    Color.hsv((hue + 28f) % 360f, 0.55f, 0.20f)
                                )
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label.trim().firstOrNull()?.uppercase() ?: "?",
                        color = VisionTokens.TextPrimary.copy(alpha = 0.85f),
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

private fun rememberHue(seed: String): Float =
    ((seed.hashCode().toLong() and 0xFFFFFFFFL) % 360L).toFloat()
