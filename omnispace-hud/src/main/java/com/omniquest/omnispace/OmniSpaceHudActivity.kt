package com.omniquest.omnispace

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color as AndroidColor
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.meta.spatial.compose.ComposeFeature
import com.meta.spatial.compose.ComposeViewPanelRegistration
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.SpatialFeature
import com.meta.spatial.core.Vector2
import com.meta.spatial.core.Vector3
import com.meta.spatial.core.Vector4
import com.meta.spatial.isdk.IsdkGrabState
import com.meta.spatial.isdk.IsdkGrabbable
import com.meta.spatial.isdk.IsdkPanelGrabHandle
import com.meta.spatial.runtime.AlphaMode
import com.meta.spatial.runtime.HitInfo
import com.meta.spatial.runtime.InputListener
import com.meta.spatial.runtime.PanelConfigOptions
import com.meta.spatial.runtime.PanelSceneObject
import com.meta.spatial.runtime.PanelShapeLayerBlendType
import com.meta.spatial.runtime.PointerEventType
import com.meta.spatial.runtime.ReferenceSpace
import com.meta.spatial.runtime.RenderConfiguration
import com.meta.spatial.runtime.SceneMaterial
import com.meta.spatial.runtime.SceneMesh
import com.meta.spatial.runtime.SceneObject
import com.meta.spatial.runtime.SceneTexture
import com.meta.spatial.runtime.SessionState
import com.meta.spatial.runtime.StereoMode
import com.meta.spatial.toolkit.AppSystemActivity
import com.meta.spatial.toolkit.Controller
import com.meta.spatial.toolkit.DpPerMeterDisplayOptions
import com.meta.spatial.toolkit.MediaPanelRenderOptions
import com.meta.spatial.toolkit.Hittable
import com.meta.spatial.toolkit.MediaPanelSettings
import com.meta.spatial.toolkit.Mesh
import com.meta.spatial.toolkit.MeshCollision
import com.meta.spatial.toolkit.MeshCreationSystem
import com.meta.spatial.toolkit.Panel
import com.meta.spatial.toolkit.PanelRegistration
import com.meta.spatial.toolkit.PanelRenderMode
import com.meta.spatial.toolkit.PanelStyleOptions
import com.meta.spatial.toolkit.PixelDisplayOptions
import com.meta.spatial.toolkit.QuadShapeOptions
import com.meta.spatial.toolkit.Scale
import com.meta.spatial.toolkit.SceneObjectSystem
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.TransformParent
import com.meta.spatial.toolkit.UIPanelRenderOptions
import com.meta.spatial.toolkit.UIPanelSettings
import com.meta.spatial.toolkit.VideoSurfacePanelRegistration
import com.meta.spatial.toolkit.Visible
import com.meta.spatial.vr.LocomotionSystem
import com.meta.spatial.vr.VRFeature
import com.omniquest.core.model.SpatialAppContract as Spatial
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sin

