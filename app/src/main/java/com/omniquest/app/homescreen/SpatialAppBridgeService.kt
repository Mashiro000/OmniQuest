package com.omniquest.app.homescreen

import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.SystemClock
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import android.view.Surface
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.graphics.asAndroidBitmap
import java.io.ByteArrayOutputStream
import com.omniquest.app.OmniContainer
import com.omniquest.app.phonecast.PhoneSessionMode
import com.omniquest.app.phonecast.ScrcpySession
import com.omniquest.core.model.SpatialAppContract as Spatial
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.ShizukuBinderWrapper

/** Same-signature bridge. Display, component and input are validated before shell use. */
class SpatialAppBridgeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val slots = mutableMapOf<String, Slot>()
    private val container by lazy { OmniContainer.get(this) }
    private val displayManager by lazy { getSystemService(DisplayManager::class.java) }
    private val messenger = Messenger(Handler(Looper.getMainLooper(), ::receive))

    override fun onBind(intent: Intent): IBinder = messenger.binder

    override fun onUnbind(intent: Intent): Boolean {
        slots.keys.toList().forEach(::close)
        return false
    }

    override fun onDestroy() {
        slots.keys.toList().forEach(::close)
        scope.cancel()
        super.onDestroy()
    }

    private fun receive(message: Message): Boolean {
        if ("com.mashiro.omniquest.omnispace" !in packageManager.getPackagesForUid(message.sendingUid).orEmpty()) {
            return true
        }
        val data = message.data
        when (message.what) {
            Spatial.CATALOG_REQUEST -> {
                sendCatalog(message.replyTo)
                return true
            }
            Spatial.LAUNCH_IMMERSIVE -> {
                launchImmersiveApp(data)
                return true
            }
            Spatial.LAUNCH_TOOL -> {
                val activity = data.getString(Spatial.ACTIVITY).orEmpty()
                val targetPackage = data.getString(Spatial.PACKAGE)
                if (targetPackage == null) {
                    launchTool(activity)
                } else {
                    val tool = HomeAppCatalog.apps.value.orEmpty().firstOrNull {
                        it.isExternalTool && it.component.packageName == targetPackage &&
                            it.component.className == activity
                    }
                    runCatching { tool?.launch(this) }
                        .onFailure { android.util.Log.w(TAG, "Failed to launch external tool $targetPackage", it) }
                }
                return true
            }
        }
        val token = data.getString(Spatial.SLOT)?.takeIf { it.length in 1..64 } ?: return true
        when (message.what) {
            Spatial.OPEN -> open(token, data, message.replyTo)
            Spatial.CLOSE -> close(token)
            Spatial.TOUCH -> slots[token]?.let { touch(it, data) }
            Spatial.COMMAND -> slots[token]?.let { command(it, data) }
        }
        return true
    }

    private fun launchImmersiveApp(data: Bundle) {
        val pkg = data.getString(Spatial.PACKAGE).orEmpty()
        val act = data.getString(Spatial.ACTIVITY).orEmpty()
        if (pkg.isBlank() || act.isBlank()) return
        val immersive = data.getBoolean(Spatial.APPS_IMMERSIVE, true)
        val category = if (immersive) "com.oculus.intent.category.VR" else Intent.CATEGORY_LAUNCHER
        runCatching {
            startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(category)
                    .setComponent(ComponentName(pkg, act))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
            )
        }.onFailure { android.util.Log.w(TAG, "Failed to launch immersive app $pkg/$act", it) }
    }

    private fun launchTool(toolId: String) {
        if (toolId.isBlank()) return
        val standalone = setOf("shizuku", "installerx", "appops", "qgo", "phonecast", "keymapper", "appvolume")
        runCatching {
            if (toolId in standalone) {
                com.omniquest.app.ui.openToolWindow(this, toolId)
            } else {
                com.omniquest.app.nav.QuestNavState.navigate(com.omniquest.app.nav.TopLevelCategory.Tools, toolId)
                startActivity(
                    Intent(this, com.omniquest.app.MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                )
            }
        }.onFailure { android.util.Log.w(TAG, "Failed to launch tool $toolId", it) }
    }

    private fun sendCatalog(reply: Messenger?) {
        if (reply == null) return
        HomeAppCatalog.start(applicationContext)
        scope.launch {
            val apps = HomeAppCatalog.apps.first { it != null }.orEmpty()
            val phoneRuntime = container.phoneCast.runtime.value
            val prefs = applicationContext.getSharedPreferences("home_screen", MODE_PRIVATE)
            val iconRounding = HomeMenuOption.ICON_ROUNDING.read(prefs)
            val iconSize = HomeMenuOption.ICON_SIZE.read(prefs)
            val labelSize = HomeMenuOption.LABEL_SIZE.read(prefs)
            val showSystemApps = HomeMenuOption.SYSTEM_APPS.read(prefs) != 0
            val railOpacity = HomeMenuOption.RAIL_OPACITY.read(prefs)
            val columnSpacing = HomeMenuOption.COLUMN_SPACING.read(prefs)
            val rowSpacing = HomeMenuOption.ROW_SPACING.read(prefs)
            val ringStaggerMs = HomeMenuOption.RING_STAGGER_MS.read(prefs)
            val switchOverlapMs = HomeMenuOption.SWITCH_OVERLAP_MS.read(prefs)

            val packages = ArrayList<String>()
            val activities = ArrayList<String>()
            val labels = ArrayList<String>()
            val kinds = ArrayList<String>()
            val immersiveFlags = mutableListOf<Boolean>()
            val systemFlags = mutableListOf<Boolean>()
            val cornerPercents = mutableListOf<Int>()
            val iconPairs = mutableListOf<Pair<String, Bitmap>>()

            // Installed Quest / Android apps
            for (app in apps) {
                val pkg = app.component.packageName
                val act = app.component.className
                packages.add(pkg)
                activities.add(act)
                labels.add(app.label)
                kinds.add(if (app.isExternalTool) Spatial.EXTERNAL_TOOL else Spatial.QUEST)
                immersiveFlags.add(app.immersive)
                systemFlags.add(app.isSystem)
                cornerPercents.add(app.iconCornerPercent ?: iconRounding)
                iconPairs.add("$pkg/$act" to app.icon.asAndroidBitmap())
            }

            // Phone mirror shortcut
            val mirrorPkg = packageName
            val mirrorAct = "OMNILINK_PHONE_MIRROR"
            packages.add(mirrorPkg)
            activities.add(mirrorAct)
            labels.add("手机镜像")
            kinds.add(Spatial.MIRROR)
            immersiveFlags.add(false)
            systemFlags.add(false)
            cornerPercents.add(iconRounding)
            iconPairs.add("$mirrorPkg/$mirrorAct" to createMirrorIconBitmap())

            // Connected remote phone apps
            for (remote in phoneRuntime.remoteApps) {
                val act = "OMNILINK_PHONE_APP"
                packages.add(remote.packageName)
                activities.add(act)
                labels.add(remote.label)
                kinds.add(Spatial.PHONE)
                immersiveFlags.add(false)
                systemFlags.add(false)
                cornerPercents.add(iconRounding)
                val bmp = if (remote.iconPath.isNotBlank()) {
                    runCatching { BitmapFactory.decodeFile(remote.iconPath) }.getOrNull()
                } else null
                if (bmp != null) {
                    iconPairs.add("${remote.packageName}/$act" to bmp)
                }
            }

            // Tools tab entries (matching 2D ToolsHomeScreen.kt)
            val toolSpecs = listOf(
                ToolSpec("shizuku", "Shizuku", com.omniquest.app.R.drawable.ic_tool_shizuku_background, com.omniquest.app.R.drawable.ic_tool_shizuku_foreground, 0xFF3B82F6.toInt(), 0xFF1D4ED8.toInt()),
                ToolSpec("installerx", "InstallerX", com.omniquest.app.R.drawable.ic_tool_installerx_background, com.omniquest.app.R.drawable.ic_tool_installerx, 0xFF34D399.toInt(), 0xFF059669.toInt()),
                ToolSpec("appops", "AppOpsNext", com.omniquest.app.R.drawable.ic_tool_appops_background, com.omniquest.app.R.drawable.ic_tool_appops_foreground, 0xFF60A5FA.toInt(), 0xFF2563EB.toInt()),
                ToolSpec("qgo", "OmniBoost", 0, 0, 0xFFFF9F0A.toInt(), 0xFFB83214.toInt()),
                ToolSpec("phonecast", "OmniLink", 0, 0, 0xFF38BDF8.toInt(), 0xFF1E3A8A.toInt()),
                ToolSpec("keymapper", getString(com.omniquest.app.R.string.omnikey_name), 0, 0, 0xFFAF52DE.toInt(), 0xFF581C87.toInt()),
                ToolSpec("appvolume", "应用音量", 0, 0, 0xFF00C7BE.toInt(), 0xFF004080.toInt()),
            )
            for (tool in toolSpecs) {
                packages.add(packageName)
                activities.add(tool.id)
                labels.add(tool.label)
                kinds.add(Spatial.TOOL)
                immersiveFlags.add(false)
                systemFlags.add(false)
                cornerPercents.add(50) // ToolsHomeScreen ICON_CORNER_PERCENT = 50
                iconPairs.add("$packageName/${tool.id}" to createToolIconBitmap(tool))
            }

            val metaBundle = Bundle().apply {
                putStringArrayList(Spatial.APPS_PACKAGE, packages)
                putStringArrayList(Spatial.APPS_ACTIVITY, activities)
                putStringArrayList(Spatial.APPS_LABEL, labels)
                putStringArrayList(Spatial.APPS_KIND, kinds)
                putBooleanArray(Spatial.APPS_IMMERSIVE, immersiveFlags.toBooleanArray())
                putBooleanArray(Spatial.APPS_SYSTEM, systemFlags.toBooleanArray())
                putIntArray(Spatial.APPS_CORNER_PERCENT, cornerPercents.toIntArray())
                putInt(Spatial.SETTING_ICON_ROUNDING, iconRounding)
                putInt(Spatial.SETTING_ICON_SIZE, iconSize)
                putInt(Spatial.SETTING_LABEL_SIZE, labelSize)
                putBoolean(Spatial.SETTING_SYSTEM_APPS, showSystemApps)
                putInt(Spatial.SETTING_RAIL_OPACITY, railOpacity)
                putInt(Spatial.SETTING_COLUMN_SPACING, columnSpacing)
                putInt(Spatial.SETTING_ROW_SPACING, rowSpacing)
                putInt(Spatial.SETTING_RING_STAGGER_MS, ringStaggerMs)
                putInt(Spatial.SETTING_SWITCH_OVERLAP_MS, switchOverlapMs)
            }
            runCatching {
                reply.send(Message.obtain(null, Spatial.CATALOG_RESPONSE).apply { data = metaBundle })
            }

            // Stream crisp 256x256 PNG icons in small Binder-safe batches (4 per batch).
            withContext(Dispatchers.IO) {
                for (chunk in iconPairs.chunked(4)) {
                    val keys = ArrayList<String>(chunk.size)
                    val batch = Bundle()
                    for ((key, src) in chunk) {
                        val scaled = if (src.width != HOME_ICON_TEXTURE_SIZE || src.height != HOME_ICON_TEXTURE_SIZE) {
                            Bitmap.createScaledBitmap(src, HOME_ICON_TEXTURE_SIZE, HOME_ICON_TEXTURE_SIZE, true)
                        } else src
                        val baos = ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.PNG, 95, baos)
                        if (scaled !== src) scaled.recycle()
                        keys.add(key)
                        batch.putByteArray(key, baos.toByteArray())
                    }
                    batch.putStringArrayList(Spatial.ICON_KEYS, keys)
                    runCatching {
                        reply.send(Message.obtain(null, Spatial.CATALOG_ICONS).apply { data = batch })
                    }
                }
            }
        }
    }

    private data class ToolSpec(
        val id: String,
        val label: String,
        val bgRes: Int,
        val fgRes: Int,
        val topColor: Int,
        val bottomColor: Int,
    )

    private fun createToolIconBitmap(spec: ToolSpec): Bitmap {
        val size = 128
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        if (spec.bgRes != 0 && spec.fgRes != 0) {
            runCatching {
                getDrawable(spec.bgRes)?.apply {
                    setBounds(0, 0, size, size)
                    draw(canvas)
                }
                getDrawable(spec.fgRes)?.apply {
                    setBounds(0, 0, size, size)
                    draw(canvas)
                }
                return bmp
            }
        }
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 0f, size.toFloat(), spec.topColor, spec.bottomColor, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bg)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = size * 0.40f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val glyph = spec.label.trim().take(1).uppercase()
        canvas.drawText(glyph, size / 2f, size / 2f - (text.ascent() + text.descent()) / 2f, text)
        return bmp
    }

    private fun createMirrorIconBitmap(): Bitmap {
        val size = 128
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, size.toFloat(), size.toFloat(),
                Color.rgb(54, 118, 198), Color.rgb(32, 74, 138), Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bg)
        val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 7f
        }
        canvas.drawRoundRect(38f, 22f, 90f, 106f, 12f, 12f, fg)
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawCircle(64f, 92f, 4.5f, dot)
        return bmp
    }

    private fun open(token: String, data: Bundle, reply: Messenger?) {
        if (token in slots || slots.size >= 2) return
        val slot = Slot()
        slots[token] = slot
        slot.job = scope.launch {
            try {
                when (data.getString(Spatial.KIND)) {
                    Spatial.PHONE, Spatial.MIRROR -> {
                        val surface = data.getParcelable(Spatial.SURFACE, Surface::class.java)
                            ?.takeIf { it.isValid } ?: error("手机面板 Surface 不可用")
                        slot.surface = surface
                        val session = container.phoneCast.openSpatialPhoneSession(
                            data.getString(Spatial.PACKAGE).orEmpty(),
                            data.getString(Spatial.KIND) == Spatial.MIRROR,
                        )
                        slot.phone = session
                        session.attachSurface(surface)
                        android.util.Log.i(TAG, "OmniLink stream attached to MR panel")
                        slot.stateJob = launch { publishPhoneState(token, session, reply) }
                        val badState = session.state.first { it.error != null }
                        error(badState.error ?: "手机推流已中断")
                    }
                    Spatial.QUEST_STEREO -> {
                        val surface = data.getParcelable(Spatial.SURFACE, Surface::class.java)
                            ?.takeIf { it.isValid } ?: error("立体面板 Surface 不可用")
                        val pkg = data.getString(Spatial.PACKAGE).orEmpty()
                        val act = data.getString(Spatial.ACTIVITY).orEmpty()
                        val component = resolveSecondaryActivity(data)
                        slot.surface = surface
                        slot.hostedPackage = pkg
                        slot.width = VirtualAppSessionManager.DEFAULT_WIDTH
                        slot.height = VirtualAppSessionManager.DEFAULT_HEIGHT
                        val pipeline = OffscreenStereoPipeline(
                            context = applicationContext,
                            outputSurface = surface,
                            perEyeWidth = slot.width,
                            perEyeHeight = slot.height,
                            onInputSurfaceReady = { inputSurface ->
                                scope.launch {
                                    runCatching {
                                        val vd = checkNotNull(
                                            displayManager.createVirtualDisplay(
                                                "OmniSpace stereo $token",
                                                slot.width,
                                                slot.height,
                                                VirtualAppSessionManager.DEFAULT_DPI,
                                                inputSurface,
                                                DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                                                    DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                                                    (1 shl 8),
                                            ),
                                        ) { "无法创建立体虚拟显示器" }
                                        slot.virtualDisplay = vd
                                        val id = vd.display.displayId
                                        slot.display = id
                                        runCatching {
                                            shell(
                                                "wm set-ignore-orientation-request -d $id true; " +
                                                    "wm fixed-to-user-rotation -d $id enabled; " +
                                                    "wm size -d $id ${slot.width}x${slot.height}",
                                            )
                                        }
                                        val preStacks = runCatching { shell("am stack list") }.getOrDefault("")
                                        if (preStacks.split(Regex("(?m)(?=^RootTask )")).any { root ->
                                                val hdr = root.lineSequence().firstOrNull().orEmpty()
                                                !Regex("displayId=$id\\b").containsMatchIn(hdr) &&
                                                    Regex("(?:^|[ {])${Regex.escape(pkg)}/").containsMatchIn(root)
                                            }
                                        ) {
                                            runCatching { shell("am force-stop $pkg") }
                                        }
                                        shell(
                                            "am start -W --display $id --windowingMode 1 -f 0x18080000 " +
                                                "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER " +
                                                "-n ${component.flattenToShortString()}",
                                        )
                                        android.util.Log.i(TAG, "True stereo Quest app $pkg/$act on display $id")
                                    }.onFailure { err ->
                                        runCatching {
                                            reply?.send(Message.obtain(null, Spatial.FAILED).apply {
                                                this.data = Bundle().apply {
                                                    putString(Spatial.SLOT, token)
                                                    putString(Spatial.ERROR, err.message?.take(180) ?: "立体应用启动失败")
                                                }
                                            })
                                        }
                                        close(token)
                                    }
                                }
                            },
                        )
                        slot.stereoPipeline = pipeline
                        pipeline.start()
                    }
                    Spatial.QUEST -> {
                        val id = data.getInt(Spatial.DISPLAY, Display.INVALID_DISPLAY)
                        check(isOwnedDisplay(id)) { "空间虚拟显示器不可用" }
                        val component = resolveSecondaryActivity(data)
                        shell("am start -W --display $id --windowingMode 1 -f 0x18080000 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n ${component.flattenToShortString()}")
                        val stacks = shell("am stack list")
                        check(stacks.split(Regex("(?m)(?=^RootTask )")).any { root ->
                            Regex("displayId=$id\\b").containsMatchIn(root.lineSequence().firstOrNull().orEmpty()) &&
                                Regex("(?:^|[ {])${Regex.escape(component.packageName)}/").containsMatchIn(root)
                        }) { "此应用没有进入 MR 虚拟显示器" }
                        slot.display = id
                        slot.width = data.getInt(Spatial.WIDTH).coerceIn(1, 4096)
                        slot.height = data.getInt(Spatial.HEIGHT).coerceIn(1, 4096)
                        android.util.Log.i(TAG, "Quest app ${component.packageName} on MR display $id")
                    }
                    else -> error("未知的空间应用类型")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                runCatching {
                    reply?.send(Message.obtain(null, Spatial.FAILED).apply {
                        this.data = Bundle().apply {
                            putString(Spatial.SLOT, token)
                            putString(Spatial.ERROR, error.message?.take(180) ?: "空间应用无法启动")
                        }
                    })
                }
                close(token)
            }
        }
    }

    private fun resolveSecondaryActivity(data: Bundle): ComponentName {
        val name = data.getString(Spatial.PACKAGE).orEmpty()
        val activity = data.getString(Spatial.ACTIVITY).orEmpty()
        val identifier = Regex("[A-Za-z0-9_.$]+")
        check(identifier.matches(name) && identifier.matches(activity)) { "此入口无法在空间面板启动" }
        val component = ComponentName(name, activity)
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(name)
        val info = packageManager.queryIntentActivities(launcher, 0)
            .firstOrNull { it.activityInfo.name == activity }?.activityInfo
        check(info?.exported == true && info.enabled) { "应用没有可嵌入的 2D 首页" }
        check(info.launchMode == ActivityInfo.LAUNCH_MULTIPLE || info.launchMode == ActivityInfo.LAUNCH_SINGLE_TOP) {
            "此应用可能复用系统主显示器上的任务，已取消打开"
        }
        val immersive = Intent(Intent.ACTION_MAIN).addCategory("com.oculus.intent.category.VR").setPackage(name)
        check(packageManager.queryIntentActivities(immersive, 0).none { it.activityInfo.name == activity }) {
            "沉浸式 OpenXR 入口无法渲染到普通虚拟显示器"
        }
        return component
    }

    private fun isOwnedDisplay(id: Int): Boolean {
        if (id <= Display.DEFAULT_DISPLAY) return false
        val display = displayManager.getDisplay(id) ?: return false
        if (!display.name.startsWith("OmniSpace app ")) return false
        return runCatching {
            Display::class.java.getMethod("getOwnerPackageName").invoke(display) == "com.mashiro.omniquest.omnispace"
        }.getOrDefault(false)
    }

    private suspend fun shell(command: String): String {
        return if (container.shizuku.status.value.connected) {
            container.shizuku.runShell(command).getOrThrow()
        } else {
            container.adbClient.executeLocalShell(command, 12000).getOrThrow()
        }
    }

    /** Mirrors the 2D OmniLink window toolbar state so the MR toolbar/menu stays in sync. */
    private suspend fun publishPhoneState(token: String, session: ScrcpySession, reply: Messenger?) {
        if (reply == null) return
        session.state
            .map { s ->
                Bundle().apply {
                    putString(Spatial.SLOT, token)
                    putBoolean(Spatial.SCREEN_OFF, s.screenOff)
                    putBoolean(Spatial.MUTED, s.muted)
                    putBoolean(Spatial.AUDIO, s.relaysPhoneAudio)
                    putBoolean(Spatial.SINGLE_APP, session.mode == PhoneSessionMode.SINGLE_APP)
                    putInt(Spatial.WIDTH, s.videoWidth)
                    putInt(Spatial.HEIGHT, s.videoHeight)
                    putInt(Spatial.FPS, s.fps.toInt())
                    putInt(Spatial.DPI, s.currentDpi)
                    putString(Spatial.CODEC, s.codecLabel)
                }
            }
            .distinctUntilChanged { a, b -> a.keySet().all { a.get(it) == b.get(it) } }
            .collect { bundle ->
                runCatching { reply.send(Message.obtain(null, Spatial.STATE).apply { data = bundle }) }
            }
    }

    private fun command(slot: Slot, data: Bundle) {
        if (data.getString(Spatial.COMMAND_NAME) == Spatial.CMD_STEREO) {
            val enabled = data.getInt(Spatial.VALUE, 0) != 0
            slot.stereoPipeline?.let { pipeline ->
                if (enabled) pipeline.ensureModelLoaded()
                pipeline.stereoEnabled = enabled
            }
            return
        }
        val session = slot.phone ?: return
        val state = session.state.value
        when (data.getString(Spatial.COMMAND_NAME)) {
            Spatial.CMD_BACK -> session.sendBack()
            Spatial.CMD_HOME -> session.sendHome()
            Spatial.CMD_RECENTS -> session.sendRecents()
            Spatial.CMD_ROTATE -> session.sendRotate()
            Spatial.CMD_NOTIFICATIONS -> session.sendExpandNotifications()
            Spatial.CMD_SETTINGS -> session.sendExpandSettings()
            Spatial.CMD_SCREEN_POWER -> session.sendDisplayPower(state.screenOff)
            Spatial.CMD_MUTE -> {
                val next = !state.muted
                session.setMuted(next)
                if (session.packageName.isNotBlank()) {
                    container.phoneCast.updateAppProfile(session.packageName) { it.copy(muted = next) }
                }
            }
            Spatial.CMD_DPI -> {
                val dpi = data.getInt(Spatial.VALUE).takeIf { it in 100..480 } ?: return
                scope.launch {
                    session.updateVirtualDisplayDpi(dpi).onSuccess { applied ->
                        if (session.packageName.isNotBlank()) {
                            container.phoneCast.updateAppProfile(session.packageName) { it.copy(customDpi = applied) }
                        }
                    }
                }
            }
        }
    }

    private fun touch(slot: Slot, data: Bundle) {
        val x = data.getFloat(Spatial.X)
        val y = data.getFloat(Spatial.Y)
        if (x !in 0f..1f || y !in 0f..1f) return
        val action = data.getInt(Spatial.ACTION, -1)
        if (action !in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_CANCEL)) return
        slot.phone?.let { session ->
            val state = session.state.value
            if (state.videoWidth > 0 && state.videoHeight > 0) {
                // scrcpy has no CANCEL semantics; release at the last known point with zero pressure.
                session.sendTouch(
                    if (action == MotionEvent.ACTION_CANCEL) MotionEvent.ACTION_UP else action,
                    data.getLong(Spatial.POINTER),
                    (x * (state.videoWidth - 1)).toInt(),
                    (y * (state.videoHeight - 1)).toInt(),
                    if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) 0f else 1f,
                )
            }
            return
        }
        if (!isOwnedDisplay(slot.display) && slot.stereoPipeline == null) return
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) slot.downTime = now
        if (slot.downTime == 0L) return
        val px = x * (slot.width - 1)
        val py = y * (slot.height - 1)
        val previous = slot.touchJob
        val downTime = slot.downTime
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) slot.downTime = 0L
        if (previous?.isActive == true && action == MotionEvent.ACTION_MOVE) return
        slot.touchJob = scope.launch {
            previous?.join()
            if (!isOwnedDisplay(slot.display) && slot.stereoPipeline == null) return@launch
            withContext(Dispatchers.IO) {
                if (!injectTouch(slot.display, action, downTime, px, py)) {
                    val phase = when (action) {
                        MotionEvent.ACTION_DOWN -> "DOWN"
                        MotionEvent.ACTION_MOVE -> "MOVE"
                        MotionEvent.ACTION_CANCEL -> "CANCEL"
                        else -> "UP"
                    }
                    runCatching { shell("input -d ${slot.display} motionevent $phase $px $py") }
                        .onFailure { android.util.Log.w(TAG, "Quest touch injection failed", it) }
                }
            }
        }
    }

    private fun injectTouch(display: Int, action: Int, downTime: Long, x: Float, y: Float): Boolean = runCatching {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, "input") as IBinder
        val stub = Class.forName("android.hardware.input.IInputManager\$Stub")
        val manager = stub.getMethod("asInterface", IBinder::class.java).invoke(null, ShizukuBinderWrapper(binder))
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
        try {
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType).invoke(event, display)
            Class.forName("android.hardware.input.IInputManager")
                .getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
                .invoke(manager, event, 0) == true
        } finally {
            event.recycle()
        }
    }.getOrDefault(false)

    private fun close(token: String) {
        val slot = slots.remove(token) ?: return
        slot.job?.cancel()
        slot.stateJob?.cancel()
        slot.touchJob?.cancel()
        val hostedPkg = slot.hostedPackage
        val vd = slot.virtualDisplay
        slot.virtualDisplay = null
        slot.stereoPipeline?.release()
        slot.stereoPipeline = null
        if (hostedPkg.isNotBlank()) {
            scope.launch(Dispatchers.IO) {
                runCatching { shell("am force-stop $hostedPkg") }
                runCatching { vd?.release() }
            }
        } else {
            runCatching { vd?.release() }
        }
        slot.phone?.let { session ->
            session.attachSurface(null)
            container.phoneCast.closeSession(session.sessionId)
        }
        slot.surface?.release()
    }

    private class Slot {
        var job: Job? = null
        var touchJob: Job? = null
        var stateJob: Job? = null
        var phone: ScrcpySession? = null
        var surface: Surface? = null
        var stereoPipeline: OffscreenStereoPipeline? = null
        var virtualDisplay: android.hardware.display.VirtualDisplay? = null
        var hostedPackage: String = ""
        var display = Display.INVALID_DISPLAY
        var width = 0
        var height = 0
        var downTime = 0L
    }

    private companion object {
        const val TAG = "SpatialAppBridge"
    }
}
