package com.omniquest.omnispace

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.view.MotionEvent
import android.view.Surface
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Vector2
import com.meta.spatial.core.Vector4
import com.meta.spatial.runtime.BlendFactor
import com.meta.spatial.runtime.HitInfo
import com.meta.spatial.runtime.InputListener
import com.meta.spatial.runtime.LayerAlphaBlend
import com.meta.spatial.runtime.PanelSceneObject
import com.meta.spatial.runtime.PointerEventType
import com.meta.spatial.runtime.SceneObject
import com.meta.spatial.runtime.SemanticType
import com.omniquest.core.model.SpatialAppContract as Spatial
import java.util.UUID

internal data class SpatialApp(val kind: String, val packageName: String, val activity: String, val label: String)

internal data class SpatialHomeSettings(
    val iconRounding: Int = 50,
    val iconSizePercent: Int = 87,
    val labelSizeSp: Int = 14,
    val showSystemApps: Boolean = false,
    val railOpacityPercent: Int = 100,
    val columnSpacingPercent: Int = 100,
    val rowSpacingPercent: Int = 100,
    val ringStaggerMs: Int = 75,
    val switchOverlapMs: Int = 90,
)

internal data class SpatialCatalogEntry(
    val packageName: String,
    val activity: String,
    val label: String,
    val kind: String,
    val immersive: Boolean,
    val isSystem: Boolean,
    val cornerPercent: Int = 50,
) {
    val key: String get() = "$packageName/$activity"
}

