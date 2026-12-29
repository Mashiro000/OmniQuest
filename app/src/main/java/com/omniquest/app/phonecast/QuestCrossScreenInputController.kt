package com.omniquest.app.phonecast

import android.content.Context
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.lang.reflect.Method
import kotlin.math.roundToInt

/**
 * Cross-screen PC -> Quest input controller ("电脑输入").
 *
 * Primary path (Option 1 — UHID Virtual Hardware Mouse & Keyboard):
 *   Launches QuestUhidDaemon via Shizuku `app_process` (`uid=2000`), registering a standard Linux
 *   `/dev/uhid` mouse & keyboard. Horizon OS recognizes it as a real physical hardware mouse and
 *   natively renders the 3D spatial cursor across all Quest windows!
 *
 * Fallback path:
 *   If `/dev/uhid` is denied on a given Horizon OS build, falls back cleanly to Shizuku
 *   `IInputManager.injectInputEvent` while reporting status to the user.
 */
internal object QuestCrossScreenInputController {
    private const val TAG = "QuestCrossScreenInput"

    @Volatile private var active = false
    @Volatile private var entryEdge = "right"
    @Volatile private var screenW = 1920f
    @Volatile private var screenH = 1080f
    @Volatile private var cursorX = 960f
    @Volatile private var cursorY = 540f
    @Volatile private var buttonState = 0
    @Volatile private var hidButtonMask = 0
    @Volatile private var downTime = 0L
    @Volatile private var returnPushAccum = 0f

    // UHID daemon process state
    @Volatile private var uhidReady = false
    @Volatile private var uhidFailedReason: String? = null
    @Volatile private var uhidProcess: IRemoteProcess? = null
    @Volatile private var uhidWriter: BufferedWriter? = null

    // Fallback IInputManager reflection cache
    @Volatile private var cachedInputManager: Any? = null
    @Volatile private var cachedInjectMethod: Method? = null
    @Volatile private var cachedSetDisplayIdMethod: Method? = null

    fun ensureUhidStarted(context: Context): String {
        if (uhidReady && uhidWriter != null) return "UHID 虚拟硬件鼠标已就绪（原生 3D 空间光标）"
        stopUhid()
        val binder = runCatching { Shizuku.getBinder() }.getOrNull()
        if (binder == null || !binder.pingBinder()) {
            uhidFailedReason = "Shizuku 未运行"
            return "Shizuku 未运行，无法注册 UHID 虚拟鼠标"
        }
        return runCatching {
            val apkPath = context.packageCodePath
            val cmd = arrayOf(
                "sh", "-c",
                "CLASSPATH=\"$apkPath\" app_process /system/bin com.omniquest.app.phonecast.QuestUhidDaemon"
            )
            val proc = IShizukuService.Stub.asInterface(binder).newProcess(cmd, null, null)
            val inStream = ParcelFileDescriptor.AutoCloseInputStream(proc.inputStream)
            val outStream = ParcelFileDescriptor.AutoCloseOutputStream(proc.outputStream)
            Thread({
                runCatching {
                    ParcelFileDescriptor.AutoCloseInputStream(proc.errorStream).use { err ->
                        val discard = ByteArray(1024)
                        while (err.read(discard) >= 0) Unit
                    }
                }
            }, "OmniLink-UhidStderr").apply { isDaemon = true; start() }
            val reader = BufferedReader(InputStreamReader(inStream))
            val writer = BufferedWriter(OutputStreamWriter(outStream))

            val firstLine = reader.readLine() ?: "ERR:EOF"
            if (firstLine == "READY") {
                uhidProcess = proc
                uhidWriter = writer
                uhidReady = true
                uhidFailedReason = null
                // Nudge virtual mouse slightly so Horizon OS immediately surfaces the native 3D spatial cursor!
                sendUhidMouse(0, 6, 0, 0)
                sendUhidMouse(0, -6, 0, 0)
                "UHID 虚拟硬件鼠标已注册（系统原生 3D 光标已激活）"
            } else {
                uhidFailedReason = firstLine
                runCatching { proc.destroy() }
                "UHID 权限受限（$firstLine），已自动回退普通注入"
            }
        }.getOrElse { err ->
            uhidFailedReason = err.message
            "UHID 启动失败（${err.message}），已自动回退普通注入"
        }
    }

