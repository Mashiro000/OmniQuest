package com.omniquest.app.homescreen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Log
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * 内存 + 磁盘二级图标缓存：
 * - 按 `packageName + lastUpdateTime + versionCode + flags` 校验版本，应用更新/重装自动失效。
 * - 磁盘写入走独立后台协程，不阻塞主屏幕首次上屏。
 * - 像素级无损存储（API 30+ WEBP_LOSSLESS），与原光栅化结果完全一致。
 */
internal object HomeIconDiskCache {
    private const val TAG = "HomeIconDiskCache"
    private const val CACHE_DIR_NAME = "home_icons_v1"

    private val writeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(2))
    private val memoryCache = ConcurrentHashMap<String, CachedEntry>()

    private data class CachedEntry(
        val fingerprint: String,
        val artwork: HomeIconArtwork,
    )

    private fun cacheDir(context: Context): File =
        File(context.cacheDir, CACHE_DIR_NAME).also { if (!it.exists()) it.mkdirs() }

    private fun safeKey(packageName: String): String =
        packageName.replace(Regex("[^A-Za-z0-9._-]"), "_")

    fun get(context: Context, packageName: String, fingerprint: String): HomeIconArtwork? {
        memoryCache[packageName]?.let { cached ->
            if (cached.fingerprint == fingerprint) return cached.artwork
        }
        val dir = File(context.cacheDir, CACHE_DIR_NAME)
        if (!dir.isDirectory) return null
        val key = safeKey(packageName)
        val metaFile = File(dir, "$key.meta")
        if (!metaFile.isFile) return null
        val lines = runCatching { metaFile.readLines() }.getOrNull() ?: return null
        if (lines.firstOrNull() != fingerprint) return null
        val flags = lines.getOrNull(1).orEmpty()
        val hasLayers = flags.contains('L')
        val hasFallback = flags.contains('F')

        val iconBmp = decodeFile(File(dir, "${key}_icon.webp")) ?: return null
        val layers = if (hasLayers) {
            val bg = decodeFile(File(dir, "${key}_bg.webp")) ?: return null
            val fg = decodeFile(File(dir, "${key}_fg.webp")) ?: return null
            AppIconLayers(bg.asImageBitmap(), fg.asImageBitmap())
        } else null
        val fallback = if (hasFallback) {
            decodeFile(File(dir, "${key}_init.webp"))?.asImageBitmap()
        } else null

        val artwork = HomeIconArtwork(iconBmp.asImageBitmap(), layers, fallback)
        memoryCache[packageName] = CachedEntry(fingerprint, artwork)
        return artwork
    }

    fun put(context: Context, packageName: String, fingerprint: String, artwork: HomeIconArtwork) {
        memoryCache[packageName] = CachedEntry(fingerprint, artwork)
        val appContext = context.applicationContext
        writeScope.launch {
            runCatching {
                val dir = cacheDir(appContext)
                val key = safeKey(packageName)
                val iconFile = File(dir, "${key}_icon.webp")
                val bgFile = File(dir, "${key}_bg.webp")
                val fgFile = File(dir, "${key}_fg.webp")
                val initFile = File(dir, "${key}_init.webp")
                val metaFile = File(dir, "$key.meta")

                writeBitmap(iconFile, artwork.image.asAndroidBitmap())
                val layers = artwork.layers
                if (layers != null) {
                    writeBitmap(bgFile, layers.background.asAndroidBitmap())
                    writeBitmap(fgFile, layers.foreground.asAndroidBitmap())
                } else {
                    bgFile.delete()
                    fgFile.delete()
                }
                val fallback = artwork.fallbackInitial
                if (fallback != null) {
                    writeBitmap(initFile, fallback.asAndroidBitmap())
                } else {
                    initFile.delete()
                }
                val flags = buildString {
                    if (layers != null) append('L')
                    if (fallback != null) append('F')
                }
                val tmpMeta = File(dir, "$key.meta.tmp")
                tmpMeta.writeText("$fingerprint\n$flags\n")
                if (!tmpMeta.renameTo(metaFile)) {
                    metaFile.writeText("$fingerprint\n$flags\n")
                    tmpMeta.delete()
                }
            }.onFailure {
                Log.w(TAG, "Failed to persist icon cache for $packageName", it)
            }
        }
    }

    private fun decodeFile(file: File): Bitmap? {
        if (!file.isFile) return null
        return runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun writeBitmap(target: File, bitmap: Bitmap) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSLESS
        } else {
            Bitmap.CompressFormat.PNG
        }
        FileOutputStream(tmp).use { out ->
            bitmap.compress(format, 100, out)
        }
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) tmp.delete()
        }
    }
}
