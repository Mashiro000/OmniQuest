package com.omniquest.omnispace

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.Vector2
import com.meta.spatial.core.Vector3
import com.meta.spatial.runtime.AlphaMode
import com.meta.spatial.runtime.BlendMode
import com.meta.spatial.runtime.DepthWrite
import com.meta.spatial.runtime.HitInfo
import com.meta.spatial.runtime.InputListener
import com.meta.spatial.runtime.MaterialSidedness
import com.meta.spatial.runtime.PointerEventType
import com.meta.spatial.runtime.SceneMaterial
import com.meta.spatial.runtime.SceneMesh
import com.meta.spatial.runtime.SceneObject
import com.meta.spatial.runtime.SceneTexture
import com.meta.spatial.toolkit.Mesh
import com.meta.spatial.toolkit.MeshCollision
import com.meta.spatial.toolkit.MeshCreationSystem
import com.meta.spatial.toolkit.Scale
import com.meta.spatial.toolkit.SceneObjectSystem
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.TransformParent
import com.meta.spatial.toolkit.Visible
import com.omniquest.core.model.SpatialAppContract as Spatial
import dev.questui.QuestPageControl
import dev.questui.QuestSelectionItem
import dev.questui.QuestTabBar
import kotlin.math.abs

/** Exact 2D HomeScreen.kt tab order and drawable resources (including Tools tab). */
internal enum class SpatialHomeTab(val title: String, val drawableRes: Int) {
    ALL("全部应用", R.drawable.home_tab_all),
    VR("VR 应用", R.drawable.home_tab_immersive),
    ANDROID("2D 应用", R.drawable.home_tab_android),
    QUEST("Quest 应用", R.drawable.home_tab_system),
    PHONE("手机应用", R.drawable.home_tab_phone),
    TOOLS("工具", 0),
}

private val DefaultHomeTint = ComposeColor(0xFF24201D)

/**
 * Native Meta Spatial SDK 3D Home Screen controller.
 * Visual appearance matches 2D HomeScreen.kt 100% (icon rounding, sizes, labels, tabs, tools,
 * pagination dots) while adding true-3D +Z depth tab transitions, -Z hover float, and subtle
 * room-adaptive PBR lighting with zero flicker.
 */