    fun stopUhid() {
        uhidReady = false
        val w = uhidWriter
        uhidWriter = null
        if (w != null) {
            runCatching { w.write("Q\n"); w.flush(); w.close() }
        }
        val p = uhidProcess
        uhidProcess = null
        if (p != null) {
            runCatching { p.destroy() }
        }
    }

    fun onStateChanged(context: Context, isActive: Boolean, edge: String) {
        active = isActive
        entryEdge = edge.lowercase()
        returnPushAccum = 0f
        buttonState = 0
        hidButtonMask = 0
        updateScreenBounds(context)
        if (isActive) {
            if (!uhidReady) ensureUhidStarted(context)
            when (entryEdge) {
                "right" -> { cursorX = 16f; cursorY = screenH * 0.5f }
                "left" -> { cursorX = screenW - 16f; cursorY = screenH * 0.5f }
                "bottom" -> { cursorX = screenW * 0.5f; cursorY = 16f }
                "top" -> { cursorX = screenW * 0.5f; cursorY = screenH - 16f }
                else -> { cursorX = 16f; cursorY = screenH * 0.5f }
            }
            if (uhidReady) {
                // Send tiny 1px nudge so Horizon OS immediately surfaces the native 3D spatial cursor!
                sendUhidMouse(0, 1, 0, 0)
            } else {
                injectMouseEvent(MotionEvent.ACTION_HOVER_MOVE, cursorX, cursorY, 0, 0f, 0f)
            }
        } else if (uhidReady) {
            sendUhidMouse(0, 0, 0, 0)
        }
    }

    fun onMouseMove(dx: Float, dy: Float, onReturnToPc: () -> Unit) {
        if (!active) return
        val nextX = cursorX + dx * 1.45f
        val nextY = cursorY + dy * 1.45f

        val pushingReturn = when (entryEdge) {
            "right" -> nextX <= 0f && dx < -0.5f
            "left" -> nextX >= screenW && dx > 0.5f
            "bottom" -> nextY <= 0f && dy < -0.5f
            "top" -> nextY >= screenH && dy > 0.5f
            else -> false
        }
        if (pushingReturn) {
            returnPushAccum += kotlin.math.abs(if (entryEdge == "right" || entryEdge == "left") dx else dy)
            if (returnPushAccum >= 14f) {
                returnPushAccum = 0f
                active = false
                if (uhidReady) sendUhidMouse(0, 0, 0, 0)
                onReturnToPc()
                return
            }
        } else {
            returnPushAccum = 0f
        }

        cursorX = nextX.coerceIn(0f, screenW)
        cursorY = nextY.coerceIn(0f, screenH)

        if (uhidReady) {
            val stepX = (dx * 1.35f).roundToInt().coerceIn(-127, 127)
            val stepY = (dy * 1.35f).roundToInt().coerceIn(-127, 127)
            if (stepX != 0 || stepY != 0) {
                sendUhidMouse(hidButtonMask, stepX, stepY, 0)
            }
        } else {
            val action = if (buttonState != 0) MotionEvent.ACTION_MOVE else MotionEvent.ACTION_HOVER_MOVE
            injectMouseEvent(action, cursorX, cursorY, buttonState, 0f, 0f)
        }
    }

