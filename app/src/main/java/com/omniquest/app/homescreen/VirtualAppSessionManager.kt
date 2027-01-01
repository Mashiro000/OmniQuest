package com.omniquest.app.homescreen

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import android.view.Surface
import com.omniquest.app.MainActivity
import com.omniquest.app.OmniContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.ShizukuBinderWrapper
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages off-screen [VirtualDisplay] sessions for 2D apps launched from the Home screen.
 *
 * Uses pure ADB / Shizuku (no Root):
 * - Creates a dedicated off-screen display with [DESTROY_CONTENT_ON_REMOVAL] so Horizon OS
 *   never migrates tasks back to the main display when the window closes.
 * - Force-stops any existing instance on another display before launching with `--display <id>`
 *   to avoid duplicate windows caused by task reuse (`singleTask` / `singleInstance`).
 * - Always force-stops the hosted package when the session closes.
 */
internal object VirtualAppSessionManager {
    private const val TAG = "VirtualAppSession"
    // Public displays otherwise migrate tasks back to the main display when removed.
    private const val DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
    const val DEFAULT_WIDTH = 2560
    const val DEFAULT_HEIGHT = 1440
    const val DEFAULT_DPI = 320

    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessions = ConcurrentHashMap<String, VirtualAppSession>()

    class VirtualAppSession(
        val packageName: String,
        val activityName: String,
        val label: String,
        var width: Int = DEFAULT_WIDTH,
        var height: Int = DEFAULT_HEIGHT,
        var dpi: Int = DEFAULT_DPI,
    ) {
        @Volatile
        var virtualDisplay: VirtualDisplay? = null
        @Volatile
        var displayId: Int = Display.INVALID_DISPLAY
        @Volatile
        var downTime: Long = 0L
        @Volatile
        var closing: Boolean = false
        @Volatile
        var launchedOnDisplay: Boolean = false
        @Volatile
        var touchJob: Job? = null
    }

    private var cachedInputManager: Any? = null
    private var cachedInjectMethod: java.lang.reflect.Method? = null
    private var cachedSetDisplayIdMethod: java.lang.reflect.Method? = null
    private var shizukuInjectFailedLogged = false

    fun getSession(packageName: String): VirtualAppSession? = sessions[packageName]

    fun getOrCreateSession(
        packageName: String,
        activityName: String,
        label: String,
    ): VirtualAppSession = sessions.computeIfAbsent(packageName) {
        VirtualAppSession(packageName, activityName, label)
    }

    fun canHostInVirtualDisplay(context: Context, app: LaunchableApp): Boolean {
        if (app.isExternalTool) return false
        val pkg = app.component.packageName
        val cls = app.component.className
        if (cls == "OMNILINK_PHONE_APP" || cls == PHONE_MIRROR_TILE || cls.startsWith("OMNI_TOOL_")) {
            return false
        }
        if (pkg == context.packageName && cls == MainActivity::class.java.name) {
            return false
        }
        if (app.immersive) return false
        val immersive = Intent(Intent.ACTION_MAIN)
            .addCategory("com.oculus.intent.category.VR")
            .setPackage(pkg)
        val hasVrEntry = runCatching {
            context.packageManager.queryIntentActivities(immersive, 0)
                .any { it.activityInfo.name == cls }
        }.getOrDefault(false)
        return !hasVrEntry
    }

    fun hasShellPrivilege(context: Context): Boolean {
        val container = OmniContainer.get(context)
        return container.shizuku.status.value.connected ||
            container.commandGateway.isConnected
    }

    suspend fun runShell(context: Context, command: String, timeoutMs: Int = 10000): Result<String> {
        val container = OmniContainer.get(context)
        return if (container.shizuku.status.value.connected) {
            container.shizuku.runShell(command)
        } else {
            container.commandGateway.runShell(
                command = command,
                source = "VIRTUAL_APP",
                timeoutMs = timeoutMs,
                localOnly = true,
            )
        }
    }