internal class SpatialHome3DController(
    private val homePivot: Entity,
    private val meshCreationSystem: MeshCreationSystem,
    private val sceneObjectSystem: SceneObjectSystem,
    private val onAppSelected: (SpatialCatalogEntry) -> Unit,
) {
    val activeTab = mutableStateOf(SpatialHomeTab.ALL)
    val currentPage = mutableIntStateOf(0)
    val pageCount = mutableIntStateOf(1)
    val railOpacityPercent = mutableIntStateOf(100)

    private var settings = SpatialHomeSettings()
    private var config = buildConfig(settings)

    private var catalog: List<SpatialCatalogEntry> = emptyList()
    private val rawIconBytes = HashMap<String, ByteArray>()
    private val iconTextures = HashMap<String, SceneTexture>()
    private val labelTextures = HashMap<String, SceneTexture>()
    private val fallbackTexture: SceneTexture
    private val shadowTexture: SceneTexture

    private val activeTiles: List<TileRig>
    private val exitingTiles: List<TileRig>

    private var displayedApps: List<SpatialCatalogEntry> = emptyList()
    private var exitingApps: List<SpatialCatalogEntry> = emptyList()
    private var transitionElapsedMs = 0f
    private var isCategorySwitch = false
    private var transitionActive = false
    private var wasVisible = false
    private var destroyed = false

    // Unified gesture plane interaction state (reliable click, hover, and horizontal swipe-to-page)
    private var hoveredSlot = -1
    private var pointerDownSource: Entity? = null
    private var pointerDownU = 0f
    private var pointerDownV = 0f
    private var pointerDownSlot = -1
    private var dragPageOffset = 0f // in page units (-1..+1)
    private var dragActive = false
    private var dragBoundNeighborPage = -1
    private var scrollCooldownMs = 0L

    // Horizontal page slide animation state (distinct from Tab switch fly-in!)
    private var pageSlideActive = false
    private var pageSlideDirection = 1 // +1 = moved to next page (slides left), -1 = moved to prev page (slides right)
    private val pageSlideSpring = SpatialSpring(13.5f, initial = 0f)

    init {
        val shadowBmp = SpatialIconLighting.createSoftShadowBitmap(128)
        shadowTexture = SpatialIconLighting.createCrispTexture(shadowBmp)
        shadowBmp.recycle()

        val placeholderBmp = createInitialIconBitmap("•", cornerPercent = settings.iconRounding)
        fallbackTexture = SpatialIconLighting.createCrispTexture(placeholderBmp)
        placeholderBmp.recycle()

        activeTiles = List(SpatialHomeAnimator.SLOTS_PER_PAGE) { slot ->
            createTileRig(slot = slot, interactive = true)
        }
        exitingTiles = List(SpatialHomeAnimator.SLOTS_PER_PAGE) { slot ->
            createTileRig(slot = slot, interactive = false)
        }
    }

    private fun buildConfig(s: SpatialHomeSettings): SpatialHomeTransitionConfig {
        val colFactor = s.columnSpacingPercent / 100f
        val rowFactor = s.rowSpacingPercent / 100f
        return SpatialHomeTransitionConfig(
            cellWidthMeters = BASE_CELL_WIDTH * colFactor,
            rowHeightMeters = BASE_ROW_HEIGHT * rowFactor,
            iconSizeMeters = BASE_ICON_SIZE,
            ringStaggerMs = s.ringStaggerMs.toFloat(),
            switchOverlapMs = s.switchOverlapMs.toFloat(),
            exitDurationMs = 200f,
            exitRetreatMeters = 0.18f,
            enterStartMeters = -0.24f,
            hoverLiftMeters = -0.018f,
            hoverTiltDegrees = 3.5f,
        )
    }

    /**
     * Attaches an invisible Panel gesture plane in front of the 3D icon grid so hover, click-to-launch,
     * horizontal swipe-to-page, and thumbstick scroll work reliably with both controllers and hands.
     */
    fun attachGesturePlane(gestureEntity: Entity, planeWidth: Float, planeHeight: Float) {
        sceneObjectSystem.replaceOrReuseSceneObjectFuture(gestureEntity).thenAccept { sceneObj ->
            sceneObj.addInputListener(object : InputListener {
                override fun onPointerEvent(
                    receiver: SceneObject,
                    hitInfo: HitInfo,
                    type: Int,
                    sourceOfInput: Entity,
                    scrollInfo: Vector2,
                    semanticType: Int,
                ) {
                    if (destroyed) return
                    val u = hitInfo.textureCoordinate.x
                    val v = hitInfo.textureCoordinate.y

                    // Thumbstick / touchpad horizontal scroll to turn pages
                    if (abs(scrollInfo.x) > 0.45f) {
                        val now = android.os.SystemClock.uptimeMillis()
                        if (now - scrollCooldownMs > 320L) {
                            scrollCooldownMs = now
                            if (scrollInfo.x > 0f) selectPage(currentPage.intValue + 1)
                            else selectPage(currentPage.intValue - 1)
                        }
                    }

                    when (type) {
                        PointerEventType.Hover.id -> {
                            hoveredSlot = SpatialHomeAnimator.hitTestSlot(u, v, planeWidth, planeHeight, displayedApps.size, config)
                        }
                        PointerEventType.Unhover.id -> {
                            hoveredSlot = -1
                            if (pointerDownSource == sourceOfInput) {
                                finishGesture(u, planeWidth, cancelled = true)
                            }
                        }
                        PointerEventType.Select.id -> {
                            pointerDownSource = sourceOfInput
                            pointerDownU = u
                            pointerDownV = v
                            pointerDownSlot = SpatialHomeAnimator.hitTestSlot(u, v, planeWidth, planeHeight, displayedApps.size, config)
                            dragActive = false
                            dragPageOffset = 0f
                            dragBoundNeighborPage = -1
                        }
                        PointerEventType.Move.id -> {
                            if (pointerDownSource == sourceOfInput) {
                                val du = u - pointerDownU
                                val dv = v - pointerDownV
                                if (!dragActive && abs(du) > 0.04f && abs(du) > abs(dv) * 1.15f) {
                                    dragActive = true
                                    transitionActive = false
                                    pageSlideActive = false
                                }
                                if (dragActive && pageCount.intValue > 1) {
                                    val rawOffset = (du * 1.25f).coerceIn(-0.95f, 0.95f)
                                    val atFirst = currentPage.intValue == 0 && rawOffset > 0f
                                    val atLast = currentPage.intValue >= pageCount.intValue - 1 && rawOffset < 0f
                                    dragPageOffset = if (atFirst || atLast) rawOffset * 0.25f else rawOffset

                                    // Bind adjacent page into exitingTiles so both pages slide continuously with 3D edge retreat
                                    val neighborIdx = when {
                                        rawOffset < -0.01f && currentPage.intValue < pageCount.intValue - 1 -> currentPage.intValue + 1
                                        rawOffset > 0.01f && currentPage.intValue > 0 -> currentPage.intValue - 1
                                        else -> -1
                                    }
                                    if (neighborIdx != dragBoundNeighborPage) {
                                        dragBoundNeighborPage = neighborIdx
                                        val pages = currentTabPages()
                                        exitingApps = if (neighborIdx >= 0) pages.getOrNull(neighborIdx).orEmpty() else emptyList()
                                        bindRigs(exitingTiles, exitingApps)
                                    }
                                }
                            } else {
                                hoveredSlot = SpatialHomeAnimator.hitTestSlot(u, v, planeWidth, planeHeight, displayedApps.size, config)
                            }
                        }
                        PointerEventType.Unselect.id -> {
                            if (pointerDownSource == sourceOfInput) {
                                finishGesture(u, planeWidth, cancelled = false)
                            }
                        }
                        PointerEventType.Cancel.id -> {
                            hoveredSlot = -1
                            if (pointerDownSource == sourceOfInput) {
                                finishGesture(u, planeWidth, cancelled = true)
                            }
                        }
                    }
                }
            })
        }
    }

    private fun finishGesture(endU: Float, planeWidth: Float, cancelled: Boolean) {
        val du = endU - pointerDownU
        val wasDrag = dragActive
        val tappedSlot = pointerDownSlot
        val releasedOffset = dragPageOffset
        pointerDownSource = null
        pointerDownSlot = -1
        dragActive = false
        dragPageOffset = 0f
        dragBoundNeighborPage = -1

        if (cancelled) {
            if (wasDrag) {
                // Spring back to current page smoothly
                pageSlideDirection = if (releasedOffset < 0f) 1 else -1
                pageSlideSpring.reset(releasedOffset)
                pageSlideActive = true
            }
            return
        }

        if (wasDrag && pageCount.intValue > 1) {
            if (du < -0.10f && currentPage.intValue < pageCount.intValue - 1) {
                selectPage(currentPage.intValue + 1, initialOffset = 1f + releasedOffset)
                return
            } else if (du > 0.10f && currentPage.intValue > 0) {
                selectPage(currentPage.intValue - 1, initialOffset = -1f + releasedOffset)
                return
            } else {
                // Rubber-band spring back to 0
                pageSlideDirection = if (releasedOffset < 0f) 1 else -1
                pageSlideSpring.reset(releasedOffset)
                pageSlideActive = true
                return
            }
        }
        // Clean click on an app icon!
        val entry = displayedApps.getOrNull(tappedSlot) ?: return
        Log.i(TAG, "Clicked 3D home app: ${entry.label} (${entry.kind})")
        onAppSelected(entry)
    }

    private fun iconScaleMultiplier(): Float =
        (settings.iconSizePercent / 87f).coerceIn(0.58f, 1.16f)

    @OptIn(com.meta.spatial.core.SpatialSDKExperimentalAPI::class)
    private fun createTileRig(slot: Int, interactive: Boolean): TileRig {
        val poolTag = if (interactive) "active" else "exit"
        val root = Entity.create(
            listOf(
                TransformParent(homePivot),
                Transform(Pose()),
                Visible(false),
            ),
        )
        val halfIconVisual = BASE_ICON_SIZE / 2f
        // Expand quad proportionally to match the 384x384 canvas (240x240 content + 72px transparent padding)
        val halfIconQuad = halfIconVisual * SpatialIconLighting.ICON_QUAD_SCALE
        val iconMat = SpatialIconLighting.createIconBlurMaterial(fallbackTexture, renderOrder = 20)
        val iconUri = "mesh://omniquest/home_${poolTag}_icon_$slot"
        meshCreationSystem.meshManager.meshCreators[iconUri] = {
            SpatialIconLighting.createViewerFacingQuad(halfIconQuad, halfIconQuad, iconMat)
        }
        val iconEntity = Entity.create(
            listOf(
                TransformParent(root),
                Transform(Pose()),
                Mesh(Uri.parse(iconUri), hittable = MeshCollision.NoCollision),
                Visible(false),
            ),
        )

        val shadowHalf = halfIconVisual * 1.15f
        val shadowMat = SpatialIconLighting.createShadowMaterial(shadowTexture, renderOrder = 10)
        val shadowUri = "mesh://omniquest/home_${poolTag}_shadow_$slot"
        meshCreationSystem.meshManager.meshCreators[shadowUri] = {
            SpatialIconLighting.createViewerFacingQuad(shadowHalf, shadowHalf, shadowMat)
        }
        val shadowEntity = Entity.create(
            listOf(
                TransformParent(root),
                Transform(Pose(Vector3(0f, -0.004f, SHADOW_BASE_Z))),
                Mesh(Uri.parse(shadowUri), hittable = MeshCollision.NoCollision),
                Visible(false),
            ),
        )

        val labelHalfW = BASE_CELL_WIDTH * 0.48f
        // Match LABEL_BITMAP_WIDTH : LABEL_BITMAP_HEIGHT (640:120) exactly so text is never squished!
        val labelHalfH = labelHalfW * (SpatialIconLighting.LABEL_BITMAP_HEIGHT.toFloat() / SpatialIconLighting.LABEL_BITMAP_WIDTH.toFloat())
        val labelMat = SpatialIconLighting.createIconBlurMaterial(fallbackTexture, renderOrder = 30)
        val labelUri = "mesh://omniquest/home_${poolTag}_label_$slot"
        meshCreationSystem.meshManager.meshCreators[labelUri] = {
            SpatialIconLighting.createViewerFacingQuad(labelHalfW, labelHalfH, labelMat)
        }
        val labelEntity = Entity.create(
            listOf(
                TransformParent(root),
                Transform(Pose(Vector3(0f, -(halfIconVisual + 0.017f), LABEL_BASE_Z))),
                Mesh(Uri.parse(labelUri), hittable = MeshCollision.NoCollision),
                Visible(false),
            ),
        )

        val rig = TileRig(
            slot = slot,
            root = root,
            iconEntity = iconEntity,
            shadowEntity = shadowEntity,
            labelEntity = labelEntity,
            iconMaterial = iconMat,
            shadowMaterial = shadowMat,
            labelMaterial = labelMat,
            enterSpring = SpatialSpring(config.enterSpringOmega, initial = 1f),
            hoverSpring = SpatialSpring(config.hoverSpringOmega, initial = 0f),
        )

        if (interactive) {
            sceneObjectSystem.replaceOrReuseSceneObjectFuture(iconEntity).thenAccept { obj ->
                obj.addInputListener(object : InputListener {
                    override fun onHoverStart(receiver: SceneObject, sourceOfInput: Entity) {
                        rig.hoveredBy.add(sourceOfInput)
                    }

                    override fun onHoverStop(receiver: SceneObject, sourceOfInput: Entity) {
                        rig.hoveredBy.remove(sourceOfInput)
                    }

                    override fun onClick(receiver: SceneObject, hitInfo: HitInfo, sourceOfInput: Entity) {
                        rig.boundEntry?.let(onAppSelected)
                    }
                })
            }
        }
        return rig
    }

    fun updateCatalog(entries: List<SpatialCatalogEntry>, newSettings: SpatialHomeSettings) {
        if (destroyed) return
        val roundingChanged = newSettings.iconRounding != settings.iconRounding
        val labelSizeChanged = newSettings.labelSizeSp != settings.labelSizeSp
        settings = newSettings
        config = buildConfig(newSettings)
        railOpacityPercent.intValue = newSettings.railOpacityPercent
        catalog = entries

        if (roundingChanged) {
            iconTextures.values.forEach { it.destroy() }
            iconTextures.clear()
            // Re-decode any cached icon bytes with the synced cornerPercent
            val copy = HashMap(rawIconBytes)
            ingestIcons(copy)
        }
        if (labelSizeChanged) {
            labelTextures.values.forEach { it.destroy() }
            labelTextures.clear()
        }

        Log.i(
            TAG,
            "Synced 2D HomeMenuSettings: rounding=${settings.iconRounding}% iconSize=${settings.iconSizePercent}% " +
                "label=${settings.labelSizeSp}sp systemApps=${settings.showSystemApps} " +
                "ringStagger=${settings.ringStaggerMs}ms overlap=${settings.switchOverlapMs}ms",
        )
        refreshDisplayedPage(triggerTransition = displayedApps.isEmpty(), categorySwitch = false)
    }

    fun ingestIcons(pngBatch: Map<String, ByteArray>) {
        if (destroyed) return
        val cornerByKey = catalog.associate { it.key to it.cornerPercent }
        for ((key, bytes) in pngBatch) {
            rawIconBytes[key] = bytes
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
            val corner = cornerByKey[key] ?: settings.iconRounding
            val masked = SpatialIconLighting.renderHomeIconBitmap(raw, cornerPercent = corner)
            raw.recycle()
            iconTextures.remove(key)?.destroy()
            val tex = SpatialIconLighting.createCrispTexture(masked)
            masked.recycle()
            iconTextures[key] = tex
            for (rig in activeTiles) {
                if (rig.boundEntry?.key == key) {
                    SpatialIconLighting.setMaterialTexture(rig.iconMaterial, tex)
                }
            }
            for (rig in exitingTiles) {
                if (rig.boundEntry?.key == key) {
                    SpatialIconLighting.setMaterialTexture(rig.iconMaterial, tex)
                }
            }
        }
    }

    fun selectTab(tab: SpatialHomeTab) {
        if (destroyed || tab == activeTab.value) return
        pageSlideActive = false
        dragActive = false
        dragPageOffset = 0f
        activeTab.value = tab
        currentPage.intValue = 0
        refreshDisplayedPage(triggerTransition = true, categorySwitch = true)
        Log.i(TAG, "3D Home switched tab -> ${tab.name} (apps=${displayedApps.size}, pages=${pageCount.intValue})")
    }

    fun selectPage(page: Int, initialOffset: Float? = null) {
        if (destroyed) return
        val pages = currentTabPages()
        val target = page.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        val prev = currentPage.intValue
        if (target == prev) return

        // Horizontal 2D-style page slide with 3D edge Z-retreat (NOT Tab fly-in!).
        transitionActive = false
        val dir = if (target > prev) 1 else -1
        pageSlideDirection = dir
        val outgoing = displayedApps
        currentPage.intValue = target
        displayedApps = pages.getOrNull(target).orEmpty()
        exitingApps = outgoing
        bindRigs(exitingTiles, exitingApps)
        bindRigs(activeTiles, displayedApps)
        activeTiles.forEach { it.enterSpring.reset(1f) }
        val startOffset = initialOffset ?: dir.toFloat()
        pageSlideSpring.reset(startOffset)
        pageSlideActive = true
        Log.i(TAG, "3D Home slid page $prev -> $target (dir=$dir)")
    }

    private fun currentTabPages(): List<List<SpatialCatalogEntry>> {
        val showSys = settings.showSystemApps
        val filtered = when (activeTab.value) {
            SpatialHomeTab.ALL -> catalog.filter { it.kind == Spatial.QUEST && (showSys || !it.isSystem) }
            SpatialHomeTab.VR -> catalog.filter { it.kind == Spatial.QUEST && (showSys || !it.isSystem) && it.immersive }
            SpatialHomeTab.ANDROID -> catalog.filter { it.kind == Spatial.QUEST && (showSys || !it.isSystem) && !it.immersive }
            SpatialHomeTab.QUEST -> catalog.filter { it.kind == Spatial.QUEST && it.isSystem }
            SpatialHomeTab.PHONE -> catalog.filter { it.kind == Spatial.MIRROR || it.kind == Spatial.PHONE }
            SpatialHomeTab.TOOLS -> catalog.filter { it.kind == Spatial.TOOL || it.kind == Spatial.EXTERNAL_TOOL }
        }
        return filtered.chunked(SpatialHomeAnimator.SLOTS_PER_PAGE)
    }

    private fun refreshDisplayedPage(triggerTransition: Boolean, categorySwitch: Boolean) {
        val pages = currentTabPages()
        pageCount.intValue = pages.size.coerceAtLeast(1)
        val clampedPage = currentPage.intValue.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        currentPage.intValue = clampedPage
        val nextApps = pages.getOrNull(clampedPage).orEmpty()

        if (triggerTransition && categorySwitch && displayedApps.isNotEmpty()) {
            exitingApps = displayedApps
            bindRigs(exitingTiles, exitingApps)
        } else {
            exitingApps = emptyList()
            bindRigs(exitingTiles, emptyList())
        }

        displayedApps = nextApps
        bindRigs(activeTiles, displayedApps)

        if (triggerTransition) {
            transitionElapsedMs = 0f
            isCategorySwitch = categorySwitch
            transitionActive = true
            activeTiles.forEach {
                it.enterSpring.reset(0f)
                it.hoveredBy.clear()
                it.invalidateDirtyCache()
            }
            exitingTiles.forEach { it.invalidateDirtyCache() }
        } else {
            transitionActive = false
            activeTiles.forEach {
                it.enterSpring.reset(1f)
                it.invalidateDirtyCache()
            }
        }
    }

    private fun bindRigs(rigs: List<TileRig>, apps: List<SpatialCatalogEntry>) {
        for (i in rigs.indices) {
            val rig = rigs[i]
            val entry = apps.getOrNull(i)
            rig.boundEntry = entry
            rig.invalidateDirtyCache()
            if (entry != null) {
                val iconTex = iconTextures.getOrPut(entry.key) {
                    val bmp = createInitialIconBitmap(entry.label, cornerPercent = entry.cornerPercent)
                    SpatialIconLighting.createCrispTexture(bmp).also { bmp.recycle() }
                }
                SpatialIconLighting.setMaterialTexture(rig.iconMaterial, iconTex)
                val labelTex = labelTextures.getOrPut(entry.label) {
                    val bmp = SpatialIconLighting.renderLabelBitmap(entry.label, labelSizeSp = settings.labelSizeSp)
                    SpatialIconLighting.createCrispTexture(bmp).also { bmp.recycle() }
                }
                SpatialIconLighting.setMaterialTexture(rig.labelMaterial, labelTex)
            }
        }
    }

    /** Advances true-3D Z-depth tab transitions, hover floats, and dirty-checked lighting every tick. */
    fun advance(dt: Float, masterAlpha: Float, visible: Boolean, light: AmbientLightState, lightChanged: Boolean) {
        if (destroyed) return
        if (!visible || masterAlpha <= 0.005f) {
            if (wasVisible) {
                wasVisible = false
                setAllVisible(false)
            }
            return
        }
        wasVisible = true

        // Horizontal Page Swipe / Slide mode (2D lateral swipe + true 3D left/right edge Z-retreat)
        if (dragActive || pageSlideActive) {
            val offset = if (dragActive) {
                dragPageOffset
            } else {
                val v = pageSlideSpring.advance(0f, dt)
                if (abs(v) < 0.003f) {
                    pageSlideActive = false
                    exitingApps = emptyList()
                    exitingTiles.forEach { it.setVisible(false) }
                    0f
                } else v
            }

            // Adjacent/exiting page slides horizontally with 3D edge disappearance
            if (exitingApps.isNotEmpty() && (dragActive || pageSlideActive)) {
                val neighborOffset = if (dragActive) {
                    if (dragPageOffset < 0f) offset + 1f else offset - 1f
                } else {
                    offset - pageSlideDirection.toFloat()
                }
                for (i in exitingTiles.indices) {
                    val rig = exitingTiles[i]
                    if (rig.boundEntry == null) {
                        rig.setVisible(false)
                        continue
                    }
                    val pose = SpatialHomeAnimator.computePageSlidePose(i, neighborOffset, hoverLift = 0f, config = config)
                    val finalAlpha = pose.alpha * masterAlpha
                    if (finalAlpha <= 0.01f) {
                        rig.setVisible(false)
                        continue
                    }
                    applyTilePose(rig, pose, hoverLift = 0f, alpha = finalAlpha, light = light, forceLight = lightChanged)
                }
            } else {
                exitingTiles.forEach { it.setVisible(false) }
            }

            for (i in activeTiles.indices) {
                val rig = activeTiles[i]
                if (rig.boundEntry == null) {
                    rig.setVisible(false)
                    continue
                }
                val hoverLift = rig.hoverSpring.advance(0f, dt)
                val pose = SpatialHomeAnimator.computePageSlidePose(i, offset, hoverLift = hoverLift, config = config)
                val finalAlpha = pose.alpha * masterAlpha
                if (finalAlpha <= 0.01f) {
                    rig.setVisible(false)
                    continue
                }
                applyTilePose(rig, pose, hoverLift = hoverLift, alpha = finalAlpha, light = light, forceLight = lightChanged)
            }
            return
        }

        if (transitionActive) {
            transitionElapsedMs += dt * 1000f
            val maxExit = SpatialHomeAnimator.totalExitDurationMs(config)
            if (exitingApps.isNotEmpty() && transitionElapsedMs > maxExit + 30f) {
                exitingApps = emptyList()
                exitingTiles.forEach { it.setVisible(false) }
            }
        }

        // 1. Outgoing Tab tiles retreating along +Z
        if (exitingApps.isNotEmpty()) {
            for (i in exitingTiles.indices) {
                val rig = exitingTiles[i]
                if (rig.boundEntry == null) {
                    rig.setVisible(false)
                    continue
                }
                val pose = SpatialHomeAnimator.computeExitPose(i, transitionElapsedMs, config)
                val finalAlpha = pose.alpha * masterAlpha
                if (finalAlpha <= 0.01f) {
                    rig.setVisible(false)
                    continue
                }
                applyTilePose(rig, pose, hoverLift = 0f, alpha = finalAlpha, light = light, forceLight = lightChanged)
            }
        } else {
            exitingTiles.forEach { it.setVisible(false) }
        }

        // 2. Active/incoming Tab tiles flying in from viewer's eyes (-Z) to Z=0 and responding to -Z hover float
        var allSettled = exitingApps.isEmpty()
        for (i in activeTiles.indices) {
            val rig = activeTiles[i]
            if (rig.boundEntry == null) {
                rig.setVisible(false)
                continue
            }
            val enterValue = if (transitionActive) {
                val delay = SpatialHomeAnimator.enterDelayMs(i, isCategorySwitch, config)
                if (transitionElapsedMs < delay) {
                    allSettled = false
                    0f
                } else {
                    val v = rig.enterSpring.advance(1f, dt)
                    if (abs(v - 1f) > 0.004f) allSettled = false
                    v
                }
            } else {
                1f
            }

            val hoverTarget = if (!transitionActive && (hoveredSlot == i || rig.hoveredBy.isNotEmpty())) 1f else 0f
            val hoverLift = rig.hoverSpring.advance(hoverTarget, dt)
            val pose = SpatialHomeAnimator.computeEnterPose(i, enterValue, hoverLift, config)
            val finalAlpha = pose.alpha * masterAlpha
            if (finalAlpha <= 0.01f) {
                rig.setVisible(false)
                continue
            }
            applyTilePose(rig, pose, hoverLift = hoverLift, alpha = finalAlpha, light = light, forceLight = lightChanged)
        }
        if (transitionActive && allSettled) {
            transitionActive = false
        }
    }

    private fun applyTilePose(
        rig: TileRig,
        pose: SpatialTilePose,
        hoverLift: Float,
        alpha: Float,
        light: AmbientLightState,
        forceLight: Boolean,
    ) {
        val becameVisible = rig.setVisible(true)
        val effectiveScale = pose.scale * iconScaleMultiplier()
        val poseChanged = becameVisible ||
            abs(pose.x - rig.lastX) > 0.0004f ||
            abs(pose.y - rig.lastY) > 0.0004f ||
            abs(pose.z - rig.lastZ) > 0.0004f ||
            abs(effectiveScale - rig.lastScale) > 0.001f ||
            abs(hoverLift - rig.lastHover) > 0.002f
        val alphaChanged = becameVisible || abs(alpha - rig.lastAlpha) > 0.004f
        val blurChanged = becameVisible || abs(pose.blur - rig.lastBlur) > 0.0004f

        if (poseChanged) {
            rig.lastX = pose.x
            rig.lastY = pose.y
            rig.lastZ = pose.z
            rig.lastScale = effectiveScale
            rig.lastHover = hoverLift
            rig.root.setComponents(
                Transform(
                    Pose(
                        Vector3(pose.x, pose.y, pose.z),
                        Quaternion.fromEuler(pose.pitchDegrees, pose.yawDegrees, 0f),
                    ),
                ),
                Scale(Vector3(effectiveScale)),
            )
            val halfIcon = BASE_ICON_SIZE / 2f
            rig.labelEntity.setComponent(
                Transform(Pose(Vector3(0f, -(halfIcon + 0.017f), LABEL_BASE_Z - 0.004f * hoverLift))),
            )
        }

        if (poseChanged || alphaChanged || blurChanged || forceLight) {
            rig.lastAlpha = alpha
            rig.lastBlur = pose.blur
            // Continuous stepless GLSL radial blur + smooth multiplicative alpha fade
            SpatialIconLighting.applyIconMaterialLighting(rig.iconMaterial, light, alpha, blurRadiusUv = pose.blur)
            SpatialIconLighting.setMaterialTintAlphaBlur(
                rig.labelMaterial,
                1f,
                1f,
                1f,
                alpha,
                blurRadiusUv = pose.blur * 0.45f,
            )

            val shadow = SpatialIconLighting.computeShadowVisual(light, hoverLift, alpha, baseDepthZ = SHADOW_BASE_Z)
            rig.shadowEntity.setComponents(
                Transform(Pose(Vector3(shadow.offsetX, shadow.offsetY, shadow.offsetZ))),
                Scale(Vector3(shadow.scale)),
            )
            SpatialIconLighting.setMaterialTintAlpha(rig.shadowMaterial, 1f, 1f, 1f, shadow.alpha)
        }
    }

    private fun setAllVisible(visible: Boolean) {
        activeTiles.forEach { it.setVisible(visible) }
        exitingTiles.forEach { it.setVisible(visible) }
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        (activeTiles + exitingTiles).forEach { rig ->
            rig.iconEntity.destroy()
            rig.shadowEntity.destroy()
            rig.labelEntity.destroy()
            rig.root.destroy()
            rig.iconMaterial.destroy()
            rig.shadowMaterial.destroy()
            rig.labelMaterial.destroy()
        }
        iconTextures.values.forEach { it.destroy() }
        iconTextures.clear()
        labelTextures.values.forEach { it.destroy() }
        labelTextures.clear()
        rawIconBytes.clear()
        fallbackTexture.destroy()
        shadowTexture.destroy()
    }

    private fun createInitialIconBitmap(label: String, cornerPercent: Int): Bitmap {
        val size = 128
        val raw = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(raw)
        val hue = (label.hashCode().toUInt() % 360u).toFloat()
        val top = Color.HSVToColor(floatArrayOf(hue, 0.46f, 0.62f))
        val bottom = Color.HSVToColor(floatArrayOf((hue + 18f) % 360f, 0.54f, 0.38f))
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 0f, size.toFloat(), top, bottom, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bg)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = size * 0.46f
            typeface = Typeface.DEFAULT_BOLD
        }
        val initial = label.trim().take(1).uppercase().ifEmpty { "•" }
        canvas.drawText(initial, size / 2f, size / 2f - (text.ascent() + text.descent()) / 2f, text)
        val masked = SpatialIconLighting.renderHomeIconBitmap(raw, cornerPercent = cornerPercent)
        raw.recycle()
        return masked
    }

    private class TileRig(
        val slot: Int,
        val root: Entity,
        val iconEntity: Entity,
        val shadowEntity: Entity,
        val labelEntity: Entity,
        val iconMaterial: SceneMaterial,
        val shadowMaterial: SceneMaterial,
        val labelMaterial: SceneMaterial,
        val enterSpring: SpatialSpring,
        val hoverSpring: SpatialSpring,
    ) {
        var boundEntry: SpatialCatalogEntry? = null
        val hoveredBy = mutableSetOf<Entity>()
        var lastX = Float.NaN
        var lastY = Float.NaN
        var lastZ = Float.NaN
        var lastScale = Float.NaN
        var lastHover = Float.NaN
        var lastAlpha = Float.NaN
        var lastBlur = Float.NaN
        private var visible = false

        fun invalidateDirtyCache() {
            lastX = Float.NaN
            lastAlpha = Float.NaN
            lastBlur = Float.NaN
        }

        fun setVisible(v: Boolean): Boolean {
            if (visible == v) return false
            visible = v
            root.setComponent(Visible(v))
            iconEntity.setComponent(Visible(v))
            shadowEntity.setComponent(Visible(v))
            labelEntity.setComponent(Visible(v))
            return true
        }
    }

    companion object {
        private const val TAG = "SpatialHome3D"
        private const val BASE_CELL_WIDTH = 0.098f
        private const val BASE_ROW_HEIGHT = 0.102f
        private const val BASE_ICON_SIZE = 0.062f
        private const val SHADOW_BASE_Z = 0.014f
        private const val LABEL_BASE_Z = -0.005f
    }
}