    fun onMouseButton(button: Int, down: Boolean) {
        if (!active) return
        val hidBit = when (button) {
            1 -> 0x02
            2 -> 0x04
            else -> 0x01
        }
        hidButtonMask = if (down) (hidButtonMask or hidBit) else (hidButtonMask and hidBit.inv())
        if (uhidReady) {
            sendUhidMouse(hidButtonMask, 0, 0, 0)
            return
        }

        val mask = when (button) {
            1 -> MotionEvent.BUTTON_SECONDARY
            2 -> MotionEvent.BUTTON_TERTIARY
            else -> MotionEvent.BUTTON_PRIMARY
        }
        val now = SystemClock.uptimeMillis()
        if (down) {
            val wasEmpty = buttonState == 0
            buttonState = buttonState or mask
            if (wasEmpty) {
                downTime = now
                injectMouseEvent(MotionEvent.ACTION_DOWN, cursorX, cursorY, buttonState, 0f, 0f)
            }
            injectMouseEvent(MotionEvent.ACTION_BUTTON_PRESS, cursorX, cursorY, buttonState, 0f, 0f)
        } else {
            buttonState = buttonState and mask.inv()
            injectMouseEvent(MotionEvent.ACTION_BUTTON_RELEASE, cursorX, cursorY, buttonState, 0f, 0f)
            if (buttonState == 0) {
                injectMouseEvent(MotionEvent.ACTION_UP, cursorX, cursorY, 0, 0f, 0f)
            }
        }
    }

    fun onMouseScroll(dx: Float, dy: Float) {
        if (!active) return
        if (uhidReady) {
            val wheel = (dy / 16f).roundToInt().coerceIn(-12, 12)
            if (wheel != 0) sendUhidMouse(hidButtonMask, 0, 0, wheel)
            return
        }
        injectMouseEvent(
            MotionEvent.ACTION_SCROLL,
            cursorX,
            cursorY,
            buttonState,
            (dx / 24f).coerceIn(-6f, 6f),
            (dy / 24f).coerceIn(-6f, 6f)
        )
    }

    fun onKeyEvent(macKeyCode: Int, down: Boolean, chars: String) {
        if (!active) return
        if (uhidReady) {
            val usage = mapMacKeyCodeToHidUsage(macKeyCode, chars)
            if (usage > 0) {
                sendUhidKey(0, if (down) usage else 0)
                return
            }
        }
        val androidKey = mapMacKeyCodeToAndroid(macKeyCode, chars)
        if (androidKey == KeyEvent.KEYCODE_UNKNOWN) return
        val now = SystemClock.uptimeMillis()
        val ev = KeyEvent(
            now,
            now,
            if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,
            androidKey,
            0
        )
        injectInputEvent(ev)
    }

    private fun sendUhidMouse(btn: Int, dx: Int, dy: Int, wheel: Int) {
        val w = uhidWriter ?: return
        runCatching {
            synchronized(w) {
                w.write("M $btn $dx $dy $wheel\n")
                w.flush()
            }
        }.onFailure {
            uhidReady = false
        }
    }

    private fun sendUhidKey(mod: Int, usage: Int) {
        val w = uhidWriter ?: return
        runCatching {
            synchronized(w) {
                w.write("K $mod $usage\n")
                w.flush()
            }
        }.onFailure {
            uhidReady = false
        }
    }

    private fun updateScreenBounds(context: Context) {
        runCatching {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
            val bounds = wm.currentWindowMetrics.bounds
            if (bounds.width() > 300 && bounds.height() > 200) {
                screenW = bounds.width().toFloat()
                screenH = bounds.height().toFloat()
            }
        }
    }