    fun attachSurfaceAndStart(
        context: Context,
        session: VirtualAppSession,
        surface: Surface,
        onReady: (Int) -> Unit,
        onError: (String) -> Unit,
    ) {
        val appContext = context.applicationContext
        val displayManager = appContext.getSystemService(DisplayManager::class.java)
        val existing = session.virtualDisplay
        if (existing != null) {
            runCatching { existing.setSurface(surface) }
            runCatching { existing.resize(session.width, session.height, session.dpi) }
            if (session.launchedOnDisplay && session.displayId > Display.DEFAULT_DISPLAY) {
                onReady(session.displayId)
                return
            }
        } else {
            val created = runCatching {
                displayManager.createVirtualDisplay(
                    "OmniQuest virtual ${session.packageName}",
                    session.width,
                    session.height,
                    session.dpi,
                    surface,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                        DESTROY_CONTENT_ON_REMOVAL,
                )
            }.getOrNull()
            if (created == null) {
                onError("无法创建离屏虚拟显示器")
                return
            }
            session.virtualDisplay = created
            session.displayId = created.display.displayId
        }

        val targetDisplayId = session.displayId
        if (targetDisplayId <= Display.DEFAULT_DISPLAY) {
            onError("虚拟显示器 ID 无效")
            return
        }

        cleanupScope.launch {
            val result = launchIntoDisplay(appContext, session, targetDisplayId)
            withContext(Dispatchers.Main) {
                if (session.closing) return@withContext
                result.onSuccess {
                    session.launchedOnDisplay = true
                    onReady(targetDisplayId)
                }.onFailure { err ->
                    onError(err.message ?: "启动目标应用失败")
                }
            }
        }
    }

    fun normalizeDimension(raw: Int, fallback: Int): Int {
        val safe = if (raw > 0) raw else fallback
        return safe.coerceIn(320, 3840) and 1.inv()
    }

    /**
     * Computes a 2x supersampled high-DPI virtual display resolution (up to 3840x2160 4K)
     * preserving the exact aspect ratio of the Quest window while scaling DPI proportionally
     * so UI layout stays identical and fonts/4K video remain razor-sharp.
     */
    fun computeHighResTarget(viewWidth: Int, viewHeight: Int): Triple<Int, Int, Int> {
        val vw = viewWidth.coerceAtLeast(320)
        val vh = viewHeight.coerceAtLeast(240)
        val longEdge = maxOf(vw, vh).toFloat()
        // Target 2.0x supersampling (at least 2560px long edge for crisp 2K/4K text & video, capped at 3840px)
        val desiredLong = (longEdge * 2.0f).coerceIn(2560f, 3840f)
        val scale = (desiredLong / longEdge).coerceIn(1.25f, 3.0f)
        val targetW = normalizeDimension((vw * scale).toInt(), DEFAULT_WIDTH)
        val targetH = normalizeDimension((vh * scale).toInt(), DEFAULT_HEIGHT)
        val effectiveScale = targetW.toFloat() / vw.toFloat()
        val targetDpi = (180f * effectiveScale).toInt().coerceIn(240, 480)
        return Triple(targetW, targetH, targetDpi)
    }

    fun resizeSession(session: VirtualAppSession, rawWidth: Int, rawHeight: Int, dpi: Int = session.dpi) {
        if (session.closing) return
        val newW = normalizeDimension(rawWidth, session.width)
        val newH = normalizeDimension(rawHeight, session.height)
        val newDpi = dpi.coerceIn(160, 560)
        if (newW == session.width && newH == session.height && newDpi == session.dpi) return
        session.width = newW
        session.height = newH
        session.dpi = newDpi
        val vd = session.virtualDisplay ?: return
        runCatching {
            vd.resize(newW, newH, newDpi)
            Log.i(TAG, "Resized virtual display ${session.displayId} (${session.packageName}) to ${newW}x${newH}@${newDpi}dpi")
        }.onFailure {
            Log.w(TAG, "Failed to resize virtual display ${session.displayId}", it)
        }
    }

    fun detachSurface(session: VirtualAppSession) {
        if (!session.closing) {
            runCatching { session.virtualDisplay?.setSurface(null) }
        }
    }