class OmniSpaceHudActivity : AppSystemActivity() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val appWindows = linkedMapOf<Int, AppWindow>()
    private val recentApps = arrayOfNulls<SpatialApp>(2)
    private val controls = List(2) { mutableStateOf("") }
    private val phoneStates = List(2) { mutableStateOf(PhoneHudState()) }
    private val moreOpen = List(2) { mutableStateOf(false) }
    private val windowRevision = List(2) { mutableStateOf(0) }

    // Reactive Dock UI states
    private val dockHomeActive = mutableStateOf(true)
    private val dockLeftActive = mutableStateOf(false)
    private val dockRightActive = mutableStateOf(false)
    private val dockLeftLabel = mutableStateOf(DockItem.APP_LEFT.defaultLabel)
    private val dockRightLabel = mutableStateOf(DockItem.APP_RIGHT.defaultLabel)
    private val dockTooltipLabel = mutableStateOf("")

    private val appBridge = SpatialAppBridge(
        this,
        onFailure = { token, error ->
            val entry = appWindows.entries.firstOrNull { it.value.binding.token == token }
            if (entry != null) controls[entry.key].value = error
            Log.w(TAG, error)
        },
        onState = { token, data ->
            val entry = appWindows.entries.firstOrNull { it.value.binding.token == token }
            if (entry != null) phoneStates[entry.key].value = PhoneHudState.from(data)
        },
        onCatalog = { entries, settings ->
            cachedCatalog = entries
            cachedHomeSettings = settings
            home3D?.updateCatalog(entries, settings)
            Log.i(TAG, "Received 3D home catalog: ${entries.size} entries (rounding=${settings.iconRounding}%, size=${settings.iconSizePercent}%)")
        },
        onCatalogIcons = { batch ->
            cachedIcons.putAll(batch)
            home3D?.ingestIcons(batch)
        },
    )

    private var cachedCatalog: List<SpatialCatalogEntry> = emptyList()
    private var cachedHomeSettings: SpatialHomeSettings = SpatialHomeSettings()
    private val cachedIcons = linkedMapOf<String, ByteArray>()

    private lateinit var ambientLight: AmbientLightEstimator
    private val lightingThrottle = SceneLightingThrottle()
    private var cameraPermissionRequested = false

    private var pickCallback: PendingIntent? = null
    private var homeMotion: SpatialWindowMotion? = null
    private var homePlace: Entity? = null
    private var homePivot: Entity? = null
    private var home3D: SpatialHome3DController? = null
    private var homeRailEntity: Entity? = null
    private var homeRailObject: PanelSceneObject? = null
    private var homePagerEntity: Entity? = null
    private var homePagerObject: PanelSceneObject? = null
    private var homeGestureEntity: Entity? = null
    private var homeAnimationTime = 0L

    private var dockAssembly: Pair<Entity, Entity>? = null
    private var dockTooltipEntity: Entity? = null
    private var dockTooltipObject: PanelSceneObject? = null
    private val dockTooltipSpring = SpatialSpring(22f)
    private var lastTooltipAlpha = -1f
    private var lastTooltipIdx = -1
    private val dockPointerUs = mutableMapOf<Entity, Float>()
    private val dockIcons = mutableListOf<SpatialDockIconRig>()
    private var dockShadowTexture: SceneTexture? = null
    private var dockHoverIndex = -1

    private val launchReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val kind = intent.getStringExtra(Spatial.KIND) ?: return
            if (kind !in listOf(Spatial.PHONE, Spatial.MIRROR, Spatial.QUEST, Spatial.QUEST_STEREO)) return
            openSpatialApp(
                SpatialApp(
                    kind,
                    intent.getStringExtra(Spatial.PACKAGE).orEmpty(),
                    intent.getStringExtra(Spatial.ACTIVITY).orEmpty(),
                    intent.getStringExtra(Spatial.LABEL).orEmpty(),
                ),
            )
        }
    }

    private var adapter: SpatialHudAdapter? = null
    private var hudAnchor: Entity? = null
    private var orb: Entity? = null
    private var homeOpen = true
    private var lastFrameMs = 0L
    private val windowPanels = mutableMapOf<Entity, Float>()
    private var orbActivatedAt = -1000L
    private var resumed = false
    private var headsetMounted: Boolean? = null
    private var sessionState = SessionState.UNKNOWN
    private var floorDepthScan: FloorDepthScanController? = null
    private val floorScanUiState = mutableStateOf(FloorScanUiState())

    private fun canTrackViewer(): Boolean =
        resumed && headsetMounted != false &&
            (sessionState == SessionState.VISIBLE || sessionState == SessionState.FOCUSED)

    override fun registerFeatures(): List<SpatialFeature> =
        listOf(VRFeature(this), ComposeFeature())

    override fun renderConfiguration(): RenderConfiguration =
        RenderConfiguration(suggestRenderSizeScale = 1.5f)

    override fun registerPanels(): List<PanelRegistration> = listOf(
        // Phone app default 4:3 (960x720 -> 0.48m x 0.36m) with rounded corners
        videoPanel(R.id.phone_panel, width = 960, height = 720, widthMeters = PHONE_WIDTH, heightMeters = PHONE_HEIGHT),
        // Quest app default 16:9 (1280x720 -> 0.64m x 0.36m) with rounded corners
        videoPanel(
            R.id.quest_panel,
            QuestAppPanelEntity.WIDTH,
            QuestAppPanelEntity.HEIGHT,
            widthMeters = QUEST_WIDTH,
            heightMeters = QUEST_HEIGHT,
        ),
        // True binocular stereoscopic Quest panel: hardware sends LEFT half ONLY to left eye
        // and RIGHT half ONLY to right eye (no double image on Quest 3!).
        videoPanel(
            R.id.stereo_quest_panel,
            QuestAppPanelEntity.WIDTH * 2,
            QuestAppPanelEntity.HEIGHT,
            widthMeters = QUEST_WIDTH,
            heightMeters = QUEST_HEIGHT,
            stereoMode = StereoMode.LeftRight,
        ),
        panel(R.id.left_controls, CONTROLS_WIDTH, 0.052f, 1200f, animatedLayer = true) { AppControls(0) },
        panel(R.id.right_controls, CONTROLS_WIDTH, 0.052f, 1200f, animatedLayer = true) { AppControls(1) },
        panel(R.id.left_more, MENU_WIDTH, MENU_HEIGHT, 1100f, animatedLayer = true) { MoreMenu(0) },
        panel(R.id.right_more, MENU_WIDTH, MENU_HEIGHT, 1100f, animatedLayer = true) { MoreMenu(1) },
        // Use Mesh render mode (animatedLayer = false) for Dock base & targets so they share the exact
        // same eye-buffer depth pass as the 3D Dock icons and shadows (zero compositor Z-fighting!).
        panel(R.id.dock_base, DOCK_WIDTH, DOCK_HEIGHT, DOCK_DP_PER_METER, animatedLayer = false) {
            HudDockBase(
                homeActive = dockHomeActive.value,
                leftAppActive = dockLeftActive.value,
                rightAppActive = dockRightActive.value,
            )
        },
        panel(R.id.dock_targets, DOCK_WIDTH, DOCK_HEIGHT, DOCK_DP_PER_METER, animatedLayer = false) {
            HudDockTargets(
                leftAppLabel = dockLeftLabel.value,
                rightAppLabel = dockRightLabel.value,
                onHome = { setHomeOpen(!homeOpen) },
                onLeftApp = { toggleDockAppSlot(0) },
                onRightApp = { toggleDockAppSlot(1) },
                onRecenter = ::recenterWorkspace,
                onExit = ::returnToOmniQuest,
            )
        },
        panel(R.id.dock_tooltip, TOOLTIP_WIDTH, TOOLTIP_HEIGHT, DOCK_DP_PER_METER, animatedLayer = true) {
            HudDockTooltip(label = dockTooltipLabel.value)
        },
        panel(R.id.floor_scan_badge, SCAN_BADGE_WIDTH, SCAN_BADGE_HEIGHT, DOCK_DP_PER_METER, animatedLayer = true) {
            FloorScanStatusPill(state = floorScanUiState.value, onClick = ::onFloorScanBadgeClicked)
        },
        panel(R.id.home_tab_rail, RAIL_WIDTH, RAIL_HEIGHT, 1500f, animatedLayer = true) {
            SpatialHomeTabRail(
                selectedTab = home3D?.activeTab?.value ?: SpatialHomeTab.ALL,
                railOpacityPercent = home3D?.railOpacityPercent?.intValue ?: cachedHomeSettings.railOpacityPercent,
                onSelect = { tab -> home3D?.selectTab(tab) },
            )
        },
        panel(R.id.home_pager_bar, PAGER_WIDTH, PAGER_HEIGHT, 1500f, animatedLayer = true) {
            SpatialHomePagerBar(
                currentPage = home3D?.currentPage?.intValue ?: 0,
                pageCount = home3D?.pageCount?.intValue ?: 1,
                onSelectPage = { page -> home3D?.selectPage(page) },
            )
        },
        panel(R.id.home_gesture_plane, HOME_GESTURE_WIDTH, HOME_GESTURE_HEIGHT, 400f, animatedLayer = false) {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize())
        },
    )

    private fun videoPanel(
        id: Int,
        width: Int,
        height: Int,
        widthMeters: Float,
        heightMeters: Float,
        stereoMode: StereoMode = StereoMode.None,
    ): PanelRegistration =
        VideoSurfacePanelRegistration(
            registrationId = id,
            surfaceConsumer = { entity, surface ->
                mainHandler.post {
                    val window = appWindows.values.firstOrNull { it.binding.entity == entity }
                    if (window != null) {
                        runCatching { window.binding.surfaceAvailable(surface) }.onFailure {
                            val index = appWindows.entries.firstOrNull { entry -> entry.value === window }?.key
                            if (index != null) controls[index].value = it.message ?: "空间面板无法连接"
                        }
                    }
                }
            },
            settingsCreator = {
                MediaPanelSettings(
                    shape = QuadShapeOptions(width = widthMeters, height = heightMeters),
                    display = PixelDisplayOptions(width = width, height = height),
                    rendering = MediaPanelRenderOptions(stereoMode = stereoMode),
                )
            },
            panelSetup = { sceneObject, entity ->
                mainHandler.post {
                    appWindows.values.firstOrNull { it.binding.entity == entity }?.binding?.setup(sceneObject)
                }
            },
        ).config {
            layoutWidthInPx = width
            layoutHeightInPx = height
            this.width = widthMeters
            this.height = heightMeters
            enableLayer = false
            enableTransparent = true
            unlit = true
            sceneMeshCreator = { tex: SceneTexture ->
                val mat = SceneMaterial(tex, AlphaMode.TRANSLUCENT, SceneMaterial.TEXTURED_UNLIT_SHADER).apply {
                    setUnlit(true)
                }
                val hw = widthMeters / 2f
                val hh = heightMeters / 2f
                val corner = minOf(hw, hh) * 0.085f
                SceneMesh.panel(
                    Vector3(-hw, -hh, 0f),
                    Vector3(hw, hh, 0f),
                    Vector3(corner, corner, 0f),
                    mat,
                    mat,
                )
            }
        }

    private val stereoEnabled = arrayOf(mutableStateOf(false), mutableStateOf(false))

    @Composable
    private fun AppControls(index: Int) {
        windowRevision[index].value
        val window = appWindows[index]
        if (window != null && window.app.kind != Spatial.QUEST && window.app.kind != Spatial.QUEST_STEREO && controls[index].value == window.title) {
            PhoneHudToolbar(
                state = phoneStates[index].value,
                moreExpanded = moreOpen[index].value,
                onCommand = { name ->
                    moreOpen[index].value = false
                    appBridge.command(window.binding.token, name)
                },
                onToggleMore = { moreOpen[index].value = !moreOpen[index].value },
            )
            return
        }
        val isStereoApp = window?.app?.kind == Spatial.QUEST_STEREO
        val stereoOn = stereoEnabled[index].value
        Row(
            Modifier.fillMaxSize().background(Color(0xEB222E3A), RoundedCornerShape(18.dp)).padding(start = 12.dp, end = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(controls[index].value, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (isStereoApp && window != null) {
                TextButton(
                    onClick = {
                        val next = !stereoOn
                        stereoEnabled[index].value = next
                        appBridge.command(window.binding.token, Spatial.CMD_STEREO, if (next) 1 else 0)
                    },
                    modifier = Modifier.background(
                        if (stereoOn) Color(0xFF0A84FF) else Color(0x33FFFFFF),
                        RoundedCornerShape(12.dp),
                    ),
                ) {
                    Text(
                        if (stereoOn) "3D 视差 开" else "3D 视差",
                        color = Color.White,
                    )
                }
            }
            TextButton(onClick = { appWindows[index]?.open = false }) { Text("关闭") }
        }
    }

    @Composable
    private fun MoreMenu(index: Int) {
        windowRevision[index].value
        val window = appWindows[index] ?: return
        PhoneHudMoreMenu(
            state = phoneStates[index].value,
            onCommand = { name, value -> appBridge.command(window.binding.token, name, value) },
            onClose = {
                moreOpen[index].value = false
                window.open = false
            },
            onDismiss = { moreOpen[index].value = false },
        )
    }

    private fun panel(
        id: Int,
        width: Float,
        height: Float,
        dpPerMeter: Float = 900f,
        animatedLayer: Boolean = false,
        content: @Composable () -> Unit,
    ): PanelRegistration =
        ComposeViewPanelRegistration(
            id,
            composeViewCreator = { _, context ->
                ComposeView(context).apply { setContent { HudTheme(content) } }
            },
            settingsCreator = {
                UIPanelSettings(
                    shape = QuadShapeOptions(width = width, height = height),
                    style = PanelStyleOptions(themeResourceId = R.style.HudPanelTheme),
                    display = DpPerMeterDisplayOptions(dpPerMeter = dpPerMeter),
                    rendering = if (animatedLayer) {
                        UIPanelRenderOptions(PanelRenderMode.Layer(layerBlendType = PanelShapeLayerBlendType.ALPHA_BLEND))
                    } else UIPanelRenderOptions(),
                )
            },
        )

    override fun onSceneReady() {
        super.onSceneReady()
        scene.setReferenceSpace(ReferenceSpace.LOCAL_FLOOR)
        scene.enablePassthrough(true)
        lightingThrottle.reset()
        val initLight = ambientLight.currentState
        if (lightingThrottle.shouldApply(initLight, SystemClock.uptimeMillis())) {
            SpatialIconLighting.applySceneLighting(scene, initLight)
        }
        systemManager.tryFindSystem<LocomotionSystem>()?.enableLocomotion(false)

        val hudAnchor = Entity.create(listOf(Transform()))
        this.hudAnchor = hudAnchor

        val orbEntity = createOrb(hudAnchor)
        orb = orbEntity

        // Near-field macOS floating glass Dock (z = 0.54 m, y = -0.270 m, tilted 19 deg upward).
        // Strict non-overlapping Z layers: base (0) < shadow (-8 mm) < icon (-16 mm) < targets (-34 mm).
        val dockPose = DOCK_NEUTRAL_POSE
        val dock = Entity.create(listOf(TransformParent(hudAnchor), Transform(dockPose)))
        val base = createPanel(dock, R.id.dock_base, Vector3(0f), MeshCollision.NoCollision)
        val targets = createPanel(dock, R.id.dock_targets, Vector3(0f, 0f, DOCK_HANDLE_Z), MeshCollision.LineTest)
        val tooltip = createPanel(dock, R.id.dock_tooltip, Vector3(0f, TOOLTIP_Y, TOOLTIP_Z), MeshCollision.NoCollision)
        dockTooltipEntity = tooltip
        val scanBadge = createPanel(dock, R.id.floor_scan_badge, Vector3(0f, SCAN_BADGE_Y, SCAN_BADGE_Z), MeshCollision.LineTest)
        systemManager.findSystem<SceneObjectSystem>().getSceneObject(tooltip)?.thenAccept { obj ->
            dockTooltipObject = obj as? PanelSceneObject
        }

        val meshSystem = systemManager.findSystem<MeshCreationSystem>()
        val shadowBmp = SpatialIconLighting.createSoftShadowBitmap(128)
        val shadowTex = SpatialIconLighting.createCrispTexture(shadowBmp)
        shadowBmp.recycle()
        dockShadowTexture = shadowTex

        DockItem.entries.forEachIndexed { index, item ->
            val baseX = DockMagnificationModel.slotX(index, DOCK_WIDTH)
            val iconBmp = DockIconRenderer.renderDockIcon(item, active = item == DockItem.HOME, sizePx = 384)
            val iconTex = SpatialIconLighting.createCrispTexture(iconBmp)
            iconBmp.recycle()

            val iconMat = SpatialIconLighting.createPbrIconMaterial(iconTex, renderOrder = 25)
            val halfIcon = DOCK_ICON_SIZE / 2f
            val iconUri = "mesh://omniquest/dock_icon_$index"
            meshSystem.meshManager.meshCreators[iconUri] = {
                SpatialIconLighting.createViewerFacingQuad(halfIcon, halfIcon, iconMat)
            }
            val iconEntity = Entity.create(
                listOf(
                    TransformParent(dock),
                    Transform(Pose(Vector3(baseX, DOCK_ICON_Y, DOCK_ICON_Z))),
                    Mesh(Uri.parse(iconUri), hittable = MeshCollision.NoCollision),
                    Visible(false),
                ),
            )

            val shadowMat = SpatialIconLighting.createShadowMaterial(shadowTex, renderOrder = 15)
            val shadowUri = "mesh://omniquest/dock_shadow_$index"
            meshSystem.meshManager.meshCreators[shadowUri] = {
                SpatialIconLighting.createViewerFacingQuad(halfIcon * 1.16f, halfIcon * 1.16f, shadowMat)
            }
            val shadowEntity = Entity.create(
                listOf(
                    TransformParent(dock),
                    Transform(Pose(Vector3(baseX, DOCK_ICON_Y - 0.003f, DOCK_SHADOW_Z))),
                    Mesh(Uri.parse(shadowUri), hittable = MeshCollision.NoCollision),
                    Visible(false),
                ),
            )

            dockIcons += SpatialDockIconRig(
                index = index,
                item = item,
                baseX = baseX,
                entity = iconEntity,
                shadowEntity = shadowEntity,
                material = iconMat,
                shadowMaterial = shadowMat,
                texture = iconTex,
                spring = SpatialSpring(24f),
            )
        }

        val dockEntities = listOf(base, targets, scanBadge) + dockIcons.flatMap { listOf(it.entity, it.shadowEntity) }
        floorDepthScan = FloorDepthScanController(this, scene, meshSystem, hudAnchor) {
            floorScanUiState.value = it
        }
        observeDockPointer(targets)
        targets.setComponents(IsdkGrabbable(responsiveness = GRAB_RESPONSIVENESS), IsdkPanelGrabHandle())
        dockAssembly = dock to targets
        // Keep near-field direct-touch Dock at constant 1.0 physical scale (do not shrink via windowPanels).

        adapter = SpatialHudAdapter(
            hudAnchor = hudAnchor,
            windowPanels = windowPanels,
            canTrackViewer = ::canTrackViewer,
            isDraggingAnyWindow = ::isAnyGrabActive,
            onPoseAvailable = { available ->
                dockEntities.forEach { it.setComponent(Visible(available)) }
                if (!available) tooltip.setComponent(Visible(false))
                orbEntity.setComponent(Visible(SHOW_AI_ORB && available))
                if (available && homeOpen) {
                    ensureHomeCreated()
                }
                if (!available) {
                    homeRailEntity?.setComponent(Visible(false))
                    homePagerEntity?.setComponent(Visible(false))
                    homeGestureEntity?.setComponent(Visible(false))
                    appWindows.values.forEach {
                        it.binding.entity.setComponent(Visible(false))
                        it.controls.setComponent(Visible(false))
                        it.menu?.setComponent(Visible(false))
                    }
                    dockPointerUs.clear()
                    dockHoverIndex = -1
                    dockTooltipLabel.value = ""
                }
                Log.i(TAG, "HUD tracking pose available: $available")
            },
        ).also(systemManager::registerEarlySystem)

        Log.i(
            TAG,
            "OmniSpace MR layout ready: dock=${DOCK_NEUTRAL_POSE.t} (w=$DOCK_WIDTH, h=$DOCK_HEIGHT, iconZ=$DOCK_ICON_Z, shadowZ=$DOCK_SHADOW_Z), " +
                "home=$HOME_POS, side=(±$SIDE_ARC_X, $SIDE_ARC_Z, yaw=±$SIDE_YAW_DEG)",
        )
    }

    private fun observeDockPointer(dockTargets: Entity) {
        systemManager.findSystem<SceneObjectSystem>().getSceneObject(dockTargets)?.thenAccept { sceneObject ->
            sceneObject.addInputListener(object : InputListener {
                override fun onPointerEvent(
                    receiver: SceneObject,
                    hitInfo: HitInfo,
                    type: Int,
                    sourceOfInput: Entity,
                    scrollInfo: Vector2,
                    semanticType: Int,
                ) {
                    when (type) {
                        PointerEventType.Unhover.id, PointerEventType.Cancel.id ->
                            dockPointerUs.remove(sourceOfInput)
                        PointerEventType.Hover.id, PointerEventType.Move.id -> {
                            val u = hitInfo.textureCoordinate.x
                            if (u in 0.03f..0.97f) {
                                dockPointerUs[sourceOfInput] = u
                            } else {
                                dockPointerUs.remove(sourceOfInput)
                            }
                        }
                        else -> return
                    }
                }
            })
        }
    }

    private fun worldPlacementInFrontOfViewer(point: Vector3): Pose {
        val eye = scene.getViewerPose()
        val forward = eye.q * Vector3(0f, 0f, 1f)
        val flatEye = Pose(
            eye.t,
            Quaternion.fromEuler(0f, Math.toDegrees(atan2(forward.x, forward.z).toDouble()).toFloat(), 0f),
        )
        return flatEye * Pose(point, Quaternion())
    }

    private fun ensureHomeCreated() {
        if (homePlace != null) return
        // World-locked root entity (NOT parented to hudAnchor) so Home stays fixed in the room
        // when the user turns their head or walks around.
        val place = Entity.create(listOf(Transform(worldPlacementInFrontOfViewer(HOME_POS))))
        val pivot = Entity.create(listOf(TransformParent(place), Transform()))
        homePlace = place
        homePivot = pivot
        homeMotion = SpatialWindowMotion(pivot)

        val meshSystem = systemManager.findSystem<MeshCreationSystem>()
        val sceneObjSystem = systemManager.findSystem<SceneObjectSystem>()
        val controller = SpatialHome3DController(
            homePivot = pivot,
            meshCreationSystem = meshSystem,
            sceneObjectSystem = sceneObjSystem,
            onAppSelected = ::onHomeAppSelected,
        )
        if (cachedCatalog.isNotEmpty()) controller.updateCatalog(cachedCatalog, cachedHomeSettings)
        if (cachedIcons.isNotEmpty()) controller.ingestIcons(cachedIcons)
        home3D = controller

        // Side Tab Rail ornament floats 18 mm in front of the 3D icon grid, matching 2D AnimatedHomeRail.
        val rail = createPanel(pivot, R.id.home_tab_rail, Vector3(RAIL_X, 0f, RAIL_Z), MeshCollision.LineTest)
        homeRailEntity = rail
        sceneObjSystem.getSceneObject(rail)?.thenAccept { obj ->
            homeRailObject = obj as? PanelSceneObject
        }

        val pager = createPanel(pivot, R.id.home_pager_bar, Vector3(0f, PAGER_Y, PAGER_Z), MeshCollision.LineTest)
        homePagerEntity = pager
        sceneObjSystem.getSceneObject(pager)?.thenAccept { obj ->
            homePagerObject = obj as? PanelSceneObject
        }

        // Gesture plane snapped tight to the icon front surface (z = -0.002 m) so raycast dots
        // land directly on the icons with zero mid-air gap.
        val gesture = createPanel(pivot, R.id.home_gesture_plane, Vector3(0f, 0f, HOME_GESTURE_Z), MeshCollision.LineTest)
        homeGestureEntity = gesture
        controller.attachGesturePlane(gesture, HOME_GESTURE_WIDTH, HOME_GESTURE_HEIGHT)
        Log.i(TAG, "World-locked 3D Home screen initialized at $HOME_POS")
    }

    private fun onHomeAppSelected(entry: SpatialCatalogEntry) {
        when {
            entry.packageName == hostPackage() && entry.activity == OMNIQUEST_MAIN_ACTIVITY -> {
                returnToOmniQuest()
            }
            entry.kind == Spatial.EXTERNAL_TOOL -> {
                appBridge.launchTool(entry.activity, entry.packageName)
            }
            entry.kind == Spatial.TOOL -> {
                Log.i(TAG, "Launching OmniQuest tool: ${entry.activity}")
                appBridge.launchTool(entry.activity)
            }
            entry.kind == Spatial.QUEST && entry.immersive -> {
                Log.i(TAG, "Launching immersive VR app ${entry.packageName}/${entry.activity}")
                appBridge.launchImmersive(entry.packageName, entry.activity, immersive = true)
            }
            else -> {
                openSpatialApp(SpatialApp(entry.kind, entry.packageName, entry.activity, entry.label))
            }
        }
    }

    private fun setHomeOpen(open: Boolean) {
        val wasOpen = homeOpen
        if (open) {
            ensureHomeCreated()
            // When reopening Home after closing it, re-anchor once in front of the user's current view.
            if (!wasOpen) {
                homePlace?.setComponent(Transform(worldPlacementInFrontOfViewer(HOME_POS)))
            }
        }
        homeOpen = open
        dockHomeActive.value = open
        Log.i(TAG, "In-MR 3D home open: $open (world-locked)")
    }

    private fun toggleDockAppSlot(slotIndex: Int) {
        val active = appWindows[slotIndex]
        if (active != null) {
            active.open = !active.open
            updateDockAppIndicators()
            return
        }
        val recent = recentApps[slotIndex]
        if (recent != null) {
            openSpatialApp(recent, preferredSlot = slotIndex)
            return
        }
        if (!homeOpen) setHomeOpen(true)
    }

    private fun recenterWorkspace() {
        dockAssembly?.let { (dock, handle) ->
            dock.setComponent(Transform(DOCK_NEUTRAL_POSE))
            handle.setComponent(Transform(Pose(Vector3(0f, 0f, DOCK_HANDLE_Z))))
        }
        homePlace?.setComponent(Transform(worldPlacementInFrontOfViewer(HOME_POS)))
        adapter?.onReferenceSpaceChanged()
        Log.i(TAG, "Workspace recentered: world-locked Home + following Dock/side windows")
    }

    private fun updateDockAppIndicators() {
        val left = appWindows[0]
        val right = appWindows[1]
        val leftOpen = left?.open == true
        val rightOpen = right?.open == true
        dockLeftActive.value = leftOpen
        dockRightActive.value = rightOpen
        dockLeftLabel.value = left?.title ?: recentApps[0]?.label ?: DockItem.APP_LEFT.defaultLabel
        dockRightLabel.value = right?.title ?: recentApps[1]?.label ?: DockItem.APP_RIGHT.defaultLabel
        refreshDockSlotTexture(1, leftOpen)
        refreshDockSlotTexture(2, rightOpen)
    }

    private fun refreshDockSlotTexture(dockIdx: Int, active: Boolean) {
        val rig = dockIcons.getOrNull(dockIdx) ?: return
        if (rig.lastActiveVisual == active) return
        rig.lastActiveVisual = active
        val bmp = DockIconRenderer.renderDockIcon(rig.item, active = active, sizePx = 384)
        val newTex = SpatialIconLighting.createCrispTexture(bmp)
        bmp.recycle()
        SpatialIconLighting.setMaterialTexture(rig.material, newTex)
        rig.texture.destroy()
        rig.texture = newTex
    }

    private fun anchoredPlacement(anchor: Entity, point: Vector3, yaw: Float): Entity {
        val eye = scene.getViewerPose()
        val forward = eye.q * Vector3(0f, 0f, 1f)
        val flatEye = Pose(eye.t, Quaternion.fromEuler(0f, Math.toDegrees(atan2(forward.x, forward.z).toDouble()).toFloat(), 0f))
        val desired = flatEye * Pose(point, Quaternion.fromEuler(0f, yaw, 0f))
        val anchorPose = anchor.getComponent<Transform>().transform
        return Entity.create(listOf(TransformParent(anchor), Transform(anchorPose.inverse() * desired)))
    }

    private fun openSpatialApp(app: SpatialApp, preferredSlot: Int? = null) {
        val anchor = hudAnchor ?: return
        if (adapter?.isPoseAvailable != true) return
        appWindows.values.firstOrNull { it.app == app }?.let {
            it.open = true
            updateDockAppIndicators()
            return
        }
        val index = preferredSlot?.takeIf { it in 0..1 }
            ?: (0..1).firstOrNull { it !in appWindows }
            ?: appWindows.keys.first()
        appWindows.remove(index)?.let(::destroyWindow)
        recentApps[index] = app

        // Only Dock-pinned left/right side apps follow head rotation (hudAnchor);
        // normally opened apps appear in the center at open time and stay world-locked.
        val isSideSlot = preferredSlot != null
        val place = if (isSideSlot) {
            val side = if (index == 0) -1f else 1f
            anchoredPlacement(anchor, Vector3(side * SIDE_ARC_X, HOME_POS.y, SIDE_ARC_Z), side * SIDE_YAW_DEG)
        } else {
            Entity.create(listOf(Transform(worldPlacementInFrontOfViewer(CENTER_APP_POS))))
        }
        val pivot = Entity.create(listOf(TransformParent(place), Transform()))
        val isQuest = app.kind == Spatial.QUEST
        val isQuestStereo = app.kind == Spatial.QUEST_STEREO
        val id = when {
            isQuestStereo -> R.id.stereo_quest_panel
            isQuest -> R.id.quest_panel
            else -> R.id.phone_panel
        }
        val entity = createPanel(pivot, id, Vector3(0f), MeshCollision.LineTest)
        entity.setComponents(IsdkGrabbable(responsiveness = GRAB_RESPONSIVENESS), IsdkPanelGrabHandle())
        val binding = if (isQuest) {
            QuestAppPanelEntity(entity, appBridge, app, getSystemService(DisplayManager::class.java))
        } else {
            OmniLinkPanelEntity(entity, appBridge, app)
        }
        stereoEnabled[index].value = false
        // Keep the bottom control bar co-planar (z = 0f) with the app window!
        val controlPosition = Vector3(0f, CONTROLS_Y, 0f)
        val control = createPanel(entity, if (index == 0) R.id.left_controls else R.id.right_controls, controlPosition, MeshCollision.LineTest)
        val title = app.label.ifBlank { app.packageName.ifBlank { "OmniLink" } }
        controls[index].value = title
        phoneStates[index].value = PhoneHudState(singleApp = app.kind == Spatial.PHONE)
        moreOpen[index].value = false
        val menu = if (isQuest || isQuestStereo) null else createPanel(
            entity,
            if (index == 0) R.id.left_more else R.id.right_more,
            Vector3(0f, MENU_Y, MENU_Z),
            MeshCollision.LineTest,
        )
        val window = AppWindow(app, title, binding, place, pivot, control, controlPosition, SpatialWindowMotion(pivot), menu)
        menu?.let { m ->
            systemManager.findSystem<SceneObjectSystem>().getSceneObject(m)?.thenAccept { object3d ->
                window.menuObject = object3d as? PanelSceneObject
            }
        }
        appWindows[index] = window
        windowRevision[index].value++
        updateDockAppIndicators()
        systemManager.findSystem<SceneObjectSystem>().getSceneObject(control)?.thenAccept { object3d ->
            window.controlsObject = object3d as? PanelSceneObject
            object3d.addInputListener(object : InputListener {
                override fun onHoverStart(receiver: SceneObject, sourceOfInput: Entity) { window.controlHovered = true }
                override fun onHoverStop(receiver: SceneObject, sourceOfInput: Entity) { window.controlHovered = false }
            })
        }
    }

    private fun destroyWindow(window: AppWindow) {
        window.binding.close()
        window.menu?.destroy()
        window.controls.destroy()
        window.binding.entity.destroy()
        window.pivot.destroy()
        window.place.destroy()
    }

    private fun advanceWindows(now: Long, light: AmbientLightState, lightChanged: Boolean) {
        val dt = (now - homeAnimationTime).coerceIn(0L, 50L) / 1000f
        homeAnimationTime = now
        val tracking = adapter?.isPoseAvailable == true

        homeMotion?.let { motion ->
            val alpha = motion.advance(homeOpen, dt, lift = 0f, proximity = 1f)
            val visible = tracking && alpha > 0.01f
            home3D?.advance(dt, alpha, visible, light, lightChanged)
            homeRailEntity?.setComponent(Visible(visible))
            homeRailObject?.layer?.setColorScaleBias(Vector4(alpha), Vector4(0f))
            homeGestureEntity?.setComponent(Visible(visible))
            val showPager = visible && (home3D?.pageCount?.intValue ?: 1) > 1
            homePagerEntity?.setComponent(Visible(showPager))
            homePagerObject?.layer?.setColorScaleBias(Vector4(alpha), Vector4(0f))
        }

        val windows = appWindows.iterator()
        var closedAny = false
        while (windows.hasNext()) {
            val (index, window) = windows.next()
            val holding = window.binding.entity.getComponent<IsdkGrabbable>().grabState == IsdkGrabState.Grabbed
            val elevation = if (holding) {
                window.panelSpring.advance(0f, dt)
                0f
            } else {
                window.panelSpring.advance(if (window.binding.isHovered) 1f else 0f, dt)
            }
            // Keep Scale at 1.0 (proximity = 1f) so 1:1 physical grab displacement is never distorted by parent scaling.
            val alpha = window.motion.advance(window.open, dt, elevation, proximity = 1f)
            if (!window.open && alpha == 0f) {
                windows.remove()
                moreOpen[index].value = false
                destroyWindow(window)
                closedAny = true
                continue
            }
            val visible = tracking && alpha > 0f
            window.binding.entity.setComponent(Visible(visible))
            window.controls.setComponent(Visible(visible))
            window.binding.alpha(alpha)
            window.controlsObject?.layer?.setColorScaleBias(Vector4(alpha), Vector4(0f))
            val lift = window.controlSpring.advance(if (window.controlHovered) 1f else 0f, dt)
            window.controls.setComponent(
                Transform(
                    Pose(
                        window.controlPosition,
                        Quaternion.fromEuler(1.5f * lift, 0f, 0f),
                    ),
                ),
            )
            window.menu?.let { menu ->
                val expand = window.menuSpring.advance(if (window.open && moreOpen[index].value) 1f else 0f, dt)
                menu.setComponent(Visible(visible && expand > 0.01f))
                menu.setComponent(
                    Transform(
                        Pose(
                            Vector3(0f, MENU_Y - 0.03f * (1f - expand), MENU_Z - MENU_LIFT * expand),
                        ),
                    ),
                )
                window.menuObject?.layer?.setColorScaleBias(Vector4(alpha * expand), Vector4(0f))
            }
        }
        if (closedAny) updateDockAppIndicators()
    }

    private fun advanceDock(dt: Float, light: AmbientLightState, lightChanged: Boolean) {
        val tracking = adapter?.isPoseAvailable == true
        val activePointerU = dockPointerUs.values.lastOrNull()
        val targetWeights = DockMagnificationModel.computeWeights(activePointerU)

        for (rig in dockIcons) {
            val weight = rig.spring.advance(targetWeights[rig.index], dt)
            val visual = DockMagnificationModel.computeVisualTarget(rig.index, weight, activePointerU)
            val poseChanged = !rig.initialized ||
                abs(weight - rig.lastWeight) > 0.002f ||
                abs(visual.offsetX - rig.lastOffsetX) > 0.0003f

            if (poseChanged) {
                rig.lastWeight = weight
                rig.lastOffsetX = visual.offsetX
                rig.entity.setComponents(
                    Transform(
                        Pose(
                            Vector3(
                                rig.baseX + visual.offsetX,
                                DOCK_ICON_Y + visual.offsetY,
                                DOCK_ICON_Z + visual.offsetZ,
                            ),
                            Quaternion.fromEuler(visual.pitchDegrees, 0f, 0f),
                        ),
                    ),
                    Scale(Vector3(visual.scale)),
                )
            }

            if (poseChanged || lightChanged || !rig.initialized) {
                rig.initialized = true
                SpatialIconLighting.applyIconMaterialLighting(rig.material, light, alpha = 1f)

                val shadow = SpatialIconLighting.computeShadowVisual(light, weight, iconAlpha = 1f, baseDepthZ = 0f)
                // Strictly clamp shadow Z <= DOCK_SHADOW_Z (-0.008 m) so it NEVER crosses behind dock_base (z = 0).
                val safeShadowZ = (DOCK_SHADOW_Z + visual.offsetZ * 0.35f).coerceAtMost(DOCK_SHADOW_Z)
                rig.shadowEntity.setComponents(
                    Transform(
                        Pose(
                            Vector3(
                                rig.baseX + visual.offsetX + shadow.offsetX * 0.5f,
                                DOCK_ICON_Y + visual.offsetY + shadow.offsetY * 0.5f,
                                safeShadowZ,
                            ),
                        ),
                    ),
                    Scale(Vector3(visual.scale * shadow.scale)),
                )
                SpatialIconLighting.setMaterialTintAlpha(rig.shadowMaterial, 1f, 1f, 1f, shadow.alpha)
            }
        }

        // Floating glass tooltip directly above hovered icon
        val hoveredIdx = if (tracking) DockMagnificationModel.hoveredIndexForU(activePointerU) else -1
        if (hoveredIdx != dockHoverIndex) {
            dockHoverIndex = hoveredIdx
            dockTooltipLabel.value = when (hoveredIdx) {
                0 -> DockItem.HOME.defaultLabel
                1 -> dockLeftLabel.value
                2 -> dockRightLabel.value
                3 -> DockItem.RECENTER.defaultLabel
                4 -> DockItem.EXIT.defaultLabel
                else -> ""
            }
        }
        val tipAlpha = dockTooltipSpring.advance(if (hoveredIdx >= 0) 1f else 0f, dt).coerceIn(0f, 1f)
        if (abs(tipAlpha - lastTooltipAlpha) > 0.005f || hoveredIdx != lastTooltipIdx) {
            lastTooltipAlpha = tipAlpha
            lastTooltipIdx = hoveredIdx
            dockTooltipEntity?.let { tip ->
                val showTip = tracking && tipAlpha > 0.02f && dockTooltipLabel.value.isNotBlank()
                tip.setComponent(Visible(showTip))
                if (showTip && hoveredIdx in dockIcons.indices) {
                    val targetX = dockIcons[hoveredIdx].baseX
                    tip.setComponent(
                        Transform(Pose(Vector3(targetX, TOOLTIP_Y + 0.006f * tipAlpha, TOOLTIP_Z))),
                    )
                }
                dockTooltipObject?.layer?.setColorScaleBias(Vector4(tipAlpha), Vector4(0f))
            }
        }
    }

    private fun createPanel(parent: Entity, id: Int, position: Vector3, hittable: MeshCollision): Entity =
        Entity.create(
            listOf(
                TransformParent(parent),
                Transform(Pose(position)),
                Panel(id, hittable = hittable),
                Visible(false),
            ),
        )

    private fun createOrb(parent: Entity): Entity {
        val entity = Entity.create(
            listOf(
                TransformParent(parent),
                Transform(Pose(ORB_POS)),
                Mesh(Uri.parse("apk:///ai-orb.glb"), hittable = MeshCollision.LineTest),
                Visible(false),
            ),
        )
        val sceneObjectFuture = checkNotNull(systemManager.findSystem<SceneObjectSystem>().getSceneObject(entity))
        sceneObjectFuture.thenAccept { sceneObject ->
            sceneObject.addInputListener(object : InputListener {
                override fun onClick(receiver: SceneObject, hitInfo: HitInfo, sourceOfInput: Entity) {
                    if (canTrackViewer() && sessionState == SessionState.FOCUSED &&
                        adapter?.isPoseAvailable == true
                    ) {
                        orbActivatedAt = SystemClock.uptimeMillis()
                        Log.i(TAG, "AI orb activated by ${sourceOfInput.tryGetComponent<Controller>()?.type}")
                    }
                }
            })
            Log.i(TAG, "AI orb input ready")
        }
        return entity
    }

    override fun onSceneTick() {
        super.onSceneTick()
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrameMs == 0L) 0.016f else ((now - lastFrameMs).coerceIn(1L, 50L) / 1000f)
        lastFrameMs = now

        val light = ambientLight.advance(now)
        // Only propagate throttled room-light changes to 3D icon albedo & shadows (never rebuild
        // AetherManager::setLightingEnvironment on ticks, which causes full-frame flicker).
        val lightChanged = lightingThrottle.shouldApply(light, now)

        advanceWindows(now, light, lightChanged)
        advanceDock(dt, light, lightChanged)
        val viewerPose = if (adapter?.isPoseAvailable == true) runCatching { scene.getViewerPose() }.getOrNull() else null
        floorDepthScan?.advance(dt, viewerPose, adapter?.isPoseAvailable == true)

        dockAssembly?.let { (dock, handle) ->
            val grip = handle.getComponent<IsdkGrabbable>()
            if (grip.grabState == IsdkGrabState.Grabbed) {
                val offset = handle.getComponent<Transform>().transform
                val root = dock.getComponent<Transform>().transform
                val neutral = Pose(Vector3(0f, 0f, DOCK_HANDLE_Z))
                dock.setComponent(Transform(root * offset * neutral.inverse()))
                handle.setComponent(Transform(neutral))
            }
        }
        val phase = (now % 2800L) / 2800.0 * 2 * PI
        val activation = 0.22 * (1.0 - (now - orbActivatedAt) / 300.0).coerceIn(0.0, 1.0)
        orb?.setComponent(Scale(Vector3((1.0 + 0.08 * sin(phase) + activation).toFloat())))
    }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        ambientLight = AmbientLightEstimator(this)
        registerReceiver(launchReceiver, IntentFilter(Spatial.PICK), RECEIVER_NOT_EXPORTED)
        pickCallback = PendingIntent.getBroadcast(
            this, 0, Intent(Spatial.PICK).setPackage(packageName),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
        )
        appBridge.connect(hostPackage())
        appBridge.requestCatalog()
        handleStereoLaunchIntent(intent)
        if (!ambientLight.hasCameraPermission() && !cameraPermissionRequested) {
            cameraPermissionRequested = true
            val perms = (ambientLight.requiredPermissions().toList() + FloorDepthCoverageModel.USE_SCENE_PERMISSION).distinct().toTypedArray()
            runCatching { requestPermissions(perms, REQ_AMBIENT_CAMERA) }
        } else if (checkSelfPermission(FloorDepthCoverageModel.USE_SCENE_PERMISSION) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            runCatching { requestPermissions(arrayOf(FloorDepthCoverageModel.USE_SCENE_PERMISSION), REQ_SCENE_DEPTH) }
        }
    }

    private fun onFloorScanBadgeClicked() {
        val scanner = floorDepthScan ?: return
        if (!scanner.hasScenePermission()) {
            runCatching { requestPermissions(arrayOf(FloorDepthCoverageModel.USE_SCENE_PERMISSION), REQ_SCENE_DEPTH) }
            return
        }
        scanner.toggle()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_AMBIENT_CAMERA && resumed) {
            ambientLight.stop()
            ambientLight.start()
        }
        if (requestCode == REQ_AMBIENT_CAMERA || requestCode == REQ_SCENE_DEPTH) {
            floorDepthScan?.onPermissionChanged()
        }
    }

    override fun onDestroy() {
        floorDepthScan?.destroy()
        floorDepthScan = null
        ambientLight.stop()
        pickCallback?.cancel()
        unregisterReceiver(launchReceiver)
        appBridge.disconnect()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        appBridge.requestCatalog()
        resumed = true
        ambientLight.start()
    }

    override fun onPause() {
        resumed = false
        ambientLight.stop()
        adapter?.onReferenceSpaceChanged()
        super.onPause()
    }

    override fun onSessionStateChanged(state: SessionState) {
        super.onSessionStateChanged(state)
        val wasTracking = canTrackViewer()
        sessionState = state
        if (wasTracking && !canTrackViewer()) adapter?.onReferenceSpaceChanged()
        Log.i(TAG, "XR session: $state")
    }

    override fun onHMDMounted() {
        super.onHMDMounted()
        headsetMounted = true
        Log.i(TAG, "Headset mounted")
    }

    override fun onHMDUnmounted() {
        super.onHMDUnmounted()
        headsetMounted = false
        adapter?.onReferenceSpaceChanged()
        Log.i(TAG, "Headset unmounted")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleStereoLaunchIntent(intent)
    }

    private fun handleStereoLaunchIntent(intent: Intent?) {
        val kind = intent?.getStringExtra(Spatial.KIND) ?: return
        if (kind != Spatial.QUEST_STEREO) return
        val app = SpatialApp(
            kind,
            intent.getStringExtra(Spatial.PACKAGE).orEmpty(),
            intent.getStringExtra(Spatial.ACTIVITY).orEmpty(),
            intent.getStringExtra(Spatial.LABEL).orEmpty(),
        )
        if (app.packageName.isBlank() || app.activity.isBlank()) return
        if (hudAnchor != null && adapter?.isPoseAvailable == true) {
            openSpatialApp(app)
        } else {
            mainHandler.postDelayed({
                if (hudAnchor != null) openSpatialApp(app)
            }, 900L)
        }
    }

    override fun onRecenter(isUserInitiated: Boolean) {
        super.onRecenter(isUserInitiated)
        adapter?.onReferenceSpaceChanged()
        Log.i(TAG, "HUD recentered (user=$isUserInitiated)")
    }

    override fun onSpatialShutdown() {
        home3D?.destroy()
        home3D = null
        homeRailEntity?.destroy()
        homeRailEntity = null
        homeRailObject = null
        homePagerEntity?.destroy()
        homePagerEntity = null
        homePagerObject = null
        homeGestureEntity?.destroy()
        homeGestureEntity = null
        homePivot?.destroy()
        homePivot = null
        homePlace?.destroy()
        homePlace = null
        homeMotion = null

        appWindows.values.toList().forEach(::destroyWindow)
        appWindows.clear()
        dockIcons.forEach {
            it.entity.destroy()
            it.shadowEntity.destroy()
            it.material.destroy()
            it.shadowMaterial.destroy()
            it.texture.destroy()
        }
        dockIcons.clear()
        dockShadowTexture?.destroy()
        dockShadowTexture = null
        dockTooltipEntity = null
        dockTooltipObject = null
        dockAssembly = null
        dockPointerUs.clear()
        orb = null
        hudAnchor = null
        windowPanels.clear()
        adapter = null
        super.onSpatialShutdown()
    }

    private fun hostPackage(): String {
        val caller = intent.getStringExtra("com.omniquest.omnispace.RETURN_PACKAGE")
        return if (caller == "com.mashiro.omniquest.debug") caller else "com.mashiro.omniquest"
    }

    private fun returnToOmniQuest() {
        val host = hostPackage()
        Log.i(TAG, "Exit MR to $host")
        val destination = Intent(Intent.ACTION_MAIN)
            .setClassName(host, OMNIQUEST_MAIN_ACTIVITY)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(destination)
        } catch (_: ActivityNotFoundException) {
            // When installed by itself, finish back to the previous shell surface.
        }
        finish()
    }

    private companion object {
        const val OMNIQUEST_MAIN_ACTIVITY = "com.omniquest.app.MainActivity"
        const val TAG = "OmniSpaceHud"
        const val REQ_AMBIENT_CAMERA = 4102
        const val REQ_SCENE_DEPTH = 4103

        // Hide AI orb by default until AI features are implemented.
        const val SHOW_AI_ORB = false

        // Home & default opened apps appear in the center at open time (world-locked);
        // only Dock & Left/Right side slots follow head rotation.
        val HOME_POS = Vector3(0f, -0.02f, 0.60f)
        val CENTER_APP_POS = Vector3(0f, -0.02f, 0.72f)
        val ORB_POS = Vector3(0f, 0.21f, 0.60f)
        // Very close direct-touch Dock (27 cm in front, y = -0.295 m, 34 deg upward tilt)
        val DOCK_NEUTRAL_POSE = Pose(Vector3(0f, -0.295f, 0.27f), Quaternion.fromEuler(34f, 0f, 0f))

        const val RAIL_WIDTH = 0.056f
        const val RAIL_HEIGHT = 0.272f
        const val RAIL_X = -0.308f
        const val RAIL_Z = -0.014f // 14 mm in front of 3D home grid

        const val HOME_GESTURE_WIDTH = 0.54f
        const val HOME_GESTURE_HEIGHT = 0.33f
        // Snapped tight to the icon front plane (2 mm) so raycast cursor lands directly on icons
        const val HOME_GESTURE_Z = -0.002f

        const val PAGER_WIDTH = 0.150f
        const val PAGER_HEIGHT = 0.026f
        const val PAGER_Y = -0.186f
        const val PAGER_Z = -0.010f

        // 16:9 Quest app (0.64m x 0.36m) & 4:3 Phone app (0.48m x 0.36m)
        const val QUEST_WIDTH = 0.64f
        const val QUEST_HEIGHT = 0.36f
        const val PHONE_WIDTH = 0.48f
        const val PHONE_HEIGHT = 0.36f
        const val CONTROLS_WIDTH = 0.42f
        const val CONTROLS_Y = -0.222f // Co-planar (z = 0f) directly below 0.36m window

        const val SIDE_ARC_X = 0.54f
        const val SIDE_ARC_Z = 0.84f
        const val SIDE_YAW_DEG = 22f

        const val DOCK_WIDTH = 0.175f
        const val DOCK_HEIGHT = 0.038f
        const val DOCK_DP_PER_METER = 2600f
        const val DOCK_ICON_SIZE = 0.025f
        const val DOCK_ICON_Y = 0.003f
        // Strict front-of-base Z ordering with target plane snapped 2 mm in front of Dock icons
        const val DOCK_SHADOW_Z = -0.005f
        const val DOCK_ICON_Z = -0.012f
        const val DOCK_HANDLE_Z = DOCK_ICON_Z - 0.002f

        const val TOOLTIP_WIDTH = 0.090f
        const val TOOLTIP_HEIGHT = 0.022f
        const val TOOLTIP_Y = 0.032f
        const val TOOLTIP_Z = -0.016f
        const val SCAN_BADGE_WIDTH = 0.145f
        const val SCAN_BADGE_HEIGHT = 0.022f
        const val SCAN_BADGE_Y = -0.032f
        const val SCAN_BADGE_Z = -0.006f

        const val MENU_WIDTH = 0.310f
        const val MENU_HEIGHT = 0.280f
        const val MENU_Y = -0.188f + MENU_HEIGHT / 2f
        const val MENU_Z = -0.006f
        const val MENU_LIFT = 0.014f
        const val GRAB_RESPONSIVENESS = 0.85f
    }

    private fun isAnyGrabActive(): Boolean {
        val dockGrabbed = dockAssembly?.second?.getComponent<IsdkGrabbable>()?.grabState == IsdkGrabState.Grabbed
        if (dockGrabbed) return true
        return appWindows.values.any {
            it.binding.entity.getComponent<IsdkGrabbable>().grabState == IsdkGrabState.Grabbed
        }
    }

    private class AppWindow(
        val app: SpatialApp,
        val title: String,
        val binding: SpatialAppPanelEntity,
        val place: Entity,
        val pivot: Entity,
        val controls: Entity,
        val controlPosition: Vector3,
        val motion: SpatialWindowMotion,
        val menu: Entity?,
    ) {
        var open = true
        var controlHovered = false
        var controlsObject: PanelSceneObject? = null
        var menuObject: PanelSceneObject? = null
        val menuSpring = SpatialSpring(20f)
        val controlSpring = SpatialSpring(22f)
        val panelSpring = SpatialSpring(20f)
    }

    private class SpatialDockIconRig(
        val index: Int,
        val item: DockItem,
        val baseX: Float,
        val entity: Entity,
        val shadowEntity: Entity,
        val material: SceneMaterial,
        val shadowMaterial: SceneMaterial,
        var texture: SceneTexture,
        val spring: SpatialSpring,
        var lastActiveVisual: Boolean = item == DockItem.HOME,
        var initialized: Boolean = false,
        var lastWeight: Float = Float.NaN,
        var lastOffsetX: Float = Float.NaN,
    )
}
