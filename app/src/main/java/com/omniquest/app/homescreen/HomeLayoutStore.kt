package com.omniquest.app.homescreen

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** 主屏幕网格条目：普通应用或可展开的文件夹。 */
internal sealed class HomeGridItem {
    abstract val id: String
    abstract val label: String
    abstract val shortLabel: String
    abstract val componentKey: ComponentName

    data class App(val app: LaunchableApp) : HomeGridItem() {
        override val id: String = "app:${app.component.flattenToShortString()}"
        override val label: String = app.label
        override val shortLabel: String = app.shortLabel
        override val componentKey: ComponentName = app.component
    }

    data class Folder(
        val folderId: String,
        val name: String,
        val apps: List<LaunchableApp>,
    ) : HomeGridItem() {
        override val id: String = "folder:$folderId"
        override val label: String = name
        override val shortLabel: String = name
        override val componentKey: ComponentName = ComponentName("com.omniquest.folder", folderId)
    }
}

/**
 * 主屏幕自定义排序与文件夹持久化仓库（按分类分别保存至 SharedPreferences）。
 */
internal object HomeLayoutStore {
    private const val PREFS_NAME = "omniquest_home_layout_v1"

    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    private val folderBitmapCache = LinkedHashMap<String, Bitmap>(32, 0.75f, true)

    fun applyLayout(
        context: Context,
        filterKey: String,
        rawApps: List<LaunchableApp>,
    ): List<HomeGridItem> {
        if (rawApps.isEmpty()) return emptyList()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedJson = prefs.getString(filterKey, null)
            ?: return rawApps.map { HomeGridItem.App(it) }

        val byKey = rawApps.associateBy { it.component.flattenToShortString() }
        val usedKeys = HashSet<String>(rawApps.size)
        val result = ArrayList<HomeGridItem>(rawApps.size)

        runCatching {
            val arr = JSONArray(savedJson)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                when (obj.optString("t")) {
                    "app" -> {
                        val k = obj.optString("k")
                        val app = byKey[k]
                        if (app != null && usedKeys.add(k)) {
                            result.add(HomeGridItem.App(app))
                        }
                    }

                    "folder" -> {
                        val fid = obj.optString("id").ifBlank { "f_${UUID.randomUUID().toString().take(8)}" }
                        val fname = obj.optString("name").ifBlank { "文件夹" }
                        val itemsArr = obj.optJSONArray("items") ?: continue
                        val folderApps = ArrayList<LaunchableApp>()
                        for (j in 0 until itemsArr.length()) {
                            val k = itemsArr.optString(j)
                            val app = byKey[k]
                            if (app != null && usedKeys.add(k)) {
                                folderApps.add(app)
                            }
                        }
                        when {
                            folderApps.size >= 2 -> result.add(HomeGridItem.Folder(fid, fname, folderApps))
                            folderApps.size == 1 -> result.add(HomeGridItem.App(folderApps[0]))
                        }
                    }
                }
            }
        }