    private suspend fun launchIntoDisplay(
        context: Context,
        session: VirtualAppSession,
        displayId: Int,
    ): Result<Unit> = runCatching {
        val pkg = session.packageName
        val cls = session.activityName
        val identifier = Regex("[A-Za-z0-9_.$]+")
        require(identifier.matches(pkg) && identifier.matches(cls)) { "应用入口标识无效" }

        val component = ComponentName(pkg, cls)
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
        val info = context.packageManager.queryIntentActivities(launcher, 0)
            .firstOrNull { it.activityInfo.name == cls }?.activityInfo
        check(info?.exported == true && info.enabled) { "该应用没有可托管的 2D 启动入口" }

        // If the app already has a task on another display (e.g. main display 0),
        // force-stop it first so `singleTask` / existing tasks don't stay visible there.
        val preStacks = runShell(context, "am stack list", timeoutMs = 5000).getOrNull().orEmpty()
        val runningElsewhere = preStacks.split(Regex("(?m)(?=^RootTask )")).any { root ->
            val header = root.lineSequence().firstOrNull().orEmpty()
            val onTarget = Regex("displayId=$displayId\\b").containsMatchIn(header)
            !onTarget && Regex("(?:^|[ {])${Regex.escape(pkg)}/").containsMatchIn(root)
        }
        if (runningElsewhere) {
            Log.i(TAG, "Stopping existing instance of $pkg on another display before virtual launch")
            runShell(context, "am force-stop $pkg", timeoutMs = 5000)
        }

        // Do NOT set a `wm size` override here — an override pins mOverrideDisplayInfo and
        // prevents VirtualDisplay.resize() from dynamically updating the app's layout bounds!
        runCatching {
            runShell(
                context,
                "wm set-ignore-orientation-request -d $displayId true; " +
                    "wm fixed-to-user-rotation -d $displayId enabled; " +
                    // Keep the virtual display in its wide, natural orientation even when a
                    // video activity requests portrait. Without this, apps such as Bilibili
                    // can rotate their content inside an unchanged Quest window.
                    "wm user-rotation -d $displayId lock 0; " +
                    "wm size -d $displayId reset",
                timeoutMs = 4000,
            )
        }

        val startCmd = "am start -W --display $displayId --windowingMode 1 -f 0x18080000 " +
            "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER " +
            "-n ${component.flattenToShortString()}"
        runShell(context, startCmd, timeoutMs = 12000).getOrThrow()

        val postStacks = runShell(context, "am stack list", timeoutMs = 5000).getOrThrow()
        val onVirtual = postStacks.split(Regex("(?m)(?=^RootTask )")).any { root ->
            val header = root.lineSequence().firstOrNull().orEmpty()
            Regex("displayId=$displayId\\b").containsMatchIn(header) &&
                Regex("(?:^|[ {])${Regex.escape(pkg)}/").containsMatchIn(root)
        }
        check(onVirtual) {
            if (info.launchMode == ActivityInfo.LAUNCH_SINGLE_TASK || info.launchMode == ActivityInfo.LAUNCH_SINGLE_INSTANCE) {
                "系统未允许该应用进入虚拟屏（可能受启动模式或 Horizon OS 限制）"
            } else {
                "目标应用未进入虚拟屏（display=$displayId）"
            }
        }
        Log.i(TAG, "Hosted $pkg on off-screen display $displayId")
    }