    private fun injectMouseEvent(
        action: Int,
        x: Float,
        y: Float,
        btnState: Int,
        hScroll: Float,
        vScroll: Float
    ) {
        if (!ensureShizukuInputManager()) return
        val now = SystemClock.uptimeMillis()
        val dt = if (downTime > 0L && action != MotionEvent.ACTION_HOVER_MOVE) downTime else now
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_MOUSE
            }
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                pressure = if (btnState != 0) 1f else 0f
                size = 1f
                if (action == MotionEvent.ACTION_SCROLL) {
                    setAxisValue(MotionEvent.AXIS_HSCROLL, hScroll)
                    setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll)
                }
            }
        )
        val ev = MotionEvent.obtain(
            dt, now, action, 1, props, coords, 0, btnState, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0
        )
        try {
            injectInputEvent(ev)
        } finally {
            ev.recycle()
        }
    }

    private fun injectInputEvent(ev: InputEvent) {
        if (!ensureShizukuInputManager()) return
        runCatching {
            val manager = cachedInputManager ?: return
            val inject = cachedInjectMethod ?: return
            cachedSetDisplayIdMethod?.invoke(ev, 0)
            inject.invoke(manager, ev, 0)
        }
    }

    private fun ensureShizukuInputManager(): Boolean {
        if (cachedInputManager != null && cachedInjectMethod != null) return true
        return runCatching {
            val binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java).invoke(null, "input") as IBinder
            val stub = Class.forName("android.hardware.input.IInputManager\$Stub")
            val manager = stub.getMethod("asInterface", IBinder::class.java)
                .invoke(null, ShizukuBinderWrapper(binder))
            cachedSetDisplayIdMethod = runCatching {
                InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
            }.getOrNull()
            cachedInjectMethod = Class.forName("android.hardware.input.IInputManager")
                .getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
            cachedInputManager = manager
            true
        }.getOrElse { err ->
            Log.w(TAG, "Shizuku IInputManager unavailable: ${err.message}")
            false
        }
    }

    private fun mapMacKeyCodeToHidUsage(macCode: Int, chars: String): Int {
        return when (macCode) {
            36, 76 -> 0x28 // Enter
            51 -> 0x2A     // Backspace
            117 -> 0x4C    // Forward Delete
            48 -> 0x2B     // Tab
            49 -> 0x2C     // Space
            53 -> 0x29     // Escape
            123 -> 0x50    // Left
            124 -> 0x4F    // Right
            125 -> 0x51    // Down
            126 -> 0x52    // Up
            else -> {
                val c = chars.firstOrNull()?.uppercaseChar() ?: return 0
                when (c) {
                    in 'A'..'Z' -> 0x04 + (c - 'A')
                    in '1'..'9' -> 0x1E + (c - '1')
                    '0' -> 0x27
                    '-' -> 0x2D
                    '=' -> 0x2E
                    ',' -> 0x36
                    '.' -> 0x37
                    '/' -> 0x38
                    else -> 0
                }
            }
        }
    }

    private fun mapMacKeyCodeToAndroid(macCode: Int, chars: String): Int {
        return when (macCode) {
            36, 76 -> KeyEvent.KEYCODE_ENTER
            51 -> KeyEvent.KEYCODE_DEL
            117 -> KeyEvent.KEYCODE_FORWARD_DEL
            48 -> KeyEvent.KEYCODE_TAB
            49 -> KeyEvent.KEYCODE_SPACE
            53 -> KeyEvent.KEYCODE_ESCAPE
            123 -> KeyEvent.KEYCODE_DPAD_LEFT
            124 -> KeyEvent.KEYCODE_DPAD_RIGHT
            125 -> KeyEvent.KEYCODE_DPAD_DOWN
            126 -> KeyEvent.KEYCODE_DPAD_UP
            else -> {
                val c = chars.firstOrNull()?.uppercaseChar() ?: return KeyEvent.KEYCODE_UNKNOWN
                when (c) {
                    in 'A'..'Z' -> KeyEvent.KEYCODE_A + (c - 'A')
                    in '0'..'9' -> KeyEvent.KEYCODE_0 + (c - '0')
                    '.' -> KeyEvent.KEYCODE_PERIOD
                    ',' -> KeyEvent.KEYCODE_COMMA
                    '/' -> KeyEvent.KEYCODE_SLASH
                    '-' -> KeyEvent.KEYCODE_MINUS
                    '=' -> KeyEvent.KEYCODE_EQUALS
                    else -> KeyEvent.KEYCODE_UNKNOWN
                }
            }
        }
    }
}