/**
 * Floating side Tab rail matching 2D HomeScreen.kt `AnimatedHomeRail` 100%:
 * uses `QuestTabBar` + `QuestSelectionItem`, `DefaultHomeTint` (#24201D) with synced opacity,
 * and exact 2D tab icons including Tools.
 */
@Composable
internal fun SpatialHomeTabRail(
    selectedTab: SpatialHomeTab,
    railOpacityPercent: Int,
    onSelect: (SpatialHomeTab) -> Unit,
) {
    val alpha = (railOpacityPercent.coerceIn(0, 100) / 100f)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        QuestTabBar(
            expanded = false,
            color = DefaultHomeTint.copy(alpha = alpha),
            width = 68.dp,
        ) {
            SpatialHomeTab.entries.forEach { tab ->
                val isSelected = tab == selectedTab
                QuestSelectionItem(
                    selected = isSelected,
                    label = tab.title,
                    onClick = { onSelect(tab) },
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                ) { active ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(44.dp).graphicsLayer {
                                this.alpha = if (isSelected || active) 0.96f else 0.62f
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (tab == SpatialHomeTab.TOOLS) {
                                Image(
                                    imageVector = Icons.Rounded.Build,
                                    contentDescription = tab.title,
                                    modifier = Modifier.size(24.dp),
                                    colorFilter = ColorFilter.tint(ComposeColor.White),
                                )
                            } else {
                                Image(
                                    painter = painterResource(tab.drawableRes),
                                    contentDescription = tab.title,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Minimalist dot page control matching 2D HomeScreen.kt `QuestPageControl` 100%. */
@Composable
internal fun SpatialHomePagerBar(
    currentPage: Int,
    pageCount: Int,
    onSelectPage: (Int) -> Unit,
) {
    if (pageCount <= 1) return
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        QuestPageControl(
            pageCount = pageCount,
            currentPage = currentPage,
            onPageSelect = onSelectPage,
        )
    }
}