    fun sendTouch(
        context: Context,
        session: VirtualAppSession,
        action: Int,
        normX: Float,
        normY: Float,
        source: Int = InputDevice.SOURCE_TOUCHSCREEN,
        buttonState: Int = 0,
    ) {
        val displayId = session.displayId
        if (displayId <= Display.DEFAULT_DISPLAY || session.closing) return
        val maxX = (session.width - 1).coerceAtLeast(1).toFloat()
        val maxY = (session.height - 1).coerceAtLeast(1).toFloat()
        val x = (normX.coerceIn(0f, 1f) * maxX).coerceIn(0f, maxX)
        val y = (normY.coerceIn(0f, 1f) * maxY).coerceIn(0f, maxY)
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) session.downTime = now
        val downTime = session.downTime
        if (downTime == 0L) return
        val previous = session.touchJob
        // Drop stale intermediate MOVE events if the previous injection is still in flight,
        // while strictly preserving every DOWN / UP / CANCEL in exact FIFO order.
        if (previous?.isActive == true && action == MotionEvent.ACTION_MOVE) return
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            session.downTime = 0L
        }

        val appContext = context.applicationContext
        session.touchJob = cleanupScope.launch {
            previous?.join()
            if (session.closing || session.displayId != displayId) return@launch
            if (!injectTouchViaShizuku(displayId, action, downTime, x, y, source, buttonState)) {
                val phase = when (action) {
                    MotionEvent.ACTION_DOWN -> "DOWN"
                    MotionEvent.ACTION_MOVE -> "MOVE"
                    MotionEvent.ACTION_CANCEL -> "CANCEL"
                    else -> "UP"
                }
                runShell(appContext, "input -d $displayId motionevent $phase $x $y", timeoutMs = 2000)
            }
        }
    }

    fun sendKey(context: Context, session: VirtualAppSession, keyCode: Int) {
        val displayId = session.displayId
        if (displayId <= Display.DEFAULT_DISPLAY || session.closing) return
        val appContext = context.applicationContext
        cleanupScope.launch {
            runShell(appContext, "input -d $displayId keyevent $keyCode", timeoutMs = 2500)
        }
    }

    private fun ensureShizukuInputManager(): Boolean {
        if (cachedInputManager != null && cachedInjectMethod != null && cachedSetDisplayIdMethod != null) {
            return true
        }
        return runCatching {
            val binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java).invoke(null, "input") as IBinder
            val stub = Class.forName("android.hardware.input.IInputManager\$Stub")
            val manager = stub.getMethod("asInterface", IBinder::class.java)
                .invoke(null, ShizukuBinderWrapper(binder))
            val setDisplayId = InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
            val inject = Class.forName("android.hardware.input.IInputManager")
                .getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
            cachedInputManager = manager
            cachedSetDisplayIdMethod = setDisplayId
            cachedInjectMethod = inject
            true
        }.getOrElse { err ->
            if (!shizukuInjectFailedLogged) {
                shizukuInjectFailedLogged = true
                Log.w(TAG, "Shizuku IInputManager init failed, falling back to shell input", err)
            }
            false
        }
    }

    private fun injectTouchViaShizuku(
        displayId: Int,
        action: Int,
        downTime: Long,
        x: Float,
        y: Float,
        source: Int,
        buttonState: Int,
    ): Boolean {
        if (!ensureShizukuInputManager()) return false
        return runCatching {
            val manager = cachedInputManager ?: return false
            val setDisplayId = cachedSetDisplayIdMethod ?: return false
            val inject = cachedInjectMethod ?: return false
            val eventTime = maxOf(downTime, SystemClock.uptimeMillis())
            val props = arrayOf(
                MotionEvent.PointerProperties().apply {
                    id = 0
                    toolType = if (source == InputDevice.SOURCE_MOUSE) {
                        MotionEvent.TOOL_TYPE_MOUSE
                    } else {
                        MotionEvent.TOOL_TYPE_FINGER
                    }
                },
            )
            val coords = arrayOf(
                MotionEvent.PointerCoords().apply {
                    this.x = x
                    this.y = y
                    pressure = if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) 0f else 1f
                    size = if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) 0f else 1f
                },
            )
            val event = MotionEvent.obtain(
                downTime,
                eventTime,
                action,
                1,
                props,
                coords,
                0,
                0,
                1f,
                1f,
                0,
                0,
                source,
                buttonState,
            )
            try {
                setDisplayId.invoke(event, displayId)
                inject.invoke(manager, event, 0) == true
            } finally {
                event.recycle()
            }
        }.getOrElse { err ->
            // Clear cached binder so next touch attempts to rebind cleanly after Shizuku restart.
            cachedInputManager = null
            if (!shizukuInjectFailedLogged) {
                shizukuInjectFailedLogged = true
                Log.w(TAG, "Shizuku touch inject failed on display $displayId", err)
            }
            false
        }
    }

    /**
     * Releases the virtual display AND force-stops the hosted package so nothing remains open.
     */
    fun closeSession(context: Context, packageName: String) {
        val session = sessions.remove(packageName) ?: return
        session.closing = true
        val vd = session.virtualDisplay
        session.virtualDisplay = null
        session.displayId = Display.INVALID_DISPLAY
        val appContext = context.applicationContext
        cleanupScope.launch {
            runCatching {
                runShell(appContext, "am force-stop $packageName", timeoutMs = 5000)
            }.onFailure {
                Log.w(TAG, "Failed to force-stop $packageName on close", it)
            }
            runCatching { vd?.release() }
            Log.i(TAG, "Closed virtual session and force-stopped $packageName")
        }
    }
}