        // 将新安装或尚未记录的应用追加至末尾
        for (app in rawApps) {
            val k = app.component.flattenToShortString()
            if (usedKeys.add(k)) {
                result.add(HomeGridItem.App(app))
            }
        }
        return result
    }

    fun saveLayout(context: Context, filterKey: String, items: List<HomeGridItem>) {
        val arr = JSONArray()
        for (item in items) {
            when (item) {
                is HomeGridItem.App -> {
                    arr.put(
                        JSONObject()
                            .put("t", "app")
                            .put("k", item.app.component.flattenToShortString())
                    )
                }

                is HomeGridItem.Folder -> {
                    if (item.apps.size >= 2) {
                        val sub = JSONArray()
                        item.apps.forEach { sub.put(it.component.flattenToShortString()) }
                        arr.put(
                            JSONObject()
                                .put("t", "folder")
                                .put("id", item.folderId)
                                .put("name", item.name)
                                .put("items", sub)
                        )
                    } else if (item.apps.size == 1) {
                        arr.put(
                            JSONObject()
                                .put("t", "app")
                                .put("k", item.apps[0].component.flattenToShortString())
                        )
                    }
                }
            }
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(filterKey, arr.toString())
            .apply()
        _revision.value++
    }

    fun reorder(
        context: Context,
        filterKey: String,
        items: List<HomeGridItem>,
        fromId: String,
        toId: String,
    ): List<HomeGridItem> {
        val fromIdx = items.indexOfFirst { it.id == fromId }
        val toIdx = items.indexOfFirst { it.id == toId }
        if (fromIdx < 0 || toIdx < 0 || fromIdx == toIdx) return items
        val mutable = items.toMutableList()
        val moved = mutable.removeAt(fromIdx)
        mutable.add(toIdx, moved)
        saveLayout(context, filterKey, mutable)
        return mutable
    }

    /**
     * 跨页拖动松手时，若未碰到具体目标图标且图标仍停留在旧页，自动落入目标页末尾槽位。
     */
    fun moveToPageEnd(
        context: Context,
        filterKey: String,
        items: List<HomeGridItem>,
        itemId: String,
        targetPage: Int,
        pageSize: Int = 13,
    ): List<HomeGridItem> {
        val fromIdx = items.indexOfFirst { it.id == itemId }
        if (fromIdx < 0) return items
        val currentPage = fromIdx / pageSize
        if (currentPage == targetPage) return items
        val mutable = items.toMutableList()
        val moved = mutable.removeAt(fromIdx)
        val desiredIdx = ((targetPage + 1) * pageSize - 1).coerceIn(0, mutable.size)
        mutable.add(desiredIdx, moved)
        saveLayout(context, filterKey, mutable)
        return mutable
    }

    /**
     * 将拖动的应用合并到目标应用（新建文件夹）或目标文件夹（加入现有文件夹）。
     * 返回新/更新后的文件夹 id；若无法合并返回 null。
     */
    fun mergeIntoFolder(
        context: Context,
        filterKey: String,
        items: List<HomeGridItem>,
        draggedId: String,
        targetId: String,
        defaultFolderName: String,
    ): String? {
        if (draggedId == targetId) return null
        val dragIdx = items.indexOfFirst { it.id == draggedId }
        val targetIdx = items.indexOfFirst { it.id == targetId }
        if (dragIdx < 0 || targetIdx < 0) return null
        val dragged = items[dragIdx] as? HomeGridItem.App ?: return null
        val target = items[targetIdx]

        val mutable = items.toMutableList()
        val resultingFolderId: String
        when (target) {
            is HomeGridItem.App -> {
                val fid = "f_${UUID.randomUUID().toString().take(8)}"
                resultingFolderId = fid
                mutable[targetIdx] = HomeGridItem.Folder(
                    folderId = fid,
                    name = defaultFolderName,
                    apps = listOf(target.app, dragged.app),
                )
                mutable.removeAt(dragIdx)
            }

            is HomeGridItem.Folder -> {
                resultingFolderId = target.folderId
                if (target.apps.none { it.component == dragged.app.component }) {
                    mutable[targetIdx] = target.copy(apps = target.apps + dragged.app)
                }
                mutable.removeAt(dragIdx)
            }
        }
        saveLayout(context, filterKey, mutable)
        return resultingFolderId
    }

    fun renameFolder(
        context: Context,
        filterKey: String,
        items: List<HomeGridItem>,
        folderId: String,
        newName: String,
    ) {
        val clean = newName.trim().ifBlank { "文件夹" }
        val idx = items.indexOfFirst { it is HomeGridItem.Folder && it.folderId == folderId }
        if (idx < 0) return
        val folder = items[idx] as HomeGridItem.Folder
        if (folder.name == clean) return
        val mutable = items.toMutableList()
        mutable[idx] = folder.copy(name = clean)
        saveLayout(context, filterKey, mutable)
    }

    /**
     * 将应用从文件夹移出到主屏幕（若文件夹仅剩 1 个应用则自动解包还原为普通图标）。
     */
    fun removeAppFromFolder(
        context: Context,
        filterKey: String,
        items: List<HomeGridItem>,
        folderId: String,
        appComponent: ComponentName,
    ) {
        val idx = items.indexOfFirst { it is HomeGridItem.Folder && it.folderId == folderId }
        if (idx < 0) return
        val folder = items[idx] as HomeGridItem.Folder
        val extracted = folder.apps.firstOrNull { it.component == appComponent } ?: return
        val remaining = folder.apps.filterNot { it.component == appComponent }

        val mutable = items.toMutableList()
        when {
            remaining.size >= 2 -> {
                mutable[idx] = folder.copy(apps = remaining)
                mutable.add((idx + 1).coerceAtMost(mutable.size), HomeGridItem.App(extracted))
            }

            remaining.size == 1 -> {
                mutable[idx] = HomeGridItem.App(remaining[0])
                mutable.add((idx + 1).coerceAtMost(mutable.size), HomeGridItem.App(extracted))
            }

            else -> {
                mutable[idx] = HomeGridItem.App(extracted)
            }
        }
        saveLayout(context, filterKey, mutable)
    }

    fun reorderInsideFolder(
        context: Context,
        filterKey: String,
        items: List<HomeGridItem>,
        folderId: String,
        fromComponent: ComponentName,
        toComponent: ComponentName,
    ) {
        val idx = items.indexOfFirst { it is HomeGridItem.Folder && it.folderId == folderId }
        if (idx < 0) return
        val folder = items[idx] as HomeGridItem.Folder
        val fromIdx = folder.apps.indexOfFirst { it.component == fromComponent }
        val toIdx = folder.apps.indexOfFirst { it.component == toComponent }
        if (fromIdx < 0 || toIdx < 0 || fromIdx == toIdx) return
        val updated = folder.apps.toMutableList()
        val moved = updated.removeAt(fromIdx)
        updated.add(toIdx, moved)
        val mutable = items.toMutableList()
        mutable[idx] = folder.copy(apps = updated)
        saveLayout(context, filterKey, mutable)
    }

    /**
     * 多页文件夹内跨页拖动至目标页空白区松手时，将应用落位至目标页末尾槽位。
     */
    fun moveAppToFolderPageEnd(
        context: Context,
        filterKey: String,
        items: List<HomeGridItem>,
        folderId: String,
        appComponent: ComponentName,
        targetPage: Int,
        pageSize: Int = 7,
        allowSamePage: Boolean = false,
    ) {
        val idx = items.indexOfFirst { it is HomeGridItem.Folder && it.folderId == folderId }
        if (idx < 0) return
        val folder = items[idx] as HomeGridItem.Folder
        val fromIdx = folder.apps.indexOfFirst { it.component == appComponent }
        if (fromIdx < 0) return
        if (!allowSamePage && fromIdx / pageSize == targetPage) return
        val updated = folder.apps.toMutableList()
        val moved = updated.removeAt(fromIdx)
        val desiredIdx = ((targetPage + 1) * pageSize - 1).coerceIn(0, updated.size)
        if (fromIdx == desiredIdx) return
        updated.add(desiredIdx, moved)
        val mutable = items.toMutableList()
        mutable[idx] = folder.copy(apps = updated)
        saveLayout(context, filterKey, mutable)
    }

    /**
     * 生成与 Compose 文件夹图标一致的收起态磨砂玻璃球预览位图，供 3D 双目立体翻页层复用。
     */
    fun getOrRenderFolderBitmap(
        folder: HomeGridItem.Folder,
        useInitialFallback: Boolean,
        sizePx: Int = HOME_ICON_TEXTURE_SIZE,
    ): Bitmap {
        val previewApps = folder.apps.take(4)
        val cacheKey = buildString {
            append(folder.folderId)
            append('|')
            append(useInitialFallback)
            append('|')
            append(sizePx)
            previewApps.forEach {
                append('|')
                append(it.component.flattenToShortString())
            }
        }
        folderBitmapCache[cacheKey]?.takeIf { !it.isRecycled }?.let { return it }

        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val s = sizePx.toFloat()
        val cx = s / 2f
        val cy = s / 2f
        val r = s / 2f

        // 1) 半透明中性磨砂玻璃圆球底座
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx,
                cy * 0.72f,
                r * 1.15f,
                intArrayOf(
                    android.graphics.Color.argb(122, 232, 236, 244),
                    android.graphics.Color.argb(104, 168, 174, 186),
                    android.graphics.Color.argb(118, 120, 126, 138),
                ),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(cx, cy, r, basePaint)

        // 2) 柔和玻璃折光边缘（无硬描边）
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = s * 0.022f
            shader = LinearGradient(
                0f, 0f, s, s,
                intArrayOf(
                    android.graphics.Color.argb(120, 255, 255, 255),
                    android.graphics.Color.argb(18, 255, 255, 255),
                    android.graphics.Color.argb(72, 255, 255, 255),
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(cx, cy, r - rimPaint.strokeWidth / 2f, rimPaint)

        // 3) 内部迷你圆形图标排布（2 个时水平居中并排；3~4 个时 2x2 居中排布）
        val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val centers = miniIconLayout(previewApps.size, s)
        val miniRadius = centers.second
        val clipPath = Path()
        val dst = RectF()
        previewApps.forEachIndexed { idx, app ->
            val (mx, my) = centers.first[idx]
            val showInitial = useInitialFallback && app.fallbackInitialIcon != null
            val bgImg: ImageBitmap = if (showInitial) app.fallbackInitialIcon!! else (app.iconLayers?.background ?: app.icon)
            val fgImg: ImageBitmap? = if (showInitial) null else app.iconLayers?.foreground
            dst.set(mx - miniRadius, my - miniRadius, mx + miniRadius, my + miniRadius)
            clipPath.rewind()
            clipPath.addCircle(mx, my, miniRadius, Path.Direction.CW)
            val save = canvas.save()
            canvas.clipPath(clipPath)
            canvas.drawBitmap(bgImg.asAndroidBitmap(), null, dst, bmpPaint)
            fgImg?.let { canvas.drawBitmap(it.asAndroidBitmap(), null, dst, bmpPaint) }
            canvas.restoreToCount(save)
        }

        if (folderBitmapCache.size >= 32) {
            val eldest = folderBitmapCache.keys.firstOrNull()
            if (eldest != null) folderBitmapCache.remove(eldest)
        }
        folderBitmapCache[cacheKey] = bmp
        return bmp
    }

    /**
     * 返回迷你图标中心点列表（相对于 sizePx）与半径，供 Compose 与位图绘制保持 1:1 对齐。
     */
    fun miniIconLayout(count: Int, sizePx: Float): Pair<List<Pair<Float, Float>>, Float> {
        val cx = sizePx / 2f
        val cy = sizePx / 2f
        return when (count.coerceIn(1, 4)) {
            1 -> listOf(cx to cy) to (sizePx * 0.24f)
            2 -> {
                val r = sizePx * 0.185f
                val dx = sizePx * 0.215f
                listOf((cx - dx) to cy, (cx + dx) to cy) to r
            }
            else -> {
                val r = sizePx * 0.165f
                val dx = sizePx * 0.195f
                val dy = sizePx * 0.195f
                val list = listOf(
                    (cx - dx) to (cy - dy),
                    (cx + dx) to (cy - dy),
                    (cx - dx) to (cy + dy),
                    (cx + dx) to (cy + dy),
                ).take(count.coerceAtMost(4))
                list to r
            }
        }
    }
}