internal class SpatialAppBridge(
    private val context: Context,
    private val onFailure: (String, String) -> Unit,
    private val onState: (String, Bundle) -> Unit = { _, _ -> },
    private val onCatalog: (List<SpatialCatalogEntry>, SpatialHomeSettings) -> Unit = { _, _ -> },
    private val onCatalogIcons: (Map<String, ByteArray>) -> Unit = {},
) : ServiceConnection {
    private var bound = false
    private var remote: Messenger? = null
    private var catalogRequested = false
    private val pending = linkedMapOf<String, Bundle>()
    private val active = mutableSetOf<String>()
    private val reply = Messenger(Handler(Looper.getMainLooper()) { message ->
        when (message.what) {
            Spatial.FAILED -> {
                onFailure(message.data.getString(Spatial.SLOT).orEmpty(), message.data.getString(Spatial.ERROR).orEmpty())
            }
            Spatial.STATE -> {
                val token = message.data.getString(Spatial.SLOT).orEmpty()
                if (token in active) onState(token, message.data)
            }
            Spatial.CATALOG_RESPONSE -> {
                val d = message.data
                val pkgs = d.getStringArrayList(Spatial.APPS_PACKAGE).orEmpty()
                val acts = d.getStringArrayList(Spatial.APPS_ACTIVITY).orEmpty()
                val labels = d.getStringArrayList(Spatial.APPS_LABEL).orEmpty()
                val kinds = d.getStringArrayList(Spatial.APPS_KIND).orEmpty()
                val imm = d.getBooleanArray(Spatial.APPS_IMMERSIVE) ?: BooleanArray(0)
                val sys = d.getBooleanArray(Spatial.APPS_SYSTEM) ?: BooleanArray(0)
                val corners = d.getIntArray(Spatial.APPS_CORNER_PERCENT) ?: IntArray(0)
                val settings = SpatialHomeSettings(
                    iconRounding = d.getInt(Spatial.SETTING_ICON_ROUNDING, 50).coerceIn(12, 50),
                    iconSizePercent = d.getInt(Spatial.SETTING_ICON_SIZE, 87).coerceIn(50, 100),
                    labelSizeSp = d.getInt(Spatial.SETTING_LABEL_SIZE, 14).coerceIn(10, 18),
                    showSystemApps = d.getBoolean(Spatial.SETTING_SYSTEM_APPS, false),
                    railOpacityPercent = d.getInt(Spatial.SETTING_RAIL_OPACITY, 100).coerceIn(0, 100),
                    columnSpacingPercent = d.getInt(Spatial.SETTING_COLUMN_SPACING, 100).coerceIn(65, 115),
                    rowSpacingPercent = d.getInt(Spatial.SETTING_ROW_SPACING, 100).coerceIn(75, 110),
                    ringStaggerMs = d.getInt(Spatial.SETTING_RING_STAGGER_MS, 75).coerceIn(0, 150),
                    switchOverlapMs = d.getInt(Spatial.SETTING_SWITCH_OVERLAP_MS, 90).coerceIn(0, 300),
                )
                val count = minOf(pkgs.size, acts.size, labels.size, kinds.size)
                val list = ArrayList<SpatialCatalogEntry>(count)
                for (i in 0 until count) {
                    list += SpatialCatalogEntry(
                        packageName = pkgs[i],
                        activity = acts[i],
                        label = labels[i],
                        kind = kinds[i],
                        immersive = imm.getOrElse(i) { false },
                        isSystem = sys.getOrElse(i) { false },
                        cornerPercent = corners.getOrElse(i) { settings.iconRounding },
                    )
                }
                onCatalog(list, settings)
            }
            Spatial.CATALOG_ICONS -> {
                val d = message.data
                val keys = d.getStringArrayList(Spatial.ICON_KEYS).orEmpty()
                val map = LinkedHashMap<String, ByteArray>(keys.size)
                for (key in keys) {
                    d.getByteArray(key)?.let { map[key] = it }
                }
                if (map.isNotEmpty()) onCatalogIcons(map)
            }
        }
        true
    })

    fun requestCatalog() {
        catalogRequested = true
        if (remote != null) {
            send(Spatial.CATALOG_REQUEST, Bundle())
        }
    }

    fun launchImmersive(packageName: String, activity: String, immersive: Boolean = true) {
        send(Spatial.LAUNCH_IMMERSIVE, Bundle().apply {
            putString(Spatial.PACKAGE, packageName)
            putString(Spatial.ACTIVITY, activity)
            putBoolean(Spatial.APPS_IMMERSIVE, immersive)
        })
    }

    fun launchTool(toolId: String, packageName: String? = null) {
        send(Spatial.LAUNCH_TOOL, Bundle().apply {
            putString(Spatial.ACTIVITY, toolId)
            if (packageName != null) putString(Spatial.PACKAGE, packageName)
        })
    }

    fun connect(host: String) {
        if (bound) return
        val service = Intent().setClassName(host, "com.omniquest.app.homescreen.SpatialAppBridgeService")
        bound = runCatching { context.bindService(service, this, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
    }

    fun open(data: Bundle) {
        val token = checkNotNull(data.getString(Spatial.SLOT))
        if (!bound) {
            onFailure(token, "OmniQuest 空间连接服务不可用")
        } else if (remote == null) {
            pending[token] = data
        } else if (send(Spatial.OPEN, data)) {
            active.add(token)
        } else {
            onFailure(token, "OmniQuest 空间连接已断开")
        }
    }

    fun touch(data: Bundle) {
        send(Spatial.TOUCH, data)
    }

    fun command(token: String, name: String, value: Int = 0) {
        if (token !in active) return
        send(Spatial.COMMAND, Bundle().apply {
            putString(Spatial.SLOT, token)
            putString(Spatial.COMMAND_NAME, name)
            putInt(Spatial.VALUE, value)
        })
    }

    fun close(token: String) {
        pending.remove(token)
        active.remove(token)
        send(Spatial.CLOSE, Bundle().apply { putString(Spatial.SLOT, token) })
    }

    fun disconnect() {
        pending.clear()
        active.clear()
        remote = null
        if (bound) context.unbindService(this)
        bound = false
    }

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        remote = Messenger(service)
        if (catalogRequested) {
            send(Spatial.CATALOG_REQUEST, Bundle())
        }
        val opens = pending.values.toList()
        pending.clear()
        opens.forEach(::open)
    }

    override fun onServiceDisconnected(name: ComponentName) {
        remote = null
        val tokens = pending.keys.toSet() + active
        pending.clear()
        active.clear()
        tokens.forEach { onFailure(it, "OmniQuest 空间连接已断开") }
    }

    private fun send(type: Int, data: Bundle): Boolean {
        val receiver = remote ?: return false
        return runCatching {
            receiver.send(Message.obtain(null, type).apply {
                this.data = data
                replyTo = reply
            })
        }.isSuccess
    }
}

/** Owns one native Spatial SDK video panel and the input sequence going back to its producer. */
internal abstract class SpatialAppPanelEntity(
    val entity: Entity,
    private val bridge: SpatialAppBridge,
    private val app: SpatialApp,
) {
    val token: String = UUID.randomUUID().toString()
    private val activePointers = mutableMapOf<Entity, Vector2>()
    private var boundSurface: Surface? = null
    private var nextPointer = 1L
    private val pointerIds = mutableMapOf<Entity, Long>()
    private var panelObject: PanelSceneObject? = null
    private var closed = false
    private val hovering = mutableSetOf<Entity>()
    val isHovered: Boolean get() = hovering.isNotEmpty()

    fun setup(panel: PanelSceneObject) {
        panelObject = panel
        panel.layer?.setAlphaBlend(
            LayerAlphaBlend(BlendFactor.SOURCE_ALPHA, BlendFactor.ONE_MINUS_SOURCE_ALPHA,
                BlendFactor.ONE, BlendFactor.ONE_MINUS_SOURCE_ALPHA),
        )
        panel.addInputListener(object : InputListener {
            override fun onHoverStart(receiver: SceneObject, sourceOfInput: Entity) { hovering.add(sourceOfInput) }
            override fun onHoverStop(receiver: SceneObject, sourceOfInput: Entity) { hovering.remove(sourceOfInput) }

            override fun onPointerEvent(
                receiver: SceneObject, hitInfo: HitInfo, type: Int, sourceOfInput: Entity,
                scrollInfo: Vector2, semanticType: Int,
            ) {
                if (semanticType == SemanticType.Grab.id) return
                val point = hitInfo.textureCoordinate
                val valid = point.x in 0f..1f && point.y in 0f..1f
                val wasDown = activePointers[sourceOfInput]
                when (type) {
                    PointerEventType.Select.id -> if (valid && wasDown == null && !closed && acceptsPointer()) {
                        pointerIds[sourceOfInput] = nextPointer++
                        update(sourceOfInput, MotionEvent.ACTION_DOWN, point)
                    }
                    PointerEventType.Move.id, PointerEventType.Hover.id -> if (wasDown != null && valid) {
                        update(sourceOfInput, MotionEvent.ACTION_MOVE, point)
                    }
                    PointerEventType.Unselect.id -> if (wasDown != null) {
                        update(sourceOfInput, MotionEvent.ACTION_UP, if (valid) point else wasDown)
                    }
                    PointerEventType.Cancel.id, PointerEventType.Unhover.id -> if (wasDown != null) {
                        update(sourceOfInput, MotionEvent.ACTION_CANCEL, wasDown)
                    }
                }
            }
        })
    }

    protected val hasPointer: Boolean get() = activePointers.isNotEmpty()

    protected open fun acceptsPointer(): Boolean = true

    private fun update(source: Entity, action: Int, point: Vector2) {
        val id = pointerIds[source] ?: return
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            activePointers.remove(source)
            pointerIds.remove(source)
        } else {
            activePointers[source] = point
        }
        bridge.touch(Bundle().apply {
            putString(Spatial.SLOT, token)
            putInt(Spatial.ACTION, action)
            putLong(Spatial.POINTER, id)
            putFloat(Spatial.X, point.x)
            putFloat(Spatial.Y, point.y)
        })
    }

    fun surfaceAvailable(surface: Surface) {
        if (closed || boundSurface === surface) return
        if (boundSurface != null) {
            bridge.close(token)
            releaseProducer()
        }
        boundSurface = surface
        val request = Bundle().apply {
            putString(Spatial.SLOT, token)
            putString(Spatial.KIND, app.kind)
            putString(Spatial.PACKAGE, app.packageName)
            putString(Spatial.ACTIVITY, app.activity)
        }
        attachProducer(surface, request)
        bridge.open(request)
    }

    fun alpha(value: Float) {
        val layer = panelObject?.layer
        if (layer != null) {
            layer.setColorScaleBias(Vector4(1f, 1f, 1f, value), Vector4(0f))
        } else {
            panelObject?.mesh?.materials?.forEach {
                it.setAttribute("albedoFactor", Vector4(value, value, value, value))
            }
        }
    }

    fun close() {
        closed = true
        activePointers.toMap().forEach { (source, point) -> update(source, MotionEvent.ACTION_CANCEL, point) }
        bridge.close(token)
        releaseProducer()
        boundSurface = null
        panelObject = null
    }

    protected abstract fun attachProducer(surface: Surface, data: Bundle)
    protected open fun releaseProducer() = Unit
}

internal class OmniLinkPanelEntity(entity: Entity, bridge: SpatialAppBridge, app: SpatialApp) :
    SpatialAppPanelEntity(entity, bridge, app) {
    override fun attachProducer(surface: Surface, data: Bundle) {
        data.putParcelable(Spatial.SURFACE, surface)
    }
}

internal class QuestAppPanelEntity(
    entity: Entity, bridge: SpatialAppBridge, app: SpatialApp, private val displays: DisplayManager,
) : SpatialAppPanelEntity(entity, bridge, app) {
    private var display: VirtualDisplay? = null
    override fun acceptsPointer(): Boolean = !hasPointer

    override fun attachProducer(surface: Surface, data: Bundle) {
        val virtual = checkNotNull(
            displays.createVirtualDisplay(
                "OmniSpace app $token", WIDTH, HEIGHT, 180, surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DESTROY_CONTENT_ON_REMOVAL,
            ),
        ) { "不能创建 Quest 应用虚拟显示器" }
        display = virtual
        data.putInt(Spatial.DISPLAY, virtual.display.displayId)
        data.putInt(Spatial.WIDTH, WIDTH)
        data.putInt(Spatial.HEIGHT, HEIGHT)
    }

    override fun releaseProducer() {
        display?.release()
        display = null
    }

    companion object {
        const val WIDTH = 1280
        const val HEIGHT = 720
        // Public displays otherwise migrate tasks back to the main display when removed.
        private const val DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
    }
}
